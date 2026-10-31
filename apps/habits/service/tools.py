from datetime import UTC, date, datetime, timedelta
from zoneinfo import ZoneInfo

from server.sdk import (
    CONFIRM_RULE,
    RANGE,
    AppContext,
    confirm_gate,
    day_range,
    exists,
    fit,
    not_found,
    span,
    tool,
)

from .models import CheckIn, Habit, HabitName
from .streaks import (
    add_day,
    all_habits,
    create_habit,
    delete_habit,
    in_window,
    named,
    paused_on,
    remove_day,
    rename_habit,
    runs,
    set_pause,
    streak,
    summaries,
    summary,
    week_paused,
    weeks,
)

# The longest range habits.stats lists check-in days for: 92 dates are about 1,000 characters, 366 would pass 5,000.
DAYS_LISTED = 92
# The range habits.stats answers when none is given: the last 30 days, today included.
DEFAULT_DAYS = 30
_DAY = " day is the user's local date, YYYY-MM-DD, today or up to 6 days back; leave it out for today."
_RENAME = " To rename, pause or resume a habit the user already tracks use habits.update with its id."
_RENAME_TWIN = (
    "Another habit already has that name; nothing changed. Tell the user, and ask for another name or whether they"
    " meant that habit."
)


def _today(ctx: AppContext) -> date | None:
    # Every date-relative answer here (the streak, the window, the dots) needs the user's today,
    # so a call without a zone is refused even when it names a day (spec §1.2).
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


async def _row(ctx: AppContext, habit: Habit, today: date) -> dict:
    return (await summary(ctx, habit, today)).model_dump(mode="json")


async def _card(ctx: AppContext, habit: Habit, day: date, today: date, event: str) -> dict:
    # Habits' own keys, read only by its ChatCard (apps/habits/ui). Data and codes, never prose.
    # The dots are anchored at the check-in day, so the card stays the picture of that check-in.
    week = (await weeks(ctx, [str(habit.id)], day))[str(habit.id)]
    return {
        "app_id": "habits",
        "title": habit.name,
        "params": {
            "habitId": str(habit.id),
            "day": day.isoformat(),
            "streak": str(streak(habit, today)),
            "week": _bits(week),
            # Aligned with week (Fable gate 2c item 5); a card parser reads a missing one as all false.
            "week_paused": _bits(week_paused(habit, day)),
            "event": event,
        },
    }


def _bits(days: list[bool]) -> str:
    return "".join("1" if on else "0" for on in days)


async def _miss(ctx: AppContext) -> dict:
    """A habit id that is no habit of the user's: every habit, as candidates (tool contract v2 §3.1)."""
    return not_found("habit", [{"id": str(h.id), "name": h.name} for h in await all_habits(ctx)])


@tool(
    "habits.list",
    "List the user's habits with their state. Each habit's id and name are already in 'Your data'; call this for a"
    " streak, whether a habit is checked today, or the week. Returns habits and total (how many habits there are in"
    " all; not check-ins). Each habit has its id, name, streak (consecutive days;"
    " still alive when the last check-in was yesterday or every day since is paused), checked_today, week (the last"
    " 7 days, oldest first, true where checked in), paused (today is paused), resume_on (YYYY-MM-DD, the first day"
    " back; null while paused until the user resumes, or when not paused) and week_paused (aligned with week, true"
    " where the day was paused), best (the longest run of days ever) and checkins (all check-ins ever, that habit's own"
    " count). For a count"
    " over a period, the longest streak in a range or 'how did I do in September' use habits.stats instead." + _RENAME,
    read_only=True,
)
async def habits_list(ctx: AppContext) -> dict:
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    habits = await all_habits(ctx)
    # Range-reads spec §4.1: the stored counters, added to the tool's rows only; the REST summary is unchanged.
    rows = [
        s.model_dump(mode="json") | {"best": h.best, "checkins": h.total}
        for h, s in zip(habits, await summaries(ctx, habits, today), strict=True)
    ]
    return fit(lambda k: {"habits": rows[:k], "total": len(rows)}, len(rows))


def _months(start: date, end: date) -> list[str]:
    """Every calendar month YYYY-MM from start's through the last day before end, oldest first."""
    out, month = [], date(start.year, start.month, 1)
    while month < end:
        out.append(f"{month:%Y-%m}")
        month = date(month.year + (month.month == 12), month.month % 12 + 1, 1)
    return out


@tool(
    "habits.stats",
    "How a habit went over a period: use it for 'how many times this month' ('thang nay chay may buoi'), 'my longest"
    " streak' and 'how did I do in September'. habit_id is the id from 'Your data' (or habits.list). With no"
    " from_day and to_day it covers the last 30 days ending today." + RANGE + " Returns id, name, from_day and"
    " to_day (the days covered, both included), count (check-ins on those days), days_in_range (the range's days up"
    " to today), paused_days (days"
    " in the range the habit was paused), tracked_from (YYYY-MM-DD, the day the habit was created: days before it"
    " have nothing to count), streak (the current run, as habits.list), best (the longest run ever, across all"
    " history, counting pauses) and checkins (all check-ins ever), months (count per calendar month of the range,"
    " oldest first, months with none included) and, when the range is at most 92 days, days (the checked days,"
    " YYYY-MM-DD). The numbers are counted over every check-in: quote them. The result not_found lists every habit"
    " as candidates: pick the one the user meant and call again with its id, or ask them. timezone_unknown means"
    " the user's timezone is not known; invalid_range gives a reason.",
    read_only=True,
)
async def habits_stats(
    ctx: AppContext, habit_id: str, from_day: date | None = None, to_day: date | None = None
) -> dict:
    # Range-reads spec §4.2: the server counts every check-in, the model quotes.
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    if from_day is None and to_day is None:
        start, end = today - timedelta(days=DEFAULT_DAYS - 1), today + timedelta(days=1)
    else:
        window = day_range(today, from_day, to_day)
        if isinstance(window, dict):
            return window
        start, end = window
    habit = await ctx.repo(Habit).get(habit_id)
    if habit is None:
        return await _miss(ctx)
    # Bounded by the habit's age, as streaks._recompute reads it: best and total come fresh from every check-in.
    every = sorted(c.day for c in await ctx.repo(CheckIn).find(CheckIn.habit_id == str(habit.id)).to_list())
    inside = [d for d in every if start <= d < end]
    created = habit.created_at if habit.created_at.tzinfo else habit.created_at.replace(tzinfo=UTC)
    counted = runs(every, habit.pauses)
    by_month = {m: 0 for m in _months(start, end)}
    # The range's days that have come, so a to_day ahead of today counts no paused day yet (final review finding 5).
    lived = max(0, (min(end, today + timedelta(days=1)) - start).days)
    for d in inside:
        by_month[f"{d:%Y-%m}"] += 1
    out = {
        "id": str(habit.id),
        "name": habit.name,
        **span(start, end),
        "count": len(inside),
        "days_in_range": lived,
        "paused_days": sum(paused_on(habit.pauses, start + timedelta(days=i)) for i in range(lived)),
        "tracked_from": created.astimezone(ZoneInfo(ctx.timezone)).date().isoformat(),
        "streak": streak(habit, today),
        "best": counted.best,
        "checkins": counted.total,
        "months": [{"month": m, "count": n} for m, n in by_month.items()],
    }
    if (end - start).days <= DAYS_LISTED:
        out["days"] = [d.isoformat() for d in inside]
    return out


@tool(
    "habits.create",
    "Start tracking a new daily habit without checking it in, e.g. when the user says they want to"
    " meditate daily. If the habit is already in 'Your data', use its id instead. Returns the habit with its id and"
    " created (false when one with that name is already tracked). At most 50 habits." + _RENAME,
)
async def habits_create(ctx: AppContext, name: HabitName) -> dict:
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    existing = named(await all_habits(ctx), name)
    if existing is not None:
        return {**await _row(ctx, existing, today), "created": False}
    habit = await create_habit(ctx, name)
    if habit is None:
        return {"error": "limit_reached"}
    out = {**await _row(ctx, habit, today), "created": True}
    out["display"] = await _card(ctx, habit, today, today, "created")
    return out


@tool(
    "habits.update",
    "Rename, pause or resume a habit the user already tracks. habit_id is the id from 'Your data' (or habits.list)."
    " name is the new name, 1 to 80 characters. paused=true pauses the habit from today: on paused days the streak"
    " neither grows nor breaks, and check-ins still count. resume_on (YYYY-MM-DD, after today) is the first day"
    " back: 'pause running this week' means next Monday; work it out from today's date and name it in the reply."
    " Without resume_on it stays paused until the user resumes. When the user says they are taking a break or"
    " stopping for a while, pause it (open-ended unless they named an end) instead of asking: a pause is undone"
    " by resuming, and the reply says how. paused=true on an already paused habit without"
    " resume_on makes it open-ended. paused=false resumes today. resume_on alone moves the day back. A new name can"
    " come with any of these. The habit keeps its check-ins and streak. Returns the habit as habits.list shows it."
    " nothing_to_change means no field was sent: send the field the user asked to change. not_paused means the"
    " habit is not paused. invalid_resume_on means resume_on is not after today, or came with paused=false. exists"
    " means another habit already has that name: it returns that habit and nothing changes. Every other error"
    " changes nothing either. timezone_unknown means the user's timezone is not known. The result not_found lists"
    " every habit as candidates: pick the one the user meant and call again with its id, or ask them.",
)
async def habits_update(
    ctx: AppContext,
    habit_id: str,
    name: HabitName | None = None,
    paused: bool | None = None,
    resume_on: date | None = None,
) -> dict:
    pausing = paused is not None or resume_on is not None
    if name is None and not pausing:
        return {"error": "nothing_to_change"}
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    habit = await ctx.repo(Habit).get(habit_id)
    if habit is None:
        return await _miss(ctx)
    if name is not None:
        # habits.create's twin guard, against the other habits only (Fable gate 2a item 6): a habit may take its
        # own name in another spelling.
        twin = named([h for h in await all_habits(ctx) if h.id != habit.id], name)
        if twin is not None:
            return exists("habit", await _row(ctx, twin, today), hint=_RENAME_TWIN)
    updated: Habit | None = habit
    # The pause before the name: a refused one (not_paused, invalid_resume_on) leaves the name as it was too.
    if pausing:
        out = await set_pause(ctx, habit, today, paused, resume_on)
        if isinstance(out, dict):
            return out
        updated = out
    if updated is not None and name is not None:
        updated = await rename_habit(ctx, str(habit.id), name)
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    row = await _row(ctx, updated, today)
    # paused or resumed by the state the change left, even when it only moved the day back; renamed otherwise.
    event = ("paused" if row["paused"] else "resumed") if pausing else "renamed"
    row["display"] = await _card(ctx, updated, today, today, event)
    return row


@tool(
    "habits.check_in",
    "Record that the user did a habit today or on a recent day. habit_id is the id from 'Your data' (or habits.list):"
    " match the"
    " user's words to a habit yourself, by meaning. When the user says they did something ('hom nay doc sach roi',"
    " 'ran 5k today') and a habit fits, check it in: do not ask whether to record it. When none fits, ask whether"
    " to start tracking it; to start tracking something new, call habits.create first; it returns the id. Returns"
    " the habit with its new streak and week. The result not_found lists every habit as candidates: pick the one"
    " the user meant and call again with its id, or ask them. A second check-in on the same day changes nothing."
    + _DAY,
)
async def habits_check_in(ctx: AppContext, habit_id: str, day: date | None = None) -> dict:
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    day = day or today
    if not in_window(day, today):
        return {"error": "bad_day"}
    habit = await ctx.repo(Habit).get(habit_id)
    checked = await add_day(ctx, habit, day) if habit is not None else None
    if checked is None:  # no such habit, or deleted while this ran
        return await _miss(ctx)
    out = {**await _row(ctx, checked, today), "day": day.isoformat()}
    out["display"] = await _card(ctx, checked, day, today, "checked_in")
    return out


@tool(
    "habits.undo_check_in",
    "Remove a check-in the user made by mistake, by the habit's id (from 'Your data' or habits.list). Returns the"
    " habit with its"
    " recomputed streak. If that day was not checked, nothing changes. The result not_found lists every habit as"
    " candidates: pick the one the user meant, or ask them."
    + _DAY
    + " It only takes back that day's check-in and never deletes the habit; to stop tracking a habit use"
    " habits.delete.",
)
async def habits_undo_check_in(ctx: AppContext, habit_id: str, day: date | None = None) -> dict:
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    day = day or today
    if not in_window(day, today):
        return {"error": "bad_day"}
    habit = await ctx.repo(Habit).get(habit_id)
    undone = await remove_day(ctx, habit, day) if habit is not None else None
    if undone is None:
        return await _miss(ctx)
    return {**await _row(ctx, undone, today), "day": day.isoformat()}


@tool(
    "habits.delete",
    "Delete a habit and its whole check-in history, by its id (from 'Your data' or habits.list). Only when the user"
    " asks to stop"
    " tracking it. Returns the deleted id."
    " It stays in the trash for 30 days: trash.restore puts it back. " + CONFIRM_RULE + " The result not_found lists"
    " every habit as candidates: pick the one the user meant, or ask them. To take back one day's check-in use"
    " habits.undo_check_in instead. If the user wants a break for a while, use habits.update with paused=true"
    " instead: it keeps the streak.",
)
async def habits_delete(ctx: AppContext, habit_id: str, confirm: str | None = None) -> dict:
    habit = await ctx.repo(Habit).get(habit_id)
    if habit is None:
        return await _miss(ctx)
    target = {"id": str(habit.id), "name": habit.name}
    asked = await confirm_gate(
        ctx, tool="habits.delete", key={"habit_id": target["id"]}, target=target, confirm=confirm
    )
    if asked is not None:
        return asked
    if await delete_habit(ctx, target["id"]) is None:
        return await _miss(ctx)
    return {"deleted": target["id"]}


TOOLS = [habits_list, habits_stats, habits_create, habits_update, habits_check_in, habits_undo_check_in, habits_delete]
