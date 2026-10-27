from typing import Annotated
from uuid import uuid4

from fastapi import APIRouter, Depends, Path, Response

from server.sdk import AppContext, AppError, Schedule, get_app_context

from .models import REMINDER_TYPE, ReminderIn, ReminderList, ReminderOut, to_out

router = APIRouter()
# Identity only: the platform gates every route here on install at the mount, and
# binds ctx.app_id there too (server/entitlements.installed_context).
Ctx = Depends(get_app_context)
# What create and the tools mint: uuid4().hex.
ReminderId = Annotated[str, Path(pattern=r"^[0-9a-f]{32}$")]


async def save(ctx: AppContext, reminder_id: str, body: ReminderIn) -> Schedule:
    """The one write of a whole reminder under its id: create, PUT, restore and the reminders.update tool."""
    return await ctx.schedule(
        reminder_id, type=REMINDER_TYPE, params={"text": body.text}, at=body.at, repeat=body.repeat
    )


async def _save(ctx: AppContext, reminder_id: str, body: ReminderIn) -> ReminderOut:
    return to_out(await save(ctx, reminder_id, body))


@router.get("/reminders", response_model=ReminderList)
async def list_reminders(ctx: AppContext = Ctx) -> ReminderList:
    # At most SCHEDULE_MAX_PER_APP rows, so one unpaginated page.
    return ReminderList(items=[to_out(s) for s in await ctx.schedules()])


@router.post("/reminders", response_model=ReminderOut, status_code=201)
async def create_reminder(body: ReminderIn, ctx: AppContext = Ctx) -> ReminderOut:
    return await _save(ctx, uuid4().hex, body)


@router.put("/reminders/{reminder_id}", response_model=ReminderOut)
async def update_reminder(reminder_id: str, body: ReminderIn, ctx: AppContext = Ctx) -> ReminderOut:
    # schedule() upserts, so without this check a PUT to a stale id would re-create it.
    if not any(s.key == reminder_id for s in await ctx.schedules()):
        raise AppError("reminders_not_found", status_code=404)
    return await _save(ctx, reminder_id, body)


@router.post("/reminders/{reminder_id}/restore", response_model=ReminderOut)
async def restore_reminder(reminder_id: ReminderId, body: ReminderIn, ctx: AppContext = Ctx) -> ReminderOut:
    # Undo of a delete: back under its own id, so a chat card or list row that names it stays
    # right. No stale-id check, unlike PUT -- re-creating it is the point. Keys are per user
    # and app, so this can only ever write the caller's own reminder.
    return await _save(ctx, reminder_id, body)


@router.delete("/reminders/{reminder_id}", status_code=204)
async def delete_reminder(reminder_id: str, ctx: AppContext = Ctx) -> Response:
    if not await ctx.unschedule(reminder_id):
        raise AppError("reminders_not_found", status_code=404)
    return Response(status_code=204)
