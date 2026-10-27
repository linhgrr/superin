from zoneinfo import ZoneInfo

from server.sdk import AppContext, ContextList, Schedule

_DAYS = ("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")


def _when(ctx: AppContext, schedule: Schedule) -> str:
    """The schedule as the user set it, never its next fire: a fire leaves the row as it was."""
    repeat = schedule.repeat
    if repeat is None:
        zone = ZoneInfo(ctx.timezone) if ctx.timezone else None
        at = schedule.at.astimezone(zone) if zone else schedule.at
        return f"once at {at:%Y-%m-%d %H:%M}" + ("" if zone else " UTC")
    every = f"every {repeat.every}" if repeat.interval == 1 else f"every {repeat.interval} {repeat.every}s"
    if repeat.every == "week":
        every += " on " + ",".join(_DAYS[day] for day in repeat.weekdays or ())
    elif repeat.every == "month":
        every += f" on day {repeat.month_day}"
    every += f" at {repeat.time}"
    return every + (f" until {repeat.until}" if repeat.until else "")


async def reminders_context(ctx: AppContext) -> list[ContextList]:
    """Reminders' preloaded list (tool contract v2 §5.2), so a message about a reminder the user already has
    ("only until Sunday", "move it to 8pm") reaches reminders.update instead of adding a second one."""
    rows = tuple(f"{s.key}: {s.params.get('text', '')} ({_when(ctx, s)})" for s in await ctx.schedules())
    return [ContextList("reminders", "id: text (schedule)", rows, "reminders.list")]
