from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query

from server.sdk import AppContext, AppError, get_app_context

from .entries import insert_entry, month_entries, update_entry
from .models import MONTH_PATTERN, Entry, EntryIn, EntryMonth, EntryOut, EntryRestore, EntryUpdate, to_out

router = APIRouter()
# Identity only: the platform gates every route here on install + entitlement at the mount.
Ctx = Depends(get_app_context)
EntryId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
# ponytail: one unpaginated month, capped; move to a cursor if someone writes more than this in a month.
MONTH_CAP = 300


@router.get("/entries", response_model=EntryMonth)
async def read_month(month: Annotated[str, Query(pattern=MONTH_PATTERN)], ctx: AppContext = Ctx) -> EntryMonth:
    return EntryMonth(items=[to_out(e) for e in await month_entries(ctx, month, MONTH_CAP)])


@router.post("/entries", response_model=EntryOut, status_code=201)
async def create_entry(body: EntryIn, ctx: AppContext = Ctx) -> EntryOut:
    return to_out(await insert_entry(ctx, **body.model_dump()))


@router.patch("/entries/{entry_id}", response_model=EntryOut)
async def patch_entry(entry_id: str, body: EntryUpdate, ctx: AppContext = Ctx) -> EntryOut:
    fields = {k: v for k, v in body.model_dump(exclude_unset=True).items() if v is not None}
    entry = await update_entry(ctx, entry_id, fields)
    if entry is None:
        raise AppError("journal_not_found", status_code=404)
    return to_out(entry)


@router.delete("/entries/{entry_id}", response_model=EntryOut)
async def delete_entry(entry_id: str, ctx: AppContext = Ctx) -> EntryOut:
    # The row as it was: the only body a client may send to /restore (spec section 1.4).
    entry = await ctx.repo(Entry).delete(entry_id)
    if entry is None:
        raise AppError("journal_not_found", status_code=404)
    return to_out(entry)


@router.post("/entries/{entry_id}/restore", response_model=EntryOut)
async def restore_entry(entry_id: EntryId, body: EntryRestore, ctx: AppContext = Ctx) -> EntryOut:
    # Only an entry this user deleted can come back under its id (ScopedRepo.restore); any other id
    # is the same 404, so restore can neither probe nor squat ids.
    entry = await ctx.repo(Entry).restore(entry_id, **body.model_dump())
    if entry is None:
        raise AppError("journal_not_found", status_code=404)
    return to_out(entry)
