import re

from asgi_lifespan import LifespanManager
from fastapi import FastAPI, HTTPException
from httpx import ASGITransport, AsyncClient
from pydantic import BaseModel

from server.errors import AppError, register_exception_handlers


class Body(BaseModel):
    n: int


def build_app() -> FastAPI:
    app = FastAPI()
    register_exception_handlers(app)

    @app.get("/boom")
    async def boom():
        raise RuntimeError("internal detail that must not leak")

    @app.get("/known")
    async def known():
        raise AppError("quota_exceeded", status_code=429, limit=50)

    @app.get("/framework")
    async def framework():
        raise HTTPException(status_code=404)

    @app.post("/validated")
    async def validated(body: Body):
        return {"ok": body.n}

    return app


async def _request(app, method: str, path: str, **kwargs):
    async with LifespanManager(app) as manager:
        # raise_app_exceptions=False: Starlette's ServerErrorMiddleware always
        # re-raises an unhandled exception after sending our 500 response (so
        # a real ASGI server can still log it) — see
        # starlette/middleware/errors.py. httpx's ASGITransport defaults to
        # propagating that re-raise into the test instead of returning the
        # response that was already sent; this is exactly the /boom case
        # below, so it must be disabled here to observe the response at all.
        transport = ASGITransport(app=manager.app, raise_app_exceptions=False)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            return await c.request(method, path, **kwargs)


async def test_app_error_renders_code_and_nested_params():
    resp = await _request(build_app(), "GET", "/known")
    assert resp.status_code == 429
    assert resp.json() == {"error": {"code": "quota_exceeded", "params": {"limit": 50}}}


async def test_unhandled_exception_is_a_coded_500_that_leaks_nothing():
    resp = await _request(build_app(), "GET", "/boom")
    assert resp.status_code == 500
    assert resp.json() == {"error": {"code": "internal_error", "params": {}}}
    # The message must not reach the client: depending on what raised it can
    # carry a connection string, query contents, or another user's data.
    assert "internal detail" not in resp.text


async def test_validation_error_keeps_machine_readable_field_info():
    resp = await _request(build_app(), "POST", "/validated", json={"n": "not-an-int"})
    assert resp.status_code == 422
    error = resp.json()["error"]
    assert error["code"] == "validation_error"
    # Codes and locations, so a client can point at the offending field.
    # Deliberately NOT pydantic's `msg` (English prose) or `input` (echoes
    # back whatever the caller sent, which can be user data).
    assert error["params"]["fields"][0]["loc"] == ["body", "n"]
    assert set(error["params"]["fields"][0]) == {"loc", "type"}


async def test_framework_raised_http_exception_is_also_enveloped():
    # Starlette raises HTTPException itself for unknown routes and wrong
    # methods. Those must not be the one response shape that escapes.
    resp = await _request(build_app(), "GET", "/framework")
    assert resp.json() == {"error": {"code": "not_found", "params": {}}}

    resp = await _request(build_app(), "GET", "/no-such-route")
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "not_found"


async def test_http_exception_headers_survive():
    # Dropping these would silently break WWW-Authenticate on 401 and Allow
    # on 405 — invisible in a JSON-body assertion, visible to a real client.
    app = build_app()

    @app.get("/needs-auth")
    async def needs_auth():
        raise HTTPException(status_code=401, headers={"WWW-Authenticate": "Bearer"})

    resp = await _request(app, "GET", "/needs-auth")
    assert resp.headers["www-authenticate"] == "Bearer"


async def test_every_error_code_is_a_machine_token(clean_db):
    # Spec section 4b: the backend never returns text for a user to read.
    from server.config import Settings
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS, TEST_DB

    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            unauthorized = await c.get("/v1/apps/demo/echo")
            forbidden = await c.get("/v1/apps/demo/echo", headers={"X-Device-Id": "d1"})
            # POST .../install, not GET .../{app_id}: there is no such GET
            # route, so a GET would return the framework's not_found and this
            # test would pass without ever exercising `unknown_app`.
            missing = await c.post(
                "/v1/store/apps/nope/install", headers={"X-Device-Id": "d1"}
            )
            unmatched = await c.get("/v1/nope")

    for resp in (unauthorized, forbidden, missing, unmatched):
        code = resp.json()["error"]["code"]
        assert re.fullmatch(r"[a-z0-9_]+", code), f"not a machine code: {code!r}"


async def test_request_id_is_echoed_into_the_error_body(clean_db):
    from server.config import Settings
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS, TEST_DB

    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get(
                "/v1/apps/demo/echo",
                headers={"X-Device-Id": "d1", "X-Request-Id": "trace-me"},
            )
    # Without this, a user's error report cannot be tied to a log line.
    assert resp.json()["error"]["request_id"] == "trace-me"
