from pathlib import Path

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests import conftest

FIXTURE_APPS = Path(__file__).parent / "fixtures" / "apps"


@pytest.fixture
async def demo_client(clean_db):
    app = create_app(settings=conftest.test_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers={"X-Device-Id": "dev-loader"},
        ) as c:
            yield c


async def test_discovers_demo_app(demo_client):
    resp = await demo_client.get("/v1/debug/tools")
    assert resp.status_code == 200
    tools = resp.json()
    assert any(t["name"] == "demo.echo" for t in tools)
    echo = next(t for t in tools if t["name"] == "demo.echo")
    assert echo["parameters"]["properties"]["text"]["type"] == "string"


async def test_plugin_route_requires_install(demo_client):
    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 403
    assert resp.json()["detail"]["code"] == "app_not_installed"


async def test_missing_device_id_is_401(demo_client):
    resp = await demo_client.get("/v1/apps/demo/echo", headers={"X-Device-Id": ""})
    assert resp.status_code == 401
