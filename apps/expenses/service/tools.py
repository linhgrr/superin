import re
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, AppError, tool

from .budgets import active_limits, versions, write_limits
from .categories import (
    DEFAULTS,
    create_category,
    delete_category,
    find_category,
    update_category,
    user_categories,
)
from .categories import plain as _plain
from .ledger import month_budgets, month_of, month_range, previous_month, totals
from .models import (
    Amount,
    CategoryEmoji,
    CategoryIn,
    CategoryName,
    CategoryRef,
    Currency,
    CurrencyBudget,
    Expense,
    ExpenseCategory,
    ExpenseTitle,
    Limit,
    Month,
    to_mongo,
    to_out,
)

_CURRENCY = (
    " Pass currency and currency_evidence only when the user named a currency in this message:"
    " currency is its ISO 4217 code and currency_evidence the amount with its currency exactly as"
    ' the user typed it, such as "$14", "14 usd", "14 dollars", "50.000d" or "50k dong", or the'
    " user's own answer when you asked which currency. A currency is named only by its sign, its"
    " code or its name: a trailing k means thousand, not a currency, and what you know about the"
    " user is not something they typed -- never guess one. When the message names none, leave both"
    " out: the server logs it in the currency all of the user's recent expenses are in, and the"
    " result says currency_assumed. The result ask_currency means their recent expenses do not"
    " settle it: ask which currency with an open question naming the options in used (such as"
    ' "VND or USD?"), never a yes/no question, then call again with their answer as currency_evidence.'
)
_DAY = " spent_on is the user's local date, YYYY-MM-DD; never a future date; leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."


_CATEGORY = (
    " category is the user's category: its key or its name from expenses.categories. When none"
    " fits, the result is unknown_category with the user's categories: pick one of them, or ask the"
    " user whether to create one -- never create one they did not ask for."
)


def _category_row(row: ExpenseCategory) -> dict:
    # A default the user never renamed speaks its English label; the model talks in the user's language anyway.
    label = next((v for k, v in DEFAULTS.items() if k == row.key), row.key)
    return {"key": row.key, "name": row.name or label, "emoji": row.emoji, "is_default": row.key in DEFAULTS}


async def _resolve(ctx: AppContext, text: str) -> tuple[ExpenseCategory | None, dict | None]:
    rows = await user_categories(ctx)
    row = find_category(rows, text)
    return row, None if row else {"error": "unknown_category", "categories": [_category_row(r) for r in rows]}


def _error(e: AppError) -> dict:
    return {"error": e.code.removeprefix("expenses_")}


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


# How many of the user's latest expenses decide the currency an unnamed amount is in.
USUAL_CURRENCY_OF = 20


async def _recent_currencies(ctx: AppContext) -> list[str]:
    """The currencies of the user's latest expenses, most used first; a tie goes to the most recent."""
    rows = await ctx.repo(Expense).find().sort(-Expense.id).limit(USUAL_CURRENCY_OF).to_list()
    counts: dict[str, int] = {}
    for r in rows:  # newest first, so dict order breaks ties by recency
        counts[r.currency] = counts.get(r.currency, 0) + 1
    return sorted(counts, key=lambda code: -counts[code])


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _row(expense: Expense) -> dict:
    return to_out(expense).model_dump(mode="json")


async def _card(ctx: AppContext, expense: Expense, event: str, category: ExpenseCategory | None) -> dict:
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
    limits = active_limits(await versions(ctx, expense.currency), expense.currency, month_of(expense.spent_on))
    return {
        "app_id": "expenses",
        "title": expense.title,
        "params": {
            "expenseId": str(expense.id),
            "amount": f"{expense.amount:f}",
            "currency": expense.currency,
            "category": expense.category,
            "categoryName": (category.name if category else None) or "",
            "categoryEmoji": (category.emoji if category else None) or "",
            "spentOn": expense.spent_on.isoformat(),
            "monthTotal": f"{month_total:f}",
            "monthLimit": "" if limits is None else f"{limits.get(expense.category, Decimal(0)):f}",
            "event": event,
        },
    }


def _month(ctx: AppContext, month: str | None) -> str | None:
    if month is not None:
        return month
    today = _today(ctx)
    return month_of(today) if today else None


@tool(
    "expenses.log",
    'Log one expense the user made. amount is a decimal string such as "14.50".' + _CURRENCY + _DAY + _CATEGORY,
)
async def expenses_log(
    ctx: AppContext,
    amount: Amount,
    title: ExpenseTitle,
    category: CategoryRef,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    spent_on: date | None = None,
) -> dict:
    named = (
        currency is not None
        and currency_evidence is not None
        and _names_currency(currency_evidence, ctx.user_message, currency)
    )
    if not named:
        # Not typed, so not the model's pick either: the currency every recent expense is in, else ask.
        used = await _recent_currencies(ctx)
        if len(used) != 1:
            return {"error": "ask_currency", "used": used}
        currency = used[0]
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    day = spent_on or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    expense = await ctx.repo(Expense).insert(
        amount=amount, currency=currency, title=title, category=row.key, spent_on=day
    )
    out = _row(expense)
    if not named:
        out["currency_assumed"] = True
    out["display"] = await _card(ctx, expense, "logged", row)
    return out


@tool(
    "expenses.list",
    "List the user's expenses, newest day first. category narrows it to one category (key or name)."
    " limit is capped at 50." + _MONTH,
    read_only=True,
)
async def expenses_list(
    ctx: AppContext, month: Month | None = None, category: CategoryRef | None = None, limit: int = 20
) -> list[dict] | dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    start, end = month_range(month)
    clauses = [Expense.spent_on >= start, Expense.spent_on < end]
    if category is not None:
        row, missing = await _resolve(ctx, category)
        if missing:
            return missing
        clauses.append(Expense.category == row.key)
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
    " Leave out what stays the same." + _CATEGORY,
)
async def expenses_update(
    ctx: AppContext,
    expense_id: str,
    amount: Amount | None = None,
    currency: Currency | None = None,
    title: ExpenseTitle | None = None,
    category: CategoryRef | None = None,
    spent_on: date | None = None,
) -> dict:
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    if category is not None:
        row, missing = await _resolve(ctx, category)
        if missing:
            return missing
        category = row.key
    given = {"amount": amount, "currency": currency, "title": title, "category": category, "spent_on": spent_on}
    fields = {k: v for k, v in given.items() if v is not None}
    repo = ctx.repo(Expense)
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        return {"error": "not_found"}
    out = _row(expense)
    out["display"] = await _card(ctx, expense, "updated", find_category(await user_categories(ctx), expense.category))
    return out


@tool("expenses.delete", "Delete an expense by its id (from expenses.list).")
async def expenses_delete(ctx: AppContext, expense_id: str) -> dict:
    if await ctx.repo(Expense).delete(expense_id) is None:
        return {"error": "not_found"}
    return {"deleted": expense_id}


@tool(
    "expenses.categories",
    "The user's expense categories in their order: key, name, emoji, and whether it is a default.",
    read_only=True,
)
async def expenses_categories(ctx: AppContext) -> list[dict]:
    return [_category_row(r) for r in await user_categories(ctx)]


@tool(
    "expenses.category_create",
    "Create an expense category. Only when the user asked for a new category or agreed to one you"
    " proposed. emoji is one emoji that fits it.",
)
async def expenses_category_create(ctx: AppContext, name: CategoryName, emoji: CategoryEmoji | None = None) -> dict:
    try:
        return _category_row(await create_category(ctx, CategoryIn(name=name, emoji=emoji)))
    except AppError as e:
        return _error(e)


@tool(
    "expenses.category_update",
    "Rename a category or change its emoji. category is its key or name; leave out what stays the same.",
)
async def expenses_category_update(
    ctx: AppContext, category: CategoryRef, name: CategoryName | None = None, emoji: CategoryEmoji | None = None
) -> dict:
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    try:
        body = CategoryIn(name=name if name is not None else row.name, emoji=emoji if emoji is not None else row.emoji)
        return _category_row(await update_category(ctx, row.key, body))
    except AppError as e:
        return _error(e)


@tool(
    "expenses.category_delete",
    "Delete a category; its expenses move to Other. Confirm with the user first. Other itself cannot be deleted.",
)
async def expenses_category_delete(ctx: AppContext, category: CategoryRef) -> dict:
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    try:
        gone = await delete_category(ctx, row.key)
    except AppError as e:
        return _error(e)
    return {"deleted": row.key, "moved_expenses": len(gone.moved_expense_ids)}


_BUDGET = (
    " A budget is per currency: a monthly limit for every one of the user's categories, 0 allowed."
    " It repeats every month; setting it for a month changes that month and the ones after, never earlier ones."
)


def _names(rows: list[ExpenseCategory]) -> dict[str, str]:
    return {r.key: _category_row(r)["name"] for r in rows}


def _named(budget: CurrencyBudget, names: dict[str, str]) -> dict:
    # Keys for the model to act on, names for it to speak.
    out = budget.model_dump(mode="json")
    for row in out["rows"]:
        row["name"] = names.get(row["category"], row["category"])
    if out["pace"]:
        out["pace"]["name"] = names.get(out["pace"]["category"], out["pace"]["category"])
    return out


def _budget_card(b: CurrencyBudget) -> dict:
    # Read only by Expenses' own ChatCard; openBudget is Content's key for landing on the editor.
    return {
        "app_id": "expenses",
        "title": b.currency,
        "params": {
            "currency": b.currency,
            "totalLimit": f"{b.total_limit:f}",
            "totalSpent": f"{b.total_spent:f}",
            "dailyLeft": "" if b.daily_left is None else f"{b.daily_left:f}",
            "fromMonth": b.from_month or "",
            "categoryCount": str(len(b.rows)),
            "openBudget": b.currency,
            "event": "budget_set",
        },
    }


async def _budget_of(ctx: AppContext, currency: str, month: str) -> CurrencyBudget | None:
    return next((b for b in await month_budgets(ctx, month, _today(ctx)) if b.currency == currency), None)


@tool(
    "expenses.budget",
    "The user's budgets for a month: per currency whether one is active, the total limit, spent and remaining,"
    " each category's limit, spending and projection, the amount left per day, and the category on pace to go"
    " over (pace). When none is active, suggested holds last month's spending per category. currency narrows"
    " it to one." + _MONTH,
    read_only=True,
)
async def expenses_budget(ctx: AppContext, currency: Currency | None = None, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    names = _names(await user_categories(ctx))
    found = [b for b in await month_budgets(ctx, month, _today(ctx)) if currency in (None, b.currency)]
    return {"month": month, "budgets": [_named(b, names) for b in found]}


@tool(
    "expenses.budget_set",
    "Set the user's budget in one currency. limits maps every category (key or name) to its monthly limit, a"
    ' decimal string such as "3000000".' + _BUDGET + " If any category is missing, nothing is saved and the"
    " result is confirm_suggestions with a suggested limit for each missing one: tell the user those numbers,"
    " apply what they change, then call again with every category. Never fill them in without the user." + _MONTH,
)
async def expenses_budget_set(
    ctx: AppContext, currency: Currency, limits: dict[CategoryRef, Limit], month: Month | None = None
) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    rows = await user_categories(ctx)
    chosen: dict[str, Decimal] = {}
    for text, amount in limits.items():
        row = find_category(rows, text)
        if row is None:
            return {"error": "unknown_category", "categories": [_category_row(r) for r in rows]}
        chosen[row.key] = amount
    missing = [r.key for r in rows if r.key not in chosen]
    if missing:
        # The server holds this line, not the description (wave-2 lesson): nothing half-set is ever saved.
        budget = await _budget_of(ctx, currency, month)
        if budget is None:
            known: dict = {}
        elif budget.active:
            known = {r.category: r.limit for r in budget.rows}
        else:
            known = budget.suggested or {}
        names = _names(rows)
        return {
            "error": "confirm_suggestions",
            "suggested": {k: f"{known.get(k, Decimal(0)):f}" for k in missing},
            "names": {k: names[k] for k in missing},
        }
    await write_limits(ctx, currency, month, chosen)
    budget = await _budget_of(ctx, currency, month)
    out = _named(budget, _names(rows))
    out["display"] = _budget_card(budget)
    return out


@tool(
    "expenses.budget_off",
    "Turn off the user's budget in one currency from a month on; earlier months keep theirs. Only when the"
    " user asked to." + _MONTH,
)
async def expenses_budget_off(ctx: AppContext, currency: Currency, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    if active_limits(await versions(ctx, currency), currency, month) is None:
        return {"error": "no_budget"}
    await write_limits(ctx, currency, month, None)
    return {"turned_off": currency, "from_month": month}


TOOLS = [
    expenses_log,
    expenses_list,
    expenses_summary,
    expenses_update,
    expenses_delete,
    expenses_categories,
    expenses_category_create,
    expenses_category_update,
    expenses_category_delete,
    expenses_budget,
    expenses_budget_set,
    expenses_budget_off,
]
