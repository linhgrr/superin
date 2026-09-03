import json

from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, JWT_SECRET, TEST_DB, auth_headers


async def test_assembled_app_correlates_logs_and_codes_errors(clean_db, capsys):
    app = create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET), apps_dir=FIXTURE_APPS
    )
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            # A domain failure: plugin route without installing the app.
            forbidden = await c.get(
                "/v1/apps/demo/echo", headers=auth_headers("d1")
            )
            ready = await c.get("/health/ready")

    assert forbidden.status_code == 403
    assert forbidden.json()["error"]["code"] == "app_not_installed"
    assert forbidden.headers["x-request-id"]
    assert ready.status_code == 200

    lines = [
        json.loads(line)
        for line in capsys.readouterr().out.splitlines()
        if line.startswith("{")
    ]
    access = [entry for entry in lines if entry.get("event") == "http_request"]
    assert len(access) == 2
    # Every access line carries a request id, and the two requests differ.
    assert all(entry["request_id"] for entry in access)
    assert access[0]["request_id"] != access[1]["request_id"]


async def test_mongo_client_uses_the_configured_timeouts(clean_db):
    settings = Settings(mongo_db=TEST_DB, jwt_secret="s", mongo_socket_timeout_ms=7777)
    app = create_app(settings=settings, apps_dir=FIXTURE_APPS)
    async with LifespanManager(app):
        options = app.state.mongo_client.options
        assert options.pool_options.socket_timeout == 7.777
