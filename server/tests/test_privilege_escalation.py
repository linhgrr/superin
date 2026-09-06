"""Spec section 5, Entitlement 4: the mandatory privilege-escalation suite.

Three ways a caller might try to get more than they are entitled to, each
proven false through the real app / real atomic counter — not a mock:

1. A token that is expired, or signed with the wrong secret, is rejected on
   every route, not just the ones a developer remembered to test.
2. A premium app's own route is unreachable without an install, and install
   itself is unreachable without the premium entitlement (Task 12 covers the
   entitlement gate in more depth; this asserts both route paths together).
3. A concurrent burst of `consume_ai_quota` calls at the limit cannot grant
   more than the limit's worth of usage — the atomic Mongo counter, not
   request ordering, is what enforces it.
"""

import asyncio
import time

import jwt
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart
from pydantic_ai.models.function import FunctionModel

from server.auth.quota import consume_ai_quota
from server.auth.tokens import issue_access_token
from server.config import Settings
from server.entitlements import Entitlement
from server.errors import AppError
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, JWT_SECRET, TEST_DB, auth_headers, make_settings


async def test_expired_or_wrongly_signed_token_is_rejected_everywhere(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    expired = issue_access_token("u-expired", JWT_SECRET, ttl_seconds=-1)
    forged = jwt.encode(
        {"sub": "u-forged", "typ": "access", "iat": int(time.time()), "exp": int(time.time()) + 900},
        "not-the-real-secret",
        algorithm="HS256",
    )
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            for bad_token, route in (
                (expired, "/v1/store/apps"),
                (expired, "/v1/apps/demo/echo"),
                (forged, "/v1/store/apps"),
                (forged, "/v1/apps/demo/echo"),
            ):
                resp = await c.get(route, headers={"Authorization": f"Bearer {bad_token}"})
                assert resp.status_code == 401
                assert resp.json()["error"]["code"] == "invalid_token"


async def test_premium_route_and_install_both_refuse_without_entitlement(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    # The registry is built synchronously in create_app, before the lifespan
    # starts, so flipping the manifest here is enough to make "demo" premium
    # for the rest of this test.
    app.state.registry.apps["demo"].manifest.premium = True
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            # The app's own route, no install: app_not_installed, not
            # premium_required — install state is checked before any
            # entitlement is looked at.
            no_install = await c.get("/v1/apps/demo/echo", headers=auth_headers("u-noinstall"))
            assert no_install.status_code == 403
            assert no_install.json()["error"]["code"] == "app_not_installed"

            # Installing a premium app with no entitlement: premium_required.
            install = await c.post(
                "/v1/store/apps/demo/install", headers=auth_headers("u-noent")
            )
            assert install.status_code == 403
            assert install.json()["error"]["code"] == "premium_required"


async def test_chat_reapplies_live_entitlement_to_installed_premium_tools(clean_db):
    # F1 (Critical, task-7-fix-1.md): a premium app's own REST route (test
    # above) and its install route both re-check live entitlement on every
    # call -- chat's toolset was the one hole, built from `UserApp`
    # (installed) alone, so a lapsed subscription kept its tools reachable
    # through chat even though the same app's REST route already 403s
    # premium_required. Ruling R-T7a: chat re-checks too, but FILTERS the
    # toolset instead of raising -- one lapsed app must not break the rest
    # of the turn.
    seen = {}

    def record(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        return ModelResponse(parts=[TextPart("ok")])

    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    # Registry is built synchronously in create_app, before the lifespan
    # starts (same pattern as the test above).
    app.state.registry.apps["demo"].manifest.premium = True
    app.state.model = FunctionModel(record)

    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            headers = auth_headers("u-priv")
            await Entitlement(user_id="u-priv", premium_apps=True).insert()
            install = await c.post("/v1/store/apps/demo/install", headers=headers)
            assert install.status_code == 204

            entitled_turn = await c.post(
                "/v1/chat", json={"message": "hi"}, headers=headers
            )
            assert entitled_turn.status_code == 200
            assert "demo__echo" in seen["tools"]

            # Downgrade: entitlement gone, install row (UserApp) untouched --
            # exactly server/store.py:55's own scenario, just reached through
            # chat instead of the app's REST route.
            await Entitlement.find(Entitlement.user_id == "u-priv").delete()

            lapsed_turn = await c.post(
                "/v1/chat", json={"message": "hi"}, headers=headers
            )
            # The whole turn still works (R-T7a: filter, don't 403 the chat)
            # -- only the lapsed app's tool disappears from the toolset.
            assert lapsed_turn.status_code == 200
            assert "demo__echo" not in seen["tools"]


async def test_parallel_quota_cannot_exceed_limit(core_db):
    s = Settings(quota_free_monthly=5, jwt_secret="s")
    results = await asyncio.gather(
        *[consume_ai_quota("u-race", s) for _ in range(20)],
        return_exceptions=True,
    )
    ok = [r for r in results if isinstance(r, int)]
    errors = [r for r in results if isinstance(r, Exception)]
    assert len(ok) == 5  # exactly the limit; no over-grant under concurrency
    assert len(errors) == 15
    assert all(isinstance(e, AppError) and e.code == "rate_limited" for e in errors)


async def test_a_plugin_route_that_declares_no_dependency_is_still_gated(clean_db):
    # The install gate is attached to the router at mount (server/main.py), so
    # it holds for a route the plugin author forgot to protect -- the demo
    # fixture's /open declares nothing. Before this, the gate was a per-route
    # habit and `server.sdk` exported the ungated `get_app_context` beside it.
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            anonymous = await c.get("/v1/apps/demo/open")
            assert anonymous.status_code == 401
            assert anonymous.json()["error"]["code"] == "missing_token"

            not_installed = await c.get("/v1/apps/demo/open", headers=auth_headers("u-open"))
            assert not_installed.status_code == 403
            assert not_installed.json()["error"]["code"] == "app_not_installed"

            await c.post("/v1/store/apps/demo/install", headers=auth_headers("u-open"))
            installed = await c.get("/v1/apps/demo/open", headers=auth_headers("u-open"))
            assert installed.status_code == 200
