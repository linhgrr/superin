import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.billing import StubPlayVerifier, apply_purchase
from server.config import Settings
from server.entitlements import resolve_entitlement
from server.errors import AppError
from server.main import create_app
from server.models import _utcnow
from server.tests.conftest import JWT_SECRET, TEST_DB, auth_headers


def _app(billing_stub_enabled: bool):
    return create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET, billing_stub_enabled=billing_stub_enabled)
    )


async def test_apply_purchase_grants_premium(core_db):
    ent = await apply_purchase("u1", "token-abc", StubPlayVerifier())
    assert ent.premium_active(_utcnow()) is True
    assert ent.purchase_token == "token-abc"
    again = await resolve_entitlement("u1")
    assert again.premium_active(_utcnow()) is True  # persisted


async def test_failed_verification_grants_nothing(core_db):
    class RejectAll:
        async def verify(self, purchase_token: str) -> bool:
            return False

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
