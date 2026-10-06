"""Play-billing verification behind a seam; never trust the client.

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. GooglePlayVerifier below is the
real Google Play Developer API implementation of the same PlayVerifier
Protocol — that is why PlayVerifier is a Protocol and not inlined."""

from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Protocol

import httpx
from beanie import PydanticObjectId
from bson.errors import InvalidId
from pydantic import BaseModel, Field
from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError
from starlette.concurrency import run_in_threadpool

from server.account_state import ensure_account_active
from server.config import Settings
from server.errors import AppError
from server.logging_config import get_logger
from server.models import Entitlement, User, _utcnow

logger = get_logger(__name__)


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
    async def cancel(self, product_id: str, purchase_token: str) -> None: ...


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

    async def cancel(self, product_id: str, purchase_token: str) -> None:
        return None


# The subscriptionsv2 states in which Google says the buyer still has access.
# CANCELED only means auto-renew is off: the paid period runs to expiryTime.
# Everything else (EXPIRED, ON_HOLD, PAUSED, PENDING...) has none -- and a
# revoke or refund lands in EXPIRED while it can still carry a future expiryTime,
# so the state, not the expiry, is what cuts access there. An allowlist, fail-closed
# on purpose: a state Google adds later is refused until someone adds it here.
_GRANTABLE_STATES = frozenset(
    {"SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_CANCELED", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"}
)

_ANDROIDPUBLISHER_SCOPE = "https://www.googleapis.com/auth/androidpublisher"
_ANDROIDPUBLISHER_BASE = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{package}"


class _ExternalAccountIdentifiers(BaseModel):
    obfuscatedExternalAccountId: str | None = None


class _LineItem(BaseModel):
    productId: str
    # Optional: Google omits this on a PENDING line item that has no expiry yet.
    expiryTime: str | None = None


class _SubscriptionPurchaseV2(BaseModel):
    """The `purchases.subscriptionsv2` response fields this verifier needs.

    Small and permissive by design -- optional where Google's own docs say a
    field may be absent (a PENDING line item has no `expiryTime`; a purchase
    that never acknowledged has no `acknowledgementState`), so a real-world
    response never fails to parse. Every other field Google returns is
    ignored, not modeled.
    """

    subscriptionState: str
    lineItems: list[_LineItem] = Field(default_factory=list)
    linkedPurchaseToken: str | None = None
    externalAccountIdentifiers: _ExternalAccountIdentifiers | None = None
    acknowledgementState: str | None = None


def _parse_subscription(json_body: dict) -> VerifiedSubscription:
    parsed = _SubscriptionPurchaseV2.model_validate(json_body)
    expiry_time: datetime | None = None
    for item in parsed.lineItems:
        if item.expiryTime is None:
            continue
        candidate = datetime.fromisoformat(item.expiryTime)
        if expiry_time is None or candidate > expiry_time:
            expiry_time = candidate
    if not parsed.lineItems or expiry_time is None:
        # No lineItem carries an expiry (e.g. still PENDING) -- there is
        # nothing to grant yet, and VerifiedSubscription.expiry_time is not
        # Optional.
        raise AppError("purchase_verification_failed", status_code=402)
    return VerifiedSubscription(
        product_id=parsed.lineItems[-1].productId,
        state=parsed.subscriptionState,
        expiry_time=expiry_time,
        linked_purchase_token=parsed.linkedPurchaseToken,
        obfuscated_account_id=(
            parsed.externalAccountIdentifiers.obfuscatedExternalAccountId if parsed.externalAccountIdentifiers else None
        ),
        acknowledged=parsed.acknowledgementState == "ACKNOWLEDGED",
    )


def _error_reason(response: httpx.Response) -> str:
    """Google's own reason string out of an error body, for logging only."""
    try:
        body = response.json()
    except ValueError:
        return response.text[:200]
    if isinstance(body, dict) and isinstance(body.get("error"), dict):
        return str(body["error"].get("message", body))
    return str(body)[:200]


class GooglePlayVerifier:
    """Real Google Play Developer API verifier over httpx + google-auth.

    The bearer token is injected as a sync callable (`token_provider`)
    rather than a `Credentials` object, so tests exercise the HTTP mapping
    via `httpx.MockTransport` with no real service-account file --
    `from_service_account_file` below is the only place a real SA key is
    read. `verify`/`acknowledge` call it through `run_in_threadpool`, since a
    real provider's `Credentials.refresh` makes a blocking HTTP call (mirrors
    `server/auth/google.py`'s handling of blocking google-auth work).
    """

    def __init__(self, settings: Settings, http: httpx.AsyncClient, token_provider: Callable[[], str]) -> None:
        self._settings = settings
        self._http = http
        self._token_provider = token_provider

    @classmethod
    def from_service_account_file(cls, settings: Settings, http: httpx.AsyncClient) -> "GooglePlayVerifier":
        from google.auth.transport.requests import Request
        from google.oauth2.service_account import Credentials

        credentials = Credentials.from_service_account_file(
            settings.google_play_service_account_file,
            scopes=[_ANDROIDPUBLISHER_SCOPE],
        )

        def token_provider() -> str:
            if not credentials.valid:
                credentials.refresh(Request())
            return credentials.token

        return cls(settings, http, token_provider)

    def _url(self, suffix: str) -> str:
        package = _ANDROIDPUBLISHER_BASE.format(package=self._settings.google_play_package_name)
        return f"{package}/{suffix}"

    async def _bearer_header(self) -> dict[str, str]:
        token = await run_in_threadpool(self._token_provider)
        return {"Authorization": f"Bearer {token}"}

    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        url = self._url(f"purchases/subscriptionsv2/tokens/{purchase_token}")
        try:
            response = await self._http.get(url, headers=await self._bearer_header())
        except httpx.TimeoutException as exc:
            logger.error("play_verify_timeout", error=str(exc))
            raise AppError("service_unavailable", status_code=503) from exc
        if response.status_code == 200:
            return _parse_subscription(response.json())
        if response.status_code in (400, 404, 410):
            # The token itself is bad/expired/superseded -- not something a
            # retry fixes, and refusing it can't mass-refund a real buyer.
            raise AppError("purchase_verification_failed", status_code=402)
        # Everything else -- 401/403/429, any 5xx, an unexpected status -- is
        # treated as our side (SA misconfigured, rate limited, Google down)
        # rather than the buyer's: retryable, never a blanket 402.
        logger.error("play_verify_rejected", status_code=response.status_code, reason=_error_reason(response))
        raise AppError("service_unavailable", status_code=503)

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        # Never raises: the entitlement is already persisted by the time this
        # runs (apply_purchase calls it last), so a failure here must not
        # undo the grant. Play re-acks via the next RTDN, or auto-refunds if
        # it never acks -- both correct outcomes for an ack that never lands.
        url = self._url(f"purchases/subscriptions/{product_id}/tokens/{purchase_token}:acknowledge")
        try:
            response = await self._http.post(url, headers=await self._bearer_header())
            if response.status_code >= 400:
                logger.error(
                    "play_acknowledge_failed", status_code=response.status_code, reason=_error_reason(response)
                )
        except Exception:
            logger.exception("play_acknowledge_failed")

    async def cancel(self, product_id: str, purchase_token: str) -> None:
        # Best-effort, same as acknowledge above: this runs during account
        # deletion, which must succeed whether or not Play is reachable.
        url = self._url(f"purchases/subscriptions/{product_id}/tokens/{purchase_token}:cancel")
        try:
            response = await self._http.post(url, headers=await self._bearer_header())
            if response.status_code >= 400:
                logger.error("play_cancel_failed", status_code=response.status_code, reason=_error_reason(response))
        except Exception:
            logger.exception("play_cancel_failed")


async def apply_purchase(
    *, user_id: str, purchase_token: str, verifier: PlayVerifier, settings: Settings
) -> Entitlement:
    """Trust boundary: never grant premium on the client's say-so alone.

    Product, state and freshness are checked before any write -- a wrong-product,
    revoked or already-expired token must not touch the database at all. Owner binding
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
    if sub.state not in _GRANTABLE_STATES or sub.expiry_time <= _utcnow():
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


async def lapse(entitlement: Entitlement) -> None:
    """End a bound Entitlement's access because Play re-verified it as over (expired,
    revoked, refunded, superseded) -- `apply_purchase` is grant-only and never regresses
    `premium_until` itself. Cleared rather than set to now: no PREMIUM_GRACE applies to
    an answer Play already gave, and `resolve_entitlement` never asks Play about it again.
    The token stays bound, so a later RTDN for it still finds its owner.

    Only while the row still holds the token and `premium_until` that were judged: a renewal
    stored meanwhile (an RTDN, the client's /verify) is newer than Play's 402 and must survive."""
    await Entitlement.find_one(
        Entitlement.id == entitlement.id,
        Entitlement.purchase_token == entitlement.purchase_token,
        Entitlement.premium_until == entitlement.premium_until,
    ).update({"$set": {"premium_until": None, "updated_at": _utcnow()}})
