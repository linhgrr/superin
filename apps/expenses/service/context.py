from server.sdk import AppContext, ContextList, span

from .accounts import user_accounts
from .categories import spoken_name, user_categories
from .goals import user_goals
from .loans import order_loans, remaining, user_loans
from .period import period_of, period_range, previous_month
from .settings import read_start_day
from .tools import currency_counts


async def _month_line(ctx: AppContext) -> str:
    """15; 2026-11 = 2026-11-15..2026-12-14; 2026-10 = 2026-10-15..2026-11-14. The start day alone without a zone."""
    start_day = await read_start_day(ctx)
    # Read at call time, so a test that patches tools._today also moves this line.
    from .tools import _today

    today = _today(ctx)
    if today is None:
        return str(start_day)
    this = period_of(today, start_day)
    parts = [str(start_day)]
    for month in (this, previous_month(this)):
        days = span(*period_range(month, start_day))
        parts.append(f"{month} = {days['from_day']}..{days['to_day']}")
    return "; ".join(parts)


async def expenses_context(ctx: AppContext) -> list[ContextList]:
    """Expenses' preloaded lists (tool contract v2 §5.2): the ids its tools take, in each list tool's order, with no
    balances or running totals, so an expense logged this turn leaves the block (and the prefix cache) as it was,
    but for the currency counts (capture smarts spec §1)."""
    categories = await user_categories(ctx)
    accounts = await user_accounts(ctx)
    funds = await user_goals(ctx)
    loans = [r for r in order_loans(await user_loans(ctx)) if remaining(r) > 0]
    return [
        # Pay-period spec §4.3: what a month key means for this user. It changes only with the setting or a new month,
        # a rare prefix-cache miss like the currencies line. First, so a full block cuts it last.
        ContextList(
            "expenses month",
            "start day; this month key = from..to; last month key = from..to",
            (await _month_line(ctx),),
            "expenses.month_start_set",
        ),
        # Raw counts the model judges the currency from (capture smarts spec §1); near the top, so a full block cuts it
        # late.
        # The one list a logged expense can change, accepted: the block sits right before the time line, which
        # changes every turn anyway.
        ContextList(
            "expenses currencies",
            "code count, of the last 20 expenses",
            tuple(f"{code} {n}" for code, n in await currency_counts(ctx)),
            "expenses.list",
        ),
        # A default the user renamed reads food: Xe, so the model never takes a key for a name.
        ContextList(
            "expenses categories",
            "key: name",
            tuple(f"{r.key}: {spoken_name(r)}" for r in categories),
            "expenses.categories",
        ),
        ContextList(
            "expenses accounts",
            "id: name, currency",
            tuple(f"{r.id}: {r.name} ({r.currency})" for r in accounts),
            "expenses.accounts",
        ),
        ContextList(
            "expenses funds",
            "id: name, currency",
            tuple(f"{r.id}: {r.name} ({r.currency})" for r in funds),
            "expenses.funds",
        ),
        ContextList(
            # The amount lent changes only when the loan is edited, unlike what remains, which every repayment moves:
            # it tells two loans to one person apart without a repayment changing the block.
            "expenses open loans",
            "id: person (direction, amount lent, currency)",
            tuple(f"{r.id}: {r.person} ({r.direction}, {r.amount:f}, {r.currency})" for r in loans),
            "expenses.loans",
        ),
    ]
