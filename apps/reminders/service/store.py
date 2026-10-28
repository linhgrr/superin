"""Reminder writes both entry points share: the save (create, PUT, restore, reminders.update) and the delete, which
puts the reminder in the trash before its schedule row goes (trash spec §2.1)."""

from server.sdk import AppContext, Schedule, drop_from_trash, put_in_trash

from .models import REMINDER_TYPE, ReminderIn


async def save(ctx: AppContext, reminder_id: str, body: ReminderIn) -> Schedule:
    """The one write of a whole reminder under its id: create, PUT, restore and the reminders.update tool."""
    return await ctx.schedule(
        reminder_id, type=REMINDER_TYPE, params={"text": body.text}, at=body.at, repeat=body.repeat
    )


def snapshot(schedule: Schedule) -> dict:
    """What ReminderIn reads: the text and either at or repeat (until included)."""
    return {
        "text": schedule.params.get("text", ""),
        "at": schedule.at,
        "repeat": schedule.repeat.model_dump(mode="json") if schedule.repeat is not None else None,
    }


async def delete_reminder_row(ctx: AppContext, reminder_id: str) -> bool:
    """Delete one reminder, False when there was none. Trash first: the schedule row holds the only copy."""
    schedule = next((s for s in await ctx.schedules() if s.key == reminder_id), None)
    if schedule is None:
        return False
    await put_in_trash(ctx, "scheduled_jobs", schedule.key, snapshot(schedule))
    try:
        gone = await ctx.unschedule(schedule.key)
    except Exception:
        # Not deleted after all: a live reminder must not also be listed in the trash.
        await drop_from_trash(ctx, "scheduled_jobs", schedule.key)
        raise
    if gone:
        return True
    # Deleted by someone else between the read and here: nothing of ours to keep.
    await drop_from_trash(ctx, "scheduled_jobs", schedule.key)
    return False
