import pytest

from server.models import Device
from server.tests.conftest import auth_headers


async def test_registering_the_same_token_twice_is_idempotent(client):
    payload = {"fcm_token": "token-one", "platform": "android"}

    first = await client.post("/v1/devices", json=payload, headers=auth_headers("user-a"))
    second = await client.post("/v1/devices", json=payload, headers=auth_headers("user-a"))

    assert (first.status_code, second.status_code) == (204, 204)
    assert await Device.find(Device.fcm_token == "token-one").count() == 1
    device = await Device.find_one(Device.fcm_token == "token-one")
    assert device is not None
    assert (device.user_id, device.platform) == ("user-a", "android")


async def test_registering_an_existing_token_reassigns_it_to_the_new_user(client):
    payload = {"fcm_token": "shared-install-token"}
    assert (await client.post("/v1/devices", json=payload, headers=auth_headers("user-a"))).status_code == 204

    reassigned = await client.post(
        "/v1/devices",
        json={"fcm_token": "shared-install-token", "platform": "android"},
        headers=auth_headers("user-b"),
    )

    assert reassigned.status_code == 204
    assert await Device.find(Device.fcm_token == "shared-install-token").count() == 1
    device = await Device.find_one(Device.fcm_token == "shared-install-token")
    assert device is not None
    assert device.user_id == "user-b"


async def test_unregister_is_idempotent_and_cannot_delete_another_users_token(client):
    mine = {"fcm_token": "mine"}
    theirs = {"fcm_token": "theirs"}
    assert (await client.post("/v1/devices", json=mine, headers=auth_headers("user-a"))).status_code == 204
    assert (await client.post("/v1/devices", json=theirs, headers=auth_headers("user-b"))).status_code == 204

    unowned = await client.post(
        "/v1/devices/unregister",
        json=theirs,
        headers=auth_headers("user-a"),
    )
    deleted = await client.post(
        "/v1/devices/unregister",
        json=mine,
        headers=auth_headers("user-a"),
    )
    missing = await client.post(
        "/v1/devices/unregister",
        json={"fcm_token": "missing"},
        headers=auth_headers("user-a"),
    )

    assert (unowned.status_code, deleted.status_code, missing.status_code) == (204, 204, 204)
    assert await Device.find(Device.fcm_token == "mine").count() == 0
    other = await Device.find_one(Device.fcm_token == "theirs")
    assert other is not None
    assert other.user_id == "user-b"


@pytest.mark.parametrize(
    ("path", "payload"),
    [
        ("/v1/devices", {"fcm_token": "token"}),
        ("/v1/devices/unregister", {"fcm_token": "token"}),
    ],
)
async def test_device_routes_require_auth(client, path, payload):
    missing = await client.post(path, json=payload)
    invalid = await client.post(path, json=payload, headers={"Authorization": "Bearer invalid"})

    assert (missing.status_code, invalid.status_code) == (401, 401)
    assert await Device.find_all().count() == 0


async def test_register_stores_locale_and_timezone(client):
    r = await client.post(
        "/v1/devices",
        json={"fcm_token": "tok-1", "locale": "vi-VN", "timezone": "Asia/Ho_Chi_Minh"},
        headers=auth_headers("u1"),
    )
    assert r.status_code == 204
    device = await Device.find_one(Device.fcm_token == "tok-1")
    assert device.locale == "vi-VN"
    assert device.timezone == "Asia/Ho_Chi_Minh"


async def test_register_drops_an_unknown_timezone_to_none(client):
    r = await client.post(
        "/v1/devices",
        json={"fcm_token": "tok-2", "timezone": "Mars/Phobos"},
        headers=auth_headers("u1"),
    )
    assert r.status_code == 204
    device = await Device.find_one(Device.fcm_token == "tok-2")
    assert device.timezone is None


async def test_a_web_client_registers_its_token_as_web(client):
    payload = {"fcm_token": "web-token", "platform": "web", "locale": "vi-VN", "timezone": "Asia/Ho_Chi_Minh"}

    response = await client.post("/v1/devices", json=payload, headers=auth_headers("user-a"))

    assert response.status_code == 204
    device = await Device.find_one(Device.fcm_token == "web-token")
    assert device is not None
    assert (device.user_id, device.platform, device.locale, device.timezone) == (
        "user-a",
        "web",
        "vi-VN",
        "Asia/Ho_Chi_Minh",
    )
