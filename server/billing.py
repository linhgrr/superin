"""Play-billing verification behind a seam; never trust the client.

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. The real Google Play Developer API
verifier is a scheduled second implementation of PlayVerifier — that is why
this is a Protocol and not inlined."""

from datetime import timedelta
from typing import Protocol

from server.entitlements import Entitlement
from server.errors import AppError
from server.models import _utcnow


class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> bool: ...


class StubPlayVerifier:
    async def verify(self, purchase_token: str) -> bool:
        return True


async def apply_purchase(user_id: str, purchase_token: str, verifier: PlayVerifier) -> Entitlement:
    # INTERIM: grants a flat 30-day window off a bool `verify`. Task 2 upgrades
    # the verifier to return the real Play expiryTime instead of this stand-in.
    if not await verifier.verify(purchase_token):
        raise AppError("purchase_verification_failed", status_code=402)
    ent = await Entitlement.find_one(Entitlement.user_id == user_id) or Entitlement(user_id=user_id)
    ent.purchase_token = purchase_token
    ent.premium_until = _utcnow() + timedelta(days=30)
    ent.updated_at = _utcnow()
    await ent.save()
    return ent
