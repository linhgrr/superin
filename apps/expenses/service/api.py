from typing import Annotated

from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, Path, Query, Response
from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError, get_app_context

from .ledger import month_range, previous_month, totals
from .models import MONTH_PATTERN, Expense, ExpenseIn, ExpenseMonth, ExpenseOut, ExpenseUpdate, to_mongo, to_out

router = APIRouter()
# Identity only: the platform gates every route here on install + entitlement at the mount.
Ctx = Depends(get_app_context)
ExpenseId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
# ponytail: one unpaginated month, capped; move to a cursor if someone logs more than this in a month.
MONTH_CAP = 500


@router.get("/expenses", response_model=ExpenseMonth)
async def read_month(month: Annotated[str, Query(pattern=MONTH_PATTERN)], ctx: AppContext = Ctx) -> ExpenseMonth:
    start, end = month_range(month)
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .sort("-spent_on", "-_id")
        .limit(MONTH_CAP)
        .to_list()
    )
    return ExpenseMonth(
        items=[to_out(r) for r in rows],
        totals=await totals(ctx, month),
        previous_totals=await totals(ctx, previous_month(month)),
    )


@router.post("/expenses", response_model=ExpenseOut, status_code=201)
async def create_expense(body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    return to_out(await ctx.repo(Expense).insert(**body.model_dump()))


@router.patch("/expenses/{expense_id}", response_model=ExpenseOut)
async def update_expense(expense_id: str, body: ExpenseUpdate, ctx: AppContext = Ctx) -> ExpenseOut:
    fields = {k: v for k, v in body.model_dump(exclude_unset=True).items() if v is not None}
    repo = ctx.repo(Expense)
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense)


@router.delete("/expenses/{expense_id}", status_code=204)
async def delete_expense(expense_id: str, ctx: AppContext = Ctx) -> Response:
    if not await ctx.repo(Expense).delete(expense_id):
        raise AppError("expenses_not_found", status_code=404)
    return Response(status_code=204)


@router.post("/expenses/{expense_id}/restore", response_model=ExpenseOut)
async def restore_expense(expense_id: ExpenseId, body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    # Undo of a delete, back under its own id so a chat card that names it stays right. No
    # pre-read: ScopedRepo.get returns None for another user's live row, so a collision has to
    # be caught on the insert itself (spec §1.4 "Restore").
    try:
        expense = await ctx.repo(Expense).insert(id=PydanticObjectId(expense_id), **body.model_dump())
    except DuplicateKeyError:
        raise AppError("expenses_exists", status_code=409) from None
    return to_out(expense)
