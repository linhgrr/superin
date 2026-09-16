"""Account lifecycle fence shared by auth and every user-scoped write."""

from datetime import timedelta

from beanie import PydanticObjectId
from bson.errors import InvalidId
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.models import AccountDeletion, User, _utcnow


async def ensure_account_active(user_id: str) -> None:
    if await AccountDeletion.find_one(AccountDeletion.user_id == user_id) is not None:
        raise AppError("invalid_token", status_code=401)


async def ensure_account_exists(user_id: str) -> None:
    """The durable half of the fence: refuse an id that owns no `User` row.

    `ensure_account_active` only holds while the tombstone stands, and the tombstone
    is deliberately short-lived -- it covers the window an already-issued access token
    is valid for, nothing more. The `User` row is what outlives it: deletion removes it
    last, so "no User" is the permanent statement that this account is gone. Without
    this check a refresh arriving after the tombstone expired could still mint a new
    family and hand a deleted account a working session.

    A malformed id cannot own a row either, and collapses to the same answer rather
    than a 500 -- the id comes from a signed token, so a bad one is not a user error.
    """
    try:
        oid = PydanticObjectId(user_id)
    except (InvalidId, ValueError, TypeError):
        raise AppError("invalid_token", status_code=401) from None
    if await User.get(oid) is None:
        raise AppError("invalid_token", status_code=401)


async def mark_account_deleting(user_id: str, access_ttl_seconds: int) -> None:
    expires_at = _utcnow() + timedelta(seconds=access_ttl_seconds)
    try:
        await AccountDeletion(user_id=user_id, expires_at=expires_at).insert()
    except DuplicateKeyError:
        await AccountDeletion.find(AccountDeletion.user_id == user_id).update({"$max": {"expires_at": expires_at}})
