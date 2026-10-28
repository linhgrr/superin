"""What the trash puts back for reminders (trash spec §2.1): the same write as the REST restore, under the old key."""

from pydantic import ValidationError

from server.sdk import AppContext, AppError, Repeat, TrashItem, TrashKind, as_utc, drop_from_trash

from .models import ReminderIn
from .store import save


async def _restore_reminder(ctx: AppContext, item: TrashItem) -> dict:
    snap = item.snapshot
    try:
        body = ReminderIn(
            text=snap["text"],
            at=as_utc(snap["at"]) if snap.get("at") is not None else None,
            repeat=Repeat.model_validate(snap["repeat"]) if snap.get("repeat") is not None else None,
        )
    except ValidationError:
        # A one-time reminder whose time has passed: the model offers a new time.
        return {"error": "schedule_ended"}
    try:
        await save(ctx, item.item_id, body)
    except AppError as e:  # schedule_ended (a repeat past its until), schedule_limit_reached
        return {"error": e.code}
    await drop_from_trash(ctx, "scheduled_jobs", item.item_id)
    return {"id": item.item_id, "name": body.text}


TRASH = [
    TrashKind(
        collection="scheduled_jobs",
        kind="reminder",
        name=lambda s: s.get("text", "")[:60],
        restore=_restore_reminder,
    )
]
