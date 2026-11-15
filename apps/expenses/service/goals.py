"""Funds and savings goals (spec §1.1, §2): a goal's progress is a linked asset account's balance, or the sum of the
money the user recorded into it. Progress, ratio, pace and reached are derived when read, never stored, and so is
whether the link still holds. Nothing here moves an account's balance or the net worth: a goal earmarks money the net
worth already counts."""

import json
from datetime import UTC, date, datetime
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

from pydantic import ValidationError

from server.sdk import AppContext, AppError

from .accounts import check_day, to_account_out, user_accounts
from .budgets import plain_amount
from .models import (
    CONTRIBUTION_CAP,
    GOAL_CAP,
    Contribution,
    Expense,
    ExpenseGoal,
    FundOption,
    GoalDeleted,
    GoalIn,
    GoalOut,
    GoalPace,
    GoalsOut,
    to_mongo,
)
from .period import key_index, period_of
from .settings import read_start_day

# ratio's places on the wire (spec §3).
_RATIO_PLACES = Decimal("0.0001")


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def resolve_account(goal, accounts: list):
    """Spec §1.1's read-time resolution: the goal's account while it is still one of the user's asset accounts in the
    goal's currency, else None, and the goal reads as unlinked. Deleting an account writes nothing here, so its Undo
    relinks the goal."""
    if goal.account_id is None:
        return None
    return next(
        (a for a in accounts if str(a.id) == goal.account_id and a.kind == "asset" and a.currency == goal.currency),
        None,
    )


def contributions_mark(goal) -> str:
    """A fund's contributions as one comparable string, money exact: the account trash compares the one taken when the
    tool's delete unlinked the fund with the one at restore, to tell whether money went in meanwhile."""
    return json.dumps([c.model_dump(mode="json") for c in goal.contributions])


def contributed(goal) -> Decimal:
    """Σ contributions, each signed."""
    return plain_amount(sum((c.amount for c in goal.contributions), Decimal(0)))


def progress(goal, account, spent: Decimal) -> Decimal:
    """Spec §2: a resolved account's balance, else Σ contributions less what the fund paid for (plan 2), which may take
    it below 0. A linked fund's balance is the user's to update, so what it paid for is not taken off again (ruling 4).
    """
    return account.balance if account is not None else plain_amount(contributed(goal) - spent)


def spent_of(goal, sums: dict) -> Decimal:
    """What the goal paid for: its expenses in its own currency (ruling 5). `sums` is fund_sums'."""
    return sums.get((str(goal.id), goal.currency), Decimal(0))


def ratio(have: Decimal, target: Decimal) -> Decimal:
    """clamp(progress ÷ target, 0, 1), floored to 4 places (spec §2, §3, deviation 2): a bar never reads full before
    the goal is reached."""
    return min(max(have / target, Decimal(0)), Decimal(1)).quantize(_RATIO_PLACES, ROUND_FLOOR)


def month_gap(start: date, end: date, start_day: int) -> int:
    """The user's months from start's to end's (pay-period spec §3): under start day 15, 14 Dec is still November's."""
    return key_index(period_of(end, start_day)) - key_index(period_of(start, start_day))


def pace(target: Decimal, have: Decimal, due: date | None, today: date, start_day: int) -> GoalPace | None:
    """Spec §2: a dated, unreached goal due today or later saves what is left over the months left in the user's months,
    this month counted,
    rounded up to the whole unit, which is 1 in every currency (deviation 2)."""
    if due is None or have >= target or due < today:
        return None
    months_left = month_gap(today, due, start_day) + 1
    per_month = ((target - have) / months_left).to_integral_value(ROUND_CEILING)
    return GoalPace(per_month=plain_amount(per_month), months_left=months_left)


def overdue_months(target: Decimal, have: Decimal, due: date | None, today: date, start_day: int) -> int | None:
    """Spec §2: a dated, unreached goal past its date is at least one of the user's months overdue."""
    if due is None or have >= target or due >= today:
        return None
    return max(1, month_gap(due, today, start_day))


def is_reached(have: Decimal, target: Decimal) -> bool:
    return have >= target


def to_goal_out(row, accounts: list, today: date, sums: dict, start_day: int) -> GoalOut:
    account = resolve_account(row, accounts)
    spent = spent_of(row, sums)
    have = progress(row, account, spent)
    return GoalOut(
        id=str(row.id),
        name=row.name,
        emoji=row.emoji,
        currency=row.currency,
        target=row.target,
        due=row.due,
        account_id=None if account is None else str(account.id),
        account_name=None if account is None else account.name,
        contributions=row.contributions,
        progress=have,
        ratio=ratio(have, row.target),
        reached=is_reached(have, row.target),
        pace=pace(row.target, have, row.due, today, start_day),
        overdue_months=overdue_months(row.target, have, row.due, today, start_day),
        spent=spent,
    )


def check_goal(body: GoalIn, accounts: list) -> None:
    """Spec §1.1: every contribution dated as every write is, a link only to one of the user's asset accounts in the
    goal's currency, and never more taken out than put in, counted at the end (a withdrawal dated before a deposit
    logged later passes)."""
    for c in body.contributions:
        check_day(c.date)
    if body.account_id is not None and resolve_account(body, accounts) is None:
        raise AppError("expenses_goal_account", status_code=422)
    if contributed(body) < 0:
        raise AppError("expenses_goal_overdrawn", status_code=422)


def _contributions(rows) -> list[dict]:
    # Date order, stable, each amount plain and an empty note none: the stored list is what GoalOut answers.
    return [
        {"amount": plain_amount(c.amount), "date": c.date, "note": c.note or None}
        for c in sorted(rows, key=lambda c: c.date)
    ]


def _fields(body: GoalIn) -> dict:
    return {
        "name": body.name,
        "emoji": body.emoji,
        "currency": body.currency,
        "target": plain_amount(body.target),
        "due": body.due,
        "account_id": body.account_id,
        "contributions": _contributions(body.contributions),
    }


async def user_goals(ctx: AppContext) -> list[ExpenseGoal]:
    """Every goal of the user's, oldest first: at most GOAL_CAP."""
    return await ctx.repo(ExpenseGoal).find().sort("created_at", "_id").to_list()


async def fund_sums(ctx: AppContext) -> dict[tuple[str, str], Decimal]:
    """Σ the user's fund expenses by (goal id, currency) (spec §2, §4.5): one $group over the rows that carry a fund,
    exact over Decimal128 on Mongo 4.4. ponytail: no index on `fund` (ruling 17); the (user_id, …) prefix bounds the
    scan to one user's expenses."""
    rows = (
        await ctx.repo(Expense)
        .find(Expense.fund != None)  # noqa: E711
        .aggregate([{"$group": {"_id": {"fund": "$fund", "currency": "$currency"}, "total": {"$sum": "$amount"}}}])
        .to_list()
    )
    return {(r["_id"]["fund"], r["_id"]["currency"]): plain_amount(Decimal(str(r["total"]))) for r in rows}


def names_of(rows: list) -> dict[str, str]:
    """Each goal's name by id: what an expense's `fund_name` reads (spec §3)."""
    return {str(r.id): r.name for r in rows}


async def fund_names(ctx: AppContext) -> dict[str, str]:
    """names_of every goal of the user's. A deleted goal is absent, so its expenses read "from a fund"."""
    return names_of(await user_goals(ctx))


def fund_option(row) -> FundOption:
    return FundOption(id=str(row.id), name=row.name, emoji=row.emoji, currency=row.currency)


async def check_expense_fund(ctx: AppContext, before, fund: str | None, currency: str) -> None:
    """Spec §1.2: an expense's fund is one of the user's goals in the expense's currency, else 422 expenses_bad_fund.
    Checked only when it changes (ruling 3): a new expense with one (`before` is None), a different fund, or another
    currency with the fund kept. A fund the expense already had is not checked again, so a deleted goal's expenses stay
    editable."""
    if fund is None or (before is not None and fund == before.fund and currency == before.currency):
        return
    goal = await ctx.repo(ExpenseGoal).get(fund)
    if goal is None or goal.currency != currency:
        raise AppError("expenses_bad_fund", status_code=422)


def order_goals(rows: list, accounts: list, sums: dict) -> list:
    """Spec §2's orders: open goals by due date, soonest first and undated last, ties oldest first; then reached ones,
    newest first. Reached is read after spending (`sums`)."""
    reached = {
        str(r.id) for r in rows if is_reached(progress(r, resolve_account(r, accounts), spent_of(r, sums)), r.target)
    }
    open_ = sorted(
        (r for r in rows if str(r.id) not in reached),
        key=lambda r: (r.due is None, r.due or date.max, r.created_at, str(r.id)),
    )
    done = sorted((r for r in rows if str(r.id) in reached), key=lambda r: (r.created_at, str(r.id)), reverse=True)
    return open_ + done


async def goals_out(ctx: AppContext, today: date) -> GoalsOut:
    """GET /goals (spec §3): every goal in §2's order, and every asset account for the sheet's link picker."""
    accounts = await user_accounts(ctx)
    sums = await fund_sums(ctx)
    day = await read_start_day(ctx)
    rows = order_goals(await user_goals(ctx), accounts, sums)
    return GoalsOut(
        goals=[to_goal_out(r, accounts, today, sums, day) for r in rows],
        accounts=[to_account_out(a) for a in accounts if a.kind == "asset"],
    )


async def goal_out(ctx: AppContext, row: ExpenseGoal) -> GoalOut:
    """One goal after a REST write, its pace dated by the server's UTC day (deviation 3): the clients reload the list
    with their own day."""
    return to_goal_out(
        row, await user_accounts(ctx), datetime.now(UTC).date(), await fund_sums(ctx), await read_start_day(ctx)
    )


async def find_goal(ctx: AppContext, goal_id: str) -> ExpenseGoal:
    row = await ctx.repo(ExpenseGoal).get(goal_id)
    if row is None:
        raise _not_found()
    return row


async def create_goal(ctx: AppContext, body: GoalIn) -> ExpenseGoal:
    check_goal(body, await user_accounts(ctx))
    if await ctx.repo(ExpenseGoal).count() >= GOAL_CAP:
        raise AppError("expenses_goal_limit", status_code=409)
    return await ctx.repo(ExpenseGoal).insert(**_fields(body))


async def edit_goal(ctx: AppContext, goal_id: str, body: GoalIn) -> ExpenseGoal:
    """PUT: the whole goal (spec §3). The currency is fixed at creation; linking or unlinking keeps the contributions
    the body carries."""
    row = await find_goal(ctx, goal_id)
    if body.currency != row.currency:
        raise AppError("expenses_goal_currency", status_code=422)
    check_goal(body, await user_accounts(ctx))
    updated = await ctx.repo(ExpenseGoal).update(goal_id, to_mongo(_fields(body)))
    if updated is None:
        raise _not_found()  # deleted meanwhile
    return updated


async def add_to_goal(ctx: AppContext, row: ExpenseGoal, amount: Decimal, day: date, note: str | None) -> ExpenseGoal:
    """One contribution more (spec §3): expenses.fund_add's write. A linked goal's progress is its account's balance, so
    nothing is recorded into it while the link resolves (deviation 5).

    ponytail: read, then `$set` the whole list, as loans.repay. The agent runs write tools one at a time
    (server/agent/registry.py sets `sequential`), so only two writers outside one turn (two devices, the screen beside
    the chat) can still both read and both `$set`, losing one contribution while both report success. The later fix is
    an atomic `$push` in the SDK.
    """
    check_day(day)
    if resolve_account(row, await user_accounts(ctx)) is not None:
        raise AppError("expenses_goal_linked", status_code=409)
    if len(row.contributions) >= CONTRIBUTION_CAP:
        raise AppError("expenses_contributions_full", status_code=409)
    if contributed(row) + amount < 0:
        raise AppError("expenses_goal_overdrawn", status_code=422)
    listed = [*row.contributions, Contribution(amount=amount, date=day, note=note or None)]
    updated = await ctx.repo(ExpenseGoal).update(str(row.id), to_mongo({"contributions": _contributions(listed)}))
    if updated is None:
        raise _not_found()
    return updated


async def delete_goal(ctx: AppContext, goal_id: str) -> GoalDeleted:
    # The answer is built before anything is deleted: should it fail, the goal stays.
    row = await find_goal(ctx, goal_id)
    out = GoalDeleted(id=str(row.id), goal=await goal_out(ctx, row), created_at=row.created_at)
    if await ctx.repo(ExpenseGoal).delete(goal_id) is None:
        raise _not_found()  # deleted meanwhile
    return out


async def restore_goal(ctx: AppContext, goal_id: str, body: GoalDeleted) -> ExpenseGoal:
    if body.id != goal_id or body.goal.id != goal_id:
        raise _not_found()
    g = body.goal
    # The body is the client's word: check all of it before restore() claims the one-time marker, so a rejected body
    # leaves the Undo usable.
    try:
        fields = GoalIn(
            name=g.name,
            emoji=g.emoji,
            currency=g.currency,
            target=g.target,
            due=g.due,
            account_id=g.account_id,
            contributions=g.contributions,
        )
    except ValidationError:
        raise _not_found() from None
    return await put_back_goal(ctx, goal_id, fields, body.created_at)


async def put_back_goal(ctx: AppContext, goal_id: str, fields: GoalIn, created_at: datetime) -> ExpenseGoal:
    """The restore past its body checks: the REST Undo and the trash (trash spec §2.1) both end here."""
    accounts = await user_accounts(ctx)
    # A link whose account has gone since the delete comes back unlinked: the Undo is the fund's (deviation 6).
    if fields.account_id is not None and resolve_account(fields, accounts) is None:
        fields = fields.model_copy(update={"account_id": None})
    check_goal(fields, accounts)
    if await ctx.repo(ExpenseGoal).count() >= GOAL_CAP:
        raise AppError("expenses_goal_limit", status_code=409)
    # ScopedRepo.restore brings back only a goal this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseGoal).restore(goal_id, **_fields(fields), created_at=created_at)
    if row is None:
        raise _not_found()
    return row
