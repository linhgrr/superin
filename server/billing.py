"""Play-billing verification behind a seam (spec §5: never trust the client).

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. The real Google Play Developer API
verifier is a scheduled second implementation of PlayVerifier — that is why
this is a Protocol and not inlined."""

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
    if not await verifier.verify(purchase_token):
        raise AppError("purchase_verification_failed", status_code=402)
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    if ent is None:
        ent = Entitlement(user_id=user_id)
    ent.ai_quota_tier = "premium"
    ent.premium_apps = True
    ent.updated_at = _utcnow()
    await ent.save()
    return ent
