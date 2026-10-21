import calendar
from datetime import date
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

from server.sdk import AppContext

from .budgets import active_currencies, resolve, versions
from .categories import user_categories
from .models import BudgetPace, BudgetRow, CategoryTotal, CurrencyBudget, CurrencyTotal, Expense


def month_range(month: str) -> tuple[date, date]:
    """[first day, first day of the next month) for a validated YYYY-MM."""
    year, mon = map(int, month.split("-"))
    return date(year, mon, 1), date(year + (mon == 12), mon % 12 + 1, 1)


def previous_month(month: str) -> str:
    year, mon = map(int, month.split("-"))
    return f"{year - (mon == 1)}-{(mon - 2) % 12 + 1:02d}"


def month_of(day: date) -> str:
    return f"{day:%Y-%m}"


async def totals(ctx: AppContext, month: str) -> list[CurrencyTotal]:
    """Per currency: the month's total and its total per category, largest category first.

    One $group through the scoped repo. find(...).aggregate() puts the user_id + date
    filter in front as $match, so this stays per-user and stays correct past the
    500-row cap on the item list. $sum over Decimal128 is exact on Mongo 4.4.
    """
    start, end = month_range(month)
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .aggregate(
            [{"$group": {"_id": {"currency": "$currency", "category": "$category"}, "total": {"$sum": "$amount"}}}]
        )
        .to_list()
    )
    by_currency: dict[str, list[CategoryTotal]] = {}
    for row in rows:
        key = row["_id"]
        by_currency.setdefault(key["currency"], []).append(CategoryTotal(category=key["category"], total=row["total"]))
    return [
        CurrencyTotal(
            currency=currency,
            total=sum((c.total for c in cats), Decimal(0)),
            by_category=sorted(cats, key=lambda c: c.total, reverse=True),
        )
        for currency, cats in sorted(by_currency.items())
    ]


# ISO 4217 currencies with no minor unit. ponytail: a fixed list; one missing here only shows two decimals.
_ZERO_DECIMAL = frozenset(
    [
        "BIF",
        "CLP",
        "DJF",
        "GNF",
        "ISK",
        "JPY",
        "KMF",
        "KRW",
        "PYG",
        "RWF",
        "UGX",
        "UYI",
        "VND",
        "VUV",
        "XAF",
        "XOF",
        "XPF",
    ]
)
# Before this day of the month there is too little spending to project from (spec §2.4).
PACE_FROM_DAY = 7


def minor_unit(currency: str) -> Decimal:
    return Decimal(1) if currency in _ZERO_DECIMAL else Decimal("0.01")


def days_in(month: str) -> int:
    year, mon = map(int, month.split("-"))
    return calendar.monthrange(year, mon)[1]


def per_day_left(left: Decimal, currency: str, today: date) -> Decimal:
    """What is left (never below 0) over the month's remaining days, today included, floored to the minor unit."""
    days = days_in(month_of(today)) - today.day + 1
    return (max(left, Decimal(0)) / days).quantize(minor_unit(currency), ROUND_FLOOR)


def ceil2(amount: Decimal) -> Decimal:
    """Up to two significant digits (spec §2.4): 2,740,000 -> 2,800,000; 14.37 -> 15; 0 stays 0."""
    if amount <= 0:
        return Decimal(0)
    quantum = Decimal(1).scaleb(amount.adjusted() - 1)
    # Quantize to at least units, so 2.8E+6 is written 2800000, and to at most cents, so 0.05 is not 0.050.
    rounded = (amount / quantum).to_integral_value(ROUND_CEILING) * quantum
    return rounded.quantize(max(min(quantum, Decimal(1)), Decimal("0.01")))


def currency_budgets(
    month: str,
    keys: list[str],
    current: list[CurrencyTotal],
    previous: list[CurrencyTotal],
    budget_versions: list,
    today: date | None,
) -> list[CurrencyBudget]:
    """Every currency the month has spending in, last month had spending in, or with an active budget:
    the month against its budget, or last month's spending as the suggestion (spec §2.4, plan 2 deviation 1).
    `keys` are the user's categories in their order; `today` is the user's local date, None off the
    current month or when unknown."""
    spent = {t.currency: t for t in current}
    before = {t.currency: t for t in previous}
    codes = set(spent) | set(before)
    codes |= active_currencies(budget_versions, month)
    return [
        _currency_budget(
            month, keys, code, spent.get(code), before.get(code), resolve(budget_versions, code, month), today
        )
        for code in sorted(codes)
    ]


def _by_key(total: CurrencyTotal | None) -> dict[str, Decimal]:
    return {c.category: c.total for c in total.by_category} if total else {}


def _currency_budget(month, keys, currency, total, previous, version, today) -> CurrencyBudget:
    total_spent = total.total if total else Decimal(0)
    spent = _by_key(total)
    if version is None or version.limits is None:
        before = _by_key(previous)
        return CurrencyBudget(
            currency=currency,
            active=False,
            total_limit=Decimal(0),
            total_spent=total_spent,
            remaining=Decimal(0),
            rows=[],
            suggested={k: ceil2(before.get(k, Decimal(0))) for k in keys},
        )
    unit = minor_unit(currency)
    limits = {k: version.limits.get(k, Decimal(0)) for k in keys}
    total_limit = sum(limits.values(), Decimal(0))
    remaining = total_limit - total_spent
    current = today is not None and month_of(today) == month
    days = days_in(month)
    projecting = current and today.day >= PACE_FROM_DAY
    rows = [
        BudgetRow(
            category=k,
            limit=limits[k],
            spent=spent.get(k, Decimal(0)),
            projected=(spent.get(k, Decimal(0)) / today.day * days).quantize(unit) if projecting else None,
        )
        for k in keys
    ]
    # A row already over shows "Over X" itself, so the pace is among the rows still within their limit.
    overs = [
        r for r in rows if r.projected is not None and r.limit > 0 and r.spent <= r.limit and r.projected > r.limit
    ]
    worst = max(overs, key=lambda r: r.projected - r.limit, default=None)
    return CurrencyBudget(
        currency=currency,
        active=True,
        from_month=version.from_month,
        total_limit=total_limit,
        total_spent=total_spent,
        remaining=remaining,
        rows=rows,
        daily_left=per_day_left(remaining, currency, today) if current else None,
        # A forecast, said as "~1.3M": two significant digits, rounded up.
        pace=BudgetPace(category=worst.category, over=ceil2(worst.projected - worst.limit)) if worst else None,
    )


async def month_budgets(
    ctx: AppContext,
    month: str,
    today: date | None,
    current: list[CurrencyTotal] | None = None,
    previous: list[CurrencyTotal] | None = None,
) -> list[CurrencyBudget]:
    """currency_budgets over the user's data. A caller that already summed the months passes them."""
    keys = [r.key for r in await user_categories(ctx)]
    return currency_budgets(
        month,
        keys,
        current if current is not None else await totals(ctx, month),
        previous if previous is not None else await totals(ctx, previous_month(month)),
        await versions(ctx),
        today,
    )
