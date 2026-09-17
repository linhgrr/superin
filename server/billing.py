"""Play-billing verification behind a seam; never trust the client.

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. The real Google Play Developer API
verifier is a scheduled second implementation of PlayVerifier — that is why
this is a Protocol and not inlined."""

from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Protocol

from beanie import PydanticObjectId
from bson.errors import InvalidId
from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.account_state import ensure_account_active
from server.config import Settings
from server.entitlements import Entitlement
from server.errors import AppError
from server.models import User, _utcnow


@dataclass(frozen=True)
class VerifiedSubscription:
    product_id: str
    state: str  # Google's SubscriptionState string, verbatim
    expiry_time: datetime
    linked_purchase_token: str | None
    obfuscated_account_id: str | None
    acknowledged: bool  # Google's acknowledgementState, verbatim


class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> VerifiedSubscription: ...
    async def acknowledge(self, product_id: str, purchase_token: str) -> None: ...


class StubPlayVerifier:
    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        return VerifiedSubscription(
            product_id="premium_monthly",
            state="SUBSCRIPTION_STATE_ACTIVE",
            expiry_time=_utcnow() + timedelta(days=30),
            linked_purchase_token=None,
            obfuscated_account_id=None,
            acknowledged=False,
        )

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        return None


async def apply_purchase(
    *, user_id: str, purchase_token: str, verifier: PlayVerifier, settings: Settings
) -> Entitlement:
    """Trust boundary: never grant premium on the client's say-so alone.

    Product and freshness are checked before any write -- a wrong-product or
    already-expired token must not touch the database at all. Owner binding
    then decides which account the entitlement belongs to: `sub.obfuscated_account_id`
    is Google's echo of what the client sent when it launched the purchase, so a
    mismatch against the caller's own `user_id` means either a stolen/replayed
    token (a live different owner -> refuse) or a token whose original owner
    account no longer exists (-> fall through to the unique-index first-poster
    upsert below, same as an unset obfuscated id).

    `linked_purchase_token` resolution (a resubscribe with no obfuscated id,
    naming its predecessor's owner) is deliberately NOT handled here -- that is
    the RTDN handler's job, which resolves `owner` itself before calling this.
    """
    sub = await verifier.verify(purchase_token)  # raises 402/503 on a rejected token
    if sub.product_id != settings.premium_product_id:
        raise AppError("purchase_verification_failed", status_code=402)
    if sub.expiry_time <= _utcnow():
        raise AppError("purchase_verification_failed", status_code=402)

    owner = user_id
    other = sub.obfuscated_account_id
    try:
        other_oid = PydanticObjectId(other) if other else None
    except (InvalidId, ValueError, TypeError):
        # `other` is Google's echo of whatever the client passed to
        # setObfuscatedAccountId -- client-controlled input, not a value this
        # service ever validated. A malformed id can't own anything either,
        # so it collapses to the same "no such owner" answer as a deleted
        # user rather than a 500 (mirrors ensure_account_exists).
        other_oid = None
    if other and other != user_id and other_oid is not None and await User.get(other_oid) is not None:
        raise AppError("purchase_account_mismatch", status_code=403)
    # other set, != user_id, and its owner is gone or the id was malformed:
    # treat the token as unbound, fall through to the first-poster upsert
    # below rather than refuse a legitimate buyer.

    await ensure_account_active(owner)
    collection = Entitlement.get_motor_collection()
    try:
        raw = await collection.find_one_and_update(
            {"user_id": owner},
            {
                "$set": {
                    "purchase_token": purchase_token,
                    "premium_until": sub.expiry_time,
                    "updated_at": _utcnow(),
                },
                "$setOnInsert": {"user_id": owner},
            },
            upsert=True,
            return_document=ReturnDocument.AFTER,
        )
    except DuplicateKeyError as error:
        raise AppError("purchase_already_claimed", status_code=409) from error
    try:
        await ensure_account_active(owner)
    except AppError:
        await collection.delete_many({"user_id": owner})
        raise
    if not sub.acknowledged:
        await verifier.acknowledge(sub.product_id, purchase_token)
    return Entitlement.model_validate(raw)
