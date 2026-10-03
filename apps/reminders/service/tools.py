from datetime import date as Date
from datetime import datetime
from datetime import time as Time
from typing import Literal
from uuid import uuid4
from zoneinfo import ZoneInfo

from pydantic import ValidationError

from server.sdk import AppContext, AppError, Repeat, Schedule, as_utc, tool, utc_now

from .models import REMINDER_TYPE, ReminderText, to_out

_ADD = (
    "Create a reminder that notifies the user at a local time, once or on a repeat. "
    "time is HH:MM (24h) in the user's timezone. For a one-time reminder give date "
    "(YYYY-MM-DD) and leave every unset. For a repeat set every to day, week or month; "
    "interval means every N of those; weekdays (0=Mon..6=Sun) only with week; month_day "
    "(1-31, a shorter month uses its last day) only with month; date is then the first "
    "day it may fire (default today). Returns next_fire_local so you can confirm it."
)


def _result(ctx: AppContext, schedule: Schedule) -> dict:
    out = to_out(schedule).model_dump(mode="json")
    if ctx.timezone:
        out["timezone"] = ctx.timezone
        local = schedule.next_fire_at.astimezone(ZoneInfo(ctx.timezone))
        out["next_fire_local"] = local.isoformat(timespec="minutes")
    return out


def _card(text: str, schedule: Schedule) -> dict:
    # Reminders' own keys for its ChatCard (apps/reminders/ui): which reminder, when it next
    # fires, and the repeat as data so the client can word it in the user's language.
    params = {
        "reminderId": schedule.key,
        "nextFireAt": str(int(as_utc(schedule.next_fire_at).timestamp() * 1000)),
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
    return {"app_id": "reminders", "title": text, "params": params}


@tool("reminders.add", _ADD)
async def reminders_add(
    ctx: AppContext,
    text: ReminderText,
    time: str,
    date: Date | None = None,
    every: Literal["day", "week", "month"] | None = None,
    interval: int = 1,
    weekdays: list[int] | None = None,
    month_day: int | None = None,
) -> dict:
    if ctx.timezone is None:
        # Only when the server's tzdata lacks the zone the phone reported. Guessing UTC
        # would silently move "remind me at 7" by the user's whole offset.
        return {"error": "timezone_unknown"}
    zone = ZoneInfo(ctx.timezone)
    try:
        if every is None:
            if date is None:
                return {"error": "invalid_schedule", "fields": ["date"]}
            at = datetime.combine(date, Time.fromisoformat(time), tzinfo=zone)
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
                start=date or datetime.now(zone).date(),
                tz=ctx.timezone,
            )
            schedule = await ctx.schedule(uuid4().hex, type=REMINDER_TYPE, params={"text": text}, repeat=repeat)
    except ValidationError as exc:  # before ValueError: pydantic's ValidationError subclasses it
        return {"error": "invalid_schedule", "fields": [".".join(map(str, e["loc"])) or "repeat" for e in exc.errors()]}
    except ValueError:
        return {"error": "invalid_schedule", "fields": ["time"]}
    except AppError as exc:
        if exc.code == "schedule_limit_reached":
            return {"error": "schedule_limit_reached"}
        raise
    out = _result(ctx, schedule)
    # A card, not a sentence: the backend emits no prose (AGENTS.md).
    out["display"] = _card(text, schedule)
    return out


@tool("reminders.list", "List the user's reminders with their next fire time.", read_only=True)
async def reminders_list(ctx: AppContext) -> list[dict]:
    return [_result(ctx, schedule) for schedule in await ctx.schedules()]


@tool("reminders.delete", "Delete one reminder by its id (from reminders.list).")
async def reminders_delete(ctx: AppContext, reminder_id: str) -> dict:
    if not await ctx.unschedule(reminder_id):
        return {"error": "not_found"}
    return {"deleted": reminder_id}


TOOLS = [reminders_add, reminders_list, reminders_delete]
