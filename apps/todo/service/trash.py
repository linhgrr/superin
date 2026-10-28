"""What the trash puts back for todo (trash spec §2.1): the stored task under its own id, due push scheduled again."""

from server.sdk import AppContext, TrashItem, TrashKind

from .models import TodoTask
from .schedule import sync_due_schedule


async def _restore_task(ctx: AppContext, item: TrashItem) -> dict:
    row = TodoTask.model_validate({**item.snapshot, "user_id": ctx.user_id})
    back = await ctx.repo(TodoTask).restore(
        item.item_id, title=row.title, done=row.done, due_at=row.due_at, created_at=row.created_at
    )
    if back is None:
        return {"error": "not_found"}
    # The delete dropped the push; a due time still ahead gets it back.
    await sync_due_schedule(ctx, back)
    return {"id": item.item_id, "name": back.title}


TRASH = [TrashKind(collection="todo.tasks", kind="task", name=lambda s: s.get("title", ""), restore=_restore_task)]
