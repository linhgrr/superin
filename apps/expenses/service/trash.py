"""What the trash puts back (trash spec §2.1): one kind per deletable thing. Each restore builds the body the REST Undo
takes from the stored snapshot and `extra`, then calls the same service function, so the invariants (the category
remap, the caps, the fund and account links) live in one place. A refusal is an error dict, never a raise."""

from collections.abc import Awaitable, Callable
from functools import wraps

from server.sdk import AppContext, AppError, TrashItem, TrashKind

from .accounts import restore_account
from .categories import DEFAULTS, put_back_expense, restore_category
from .goals import contributions_mark, put_back_goal
from .incomes import restore_income
from .loans import put_back_loan
from .models import (
    AccountDeleted,
    AccountOut,
    CategoryDeleted,
    CategoryOut,
    Expense,
    ExpenseAccount,
    ExpenseCategory,
    ExpenseGoal,
    ExpenseIn,
    ExpenseIncome,
    ExpenseLoan,
    GoalIn,
    IncomeIn,
    LoanIn,
    MovedLimit,
    SnapshotRow,
)

Restore = Callable[[AppContext, TrashItem], Awaitable[dict]]
# ASCII, as every text the model reads.
RELINKED_NOTE = (
    "These funds follow the account again, so their progress is its balance once more: the money the user put into"
    " them while they were unlinked is kept but no longer counts. Tell the user."
)


def _refusal(restore: Restore) -> Restore:
    """An AppError the REST route would answer with a status is an error code here: {"error": code}."""

    @wraps(restore)
    async def guarded(ctx: AppContext, item: TrashItem) -> dict:
        try:
            return await restore(ctx, item)
        except AppError as e:
            return {"error": e.code}

    return guarded


def _row(model, ctx: AppContext, item: TrashItem):
    """The deleted document as its model reads it: Decimal128 -> Decimal, midnight datetimes -> dates."""
    return model.model_validate({**item.snapshot, "user_id": ctx.user_id})


@_refusal
async def _restore_expense(ctx: AppContext, item: TrashItem) -> dict:
    row = _row(Expense, ctx, item)
    body = ExpenseIn(
        amount=row.amount,
        currency=row.currency,
        title=row.title,
        category=row.category,
        spent_on=row.spent_on,
        fund=row.fund,
    )
    back = await put_back_expense(ctx, item.item_id, body, row.created_at)
    return {"id": item.item_id, "name": back.title}


@_refusal
async def _restore_income(ctx: AppContext, item: TrashItem) -> dict:
    row = _row(ExpenseIncome, ctx, item)
    body = IncomeIn(amount=row.amount, currency=row.currency, title=row.title, received_on=row.received_on)
    back = await restore_income(ctx, item.item_id, body, row.created_at)
    return {"id": item.item_id, "name": back.title}


@_refusal
async def _restore_loan(ctx: AppContext, item: TrashItem) -> dict:
    row = _row(ExpenseLoan, ctx, item)
    body = LoanIn(
        person=row.person,
        direction=row.direction,
        amount=row.amount,
        currency=row.currency,
        date=row.date,
        due=row.due,
        note=row.note,
        repayments=row.repayments,
    )
    back = await put_back_loan(ctx, item.item_id, body, row.created_at)
    return {"id": item.item_id, "name": back.person}


@_refusal
async def _restore_fund(ctx: AppContext, item: TrashItem) -> dict:
    row = _row(ExpenseGoal, ctx, item)
    body = GoalIn(
        name=row.name,
        emoji=row.emoji,
        currency=row.currency,
        target=row.target,
        due=row.due,
        account_id=row.account_id,
        contributions=row.contributions,
    )
    # The REST rules apply: a link to an account that is gone comes back unlinked, and the fund cap refuses.
    back = await put_back_goal(ctx, item.item_id, body, row.created_at)
    return {"id": item.item_id, "name": back.name}


@_refusal
async def _restore_account(ctx: AppContext, item: TrashItem) -> dict:
    row = _row(ExpenseAccount, ctx, item)
    # The history the delete took; an item from a delete that recorded none still has its latest figure.
    history = item.extra.get("snapshots") or [{"date": row.balance_date, "balance": row.balance}]
    body = AccountDeleted(
        id=item.item_id,
        account=AccountOut(
            id=item.item_id,
            name=row.name,
            emoji=row.emoji,
            kind=row.kind,
            type=row.type,
            currency=row.currency,
            balance=row.balance,
            balance_date=row.balance_date,
        ),
        created_at=row.created_at,
        snapshots=[SnapshotRow.model_validate(s) for s in history],
    )
    back = await restore_account(ctx, item.item_id, body)
    # The funds the tool's delete unlinked follow the account again, those that still exist and are still unlinked.
    relinked = 0
    marks = item.extra.get("linked_goal_contributions") or {}
    put_in: list[str] = []
    for goal_id in item.extra.get("linked_goals") or []:
        goal = await ctx.repo(ExpenseGoal).get(goal_id)
        if goal is not None and goal.account_id is None:
            await ctx.repo(ExpenseGoal).update(goal_id, {"account_id": item.item_id})
            relinked += 1
            # Its contributions changed while it was unlinked: linked, its progress is the balance again and they no
            # longer count. Facts for the model, which tells the user.
            if contributions_mark(goal) != marks.get(goal_id, "[]"):
                put_in.append(goal.name)
    out = {"id": item.item_id, "name": back.name}
    if relinked:
        out["funds_relinked"] = relinked
    if put_in:
        out["funds_relinked_with_contributions"] = put_in
        out["funds_relinked_note"] = RELINKED_NOTE
    return out


@_refusal
async def _restore_category(ctx: AppContext, item: TrashItem) -> dict:
    row = _row(ExpenseCategory, ctx, item)
    moved = list(item.extra.get("moved_expense_ids") or [])
    body = CategoryDeleted(
        id=item.item_id,
        position=row.position,
        category=CategoryOut(key=row.key, name=row.name, emoji=row.emoji, is_default=row.key in DEFAULTS),
        moved_expense_ids=moved,
        moved_limits=[MovedLimit.model_validate(m) for m in item.extra.get("moved_limits") or []],
    )
    back = await restore_category(ctx, row.key, body, row.created_at)
    out = {"id": item.item_id, "name": back.name or back.key}
    if moved:
        # restore_category leaves one the user recategorised meanwhile where they put it: count what really went back.
        ids = [e for e in await ctx.repo(Expense).find(Expense.category == back.key).to_list() if str(e.id) in moved]
        out["expenses_moved_back"] = len(ids)
        out["expenses_kept_elsewhere"] = len(moved) - len(ids)
    return out


def _name(field: str, fallback: str | None = None) -> Callable[[dict], str]:
    return lambda snapshot: str(snapshot.get(field) or (snapshot.get(fallback) if fallback else "") or "")


TRASH = [
    TrashKind("expenses.expenses", "expense", _name("title"), _restore_expense),
    TrashKind("expenses.incomes", "income", _name("title"), _restore_income),
    TrashKind("expenses.loans", "loan", _name("person"), _restore_loan),
    TrashKind("expenses.goals", "fund", _name("name"), _restore_fund),
    TrashKind("expenses.accounts", "account", _name("name"), _restore_account),
    # A default category never renamed has no name of its own: its key stands in.
    TrashKind("expenses.categories", "category", _name("name", "key"), _restore_category),
]
