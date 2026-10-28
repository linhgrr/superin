"""What the trash puts back for notes (trash spec §2.1): the stored note under its own id."""

from server.sdk import AppContext, TrashItem, TrashKind

from .models import Note


def _name(snapshot: dict) -> str:
    """The title, or the start of the body for a note without one."""
    return (snapshot.get("title") or snapshot.get("body") or "")[:60]


async def _restore_note(ctx: AppContext, item: TrashItem) -> dict:
    row = Note.model_validate({**item.snapshot, "user_id": ctx.user_id})
    back = await ctx.repo(Note).restore(
        item.item_id,
        title=row.title,
        body=row.body,
        tags=row.tags,
        created_at=row.created_at,
        updated_at=row.updated_at,
    )
    if back is None:
        return {"error": "not_found"}
    return {"id": item.item_id, "name": _name(item.snapshot)}


TRASH = [TrashKind(collection="notes.notes", kind="note", name=_name, restore=_restore_note)]
