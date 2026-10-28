"""What the trash puts back for habits (trash spec §2.1): the habit as stored (counters and pauses as they were)
under its own id, then its check-in days from `extra`."""

from contextlib import suppress
from datetime import date

from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, TrashItem, TrashKind

from .models import CheckIn, Habit
from .streaks import HABITS_CAP


async def _restore_habit(ctx: AppContext, item: TrashItem) -> dict:
    # At the cap the habit stays in the trash; the code is the one POST /habits answers.
    if await ctx.repo(Habit).count() >= HABITS_CAP:
        return {"error": "habits_limit_reached"}
    row = Habit.model_validate({**item.snapshot, "user_id": ctx.user_id})
    back = await ctx.repo(Habit).restore(
        item.item_id,
        name=row.name,
        created_at=row.created_at,
        run_len=row.run_len,
        run_end=row.run_end,
        best=row.best,
        total=row.total,
        pauses=row.pauses,
    )
    if back is None:
        return {"error": "not_found"}
    for day in item.extra.get("days", []):
        # A check-in already there is the same day: a no-op, as add_day reads it.
        with suppress(DuplicateKeyError):
            await ctx.repo(CheckIn).insert(habit_id=item.item_id, day=date.fromisoformat(day))
    return {"id": item.item_id, "name": back.name, "check_ins": len(item.extra.get("days", []))}


TRASH = [TrashKind(collection="habits.habits", kind="habit", name=lambda s: s.get("name", ""), restore=_restore_habit)]
