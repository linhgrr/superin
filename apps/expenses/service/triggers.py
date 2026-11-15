"""Expenses' pushes: the budget warnings and recap (budget spec section 5) and the loan due date (assets spec §6). The
scheduler calls each trigger in TRIGGERS every 15 minutes, in order; dedup by key, the daily quota and the per-app
switch are the platform's. Events carry data only: the clients word them (ExpensesAppEntry.notification)."""

from datetime import date, datetime, time, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, TriggerEvent

from .budgets import active_currencies, versions
from .categories import user_categories
from .ledger import ceil2, currency_budgets, per_day_left, totals
from .loans import remaining
from .models import CurrencyBudget, Expense, ExpenseCategory, ExpenseLoan
from .period import period_of
from .settings import read_start_day

# ponytail: a rollout gate per push type, not config (spec §6). An Android build that does not know a type shows it as
# an empty "Superin" notice (NotificationPresenter.kt), and the dedup key is claimed all the same, so that user never
# gets the real push. Add a type's name once the build that words it is live on the Play track in use: the budget types
# once the Phase 1 build is, expenses_loan_due once the Phase 2 build is. Delete the gate once no older build is in use.
LIVE_PUSH_TYPES: frozenset[str] = frozenset()

BUDGET_WARNINGS = frozenset({"expenses_budget_full", "expenses_budget_80", "expenses_budget_pace"})
RECAP = "expenses_weekly_recap"
BUDGET_TYPES = BUDGET_WARNINGS | {RECAP}
LOAN_DUE = "expenses_loan_due"

# Pushes wait for the user's day: none before 08:00 or from 21:00, local.
DAY_STARTS, DAY_ENDS = time(8), time(21)
RECAP_FROM = time(19)
SUNDAY = 6
# An expense this recent makes the user someone a weekly recap is for.
RECAP_LOOKBACK_DAYS = 14
WARN_AT = Decimal("0.8")
# A loan overdue longer than this sends nothing (plan 2 deviation 3): the platform's dedup row lives 365 days, and an
# event still emitted after it is gone would push again.
OVERDUE_HORIZON_DAYS = 364


def _local_now(tz: str) -> datetime:
    return datetime.now(ZoneInfo(tz))


def live(types) -> frozenset[str]:
    """Those of `types` that may go out. Read at call time, so a test's monkeypatch of the module global is seen."""
    return LIVE_PUSH_TYPES & frozenset(types)


def gated(events: list[TriggerEvent]) -> list[TriggerEvent]:
    return [e for e in events if e.type in LIVE_PUSH_TYPES]


def _kind(spent: Decimal, limit: Decimal, projected: Decimal | None) -> str | None:
    if spent >= limit:
        return "full"
    if spent >= WARN_AT * limit:
        return "80"
    if projected is not None and projected > limit:
        return "pace"
    return None


def _look(categories: dict[str, ExpenseCategory], key: str) -> tuple[str, str]:
    row = categories.get(key)
    return (row.name if row else None) or "", (row.emoji if row else None) or ""


def budget_warnings(
    budgets: list[CurrencyBudget], today: date, categories: dict[str, ExpenseCategory], start_day: int
) -> list[TriggerEvent]:
    """The current user month's full, 80% and pace warnings, full ones first: the daily quota stops the scan."""
    month = period_of(today, start_day)
    # Spec §1.3: a month cut on another day keys apart, so it can warn again; day-1 keys stay as they always were, so
    # nothing already sent goes out twice.
    suffix = "" if start_day == 1 else f"@{start_day}"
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
                key=f"budget:{month}{suffix}:{b.currency}:{r.category}:{slot}",
                type=f"expenses_budget_{kind}",
                params={
                    "currency": b.currency,
                    "category": r.category,
                    "categoryName": name,
                    "categoryEmoji": emoji,
                    "spent": f"{r.spent:f}",
                    "limit": f"{r.limit:f}",
                    "projectedOver": f"{ceil2(r.projected - r.limit):f}" if kind == "pace" else "",
                    "dailyLeft": f"{per_day_left(r.limit - r.spent, b.currency, today, start_day):f}",
                },
            )
            (full if kind == "full" else early).append(event)
    return full + early


async def _week(ctx: AppContext, first: date, last: date) -> tuple[dict[str, Decimal], dict[str, int]]:
    """Spent and expense count per currency, first..last inclusive. A week of rows: summed here."""
    # Fund expenses included: the week's spending is a total, not a budget figure (ruling 6).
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
    on = live(BUDGET_TYPES)
    if not on:
        return []  # every budget type is off: nothing is read
    if not ctx.timezone:
        return []
    now = _local_now(ctx.timezone)
    if not DAY_STARTS <= now.time() < DAY_ENDS:
        return []
    today = now.date()
    recap_open = RECAP in on and today.weekday() == SUNDAY and now.time() >= RECAP_FROM
    warnings_on = bool(on & BUDGET_WARNINGS)
    if not recap_open and not warnings_on:
        return []
    start_day = await read_start_day(ctx)
    month = period_of(today, start_day)
    budget_versions = await versions(ctx)
    if not recap_open and not active_currencies(budget_versions, month):
        return []  # no budget, no recap: the rest is not read (user_categories would seed defaults)
    rows = await user_categories(ctx)
    categories = {r.key: r for r in rows}
    # previous=[]: suggestions are for the editor, not for pushes. A fund's expenses are no budget's (spec §4.5).
    spent = await totals(ctx, month, start_day, budgeted=True)
    budgets = currency_budgets(month, start_day, [r.key for r in rows], spent, [], budget_versions, today)
    events = budget_warnings(budgets, today, categories, start_day) if warnings_on else []
    if recap_open:
        recap = await _recap(ctx, today, budgets, categories)
        if recap is not None:
            events.append(recap)
    return gated(events)


def loan_due_warnings(rows: list, today: date) -> list[TriggerEvent]:
    """Spec §6: one event per open loan whose due date has come, keyed by that date, so a new due date re-arms it.
    A loan logged with a past due date gets one on the first scan, which the client words as overdue. Nothing the day
    before, and nothing past the horizon (plan 2 deviation 3); the platform's dedup keeps the rest from repeating."""
    events = []
    for r in rows:
        if r.due is None or r.due > today or (today - r.due).days > OVERDUE_HORIZON_DAYS:
            continue
        left = remaining(r)
        if left <= 0:
            continue
        events.append(
            TriggerEvent(
                key=f"loan:{r.id}:{r.due.isoformat()}",
                type=LOAN_DUE,
                params={
                    "loanId": str(r.id),
                    "person": r.person,
                    "direction": r.direction,
                    "remaining": f"{left:f}",
                    "currency": r.currency,
                    "due": r.due.isoformat(),
                },
            )
        )
    return events


async def loan_due_events(ctx: AppContext) -> list[TriggerEvent]:
    if not live({LOAN_DUE}):
        return []  # off: nothing is read
    if not ctx.timezone:
        return []
    now = _local_now(ctx.timezone)
    if not DAY_STARTS <= now.time() < DAY_ENDS:
        return []
    today = now.date()
    # Due dates older than the horizon can never fire again (the dedup window), so the scan starts there. Settled
    # loans are not filtered here: what remains is derived from the repayments, not stored.
    earliest = today - timedelta(days=OVERDUE_HORIZON_DAYS)
    # The longest overdue first; the daily quota ends the scan once it is spent.
    rows = (
        await ctx.repo(ExpenseLoan)
        .find(ExpenseLoan.due >= earliest, ExpenseLoan.due <= today)
        .sort("due", "created_at")
        .to_list()
    )
    return gated(loan_due_warnings(rows, today))


# Due pushes first (spec §6): one the quota delays a day would come back as a wrong "1 day overdue", while a full
# warning a day late is still true. _scan_user runs triggers in this order and never interleaves them.
TRIGGERS = [loan_due_events, budget_events]
