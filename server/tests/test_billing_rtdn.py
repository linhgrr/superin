"""RTDN webhook: verify_push_token's OIDC checks + the handler's owner
resolution (a: bound Entitlement -> b: verify()'s obfuscated id -> c: its
linked_purchase_token), entirely offline -- `_oidc_verify` is monkeypatched
so no test ever fetches Google's certs."""

import base64
import json
from contextlib import asynccontextmanager
from datetime import timedelta

from httpx import ASGITransport, AsyncClient

from server.billing import VerifiedSubscription
from server.billing_routes import get_play_verifier
from server.config import Settings
from server.errors import AppError
from server.main import create_app
from server.models import Entitlement, _utcnow
from server.sdk import as_utc
from server.tests.conftest import make_settings, make_user
from server.tests.lifespan import LifespanManager

RTDN_AUDIENCE = "https://superin.example.com/v1/billing/rtdn"
RTDN_SA_EMAIL = "rtdn-pusher@superin-507610.iam.gserviceaccount.com"
PACKAGE_NAME = "com.superin.app"


def _rtdn_settings(**overrides) -> Settings:
    overrides.setdefault("billing_rtdn_audience", RTDN_AUDIENCE)
    overrides.setdefault("billing_rtdn_service_account_email", RTDN_SA_EMAIL)
    return make_settings(**overrides)


def _good_oidc_claims(token: str, audience: str) -> dict:
    return {"aud": audience, "iss": "https://accounts.google.com", "email": RTDN_SA_EMAIL, "email_verified": True}


def _sub(**overrides) -> VerifiedSubscription:
    defaults = dict(
        product_id="premium_monthly",
        state="SUBSCRIPTION_STATE_ACTIVE",
        expiry_time=(_utcnow() + timedelta(days=30)).replace(microsecond=0),
        linked_purchase_token=None,
        obfuscated_account_id=None,
        acknowledged=False,
    )
    defaults.update(overrides)
    return VerifiedSubscription(**defaults)


class FakeVerifier:
    def __init__(self, sub: VerifiedSubscription) -> None:
        self.sub = sub
        self.verify_calls: list[str] = []
        self.acked: list[tuple[str, str]] = []

    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        self.verify_calls.append(purchase_token)
        return self.sub

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        self.acked.append((product_id, purchase_token))


class RaisingVerifier:
    """A verifier whose `verify()` always raises a configured AppError --
    for exercising apply_purchase's re-verify failure paths (402 terminal,
    503 transient) on a KNOWN token, which skips owner resolution's own
    `verify()` call and only calls `verify()` from inside `apply_purchase`."""

    def __init__(self, error: AppError) -> None:
        self.error = error
        self.verify_calls: list[str] = []

    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        self.verify_calls.append(purchase_token)
        raise self.error

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        return None


def _push_envelope(notification: dict) -> dict:
    data = base64.b64encode(json.dumps(notification).encode()).decode()
    return {"message": {"data": data, "messageId": "1"}, "subscription": "projects/p/subscriptions/s"}


@asynccontextmanager
async def _rtdn_client(settings: Settings, verifier, monkeypatch):
    monkeypatch.setattr("server.billing_rtdn._oidc_verify", _good_oidc_claims)
    app = create_app(settings=settings)
    app.dependency_overrides[get_play_verifier] = lambda: verifier
    async with LifespanManager(app) as m:
        transport = ASGITransport(app=m.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


async def test_rtdn_known_token_reverifies_and_moves_premium_until(monkeypatch):
    new_expiry = (_utcnow() + timedelta(days=30)).replace(microsecond=0)
    verifier = FakeVerifier(_sub(expiry_time=new_expiry))
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        user_id = await make_user()
        await Entitlement(
            user_id=user_id, purchase_token="tok-known", premium_until=_utcnow() - timedelta(days=1)
        ).insert()
        notification = {
            "packageName": PACKAGE_NAME,
            "subscriptionNotification": {"notificationType": 4, "purchaseToken": "tok-known"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        ent = await Entitlement.find_one(Entitlement.user_id == user_id)
        assert ent is not None
        assert ent.premium_active(_utcnow())
        assert as_utc(ent.premium_until) == new_expiry


async def test_rtdn_unknown_token_grants_owner(monkeypatch):
    verifier = FakeVerifier(_sub())
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        user_id = await make_user()
        verifier.sub = _sub(obfuscated_account_id=user_id)
        notification = {
            "packageName": PACKAGE_NAME,
            "subscriptionNotification": {"notificationType": 4, "purchaseToken": "tok-unknown"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        ent = await Entitlement.find_one(Entitlement.user_id == user_id)
        assert ent is not None and ent.purchase_token == "tok-unknown"
        assert ent.premium_active(_utcnow())
        assert verifier.acked == [("premium_monthly", "tok-unknown")]


async def test_rtdn_no_owner_no_grant(monkeypatch):
    verifier = FakeVerifier(_sub())  # obfuscated_account_id/linked_purchase_token both unset
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        notification = {
            "packageName": PACKAGE_NAME,
            "subscriptionNotification": {"notificationType": 4, "purchaseToken": "tok-orphan"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        assert await Entitlement.find_one(Entitlement.purchase_token == "tok-orphan") is None


async def test_rtdn_wrong_package_ignored(monkeypatch):
    verifier = FakeVerifier(_sub(obfuscated_account_id="doesnt-matter"))
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        notification = {
            "packageName": "com.other.app",
            "subscriptionNotification": {"notificationType": 4, "purchaseToken": "tok-x"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        assert verifier.verify_calls == []
        assert await Entitlement.find_one(Entitlement.purchase_token == "tok-x") is None


async def test_rtdn_test_notification_is_acked_without_grant(monkeypatch):
    verifier = FakeVerifier(_sub())
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        notification = {"packageName": PACKAGE_NAME, "testNotification": {"version": "1.0"}}
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        assert verifier.verify_calls == []


async def test_rtdn_rejects_bad_oidc(client):
    # default `client` fixture: billing_rtdn_audience/email both unset -> refuse everything
    notification = {"packageName": PACKAGE_NAME, "testNotification": {}}
    r = await client.post(
        "/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer whatever"}
    )
    assert r.status_code == 401


async def test_rtdn_rejects_missing_bearer_with_config_set(monkeypatch):
    verifier = FakeVerifier(_sub())
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        notification = {"packageName": PACKAGE_NAME, "testNotification": {}}
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification))  # no Authorization header
        assert r.status_code == 401


async def test_rtdn_returns_503_when_billing_not_configured(monkeypatch):
    monkeypatch.setattr("server.billing_rtdn._oidc_verify", _good_oidc_claims)
    app = create_app(settings=_rtdn_settings())  # neither stub nor SA file -> play_verifier is None
    async with LifespanManager(app) as m:
        transport = ASGITransport(app=m.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            notification = {
                "packageName": PACKAGE_NAME,
                "subscriptionNotification": {"notificationType": 4, "purchaseToken": "tok-x"},
            }
            r = await c.post(
                "/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"}
            )
    assert r.status_code == 503


async def test_rtdn_known_token_expired_on_reverify_lapses_entitlement_and_acks(monkeypatch):
    # A KNOWN token (already bound to an Entitlement) short-circuits owner
    # resolution before any verify() call (path a) -- so it's apply_purchase's
    # own re-verify, inside the handler, that raises 402 here. That must not
    # leak out as the response (SUBSCRIPTION_EXPIRED/REVOKED are routine), and
    # the stale FUTURE premium_until must not survive it.
    verifier = RaisingVerifier(AppError("purchase_verification_failed", status_code=402))
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        user_id = await make_user()
        future = (_utcnow() + timedelta(days=10)).replace(microsecond=0)
        await Entitlement(user_id=user_id, purchase_token="tok-expired", premium_until=future).insert()
        notification = {
            "packageName": PACKAGE_NAME,
            "subscriptionNotification": {"notificationType": 13, "purchaseToken": "tok-expired"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        ent = await Entitlement.find_one(Entitlement.user_id == user_id)
        assert ent is not None
        assert not ent.premium_active(_utcnow())
        assert as_utc(ent.premium_until) <= _utcnow()


async def test_rtdn_revoked_token_with_a_future_expiry_lapses_entitlement(monkeypatch):
    # SUBSCRIPTION_REVOKED (12): Google reports EXPIRED while expiryTime can still be
    # in the future -- the state, not the expiry, has to cut access.
    future = (_utcnow() + timedelta(days=10)).replace(microsecond=0)
    verifier = FakeVerifier(_sub(state="SUBSCRIPTION_STATE_EXPIRED", expiry_time=future))
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        user_id = await make_user()
        await Entitlement(user_id=user_id, purchase_token="tok-revoked", premium_until=future).insert()
        notification = {
            "packageName": PACKAGE_NAME,
            "subscriptionNotification": {"notificationType": 12, "purchaseToken": "tok-revoked"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 200
        ent = await Entitlement.find_one(Entitlement.user_id == user_id)
        assert ent is not None
        assert not ent.premium_active(_utcnow())


async def test_rtdn_known_token_transient_failure_returns_503_and_leaves_entitlement(monkeypatch):
    verifier = RaisingVerifier(AppError("service_unavailable", status_code=503))
    async with _rtdn_client(_rtdn_settings(), verifier, monkeypatch) as c:
        user_id = await make_user()
        future = (_utcnow() + timedelta(days=10)).replace(microsecond=0)
        await Entitlement(user_id=user_id, purchase_token="tok-transient", premium_until=future).insert()
        notification = {
            "packageName": PACKAGE_NAME,
            "subscriptionNotification": {"notificationType": 4, "purchaseToken": "tok-transient"},
        }
        r = await c.post("/v1/billing/rtdn", json=_push_envelope(notification), headers={"Authorization": "Bearer x"})
        assert r.status_code == 503
        ent = await Entitlement.find_one(Entitlement.user_id == user_id)
        assert ent is not None
        assert as_utc(ent.premium_until) == future  # untouched -- nothing lapsed on a transient failure
