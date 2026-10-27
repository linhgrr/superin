from datetime import date, datetime
from zoneinfo import ZoneInfo

from server.sdk import CONFIRM_RULE, AppContext, confirm_gate, exists, not_found, tool

from .models import Habit, HabitName
from .streaks import (
    add_day,
    all_habits,
    create_habit,
    delete_habit,
    in_window,
    named,
    remove_day,
    rename_habit,
    streak,
    summaries,
    summary,
    weeks,
)

_DAY = " day is the user's local date, YYYY-MM-DD, today or up to 6 days back; leave it out for today."
_RENAME = " To rename a habit the user already tracks use habits.update with its id."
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
            "week": "".join("1" if on else "0" for on in week),
            "event": event,
        },
    }


async def _miss(ctx: AppContext) -> dict:
    """A habit id that is no habit of the user's: every habit, as candidates (tool contract v2 §3.1)."""
    return not_found("habit", [{"id": str(h.id), "name": h.name} for h in await all_habits(ctx)])


@tool(
    "habits.list",
    "List the user's habits with their state. Each habit's id and name are already in 'Your data'; call this for a"
    " streak, whether a habit is checked today, or the week. Returns each habit's id, name, streak (consecutive days;"
    " still alive when the last check-in was yesterday), checked_today, and week (the last 7 days, oldest first,"
    " true where checked in)." + _RENAME,
    read_only=True,
)
async def habits_list(ctx: AppContext) -> list[dict] | dict:
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    return [s.model_dump(mode="json") for s in await summaries(ctx, await all_habits(ctx), today)]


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
    "Rename a habit the user already tracks. habit_id is the id from 'Your data' (or habits.list). name is the new"
    " name, 1 to 80 characters. The habit keeps its check-ins and streak. Returns the habit as habits.list shows it."
    " nothing_to_change means no field was sent: send the field the user asked to change. exists means another"
    " habit already has that name: it returns that habit and nothing changes. timezone_unknown means the user's"
    " timezone is not known. The result not_found lists every habit as candidates: pick the one the user meant and"
    " call again with its id, or ask them.",
)
async def habits_update(ctx: AppContext, habit_id: str, name: HabitName | None = None) -> dict:
    if name is None:
        return {"error": "nothing_to_change"}
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    habit = await ctx.repo(Habit).get(habit_id)
    if habit is None:
        return await _miss(ctx)
    # habits.create's twin guard, against the other habits only (Fable gate 2a item 6): a habit may take its own
    # name in another spelling.
    twin = named([h for h in await all_habits(ctx) if h.id != habit.id], name)
    if twin is not None:
        return exists("habit", await _row(ctx, twin, today), hint=_RENAME_TWIN)
    renamed = await rename_habit(ctx, str(habit.id), name)
    if renamed is None:  # deleted while this ran
        return await _miss(ctx)
    out = await _row(ctx, renamed, today)
    out["display"] = await _card(ctx, renamed, today, today, "renamed")
    return out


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
    " tracking it: this cannot be undone. Returns the deleted id. " + CONFIRM_RULE + " The result not_found lists"
    " every habit as candidates: pick the one the user meant, or ask them. To take back one day's check-in use"
    " habits.undo_check_in instead.",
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


TOOLS = [habits_list, habits_create, habits_update, habits_check_in, habits_undo_check_in, habits_delete]
