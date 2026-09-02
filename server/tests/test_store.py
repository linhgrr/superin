async def test_catalog_lists_demo(demo_client):
    resp = await demo_client.get("/v1/store/apps")
    assert resp.status_code == 200
    apps = resp.json()
    demo = next(a for a in apps if a["id"] == "demo")
    assert demo == {
        "id": "demo",
        "name": "Demo",
        "description": "Fixture app for loader tests",
        "icon": "🧪",
        "premium": False,
        "installed": False,
    }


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
    other = await demo_client.get(
        "/v1/store/apps", headers={"X-Device-Id": "dev-other"}
    )
    assert next(a for a in other.json() if a["id"] == "demo")["installed"] is False
