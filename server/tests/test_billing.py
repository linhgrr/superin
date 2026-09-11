from datetime import timedelta

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.billing import StubPlayVerifier, VerifiedSubscription, apply_purchase
from server.config import Settings
from server.entitlements import resolve_entitlement
from server.errors import AppError
from server.main import create_app
from server.models import _utcnow
from server.sdk import as_utc
from server.tests.conftest import JWT_SECRET, TEST_DB, auth_headers


def _app(billing_stub_enabled: bool):
    return create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET, billing_stub_enabled=billing_stub_enabled)
    )


async def test_the_stub_verifier_returns_an_active_month():
    sub = await StubPlayVerifier().verify("tok")
    assert isinstance(sub, VerifiedSubscription)
    assert sub.state == "ACTIVE"
    assert sub.expiry_time > _utcnow() + timedelta(days=29)


async def test_the_stub_acknowledge_is_a_no_op():
    await StubPlayVerifier().acknowledge("tok")  # must not raise


async def test_apply_purchase_grants_premium(core_db):
    ent = await apply_purchase("u1", "token-abc", StubPlayVerifier())
    assert ent.premium_active(_utcnow()) is True
    assert ent.purchase_token == "token-abc"
    again = await resolve_entitlement("u1")
    assert again.premium_active(_utcnow()) is True  # persisted


async def test_apply_purchase_uses_the_verifier_expiry_time(core_db):
    class DistinctExpiry:
        # microsecond=0: Mongo's BSON datetime is millisecond-precision, so a save()
        # round-trip would otherwise shave sub-millisecond digits off before this
        # test ever compares the value (a pre-existing trap, not this test's bug).
        expiry = (_utcnow() + timedelta(days=7)).replace(microsecond=0)  # deliberately not the stub's +30d

        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            return VerifiedSubscription(
                product_id="premium_monthly",
                state="ACTIVE",
                expiry_time=self.expiry,
                linked_purchase_token=None,
                obfuscated_account_id=None,
            )

        async def acknowledge(self, purchase_token: str) -> None:
            return None

    verifier = DistinctExpiry()
    ent = await apply_purchase("u1", "token-abc", verifier)
    assert as_utc(ent.premium_until) == verifier.expiry


async def test_apply_purchase_acknowledges_the_purchase(core_db):
    class RecordingAcknowledge:
        def __init__(self) -> None:
            self.acknowledged: list[str] = []

        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            return VerifiedSubscription(
                product_id="premium_monthly",
                state="ACTIVE",
                expiry_time=_utcnow() + timedelta(days=30),
                linked_purchase_token=None,
                obfuscated_account_id=None,
            )

        async def acknowledge(self, purchase_token: str) -> None:
            self.acknowledged.append(purchase_token)

    verifier = RecordingAcknowledge()
    await apply_purchase("u1", "token-abc", verifier)
    assert verifier.acknowledged == ["token-abc"]


async def test_failed_verification_grants_nothing(core_db):
    class RejectAll:
        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            raise AppError("purchase_verification_failed", status_code=402)

        async def acknowledge(self, purchase_token: str) -> None:
            return None

    with pytest.raises(AppError):
        await apply_purchase("u1", "bad", RejectAll())
    assert (await resolve_entitlement("u1")).premium_active(_utcnow()) is False


async def test_verify_route_grants_premium_when_stub_enabled(clean_db):
    async with LifespanManager(_app(True)) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://test", headers=auth_headers("u1")) as c:
            r = await c.post("/v1/billing/verify", json={"purchase_token": "tok"})
    assert r.status_code == 200
    body = r.json()
    assert body["premium_active"] is True
    assert body["premium_until"] is not None


async def test_verify_route_refuses_when_stub_disabled(clean_db):
    async with LifespanManager(_app(False)) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://test", headers=auth_headers("u1")) as c:
            r = await c.post("/v1/billing/verify", json={"purchase_token": "tok"})
    assert r.status_code == 503
    assert r.json()["error"]["code"] == "billing_disabled"
