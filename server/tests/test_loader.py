import sys
from pathlib import Path

import pytest
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.loader import discover_apps
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB
from server.tests.lifespan import LifespanManager


def _write_app(app_dir: Path, app_id: str, *, service: str = "", manifest_extra: str = "") -> None:
    """Write a minimal, valid-shaped plugin directory for loader-behavior tests."""
    app_dir.mkdir(parents=True, exist_ok=True)
    (app_dir / "app.toml").write_text(f'id = "{app_id}"\nname = "{app_id}"\n{manifest_extra}')
    service_dir = app_dir / "service"
    service_dir.mkdir(exist_ok=True)
    (service_dir / "__init__.py").write_text(service)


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
    assert resp.json()["error"]["code"] == "app_not_installed"


async def test_missing_bearer_is_401(demo_client):
    # demo_client sends a valid Authorization by default (see conftest.py);
    # override it to blank to hit the missing-token path.
    resp = await demo_client.get("/v1/apps/demo/echo", headers={"Authorization": ""})
    assert resp.status_code == 401


async def test_debug_tools_404_when_flag_disabled(clean_db):
    settings = Settings(mongo_db=TEST_DB, jwt_secret="s", debug_endpoints=False)
    app = create_app(settings=settings, apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/v1/debug/tools")
    assert resp.status_code == 404


async def test_demo_document_round_trips_through_plugin_documents(demo_client):
    # DemoThing is registered via DOCUMENTS -> app.state.extra_documents ->
    # init_beanie in the lifespan. Reaching it through sys.modules rather
    # than a normal import mirrors how the loader exposes it: the
    # fixtures tree is not itself an importable package.
    models = sys.modules["superin_apps.demo.service.models"]
    thing = models.DemoThing(user_id="u1", label="widget")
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
    assert minimal.triggers == []


def test_directory_without_app_toml_is_skipped(tmp_path):
    (tmp_path / "not_an_app").mkdir()
    (tmp_path / "not_an_app" / "readme.txt").write_text("hi")
    registry = discover_apps(tmp_path)
    assert registry.apps == {}


def test_missing_apps_dir_yields_empty_registry(tmp_path):
    registry = discover_apps(tmp_path / "does-not-exist")
    assert registry.apps == {}


def test_app_id_must_match_directory_name(tmp_path):
    _write_app(tmp_path / "todo", "notes")
    with pytest.raises(RuntimeError, match="failed to load app"):
        discover_apps(tmp_path)


def test_plugin_triggers_are_loaded_and_aggregated(tmp_path):
    src = "async def due(ctx):\n    return []\nTRIGGERS = [due]\n"
    _write_app(tmp_path / "x", "x", service=src, manifest_extra="notifications = true\n")

    registry = discover_apps(tmp_path)

    assert len(registry.apps["x"].triggers) == 1
    assert registry.apps["x"].triggers[0].__name__ == "due"
    assert registry.all_triggers() == registry.apps["x"].triggers


def test_non_callable_trigger_is_rejected(tmp_path):
    _write_app(tmp_path / "x", "x", service="TRIGGERS = ['not-callable']\n")

    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)

    assert "TRIGGERS entry 'not-callable' is not callable" in str(excinfo.value.__cause__)


def test_a_plugins_context_hook_is_loaded(tmp_path):
    _write_app(tmp_path / "x", "x", service="async def lists(ctx):\n    return []\nCONTEXT = lists\n")
    _write_app(tmp_path / "y", "y")

    registry = discover_apps(tmp_path)

    assert registry.apps["x"].context is not None and registry.apps["x"].context.__name__ == "lists"
    assert registry.apps["y"].context is None


def test_a_non_callable_context_is_rejected(tmp_path):
    _write_app(tmp_path / "x", "x", service="CONTEXT = 'lists'\n")

    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)

    assert "CONTEXT 'lists' is not callable" in str(excinfo.value.__cause__)


# The checks below are the plugin contract at the loader boundary. Each used to
# be a silent miss (a tool that never reached the model, a tool without its
# plugin's namespace or declared twice within one plugin, a collection beside
# the platform's, a 500 on first insert, a typo'd manifest key loading a
# default) -- invisible until it costs a user's data, which is what makes a
# mechanical gate worth more than a review comment.


def test_an_undecorated_tools_entry_is_rejected(tmp_path):
    src = "async def echo(ctx, text: str):\n    return text\nTOOLS = [echo]\n"
    _write_app(tmp_path / "x", "x", service=src)
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "not decorated with @tool" in str(excinfo.value.__cause__)


def test_a_tool_not_namespaced_under_its_app_fails_at_load(tmp_path):
    # The prefix is what keeps two plugins' tools apart on the wire. Caught when the
    # toolset is built today, which is a user's first chat turn; a plugin that cannot
    # be served correctly should not boot.
    src = "from server.sdk import tool\n@tool('list', 'x')\nasync def echo(ctx):\n    return {}\nTOOLS = [echo]\n"
    _write_app(tmp_path / "notes", "notes", service=src)
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "tool 'list' must be named 'notes.<something>'" in str(excinfo.value.__cause__)


def test_a_tool_declared_twice_fails_at_load(tmp_path):
    src = (
        "from server.sdk import tool\n"
        "@tool('notes.add', 'x')\n"
        "async def add(ctx):\n"
        "    return {}\n"
        "@tool('notes.add', 'y')\n"
        "async def add2(ctx):\n"
        "    return {}\n"
        "TOOLS = [add, add2]\n"
    )
    _write_app(tmp_path / "notes", "notes", service=src)
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "must be unique within the plugin" in str(excinfo.value.__cause__)


def test_a_document_without_user_id_is_rejected(tmp_path):
    src = (
        "from beanie import Document"
        + chr(10)
        + "class Thing(Document):"
        + chr(10)
        + "    label: str"
        + chr(10)
        + "    class Settings:"
        + chr(10)
        + "        name = 'x.things'"
        + chr(10)
        + "DOCUMENTS = [Thing]"
        + chr(10)
    )
    _write_app(tmp_path / "x", "x", service=src)
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "user_id" in str(excinfo.value.__cause__)


@pytest.mark.parametrize("settings", ["", "    class Settings:\n        name = 'things'\n"])
def test_a_collection_must_carry_the_app_prefix(tmp_path, settings):
    # Both the absent Settings (Beanie would use the class name) and a bare name
    # would put a plugin's rows in the platform's own namespace.
    src = (
        "from beanie import Document"
        + chr(10)
        + "class Thing(Document):"
        + chr(10)
        + "    user_id: str"
        + chr(10)
        + settings
        + "DOCUMENTS = [Thing]"
        + chr(10)
    )
    _write_app(tmp_path / "x", "x", service=src)
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "Settings.name = 'x.<collection>'" in str(excinfo.value.__cause__)


def test_an_unknown_manifest_key_is_rejected(tmp_path):
    # `description` is the key 2d removed; a manifest still carrying it used to
    # load fine, which is also how `premuim = true` would have loaded fine.
    _write_app(tmp_path / "x", "x", manifest_extra='description = "stale"' + chr(10))
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "extra_forbidden" in str(excinfo.value.__cause__)


def test_an_app_with_triggers_must_declare_notifications(tmp_path):
    app_dir = tmp_path / "noisy"
    (app_dir / "service").mkdir(parents=True)
    (app_dir / "app.toml").write_text('id = "noisy"\nname = "Noisy"\n', encoding="utf-8")
    (app_dir / "service" / "__init__.py").write_text(
        "async def trig(ctx):\n    return []\n\nTRIGGERS = [trig]\n", encoding="utf-8"
    )

    with pytest.raises(RuntimeError) as raised:
        discover_apps(tmp_path)

    assert "notifications = true" in str(raised.value.__cause__)


def test_manifest_collection_inventory_must_match_plugin_documents(tmp_path):
    src = (
        "from beanie import Document\n"
        "class Thing(Document):\n"
        "    user_id: str\n"
        "    class Settings:\n"
        "        name = 'x.things'\n"
        "DOCUMENTS = [Thing]\n"
    )
    _write_app(tmp_path / "x", "x", service=src, manifest_extra='collections = ["x.typo"]\n')

    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)

    assert "collections must match DOCUMENTS" in str(excinfo.value.__cause__)
