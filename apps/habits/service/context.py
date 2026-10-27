from server.sdk import AppContext, ContextList

from .streaks import all_habits


async def habits_context(ctx: AppContext) -> list[ContextList]:
    """Habits' preloaded list (tool contract v2 §5.2): ids and names in habits.list's order, never a streak or a
    check-in, so checking in leaves the block (and the prefix cache) as it was."""
    habits = await all_habits(ctx)
    return [ContextList("habits", "id: name", tuple(f"{h.id}: {h.name}" for h in habits), "habits.list")]
