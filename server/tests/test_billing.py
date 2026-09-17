from contextlib import asynccontextmanager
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


@asynccontextmanager
async def _client(*, stub: bool):
    """An authenticated client (default caller "u1") against `_app(stub)`.

    A second identity for the cross-user test is a per-request `headers=` override
    (httpx overrides a client default header with one passed to the individual call).
    """
    async with LifespanManager(_app(stub)) as m:
        transport = ASGITransport(app=m.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers()) as c:
            yield c


async def test_stub_verifier_shape():
    v = StubPlayVerifier()
    sub = await v.verify("tok")
    assert sub.product_id == "premium_monthly"
    assert sub.state == "SUBSCRIPTION_STATE_ACTIVE"
    assert sub.acknowledged is False
    await v.acknowledge("premium_monthly", "tok")  # takes product_id now


async def test_the_stub_verifier_returns_an_active_month():
    sub = await StubPlayVerifier().verify("tok")
    assert isinstance(sub, VerifiedSubscription)
    assert sub.state == "SUBSCRIPTION_STATE_ACTIVE"
    assert sub.expiry_time > _utcnow() + timedelta(days=29)


async def test_the_stub_acknowledge_is_a_no_op():
    await StubPlayVerifier().acknowledge("premium_monthly", "tok")  # must not raise


async def test_apply_purchase_grants_premium(core_db):
    ent = await apply_purchase("u1", "token-abc", StubPlayVerifier())
    assert ent.premium_active(_utcnow()) is True
    assert ent.purchase_token == "token-abc"
    again = await resolve_entitlement("u1")
    assert again.premium_active(_utcnow()) is True  # persisted


async def test_apply_purchase_uses_the_verifier_expiry_time(core_db):
    class DistinctExpiry:
        # microsecond=0 just keeps the value round for eyeballing a failure; it isn't
        # masking a Mongo round-trip here, `ent` below is the same in-memory object
        # apply_purchase returned, never re-fetched, so no BSON precision trap applies.
        expiry = (_utcnow() + timedelta(days=7)).replace(microsecond=0)  # deliberately not the stub's +30d

        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            return VerifiedSubscription(
                product_id="premium_monthly",
                state="ACTIVE",
                expiry_time=self.expiry,
                linked_purchase_token=None,
                obfuscated_account_id=None,
                acknowledged=False,
            )

        async def acknowledge(self, product_id: str, purchase_token: str) -> None:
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
                acknowledged=False,
            )

        async def acknowledge(self, product_id: str, purchase_token: str) -> None:
            self.acknowledged.append(purchase_token)

    verifier = RecordingAcknowledge()
    await apply_purchase("u1", "token-abc", verifier)
    assert verifier.acknowledged == ["token-abc"]


async def test_failed_verification_grants_nothing(core_db):
    class RejectAll:
        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            raise AppError("purchase_verification_failed", status_code=402)

        async def acknowledge(self, product_id: str, purchase_token: str) -> None:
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


async def test_the_same_user_reposting_the_same_token_is_idempotent(clean_db):
    async with _client(stub=True) as c:
        a = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
        b = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
    assert a.status_code == 200 and b.status_code == 200


async def test_a_second_user_cannot_claim_another_users_token(clean_db):
    async with _client(stub=True) as c:
        await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})  # user "u1" (client default)
        r = await c.post(
            "/v1/billing/verify",
            json={"purchase_token": "tok-1"},
            headers=auth_headers(user_id="user-B"),
        )
        # Read while the app's own Beanie/Mongo connection (opened by _client's
        # LifespanManager) is still alive -- resolve_entitlement outside this
        # block hits a client already closed on __aexit__.
        #
        # The 409 alone doesn't prove nothing was granted first -- a refactor
        # that reorders the write before the owner check would still return 409
        # here while having already made user-B premium. Guard the invariant
        # itself, not just the status code.
        still_free = (await resolve_entitlement("user-B")).premium_active(_utcnow())
    assert r.status_code == 409 and r.json()["error"]["code"] == "purchase_already_claimed"
    assert still_free is False
