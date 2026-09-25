from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.models import NotificationPref, UserApp
from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings
from server.tests.lifespan import LifespanManager


async def test_get_prefs_returns_only_installed_notifying_apps_and_honors_overrides(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        # `minimal` has no `notifications = true`, so it is installed but must not
        # appear even though it is installed too -- this makes the two sides of the
        # intersection (notifying manifest vs. installed) observable independently.
        await UserApp(user_id="u1", app_id="demo").insert()
        await UserApp(user_id="u1", app_id="minimal").insert()
        await NotificationPref(user_id="u1", app_id="demo", enabled=False).insert()
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers("u1"),
        ) as client:
            response = await client.get("/v1/notifications/prefs")

    assert response.status_code == 200
    assert response.json() == {"prefs": [{"app_id": "demo", "enabled": False}]}


async def test_get_prefs_defaults_to_enabled_when_no_override_exists(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        await UserApp(user_id="u1", app_id="demo").insert()
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers("u1"),
        ) as client:
            response = await client.get("/v1/notifications/prefs")

    assert response.status_code == 200
    assert response.json() == {"prefs": [{"app_id": "demo", "enabled": True}]}


async def test_put_creates_then_updates_a_notification_preference(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers("u1"),
        ) as client:
            created = await client.put("/v1/notifications/prefs/demo", json={"enabled": False})
            pref = await NotificationPref.find_one(
                NotificationPref.user_id == "u1",
                NotificationPref.app_id == "demo",
            )
            updated = await client.put("/v1/notifications/prefs/demo", json={"enabled": True})
            saved = await NotificationPref.find_one(
                NotificationPref.user_id == "u1",
                NotificationPref.app_id == "demo",
            )

    assert created.status_code == 204
    assert pref is not None and pref.enabled is False
    assert updated.status_code == 204
    assert saved is not None and saved.enabled is True


async def test_put_rejects_unknown_and_non_notifying_apps(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers("u1"),
        ) as client:
            unknown = await client.put("/v1/notifications/prefs/unknown", json={"enabled": False})
            non_notifying = await client.put("/v1/notifications/prefs/minimal", json={"enabled": False})

    assert unknown.status_code == 404
    assert unknown.json()["error"]["code"] == "unknown_app"
    assert non_notifying.status_code == 404
    assert non_notifying.json()["error"]["code"] == "unknown_app"


async def test_notification_preferences_require_authentication(client):
    get_response = await client.get("/v1/notifications/prefs")
    put_response = await client.put("/v1/notifications/prefs/demo", json={"enabled": False})

    assert get_response.status_code == 401
    assert put_response.status_code == 401
