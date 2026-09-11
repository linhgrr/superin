"""Play-billing verification behind a seam; never trust the client.

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. The real Google Play Developer API
verifier is a scheduled second implementation of PlayVerifier — that is why
this is a Protocol and not inlined."""

from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Protocol

from server.entitlements import Entitlement
from server.models import _utcnow


@dataclass(frozen=True)
class VerifiedSubscription:
    product_id: str
    state: str  # Google's SubscriptionState string, verbatim
    expiry_time: datetime
    linked_purchase_token: str | None
    obfuscated_account_id: str | None


class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> VerifiedSubscription: ...
    async def acknowledge(self, purchase_token: str) -> None: ...


class StubPlayVerifier:
    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        return VerifiedSubscription(
            product_id="premium_monthly",
            state="ACTIVE",
            expiry_time=_utcnow() + timedelta(days=30),
            linked_purchase_token=None,
            obfuscated_account_id=None,
        )

    async def acknowledge(self, purchase_token: str) -> None:
        return None


async def apply_purchase(user_id: str, purchase_token: str, verifier: PlayVerifier) -> Entitlement:
    sub = await verifier.verify(purchase_token)  # raises AppError(402) on invalid
    ent = await Entitlement.find_one(Entitlement.user_id == user_id) or Entitlement(user_id=user_id)
    ent.purchase_token = purchase_token
    ent.premium_until = sub.expiry_time
    ent.updated_at = _utcnow()
    await ent.save()
    await verifier.acknowledge(purchase_token)
    return ent
