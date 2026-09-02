import sys
from pathlib import Path

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.loader import discover_apps
from server.main import create_app
from server.tests.conftest import TEST_DB, make_settings

FIXTURE_APPS = Path(__file__).parent / "fixtures" / "apps"


def _write_app(app_dir: Path, app_id: str) -> None:
    """Write a minimal, valid-shaped plugin directory for loader-behavior tests."""
    app_dir.mkdir(parents=True, exist_ok=True)
    (app_dir / "app.toml").write_text(
        f'id = "{app_id}"\nname = "{app_id}"\ndescription = "test fixture"\n'
    )
    service_dir = app_dir / "service"
    service_dir.mkdir(exist_ok=True)
    (service_dir / "__init__.py").write_text("")


@pytest.fixture
async def demo_client(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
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


async def test_debug_tools_404_when_flag_disabled(clean_db):
    settings = Settings(mongo_db=TEST_DB, debug_endpoints=False)
    app = create_app(settings=settings, apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/v1/debug/tools")
    assert resp.status_code == 404


async def test_demo_document_round_trips_through_plugin_documents(demo_client):
    # DemoThing is registered via DOCUMENTS -> app.state.plugin_documents ->
    # init_beanie (Task 2's lifespan). Reaching it through sys.modules (rather
    # than a normal import) mirrors how the loader actually exposes it: the
    # fixtures tree is not itself an importable package.
    models = sys.modules["superin_apps.demo.service.models"]
    thing = models.DemoThing(label="widget")
    await thing.insert()
    found = await models.DemoThing.find_one(models.DemoThing.label == "widget")
    assert found is not None
    assert found.label == "widget"


def test_minimal_plugin_loads_with_no_extras():
    registry = discover_apps(FIXTURE_APPS)
    minimal = registry.apps["minimal"]
    assert minimal.router is None
    assert minimal.tools == []
    assert minimal.documents == []


def test_directory_without_app_toml_is_skipped(tmp_path):
    (tmp_path / "not_an_app").mkdir()
    (tmp_path / "not_an_app" / "readme.txt").write_text("hi")
    registry = discover_apps(tmp_path)
    assert registry.apps == {}


def test_missing_apps_dir_yields_empty_registry(tmp_path):
    registry = discover_apps(tmp_path / "does-not-exist")
    assert registry.apps == {}


def test_duplicate_app_id_raises(tmp_path):
    # The classic copy-paste mistake: a new directory forked from an
    # existing plugin, with the id inside app.toml left unchanged.
    _write_app(tmp_path / "todo", "todo")
    _write_app(tmp_path / "todo-copy", "todo")
    with pytest.raises(RuntimeError, match="failed to load app"):
        discover_apps(tmp_path)


def test_app_id_must_match_directory_name(tmp_path):
    _write_app(tmp_path / "todo", "notes")
    with pytest.raises(RuntimeError, match="failed to load app"):
        discover_apps(tmp_path)
