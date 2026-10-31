from zoneinfo import ZoneInfo

from server.sdk import AppContext, ContextList, Schedule

_DAYS = ("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
# A reminder's text is up to 200 characters; the row carries this much of it.
TEXT_CHARS = 60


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


def _short(text: str) -> str:
    """Enough of the text to tell one reminder from another: the shared block's budget is small."""
    return text if len(text) <= TEXT_CHARS else text[: TEXT_CHARS - 3].rstrip() + "..."


async def reminders_context(ctx: AppContext) -> list[ContextList]:
    """Reminders' preloaded list (tool contract v2 §5.2), so a message about a reminder the user already has
    ("only until Sunday", "move it to 8pm") reaches reminders.update instead of adding a second one.

    Ordered by text, then id, never by next fire (reminders.list's order): a fire would reorder the rows and break the
    cached prefix."""
    schedules = sorted(await ctx.schedules(), key=lambda s: (s.params.get("text", ""), s.key))
    rows = tuple(f"{s.key}: {_short(s.params.get('text', ''))} ({_when(ctx, s)})" for s in schedules)
    return [ContextList("reminders", "id: text (schedule)", rows, "reminders.list")]
