"""Budget pushes (spec section 5). The scheduler calls budget_events every 15 minutes; dedup by key, the
daily quota and the per-app switch are the platform's. Events carry data only: the
clients word them (ExpensesAppEntry.notification)."""

from datetime import date, datetime, time, timedelta
from decimal import ROUND_FLOOR, Decimal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, TriggerEvent

from .budgets import active_currencies, versions
from .categories import user_categories
from .ledger import ceil2, currency_budgets, days_in, minor_unit, month_of, totals
from .models import CurrencyBudget, Expense, ExpenseCategory

# ponytail: a rollout switch, not config (spec §7). Android builds before plan 3 have no
# ExpensesAppEntry.notification, so an expenses_budget_* push shows there as an empty "Superin"
# notice, and its dedup key is claimed all the same: that user never gets the month's real warning.
# Flip to True once the Android build with ExpensesAppEntry.notification is live on the Play track
# in use; delete the switch once no older build is in use.
BUDGET_PUSHES = False

# Pushes wait for the user's day: none before 08:00 or from 21:00, local.
DAY_STARTS, DAY_ENDS = time(8), time(21)
RECAP_FROM = time(19)
SUNDAY = 6
# An expense this recent makes the user someone a weekly recap is for.
RECAP_LOOKBACK_DAYS = 14
WARN_AT = Decimal("0.8")


def budget_pushes_on() -> bool:
    # Read at call time, so a test's monkeypatch of the module global is seen.
    return BUDGET_PUSHES


def _kind(spent: Decimal, limit: Decimal, projected: Decimal | None) -> str | None:
    if spent >= limit:
        return "full"
    if spent >= WARN_AT * limit:
        return "80"
    if projected is not None and projected > limit:
        return "pace"
    return None


def _per_day(left: Decimal, currency: str, today: date) -> str:
    days = days_in(month_of(today)) - today.day + 1
    return f"{(max(left, Decimal(0)) / days).quantize(minor_unit(currency), ROUND_FLOOR):f}"


def _look(categories: dict[str, ExpenseCategory], key: str) -> tuple[str, str]:
    row = categories.get(key)
    return (row.name if row else None) or "", (row.emoji if row else None) or ""


def budget_warnings(
    budgets: list[CurrencyBudget], today: date, categories: dict[str, ExpenseCategory]
) -> list[TriggerEvent]:
    """The current month's full, 80% and pace warnings, full ones first: the daily quota stops the scan."""
    month = month_of(today)
    full: list[TriggerEvent] = []
    early: list[TriggerEvent] = []
    for b in budgets:
        if not b.active:
            continue
        for r in b.rows:
            if r.limit <= 0:  # a plan to spend nothing there; the screen shows it as over
                continue
            kind = _kind(r.spent, r.limit, r.projected)
            if kind is None:
                continue
            name, emoji = _look(categories, r.category)
            slot = "full" if kind == "full" else "early"  # pace and 80% share one early warning a month
            event = TriggerEvent(
                key=f"budget:{month}:{b.currency}:{r.category}:{slot}",
                type=f"expenses_budget_{kind}",
                params={
                    "currency": b.currency,
                    "category": r.category,
                    "categoryName": name,
                    "categoryEmoji": emoji,
                    "spent": f"{r.spent:f}",
                    "limit": f"{r.limit:f}",
                    "projectedOver": f"{ceil2(r.projected - r.limit):f}" if kind == "pace" else "",
                    "dailyLeft": _per_day(r.limit - r.spent, b.currency, today),
                },
            )
            (full if kind == "full" else early).append(event)
    return full + early


async def _week(ctx: AppContext, first: date, last: date) -> tuple[dict[str, Decimal], dict[str, int]]:
    """Spent and expense count per currency, first..last inclusive. A week of rows: summed here."""
    rows = await ctx.repo(Expense).find(Expense.spent_on >= first, Expense.spent_on <= last).to_list()
    spent: dict[str, Decimal] = {}
    count: dict[str, int] = {}
    for e in rows:
        spent[e.currency] = spent.get(e.currency, Decimal(0)) + e.amount
        count[e.currency] = count.get(e.currency, 0) + 1
    return spent, count


async def _recap(
    ctx: AppContext, today: date, budgets: list[CurrencyBudget], categories: dict[str, ExpenseCategory]
) -> TriggerEvent | None:
    since = today - timedelta(days=RECAP_LOOKBACK_DAYS - 1)
    if await ctx.repo(Expense).find(Expense.spent_on >= since, Expense.spent_on <= today).count() == 0:
        return None
    monday = today - timedelta(days=today.weekday())
    week, week_count = await _week(ctx, monday, today)
    before, before_count = await _week(ctx, monday - timedelta(days=7), monday - timedelta(days=1))
    active = {b.currency: b for b in budgets if b.active}
    seen = sorted(set(week) | set(before), key=lambda c: (-week_count.get(c, 0), -before_count.get(c, 0), c))
    currency = next((c for c in seen if c in active), None) or next(iter(seen), None) or next(iter(active), None)
    if currency is None:
        return None
    budget = active.get(currency)
    near = None
    if budget is not None:
        ratios = [(r.spent / r.limit, r.category) for r in budget.rows if r.limit > 0 and r.spent >= WARN_AT * r.limit]
        near = max(ratios, default=None)
    name, _ = _look(categories, near[1]) if near else ("", "")
    iso = today.isocalendar()
    return TriggerEvent(
        key=f"recap:{iso.year}-W{iso.week:02d}",
        type="expenses_weekly_recap",
        params={
            "currency": currency,
            "weekSpent": f"{week.get(currency, Decimal(0)):f}",
            "previousWeekSpent": f"{before.get(currency, Decimal(0)):f}",
            "dailyLeft": f"{budget.daily_left:f}" if budget is not None and budget.daily_left is not None else "",
            "nearCategory": near[1] if near else "",
            "nearCategoryName": name,
            "nearPercent": str(int(near[0] * 100)) if near else "",
        },
        compose=False,  # templated: an AI-written push has no report path yet
    )


async def budget_events(ctx: AppContext) -> list[TriggerEvent]:
    if not budget_pushes_on():
        return []
    if not ctx.timezone:
        return []
    now = datetime.now(ZoneInfo(ctx.timezone))
    if not DAY_STARTS <= now.time() < DAY_ENDS:
        return []
    today = now.date()
    month = month_of(today)
    recap_open = today.weekday() == SUNDAY and now.time() >= RECAP_FROM
    budget_versions = await versions(ctx)
    if not recap_open and not active_currencies(budget_versions, month):
        return []  # no budget, no recap: the rest is not read (user_categories would seed defaults)
    rows = await user_categories(ctx)
    categories = {r.key: r for r in rows}
    # previous=[]: suggestions are for the editor, not for pushes.
    budgets = currency_budgets(month, [r.key for r in rows], await totals(ctx, month), [], budget_versions, today)
    events = budget_warnings(budgets, today, categories)
    if recap_open:
        recap = await _recap(ctx, today, budgets, categories)
        if recap is not None:
            events.append(recap)
    return events


TRIGGERS = [budget_events]
