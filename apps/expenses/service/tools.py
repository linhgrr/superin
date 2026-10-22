import re
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from typing import Literal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, AppError, tool

from .accounts import ACCOUNT_TYPES, create_account, find_accounts, set_balance, to_account_out, user_accounts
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
from .goals import (
    add_to_goal,
    check_expense_fund,
    contributed,
    create_goal,
    find_goals,
    fund_names,
    fund_sums,
    goals_out,
    order_goals,
    resolve_account,
    to_goal_out,
    user_goals,
)
from .ledger import CurrencyNet, month_budgets, month_of, month_range, net_worth, previous_month, totals
from .loans import create_loan, find_loans, order_loans, remaining, repay, to_loan_out, user_loans
from .models import (
    AccountIn,
    AccountName,
    Amount,
    Balance,
    CategoryEmoji,
    CategoryIn,
    CategoryName,
    CategoryRef,
    Currency,
    CurrencyBudget,
    Day,
    Expense,
    ExpenseAccount,
    ExpenseCategory,
    ExpenseLoan,
    ExpenseTitle,
    GoalIn,
    GoalName,
    GoalNote,
    GoalOut,
    Limit,
    LoanIn,
    LoanNote,
    LoanPerson,
    Month,
    SignedAmount,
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

_NOT_A_BALANCE = " A remaining balance is not an expense; use expenses.balance_set."
_NOT_A_LOAN = (
    " Money lent to or borrowed from a person is not an expense; use expenses.lend, and expenses.repay for a repayment."
)
_NOT_A_FUND = (
    " Money put into a fund or taken back out of it is not an expense; use expenses.goal_add. Money spent from a fund"
    " is an expense: log it with fund."
)
_FUND = (
    ' fund is the fund the user paid it from, only when they said so ("mua do Tet 1tr5 tu quy Tet", "paid for it'
    ' from the trip fund"): its name or its id from expenses.goals. Leave it out otherwise -- never guess one. Such an'
    " expense stays out of the month's budget. The result unknown_fund lists the user's funds in that currency and"
    " logs nothing: ask which one they meant, or whether to log it without a fund. The result ambiguous_fund lists the"
    " matches with their ids: ask which one, then call again with its id."
)
_KEEPS_FUND = (
    " An expense paid from a fund keeps it; the result bad_fund means that fund is in another currency, so the"
    " currency stays."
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


def _row(expense: Expense, names: dict[str, str]) -> dict:
    """An expense as every expense tool answers it, its fund named (ruling 12)."""
    return to_out(expense, names).model_dump(mode="json")


async def _card(ctx: AppContext, expense: Expense, event: str, category: ExpenseCategory | None) -> dict:
    # Plugin-owned keys, read only by Expenses' own ChatCard (apps/expenses/ui). Data and
    # codes, never prose: the client words "This month on food" in the user's language.
    # A fund's expense is outside the budget (spec §4.5, ruling 7): its card has no limit line.
    month = month_of(expense.spent_on)
    from_fund = expense.fund is not None
    limits = None if from_fund else active_limits(await versions(ctx, expense.currency), expense.currency, month)
    # The budget's figure against the limit; without a limit, the category's whole month, as the list shows it.
    month_total = next(
        (
            cat.total
            for cur in await totals(ctx, month, budgeted=limits is not None)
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


async def _currency_or_ask(ctx: AppContext, currency: str | None, evidence: str | None) -> tuple[str, bool] | dict:
    """expenses.log's rule, which account_create shares (spec §5.1): the currency the user typed, else the one every
    recent expense is in, else {"error": "ask_currency"}. The bool says whether the user named it."""
    if currency is not None and evidence is not None and _names_currency(evidence, ctx.user_message, currency):
        return currency, True
    # Not typed, so not the model's pick either: the currency every recent expense is in, else ask.
    used = await _recent_currencies(ctx)
    if len(used) != 1:
        return {"error": "ask_currency", "used": used}
    return used[0], False


async def _fund_of(ctx: AppContext, text: str, currency: str) -> str | dict:
    """expenses.log's fund (spec §5.1, ruling 11): matched as expenses.goal_add matches a goal, among the user's funds
    in the expense's currency. Answers its id, or the error with the funds to ask about."""
    mine = [r for r in await user_goals(ctx) if r.currency == currency]
    found = find_goals(mine, text)
    if len(found) == 1:
        return str(found[0].id)
    return {
        "error": "ambiguous_fund" if found else "unknown_fund",
        "funds": [{"id": str(r.id), "name": r.name, "currency": r.currency} for r in found or mine],
    }


@tool(
    "expenses.log",
    'Log one expense the user made. amount is a decimal string such as "14.50".'
    + _CURRENCY
    + _DAY
    + _CATEGORY
    + _FUND
    + _NOT_A_BALANCE
    + _NOT_A_LOAN
    + _NOT_A_FUND,
)
async def expenses_log(
    ctx: AppContext,
    amount: Amount,
    title: ExpenseTitle,
    category: CategoryRef,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    spent_on: date | None = None,
    fund: GoalName | None = None,
) -> dict:
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    currency, named = picked
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    day = spent_on or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    paid_from = None
    if fund is not None:
        paid_from = await _fund_of(ctx, fund, currency)
        if isinstance(paid_from, dict):
            return paid_from
    expense = await ctx.repo(Expense).insert(
        amount=amount, currency=currency, title=title, category=row.key, spent_on=day, fund=paid_from
    )
    out = _row(expense, await fund_names(ctx))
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
    names = await fund_names(ctx)
    return [_row(r, names) for r in rows]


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
    " Leave out what stays the same." + _CATEGORY + _KEEPS_FUND,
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
    repo = ctx.repo(Expense)
    if currency is not None:
        # Its fund must be in the new currency (spec §1.2, ruling 3): the same check as the PATCH.
        before = await repo.get(expense_id)
        if before is None:
            return {"error": "not_found"}
        try:
            await check_expense_fund(ctx, before, before.fund, currency)
        except AppError as e:
            return _error(e)
    given = {"amount": amount, "currency": currency, "title": title, "category": category, "spent_on": spent_on}
    fields = {k: v for k, v in given.items() if v is not None}
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        return {"error": "not_found"}
    out = _row(expense, await fund_names(ctx))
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
    # The editor's per-row hint is not the model's to speak; `suggested` already carries last month (plan 2).
    out = budget.model_dump(mode="json", exclude={"previous_spent"})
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


_ACCOUNT = (
    " kind is asset (cash, a bank or e-wallet balance, savings, investments, property) or debt (a credit card, a"
    " loan). type is one of that kind's types; leave it out when unsure. balance is a decimal string such as"
    ' "12000000", at least 0; a debt\'s balance is what is owed.'
)
_AS_OF = " as_of is the user's local date the balance is from, YYYY-MM-DD; never a future date; leave it out for today."
_BALANCE = (
    " Use this, never expenses.log, when the user says what an account holds or owes now: a balance is not an"
    ' expense. "VCB con 12tr", "so du Momo 750k", "my balance is", "I have $500 in Chase now" all set a balance.'
)


def _account_row(row: ExpenseAccount) -> dict:
    return to_account_out(row).model_dump(mode="json")


def _net_row(n: CurrencyNet) -> dict:
    f = n.figures
    return {
        "currency": n.currency,
        "net": f"{f.net:f}",
        "assets_total": f"{f.assets_total:f}",
        "debts_total": f"{f.debts_total:f}",
        "change_vs_last_month": None if f.change_vs_last_month is None else f"{f.change_vs_last_month:f}",
        "accounts": [
            {
                "name": a.name,
                "kind": a.kind,
                "type": a.type,
                "balance": f"{a.balance:f}",
                "balance_date": a.balance_date.isoformat(),
            }
            for a in n.accounts
        ],
        # Open loans only (plan 2 deviation 7), in the view's order.
        "loans": [_loan_brief(loan) for loan in n.loans if remaining(loan) > 0],
    }


def _net_worth_card(n: CurrencyNet, event: str, account: ExpenseAccount | None) -> dict:
    # Spec §5.2: exactly these 8 params, "" for absent, read only by Expenses' own ChatCard. The title is data.
    f = n.figures
    return {
        "app_id": "expenses",
        "title": n.currency,
        "params": {
            "currency": n.currency,
            "net": f"{f.net:f}",
            "assetsTotal": f"{f.assets_total:f}",
            "debtsTotal": f"{f.debts_total:f}",
            "change": "" if f.change_vs_last_month is None else f"{f.change_vs_last_month:f}",
            "accountName": account.name if account else "",
            "accountBalance": f"{account.balance:f}" if account else "",
            "event": event,
        },
    }


def _net_today(ctx: AppContext) -> date:
    # A read needs no zone (plan 1 deviation 9): without one, the server's UTC date stands in.
    return _today(ctx) or datetime.now(UTC).date()


async def _card_after_write(ctx: AppContext, row: ExpenseAccount, event: str) -> dict:
    """The card after a write, or {"error": "account_not_found"} when the account vanished meanwhile."""
    n = next((n for n in await net_worth(ctx, _net_today(ctx)) if n.currency == row.currency), None)
    if n is None:
        return {"error": "account_not_found"}
    return _net_worth_card(n, event, row)


@tool(
    "expenses.net_worth",
    "The user's net worth per currency: what their asset accounts hold minus what their debt accounts owe, plus what"
    " people still owe the user (lent) and minus what the user still owes people (borrowed); loans lists the open"
    " ones. Also each account's balance and the day it is from, and the change since the end of last month."
    " Balances are only what the user set; nothing else moves them. currency picks which currency the card shows.",
    read_only=True,
)
async def expenses_net_worth(ctx: AppContext, currency: Currency | None = None) -> dict:
    nets = await net_worth(ctx, _net_today(ctx))
    if not nets:
        return {"currencies": []}
    shown = next((n for n in nets if n.currency == currency), nets[0])
    return {"currencies": [_net_row(n) for n in nets], "display": _net_worth_card(shown, "net_worth", None)}


@tool(
    "expenses.account_create",
    "Add an account the user keeps a balance for, with its balance now. Only when the user asked for a new account"
    " or agreed to one you proposed; never create one because a name was not found." + _ACCOUNT + _AS_OF + _CURRENCY,
)
async def expenses_account_create(
    ctx: AppContext,
    name: AccountName,
    kind: Literal["asset", "debt"],
    balance: Balance,
    type: Literal["cash", "bank", "ewallet", "savings", "investment", "property", "credit_card", "loan", "other"]
    | None = None,
    as_of: date | None = None,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
) -> dict:
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    code, named = picked
    if as_of is not None and _is_future(ctx, as_of):
        return {"error": "future_date"}
    day = as_of or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    # A missing type is other: "...bank" names are the model's to read, not the server's (spec §5.1).
    chosen = type or "other"
    if chosen not in ACCOUNT_TYPES[kind]:
        return {"error": "bad_account_type", "types": list(ACCOUNT_TYPES[kind])}
    try:
        row = await create_account(
            ctx,
            AccountIn(name=name, emoji=None, kind=kind, type=chosen, currency=code, balance=balance, as_of=day),
        )
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    if not named:
        out["currency_assumed"] = True
    card = await _card_after_write(ctx, row, "account_created")
    if "error" in card:
        return card
    out["display"] = card
    return out


@tool(
    "expenses.balance_set",
    "Set an account's balance as of a day; the amount is in the account's currency." + _BALANCE + " account is the"
    " account's name or its id. The result unknown_account lists the user's accounts: ask which one they meant, or"
    " whether to add it with expenses.account_create -- never create one unasked. The result ambiguous_account lists"
    " the matches with their ids: ask which one, then call again with its id. balance is a decimal string, at least"
    " 0." + _AS_OF,
)
async def expenses_balance_set(
    ctx: AppContext, account: AccountName, balance: Balance, as_of: date | None = None
) -> dict:
    rows = await user_accounts(ctx)
    found = find_accounts(rows, account)
    if not found:
        return {
            "error": "unknown_account",
            "accounts": [{"name": r.name, "kind": r.kind, "currency": r.currency} for r in rows],
        }
    if len(found) > 1:
        return {
            "error": "ambiguous_account",
            "accounts": [
                {"id": str(r.id), "name": r.name, "kind": r.kind, "currency": r.currency, "balance": f"{r.balance:f}"}
                for r in found
            ],
        }
    if as_of is not None and _is_future(ctx, as_of):
        return {"error": "future_date"}
    day = as_of or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await set_balance(ctx, found[0], balance, day)
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    card = await _card_after_write(ctx, row, "balance_set")
    if "error" in card:
        return card
    out["display"] = card
    return out


# Loans (spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_LOAN_DATE = " date is the user's local date, YYYY-MM-DD; never a future date; leave it out for today."
_LEND = (
    "Record money the user lent to a person or borrowed from one. It is not an expense, and it moves no account's"
    ' balance. direction is lent when the person owes the user ("cho Nam muon 500k", "Nam no toi 500k", "I lent Sam'
    ' $50") and borrowed when the user owes the person ("muon Lan 2tr", "I borrowed $200 from Sam"). person is the'
    ' name as the user said it. amount is a decimal string such as "500000".'
    + _LOAN_DATE
    + " due is the day the user said it is to be paid back, YYYY-MM-DD; leave it out when they named none. note is"
    " anything else they said about it; leave it out when there is nothing."
)
_REPAY = (
    "Record that a loan was paid back, in part or in full: the person paid the user back, or the user paid the"
    ' person back ("Nam tra 200k roi", "da tra Lan 1tr", "Sam paid me back $50"). person_or_id is the person\'s'
    " name or a loan's id from expenses.loans. amount is a decimal string in the loan's currency; leave it out when"
    " everything that remains was paid."
    + _LOAN_DATE
    + " The result unknown_loan lists the open loans: ask which one they meant, or whether to record a new one with"
    " expenses.lend. The result ambiguous_loan lists that person's open loans with their ids: ask which one, never"
    " guess, then call again with its id. The result repay_over gives what remains: tell the user, never record more."
)
_LOANS = (
    "The user's loans: what each person owes the user (lent) and what the user owes each person (borrowed), what"
    " remains of each, its repayments and its due date. Open loans only, unless include_settled. person narrows the"
    " list to that person's loans."
)


def _loan_row(row: ExpenseLoan) -> dict:
    return to_loan_out(row).model_dump(mode="json")


def _loan_brief(row: ExpenseLoan) -> dict:
    """A loan in an unknown_loan or ambiguous_loan answer: enough to ask which one, and its id to call again with."""
    return {
        "id": str(row.id),
        "person": row.person,
        "direction": row.direction,
        "remaining": f"{remaining(row):f}",
        "currency": row.currency,
        "due": None if row.due is None else row.due.isoformat(),
    }


def _loan_card(row: ExpenseLoan, event: str) -> dict:
    # Spec §5.2: exactly these 8 params, "" for absent, read only by Expenses' own ChatCard. The title is the person's
    # name: data, not prose.
    return {
        "app_id": "expenses",
        "title": row.person,
        "params": {
            "loanId": str(row.id),
            "person": row.person,
            "direction": row.direction,
            "amount": f"{row.amount:f}",
            "remaining": f"{remaining(row):f}",
            "currency": row.currency,
            "due": "" if row.due is None else row.due.isoformat(),
            "event": event,
        },
    }


@tool("expenses.lend", _LEND + _CURRENCY)
async def expenses_lend(
    ctx: AppContext,
    person: LoanPerson,
    direction: Literal["lent", "borrowed"],
    amount: Amount,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    date: Day | None = None,
    due: Day | None = None,
    note: LoanNote | None = None,
) -> dict:
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    code, named = picked
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await create_loan(
            ctx,
            LoanIn(
                person=person,
                direction=direction,
                amount=amount,
                currency=code,
                date=day,
                due=due,
                note=note,
                repayments=[],
            ),
        )
    except AppError as e:
        return _error(e)
    out = _loan_row(row)
    if not named:
        out["currency_assumed"] = True
    out["display"] = _loan_card(row, "loan_added")
    return out


@tool("expenses.repay", _REPAY)
async def expenses_repay(
    ctx: AppContext, person_or_id: LoanPerson, amount: Amount | None = None, date: Day | None = None
) -> dict:
    rows = await user_loans(ctx)
    found = find_loans(rows, person_or_id)
    if not found:
        return {"error": "unknown_loan", "loans": [_loan_brief(r) for r in order_loans(rows) if remaining(r) > 0]}
    if len(found) > 1:
        return {"error": "ambiguous_loan", "loans": [_loan_brief(r) for r in order_loans(found)]}
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    row = found[0]
    left = remaining(row)
    paid = left if amount is None else amount
    # A settled loan, reached by its id, has nothing left: a repayment of 0 is no repayment (deviation 7).
    if left <= 0 or paid > left:
        return {"error": "repay_over", "remaining": f"{left:f}", "currency": row.currency}
    try:
        row = await repay(ctx, row, paid, day)
    except AppError as e:
        return _error(e)
    out = _loan_row(row)
    out["display"] = _loan_card(row, "repaid")
    return out


@tool("expenses.loans", _LOANS, read_only=True)
async def expenses_loans(ctx: AppContext, person: LoanPerson | None = None, include_settled: bool = False) -> dict:
    rows = order_loans(await user_loans(ctx))
    if person is not None:
        wanted = _plain(person)
        rows = [r for r in rows if _plain(r.person) == wanted]
    if not include_settled:
        rows = [r for r in rows if remaining(r) > 0]
    return {"loans": [_loan_row(r) for r in rows]}


# Funds (spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_GOAL_CREATE = (
    "Create a fund the user saves toward: a target amount and, if they said one, the day they want it by"
    ' ("tao quy mua laptop 20tr", "lap quy Tet 10tr", "start an emergency fund of $3000"). Only when the user asked'
    " for a fund or agreed to one you proposed; never create one because a name was not found. It is not an"
    " expense, and it moves no account's balance. name is the fund's name without the word fund (quy). target is a"
    ' decimal string such as "20000000". due is the day they want it by, YYYY-MM-DD; leave it out when they named'
    " none. account links the fund to one of the user's asset accounts, by its name or its id, so the fund's"
    " progress is that account's balance; leave it out unless the user asked for it. With an account, the fund is in"
    " the account's currency. The result unknown_account lists the asset accounts; ambiguous_account lists the"
    " matches with their ids: ask which one, then call again with its id."
)
_GOAL_ADD = (
    "Put money into one of the user's funds or take some out. A positive amount puts money in"
    ' ("de danh 2tr cho quy Tet", "bo 500k vao quy khan cap", "put $100 in my laptop fund"); a negative one takes it'
    ' out ("rut 500k tu quy khan cap", "take $50 out of the trip fund"). It is not an expense, and it moves no'
    " account's balance. goal is the fund's name or its id from expenses.goals. amount is a decimal string in the"
    ' fund\'s currency, such as "2000000" or "-500000". date is the user\'s local date, YYYY-MM-DD; never a future'
    " date; leave it out for today. note is anything else they said about it; leave it out when there is nothing."
    " The result unknown_goal lists the user's funds: ask which one they meant, or whether to create one with"
    " expenses.goal_create -- never create one unasked. The result ambiguous_goal lists the matches with their ids:"
    " ask which one, never guess, then call again with its id. The result linked_goal means the fund follows an"
    " account's balance: use expenses.balance_set on that account instead. The result goal_overdrawn gives what the"
    " fund holds: tell the user, never take out more."
    " Spending money from a fund is not taking it out: log the expense with expenses.log and its fund."
)
_GOALS = (
    "The user's funds and savings goals: each fund's progress toward its target, its due date, how much to save each"
    " month to make it in time (pace), how many months it is overdue, whether it is reached, and the account it"
    ' follows. Use it for "tiet kiem duoc bao nhieu roi", "quy Tet duoc bao nhieu roi", "how much have I saved".'
)


def _goal_row(out: GoalOut) -> dict:
    """A goal as every fund tool answers it (deviation 9): never the contributions, which can run to 500."""
    return {
        "id": out.id,
        "name": out.name,
        "currency": out.currency,
        "progress": f"{out.progress:f}",
        "target": f"{out.target:f}",
        "due": None if out.due is None else out.due.isoformat(),
        "pace": None
        if out.pace is None
        else {"per_month": f"{out.pace.per_month:f}", "months_left": out.pace.months_left},
        "overdue_months": out.overdue_months,
        "reached": out.reached,
        "account": out.account_name,
    }


def _goal_card(out: GoalOut, event: str) -> dict:
    # Spec §5.2: exactly these 8 params, "" for absent, read only by Expenses' own ChatCard. The title is the fund's
    # name: data, not prose.
    return {
        "app_id": "expenses",
        "title": out.name,
        "params": {
            "goalId": out.id,
            "name": out.name,
            "emoji": out.emoji or "",
            "progress": f"{out.progress:f}",
            "target": f"{out.target:f}",
            "currency": out.currency,
            "due": "" if out.due is None else out.due.isoformat(),
            "event": event,
        },
    }


async def _goal_now(ctx: AppContext, row) -> GoalOut:
    # The tools date a pace by the user's local day (deviation 3); a read needs no zone.
    return to_goal_out(row, await user_accounts(ctx), _net_today(ctx), await fund_sums(ctx))


@tool("expenses.goal_create", _GOAL_CREATE + _CURRENCY)
async def expenses_goal_create(
    ctx: AppContext,
    name: GoalName,
    target: Amount,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    due: Day | None = None,
    account: AccountName | None = None,
) -> dict:
    linked = None
    named = True
    if account is not None:
        # Asset accounts only (deviation 8): a debt is no fund.
        assets = [r for r in await user_accounts(ctx) if r.kind == "asset"]
        found = find_accounts(assets, account)
        if not found:
            return {"error": "unknown_account", "accounts": [{"name": r.name, "currency": r.currency} for r in assets]}
        if len(found) > 1:
            return {
                "error": "ambiguous_account",
                "accounts": [
                    {"id": str(r.id), "name": r.name, "currency": r.currency, "balance": f"{r.balance:f}"}
                    for r in found
                ],
            }
        linked = found[0]
        # The account's currency, unless the user named another, which create_goal then refuses (goal_account).
        typed = currency is not None and currency_evidence is not None
        code = currency if typed and _names_currency(currency_evidence, ctx.user_message, currency) else linked.currency
    else:
        picked = await _currency_or_ask(ctx, currency, currency_evidence)
        if isinstance(picked, dict):
            return picked
        code, named = picked
    try:
        row = await create_goal(
            ctx,
            GoalIn(
                name=name,
                emoji=None,
                currency=code,
                target=target,
                due=due,
                account_id=None if linked is None else str(linked.id),
                contributions=[],
            ),
        )
    except AppError as e:
        return _error(e)
    out = await _goal_now(ctx, row)
    answer = _goal_row(out)
    if not named:
        answer["currency_assumed"] = True
    answer["display"] = _goal_card(out, "goal_created")
    return answer


@tool("expenses.goal_add", _GOAL_ADD)
async def expenses_goal_add(
    ctx: AppContext, goal: GoalName, amount: SignedAmount, date: Day | None = None, note: GoalNote | None = None
) -> dict:
    rows = await user_goals(ctx)
    accounts = await user_accounts(ctx)
    today = _net_today(ctx)
    found = find_goals(rows, goal)
    if len(found) != 1:
        sums = await fund_sums(ctx)
        listed = order_goals(found or rows, accounts, sums)
        return {
            "error": "ambiguous_goal" if found else "unknown_goal",
            "goals": [_goal_row(to_goal_out(r, accounts, today, sums)) for r in listed],
        }
    row = found[0]
    account = resolve_account(row, accounts)
    if account is not None:
        return {"error": "linked_goal", "account": account.name, "use": "expenses.balance_set"}
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    held = contributed(row)
    if held + amount < 0:
        return {"error": "goal_overdrawn", "progress": f"{held:f}", "currency": row.currency}
    try:
        row = await add_to_goal(ctx, row, amount, day, note)
    except AppError as e:
        return _error(e)
    out = await _goal_now(ctx, row)
    return _goal_row(out) | {"display": _goal_card(out, "goal_added")}


@tool("expenses.goals", _GOALS, read_only=True)
async def expenses_goals(ctx: AppContext) -> dict:
    return {"goals": [_goal_row(g) for g in (await goals_out(ctx, _net_today(ctx))).goals]}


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
    expenses_net_worth,
    expenses_account_create,
    expenses_balance_set,
    expenses_lend,
    expenses_repay,
    expenses_loans,
    expenses_goal_create,
    expenses_goal_add,
    expenses_goals,
]
