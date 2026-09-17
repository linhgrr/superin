"""RTDN (Real-time Developer Notifications): Google Play's own push about
subscription state, not just the client's account of it. Closes the window
between a purchase Google confirms and the client ever calling
`/v1/billing/verify` -- a killed app, a lost network, or a client that never
calls back at all otherwise leaves Play's own 3-day auto-refund/auto-cancel
grace period as the only backstop.

Every notification re-verifies against the real Play API rather than
trusting the push body for anything beyond "which token changed" -- so
duplicate or out-of-order deliveries are safe with no dedup store. There is
no special case for voidedPurchaseNotification: a refund-with-revoke also
fires SUBSCRIPTION_REVOKED for the same (known) token, and is handled by the
same path every other lapse is -- see below.

`apply_purchase` (server/billing.py) is grant-only: it raises before any
write whenever the re-verified subscription is no longer valid, and never
regresses an existing `premium_until` itself. So when a KNOWN token (one
already bound to an Entitlement -- resolution path (a) below) re-verifies as
no-longer-grantable (402: expired, revoked, superseded), this handler lapses
that Entitlement itself -- sets `premium_until` to now -- rather than
leaving its stale FUTURE `premium_until` in place until the original period
end. An UNKNOWN token that fails re-verification has nothing bound to lapse;
it was already a no-owner no-op before reaching `apply_purchase` at all.

Every terminal (4xx) failure out of `ensure_account_exists`/`apply_purchase`
is caught and turned into a 200 no-op ack, not left to leak out as the HTTP
response: a KNOWN token skips owner resolution's `verify()` call entirely
(path (a) short-circuits on the bound Entitlement), so every RTDN for an
existing subscriber -- including the routine SUBSCRIPTION_EXPIRED /
SUBSCRIPTION_REVOKED kinds -- reaches `apply_purchase`, whose re-verify
raises 402 on an expired/superseded token. Letting that 402 become the
response would make Pub/Sub redeliver a notification no retry can fix,
hitting Google's API again on every attempt. Only a 503 (transient) is
re-raised, so Pub/Sub retries exactly the failures a retry can fix.
"""

import base64
import binascii
import json

from beanie import PydanticObjectId
from bson.errors import InvalidId
from fastapi import APIRouter, Depends, Request
from starlette.concurrency import run_in_threadpool

from server.account_state import ensure_account_exists
from server.billing import PlayVerifier, apply_purchase
from server.billing_routes import get_play_verifier
from server.config import Settings
from server.errors import AppError
from server.logging_config import get_logger
from server.models import Entitlement, User, _utcnow

logger = get_logger(__name__)

router = APIRouter(prefix="/v1/billing")

_OIDC_ISSUERS = frozenset({"accounts.google.com", "https://accounts.google.com"})


def _default_oidc_verify(token: str, audience: str) -> dict:
    from google.auth.transport import requests as google_requests
    from google.oauth2 import id_token

    return id_token.verify_oauth2_token(token, google_requests.Request(), audience)


# Seam: tests monkeypatch this module attribute so `verify_push_token` needs
# no network call to fetch Google's certs (mirrors server/auth/google.py's
# `_default_verifier`, injected here as a patchable global rather than a
# parameter since the route handler has no per-request caller to thread one
# through -- `verify_push_token`'s signature is fixed by the spec).
_oidc_verify = _default_oidc_verify


async def verify_push_token(authorization_header: str | None, settings: Settings) -> None:
    """Verify the Pub/Sub push `Authorization: Bearer <OIDC JWT>`.

    Refuses everything if either `billing_rtdn_audience` or
    `billing_rtdn_service_account_email` is unset -- there is no safe
    "half configured" state for a webhook that can grant premium. `email` +
    `email_verified` are load-bearing, not just `aud`: the audience alone
    only proves a token was minted for this endpoint, not that Pub/Sub
    (rather than any other caller who discovered the URL) sent it.
    """
    if not settings.billing_rtdn_audience or not settings.billing_rtdn_service_account_email:
        raise AppError("unauthorized", status_code=401)
    if not authorization_header or not authorization_header.startswith("Bearer "):
        raise AppError("unauthorized", status_code=401)
    token = authorization_header.removeprefix("Bearer ")
    try:
        claims = await run_in_threadpool(_oidc_verify, token, settings.billing_rtdn_audience)
    except Exception as exc:
        raise AppError("unauthorized", status_code=401) from exc
    if (
        claims.get("aud") != settings.billing_rtdn_audience
        or claims.get("iss") not in _OIDC_ISSUERS
        or not claims.get("email_verified")
        or claims.get("email") != settings.billing_rtdn_service_account_email
    ):
        raise AppError("unauthorized", status_code=401)


def _as_object_id(value: str | None) -> PydanticObjectId | None:
    if not value:
        return None
    try:
        return PydanticObjectId(value)
    except (InvalidId, ValueError, TypeError):
        return None


async def _resolve_owner(purchase_token: str, verifier: PlayVerifier) -> tuple[str | None, Entitlement | None]:
    """a -> b -> c ownership resolution for a subscriptionNotification's
    token: an Entitlement already bound to this exact token; else the
    account the API itself names for it (obfuscatedExternalAccountId); else
    the predecessor token a resubscribe links to (linkedPurchaseToken).

    Returns `(owner_user_id, known_entitlement)`: `known_entitlement` is set
    only for path (a) -- resolved via a token already bound to an
    Entitlement -- so the caller can lapse it if the subscription no longer
    re-verifies (see module docstring)."""
    existing = await Entitlement.find_one(Entitlement.purchase_token == purchase_token)
    if existing is not None:
        return existing.user_id, existing
    try:
        sub = await verifier.verify(purchase_token)
    except AppError as exc:
        if exc.status_code == 503:
            raise  # transient (Google/SA down) -- let Pub/Sub retry
        return None, None  # token itself is bad/expired/superseded -- no owner to grant
    other_oid = _as_object_id(sub.obfuscated_account_id)
    if other_oid is not None and await User.get(other_oid) is not None:
        return sub.obfuscated_account_id, None
    if sub.linked_purchase_token:
        linked = await Entitlement.find_one(Entitlement.purchase_token == sub.linked_purchase_token)
        if linked is not None:
            return linked.user_id, None
    return None, None


async def _lapse(entitlement: Entitlement) -> None:
    """End a known Entitlement's access now, rather than leaving its stale
    FUTURE `premium_until` from before a revoke/expiry/refund untouched --
    `apply_purchase` is grant-only and never regresses it itself."""
    now = _utcnow()
    await entitlement.set({Entitlement.premium_until: now, Entitlement.updated_at: now})


@router.post("/rtdn", include_in_schema=False)
async def rtdn_webhook(
    request: Request,
    verifier: PlayVerifier | None = Depends(get_play_verifier),
) -> dict:
    """One path for every RTDN kind. Ack (2xx) unless the failure is
    transient: a permanently-unusable notification (wrong package, no
    resolvable owner, an unknown kind) is a no-op ack, never an error, so
    Pub/Sub never retries something a retry can't fix.
    """
    settings: Settings = request.app.state.settings
    await verify_push_token(request.headers.get("authorization"), settings)

    body = await request.json()
    data_b64 = (body.get("message") or {}).get("data")
    if not data_b64:
        return {"status": "ignored"}
    try:
        notification = json.loads(base64.b64decode(data_b64))
    except (binascii.Error, ValueError, json.JSONDecodeError) as exc:
        logger.warning("rtdn_bad_payload", error=str(exc))
        return {"status": "ignored"}

    if notification.get("packageName") != settings.google_play_package_name:
        return {"status": "ignored"}

    sub_notification = notification.get("subscriptionNotification")
    if not sub_notification:
        # testNotification, oneTimeProductNotification, or any future kind:
        # nothing this webhook grants or revokes.
        return {"status": "ignored"}

    purchase_token = sub_notification.get("purchaseToken")
    if not purchase_token:
        return {"status": "ignored"}

    if verifier is None:
        # Billing not configured -- not this notification's fault, and not
        # permanent from Pub/Sub's perspective either. The dead-letter topic
        # is the backstop for a real misconfig; a 503 gets retried until an
        # operator fixes it.
        raise AppError("billing_disabled", status_code=503)

    owner, known_entitlement = await _resolve_owner(purchase_token, verifier)
    if owner is None:
        return {"status": "ignored"}

    try:
        await ensure_account_exists(owner)
    except AppError as exc:
        if exc.status_code == 503:
            raise  # transient -- let Pub/Sub retry
        return {"status": "ignored"}  # terminal (e.g. deleted account) -- nothing a retry fixes

    try:
        await apply_purchase(user_id=owner, purchase_token=purchase_token, verifier=verifier, settings=settings)
    except AppError as exc:
        if exc.status_code == 503:
            raise  # transient -- let Pub/Sub retry
        if known_entitlement is not None and exc.status_code == 402:
            # A known subscriber's re-verify came back not-grantable (expired,
            # revoked, superseded): apply_purchase never wrote and never
            # regresses premium_until itself, so lapse it here instead of
            # leaving a stale FUTURE premium_until in place.
            await _lapse(known_entitlement)
        return {"status": "ignored"}  # terminal -- nothing a retry fixes
    return {"status": "ok"}
