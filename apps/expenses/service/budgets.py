"""Budget versions (spec §2.1, §2.2): one document per (currency, from_month). Month M reads the latest
version at or before it; a write at M replaces M and drops every later one ("from this month onward")."""

from decimal import Decimal

from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError, utc_now

from .models import ExpenseBudget, to_mongo


async def versions(ctx: AppContext, currency: str | None = None) -> list[ExpenseBudget]:
    """The user's versions, oldest first; one currency's when `currency` is given. At most 12 a year each."""
    clauses = [ExpenseBudget.currency == currency] if currency is not None else []
    return await ctx.repo(ExpenseBudget).find(*clauses).sort("from_month").to_list()


def resolve(rows: list, currency: str, month: str):
    """The version (currency, month) reads: the latest from_month <= month, or None."""
    live = [r for r in rows if r.currency == currency and r.from_month <= month]
    return max(live, key=lambda r: r.from_month, default=None)


def active_limits(rows: list, currency: str, month: str) -> dict[str, Decimal] | None:
    """The limits in force for (currency, month); None when no budget is active."""
    version = resolve(rows, currency, month)
    return None if version is None else version.limits


def active_currencies(rows: list, month: str) -> set[str]:
    """The currencies with a budget active in `month`."""
    return {r.currency for r in rows if active_limits(rows, r.currency, month) is not None}


def plain_amount(amount: Decimal) -> Decimal:
    """The amount with no exponent: "3e6" parses to Decimal('3E+6'), whose str() is "3E+6"; it is kept as
    3000000. Every limit written goes through this, so the server never returns an exponent."""
    return amount.quantize(Decimal(1)) if amount.as_tuple().exponent > 0 else amount


def check_limits(keys: list[str], limits: dict) -> None:
    """A budget names every category, and only those (spec §2.3)."""
    if set(limits) - set(keys):
        raise AppError("expenses_unknown_category", status_code=422)
    if set(keys) - set(limits):
        raise AppError("expenses_budget_incomplete", status_code=422)


async def write_limits(ctx: AppContext, currency: str, month: str, limits: dict[str, Decimal] | None) -> None:
    """Upsert the version at `month` (None turns the budget off from there) and drop every later one."""
    repo = ctx.repo(ExpenseBudget)
    await repo.find(ExpenseBudget.currency == currency, ExpenseBudget.from_month > month).delete()
    if limits is not None:
        limits = {k: plain_amount(v) for k, v in limits.items()}
    fields = {"limits": limits, "updated_at": utc_now()}
    row = await repo.find_one(ExpenseBudget.currency == currency, ExpenseBudget.from_month == month)
    if row is None:
        try:
            await repo.insert(currency=currency, from_month=month, **fields)
            return
        except DuplicateKeyError:
            # A concurrent write inserted it first; this one, the later, overwrites it.
            row = await repo.find_one(ExpenseBudget.currency == currency, ExpenseBudget.from_month == month)
    await repo.update(str(row.id), to_mongo(fields))
