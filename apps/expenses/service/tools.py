from datetime import UTC, date, datetime, timedelta
from zoneinfo import ZoneInfo

from server.sdk import AppContext, tool

from .ledger import month_of, month_range, previous_month, totals
from .models import Amount, Category, Currency, Expense, ExpenseTitle, Month, to_mongo, to_out

_CURRENCY = (
    " currency is the ISO 4217 code the user stated, or that a symbol in the message makes"
    " unambiguous (dollar sign = USD, euro sign = EUR, pound sign = GBP, yen sign = JPY,"
    " dong sign or a trailing d/dong = VND). If the user gave neither,"
    " ask them which currency before calling -- never guess."
)
_DAY = " spent_on is the user's local date, YYYY-MM-DD; never a future date; leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _row(expense: Expense) -> dict:
    return to_out(expense).model_dump(mode="json")


async def _card(ctx: AppContext, expense: Expense, event: str) -> dict:
    # Plugin-owned keys, read only by Expenses' own ChatCard (apps/expenses/ui). Data and
    # codes, never prose: the client words "This month on food" in the user's language.
    month_total = next(
        (
            cat.total
            for cur in await totals(ctx, month_of(expense.spent_on))
            if cur.currency == expense.currency
            for cat in cur.by_category
            if cat.category == expense.category
        ),
        expense.amount,
    )
    return {
        "app_id": "expenses",
        "title": expense.title,
        "params": {
            "expenseId": str(expense.id),
            "amount": f"{expense.amount:f}",
            "currency": expense.currency,
            "category": expense.category,
            "spentOn": expense.spent_on.isoformat(),
            "monthTotal": f"{month_total:f}",
            "event": event,
        },
    }


def _month(ctx: AppContext, month: str | None) -> str | None:
    if month is not None:
        return month
    today = _today(ctx)
    return month_of(today) if today else None


@tool("expenses.log", 'Log one expense the user made. amount is a decimal string such as "14.50".' + _CURRENCY + _DAY)
async def expenses_log(
    ctx: AppContext,
    amount: Amount,
    currency: Currency,
    title: ExpenseTitle,
    category: Category,
    spent_on: date | None = None,
) -> dict:
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    day = spent_on or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    expense = await ctx.repo(Expense).insert(
        amount=amount, currency=currency, title=title, category=category, spent_on=day
    )
    out = _row(expense)
    out["display"] = await _card(ctx, expense, "logged")
    return out


@tool(
    "expenses.list",
    "List the user's expenses, newest day first. category narrows it to one category. limit is capped at 50." + _MONTH,
    read_only=True,
)
async def expenses_list(
    ctx: AppContext, month: Month | None = None, category: Category | None = None, limit: int = 20
) -> list[dict] | dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    start, end = month_range(month)
    clauses = [Expense.spent_on >= start, Expense.spent_on < end]
    if category is not None:
        clauses.append(Expense.category == category)
    rows = await ctx.repo(Expense).find(*clauses).sort("-spent_on", "-_id").limit(max(1, min(limit, 50))).to_list()
    return [_row(r) for r in rows]


@tool(
    "expenses.summary",
    "The user's spending totals for a month: per currency, the month total and the total per category, plus"
    " the previous month's totals to compare with." + _MONTH,
    read_only=True,
)
async def expenses_summary(ctx: AppContext, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    previous = previous_month(month)
    return {
        "month": month,
        "totals": [t.model_dump(mode="json") for t in await totals(ctx, month)],
        "previous_month": previous,
        "previous_totals": [t.model_dump(mode="json") for t in await totals(ctx, previous)],
    }


@tool(
    "expenses.update",
    "Change an expense by its id (from expenses.list): any of amount, currency, title, category, spent_on."
    " Leave out what stays the same.",
)
async def expenses_update(
    ctx: AppContext,
    expense_id: str,
    amount: Amount | None = None,
    currency: Currency | None = None,
    title: ExpenseTitle | None = None,
    category: Category | None = None,
    spent_on: date | None = None,
) -> dict:
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    given = {"amount": amount, "currency": currency, "title": title, "category": category, "spent_on": spent_on}
    fields = {k: v for k, v in given.items() if v is not None}
    repo = ctx.repo(Expense)
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        return {"error": "not_found"}
    out = _row(expense)
    out["display"] = await _card(ctx, expense, "updated")
    return out


@tool("expenses.delete", "Delete an expense by its id (from expenses.list).")
async def expenses_delete(ctx: AppContext, expense_id: str) -> dict:
    if not await ctx.repo(Expense).delete(expense_id):
        return {"error": "not_found"}
    return {"deleted": expense_id}


TOOLS = [expenses_log, expenses_list, expenses_summary, expenses_update, expenses_delete]
