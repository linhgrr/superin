import pytest
from asgi_lifespan import LifespanManager
from fastapi import Depends, FastAPI
from httpx import ASGITransport, AsyncClient

from server.auth.tokens import issue_access_token
from server.errors import register_exception_handlers
from server.sdk import AppContext, get_app_context

SECRET = "s3cr3t"


def _app():
    app = FastAPI()
    app.state.settings = type("S", (), {"jwt_secret": SECRET})()
    register_exception_handlers(app)

    @app.get("/whoami")
    async def whoami(ctx: AppContext = Depends(get_app_context)):
        return {"user_id": ctx.user_id}

    return app


async def test_valid_bearer_authenticates():
    tok = issue_access_token("user-9", SECRET, 900)
    t = ASGITransport(app=_app())
    async with AsyncClient(transport=t, base_url="http://t") as c:
        r = await c.get("/whoami", headers={"Authorization": f"Bearer {tok}"})
    assert r.status_code == 200 and r.json()["user_id"] == "user-9"


async def test_missing_bearer_is_401():
    t = ASGITransport(app=_app())
    async with AsyncClient(transport=t, base_url="http://t") as c:
        r = await c.get("/whoami")
    assert r.status_code == 401


async def test_device_id_header_no_longer_authenticates():
    # The old spoofable path must be gone.
    t = ASGITransport(app=_app())
    async with AsyncClient(transport=t, base_url="http://t") as c:
        r = await c.get("/whoami", headers={"X-Device-Id": "anything"})
    assert r.status_code == 401


async def test_401_carries_www_authenticate_bearer(core_db):
    from server.tests.conftest import make_settings
    from server.main import create_app

    app = create_app(settings=make_settings())
    async with LifespanManager(app) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            r = await c.get("/v1/store/apps", headers={"Authorization": "Bearer nope"})
    assert r.status_code == 401
    assert r.headers.get("WWW-Authenticate") == "Bearer"
