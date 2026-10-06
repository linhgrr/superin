from datetime import timedelta
from types import SimpleNamespace

import pytest
from httpx import ASGITransport, AsyncClient

from server.auth.quota import consume_ai_quota
from server.auth.tokens import issue_access_token
from server.billing import StubPlayVerifier
from server.config import Settings
from server.entitlements import Entitlement
from server.errors import AppError
from server.main import create_app
from server.models import PREMIUM_GRACE, UserApp
from server.sdk import as_utc, utc_now
from server.tests.conftest import FIXTURE_APPS, TEST_DB
from server.tests.lifespan import LifespanManager

S = Settings(mongo_db=TEST_DB, jwt_secret="s", google_client_id="c", quota_free_monthly=2, quota_premium_monthly=1000)
STATE = SimpleNamespace(settings=S, play_verifier=None)


async def test_free_tier_quota_is_enforced(core_db):
    assert await consume_ai_quota("u1", STATE) == 1
    assert await consume_ai_quota("u1", STATE) == 2
    with pytest.raises(AppError) as ei:
        await consume_ai_quota("u1", STATE)  # limit 2 for free
    assert ei.value.code == "rate_limited"


async def test_premium_tier_gets_more(core_db):
    await Entitlement(user_id="u2", premium_until=utc_now() + timedelta(days=30)).insert()
    for _ in range(3):
        await consume_ai_quota("u2", STATE)  # well under 1000


async def test_premium_app_install_blocked_without_entitlement(clean_db, monkeypatch):
    app = create_app(settings=S, apps_dir=FIXTURE_APPS)
    # force the demo app premium for this test — the registry is built
    # synchronously in create_app, before the lifespan even starts.
    app.state.registry.apps["demo"].manifest.premium = True
    async with LifespanManager(app) as m:
        tok = issue_access_token("u3", "s", 900)
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            r = await c.post("/v1/store/apps/demo/install", headers={"Authorization": f"Bearer {tok}"})
            assert r.status_code == 403
            assert r.json()["error"]["code"] == "premium_required"

            row = await UserApp.find_one(UserApp.user_id == "u3", UserApp.app_id == "demo")
            assert row is None

            await Entitlement(user_id="u3", premium_until=utc_now() + timedelta(days=30)).insert()

            r = await c.post("/v1/store/apps/demo/install", headers={"Authorization": f"Bearer {tok}"})
            assert r.status_code == 204

            row = await UserApp.find_one(UserApp.user_id == "u3", UserApp.app_id == "demo")
            assert row is not None


async def test_premium_app_use_blocked_after_downgrade(clean_db):
    """A premium app installed while entitled must stop working the moment
    entitlement drops — the install row alone must not keep access."""
    app = create_app(settings=S, apps_dir=FIXTURE_APPS)
    app.state.registry.apps["demo"].manifest.premium = True
    async with LifespanManager(app) as m:
        tok = issue_access_token("u4", "s", 900)
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            h = {"Authorization": f"Bearer {tok}"}
            await Entitlement(user_id="u4", premium_until=utc_now() + timedelta(days=30)).insert()
            assert (await c.post("/v1/store/apps/demo/install", headers=h)).status_code == 204
            assert (await c.get("/v1/apps/demo/echo", headers=h)).status_code == 200

            # Downgrade: entitlement gone. Row still present, but use is denied.
            await Entitlement.find(Entitlement.user_id == "u4").delete()
            r = await c.get("/v1/apps/demo/echo", headers=h)
            assert r.status_code == 403
            assert r.json()["error"]["code"] == "premium_required"
            assert await UserApp.find_one(UserApp.user_id == "u4", UserApp.app_id == "demo") is not None


async def test_premium_app_use_survives_a_late_renewal(clean_db):
    """Prod 2026-10-06: a Journal delete in the seconds between Google's renewal and its RTDN
    got premium_required. Inside the grace the route stays open; past it, Play is asked."""
    app = create_app(settings=S, apps_dir=FIXTURE_APPS)
    app.state.registry.apps["demo"].manifest.premium = True
    async with LifespanManager(app) as m:
        app.state.play_verifier = StubPlayVerifier()  # Play: renewed, 30 more days
        h = {"Authorization": f"Bearer {issue_access_token('u5', 's', 900)}"}
        async with AsyncClient(transport=ASGITransport(app=m.app), base_url="http://t") as c:
            await UserApp(user_id="u5", app_id="demo").insert()
            gap = utc_now() - timedelta(seconds=5)
            await Entitlement(user_id="u5", purchase_token="tok", premium_until=gap).insert()
            assert (await c.get("/v1/apps/demo/echo", headers=h)).status_code == 200

            lost_rtdn = utc_now() - PREMIUM_GRACE - timedelta(minutes=1)
            await Entitlement.find(Entitlement.user_id == "u5").update({"$set": {"premium_until": lost_rtdn}})
            assert (await c.get("/v1/apps/demo/echo", headers=h)).status_code == 200
            ent = await Entitlement.find_one(Entitlement.user_id == "u5")
            assert as_utc(ent.premium_until) > utc_now() + timedelta(days=29)
