import re
import unicodedata
from datetime import UTC, date, datetime, timedelta
from typing import Literal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, tool

from .ledger import month_of, month_range, previous_month, totals
from .models import Amount, Currency, Expense, ExpenseTitle, Month, to_mongo, to_out

# ponytail: the seven defaults until Task 3 swaps this for the user's own categories (CategoryRef).
Category = Literal["food", "transport", "shopping", "bills", "entertainment", "health", "other"]
_CURRENCY = (
    " currency is the ISO 4217 code of the currency the user named in this message."
    " currency_evidence is the amount with its currency exactly as the user typed it, such as"
    ' "$14", "14 usd", "14 dollars", "50.000d" or "50k dong", or the user\'s own answer when you'
    " asked which currency. A currency is named only by its sign, its code or its name: a trailing"
    " k means thousand, not a currency, and what you know about the user is not something they"
    " typed. If this message names no currency, do not call this tool: ask the user which"
    " currency -- never guess -- then call it with their answer as currency_evidence."
    " The result ask_currency means the same: ask."
)
_DAY = " spent_on is the user's local date, YYYY-MM-DD; never a future date; leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."


def _plain(text: str) -> str:
    # Case, diacritics and spacing do not count: "50.000 Dong" with a stroke and "50.000 dong" are one quote.
    folded = unicodedata.normalize("NFKD", text.casefold().replace("đ", "d"))
    return " ".join("".join(c for c in folded if not unicodedata.combining(c)).split())


# Over _plain(evidence): a sign or a word for a currency. k is thousand, not a currency.
# A d-sign may follow a digit or digit+k (50kd). Codes are not here: _names_currency accepts only
# the code of the currency being logged, after a non-letter or digit+k (50kvnd, 14USD).
_NAMES_A_CURRENCY = re.compile(
    r"[$€£¥₫₩₹฿]"
    r"|(?:(?<=\d)|(?<=\dk))\s?(?:d|do|do la|dola)\b"  # 50.000d, 50kd, 14 do (keyboards without the stroke)
    r"|\b(?:dollars?|bucks|euros?|pounds?|quid|yen|yuan|rmb|dong|won|rupees?|rupiah|baht|ringgit|pesos?|francs?)\b"
)


def _names_currency(evidence: str, message: str | None, currency: str) -> bool:
    # ponytail: the marker is not reconciled with `currency` ("$14" + VND passes); add a sign->code
    # map if a slip ever shows. Words are not reconciled either: a digit then "d" ("3d printer") and
    # "won" in "I won 50" pass, but each needs an unusual quote; reconcile words with `currency`
    # like the code check, or use the sign->code map.
    # ponytail: the haystack is this message only (spec section 2); widen to this conversation's user
    # lines (run_turn already holds history) if re-asking on every "30k" proves too noisy.
    plain = _plain(evidence)
    if message is not None and plain not in _plain(message):
        return False  # not what the user typed
    # A code counts only when it is the currency being logged ("KFC", "ATM" and "500 THB" for VND are not).
    return bool(
        _NAMES_A_CURRENCY.search(plain)
        or re.search(rf"(?:(?<![a-z])|(?<=\dk)){re.escape(currency.casefold())}(?![a-z])", plain)
    )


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
    currency_evidence: str,
    title: ExpenseTitle,
    category: Category,
    spent_on: date | None = None,
) -> dict:
    if not _names_currency(currency_evidence, ctx.user_message, currency):
        return {"error": "ask_currency"}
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
    if await ctx.repo(Expense).delete(expense_id) is None:
        return {"error": "not_found"}
    return {"deleted": expense_id}


TOOLS = [expenses_log, expenses_list, expenses_summary, expenses_update, expenses_delete]
