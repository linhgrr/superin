from collections.abc import Iterable
from contextlib import suppress
from datetime import date, timedelta
from itertools import pairwise
from typing import NamedTuple

from beanie.operators import In
from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, same_name

from .models import CheckIn, Habit, HabitSummary, to_mongo

# ponytail: a per-user cap instead of pagination -- the list is one unpaginated page (spec §3.1).
HABITS_CAP = 50
# The dots a card and a screen row show, and the only days a check-in may land on.
WEEK = 7


class Runs(NamedTuple):
    run_len: int
    run_end: date | None
    best: int
    total: int


def runs(days: Iterable[date]) -> Runs:
    """The latest run of consecutive days with the day it ends, the longest run, and the count."""
    ordered = sorted(set(days))
    if not ordered:
        return Runs(0, None, 0, 0)
    best = length = 1
    for prev, cur in pairwise(ordered):
        length = length + 1 if (cur - prev).days == 1 else 1
        best = max(best, length)
    return Runs(length, ordered[-1], best, len(ordered))


def streak(habit: Habit, today: date) -> int:
    """Alive until today ends: a run that ended yesterday still counts this morning (spec §3.2)."""
    alive = habit.run_end is not None and habit.run_end >= today - timedelta(days=1)
    return habit.run_len if alive else 0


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


async def summaries(ctx: AppContext, habits: list[Habit], today: date) -> list[HabitSummary]:
    bits = await weeks(ctx, [str(h.id) for h in habits], today)
    return [
        HabitSummary(
            id=str(h.id),
            name=h.name,
            streak=streak(h, today),
            checked_today=bits[str(h.id)][-1],
            week=bits[str(h.id)],
        )
        for h in habits
    ]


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
    habit = await ctx.repo(Habit).delete(habit_id)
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


async def _recompute(ctx: AppContext, habit: Habit) -> Habit | None:
    # Bounded by the habit's age: one row per day it was checked in.
    days = [c.day for c in await ctx.repo(CheckIn).find(CheckIn.habit_id == str(habit.id)).to_list()]
    # ponytail: last write wins -- two writes racing on one habit can leave its counters a step
    # behind until its next write; a version check on the update if that ever shows up.
    # A check-in racing a delete: add_day can insert a row for a habit deleted in between. It is a stray
    # row only (scoped, and never read: every read names a live habit_id); a cascade re-check after insert.
    return await ctx.repo(Habit).update(str(habit.id), to_mongo(runs(days)._asdict()))
