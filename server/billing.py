"""Play-billing verification behind a seam; never trust the client.

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. The real Google Play Developer API
verifier is a scheduled second implementation of PlayVerifier — that is why
this is a Protocol and not inlined."""

from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Protocol

from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.account_state import ensure_account_active
from server.entitlements import Entitlement
from server.errors import AppError
from server.models import _utcnow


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


async def apply_purchase(user_id: str, purchase_token: str, verifier: PlayVerifier) -> Entitlement:
    sub = await verifier.verify(purchase_token)  # raises on a rejected token
    await ensure_account_active(user_id)
    collection = Entitlement.get_motor_collection()
    try:
        raw = await collection.find_one_and_update(
            {"user_id": user_id},
            {
                "$set": {
                    "purchase_token": purchase_token,
                    "premium_until": sub.expiry_time,
                    "updated_at": _utcnow(),
                },
                "$setOnInsert": {"user_id": user_id},
            },
            upsert=True,
            return_document=ReturnDocument.AFTER,
        )
    except DuplicateKeyError as error:
        raise AppError("purchase_already_claimed", status_code=409) from error
    try:
        await ensure_account_active(user_id)
    except AppError:
        await collection.delete_many({"user_id": user_id})
        raise
    await verifier.acknowledge(sub.product_id, purchase_token)
    return Entitlement.model_validate(raw)
