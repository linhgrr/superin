from collections.abc import Iterable
from contextlib import suppress
from datetime import date, timedelta
from itertools import pairwise
from typing import NamedTuple

from beanie.operators import In
from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, same_name

from .models import CheckIn, Habit, HabitSummary, Pause, to_mongo

# ponytail: a per-user cap instead of pagination -- the list is one unpaginated page (spec §3.1).
HABITS_CAP = 50
# The dots a card and a screen row show, and the only days a check-in may land on.
WEEK = 7
# Pauses kept per habit (plan 2c ruling 5): an append past it drops the oldest of those that ended before the live
# run began, so a run joined across many pauses (every weekend for a year) is never cut. Only past the hard cap,
# a guard against a runaway caller, does the oldest go regardless.
PAUSES_CAP = 50
PAUSES_HARD_CAP = 400
_DAY = timedelta(days=1)


class Runs(NamedTuple):
    run_len: int
    run_end: date | None
    best: int
    total: int


def _merged(pauses: Iterable[Pause]) -> list[tuple[date, date | None]]:
    """The pauses as sorted, disjoint [start, end) intervals (Fable gate 2c item 1): overlapping or touching
    pauses coalesce, an open end absorbs everything after it, and an empty pause drops out."""
    out: list[tuple[date, date | None]] = []
    for p in sorted(pauses, key=lambda p: p.start):
        if p.end is not None and p.end <= p.start:
            continue
        if out and (out[-1][1] is None or p.start <= out[-1][1]):
            start, end = out[-1]
            out[-1] = (start, None if end is None or p.end is None else max(end, p.end))
        else:
            out.append((p.start, p.end))
    return out


def _covered(merged: list[tuple[date, date | None]], first: date, last: date) -> bool:
    """Every day from first through last is paused; an empty range (first after last) is."""
    if first > last:
        return True
    return any(start <= first and (end is None or end > last) for start, end in merged)


def paused_on(pauses: Iterable[Pause], day: date) -> bool:
    return _covered(_merged(pauses), day, day)


def current_pause(pauses: Iterable[Pause], today: date) -> Pause | None:
    """The pause covering today, else the earliest one starting later (plan 2c ruling 1). paused=true only ever
    starts today, so a later one exists only through the client's today running a day ahead."""
    pauses = list(pauses)
    covering = [p for p in pauses if p.start <= today and (p.end is None or p.end > today)]
    later = sorted((p for p in pauses if p.start > today), key=lambda p: p.start)
    return next(iter(covering + later), None)


def runs(days: Iterable[date], pauses: Iterable[Pause] = ()) -> Runs:
    """The latest run with the day it ends, the longest run, and the count. Two check-in days join when every day
    strictly between them is paused (plan 2c ruling 2); a run's length counts check-in days only."""
    ordered = sorted(set(days))
    if not ordered:
        return Runs(0, None, 0, 0)
    merged = _merged(pauses)
    best = length = 1
    for prev, cur in pairwise(ordered):
        length = length + 1 if _covered(merged, prev + _DAY, cur - _DAY) else 1
        best = max(best, length)
    return Runs(length, ordered[-1], best, len(ordered))


def _run_start(days: Iterable[date], pauses: Iterable[Pause]) -> date | None:
    """The first check-in day of the latest run, joined across paused gaps as runs() joins them."""
    ordered = sorted(set(days), reverse=True)
    if not ordered:
        return None
    merged = _merged(pauses)
    start = ordered[0]
    for cur, prev in pairwise(ordered):
        if not _covered(merged, prev + _DAY, cur - _DAY):
            break
        start = prev
    return start


def _capped(pauses: list[Pause], days: list[date]) -> list[Pause]:
    """At most PAUSES_CAP pauses, sorted by start, dropping the oldest that ended before the live run began."""
    pauses = sorted(pauses, key=lambda p: p.start)
    if len(pauses) <= PAUSES_CAP:
        return pauses
    run_start = _run_start(days, pauses)
    spare = len(pauses) - PAUSES_CAP
    kept = []
    for p in pauses:
        if spare and p.end is not None and (run_start is None or p.end <= run_start):
            spare -= 1
            continue
        kept.append(p)
    return kept[-PAUSES_HARD_CAP:]


def streak(habit: Habit, today: date) -> int:
    """Alive until today ends: a run that ended yesterday still counts this morning (spec §3.2), and so does one
    whose every day since is paused (plan 2c ruling 2). Today never kills a run, paused or not, and a pause from
    today never revives a run an unpaused, unchecked yesterday already broke."""
    if habit.run_end is None:
        return 0
    return habit.run_len if _covered(_merged(habit.pauses), habit.run_end + _DAY, today - _DAY) else 0


def in_window(day: date, today: date) -> bool:
    return today - timedelta(days=WEEK - 1) <= day <= today


async def weeks(ctx: AppContext, habit_ids: list[str], anchor: date) -> dict[str, list[bool]]:
    """Per habit, seven booleans for anchor-6 .. anchor, from one query over that window."""
    start = anchor - timedelta(days=WEEK - 1)
    rows = (
        await ctx.repo(CheckIn)
        .find(In(CheckIn.habit_id, habit_ids), CheckIn.day >= start, CheckIn.day <= anchor)
        .to_list()
        if habit_ids
        else []
    )
    on = {(c.habit_id, c.day) for c in rows}
    return {hid: [(hid, start + timedelta(days=i)) in on for i in range(WEEK)] for hid in habit_ids}


def week_paused(habit: Habit, anchor: date) -> list[bool]:
    """Seven booleans for anchor-6 .. anchor, aligned with weeks(): true where the day was paused."""
    merged = _merged(habit.pauses)
    start = anchor - timedelta(days=WEEK - 1)
    return [_covered(merged, start + timedelta(days=i), start + timedelta(days=i)) for i in range(WEEK)]


async def summaries(ctx: AppContext, habits: list[Habit], today: date) -> list[HabitSummary]:
    bits = await weeks(ctx, [str(h.id) for h in habits], today)
    out = []
    for h in habits:
        paused = week_paused(h, today)
        current = current_pause(h.pauses, today)
        out.append(
            HabitSummary(
                id=str(h.id),
                name=h.name,
                streak=streak(h, today),
                checked_today=bits[str(h.id)][-1],
                week=bits[str(h.id)],
                paused=paused[-1],
                resume_on=current.end if paused[-1] and current is not None else None,
                week_paused=paused,
            )
        )
    return out


async def summary(ctx: AppContext, habit: Habit, today: date) -> HabitSummary:
    return (await summaries(ctx, [habit], today))[0]


async def all_habits(ctx: AppContext) -> list[Habit]:
    return await ctx.repo(Habit).find().sort("created_at", "_id").limit(HABITS_CAP).to_list()


def named(habits: list[Habit], name: str) -> Habit | None:
    """habits.create's guard (tool contract v2 §3.3): the same name ignoring case and spacing; a name typed without
    marks also finds its marked twin ("doc sach" is "Đọc sách"), but "Ăn cà" is not "Ăn cá". Never fuzzy."""
    return next((h for h in habits if same_name(name, h.name)), None)


async def create_habit(ctx: AppContext, name: str) -> Habit | None:
    """None at the cap."""
    # ponytail: count then insert, so two racing creates can reach 51; a slot index if that ever matters.
    if await ctx.repo(Habit).count() >= HABITS_CAP:
        return None
    return await ctx.repo(Habit).insert(name=name)


async def rename_habit(ctx: AppContext, habit_id: str, name: str) -> Habit | None:
    """PATCH /habits/{id} and habits.update: the new name, check-ins and streak untouched; None if there was no such
    habit."""
    return await ctx.repo(Habit).update(habit_id, {"name": name})


async def delete_habit(ctx: AppContext, habit_id: str) -> Habit | None:
    """The deleted habit, its check-ins gone too; None if there was no such habit."""
    # The check-in days go into the trash beside the habit (trash spec §2.1); read before they are deleted.
    stored = await ctx.repo(Habit).get(habit_id)
    days = (
        [c.day.isoformat() for c in await ctx.repo(CheckIn).find(CheckIn.habit_id == str(stored.id)).to_list()]
        if stored is not None
        else []
    )
    habit = await ctx.repo(Habit).delete(habit_id, extra={"days": sorted(days)})
    if habit is not None:
        # The stored id, not whatever spelling the caller sent.
        await ctx.repo(CheckIn).find(CheckIn.habit_id == str(habit.id)).delete()
    return habit


async def add_day(ctx: AppContext, habit: Habit, day: date) -> Habit | None:
    """Check in; None if the habit was deleted meanwhile."""
    # Already checked in that day is a no-op, and the unique index settles a race (spec §3.1).
    with suppress(DuplicateKeyError):
        await ctx.repo(CheckIn).insert(habit_id=str(habit.id), day=day)
    return await _recompute(ctx, habit)


async def remove_day(ctx: AppContext, habit: Habit, day: date) -> Habit | None:
    """Undo a check-in; None if the habit was deleted meanwhile."""
    await ctx.repo(CheckIn).find(CheckIn.habit_id == str(habit.id), CheckIn.day == day).delete()
    return await _recompute(ctx, habit)


async def set_pause(
    ctx: AppContext, habit: Habit, today: date, paused: bool | None, resume_on: date | None
) -> Habit | dict | None:
    """Pause, resume, or move the day back (plan 2c ruling 4, Fable gate item 2), then recompute the counters.
    {"error": "invalid_resume_on"} when resume_on is not after today or comes with paused=false, {"error":
    "not_paused"} when there is no pause to resume or move, None if the habit was deleted meanwhile. Sending
    neither field changes nothing."""
    if resume_on is not None and (resume_on <= today or paused is False):
        return {"error": "invalid_resume_on"}
    if paused is None and resume_on is None:
        return habit
    pauses = [p.model_copy() for p in habit.pauses]
    current = current_pause(pauses, today)
    if paused:
        if current is None:
            pauses = [*pauses, Pause(start=today, end=resume_on)]
            if len(pauses) > PAUSES_CAP:
                days = [c.day for c in await ctx.repo(CheckIn).find(CheckIn.habit_id == str(habit.id)).to_list()]
                pauses = _capped(pauses, days)
        else:
            # Without resume_on, "pause it until I say" makes a dated pause open again. One that starts later (the
            # client's today ran a day ahead) is pulled back to today, so today is paused as asked.
            current.start = min(current.start, today)
            current.end = resume_on
    elif current is None:
        return {"error": "not_paused"}
    elif paused is False:
        if current.start >= today:
            # It would be empty, or end before it starts when the client's today ran a day ahead.
            pauses.remove(current)
        else:
            # Today is active again.
            current.end = today
    else:
        current.end = resume_on
    # ponytail: a read, then a $set of the whole list, so two racing pause edits lose one -- the same class of
    # race as _recompute's; the agent runs write tools one at a time.
    updated = await ctx.repo(Habit).update(str(habit.id), to_mongo({"pauses": [p.model_dump() for p in pauses]}))
    return await _recompute(ctx, updated) if updated is not None else None


async def _recompute(ctx: AppContext, habit: Habit) -> Habit | None:
    # Bounded by the habit's age: one row per day it was checked in.
    days = [c.day for c in await ctx.repo(CheckIn).find(CheckIn.habit_id == str(habit.id)).to_list()]
    # ponytail: last write wins -- two writes racing on one habit can leave its counters a step
    # behind until its next write; a version check on the update if that ever shows up.
    # A check-in racing a delete: add_day can insert a row for a habit deleted in between. It is a stray
    # row only (scoped, and never read: every read names a live habit_id); a cascade re-check after insert.
    return await ctx.repo(Habit).update(str(habit.id), to_mongo(runs(days, habit.pauses)._asdict()))
