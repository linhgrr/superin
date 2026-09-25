"""The kill switch, which a superapp needs and this one did not have.

A mini-app's code ships inside the APK, so a plugin that turns out to be broken
cannot be withdrawn by releasing a new client — users update when they feel like
it. `SUPERIN_DISABLED_APPS` is the server-side answer, and these tests pin the
four things it has to take away at once plus the one failure mode that made it
worth putting in the loader rather than after it.
"""

import pytest
from beanie import PydanticObjectId
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.loader import discover_apps
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings
from server.tests.lifespan import LifespanManager


def _settings(disabled: list[str]) -> Settings:
    # Copied from make_settings rather than built fresh, so the JWT secret stays
    # the one auth_headers signs with -- otherwise every request in here answers
    # 401 and the assertions below fail for the wrong reason.
    return make_settings().model_copy(update={"disabled_apps": disabled})


def test_a_disabled_app_is_never_loaded():
    registry = discover_apps(FIXTURE_APPS, ["demo"])
    assert "demo" not in registry.apps
    # The others still load: the switch is per app, not a global off.
    assert "minimal" in registry.apps
    assert registry.all_tools() == []


async def test_a_disabled_app_leaves_the_store_the_agent_and_its_own_routes(clean_db):
    app = create_app(settings=_settings(["demo"]), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            headers = auth_headers("u-kill")

            # Gone from the catalogue, so also gone from the Apps tab, which the
            # client builds by filtering the same list on `installed`.
            catalogue = (await c.get("/v1/store/apps", headers=headers)).json()
            assert [a["id"] for a in catalogue] == ["minimal"]

            # Install refuses: there is no such app as far as the server knows.
            install = await c.post("/v1/store/apps/demo/install", headers=headers)
            assert install.status_code == 404
            assert install.json()["error"]["code"] == "unknown_app"

            # Its routes do not exist, and still answer in the envelope.
            route = await c.get("/v1/apps/demo/echo", headers=headers)
            assert route.status_code == 404
            assert route.json()["error"]["code"] == "not_found"

    # And its tools cannot reach the agent, because they were never registered.
    assert app.state.registry.all_tools() == []


async def test_disabling_survives_a_user_who_already_installed_the_app(clean_db):
    # The case the switch exists for: the app is already installed by real users
    # when it is switched off. Their install row stays (uninstalling everyone
    # would be a destructive answer to a temporary problem) but buys nothing.
    enabled = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(enabled) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            headers = auth_headers("u-had-it")
            assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
            assert (await c.get("/v1/apps/demo/echo", headers=headers)).status_code == 200

    disabled = create_app(settings=_settings(["demo"]), apps_dir=FIXTURE_APPS)
    async with LifespanManager(disabled) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            headers = auth_headers("u-had-it")
            assert (await c.get("/v1/apps/demo/echo", headers=headers)).status_code == 404
            catalogue = (await c.get("/v1/store/apps", headers=headers)).json()
            assert "demo" not in [a["id"] for a in catalogue]


async def test_account_deletion_reaches_a_disabled_plugins_declared_collections(clean_db):
    user_id = str(PydanticObjectId())
    app = create_app(settings=_settings(["demo"]), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        collection = app.state.mongo_client[app.state.settings.mongo_db]["demo.things"]
        await collection.insert_one({"user_id": user_id, "label": "private"})
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            response = await c.delete("/v1/account", headers=auth_headers(user_id))

        assert response.status_code == 204
        assert await collection.count_documents({"user_id": user_id}) == 0


def test_a_plugin_that_cannot_even_be_imported_can_still_be_disabled(tmp_path):
    # Why the filter is inside discover_apps rather than applied to its result:
    # this is the plugin an operator most needs to switch off, and filtering
    # afterwards would already have crashed on the import.
    app_dir = tmp_path / "broken"
    (app_dir / "service").mkdir(parents=True)
    (app_dir / "app.toml").write_text('id = "broken"' + chr(10) + 'name = "Broken"' + chr(10))
    (app_dir / "service" / "__init__.py").write_text('raise RuntimeError("boom")' + chr(10))

    with pytest.raises(RuntimeError, match="failed to load app"):
        discover_apps(tmp_path)

    assert discover_apps(tmp_path, ["broken"]).apps == {}


def test_disabling_an_id_that_matches_nothing_is_not_an_error():
    # A typo'd kill switch must not stop a server booting -- but it also must not
    # read as "the app is switched off" when nothing was. Warned, not raised
    # (same trade as unknown_dotenv_keys).
    registry = discover_apps(FIXTURE_APPS, ["nope"])
    assert set(registry.apps) == {"demo", "minimal"}
