"""The user's own categories (spec §1): seeded defaults, lookup by key, and the rules REST and the tools share."""

import secrets
from contextlib import suppress
from datetime import datetime
from decimal import Decimal

from beanie import PydanticObjectId
from beanie.operators import In, Set
from pydantic import ValidationError
from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError, add_to_trash_extra

from .budgets import plain_amount, versions
from .models import (
    CategoryDeleted,
    CategoryIn,
    CategoryOut,
    Expense,
    ExpenseBudget,
    ExpenseCategory,
    ExpenseIn,
    MovedLimit,
    to_mongo,
)

# ponytail: a rollout switch, not config (spec §1.1, §7). Pre-Phase-1 Android builds decode a
# category as a closed enum, so no custom key may exist until the build that reads strings is
# live on Play. Flip to True then; delete the switch once no older build is in use.
# Deleting a default category is allowed while it is off, so on an old Android build that chip
# then fails with expenses_unknown_category -- accepted until the flip.
CUSTOM_CATEGORIES = False

# The seven seeded keys in their order, with the English label a tool speaks for a default never renamed.
# The clients localize these labels themselves (expenses_category_<key>).
DEFAULTS = {
    "food": "Food",
    "transport": "Transport",
    "shopping": "Shopping",
    "bills": "Bills",
    "entertainment": "Entertainment",
    "health": "Health",
    "other": "Other",
}
OTHER = "other"
# ponytail: a flat cap; raise it if someone reaches it.
CATEGORY_CAP = 50


def custom_categories_on() -> bool:
    # Read at call time, so a test's monkeypatch of the module global is seen.
    return CUSTOM_CATEGORIES


async def user_categories(ctx: AppContext) -> list[ExpenseCategory]:
    """The user's categories in position order, seeding the defaults on the first read.

    Other is seeded last, so its presence means a seed finished. A concurrent first read loses
    each insert to the unique index and moves on.
    """
    repo = ctx.repo(ExpenseCategory)
    rows = await repo.find().sort("position").to_list()
    if any(r.key == OTHER for r in rows):
        return rows
    for position, key in enumerate(DEFAULTS):
        with suppress(DuplicateKeyError):
            await repo.insert(key=key, position=position)
    return await repo.find().sort("position").to_list()


def find_category(rows: list[ExpenseCategory], key: str) -> ExpenseCategory | None:
    """The row with this key. A name never matches (tool contract v2 §2.1): the model maps the user's words to a key."""
    return next((row for row in rows if row.key == key), None)


async def category_keys(ctx: AppContext) -> set[str]:
    return {r.key for r in await user_categories(ctx)}


async def require_key(ctx: AppContext, key: str) -> None:
    if key not in await category_keys(ctx):
        raise AppError("expenses_unknown_category", status_code=422)


def spoken_name(row: ExpenseCategory) -> str:
    """The name a tool speaks: the user's own, else a default's English label; the model talks in the user's
    language anyway."""
    # Not DEFAULTS.get: check_isolation reads any `.get(` on a capitalised name as an unscoped repo query.
    return row.name or next((v for k, v in DEFAULTS.items() if k == row.key), row.key)


def to_category_out(row: ExpenseCategory) -> CategoryOut:
    return CategoryOut(key=row.key, name=row.name, emoji=row.emoji, is_default=row.key in DEFAULTS)


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


async def _row(ctx: AppContext, key: str) -> ExpenseCategory:
    row = next((r for r in await user_categories(ctx) if r.key == key), None)
    if row is None:
        raise _not_found()
    return row


async def create_category(ctx: AppContext, body: CategoryIn) -> ExpenseCategory:
    if not CUSTOM_CATEGORIES:
        raise AppError("expenses_custom_categories_off", status_code=403)
    if body.name is None:
        raise AppError("expenses_category_name_required", status_code=422)
    rows = await user_categories(ctx)
    if len(rows) >= CATEGORY_CAP:
        raise AppError("expenses_category_limit", status_code=409)
    # ponytail: one attempt; two 32-bit keys colliding inside one user's 50 is not a real case.
    return await ctx.repo(ExpenseCategory).insert(
        key=f"c{secrets.token_hex(4)}", name=body.name, emoji=body.emoji, position=rows[-1].position + 1
    )


async def update_category(ctx: AppContext, key: str, body: CategoryIn) -> ExpenseCategory:
    row = await _row(ctx, key)
    if body.name is None and key not in DEFAULTS:
        raise AppError("expenses_category_name_required", status_code=422)
    updated = await ctx.repo(ExpenseCategory).update(str(row.id), {"name": body.name, "emoji": body.emoji})
    if updated is None:
        raise _not_found()
    return updated


async def _fold_limits(ctx: AppContext, key: str, category_id: str) -> list[MovedLimit]:
    """A deleted category's limit joins Other's in every version that has it, past months included: their
    expenses moved to Other too, so every month's total stays what it was (spec §2.3)."""
    repo = ctx.repo(ExpenseBudget)
    held = [v for v in await versions(ctx) if v.limits is not None and key in v.limits]
    moved = [MovedLimit(currency=v.currency, from_month=v.from_month, amount=v.limits[key]) for v in held]
    # In the trash before the first fold (trash spec §2.1), so a fold that fails partway still leaves restore all of
    # them: it moves back only a version that no longer has the key.
    await add_to_trash_extra(
        ctx, "expenses.categories", category_id, {"moved_limits": [m.model_dump(mode="json") for m in moved]}
    )
    for v in held:
        amount = v.limits.pop(key)
        v.limits[OTHER] = plain_amount(v.limits.get(OTHER, Decimal(0)) + amount)
        await repo.update(str(v.id), to_mongo({"limits": v.limits}))
    return moved


async def _unfold_limits(ctx: AppContext, key: str, moved: list[MovedLimit]) -> None:
    """Undo of _fold_limits, for each version that still exists; Other never drops below 0. A version that has the key
    again was moved back already (a trash restore tried a second time): it is left as it is."""
    repo = ctx.repo(ExpenseBudget)
    by_version = {(v.currency, v.from_month): v for v in await versions(ctx)}
    for m in moved:
        v = by_version.get((m.currency, m.from_month))
        if v is None or v.limits is None or key in v.limits:
            continue
        v.limits[OTHER] = plain_amount(max(Decimal(0), v.limits.get(OTHER, Decimal(0)) - m.amount))
        v.limits[key] = plain_amount(m.amount)
        await repo.update(str(v.id), to_mongo({"limits": v.limits}))


async def delete_category(ctx: AppContext, key: str) -> CategoryDeleted:
    if key == OTHER:
        raise AppError("expenses_category_locked", status_code=409)
    row = await _row(ctx, key)
    # The category goes first, so a write that starts after this cannot validate against the key.
    # One already in flight may still keep it; clients render such an expense as Other.
    gone = await ctx.repo(ExpenseCategory).delete(str(row.id))
    if gone is None:
        raise _not_found()
    expenses = ctx.repo(Expense)
    # ponytail: every moved id goes back to the client for Undo (spec §1.3); a server-side undo
    # token if someone's history makes this heavy.
    moved = [e.id for e in await expenses.find(Expense.category == key).to_list()]
    moved_ids = [str(i) for i in moved]
    # What the delete moves, for the trash's restore (trash spec §2.1): the same body the REST Undo takes. It is in the
    # trash before the move, so a delete that fails partway still lets restore move them back (only those in Other).
    await add_to_trash_extra(ctx, "expenses.categories", str(gone.id), {"moved_expense_ids": moved_ids})
    if moved:
        await expenses.find(In(Expense.id, moved)).update(Set({Expense.category: OTHER}))
    return CategoryDeleted(
        id=str(gone.id),
        position=gone.position,
        category=to_category_out(gone),
        moved_expense_ids=moved_ids,
        moved_limits=await _fold_limits(ctx, key, str(gone.id)),
    )


async def put_back_expense(
    ctx: AppContext, expense_id: str, body: ExpenseIn, created_at: datetime | None = None
) -> Expense:
    """The one-time Undo of an expense, for the REST route and the trash (trash spec §2.1)."""
    # Only an expense this user deleted can come back under its id (ScopedRepo.restore); any
    # other id is the same 404, so restore can neither probe nor squat ids.
    fields = body.model_dump()
    # The category may have been deleted since; its expenses live in Other now, and so does this one.
    if fields["category"] not in await category_keys(ctx):
        fields["category"] = OTHER
    # The trash keeps the original created_at; the REST body carries none.
    if created_at is not None:
        fields["created_at"] = created_at
    # `fund` comes back as DELETE answered it, unchecked (ruling 3): a deleted goal's expense stays out of the budget.
    expense = await ctx.repo(Expense).restore(expense_id, **fields)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return expense


async def restore_category(
    ctx: AppContext, key: str, body: CategoryDeleted, created_at: datetime | None = None
) -> ExpenseCategory:
    if body.category.key != key:
        raise _not_found()
    # The body is the client's word: check all of it before restore() claims the one-time marker.
    try:
        fields = CategoryIn(name=body.category.name, emoji=body.category.emoji)
    except ValidationError:
        raise AppError("expenses_category_name_required", status_code=422) from None
    if key not in DEFAULTS and not custom_categories_on():
        raise AppError("expenses_custom_categories_off", status_code=403)
    live = await category_keys(ctx)
    if key in live:
        # Nothing to bring back: the key is already in use (a second Undo, or another user's marker).
        raise _not_found()
    if len(live) >= CATEGORY_CAP:
        raise AppError("expenses_category_limit", status_code=409)
    # ScopedRepo.restore brings back only a document this user deleted, once (wave-2 §1.4).
    # The trash keeps the original created_at; the REST body carries none.
    kept = {} if created_at is None else {"created_at": created_at}
    row = await ctx.repo(ExpenseCategory).restore(
        body.id, key=key, name=fields.name, emoji=fields.emoji, position=body.position, **kept
    )
    if row is None:
        raise _not_found()
    ids = [PydanticObjectId(i) for i in body.moved_expense_ids]
    if ids:
        # Only those still in Other: one the user recategorised meanwhile stays where they put it.
        await (
            ctx.repo(Expense).find(In(Expense.id, ids), Expense.category == OTHER).update(Set({Expense.category: key}))
        )
    await _unfold_limits(ctx, key, body.moved_limits)
    return row
