"""Accounts and their balance history (spec §1.1, §1.2, §2): the types, the cap, the as-of rule, delete with the whole
history, and restore. Nothing here moves a balance but a write the user asked for."""

from datetime import UTC, date, datetime, timedelta
from decimal import Decimal

from pydantic import ValidationError
from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError

from .budgets import plain_amount
from .categories import plain
from .models import (
    SNAPSHOT_CAP,
    AccountDeleted,
    AccountEdit,
    AccountIn,
    AccountOut,
    AccountSnapshot,
    ExpenseAccount,
    SnapshotRow,
    to_mongo,
)

# Spec §1.1, in the clients' chip order. The clients hold the same lists (AssetsLogic.kt, expensesLogic.ts).
ASSET_TYPES = ("cash", "bank", "ewallet", "savings", "investment", "property", "other")
DEBT_TYPES = ("credit_card", "loan", "other")
ACCOUNT_TYPES = {"asset": ASSET_TYPES, "debt": DEBT_TYPES}
# ponytail: a flat cap; raise it if someone reaches it.
ACCOUNT_CAP = 30


def check_type(kind: str, type_: str) -> None:
    if kind not in ACCOUNT_TYPES or type_ not in ACCOUNT_TYPES[kind]:
        raise AppError("expenses_bad_account_type", status_code=422)


EARLIEST_DAY = date(2000, 1, 1)


def check_day(day: date) -> None:
    """Spec §2: no write is dated past the server's UTC today + 1 day, which covers UTC+14, nor before 2000-01-01.
    Writes carry no `today`."""
    if day > datetime.now(UTC).date() + timedelta(days=1):
        raise AppError("expenses_future_date", status_code=422)
    if day < EARLIEST_DAY:
        raise AppError("expenses_date_too_old", status_code=422)


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def to_account_out(row: ExpenseAccount) -> AccountOut:
    return AccountOut(
        id=str(row.id),
        name=row.name,
        emoji=row.emoji,
        kind=row.kind,
        type=row.type,
        currency=row.currency,
        balance=row.balance,
        balance_date=row.balance_date,
    )


async def user_accounts(ctx: AppContext) -> list[ExpenseAccount]:
    """The user's accounts as the screen lists them (spec §1.1): assets, then debts, each oldest first."""
    rows = await ctx.repo(ExpenseAccount).find().sort("created_at", "_id").to_list()
    return sorted(rows, key=lambda r: r.kind != "asset")  # stable: each kind keeps its order


async def account_history(ctx: AppContext) -> dict[str, list[tuple[date, Decimal]]]:
    """Every account's snapshots by account id, oldest first.

    ponytail: reads every snapshot (<= 30 accounts, one row a day each). Read only the 12 months' window plus each
    account's last earlier snapshot if a user's history makes it heavy.
    """
    rows = await ctx.repo(AccountSnapshot).find().sort("date").to_list()
    out: dict[str, list[tuple[date, Decimal]]] = {}
    for r in rows:
        out.setdefault(r.account_id, []).append((r.date, r.balance))
    return out


async def find_account(ctx: AppContext, account_id: str) -> ExpenseAccount:
    row = await ctx.repo(ExpenseAccount).get(account_id)
    if row is None:
        raise _not_found()
    return row


def find_accounts(rows: list[ExpenseAccount], text: str) -> list[ExpenseAccount]:
    """An id, else every account whose name matches ignoring case, accents and spacing (spec §5.1). Names are not
    unique, so this may be several."""
    by_id = [r for r in rows if str(r.id) == text]
    if by_id:
        return by_id
    wanted = plain(text)
    return [r for r in rows if plain(r.name) == wanted]


async def _upsert_snapshot(ctx: AppContext, account_id: str, day: date, balance: Decimal) -> None:
    repo = ctx.repo(AccountSnapshot)
    row = await repo.find_one(AccountSnapshot.account_id == account_id, AccountSnapshot.date == day)
    if row is None:
        try:
            await repo.insert(account_id=account_id, date=day, balance=balance)
            return
        except DuplicateKeyError:
            # A concurrent write that day inserted it first; this one, the later, overwrites it.
            row = await repo.find_one(AccountSnapshot.account_id == account_id, AccountSnapshot.date == day)
            if row is None:
                return  # the account was deleted meanwhile, and its history with it
    await repo.update(str(row.id), to_mongo({"balance": balance}))


async def create_account(ctx: AppContext, body: AccountIn) -> ExpenseAccount:
    check_type(body.kind, body.type)
    check_day(body.as_of)
    if await ctx.repo(ExpenseAccount).count() >= ACCOUNT_CAP:
        raise AppError("expenses_account_limit", status_code=409)
    balance = plain_amount(body.balance)
    row = await ctx.repo(ExpenseAccount).insert(
        name=body.name,
        emoji=body.emoji,
        kind=body.kind,
        type=body.type,
        currency=body.currency,
        balance=balance,
        balance_date=body.as_of,
    )
    await _upsert_snapshot(ctx, str(row.id), body.as_of, balance)
    return row


async def edit_account(ctx: AppContext, account_id: str, body: AccountEdit) -> ExpenseAccount:
    """The details only (spec §3): no snapshot, and the currency is fixed. A kind change is a correction, so the
    whole history counts on the new side from now on."""
    check_type(body.kind, body.type)
    row = await ctx.repo(ExpenseAccount).update(account_id, body.model_dump())
    if row is None:
        raise _not_found()
    return row


async def set_balance(ctx: AppContext, row: ExpenseAccount, balance: Decimal, as_of: date) -> ExpenseAccount:
    """Spec §2's as-of rule: the day's snapshot is upserted; the account's balance follows only a write dated on or
    after its balance_date, so back-filling a past day leaves today's figure alone."""
    check_day(as_of)
    snapshots = ctx.repo(AccountSnapshot)
    mine = AccountSnapshot.account_id == str(row.id)
    # A new day past the cap is refused, so a delete can always hand back the whole history; rewriting a day is not.
    if await snapshots.find_one(mine, AccountSnapshot.date == as_of) is None and (
        await snapshots.count(mine) >= SNAPSHOT_CAP
    ):
        raise AppError("expenses_history_full", status_code=409)
    await _upsert_snapshot(ctx, str(row.id), as_of, plain_amount(balance))
    # The balance is read back from the latest-dated snapshot, not taken from this write, so concurrent writes
    # converge on the same figure in any order. A write dated before balance_date therefore leaves it alone.
    latest = await snapshots.find(mine).sort("-date").limit(1).to_list()
    if not latest:
        raise _not_found()  # deleted meanwhile
    updated = await ctx.repo(ExpenseAccount).update(
        str(row.id), to_mongo({"balance": latest[0].balance, "balance_date": latest[0].date})
    )
    if updated is None:
        raise _not_found()
    return updated


async def delete_account(ctx: AppContext, account_id: str) -> AccountDeleted:
    # The answer is built before anything is deleted: should it fail, the account and its history stay.
    row = await find_account(ctx, account_id)
    snapshots = ctx.repo(AccountSnapshot)
    rows = await snapshots.find(AccountSnapshot.account_id == account_id).sort("date").to_list()
    # Every account is created with a snapshot; the account's own figure stands in should one have gone missing.
    history = [SnapshotRow(date=r.date, balance=r.balance) for r in rows] or [
        SnapshotRow(date=row.balance_date, balance=row.balance)
    ]
    out = AccountDeleted(id=str(row.id), account=to_account_out(row), created_at=row.created_at, snapshots=history)
    if await ctx.repo(ExpenseAccount).delete(account_id) is None:
        raise _not_found()  # deleted meanwhile
    await snapshots.find(AccountSnapshot.account_id == account_id).delete()
    return out


async def restore_account(ctx: AppContext, account_id: str, body: AccountDeleted) -> ExpenseAccount:
    if body.id != account_id or body.account.id != account_id:
        raise _not_found()
    # One per day, the last listed winning, as the writes that made them; the latest is the account's balance.
    by_day = {s.date: s.balance for s in body.snapshots}
    for day in by_day:
        check_day(day)  # before restore() claims the one-time marker, so a rejected body leaves the Undo usable
    latest = max(by_day)
    a = body.account
    # The body is the client's word: check all of it before restore() claims the one-time marker.
    try:
        fields = AccountIn(
            name=a.name,
            emoji=a.emoji,
            kind=a.kind,
            type=a.type,
            currency=a.currency,
            balance=by_day[latest],
            as_of=latest,
        )
    except ValidationError:
        raise _not_found() from None
    check_type(fields.kind, fields.type)
    if await ctx.repo(ExpenseAccount).count() >= ACCOUNT_CAP:
        raise AppError("expenses_account_limit", status_code=409)
    # ScopedRepo.restore brings back only an account this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseAccount).restore(
        account_id,
        name=fields.name,
        emoji=fields.emoji,
        kind=fields.kind,
        type=fields.type,
        currency=fields.currency,
        balance=plain_amount(fields.balance),
        balance_date=fields.as_of,
        created_at=body.created_at,
    )
    if row is None:
        raise _not_found()
    # ponytail: standalone Mongo has no transaction, so a failure partway through leaves a partial history.
    for day, balance in sorted(by_day.items()):
        await _upsert_snapshot(ctx, account_id, day, plain_amount(balance))
    return row
