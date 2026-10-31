from datetime import date as Date
from datetime import datetime
from datetime import time as Time
from typing import Literal
from uuid import uuid4
from zoneinfo import ZoneInfo

from pydantic import ValidationError

from server.sdk import (
    CONFIRM_RULE,
    MISS_RETRY,
    PARTIAL_RULE,
    AppContext,
    AppError,
    DeleteIds,
    Repeat,
    Schedule,
    SearchQuery,
    as_utc,
    delete_set,
    fit,
    matches,
    not_found,
    shorten,
    tool,
    utc_now,
)

from .models import REMINDER_TYPE, ReminderIn, ReminderText, to_out
from .store import delete_reminder_row, save

# The format sentences reminders.add and reminders.update share, so the two never describe a field differently.
_TIME = "time is HH:MM (24h) in the user's timezone."
_REPEAT_FIELDS = (
    "interval means every N of those; weekdays (0=Mon..6=Sun) only with week; month_day "
    "(1-31, a shorter month uses its last day) only with month; "
    # Fable gate 2b item 1: "for 5 days" counts fires, so the model anchors on the first fire, not today.
    "until (YYYY-MM-DD) is the last day it may fire, inclusive, only with a repeat. 'for 5 days' means 5 fires: the"
    " last day is 4 days after the first fire (next_fire_local shows the first); 'until the end of this week' is"
    " this Sunday. Work it out from today's date and time and name the last day in the reply;"
)
# Capture smarts spec §2 and §3: the model judges; these sentences only say what the choices mean.
_BARE_HOUR = (
    " A bare hour that could be morning or evening ('5h', 'at 7'): judge it from what the"
    " reminder is and the conversation; ask with chat.ask only when you cannot tell."
)
_TO_CHANGE = (
    " To change a reminder the user already has (its text, time, day or repeat), use reminders.update with its id;"
    " never delete it and add it again."
)

_ADD = (
    "Create a reminder that notifies the user at a local time, once or on a repeat. "
    + _TIME
    + " For a one-time reminder give day "
    "(YYYY-MM-DD) and leave every unset. For a repeat set every to day, week or month; "
    + _REPEAT_FIELDS
    + " day is then the first "
    "day it may fire (default today). Returns next_fire_local so you can confirm it."
    " schedule_ended means until leaves no day for it to fire: ask for a later end. invalid_schedule lists the"
    " fields that do not fit: fields until means until came without every or is before the first day (day)."
    " When the user gave a day but no time, use 09:00 and say in the reply that it is set for 09:00 and they can"
    " ask for another time." + _BARE_HOUR + " A reminder is a ping at a"
    " moment with nothing to tick off (take medicine, call mom, pick up the kids), and anything that repeats."
    " Something to get done and tick off (submit the report, pay Nam back) is a task: use todo.add when it is"
    " installed. The word 'remind' ('nhac') alone does not decide it; judge by what the thing is, and say in the"
    " reply where you put it." + _TO_CHANGE
)

_UPDATE = (
    "Change a reminder the user already has, in place: its text, time, day or repeat. reminder_id is the id from"
    " 'Your data' (or reminders.list). Give only the fields that change; every field left out keeps its stored"
    " value, and the reminder keeps its id. "
    + _TIME
    + " day is YYYY-MM-DD. A one-time reminder stays one-time unless you give every: a new time or day moves its"
    " moment, and a time alone keeps its day. Setting every to day, week or month makes it a repeat or changes the"
    " repeat; "
    + _REPEAT_FIELDS
    + " when you give every, interval (default 1), weekdays and month_day come only from this call, never from the"
    " stored repeat, so give every one the user wants. On a repeat without every, day moves the first day it may"
    " fire, and time, interval, weekdays or month_day change just that part. To make a repeat one-time (the user"
    " wants it just once, e.g. only tomorrow), set every once: it then fires once at day (default: the day it"
    " would next fire) and time (default: its stored time); never give interval, weekdays or month_day with every"
    " once. The stored until stays unless you give until or set clear_until=true (repeat with no end)."
    " A day given with no time keeps its stored time; the 09:00 default is only for a new reminder."
    + _BARE_HOUR
    + " Returns the reminder as reminders.list shows it, with next_fire_local: name that time in the reply."
    " nothing_to_change means no field was sent: send the field the user asked to change. time_in_past means the"
    " new moment of a one-time reminder has already gone: ask for a later one. invalid_schedule lists the fields"
    " that do not fit together (fields every: interval, weekdays, month_day or until on a one-time reminder need"
    " every; fields clear_until: a one-time reminder has no end to clear; with every once, they are named as"
    " fields; until and clear_until only with a repeat, and not together (fields clear_until); fields until: the"
    " end is before the first day, after a moved day or a new every: give a later until or clear_until=true)."
    " schedule_ended means until leaves no day for it to fire: ask for a later end."
    " schedule_ended after a changed every means the kept until leaves no day: give a later until or"
    " clear_until=true."
    " timezone_unknown means the user's timezone is not known. The result not_found lists the reminders as"
    " candidates: pick the one the user meant and call again with its id, or ask them."
)


def _result(ctx: AppContext, schedule: Schedule) -> dict:
    out = to_out(schedule).model_dump(mode="json")
    if ctx.timezone:
        out["timezone"] = ctx.timezone
        local = schedule.next_fire_at.astimezone(ZoneInfo(ctx.timezone))
        out["next_fire_local"] = local.isoformat(timespec="minutes")
    return out


def _card(text: str, schedule: Schedule, event: Literal["added", "updated"]) -> dict:
    # Reminders' own keys for its ChatCard (apps/reminders/ui): which reminder, when it next
    # fires, and the repeat as data so the client can word it in the user's language. event
    # tells an added reminder from a changed one (Fable gate 2a item 1); older clients ignore it.
    params = {
        "reminderId": schedule.key,
        "nextFireAt": str(int(as_utc(schedule.next_fire_at).timestamp() * 1000)),
        "event": event,
    }
    repeat = schedule.repeat
    if repeat is not None:
        params["every"] = repeat.every
        params["interval"] = str(repeat.interval)
        params["time"] = repeat.time
        if repeat.weekdays:
            params["weekdays"] = ",".join(str(day) for day in repeat.weekdays)
        if repeat.month_day is not None:
            params["monthDay"] = str(repeat.month_day)
        if repeat.until is not None:
            params["until"] = repeat.until.isoformat()
    return {"app_id": "reminders", "title": text, "params": params}


@tool("reminders.add", _ADD)
async def reminders_add(
    ctx: AppContext,
    text: ReminderText,
    time: str,
    day: Date | None = None,
    every: Literal["day", "week", "month"] | None = None,
    interval: int = 1,
    weekdays: list[int] | None = None,
    month_day: int | None = None,
    until: Date | None = None,
) -> dict:
    if ctx.timezone is None:
        # Only when the server's tzdata lacks the zone the phone reported. Guessing UTC
        # would silently move "remind me at 7" by the user's whole offset.
        return {"error": "timezone_unknown"}
    zone = ZoneInfo(ctx.timezone)
    try:
        if every is None:
            if until is not None:
                # Plan 2b ruling 3: an end only with a repeat.
                return {"error": "invalid_schedule", "fields": ["until"]}
            if day is None:
                return {"error": "invalid_schedule", "fields": ["day"]}
            at = datetime.combine(day, Time.fromisoformat(time), tzinfo=zone)
            if at <= utc_now():
                return {"error": "time_in_past"}
            schedule = await ctx.schedule(uuid4().hex, type=REMINDER_TYPE, params={"text": text}, at=at)
        else:
            repeat = Repeat(
                every=every,
                interval=interval,
                weekdays=weekdays,
                month_day=month_day,
                time=time,
                start=day or datetime.now(zone).date(),
                until=until,
                tz=ctx.timezone,
            )
            schedule = await ctx.schedule(uuid4().hex, type=REMINDER_TYPE, params={"text": text}, repeat=repeat)
    except ValidationError as exc:  # before ValueError: pydantic's ValidationError subclasses it
        return {"error": "invalid_schedule", "fields": [".".join(map(str, e["loc"])) or "repeat" for e in exc.errors()]}
    except ValueError:
        return {"error": "invalid_schedule", "fields": ["time"]}
    except AppError as exc:
        if exc.code in ("schedule_limit_reached", "schedule_ended"):
            return {"error": exc.code}
        raise
    out = _result(ctx, schedule)
    # A card, not a sentence: the backend emits no prose (AGENTS.md).
    out["display"] = _card(text, schedule, "added")
    return out


@tool(
    "reminders.list",
    "List the user's reminders with their next fire time. Their ids, texts and schedules are already in 'Your data';"
    " call this for the next fire time or the full text. q keeps only the reminders whose text contains it (case and"
    " accents do not count). Returns reminders (the rows, the soonest to fire first, at most limit; default 20, at"
    " most 50) and total (how many reminders match in all; 0 when q matches none). Each row has its id, which"
    " reminders.update (to change its text, time, day or repeat) and reminders.delete need. Rows are long, so a page"
    " may hold fewer than limit: when total is above the rows shown, find the one you need with q or ask for a"
    " larger limit.",
    read_only=True,
)
async def reminders_list(ctx: AppContext, q: SearchQuery | None = None, limit: int = 20) -> dict:
    # The soonest first, so "what is next" is the first row; only the preload keeps text order (its cached prefix).
    schedules = sorted(await ctx.schedules(), key=lambda s: (s.next_fire_at, s.key))
    if q is not None:
        schedules = [s for s in schedules if matches(q, s.params.get("text", ""))]
    shown = schedules[: max(1, min(limit, 50))]
    return fit(lambda k: {"reminders": [_result(ctx, s) for s in shown[:k]], "total": len(schedules)}, len(shown))


# A miss's candidates (tool contract v2 section 1.1, plan ruling 4): 10, not 20. One reminder row at every field's cap
# (a 200-character text, a weekly repeat, a long zone name) serializes to about 600 characters.
MISS_ROWS = 10


def _candidate(ctx: AppContext, schedule: Schedule) -> dict:
    """A reminder as a miss lists it and a delete names it: reminders.list's row, the text under name."""
    row = _result(ctx, schedule)
    return {"id": row.pop("id"), "name": row.pop("text"), **row}


def _in_order(schedules: list[Schedule]) -> list[Schedule]:
    """By text, then id, as the preloaded list is (apps/reminders/service/context.py): a fire never reorders it. The
    miss's candidates keep that order; reminders.list is ordered by next fire."""
    return sorted(schedules, key=lambda s: (s.params.get("text", ""), s.key))


def _named(schedule: Schedule) -> dict:
    """A reminder as a delete names it and reports it: the text cut, so 20 rows fit dispatch's 8,000 characters."""
    return {"id": schedule.key, "name": shorten(schedule.params.get("text", ""))}


async def _miss(ctx: AppContext) -> dict:
    """A reminder id that is no reminder of the user's: its first rows by text then id, the text under
    name. A schedule carries no creation time a tool can read (plan ruling 5)."""
    schedules = _in_order(await ctx.schedules())
    return not_found("reminder", [_candidate(ctx, s) for s in schedules[:MISS_ROWS]], total=len(schedules))


async def _stored(ctx: AppContext, reminder_id: str) -> Schedule | None:
    return next((s for s in await ctx.schedules() if s.key == reminder_id), None)


@tool("reminders.update", _UPDATE)
async def reminders_update(
    ctx: AppContext,
    reminder_id: str,
    text: ReminderText | None = None,
    time: str | None = None,
    day: Date | None = None,
    every: Literal["once", "day", "week", "month"] | None = None,
    interval: int | None = None,
    weekdays: list[int] | None = None,
    month_day: int | None = None,
    until: Date | None = None,
    clear_until: bool = False,
) -> dict:
    # clear_until counts only when set: False is its "not given".
    if all(v is None for v in (text, time, day, every, interval, weekdays, month_day, until, clear_until or None)):
        return {"error": "nothing_to_change"}
    if ctx.timezone is None:
        return {"error": "timezone_unknown"}
    schedule = await _stored(ctx, reminder_id)
    if schedule is None:
        return await _miss(ctx)
    zone = ZoneInfo(ctx.timezone)
    stored = schedule.repeat
    # A one-time reminder's moment on the user's clock: the date and time reminders.add took.
    local = schedule.at.astimezone(zone) if schedule.at is not None else None
    repeat_fields = {"interval": interval, "weekdays": weekdays, "month_day": month_day}
    # Plan 2b rulings 2 and 3: the end of a repeat, only with a repeat, and set or cleared, not both.
    end_fields = {"until": until, "clear_until": clear_until or None}
    at: datetime | None = None
    repeat: Repeat | None = None
    try:
        if until is not None and clear_until:
            return {"error": "invalid_schedule", "fields": ["clear_until"]}
        if every == "once":
            misplaced = [field for field, value in {**repeat_fields, **end_fields}.items() if value is not None]
            if misplaced:
                return {"error": "invalid_schedule", "fields": misplaced}
        if every is not None and every != "once":
            # Fable gate 2a item 5: a new repeat takes interval, weekdays and month_day from this call only; the
            # stored ones may belong to another kind of repeat. Plan 2b ruling 1: an end day belongs to no kind,
            # so the stored until stays unless this call gives or clears one.
            stored_until = stored.until if stored is not None else None
            repeat = Repeat(
                every=every,
                interval=1 if interval is None else interval,
                weekdays=weekdays,
                month_day=month_day,
                time=time or (stored.time if stored is not None else local.strftime("%H:%M")),
                start=day or (stored.start if stored is not None else local.date()),
                until=until if until is not None else (None if clear_until else stored_until),
                tz=ctx.timezone,
            )
        elif stored is not None and every is None:
            given = {"time": time, "start": day, "until": until, **repeat_fields}
            changes = {field: value for field, value in given.items() if value is not None}
            # Fable gate 2b item 4: the comprehension drops None, so clearing is set after it.
            if clear_until:
                changes["until"] = None
            repeat = Repeat.model_validate({**stored.model_dump(), **changes, "tz": ctx.timezone})
        elif stored is None and any(value is not None for value in {**repeat_fields, "until": until}.values()):
            return {"error": "invalid_schedule", "fields": ["every"]}
        elif stored is None and clear_until:
            # A one-time reminder has no end to clear. Not "every": that would invite the model to make it a repeat
            # just to clear an end it never had.
            return {"error": "invalid_schedule", "fields": ["clear_until"]}
        elif stored is None and time is None and day is None:
            at = schedule.at
            # A text-only edit of a one-time reminder whose moment has just passed: the same answer as a new time
            # in the past, not ReminderIn's repeat error.
            if at <= utc_now():
                return {"error": "time_in_past"}
        else:
            # One-time: from its own moment, or, for a repeat made one-time (every once), from its next occurrence,
            # whose time on the user's clock is the repeat's time.
            base = local or schedule.next_fire_at.astimezone(zone)
            clock = Time.fromisoformat(time) if time is not None else base.time()
            at = datetime.combine(day or base.date(), clock, tzinfo=zone)
            if at <= utc_now():
                return {"error": "time_in_past"}
        body = ReminderIn(text=text or schedule.params.get("text", ""), at=at, repeat=repeat)
        # PUT /reminders/{id}'s write, under the stored key: the reminder keeps its id.
        schedule = await save(ctx, schedule.key, body)
    except ValidationError as exc:  # before ValueError: pydantic's ValidationError subclasses it
        return {"error": "invalid_schedule", "fields": [".".join(map(str, e["loc"])) or "repeat" for e in exc.errors()]}
    except ValueError:
        return {"error": "invalid_schedule", "fields": ["time"]}
    except AppError as exc:
        return {"error": exc.code}
    out = _result(ctx, schedule)
    out["display"] = _card(body.text, schedule, "updated")
    return out


@tool(
    "reminders.delete",
    "Delete reminders by their ids (from 'Your data' or reminders.list), one to 20, only when the user asks. Returns"
    " deleted: id and name (the text, cut to 80 characters) of each reminder this call deleted."
    " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the reminders. When any id matches"
    " no reminder, nothing changed: the result not_found lists the reminders as candidates, with the missed ids"
    " under ids:"
    + MISS_RETRY
    + PARTIAL_RULE
    + " To change a reminder instead, use reminders.update; never delete it and add it again.",
)
async def reminders_delete(ctx: AppContext, reminder_ids: DeleteIds, confirm: str | None = None) -> dict:
    async def remove(schedule: Schedule) -> dict | None:
        # False: gone since the read.
        return _named(schedule) if await delete_reminder_row(ctx, schedule.key) else None

    return await delete_set(
        ctx,
        tool="reminders.delete",
        arg="reminder_ids",
        plural="reminders",
        ids=reminder_ids,
        confirm=confirm,
        get=lambda reminder_id: _stored(ctx, reminder_id),
        remove=remove,
        show=_named,
        miss=lambda: _miss(ctx),
        ident=lambda schedule: schedule.key,
    )


TOOLS = [reminders_add, reminders_list, reminders_update, reminders_delete]
