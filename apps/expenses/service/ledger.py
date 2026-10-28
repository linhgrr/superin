import calendar
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

from server.sdk import AppContext

from .accounts import account_history, to_account_out, user_accounts
from .budgets import active_currencies, plain_amount, resolve, versions
from .categories import user_categories
from .goals import user_goals
from .incomes import income_totals
from .loans import LENT, order_loans, people_of, remaining, to_loan_out, user_loans
from .models import (
    AssetsOut,
    BudgetPace,
    BudgetRow,
    CategoryTotal,
    CurrencyBudget,
    CurrencyTotal,
    Expense,
    MonthFigures,
    MonthNet,
)


def month_range(month: str) -> tuple[date, date]:
    """[first day, first day of the next month) for a validated YYYY-MM."""
    year, mon = map(int, month.split("-"))
    return date(year, mon, 1), date(year + (mon == 12), mon % 12 + 1, 1)


def previous_month(month: str) -> str:
    year, mon = map(int, month.split("-"))
    return f"{year - (mon == 1)}-{(mon - 2) % 12 + 1:02d}"


def month_of(day: date) -> str:
    return f"{day:%Y-%m}"


# A fund's expense counts 0 toward a budget figure (spec §4.5). `fund` missing (a row from before plan 2) reads as
# null, so those rows count in full. A category spent only from funds sums to the int 0, which Beanie's
# DecimalAnnotation reads as Decimal(0): test_a_deleted_goals_expenses_stay_out_of_the_budget covers it. Should that
# ever be refused, use bson.Decimal128("0") here instead.
_BUDGET_AMOUNT = {"$cond": [{"$eq": [{"$ifNull": ["$fund", None]}, None]}, "$amount", 0]}


async def totals(ctx: AppContext, month: str, *, budgeted: bool = False) -> list[CurrencyTotal]:
    """Per currency: the month's total and its total per category, largest category first."""
    start, end = month_range(month)
    return await totals_between(ctx, start, end, budgeted=budgeted)


async def totals_between(ctx: AppContext, start: date, end: date, *, budgeted: bool = False) -> list[CurrencyTotal]:
    """`totals` over [start, end): any span of days (range-reads spec §2.2).

    One $group through the scoped repo. find(...).aggregate() puts the user_id + date
    filter in front as $match, so this stays per-user and stays correct past the
    500-row cap on the item list. $sum over Decimal128 is exact on Mongo 4.4.

    `budgeted` gives the budget's figures (spec §4.5, ruling 6): an expense paid from a fund counts 0, while every
    currency and category the month has spending in stays listed, so the currency chips do not change.
    """
    amount = _BUDGET_AMOUNT if budgeted else "$amount"
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .aggregate([{"$group": {"_id": {"currency": "$currency", "category": "$category"}, "total": {"$sum": amount}}}])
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


async def month_totals(ctx: AppContext, start: date, end: date) -> list[dict]:
    """[start, end)'s spending per calendar month and currency, oldest month first (range-reads spec §2.2)."""
    key = {"currency": "$currency", "month": {"$dateToString": {"format": "%Y-%m", "date": "$spent_on"}}}
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .aggregate([{"$group": {"_id": key, "total": {"$sum": "$amount"}}}])
        .to_list()
    )
    rows.sort(key=lambda r: (r["_id"]["month"], r["_id"]["currency"]))
    return [
        {"month": r["_id"]["month"], "currency": r["_id"]["currency"], "total": str(Decimal(str(r["total"])))}
        for r in rows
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
    also: Iterable[str] = (),
) -> list[CurrencyBudget]:
    """Every currency the month has spending in, last month had spending in, with an active budget, or in `also`:
    the month against its budget, or last month's spending as the suggestion (spec §2.4, plan 2 deviation 1).
    `keys` are the user's categories in their order; `today` is the user's local date, None off the
    current month or when unknown. The month read passes its figures' currencies in `also` (Phase 4 spec §2, ruling
    5), so an income-only month has its chip."""
    spent = {t.currency: t for t in current}
    before = {t.currency: t for t in previous}
    codes = set(spent) | set(before) | set(also)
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
    # Last month's figures, as month_budgets passes them: the budget's (owner proxy's review), so the editor's hint
    # agrees with the suggestion it sits beside. Only the user's categories, and only those with spending.
    before = _by_key(previous)
    previous_spent = {k: v for k, v in before.items() if k in keys and v > 0}
    if version is None or version.limits is None:
        return CurrencyBudget(
            currency=currency,
            active=False,
            total_limit=Decimal(0),
            total_spent=total_spent,
            remaining=Decimal(0),
            rows=[],
            suggested={k: ceil2(before.get(k, Decimal(0))) for k in keys},
            previous_spent=previous_spent,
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
        previous_spent=previous_spent,
    )


async def month_budgets(
    ctx: AppContext, month: str, today: date | None, also: Iterable[str] = ()
) -> list[CurrencyBudget]:
    """currency_budgets over the user's data, fund expenses left out (spec §4.5, ruling 6): the ring, the bars, the
    pace and last month's suggestion are all the budget's figures. `also` as currency_budgets'."""
    keys = [r.key for r in await user_categories(ctx)]
    return currency_budgets(
        month,
        keys,
        await totals(ctx, month, budgeted=True),
        await totals(ctx, previous_month(month), budgeted=True),
        await versions(ctx),
        today,
        also,
    )


# Income-lite (Phase 4 spec §2): the month's four figures per currency.


def into_funds(goals: list, month: str) -> dict[str, Decimal]:
    """Σ the month's contributions, each signed, per goal currency: every goal, linked or not, each contribution by its
    own date. Only live goals are read, so a deleted goal's contributions leave with it and come back with its Undo.
    A currency with a contribution is listed even when they cancel out."""
    start, end = month_range(month)
    out: dict[str, Decimal] = {}
    for g in goals:
        for c in g.contributions:
            if start <= c.date < end:
                out[g.currency] = out.get(g.currency, Decimal(0)) + c.amount
    return out


def month_figures(
    income: dict[str, Decimal],
    every: list[CurrencyTotal],
    budgeted: list[CurrencyTotal],
    funds_in: dict[str, Decimal],
) -> list[MonthFigures]:
    """Per currency with an income, an expense or a contribution this month, by code: spent is the budget's figure
    (`budgeted`, a fund expense at 0), fund_spent the rest of `every`'s total (ruling 6), left = income - spent -
    into_funds. Every figure plain, so the wire never carries an exponent."""
    all_spent = {t.currency: t.total for t in every}
    spent = {t.currency: t.total for t in budgeted}
    zero = Decimal(0)
    out = []
    for code in sorted(set(income) | set(all_spent) | set(funds_in)):
        i, s, f = income.get(code, zero), spent.get(code, zero), funds_in.get(code, zero)
        out.append(
            MonthFigures(
                currency=code,
                income=plain_amount(i),
                spent=plain_amount(s),
                into_funds=plain_amount(f),
                left=plain_amount(i - s - f),
                fund_spent=plain_amount(all_spent.get(code, zero) - s),
            )
        )
    return out


async def figures_of(
    ctx: AppContext, month: str, *, every: list[CurrencyTotal] | None = None, goals: list | None = None
) -> list[MonthFigures]:
    """month_figures over the user's data: the month read's and expenses.summary's. A caller that already holds the
    month's totals or the user's goals passes them, so the hottest read does not query them twice (plan review 2)."""
    start, end = month_range(month)
    return month_figures(
        await income_totals(ctx, start, end),
        every if every is not None else await totals(ctx, month),
        await totals(ctx, month, budgeted=True),
        into_funds(goals if goals is not None else await user_goals(ctx), month),
    )


# Net worth (spec §2): the accounts by their snapshots, the loans by their repayments.


def value_at(history: list[tuple[date, Decimal]], day: date) -> Decimal | None:
    """An account's value at `day`: its latest snapshot dated <= day, or None before its first (spec §2)."""
    found = None
    for d, balance in history:  # oldest first
        if d > day:
            break
        found = balance
    return found


def loan_left_at(loan, day: date) -> Decimal | None:
    """A loan's remaining at `day` (spec §2): None before its date, else its amount less the repayments dated <= day."""
    if loan.date > day:
        return None
    return loan.amount - sum((r.amount for r in loan.repayments if r.date <= day), Decimal(0))


def net_at(accounts: list, history: dict[str, list[tuple[date, Decimal]]], day: date, loans=()) -> Decimal | None:
    """Assets minus debts at `day`: the accounts with a value by then, plus what is still lent and less what is still
    borrowed. None while no account has a value and no loan is dated by then; a settled loan still dates the point."""
    total, counted = Decimal(0), False
    for a in accounts:
        value = value_at(history.get(str(a.id), []), day)
        if value is not None:
            total += value if a.kind == "asset" else -value
            counted = True
    for loan in loans:
        left = loan_left_at(loan, day)
        if left is not None:
            total += left if loan.direction == LENT else -left
            counted = True
    return total if counted else None


def month_ends(today: date) -> list[tuple[str, date]]:
    """Months M-11..M, oldest first, each with its last day; M's is today (spec §2)."""
    months = [month_of(today)]
    for _ in range(11):
        months.insert(0, previous_month(months[0]))
    return [(m, today if m == months[-1] else month_range(m)[1] - timedelta(days=1)) for m in months]


@dataclass(frozen=True)
class NetFigures:
    net: Decimal
    assets_total: Decimal
    debts_total: Decimal
    change_vs_last_month: Decimal | None
    months: list[MonthNet]


def net_figures(accounts: list, history: dict[str, list[tuple[date, Decimal]]], today: date, loans=()) -> NetFigures:
    """One currency's figures (spec §2): today's from the stored balances and each loan's remaining, the 12 points from
    the snapshots and the repayments dated by each month's end."""
    # The hero's figures come from the stored balances, and the last point from the snapshots as of `today`. They
    # differ only when a snapshot is dated after the request's `today` (a write allows UTC today + 1, so a client a
    # time zone behind can read a day earlier than one written ahead); that slack is accepted, for repayments too.
    lent = sum((remaining(loan) for loan in loans if loan.direction == LENT), Decimal(0))
    borrowed = sum((remaining(loan) for loan in loans if loan.direction != LENT), Decimal(0))
    assets = sum((a.balance for a in accounts if a.kind == "asset"), Decimal(0)) + lent
    debts = sum((a.balance for a in accounts if a.kind != "asset"), Decimal(0)) + borrowed
    points = [MonthNet(month=m, net=net_at(accounts, history, end, loans)) for m, end in month_ends(today)]
    net = assets - debts
    last_month = points[-2].net
    return NetFigures(net, assets, debts, None if last_month is None else net - last_month, points)


def asset_currencies(accounts: list, loans=()) -> list[str]:
    """Every currency with an account or a loan, settled ones too: most rows first, then A-Z (spec §3)."""
    counts: dict[str, int] = {}
    for row in [*accounts, *loans]:
        counts[row.currency] = counts.get(row.currency, 0) + 1
    return sorted(counts, key=lambda code: (-counts[code], code))


def pick_currency(codes: list[str], requested: str | None) -> str | None:
    if requested in codes:
        return requested
    return codes[0] if codes else None


async def assets_out(ctx: AppContext, currency: str | None, today: date) -> AssetsOut:
    """GET /assets: one currency's view, the requested one if the user has it."""
    rows = await user_accounts(ctx)
    loans = await user_loans(ctx)
    codes = asset_currencies(rows, loans)
    chosen = pick_currency(codes, currency)
    mine = [r for r in rows if r.currency == chosen]
    theirs = [loan for loan in loans if loan.currency == chosen]
    f = net_figures(mine, await account_history(ctx), today, theirs)
    return AssetsOut(
        currencies=codes,
        currency=chosen,
        net=f.net,
        assets_total=f.assets_total,
        debts_total=f.debts_total,
        change_vs_last_month=f.change_vs_last_month,
        months=f.months,
        accounts=[to_account_out(r) for r in mine],
        loans=[to_loan_out(loan) for loan in order_loans(theirs)],
        people=people_of(loans),
    )


@dataclass(frozen=True)
class CurrencyNet:
    currency: str
    accounts: list
    figures: NetFigures
    # This currency's loans, in order_loans' order.
    loans: list


async def net_worth(ctx: AppContext, today: date) -> list[CurrencyNet]:
    """Every currency's figures, in asset_currencies' order: the tools' read."""
    rows = await user_accounts(ctx)
    loans = await user_loans(ctx)
    history = await account_history(ctx)
    out = []
    for code in asset_currencies(rows, loans):
        mine = [r for r in rows if r.currency == code]
        theirs = order_loans([loan for loan in loans if loan.currency == code])
        out.append(CurrencyNet(code, mine, net_figures(mine, history, today, theirs), theirs))
    return out
