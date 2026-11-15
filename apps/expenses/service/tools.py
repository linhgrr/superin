import json
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from typing import Literal
from zoneinfo import ZoneInfo

from server.sdk import (
    CONFIRM_RULE,
    MISS_RETRY,
    NEWEST_CANDIDATES,
    PARTIAL_RULE,
    RANGE,
    SEARCH_MISS,
    AppContext,
    AppError,
    DeleteIds,
    SearchQuery,
    add_to_trash_extra,
    confirm_gate,
    day_range,
    delete_set,
    exists,
    fit,
    matches,
    not_found,
    one_period,
    same_name,
    shorten,
    span,
    tool,
)

from .accounts import (
    ACCOUNT_TYPES,
    create_account,
    delete_account,
    edit_account,
    set_balance,
    to_account_out,
    user_accounts,
)
from .budgets import active_limits, versions, write_limits
from .categories import (
    DEFAULTS,
    OTHER,
    create_category,
    delete_category,
    find_category,
    spoken_name,
    update_category,
    user_categories,
)
from .goals import (
    add_to_goal,
    check_expense_fund,
    contributed,
    contributions_mark,
    create_goal,
    delete_goal,
    edit_goal,
    fund_names,
    fund_sums,
    goals_out,
    order_goals,
    resolve_account,
    to_goal_out,
    user_goals,
)
from .incomes import count_incomes, create_income, edit_income, income_totals, month_incomes, to_income_out
from .ledger import (
    CurrencyNet,
    figures_of,
    month_budgets,
    month_totals,
    net_worth,
    totals,
    totals_between,
)
from .loans import create_loan, delete_loan, edit_loan, order_loans, remaining, repay, to_loan_out, user_loans
from .models import (
    AccountEdit,
    AccountIn,
    AccountName,
    Amount,
    Balance,
    CategoryEmoji,
    CategoryIn,
    CategoryKey,
    CategoryName,
    Currency,
    CurrencyBudget,
    Day,
    Expense,
    ExpenseAccount,
    ExpenseCategory,
    ExpenseGoal,
    ExpenseIncome,
    ExpenseLoan,
    ExpenseTitle,
    GoalIn,
    GoalName,
    GoalNote,
    GoalOut,
    IncomeIn,
    IncomeTitle,
    Limit,
    LoanIn,
    LoanNote,
    LoanPerson,
    Month,
    SignedAmount,
    StartDay,
    to_mongo,
    to_out,
)
from .period import period_of, period_range, previous_month
from .settings import change, read_start_day

# Wave 2 part 1 (capture smarts spec §1): the model always names the currency, judged from raw counts; the server
# never decides or asks. Each tool appends how its own wrong currency is fixed.
_CURRENCY = (
    " currency is the ISO 4217 code of the money the user means. Judge it from the conversation, the user's own"
    ' words ("$14", "20 trieu yen", "50k dong"), what they said about where they live or get paid, and the'
    " currencies line in 'Your data' (how many of their last 20 expenses were in each). When the user did not name"
    " it, name the currency in the reply. The amount must make sense in that currency for what it paid for: a lunch"
    " for 14 dong does not. When it would not, or you truly cannot tell, do not call this yet: call chat.ask with"
    " one option per likely currency (label and value the ISO code, such as VND or JPY), then call this with the"
    " answer."
)
_CURRENCY_FIX = " A wrong currency is fixed with expenses.update."
_DAY = " day is the user's local date, YYYY-MM-DD; never a future date; leave it out for today."
_MONTH = (
    " month is YYYY-MM: the user's month that starts in that calendar month (their month starts on the day in the"
    " expenses month line of 'Your data'); the answer's from_day/to_day (YYYY-MM-DD) are its days. It defaults to the"
    " user's current month; without month and without a known time zone the answer is timezone_unknown, so pass"
    " month. When the start day is not 1, say the month's dates in the reply; for a calendar month use"
    " from_day/to_day on expenses.list or expenses.summary."
)
# What a search reads before it filters (range-reads spec §2.1): the period's newest expenses, then q in Python.
SCAN_CAP = 5000
# What expenses.list's answer may take: rows past it are left out from the end (final review finding 1), since
# dispatch cuts a result at 8,000 characters and a cut one would lose total and sums. Those come first anyway.
RESULT_CHARS = 7_600


_CATEGORY = (
    " category is its key from the expenses categories line of 'Your data' (or expenses.categories): match the"
    " user's words to a category name there yourself, then pass that row's key. The user may have renamed a"
    " category or made their own, so match against those names, not the usual ones. When none fits, ask the user"
    " whether to create one"
    " -- never create one they did not ask for."
    " An unknown category key answers not_found with entity category; each candidate's id is the category key: pick"
    " one and call again with it as category."
)

_NOT_A_BALANCE = " A remaining balance is not an expense; use expenses.balance_set."
_NOT_A_LOAN = (
    " Money lent to or borrowed from a person is not an expense; use expenses.lend, and expenses.repay for a repayment."
)
_NOT_A_FUND = (
    " Money put into a fund or taken back out of it is not an expense; use expenses.fund_add. Money spent from a fund"
    " is an expense: log it with fund_id."
)
_NOT_AN_INCOME = " Money the user received (a salary, a bonus) is not an expense; use expenses.income."
_NOT_AN_INCOME_EDIT = (
    " An income is not an expense: to change or delete one use expenses.income_update / expenses.income_delete."
)
# Audit A4: the Phase 2 rule (balances are manual) said out loud, so a "paid with" is never dropped in silence.
_PAID_WITH = (
    " An expense moves no account's balance. When the user said how they paid ('tra bang Momo', 'quet the VCB'), log"
    " the expense, then tell them that account's balance did not change. If they want it updated, they give the new"
    " balance for expenses.balance_set; never work it out yourself."
)
_FUND = (
    ' fund_id is the fund the user paid it from, only when they said so ("mua do Tet 1tr5 tu quy Tet", "paid for it'
    ' from the trip fund"): match their words to a fund name yourself and pass its id from "Your data" (or'
    " expenses.funds). Leave it"
    " out otherwise -- never guess one. Such an expense stays out of the month's budget. The result not_found lists"
    " every fund as candidates and logs nothing: pick the one the user meant and call again, or ask them which one,"
    " or whether to log it without a fund. The result bad_fund means that fund is in another currency than the"
    " expense and nothing was logged: ask whether to log it without a fund, or in the fund's currency."
)
_KEEPS_FUND = (
    " An expense paid from a fund keeps it; the result bad_fund means that fund is in another currency, so the"
    " currency stays."
)


def _category_row(row: ExpenseCategory) -> dict:
    return {"key": row.key, "name": spoken_name(row), "emoji": row.emoji, "is_default": row.key in DEFAULTS}


def _category_candidate(row: ExpenseCategory) -> dict:
    # A category's id is its key (tool contract v2 §2.1); a default never renamed is named by its English label.
    return {"id": row.key, "name": _category_row(row)["name"], "emoji": row.emoji}


async def _resolve(ctx: AppContext, key: str) -> tuple[ExpenseCategory | None, dict | None]:
    rows = await user_categories(ctx)
    row = find_category(rows, key)
    return row, None if row else not_found("category", [_category_candidate(r) for r in rows])


def _error(e: AppError) -> dict:
    return {"error": e.code.removeprefix("expenses_")}


# How many of the user's latest expenses the currencies line in 'Your data' counts.
RECENT_EXPENSES = 20


async def currency_counts(ctx: AppContext) -> list[tuple[str, int]]:
    """The currencies of the user's latest expenses with how many each, most used first; a tie goes to the most
    recent. Raw data for the model's judgement (capture smarts spec §1): no threshold, no usual."""
    rows = await ctx.repo(Expense).find().sort(-Expense.id).limit(RECENT_EXPENSES).to_list()
    counts: dict[str, int] = {}
    for r in rows:  # newest first, so dict order breaks ties by recency
        counts[r.currency] = counts.get(r.currency, 0) + 1
    return sorted(counts.items(), key=lambda pair: -pair[1])


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _row(expense: Expense, names: dict[str, str]) -> dict:
    """An expense as every expense tool answers it, its fund named (ruling 12)."""
    return to_out(expense, names).model_dump(mode="json")


# A miss's candidates (tool contract v2 section 1.1, plan ruling 4): 15, not 20. One row at every field's cap
# serializes to 428 characters, so 20 with the envelope would pass dispatch's 8,000 and cut the JSON mid-string.
MISS_ROWS = 15
_EXPENSE_MISS = (
    " The result not_found lists the newest expenses as candidates: pick the one the user meant and call again with"
    " its id, or ask them. The entity field says which."
)


def _expense_candidate(expense: Expense, names: dict[str, str]) -> dict:
    """An expense as a miss lists it and a delete names it: expenses.list's row, the title under name."""
    row = _row(expense, names)
    return {"id": row.pop("id"), "name": row.pop("title"), **row}


def _gone(expense: Expense) -> dict:
    """An expense as a delete names it and reports it: a row at every field's cap is 428 characters, so 20 of them
    would pass dispatch's 8,000; these five fields are about 160."""
    return {
        "id": str(expense.id),
        "name": expense.title,
        "amount": str(expense.amount),
        "currency": expense.currency,
        "spent_on": expense.spent_on.isoformat(),
    }


async def _expense_miss(ctx: AppContext, hint: str | None = None) -> dict:
    """An expense id that is no expense of the user's, or a q that matched none: the newest, in expenses.list's order,
    the title under name."""
    repo = ctx.repo(Expense)
    rows = await repo.find().sort("-spent_on", "-_id").limit(MISS_ROWS).to_list()
    names = await fund_names(ctx)
    return not_found("expense", [_expense_candidate(e, names) for e in rows], total=await repo.count(), hint=hint)


async def _card(ctx: AppContext, expense: Expense, event: str, category: ExpenseCategory | None) -> dict:
    # Plugin-owned keys, read only by Expenses' own ChatCard (apps/expenses/ui). Data and
    # codes, never prose: the client words "This month on food" in the user's language.
    # A fund's expense is outside the budget (spec §4.5, ruling 7): its card has no limit line.
    # Twelve params are ChatCard's cap (server/agent/models.py): a thirteenth drops the whole card.
    start_day = await read_start_day(ctx)
    month = period_of(expense.spent_on, start_day)
    from_fund = expense.fund is not None
    limits = None if from_fund else active_limits(await versions(ctx, expense.currency), expense.currency, month)
    # The budget's figure against the limit; without a limit, the category's whole month, as the list shows it.
    month_total = next(
        (
            cat.total
            for cur in await totals(ctx, month, start_day, budgeted=limits is not None)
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
            **_period_params(month, start_day),
        },
    }


def _period_params(month: str, start_day: int) -> dict:
    """A card's periodFrom and periodTo (pay-period spec §2.6): the user's month's first and last day, inclusive."""
    days = span(*period_range(month, start_day))
    return {"periodFrom": days["from_day"], "periodTo": days["to_day"]}


def _month(ctx: AppContext, month: str | None, start_day: int) -> str | None:
    if month is not None:
        return month
    today = _today(ctx)
    return period_of(today, start_day) if today else None


def _fund_candidate(row: ExpenseGoal) -> dict:
    return {"id": str(row.id), "name": row.name, "currency": row.currency}


async def _fund_miss(ctx: AppContext) -> dict:
    """A fund id that is no fund of the user's: every fund, in the Funds view's order and in every currency (tool
    contract v2 §2.3; audit D1 dropped the currency pre-filter)."""
    rows = order_goals(await user_goals(ctx), await user_accounts(ctx), await fund_sums(ctx))
    return not_found("fund", [_fund_candidate(r) for r in rows])


@tool(
    "expenses.log",
    "Log one expense the user made, optionally paid from a fund. Returns the expense and a card. amount is a decimal"
    ' string greater than 0 with at most 2 decimals, such as "14.50". A not_found result has an entity field:'
    " category or fund."
    + _CURRENCY
    + _CURRENCY_FIX
    + _DAY
    + _CATEGORY
    + _FUND
    + _NOT_A_BALANCE
    + _NOT_A_LOAN
    + _NOT_A_FUND
    + _NOT_AN_INCOME
    + _PAID_WITH,
)
async def expenses_log(
    ctx: AppContext,
    amount: Amount,
    title: ExpenseTitle,
    category: CategoryKey,
    currency: Currency,
    day: date | None = None,
    fund_id: str | None = None,
) -> dict:
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    paid_from = None
    if fund_id is not None:
        goal = await ctx.repo(ExpenseGoal).get(fund_id)
        if goal is None:
            return await _fund_miss(ctx)
        paid_from = str(goal.id)
        try:
            # The REST create's check (spec §1.2): a fund in another currency is refused, as a dict (contract v2 §2.3).
            await check_expense_fund(ctx, None, paid_from, currency)
        except AppError as e:
            return _error(e)
    expense = await ctx.repo(Expense).insert(
        amount=amount, currency=currency, title=title, category=row.key, spent_on=day, fund=paid_from
    )
    out = _row(expense, await fund_names(ctx))
    out["display"] = await _card(ctx, expense, "logged", row)
    return out


@tool(
    "expenses.list",
    "List the user's expenses. Every answer has from_day and to_day (the days it covered, YYYY-MM-DD, both"
    " included), total (how many expenses matched), sums (the amount per currency, sorted by code) and expenses"
    " (the rows, at most limit, fewer when more would not fit in one answer). total and sums count every match,"
    " not only the rows shown: quote them, never add rows up yourself. For 'this week', a trip or any span use"
    " from_day/to_day; sort=amount for the biggest. Each"
    " row has its id, which expenses.update and expenses.delete need. The period is month (YYYY-MM, the user's"
    " month; the default is the current one), day (YYYY-MM-DD, that one day) or from_day/to_day; give one of them,"
    " more than one answers invalid_range." + RANGE + " category narrows it to one category, by its key; an unknown"
    " category answers not_found instead of a list. currency (ISO 4217 code) keeps one currency: amounts in different"
    " currencies do not compare, so pass currency for 'the biggest expense'. sort is newest (the default, newest day"
    " first) or amount (largest first, ties newest first). limit is capped at 50; with total above the rows shown,"
    " narrow the period or q to see the rest. q keeps only the expenses whose"
    " title contains it, ignoring case and Vietnamese marks ('pho' finds 'Pho bo'): use it to find the expense the"
    " user named, or what they spent on one thing. It searches up to 5000 of the period's newest expenses; total and"
    " sums then count the matches, and complete is false when the search stopped at that cap. When nothing matches"
    " q, not_found lists the newest expenses as candidates.",
    read_only=True,
)
async def expenses_list(
    ctx: AppContext,
    month: Month | None = None,
    category: CategoryKey | None = None,
    limit: int = 20,
    day: Day | None = None,
    q: SearchQuery | None = None,
    from_day: Day | None = None,
    to_day: Day | None = None,
    currency: Currency | None = None,
    sort: Literal["newest", "amount"] = "newest",
) -> dict:
    # Range-reads spec §2.1: one shape, the server counts and sums over every match.
    if refused := one_period(month, day, from_day or to_day):
        return refused
    if from_day is not None or to_day is not None:
        window = day_range(_today(ctx), from_day, to_day)
        if isinstance(window, dict):
            return window
        start, end = window
    elif day is not None:
        start, end = day, day + timedelta(days=1)
    else:
        start_day = await read_start_day(ctx)
        month = _month(ctx, month, start_day)
        if month is None:
            return {"error": "timezone_unknown"}
        start, end = period_range(month, start_day)
    clauses = [Expense.spent_on >= start, Expense.spent_on < end]
    if category is not None:
        row, missing = await _resolve(ctx, category)
        if missing:
            return missing
        clauses.append(Expense.category == row.key)
    if currency is not None:
        clauses.append(Expense.currency == currency)
    capped = max(1, min(limit, 50))
    repo = ctx.repo(Expense)
    names = await fund_names(ctx)
    out = span(start, end)
    if q is None:
        order = ("-amount", "-spent_on", "-_id") if sort == "amount" else ("-spent_on", "-_id")
        found = await repo.find(*clauses).sort(*order).limit(capped).to_list()
        grouped = (
            await repo.find(*clauses)
            .aggregate([{"$group": {"_id": "$currency", "amount": {"$sum": "$amount"}}}])
            .to_list()
        )
        total = await repo.find(*clauses).count()
        sums = {g["_id"]: Decimal(str(g["amount"])) for g in grouped}
    else:
        scanned = await repo.find(*clauses).sort("-spent_on", "-_id").limit(SCAN_CAP + 1).to_list()
        if len(scanned) > SCAN_CAP:
            out["complete"] = False
            scanned = scanned[:SCAN_CAP]
        found = [r for r in scanned if matches(q, r.title)]
        if not found:
            return await _expense_miss(ctx, hint=SEARCH_MISS)
        if sort == "amount":
            found.sort(key=lambda r: r.amount, reverse=True)  # stable: ties stay newest first
        total, sums = len(found), {}
        for r in found:
            sums[r.currency] = sums.get(r.currency, Decimal(0)) + r.amount
        found = found[:capped]
    out |= {"total": total, "sums": [{"currency": c, "amount": str(a)} for c, a in sorted(sums.items())]}
    rows = [_row(r, names) for r in found]
    while rows and len(json.dumps({**out, "expenses": rows}, ensure_ascii=False, default=str)) > RESULT_CHARS:
        rows.pop()
    return {**out, "expenses": rows}


@tool(
    "expenses.summary",
    "The user's spending totals: per currency, the total and the total per category. With month (the default) it"
    " also gives the previous month's totals to compare with (previous_month, with its days previous_from_day and"
    " previous_to_day), and figures: each currency's income, spent,"
    " into_funds, left and fund_spent for the month. figures.spent leaves out what was paid from funds"
    " (fund_spent); totals keep it. For 'how much is left this month' ('thang nay con lai bao nhieu') answer"
    " figures.left." + _MONTH + " For any other span (a week, a trip, the year so far) give from_day/to_day"
    " instead: the answer is from_day, to_day, totals, income (the money received, per currency) and, when the span"
    " touches more than one of the user's months, months (the total per user month and currency, oldest first, each"
    " with its from_day and to_day). A span has no"
    " figures and no previous period; for 'how much is left' use month. month and from_day/to_day together answer"
    " invalid_range." + RANGE,
    read_only=True,
)
async def expenses_summary(
    ctx: AppContext, month: Month | None = None, from_day: Day | None = None, to_day: Day | None = None
) -> dict:
    if refused := one_period(month, from_day or to_day):
        return refused
    if from_day is not None or to_day is not None:
        return await _summary_between(ctx, from_day, to_day)
    start_day = await read_start_day(ctx)
    month = _month(ctx, month, start_day)
    if month is None:
        return {"error": "timezone_unknown"}
    previous = previous_month(month)
    before = span(*period_range(previous, start_day))
    return {
        "month": month,
        **span(*period_range(month, start_day)),
        "totals": [t.model_dump(mode="json") for t in await totals(ctx, month, start_day)],
        "previous_month": previous,
        "previous_from_day": before["from_day"],
        "previous_to_day": before["to_day"],
        "previous_totals": [t.model_dump(mode="json") for t in await totals(ctx, previous, start_day)],
        # Phase 4 spec §5.1: the four figures per currency, fund_spent included, as the month read answers them.
        "figures": [f.model_dump(mode="json") for f in await figures_of(ctx, month, start_day)],
    }


async def _summary_between(ctx: AppContext, from_day: date | None, to_day: date | None) -> dict:
    """Range-reads spec §2.2: the totals, the income and the months of an inclusive span of days."""
    window = day_range(_today(ctx), from_day, to_day)
    if isinstance(window, dict):
        return window
    start, end = window
    income = await income_totals(ctx, start, end)
    out = {
        **span(start, end),
        "totals": [t.model_dump(mode="json") for t in await totals_between(ctx, start, end)],
        "income": [{"currency": c, "amount": str(a)} for c, a in sorted(income.items())],
    }
    start_day = await read_start_day(ctx)
    if period_of(start, start_day) != period_of(end - timedelta(days=1), start_day):
        out["months"] = await month_totals(ctx, start, end, start_day)
    return out


@tool(
    "expenses.update",
    "Correct a logged expense by its id (from expenses.list): any of amount (a decimal string greater than"
    " 0 with at most 2 decimals), currency (ISO 4217), title, category, day (YYYY-MM-DD, not in the future)."
    " Leave out what stays the same. Returns the updated expense and a card. currency only relabels the stored"
    " amount; it never converts it." + _CATEGORY + _KEEPS_FUND + _EXPENSE_MISS + _NOT_AN_INCOME_EDIT,
)
async def expenses_update(
    ctx: AppContext,
    expense_id: str,
    amount: Amount | None = None,
    currency: Currency | None = None,
    title: ExpenseTitle | None = None,
    category: CategoryKey | None = None,
    day: date | None = None,
) -> dict:
    if day is not None and _is_future(ctx, day):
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
            return await _expense_miss(ctx)
        try:
            await check_expense_fund(ctx, before, before.fund, currency)
        except AppError as e:
            return _error(e)
    given = {"amount": amount, "currency": currency, "title": title, "category": category, "spent_on": day}
    fields = {k: v for k, v in given.items() if v is not None}
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        return await _expense_miss(ctx)
    out = _row(expense, await fund_names(ctx))
    out["display"] = await _card(ctx, expense, "updated", find_category(await user_categories(ctx), expense.category))
    return out


@tool(
    "expenses.delete",
    "Remove logged expenses by their ids (from expenses.list), one to 20, only when the user asks. Returns deleted:"
    " id, name (the title), amount, currency and spent_on of each expense this call deleted."
    + " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the expenses. When any id matches no"
    " expense, nothing changed: the result is the not_found error with the missed ids under ids and the newest expenses"
    " as candidates:" + MISS_RETRY + PARTIAL_RULE + _NOT_AN_INCOME_EDIT,
)
async def expenses_delete(ctx: AppContext, expense_ids: DeleteIds, confirm: str | None = None) -> dict:
    repo = ctx.repo(Expense)

    async def remove(expense: Expense) -> dict | None:
        # None: gone since the read.
        return _gone(expense) if await repo.delete(str(expense.id)) is not None else None

    return await delete_set(
        ctx,
        tool="expenses.delete",
        arg="expense_ids",
        plural="expenses",
        ids=expense_ids,
        confirm=confirm,
        get=repo.get,
        remove=remove,
        show=_gone,
        miss=lambda: _expense_miss(ctx),
    )


@tool(
    "expenses.categories",
    "The user's expense categories in their order. Returns categories (key, name, emoji, and whether it is a"
    " default) and total (how many there are).",
    read_only=True,
)
async def expenses_categories(ctx: AppContext) -> dict:
    rows = [_category_row(r) for r in await user_categories(ctx)]
    return {"categories": rows, "total": len(rows)}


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
    "Rename a category or change its emoji. category is its key from 'Your data' (or expenses.categories); leave out"
    " what stays"
    " the same.",
)
async def expenses_category_update(
    ctx: AppContext, category: CategoryKey, name: CategoryName | None = None, emoji: CategoryEmoji | None = None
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
    "Delete a category by its key (from 'Your data' or expenses.categories), only when the user asks; its expenses"
    " move to Other."
    " Other itself cannot be deleted: category_locked. Returns deleted (the key) and moved_expenses, how many moved."
    + " It stays in the trash for 30 days: trash.restore puts it back. "
    + CONFIRM_RULE
    + " An unknown key answers not_found with the user's categories as candidates; each candidate's id is a key.",
)
async def expenses_category_delete(ctx: AppContext, category: CategoryKey, confirm: str | None = None) -> dict:
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    if row.key == OTHER:
        # Refused before any token: there is nothing to say yes to (plan ruling 15).
        return {"error": "category_locked"}
    target = _category_candidate(row)
    asked = await confirm_gate(
        ctx, tool="expenses.category_delete", key={"category": row.key}, target=target, confirm=confirm
    )
    if asked is not None:
        return asked
    try:
        gone = await delete_category(ctx, row.key)
    except AppError as e:
        # ScopedRepo.delete can also raise invalid_token (a deleted account): only a missing category is a miss.
        if e.code != "expenses_not_found":
            return _error(e)
        # Gone between the yes and the delete: the same miss as an unknown key, with the categories left.
        _, missing = await _resolve(ctx, row.key)
        return missing or _error(e)
    return {"deleted": row.key, "moved_expenses": len(gone.moved_expense_ids)}


_BUDGET = (
    " A budget is per currency: a monthly limit for every one of the user's categories, 0 allowed."
    " It repeats every month (the user's month); setting it for a month changes that month and the ones after, never"
    " earlier ones."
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


def _budget_card(b: CurrencyBudget, month: str, start_day: int) -> dict:
    # Read only by Expenses' own ChatCard; openBudget is Content's key for landing on the editor. The period is the
    # month the budget was set for: the current one, or the month argument (pay-period spec §2.6).
    return {
        "app_id": "expenses",
        "title": b.currency,
        "params": {
            "currency": b.currency,
            "totalLimit": f"{b.total_limit:f}",
            "totalSpent": f"{b.total_spent:f}",
            "dailyLeft": "" if b.daily_left is None else f"{b.daily_left:f}",
            "fromMonth": b.from_month or "",
            **_period_params(month, start_day),
            "categoryCount": str(len(b.rows)),
            "openBudget": b.currency,
            "event": "budget_set",
        },
    }


async def _budget_of(ctx: AppContext, currency: str, month: str, start_day: int) -> CurrencyBudget | None:
    return next((b for b in await month_budgets(ctx, month, start_day, _today(ctx)) if b.currency == currency), None)


@tool(
    "expenses.budget",
    "The user's budgets for a month: per currency whether one is active, the total limit, spent and remaining,"
    " each category's limit, spending and projection, the amount left per day, and the category on pace to go"
    " over (pace). When none is active, suggested holds last month's spending per category. currency narrows"
    " it to one." + _MONTH,
    read_only=True,
)
async def expenses_budget(ctx: AppContext, currency: Currency | None = None, month: Month | None = None) -> dict:
    start_day = await read_start_day(ctx)
    month = _month(ctx, month, start_day)
    if month is None:
        return {"error": "timezone_unknown"}
    names = _names(await user_categories(ctx))
    found = [b for b in await month_budgets(ctx, month, start_day, _today(ctx)) if currency in (None, b.currency)]
    return {"month": month, **span(*period_range(month, start_day)), "budgets": [_named(b, names) for b in found]}


@tool(
    "expenses.budget_set",
    "Set the user's budget in one currency. limits maps every category's key to its monthly limit, a"
    ' decimal string from 0, at most 2 decimals, such as "3000000".'
    + _BUDGET
    + " If any category is missing, nothing is saved and the"
    " result is confirm_suggestions with a suggested limit for each missing one: tell the user those numbers,"
    " apply what they change, then call again with every category. Never fill them in without the user."
    + _MONTH
    + " To turn the whole budget off use expenses.budget_off.",
)
async def expenses_budget_set(
    ctx: AppContext, currency: Currency, limits: dict[CategoryKey, Limit], month: Month | None = None
) -> dict:
    start_day = await read_start_day(ctx)
    month = _month(ctx, month, start_day)
    if month is None:
        return {"error": "timezone_unknown"}
    rows = await user_categories(ctx)
    chosen: dict[str, Decimal] = {}
    for key, amount in limits.items():
        row = find_category(rows, key)
        if row is None:
            return not_found("category", [_category_candidate(r) for r in rows])
        chosen[row.key] = amount
    missing = [r.key for r in rows if r.key not in chosen]
    if missing:
        # The server holds this line, not the description (wave-2 lesson): nothing half-set is ever saved.
        budget = await _budget_of(ctx, currency, month, start_day)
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
    budget = await _budget_of(ctx, currency, month, start_day)
    out = _named(budget, _names(rows)) | span(*period_range(month, start_day))
    out["display"] = _budget_card(budget, month, start_day)
    return out


@tool(
    "expenses.budget_off",
    "Turn off the user's budget in one currency from a month on; earlier months keep theirs. Only when the user asked"
    " to. Returns turned_off (the currency), from_month and from_day (that month's first day). no_budget means there"
    " was none to turn off; timezone_unknown means the month could not be worked out, so pass month."
    + _MONTH
    + " "
    + CONFIRM_RULE,
)
async def expenses_budget_off(
    ctx: AppContext, currency: Currency, month: Month | None = None, confirm: str | None = None
) -> dict:
    start_day = await read_start_day(ctx)
    month = _month(ctx, month, start_day)
    if month is None:
        return {"error": "timezone_unknown"}
    if active_limits(await versions(ctx, currency), currency, month) is None:
        return {"error": "no_budget"}
    asked = await confirm_gate(
        ctx,
        tool="expenses.budget_off",
        key={"currency": currency, "month": month},
        target={"currency": currency, "from_month": month},
        confirm=confirm,
    )
    if asked is not None:
        return asked
    await write_limits(ctx, currency, month, None)
    return {"turned_off": currency, "from_month": month, "from_day": span(*period_range(month, start_day))["from_day"]}


# Pay-period spec §4.1: no confirm gate, as for budget_set. The change destroys nothing and is undone by calling again
# with previous_start_day.
@tool(
    "expenses.month_start_set",
    "Set the day the user's month starts on from now on, usually their payday ('luong ve ngay 15', 'tinh thang tu"
    " ngay 25'); for one report over some dates use from_day/to_day on expenses.list or expenses.summary, and for"
    " money received ('luong ve 20 trieu hom nay') use expenses.income."
    " Every month in Expenses then runs from that day to the day before it in the next month: budgets, their warnings"
    " and amount left per day, summaries, figures, funds' pace and net worth. Past months are re-cut the same way;"
    " nothing stored changes, and setting it back restores every number. day is a whole number from 1 to 31; a month"
    " shorter than day starts on its last day, and 1 is the calendar month. For 'the last day of the month' pass 31."
    " Returns start_day, previous_start_day, changed (false when it already was that day), current_month with its"
    " from_day and to_day (YYYY-MM-DD), and budgets_from: a list of {currency, from_day}, each a budget that is off"
    " in the current month and starts on from_day (empty when nothing changed). Without a known time zone the day is"
    " still saved and current_month, from_day and to_day are null. Tell the user the new month's dates and any"
    " budgets_from. To undo, call again with previous_start_day.",
)
async def expenses_month_start_set(ctx: AppContext, day: StartDay) -> dict:
    out = (await change(ctx, day, _today(ctx))).model_dump(mode="json")
    out["changed"] = out["start_day"] != out["previous_start_day"]
    if not out["changed"]:
        out["budgets_from"] = []  # nothing moved, so no budget starts later than it did
    if out["current_month"] is None:
        out["hint"] = "timezone unknown, dates not shown"
    return out


_ACCOUNT = (
    " kind is asset (cash, a bank or e-wallet balance, savings, investments, property) or debt (a credit card, a"
    " loan). type is optional, so leave it out when unsure: for an asset use cash, bank, ewallet,"
    " savings, investment, property or other; for a debt use credit_card, loan or other. A type of the other kind"
    " answers bad_account_type with the valid types. balance is a decimal string such as"
    ' "12000000", from 0 up to 9999999999999 with at most 2 decimals; a debt\'s balance is what is owed.'
)
_AS_OF = (
    " day is the user's local date the balance is from, YYYY-MM-DD; never a future date, not before 2000-01-01;"
    " leave it out for today."
)
_BALANCE = (
    " Use this, never expenses.log, when the user says what an account holds or owes now: a balance is not an"
    ' expense. "VCB con 12tr", "so du Momo 750k", "my balance is", "I have $500 in Chase now" all set a balance.'
)


def _account_row(row: ExpenseAccount) -> dict:
    return to_account_out(row).model_dump(mode="json")


def _account_candidate(row: ExpenseAccount) -> dict:
    # An account candidate (tool contract v2 §1.1): what a miss lists to choose from.
    return {
        "id": str(row.id),
        "name": row.name,
        "kind": row.kind,
        "currency": row.currency,
        "balance": f"{row.balance:f}",
    }


async def _account_miss(ctx: AppContext) -> dict:
    """An account id that is no account of the user's: every account, assets first, as expenses.accounts lists them."""
    return not_found("account", [_account_candidate(r) for r in await user_accounts(ctx)])


_ACCOUNT_MISS = (
    " The result not_found lists the user's accounts as candidates: pick the one the user meant and call again with"
    " its id, or ask them."
)


async def _funds_following(ctx: AppContext, account: ExpenseAccount) -> list[str]:
    """The names of the funds whose progress is this account's balance now: those whose link resolves to it."""
    accounts = await user_accounts(ctx)
    return [
        g.name
        for g in await user_goals(ctx)
        if (linked := resolve_account(g, accounts)) is not None and linked.id == account.id
    ]


# fund_create's account miss (tool contract v2 §2.2): the one non-search miss whose hint is not the entity's own.
ASSETS_ONLY_HINT = (
    "No asset account has that id; a fund links only to an asset account, never a debt. Pick the right one from"
    " candidates and call again with its id; if none is what the user meant, ask them."
)


def _net_row(n: CurrencyNet) -> dict:
    f = n.figures
    return {
        "currency": n.currency,
        "net": f"{f.net:f}",
        "assets_total": f"{f.assets_total:f}",
        "debts_total": f"{f.debts_total:f}",
        "change_vs_last_month": None if f.change_vs_last_month is None else f"{f.change_vs_last_month:f}",
        # The day the change is against: the last day of the user's previous month (pay-period spec §2.5).
        "previous_day": f.months[-2].day.isoformat(),
        "accounts": [
            {
                "id": str(a.id),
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
    nets = await net_worth(ctx, _net_today(ctx), await read_start_day(ctx))
    n = next((n for n in nets if n.currency == row.currency), None)
    if n is None:
        return {"error": "account_not_found"}
    return _net_worth_card(n, event, row)


@tool(
    "expenses.net_worth",
    "Read the user's net worth per currency: what their asset accounts hold minus what their debt accounts owe, plus"
    " what people still owe the user (lent) and minus what the user still owes people (borrowed); loans lists the"
    " open ones. Each account row has id, name, kind, type, balance and the day the balance is from (its currency is"
    " the group's); use expenses.accounts for a plain account list. Also the change since the end of the user's last"
    " month (change_vs_last_month) and that end's date (previous_day, YYYY-MM-DD): name that date when the user's"
    " month does not start on day 1."
    " Balances are only what the user set; nothing else moves them. currency (ISO 4217) picks which currency the"
    " card shows.",
    read_only=True,
)
async def expenses_net_worth(ctx: AppContext, currency: Currency | None = None) -> dict:
    nets = await net_worth(ctx, _net_today(ctx), await read_start_day(ctx))
    if not nets:
        return {"currencies": []}
    shown = next((n for n in nets if n.currency == currency), nets[0])
    return {"currencies": [_net_row(n) for n in nets], "display": _net_worth_card(shown, "net_worth", None)}


@tool(
    "expenses.accounts",
    "List the user's accounts with their ids; call it to get an id for expenses.balance_set, expenses.account_update,"
    " expenses.account_delete or expenses.fund_create."
    " Assets first then debts, each oldest first. Returns accounts: id, name, kind, type, currency and balance (a"
    " decimal string in the account's currency), and total (how many accounts there are). When none is the account"
    " the user named, call no other tool: name"
    " the accounts they have and ask whether to add it; never call expenses.account_create in the same turn.",
    read_only=True,
)
async def expenses_accounts(ctx: AppContext) -> dict:
    rows = [
        {
            "id": str(r.id),
            "name": r.name,
            "kind": r.kind,
            "type": r.type,
            "currency": r.currency,
            "balance": f"{r.balance:f}",
        }
        for r in await user_accounts(ctx)
    ]
    return fit(lambda k: {"accounts": rows[:k], "total": len(rows)}, len(rows))


@tool(
    "expenses.account_create",
    "Add an account the user keeps a balance for, with its balance now. Only when the user asked for a new account"
    " or agreed to one you proposed in an earlier turn; never create one because a name was not found. To rename or"
    " correct an account use expenses.account_update; to remove one, expenses.account_delete."
    + _ACCOUNT
    + _AS_OF
    + _CURRENCY,
)
async def expenses_account_create(
    ctx: AppContext,
    name: AccountName,
    kind: Literal["asset", "debt"],
    balance: Balance,
    currency: Currency,
    type: Literal["cash", "bank", "ewallet", "savings", "investment", "property", "credit_card", "loan", "other"]
    | None = None,
    day: date | None = None,
) -> dict:
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    # A missing type is other: "...bank" names are the model's to read, not the server's (spec §5.1).
    chosen = type or "other"
    if chosen not in ACCOUNT_TYPES[kind]:
        return {"error": "bad_account_type", "types": list(ACCOUNT_TYPES[kind])}
    try:
        row = await create_account(
            ctx,
            AccountIn(name=name, emoji=None, kind=kind, type=chosen, currency=currency, balance=balance, as_of=day),
        )
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    card = await _card_after_write(ctx, row, "account_created")
    if "error" in card:
        return card
    out["display"] = card
    return out


@tool(
    "expenses.balance_set",
    "Set an existing account's balance as of a day; use expenses.account_create for a new account. account_id is the"
    " account's id from 'Your data' (or expenses.accounts): match the user's words to an account name yourself."
    " balance is a decimal"
    " string from 0 up to 9999999999999 with at most 2 decimals, in the account's currency."
    + _BALANCE
    + _AS_OF
    + " Returns the account with its new balance and a net worth card. The result not_found lists the user's accounts"
    " as candidates: pick the one the user meant and call again with its id, or ask them whether to add it with"
    " expenses.account_create; never create one unasked. When no account fits the user's words, call no other tool:"
    " ask whether to add it.",
)
async def expenses_balance_set(ctx: AppContext, account_id: str, balance: Balance, day: date | None = None) -> dict:
    row = await ctx.repo(ExpenseAccount).get(account_id)
    if row is None:
        return await _account_miss(ctx)
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await set_balance(ctx, row, balance, day)
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    card = await _card_after_write(ctx, row, "balance_set")
    if "error" in card:
        return card
    out["display"] = card
    return out


_FOLLOWING = " funds_following names the funds linked to this account, whose progress followed its balance."


@tool(
    "expenses.account_update",
    "Change one of the user's accounts, by its id from 'Your data' (or expenses.accounts): rename it, change its"
    ' emoji, or correct its kind or type ("doi ten Momo thanh Vi Momo"). Send only what changes. A renamed account'
    " keeps its balance and its history. The currency is fixed: money in another currency is another account"
    " (expenses.account_create). The balance moves only through expenses.balance_set, never here. emoji is one emoji."
    " kind is asset or debt; type is optional: for an asset cash, bank, ewallet, savings, investment, property or"
    " other; for a debt credit_card, loan or other. A kind change without type sets the type to other. A type of the"
    " other kind answers bad_account_type with the valid types, and changes nothing. Returns the account,"
    " funds_following and a net worth card."
    + _FOLLOWING
    + " After a kind change it also names the funds the change touched. When the kind becomes debt, those funds read"
    " unlinked afterwards: their progress is then the money put into them less what was spent from them; tell the"
    " user. When it becomes asset, funds linked to it follow its balance again. nothing_to_change means no field was"
    " sent: send the field"
    " the user asked to change." + _ACCOUNT_MISS,
)
async def expenses_account_update(
    ctx: AppContext,
    account_id: str,
    name: AccountName | None = None,
    emoji: CategoryEmoji | None = None,
    kind: Literal["asset", "debt"] | None = None,
    type: Literal["cash", "bank", "ewallet", "savings", "investment", "property", "credit_card", "loan", "other"]
    | None = None,
) -> dict:
    if name is None and emoji is None and kind is None and type is None:
        return {"error": "nothing_to_change"}
    row = await ctx.repo(ExpenseAccount).get(account_id)
    if row is None:
        return await _account_miss(ctx)
    new_kind = kind or row.kind
    # A kind change without a type is other, as account_create's missing type (Fable gate 2a item 2): the stored type
    # stays only while it is one of the new kind's.
    chosen = type or (row.type if row.type in ACCOUNT_TYPES[new_kind] else "other")
    if chosen not in ACCOUNT_TYPES[new_kind]:
        return {"error": "bad_account_type", "types": list(ACCOUNT_TYPES[new_kind])}
    before = await _funds_following(ctx, row)
    body = AccountEdit(name=name or row.name, emoji=row.emoji if emoji is None else emoji, kind=new_kind, type=chosen)
    try:
        row = await edit_account(ctx, str(row.id), body)
    except AppError as e:
        if e.code == "expenses_not_found":  # deleted between the read and the write
            return await _account_miss(ctx)
        return _error(e)
    # Before and after the write: a debt becoming an asset is followed again, an asset becoming a debt no longer, and
    # either way the user is told which funds the change touched.
    following = before + [n for n in await _funds_following(ctx, row) if n not in before]
    out = _account_row(row) | {"funds_following": following}
    card = await _card_after_write(ctx, row, "account_updated")
    if "error" in card:
        return card
    out["display"] = card
    return out


@tool(
    "expenses.account_delete",
    "Delete one of the user's accounts for good, by its id from 'Your data' (or expenses.accounts), only when the"
    " user asks to remove it. Its balance history is deleted with it, and it leaves the net worth. Expenses and loans"
    " do not change." + _FOLLOWING + " Each such fund is kept and reads unlinked afterwards: its progress is then the"
    " money put into it less what was spent from it; tell the user. funds_following is in the confirm target and in"
    " the result. Returns deleted (its id) and funds_following."
    + " It stays in the trash for 30 days: trash.restore puts it back. "
    + CONFIRM_RULE
    + _ACCOUNT_MISS,
)
async def expenses_account_delete(ctx: AppContext, account_id: str, confirm: str | None = None) -> dict:
    row = await ctx.repo(ExpenseAccount).get(account_id)
    if row is None:
        return await _account_miss(ctx)
    following = await _funds_following(ctx, row)
    target = _account_candidate(row) | {"funds_following": following}
    asked = await confirm_gate(
        ctx, tool="expenses.account_delete", key={"account_id": target["id"]}, target=target, confirm=confirm
    )
    if asked is not None:
        return asked
    try:
        await delete_account(ctx, target["id"])
    except AppError as e:
        # ScopedRepo.delete can also raise invalid_token (a deleted account): only a missing account is a miss.
        if e.code != "expenses_not_found":
            return _error(e)
        return await _account_miss(ctx)
    # The tool has no Undo to restore a link for (the REST delete keeps it for its Undo): clear it, so the fund reads
    # unlinked and a later fund_update does not fail with goal_account.
    unlinked: list[str] = []
    marks: dict[str, str] = {}
    for fund in await user_goals(ctx):
        if fund.account_id == target["id"]:
            await ctx.repo(ExpenseGoal).update(str(fund.id), {"account_id": None})
            unlinked.append(str(fund.id))
            marks[str(fund.id)] = contributions_mark(fund)
    # The funds it unlinked, so the trash's restore can link them again (trash spec §2.1), and their contributions as
    # they were, so it can tell the user about money put in while unlinked.
    await add_to_trash_extra(
        ctx, "expenses.accounts", target["id"], {"linked_goals": unlinked, "linked_goal_contributions": marks}
    )
    return {"deleted": target["id"], "funds_following": following}


# Loans (spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_LOAN_DATE = (
    " day is the user's local date, YYYY-MM-DD; never a future date, not before 2000-01-01; leave it out for today."
)
_LEND = (
    "Record money the user lent to a person or borrowed from one. It is not an expense, and it moves no account's"
    ' balance. direction is lent when the person owes the user ("cho Nam muon 500k", "Nam no toi 500k", "I lent Sam'
    ' $50") and borrowed when the user owes the person ("muon Lan 2tr", "I borrowed $200 from Sam"). person is the'
    ' name as the user said it. amount is a decimal string greater than 0, at most 2 decimals, such as "500000".'
    + _LOAN_DATE
    + " due is the day the user said it is to be paid back, YYYY-MM-DD; leave it out when they named none. note is"
    " anything else they said about it; leave it out when there is nothing. To fix a loan already recorded use"
    " expenses.loan_update, never a second expenses.lend; to remove one, expenses.loan_delete."
)
_LOAN_MISS = (
    " The result not_found lists the open loans as candidates: pick the one the user meant and call again with its id,"
    " or ask them."
)
_REPAY = (
    "Record that a loan was paid back, in part or in full: the person paid the user back, or the user paid the"
    ' person back ("Nam tra 200k roi", "da tra Lan 1tr", "Sam paid me back $50"). loan_id is the loan\'s id from'
    " 'Your data' (or expenses.loans): match the person the user named to a loan yourself. When two or more open loans"
    " fit, do not"
    " call this tool: ask which one and wait for the answer; never guess. amount is a decimal string greater"
    " than 0, at most 2 decimals, in the loan's"
    " currency; leave it out when everything that remains was paid."
    + _LOAN_DATE
    + " Returns the loan and a card. The result not_found lists the open loans as candidates: pick the one the user"
    " meant and call again with its id, or ask them whether to record a new one with expenses.lend. The result"
    " repay_over gives what remains: tell the user, never record more. A settled loan's id answers repay_over with"
    " remaining 0."
)
_LOANS = (
    "List the user's loans with their ids; call before expenses.repay, expenses.loan_update or expenses.loan_delete."
    " Returns loans and total (how many loans match in all). Each loan has its id, person, direction (lent: they owe"
    " the user, borrowed: the user owes them), what remains, its due date, repayments_count (how many repayments it"
    " has) and last_repayment (the latest one, amount and day, or null); the other repayments are not listed. A"
    " note is cut to 40 characters. Open loans only, unless include_settled."
)
_LOAN_UPDATE = (
    "Fix a loan the user already recorded, by its id from 'Your data' (or expenses.loans), or a settled loan's id"
    " from expenses.loans with include_settled: never record a second loan to correct the first"
    ' ("nhap nham, minh muon Lan 200k chu khong phai 2tr"). Send only what changes: person, direction (lent or'
    ' borrowed), amount (a decimal string greater than 0, at most 2 decimals, such as "200000"), currency (ISO 4217;'
    " it relabels the amounts and never converts them), day (the day of the loan, YYYY-MM-DD; never a future date,"
    " not before 2000-01-01), due (YYYY-MM-DD), clear_due=true to remove the due date, note (an empty note removes"
    " it). Its repayments stay as they are. Returns the loan and a card. nothing_to_change means no field was sent:"
    " send the field the user corrected. due_conflict means due and clear_due were both sent. repay_over means the"
    " new amount is below what was already repaid; repay_before_loan means the new day is after a repayment's date;"
    " future_date and date_too_old refuse the day. Each of those changes nothing: tell the user."
    " The result not_found lists every loan, open or settled, newest first, as candidates: pick the one the user"
    " meant and call again with its id, or ask them."
)
_LOAN_DELETE = (
    "Delete a loan for good, by its id from 'Your data' (or expenses.loans), only when the user asks to remove it"
    ' ("xoa khoan cho Nam muon di, nhap trung"). A loan that was paid back is not deleted: record that with'
    " expenses.repay. Its repayments go with it, and it leaves the net"
    " worth: what is lent or borrowed no longer counts. The confirm target carries its amount and repayment_count,"
    " how many repayments it has. Returns deleted (its id)."
    + " It stays in the trash for 30 days: trash.restore puts it back. "
    + CONFIRM_RULE
    + _LOAN_MISS
)


def _loan_row(row: ExpenseLoan) -> dict:
    return to_loan_out(row).model_dump(mode="json")


def _loan_listed(row: ExpenseLoan) -> dict:
    """A loan as expenses.loans lists it (REST keeps the whole row): the repayments as a count and the latest one, so
    one loan with 200 repayments can never fill the answer. The note is cut to 40 characters, so 20 loans at every
    field's cap fit dispatch's 8,000."""
    out = _loan_row(row)
    out.pop("repayments")
    if out["note"] is not None:
        out["note"] = shorten(out["note"], 40)
    latest = max(row.repayments, key=lambda r: r.date, default=None)
    out["repayments_count"] = len(row.repayments)
    out["last_repayment"] = None if latest is None else {"amount": f"{latest.amount:f}", "day": latest.date.isoformat()}
    return out


def _loan_brief(row: ExpenseLoan) -> dict:
    """A loan in expenses.net_worth's loans: who, which way, what remains and when, with its id."""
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
    currency: Currency,
    day: Day | None = None,
    due: Day | None = None,
    note: LoanNote | None = None,
) -> dict:
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await create_loan(
            ctx,
            LoanIn(
                person=person,
                direction=direction,
                amount=amount,
                currency=currency,
                date=day,
                due=due,
                note=note,
                repayments=[],
            ),
        )
    except AppError as e:
        return _error(e)
    out = _loan_row(row)
    out["display"] = _loan_card(row, "loan_added")
    return out


def _loan_candidate(row: ExpenseLoan) -> dict:
    return {
        "id": str(row.id),
        "name": row.person,
        "direction": row.direction,
        "currency": row.currency,
        "remaining": f"{remaining(row):f}",
    }


async def _loan_miss(ctx: AppContext) -> dict:
    """A loan id that is no loan of the user's: the open loans, in the view's order."""
    open_loans = [r for r in order_loans(await user_loans(ctx)) if remaining(r) > 0]
    return not_found("loan", [_loan_candidate(r) for r in open_loans])


async def _loan_miss_all(ctx: AppContext) -> dict:
    """The same miss for a tool that also takes a settled loan's id: every loan, open and settled, newest first."""
    loans = sorted(await user_loans(ctx), key=lambda r: (r.created_at, str(r.id)), reverse=True)
    return not_found("loan", [_loan_candidate(r) for r in loans])


@tool("expenses.repay", _REPAY)
async def expenses_repay(ctx: AppContext, loan_id: str, amount: Amount | None = None, day: Day | None = None) -> dict:
    row = await ctx.repo(ExpenseLoan).get(loan_id)
    if row is None:
        return await _loan_miss(ctx)
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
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
async def expenses_loans(ctx: AppContext, include_settled: bool = False) -> dict:
    rows = order_loans(await user_loans(ctx))
    if not include_settled:
        rows = [r for r in rows if remaining(r) > 0]
    return fit(lambda k: {"loans": [_loan_listed(r) for r in rows[:k]], "total": len(rows)}, len(rows))


@tool("expenses.loan_update", _LOAN_UPDATE)
async def expenses_loan_update(
    ctx: AppContext,
    loan_id: str,
    person: LoanPerson | None = None,
    direction: Literal["lent", "borrowed"] | None = None,
    amount: Amount | None = None,
    currency: Currency | None = None,
    day: Day | None = None,
    due: Day | None = None,
    clear_due: bool = False,
    note: LoanNote | None = None,
) -> dict:
    if due is not None and clear_due:
        return {"error": "due_conflict"}
    given = (person, direction, amount, currency, day, due, note)
    if all(v is None for v in given) and not clear_due:
        return {"error": "nothing_to_change"}
    row = await ctx.repo(ExpenseLoan).get(loan_id)
    if row is None:
        return await _loan_miss_all(ctx)
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    # The REST PUT's whole loan (spec 2a): what was not sent is read back, the repayments included, so check_loan
    # judges the new amount and date against them.
    body = LoanIn(
        person=person or row.person,
        direction=direction or row.direction,
        amount=row.amount if amount is None else amount,
        currency=currency or row.currency,
        date=day or row.date,
        due=None if clear_due else row.due if due is None else due,
        note=row.note if note is None else note,
        repayments=row.repayments,
    )
    try:
        row = await edit_loan(ctx, str(row.id), body)
    except AppError as e:
        if e.code == "expenses_not_found":  # deleted between the read and the write
            return await _loan_miss_all(ctx)
        return _error(e)
    out = _loan_row(row)
    out["display"] = _loan_card(row, "loan_updated")
    return out


@tool("expenses.loan_delete", _LOAN_DELETE)
async def expenses_loan_delete(ctx: AppContext, loan_id: str, confirm: str | None = None) -> dict:
    row = await ctx.repo(ExpenseLoan).get(loan_id)
    if row is None:
        return await _loan_miss(ctx)
    target = _loan_candidate(row) | {"amount": f"{row.amount:f}", "repayment_count": len(row.repayments)}
    asked = await confirm_gate(
        ctx, tool="expenses.loan_delete", key={"loan_id": target["id"]}, target=target, confirm=confirm
    )
    if asked is not None:
        return asked
    try:
        await delete_loan(ctx, target["id"])
    except AppError as e:
        # ScopedRepo.delete can also raise invalid_token (a deleted account): only a missing loan is a miss.
        if e.code != "expenses_not_found":
            return _error(e)
        return await _loan_miss(ctx)
    return {"deleted": target["id"]}


# Funds (spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_GOAL_CREATE = (
    "Create a fund (a savings goal) the user saves toward; to change one use expenses.fund_update. A fund has a"
    " target amount and, if they said one, the day they want it by"
    ' ("tao quy mua laptop 20tr", "lap quy Tet 10tr", "start an emergency fund of $3000"). Only when the user asked'
    " for a new fund or agreed to one you proposed in an earlier turn; never create one because a fund they named"
    " was not found. Returns the fund and"
    " a card. It is not an expense, and it moves no account's balance. name is the fund's name without the word fund"
    " (quy). target is a"
    ' decimal string greater than 0, at most 2 decimals, such as "20000000".'
    " due is the day they want it by, YYYY-MM-DD; leave it out when they named"
    " none. account_id links the fund to one of the user's asset accounts, by its id from 'Your data' (or"
    " expenses.accounts), so the"
    " fund's progress is that account's balance; leave it out unless the user asked for it. With an account, the fund"
    " is in the account's currency; a different currency answers goal_account."
    " The result not_found lists the asset accounts as candidates: pick the one the user"
    " meant and call again with its id. Call it even when 'Your data' already lists a fund with that name, and never"
    " change that fund instead. The result exists means the user already has a fund with that name: offer"
    " to change it with expenses.fund_update instead of creating another. A second fund with the same name is made on"
    " the Funds screen. The result's pace is how much to save a month; quote it as given, in the fund's currency, and"
    " never convert it to other units."
)
_GOAL_ADD = (
    "Put money into one of the user's funds or take some out. A positive amount puts money in"
    ' ("de danh 2tr cho quy Tet", "bo 500k vao quy khan cap", "put $100 in my laptop fund"); a negative one takes it'
    ' out ("rut 500k tu quy khan cap", "take $50 out of the trip fund"). It is not an expense, and it moves no'
    " account's balance. fund_id is the id from 'Your data' (or expenses.funds): match the user's words to a fund name"
    " yourself."
    ' amount is a nonzero decimal string with at most 2 decimals, in the fund\'s currency, such as "2000000" or'
    ' "-500000"; negative takes money out. day is the user\'s local'
    " date, YYYY-MM-DD; never a future date, not before 2000-01-01; leave it out for today. note is anything"
    " else they said about it; leave"
    " it out when there is nothing. Returns the fund and a card. When no fund fits the user's words, call no other"
    " tool: name the funds they have and ask whether to create one; never call expenses.fund_create in the same turn."
    " The result not_found lists every fund as candidates: pick the one the user meant and call again with its id, or"
    " ask them -- never create one unasked. The result"
    " linked_goal means the fund follows an account's balance: use expenses.balance_set on that account instead. The"
    " result goal_overdrawn gives what the fund holds: tell the user, never take out more."
    " Spending money from a fund is not taking it out: log the expense with expenses.log and its fund_id."
    " To rename or change a fund use expenses.fund_update; to delete one, expenses.fund_delete."
)
_FUND_MISS = (
    " The result not_found lists every fund as candidates: pick the one the user meant and call again with its id, or"
    " ask them."
)
_GOAL_UPDATE = (
    "Change one of the user's funds: its name or emoji, its target amount, the day they want it by (due, YYYY-MM-DD),"
    " or clear_due to remove the date; or link it to an asset account (account_id) or drop the link (unlink)"
    ' ("dat han quy Mua nha 23/10/2030", "doi muc tieu quy Tet thanh 15tr", "doi ten quy xe may thanh quy SH"). Send'
    " only what changes. To delete a fund use expenses.fund_delete. Returns the fund and a card. Its pace is how much"
    " to save a month; quote it as given, in the fund's currency, and never convert it to other units."
    " fund_id is the id from 'Your data' (or expenses.funds): match the user's words to a fund name yourself."
    " name is the fund's new name, leaving out the word quy; emoji is one emoji."
    ' target is a decimal string greater than 0, at most 2 decimals, such as "15000000", in the fund\'s currency.'
    " due may be any day, past or future; never pass it with clear_due (due_conflict)."
    " account_id links the fund to one of the user's asset accounts in the fund's currency, by its id from 'Your data'"
    " (or expenses.accounts), so the fund's progress is that account's balance; unlink=true drops the link, and its"
    " progress is then the money put into it less what was spent from it. Never pass both (link_conflict)."
    " nothing_to_change means no field was sent: send the field the user asked to change. The result exists means"
    " another fund already has that name and nothing changed: tell the user and ask for another name, or whether"
    " they meant that fund."
    + _FUND_MISS
    + " An account_id that is no asset account of the user's answers not_found with entity account, listing the asset"
    " accounts as candidates. The result goal_account means the account is not in the fund's currency, or the fund's"
    " stored link points to an account that is gone or changed: link another with account_id or drop the link with"
    " unlink=true, then make the change."
)
_GOALS = (
    "The user's funds and savings goals, as funds and total (how many there are), each with its id, which"
    " expenses.fund_add, expenses.fund_update and"
    " expenses.fund_delete need: each fund's progress toward its target, its due date, how much to save each"
    " month to make it in time (pace; quote it as given, in the fund's currency, and never convert it to other"
    " units), how many months it is overdue, whether it is reached, and the account it"
    ' follows. Use it for "tiet kiem duoc bao nhieu roi", "quy Tet duoc bao nhieu roi", "how much have I saved".'
    " To rename or change a fund use expenses.fund_update; to delete one, expenses.fund_delete."
)
_GOAL_DELETE = (
    "Delete one of the user's funds for good, by its id from 'Your data' (or expenses.funds), only when the user asks"
    ' to remove it ("xoa quy khan cap"). The fund is deleted with every amount put into it or taken out of it; no'
    " account's balance changes. The months it was saved in show more money left, as money put into the fund no longer"
    " counts as set aside. Expenses paid from it are kept: they read as paid from a fund with no name, and"
    " still stay out of the month's budget. expenses_from_it in the confirm target is how many there are. Returns"
    " deleted (its id)."
    + " It stays in the trash for 30 days: trash.restore puts it back. "
    + CONFIRM_RULE
    + _FUND_MISS
)
_RENAME_TWIN = (
    "Another fund already has that name; nothing changed. Tell the user, and ask for another name or whether they"
    " meant that fund."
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
    return to_goal_out(row, await user_accounts(ctx), _net_today(ctx), await fund_sums(ctx), await read_start_day(ctx))


@tool("expenses.fund_create", _GOAL_CREATE + _CURRENCY)
async def expenses_fund_create(
    ctx: AppContext,
    name: GoalName,
    target: Amount,
    currency: Currency,
    due: Day | None = None,
    account_id: str | None = None,
) -> dict:
    rows = await user_goals(ctx)
    twin = next((r for r in rows if same_name(name, r.name)), None)
    if twin is not None:
        # The create guard (tool contract v2 §3.3): money would split across two funds. Names are unique to the chat
        # only: the model offers fund_update, and the Funds screen can still make a twin.
        return exists("fund", _goal_row(await _goal_now(ctx, twin)))
    linked = None
    if account_id is not None:
        # Asset accounts only (deviation 8): a debt is no fund, so its id misses like a name does.
        linked = await ctx.repo(ExpenseAccount).get(account_id)
        if linked is None or linked.kind != "asset":
            assets = [r for r in await user_accounts(ctx) if r.kind == "asset"]
            return not_found("account", [_account_candidate(r) for r in assets], hint=ASSETS_ONLY_HINT)
    # Not the account's currency? create_goal refuses it (goal_account), never converts.
    try:
        row = await create_goal(
            ctx,
            GoalIn(
                name=name,
                emoji=None,
                currency=currency,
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
    answer["display"] = _goal_card(out, "goal_created")
    return answer


async def _goal_of(ctx: AppContext, fund_id: str):
    """The user's fund with this id, else the not_found answer listing every fund."""
    row = await ctx.repo(ExpenseGoal).get(fund_id)
    return row if row is not None else await _fund_miss(ctx)


@tool("expenses.fund_add", _GOAL_ADD)
async def expenses_fund_add(
    ctx: AppContext, fund_id: str, amount: SignedAmount, day: Day | None = None, note: GoalNote | None = None
) -> dict:
    row = await _goal_of(ctx, fund_id)
    if isinstance(row, dict):
        return row
    accounts = await user_accounts(ctx)
    account = resolve_account(row, accounts)
    if account is not None:
        return {"error": "linked_goal", "account": account.name, "use": "expenses.balance_set"}
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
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


@tool("expenses.fund_update", _GOAL_UPDATE)
async def expenses_fund_update(
    ctx: AppContext,
    fund_id: str,
    target: Amount | None = None,
    due: Day | None = None,
    clear_due: bool = False,
    name: GoalName | None = None,
    emoji: CategoryEmoji | None = None,
    account_id: str | None = None,
    unlink: bool = False,
) -> dict:
    if due is not None and clear_due:
        return {"error": "due_conflict"}
    if account_id is not None and unlink:
        return {"error": "link_conflict"}
    given = (target, due, name, emoji, account_id)
    if all(v is None for v in given) and not clear_due and not unlink:
        return {"error": "nothing_to_change"}
    row = await _goal_of(ctx, fund_id)
    if isinstance(row, dict):
        return row
    if name is not None:
        # fund_create's twin guard, against the other funds only (Fable gate 2a item 6): a fund may take its own name
        # in another spelling.
        twin = next(
            (r for r in await user_goals(ctx) if r.id != row.id and same_name(name, r.name)),
            None,
        )
        if twin is not None:
            return exists("fund", _goal_row(await _goal_now(ctx, twin)), hint=_RENAME_TWIN)
    link = row.account_id
    if unlink:
        link = None
    elif account_id is not None:
        # Asset accounts only, as fund_create (deviation 8): a debt's id misses like a name does.
        linked = await ctx.repo(ExpenseAccount).get(account_id)
        if linked is None or linked.kind != "asset":
            assets = [r for r in await user_accounts(ctx) if r.kind == "asset"]
            return not_found("account", [_account_candidate(r) for r in assets], hint=ASSETS_ONLY_HINT)
        link = str(linked.id)
    # Through edit_goal, as the REST whole-goal edit: the currency stays and check_goal runs, so a link to an account
    # in another currency, or a stored link whose account is gone, answers goal_account. A due date is any day
    # (spec §1.1), so check_day never runs on it. edit_goal is read-then-$set; write tools run one at a time
    # (server/agent/registry.py), so two updates on one fund in one turn do not lose one.
    body = GoalIn(
        name=name or row.name,
        emoji=row.emoji if emoji is None else emoji,
        currency=row.currency,
        target=row.target if target is None else target,
        due=None if clear_due else row.due if due is None else due,
        account_id=link,
        contributions=row.contributions,
    )
    try:
        row = await edit_goal(ctx, str(row.id), body)
    except AppError as e:
        if e.code == "expenses_not_found":  # deleted between the read and the write
            return await _fund_miss(ctx)
        return _error(e)
    out = await _goal_now(ctx, row)
    return _goal_row(out) | {"display": _goal_card(out, "goal_updated")}


@tool("expenses.fund_delete", _GOAL_DELETE)
async def expenses_fund_delete(ctx: AppContext, fund_id: str, confirm: str | None = None) -> dict:
    row = await _goal_of(ctx, fund_id)
    if isinstance(row, dict):
        return row
    paid_from_it = await ctx.repo(Expense).count(Expense.fund == str(row.id))
    target = _goal_row(await _goal_now(ctx, row)) | {"expenses_from_it": paid_from_it}
    asked = await confirm_gate(
        ctx, tool="expenses.fund_delete", key={"fund_id": target["id"]}, target=target, confirm=confirm
    )
    if asked is not None:
        return asked
    try:
        await delete_goal(ctx, target["id"])
    except AppError as e:
        # ScopedRepo.delete can also raise invalid_token (a deleted account): only a missing fund is a miss.
        if e.code != "expenses_not_found":
            return _error(e)
        return await _fund_miss(ctx)
    return {"deleted": target["id"]}


@tool("expenses.funds", _GOALS, read_only=True)
async def expenses_funds(ctx: AppContext) -> dict:
    rows = [_goal_row(g) for g in (await goals_out(ctx, _net_today(ctx))).goals]
    return fit(lambda k: {"funds": rows[:k], "total": len(rows)}, len(rows))


# Income-lite (Phase 4 spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_INCOME = (
    "Log money the user received: a salary, a bonus, freelance pay, money given to them"
    ' ("nhan luong 20tr", "duoc thuong 5tr", "got paid $3000"). It is not an expense, and it moves no account\'s'
    ' balance. title is what it was, in the user\'s words ("Luong", "Thuong", "Freelance"). amount is a decimal'
    ' string greater than 0, at most 2 decimals, such as "20000000".'
    + _LOAN_DATE
    + ' A person paying the user back ("Nam tra to 500k") is not an income; use expenses.repay. A balance'
    ' ("VCB con 30tr") is not an income; use expenses.balance_set. Money taken out of a fund is not an income; use'
    " expenses.fund_add. The result's left is what is left, in that currency, of the user's month holding the income:"
    " its income less its"
    " spending less what went into funds. To fix an income already logged use expenses.income_update, never a second"
    " expenses.income; to remove one, expenses.income_delete; expenses.incomes lists them with ids."
)


async def _income_answer(ctx: AppContext, row, event: str) -> dict:
    """The income, its month's Left in its currency after it (spec §5.2) and its card."""
    start_day = await read_start_day(ctx)
    month = period_of(row.received_on, start_day)
    figures = await figures_of(ctx, month, start_day)
    left = next((f"{f.left:f}" for f in figures if f.currency == row.currency), f"{row.amount:f}")
    out = to_income_out(row).model_dump(mode="json")
    out["left"] = left
    out["display"] = _income_card(row, left, event, _period_params(month, start_day))
    return out


def _income_card(row, left: str, event: str, period: dict) -> dict:
    # Spec §5.2: exactly these 9 params, read only by Expenses' own ChatCard; `event` is inside params, as on every
    # Expenses card: income_logged or income_updated (audit A3 §3.6). The title is the income's own: data, not prose.
    # periodFrom/periodTo are the days of the user's month holding it (pay-period spec §2.6).
    return {
        "app_id": "expenses",
        "title": row.title,
        "params": {
            "incomeId": str(row.id),
            "title": row.title,
            "amount": f"{row.amount:f}",
            "currency": row.currency,
            "day": row.received_on.isoformat(),
            "left": left,
            **period,
            "event": event,
        },
    }


@tool("expenses.income", _INCOME + _CURRENCY)
async def expenses_income(
    ctx: AppContext,
    amount: Amount,
    title: IncomeTitle,
    currency: Currency,
    day: Day | None = None,
) -> dict:
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await create_income(ctx, IncomeIn(amount=amount, currency=currency, title=title, received_on=day))
    except AppError as e:
        return _error(e)
    return await _income_answer(ctx, row, "income_logged")


# Measured (test_a_full_incomes_page_and_an_income_miss_fit_the_dispatchers_cap): a row at every field's cap is about
# 242 characters, so 30 with the envelope are about 7,370 of dispatch's 8,000. MONTH_CAP (500) would cut the JSON.
INCOME_LIST_CAP = 30
_INCOME_MISS = (
    " not_found lists the user's newest incomes, in any month, as candidates (name is the title): pick the one the"
    " user meant and call again with its id, or ask them."
)


def _income_candidate(row: ExpenseIncome) -> dict:
    """An income as a miss lists it and a delete names it: expenses.incomes' row, the title under name."""
    out = to_income_out(row).model_dump(mode="json")
    return {"id": out.pop("id"), "name": out.pop("title"), **out}


async def _income_miss(ctx: AppContext) -> dict:
    """An income id that is no income of the user's (audit A3 §3.3): the newest in any month, not the current month
    alone, so last month's salary is offered on the 1st. 20 rows at every cap are about 5,100 characters."""
    repo = ctx.repo(ExpenseIncome)
    rows = await repo.find().sort("-received_on", "-_id").limit(NEWEST_CANDIDATES).to_list()
    return not_found("income", [_income_candidate(r) for r in rows], total=await repo.count())


@tool(
    "expenses.incomes",
    "List the user's incomes in one month, newest first, to find one to fix or remove: each row has its id (which"
    " expenses.income_update and expenses.income_delete need), amount (a decimal string), currency, title and"
    " received_on (YYYY-MM-DD). Returns month, from_day and to_day (its days), incomes (at most 30 rows) and total"
    " (how many incomes the month has in all, so total above the rows means more were not shown). To log a new"
    " income use expenses.income." + _MONTH,
    read_only=True,
)
async def expenses_incomes(ctx: AppContext, month: Month | None = None) -> dict:
    start_day = await read_start_day(ctx)
    month = _month(ctx, month, start_day)
    if month is None:
        return {"error": "timezone_unknown"}
    start, end = period_range(month, start_day)
    rows = await month_incomes(ctx, start, end, INCOME_LIST_CAP)
    total = await count_incomes(ctx, start, end)
    return fit(
        lambda k: {
            "month": month,
            **span(start, end),
            "incomes": [to_income_out(r).model_dump(mode="json") for r in rows[:k]],
            "total": total,
        },
        len(rows),
    )


@tool(
    "expenses.income_update",
    "Fix an income the user already logged, by its id (from expenses.incomes or expenses.income's result): never "
    "log a second one to correct the first. Send only what changes: amount (a decimal string greater than 0 with "
    'at most 2 decimals, such as "22000000"), currency (ISO 4217; it relabels the amount and never converts it), '
    "title, day (YYYY-MM-DD; never a future date, not before 2000-01-01). Returns the income, the month's left "
    "in its currency, and a card. future_date and date_too_old change nothing. nothing_to_change means no field "
    "was sent: send the field the user corrected." + _INCOME_MISS,
)
async def expenses_income_update(
    ctx: AppContext,
    income_id: str,
    amount: Amount | None = None,
    currency: Currency | None = None,
    title: IncomeTitle | None = None,
    day: Day | None = None,
) -> dict:
    # expenses.income's order (audit A3 §3.3): future_date, then check_day inside edit_income.
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    # Nothing sent rewrites nothing and shows no "Income updated" card: a change that did not happen is not reported.
    if amount is None and currency is None and title is None and day is None:
        return {"error": "nothing_to_change"}
    row = await ctx.repo(ExpenseIncome).get(income_id)
    if row is None:
        return await _income_miss(ctx)
    body = IncomeIn(
        amount=row.amount if amount is None else amount,
        currency=currency or row.currency,
        title=title or row.title,
        received_on=day or row.received_on,
    )
    try:
        row = await edit_income(ctx, str(row.id), body)
    except AppError as e:
        if e.code == "expenses_not_found":  # deleted between the read and the write
            return await _income_miss(ctx)
        return _error(e)
    return await _income_answer(ctx, row, "income_updated")


@tool(
    "expenses.income_delete",
    "Delete incomes for good, by their ids (from expenses.incomes or expenses.income's result), one to 20, only when"
    " the user asks to remove them. Returns deleted: id, amount, currency, title and received_on of each income this"
    " call deleted."
    + " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the incomes. When any id matches no"
    " income, nothing changed: the result is the not_found error with the missed ids under ids and the newest incomes,"
    " in any month, as candidates (name is the title):" + MISS_RETRY + PARTIAL_RULE,
)
async def expenses_income_delete(ctx: AppContext, income_ids: DeleteIds, confirm: str | None = None) -> dict:
    repo = ctx.repo(ExpenseIncome)

    async def remove(row: ExpenseIncome) -> dict | None:
        # None: gone since the read.
        return to_income_out(row).model_dump(mode="json") if await repo.delete(str(row.id)) is not None else None

    return await delete_set(
        ctx,
        tool="expenses.income_delete",
        arg="income_ids",
        plural="incomes",
        ids=income_ids,
        confirm=confirm,
        get=repo.get,
        remove=remove,
        show=_income_candidate,
        miss=lambda: _income_miss(ctx),
    )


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
    expenses_month_start_set,
    expenses_net_worth,
    expenses_accounts,
    expenses_account_create,
    expenses_balance_set,
    expenses_account_update,
    expenses_account_delete,
    expenses_lend,
    expenses_repay,
    expenses_loans,
    expenses_loan_update,
    expenses_loan_delete,
    expenses_fund_create,
    expenses_fund_add,
    expenses_fund_update,
    expenses_fund_delete,
    expenses_funds,
    expenses_income,
    expenses_incomes,
    expenses_income_update,
    expenses_income_delete,
]
