"""What the trash puts back for journal (trash spec §2.1): the REST restore's write, times included."""

from server.sdk import AppContext, TrashItem, TrashKind

from .models import Entry, EntryRestore


async def _restore_entry(ctx: AppContext, item: TrashItem) -> dict:
    row = Entry.model_validate({**item.snapshot, "user_id": ctx.user_id})
    body = EntryRestore(text=row.text, mood=row.mood, day=row.day, created_at=row.created_at, updated_at=row.updated_at)
    back = await ctx.repo(Entry).restore(item.item_id, **body.model_dump())
    if back is None:
        return {"error": "not_found"}
    return {"id": item.item_id, "name": back.text[:60]}


TRASH = [
    TrashKind(collection="journal.entries", kind="entry", name=lambda s: s.get("text", "")[:60], restore=_restore_entry)
]
