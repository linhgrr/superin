from server.models import UserApp
from server.store import add_install
from server.tests.conftest import auth_headers


async def test_catalog_lists_demo(demo_client):
    resp = await demo_client.get("/v1/store/apps")
    assert resp.status_code == 200
    apps = resp.json()
    demo = next(a for a in apps if a["id"] == "demo")
    assert demo == {
        "id": "demo",
        "name": "Demo",
        "icon": "🧪",
        "premium": False,
        "installed": False,
        "notifications": True,
        "entitled": False,
    }


async def test_catalog_reports_whether_an_app_posts_notifications(demo_client):
    apps = {a["id"]: a for a in (await demo_client.get("/v1/store/apps")).json()}
    assert apps["demo"]["notifications"] is True
    assert apps["minimal"]["notifications"] is False


async def test_install_flow(demo_client):
    resp = await demo_client.post("/v1/store/apps/demo/install")
    assert resp.status_code == 204

    apps = (await demo_client.get("/v1/store/apps")).json()
    assert next(a for a in apps if a["id"] == "demo")["installed"] is True

    # now the plugin route unlocks
    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 200

    # installing a second time is idempotent
    assert (await demo_client.post("/v1/store/apps/demo/install")).status_code == 204

    # uninstall
    assert (await demo_client.delete("/v1/store/apps/demo/install")).status_code == 204
    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 403


async def test_install_unknown_app_is_404(demo_client):
    resp = await demo_client.post("/v1/store/apps/nope/install")
    assert resp.status_code == 404


async def test_install_scoped_per_user(demo_client):
    await demo_client.post("/v1/store/apps/demo/install")
    other = await demo_client.get("/v1/store/apps", headers=auth_headers(user_id="dev-other"))
    assert next(a for a in other.json() if a["id"] == "demo")["installed"] is False


async def test_uninstall_cannot_remove_another_users_install(demo_client):
    # device A (demo_client's default identity: user_id "dev-loader") installs demo.
    assert (await demo_client.post("/v1/store/apps/demo/install")).status_code == 204

    # device B tries to delete A's install row. This is expected to
    # succeed (204) for B — uninstall is idempotent, and B has nothing
    # installed either way — but it must not touch A's row.
    resp = await demo_client.delete("/v1/store/apps/demo/install", headers=auth_headers(user_id="dev-other"))
    assert resp.status_code == 204

    # A is still installed, checked two ways.
    apps = (await demo_client.get("/v1/store/apps")).json()
    assert next(a for a in apps if a["id"] == "demo")["installed"] is True

    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 200


async def test_uninstall_is_idempotent(demo_client):
    # never installed at all
    resp = await demo_client.delete("/v1/store/apps/demo/install")
    assert resp.status_code == 204

    # install, then uninstall twice in a row
    await demo_client.post("/v1/store/apps/demo/install")
    assert (await demo_client.delete("/v1/store/apps/demo/install")).status_code == 204
    assert (await demo_client.delete("/v1/store/apps/demo/install")).status_code == 204


async def test_add_install_is_idempotent_and_says_whether_it_wrote(core_db):
    assert await add_install("u-idem", "todo") is True
    assert await add_install("u-idem", "todo") is False
    assert await UserApp.find(UserApp.user_id == "u-idem").count() == 1
