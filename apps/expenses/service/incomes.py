"""Income-lite (Phase 4 spec §1, §3): money the user received, a dated amount with a title. Nothing here moves an
account's balance or the net worth, and an income never enters a CurrencyTotal: ledger.month_figures reads it."""

from datetime import date, datetime
from decimal import Decimal

from server.sdk import AppContext, AppError

from .accounts import check_day
from .budgets import plain_amount
from .models import ExpenseIncome, IncomeIn, IncomeOut, to_mongo


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def to_income_out(row: ExpenseIncome) -> IncomeOut:
    return IncomeOut(
        id=str(row.id), amount=row.amount, currency=row.currency, title=row.title, received_on=row.received_on
    )


def _fields(body: IncomeIn) -> dict:
    # The amount plain, as every write's: "2e7" is stored and answered as 20000000.
    return {
        "amount": plain_amount(body.amount),
        "currency": body.currency,
        "title": body.title,
        "received_on": body.received_on,
    }


def _in(start: date, end: date) -> tuple:
    return ExpenseIncome.received_on >= start, ExpenseIncome.received_on < end


async def month_incomes(ctx: AppContext, start: date, end: date, cap: int) -> list[ExpenseIncome]:
    """[start, end)'s incomes, newest first, at most `cap`: the month read's, under its MONTH_CAP."""
    return await ctx.repo(ExpenseIncome).find(*_in(start, end)).sort("-received_on", "-_id").limit(cap).to_list()


async def count_incomes(ctx: AppContext, start: date, end: date) -> int:
    """How many incomes [start, end) holds: the month read's total, past its cap."""
    return await ctx.repo(ExpenseIncome).find(*_in(start, end)).count()


async def income_totals(ctx: AppContext, start: date, end: date) -> dict[str, Decimal]:
    """Σ [start, end)'s incomes per currency: one $group, exact over Decimal128 on Mongo 4.4, past the read's cap."""
    rows = (
        await ctx.repo(ExpenseIncome)
        .find(*_in(start, end))
        .aggregate([{"$group": {"_id": "$currency", "total": {"$sum": "$amount"}}}])
        .to_list()
    )
    return {r["_id"]: Decimal(str(r["total"])) for r in rows}


async def create_income(ctx: AppContext, body: IncomeIn) -> ExpenseIncome:
    check_day(body.received_on)
    return await ctx.repo(ExpenseIncome).insert(**_fields(body))


async def edit_income(ctx: AppContext, income_id: str, body: IncomeIn) -> ExpenseIncome:
    """PUT: the whole income (spec §3)."""
    check_day(body.received_on)
    row = await ctx.repo(ExpenseIncome).update(income_id, to_mongo(_fields(body)))
    if row is None:
        raise _not_found()
    return row


async def delete_income(ctx: AppContext, income_id: str) -> IncomeOut:
    """The income as it was: what restore takes back, less its id."""
    row = await ctx.repo(ExpenseIncome).delete(income_id)
    if row is None:
        raise _not_found()
    return to_income_out(row)


async def restore_income(
    ctx: AppContext, income_id: str, body: IncomeIn, created_at: datetime | None = None
) -> ExpenseIncome:
    # The body is the client's word: checked before restore() claims the one-time marker, so a refused body leaves the
    # Undo usable (ruling 11). ScopedRepo.restore brings back only an income this user deleted, once; a live id,
    # another user's, an expired marker and a never-existing id are all the same 404.
    check_day(body.received_on)
    # The trash keeps the original created_at (trash spec §2.1); the REST body carries none.
    kept = {} if created_at is None else {"created_at": created_at}
    row = await ctx.repo(ExpenseIncome).restore(income_id, **_fields(body), **kept)
    if row is None:
        raise _not_found()
    return row
