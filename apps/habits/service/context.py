from datetime import date, datetime
from zoneinfo import ZoneInfo

from server.sdk import AppContext, ContextList

from .models import Habit
from .streaks import all_habits, current_pause, paused_on


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _row(habit: Habit, today: date | None) -> str:
    row = f"{habit.id}: {habit.name}"
    if today is None or not paused_on(habit.pauses, today):
        return row
    current = current_pause(habit.pauses, today)
    end = current.end if current is not None else None
    return f"{row} (paused, back {end.isoformat()})" if end is not None else f"{row} (paused)"


async def habits_context(ctx: AppContext) -> list[ContextList]:
    """Habits' preloaded list (tool contract v2 §5.2): ids and names in habits.list's order, never a streak or a
    check-in, so checking in leaves the block (and the prefix cache) as it was. A habit paused today is marked
    "(paused, back YYYY-MM-DD)", the first day back (resume_on), or "(paused)" while open-ended (plan 2c ruling 8,
    Fable gate item 7); without the user's zone no row is marked."""
    habits = await all_habits(ctx)
    today = _today(ctx)
    return [ContextList("habits", "id: name", tuple(_row(h, today) for h in habits), "habits.list")]
