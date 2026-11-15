from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query

from server.sdk import AppContext, AppError, get_app_context

from .accounts import (
    create_account,
    delete_account,
    edit_account,
    find_account,
    restore_account,
    set_balance,
    to_account_out,
)
from .budgets import active_limits, check_limits, versions, write_limits
from .categories import (
    create_category,
    custom_categories_on,
    delete_category,
    put_back_expense,
    require_key,
    restore_category,
    to_category_out,
    update_category,
    user_categories,
)
from .goals import (
    add_to_goal,
    check_expense_fund,
    create_goal,
    delete_goal,
    edit_goal,
    find_goal,
    fund_names,
    fund_option,
    goal_out,
    goals_out,
    names_of,
    restore_goal,
    user_goals,
)
from .incomes import create_income, delete_income, edit_income, month_incomes, restore_income, to_income_out
from .ledger import assets_out, figures_of, month_budgets, totals
from .loans import create_loan, delete_loan, edit_loan, find_loan, repay, restore_loan, to_loan_out
from .models import (
    MONTH_PATTERN,
    AccountDeleted,
    AccountEdit,
    AccountIn,
    AccountOut,
    AddIn,
    AssetsOut,
    BalanceIn,
    BudgetIn,
    CategoryDeleted,
    CategoryIn,
    CategoryOut,
    CurrencyBudget,
    Expense,
    ExpenseIn,
    ExpenseMonth,
    ExpenseOut,
    ExpenseSettingsChange,
    ExpenseSettingsIn,
    ExpenseSettingsOut,
    ExpenseUpdate,
    GoalDeleted,
    GoalIn,
    GoalOut,
    GoalsOut,
    IncomeIn,
    IncomeOut,
    LoanDeleted,
    LoanIn,
    LoanOut,
    RepayIn,
    to_mongo,
    to_out,
)
from .period import period_of, period_range, previous_month
from .settings import change as change_start_day
from .settings import read_start_day

router = APIRouter()
# Identity only: the platform gates every route here on install + entitlement at the mount.
Ctx = Depends(get_app_context)
ExpenseId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
# ponytail: one unpaginated month, capped; move to a cursor if someone logs more than this in a month.
MONTH_CAP = 500
MonthQuery = Annotated[str, Query(pattern=MONTH_PATTERN)]
CurrencyPath = Annotated[str, Path(pattern=r"^[A-Z]{3}$")]
AccountId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
LoanId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
GoalId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
IncomeId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
CurrencyQuery = Annotated[str | None, Query(pattern=r"^[A-Z]{3}$")]


def _check_today(today: date | None) -> None:
    # The device's calendar day. A day further than one from the server's UTC date is a wrong clock, not a time zone.
    if today is not None and abs((today - datetime.now(UTC).date()).days) > 1:
        raise AppError("expenses_bad_day", status_code=422)


@router.get("/settings", response_model=ExpenseSettingsOut)
async def read_settings(ctx: AppContext = Ctx) -> ExpenseSettingsOut:
    return ExpenseSettingsOut(start_day=await read_start_day(ctx))


@router.put("/settings", response_model=ExpenseSettingsChange)
async def put_settings(
    body: ExpenseSettingsIn, today: date | None = None, ctx: AppContext = Ctx
) -> ExpenseSettingsChange:
    _check_today(today)
    return await change_start_day(ctx, body.start_day, today)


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
async def read_month(month: MonthQuery | None = None, ctx: AppContext = Ctx, today: date | None = None) -> ExpenseMonth:
    _check_today(today)
    day = await read_start_day(ctx)
    if month is None:
        # No month names the user's current one, which only the device's day can say.
        if today is None:
            raise AppError("expenses_bad_day", status_code=422)
        month = period_of(today, day)
    start, end = period_range(month, day)
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .sort("-spent_on", "-_id")
        .limit(MONTH_CAP)
        .to_list()
    )
    current, previous = await totals(ctx, month, day), await totals(ctx, previous_month(month), day)
    goals = await user_goals(ctx)
    names = names_of(goals)
    figures = await figures_of(ctx, month, day, every=current, goals=goals)
    return ExpenseMonth(
        items=[to_out(r, names) for r in rows],
        totals=current,
        previous_totals=previous,
        categories=[to_category_out(r) for r in await user_categories(ctx)],
        custom_categories=custom_categories_on(),
        # Every currency with a figure has a chip, an income-only one included (Phase 4 spec §2, ruling 5).
        budgets=await month_budgets(ctx, month, day, today, also=[f.currency for f in figures]),
        funds=[fund_option(g) for g in goals],
        incomes=[to_income_out(r) for r in await month_incomes(ctx, start, end, MONTH_CAP)],
        figures=figures,
        month=month,
        from_day=start,
        to_day=end - timedelta(days=1),
        start_day=day,
        current_month=period_of(today, day) if today else None,
    )


@router.put("/budgets/{currency}", response_model=CurrencyBudget)
async def put_budget(
    currency: CurrencyPath, month: MonthQuery, body: BudgetIn, ctx: AppContext = Ctx
) -> CurrencyBudget:
    keys = [r.key for r in await user_categories(ctx)]
    check_limits(keys, body.limits)
    await write_limits(ctx, currency, month, {k: body.limits[k] for k in keys})
    return next(b for b in await month_budgets(ctx, month, await read_start_day(ctx), None) if b.currency == currency)


@router.delete("/budgets/{currency}", response_model=BudgetIn)
async def turn_off_budget(currency: CurrencyPath, month: MonthQuery, ctx: AppContext = Ctx) -> BudgetIn:
    limits = active_limits(await versions(ctx, currency), currency, month)
    if limits is None:
        raise AppError("expenses_no_budget", status_code=404)
    keys = [r.key for r in await user_categories(ctx)]
    await write_limits(ctx, currency, month, None)
    # Every current category, so the Undo's PUT passes check_limits.
    return BudgetIn(limits={k: limits.get(k, Decimal(0)) for k in keys})


@router.post("/expenses", response_model=ExpenseOut, status_code=201)
async def create_expense(body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    await require_key(ctx, body.category)
    await check_expense_fund(ctx, None, body.fund, body.currency)
    return to_out(await ctx.repo(Expense).insert(**body.model_dump()), await fund_names(ctx))


@router.patch("/expenses/{expense_id}", response_model=ExpenseOut)
async def update_expense(expense_id: str, body: ExpenseUpdate, ctx: AppContext = Ctx) -> ExpenseOut:
    if body.category is not None:
        await require_key(ctx, body.category)
    fields = {k: v for k, v in body.model_dump(exclude_unset=True).items() if v is not None}
    # `fund` is the one field an explicit null applies to (spec §1.2); an omitted one is kept, so a build from before
    # plan 2 cannot clear it on an edit.
    if "fund" in body.model_fields_set:
        fields["fund"] = body.fund
    repo = ctx.repo(Expense)
    if "fund" in fields or "currency" in fields:
        before = await repo.get(expense_id)
        if before is None:
            raise AppError("expenses_not_found", status_code=404)
        await check_expense_fund(ctx, before, fields.get("fund", before.fund), fields.get("currency", before.currency))
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense, await fund_names(ctx))


@router.delete("/expenses/{expense_id}", response_model=ExpenseOut)
async def delete_expense(expense_id: str, ctx: AppContext = Ctx) -> ExpenseOut:
    # The row as it was: the only body a client may send to /restore (spec section 1.4).
    expense = await ctx.repo(Expense).delete(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense, await fund_names(ctx))


@router.post("/expenses/{expense_id}/restore", response_model=ExpenseOut)
async def restore_expense(expense_id: ExpenseId, body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    return to_out(await put_back_expense(ctx, expense_id, body), await fund_names(ctx))


@router.get("/assets", response_model=AssetsOut)
async def read_assets(ctx: AppContext = Ctx, currency: CurrencyQuery = None, today: date | None = None) -> AssetsOut:
    # `today` dates the last point; without one the server's UTC date stands in.
    _check_today(today)
    return await assets_out(ctx, currency, today or datetime.now(UTC).date(), await read_start_day(ctx))


@router.post("/accounts", response_model=AccountOut, status_code=201)
async def add_account(body: AccountIn, ctx: AppContext = Ctx) -> AccountOut:
    return to_account_out(await create_account(ctx, body))


@router.put("/accounts/{account_id}", response_model=AccountOut)
async def put_account(account_id: AccountId, body: AccountEdit, ctx: AppContext = Ctx) -> AccountOut:
    return to_account_out(await edit_account(ctx, account_id, body))


@router.put("/accounts/{account_id}/balance", response_model=AccountOut)
async def put_balance(account_id: AccountId, body: BalanceIn, ctx: AppContext = Ctx) -> AccountOut:
    row = await find_account(ctx, account_id)
    return to_account_out(await set_balance(ctx, row, body.balance, body.as_of))


@router.delete("/accounts/{account_id}", response_model=AccountDeleted)
async def remove_account(account_id: AccountId, ctx: AppContext = Ctx) -> AccountDeleted:
    # The account and its whole history: the only body /restore takes (spec §3).
    return await delete_account(ctx, account_id)


@router.post("/accounts/{account_id}/restore", response_model=AccountOut)
async def undo_remove_account(account_id: AccountId, body: AccountDeleted, ctx: AppContext = Ctx) -> AccountOut:
    return to_account_out(await restore_account(ctx, account_id, body))


@router.post("/loans", response_model=LoanOut, status_code=201)
async def add_loan(body: LoanIn, ctx: AppContext = Ctx) -> LoanOut:
    return to_loan_out(await create_loan(ctx, body))


@router.put("/loans/{loan_id}", response_model=LoanOut)
async def put_loan(loan_id: LoanId, body: LoanIn, ctx: AppContext = Ctx) -> LoanOut:
    # The whole loan, repayments included (spec §4.4).
    return to_loan_out(await edit_loan(ctx, loan_id, body))


@router.post("/loans/{loan_id}/repay", response_model=LoanOut)
async def repay_loan(loan_id: LoanId, body: RepayIn, ctx: AppContext = Ctx) -> LoanOut:
    # One repayment more: the one-tap Repaid (spec §4.2).
    row = await find_loan(ctx, loan_id)
    return to_loan_out(await repay(ctx, row, body.amount, body.date))


@router.delete("/loans/{loan_id}", response_model=LoanDeleted)
async def remove_loan(loan_id: LoanId, ctx: AppContext = Ctx) -> LoanDeleted:
    # The loan with its repayments: the only body /restore takes (spec §3).
    return await delete_loan(ctx, loan_id)


@router.post("/loans/{loan_id}/restore", response_model=LoanOut)
async def undo_remove_loan(loan_id: LoanId, body: LoanDeleted, ctx: AppContext = Ctx) -> LoanOut:
    return to_loan_out(await restore_loan(ctx, loan_id, body))


@router.get("/goals", response_model=GoalsOut)
async def read_goals(ctx: AppContext = Ctx, today: date | None = None) -> GoalsOut:
    # `today` dates the pace and the overdue months; without one the server's UTC date stands in.
    _check_today(today)
    return await goals_out(ctx, today or datetime.now(UTC).date())


@router.post("/goals", response_model=GoalOut, status_code=201)
async def add_goal(body: GoalIn, ctx: AppContext = Ctx) -> GoalOut:
    return await goal_out(ctx, await create_goal(ctx, body))


@router.put("/goals/{goal_id}", response_model=GoalOut)
async def put_goal(goal_id: GoalId, body: GoalIn, ctx: AppContext = Ctx) -> GoalOut:
    # The whole goal, contributions included: the sheet's Save (deviation 4).
    return await goal_out(ctx, await edit_goal(ctx, goal_id, body))


@router.post("/goals/{goal_id}/add", response_model=GoalOut)
async def contribute(goal_id: GoalId, body: AddIn, ctx: AppContext = Ctx) -> GoalOut:
    row = await find_goal(ctx, goal_id)
    return await goal_out(ctx, await add_to_goal(ctx, row, body.amount, body.date, body.note))


@router.delete("/goals/{goal_id}", response_model=GoalDeleted)
async def remove_goal(goal_id: GoalId, ctx: AppContext = Ctx) -> GoalDeleted:
    # The goal with its contributions: the only body /restore takes (spec §3).
    return await delete_goal(ctx, goal_id)


@router.post("/goals/{goal_id}/restore", response_model=GoalOut)
async def undo_remove_goal(goal_id: GoalId, body: GoalDeleted, ctx: AppContext = Ctx) -> GoalOut:
    return await goal_out(ctx, await restore_goal(ctx, goal_id, body))


@router.post("/incomes", response_model=IncomeOut, status_code=201)
async def add_income(body: IncomeIn, ctx: AppContext = Ctx) -> IncomeOut:
    return to_income_out(await create_income(ctx, body))


@router.put("/incomes/{income_id}", response_model=IncomeOut)
async def put_income(income_id: IncomeId, body: IncomeIn, ctx: AppContext = Ctx) -> IncomeOut:
    # The whole income: the sheet's Save (Phase 4 spec §3).
    return to_income_out(await edit_income(ctx, income_id, body))


@router.delete("/incomes/{income_id}", response_model=IncomeOut)
async def remove_income(income_id: IncomeId, ctx: AppContext = Ctx) -> IncomeOut:
    # The income as it was: what /restore takes back.
    return await delete_income(ctx, income_id)


@router.post("/incomes/{income_id}/restore", response_model=IncomeOut)
async def undo_remove_income(income_id: IncomeId, body: IncomeIn, ctx: AppContext = Ctx) -> IncomeOut:
    return to_income_out(await restore_income(ctx, income_id, body))
