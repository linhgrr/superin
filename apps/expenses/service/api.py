from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query

from server.sdk import AppContext, AppError, get_app_context

from .categories import (
    OTHER,
    category_keys,
    create_category,
    custom_categories_on,
    delete_category,
    require_key,
    restore_category,
    to_category_out,
    update_category,
    user_categories,
)
from .ledger import month_range, previous_month, totals
from .models import (
    MONTH_PATTERN,
    CategoryDeleted,
    CategoryIn,
    CategoryOut,
    Expense,
    ExpenseIn,
    ExpenseMonth,
    ExpenseOut,
    ExpenseUpdate,
    to_mongo,
    to_out,
)

router = APIRouter()
# Identity only: the platform gates every route here on install + entitlement at the mount.
Ctx = Depends(get_app_context)
ExpenseId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
# ponytail: one unpaginated month, capped; move to a cursor if someone logs more than this in a month.
MONTH_CAP = 500


@router.get("/categories", response_model=list[CategoryOut])
async def read_categories(ctx: AppContext = Ctx) -> list[CategoryOut]:
    return [to_category_out(r) for r in await user_categories(ctx)]


CategoryPath = Annotated[str, Path(pattern=r"^[a-z0-9_]{1,32}$")]


@router.post("/categories", response_model=CategoryOut, status_code=201)
async def add_category(body: CategoryIn, ctx: AppContext = Ctx) -> CategoryOut:
    return to_category_out(await create_category(ctx, body))


@router.put("/categories/{key}", response_model=CategoryOut)
async def put_category(key: CategoryPath, body: CategoryIn, ctx: AppContext = Ctx) -> CategoryOut:
    return to_category_out(await update_category(ctx, key, body))


@router.delete("/categories/{key}", response_model=CategoryDeleted)
async def remove_category(key: CategoryPath, ctx: AppContext = Ctx) -> CategoryDeleted:
    return await delete_category(ctx, key)


@router.post("/categories/{key}/restore", response_model=CategoryOut)
async def undo_remove_category(key: CategoryPath, body: CategoryDeleted, ctx: AppContext = Ctx) -> CategoryOut:
    return to_category_out(await restore_category(ctx, key, body))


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
        categories=[to_category_out(r) for r in await user_categories(ctx)],
        custom_categories=custom_categories_on(),
        budgets=[],
    )


@router.post("/expenses", response_model=ExpenseOut, status_code=201)
async def create_expense(body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    await require_key(ctx, body.category)
    return to_out(await ctx.repo(Expense).insert(**body.model_dump()))


@router.patch("/expenses/{expense_id}", response_model=ExpenseOut)
async def update_expense(expense_id: str, body: ExpenseUpdate, ctx: AppContext = Ctx) -> ExpenseOut:
    if body.category is not None:
        await require_key(ctx, body.category)
    fields = {k: v for k, v in body.model_dump(exclude_unset=True).items() if v is not None}
    repo = ctx.repo(Expense)
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense)


@router.delete("/expenses/{expense_id}", response_model=ExpenseOut)
async def delete_expense(expense_id: str, ctx: AppContext = Ctx) -> ExpenseOut:
    # The row as it was: the only body a client may send to /restore (spec section 1.4).
    expense = await ctx.repo(Expense).delete(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense)


@router.post("/expenses/{expense_id}/restore", response_model=ExpenseOut)
async def restore_expense(expense_id: ExpenseId, body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    # Only an expense this user deleted can come back under its id (ScopedRepo.restore); any
    # other id is the same 404, so restore can neither probe nor squat ids.
    fields = body.model_dump()
    # The category may have been deleted since; its expenses live in Other now, and so does this one.
    if fields["category"] not in await category_keys(ctx):
        fields["category"] = OTHER
    expense = await ctx.repo(Expense).restore(expense_id, **fields)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense)
