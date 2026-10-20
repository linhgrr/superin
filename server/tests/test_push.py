from dataclasses import dataclass
from typing import Any

import pytest

from server.main import create_app
from server.models import Device
from server.push import FcmPush, NoopPush
from server.tests.conftest import make_settings

_URL = "https://fcm.googleapis.com/v1/projects/test-project/messages:send"


@dataclass
class FakeResponse:
    status_code: int
    payload: Any
    text: str = "fake response"

    def json(self):
        return self.payload


class FakeSession:
    def __init__(self, outcomes=None):
        self.outcomes = outcomes or {}
        self.calls = []

    def post(self, url, *, json):
        self.calls.append((url, json))
        token = json["message"]["token"]
        outcome = self.outcomes.get(token, FakeResponse(200, {}))
        if isinstance(outcome, Exception):
            raise outcome
        return outcome


async def test_noop_push_is_an_awaitable_noop():
    result = await NoopPush().send_to_user(
        "user-a",
        "Reminder",
        "Nothing was sent",
        {"kind": "test"},
    )

    assert result is None
    assert await NoopPush().send_data_to_user("user-a", {"type": "todo_due"}) is None


async def test_fcm_push_fans_out_the_expected_v1_messages(core_db):
    await Device(user_id="user-a", fcm_token="token-1").insert()
    await Device(user_id="user-a", fcm_token="token-2").insert()
    await Device(user_id="user-b", fcm_token="other-user-token").insert()
    session = FakeSession()

    await FcmPush("test-project", session).send_to_user(
        "user-a",
        "Todo due",
        "Buy milk",
        {"todo_id": "42"},
    )

    assert len(session.calls) == 2
    assert {url for url, _message in session.calls} == {_URL}
    sent = {payload["message"]["token"]: payload for _url, payload in session.calls}
    assert sent == {
        token: {
            "message": {
                "token": token,
                "notification": {"title": "Todo due", "body": "Buy milk"},
                "data": {"todo_id": "42"},
            }
        }
        for token in ("token-1", "token-2")
    }


async def test_data_push_has_no_notification_block_and_prunes_dead_tokens(core_db):
    await Device(user_id="user-a", fcm_token="dead-token").insert()
    await Device(user_id="user-a", fcm_token="live-token").insert()
    session = FakeSession({"dead-token": FakeResponse(400, {"error": {"status": "UNREGISTERED"}})})

    await FcmPush("test-project", session).send_data_to_user(
        "user-a",
        {"type": "todo_due", "todo_id": "42", "title": "Buy milk"},
    )

    assert len(session.calls) == 2
    assert {url for url, _message in session.calls} == {_URL}
    assert {payload["message"]["token"]: payload["message"] for _url, payload in session.calls} == {
        token: {
            "token": token,
            "data": {"type": "todo_due", "todo_id": "42", "title": "Buy milk"},
        }
        for token in ("dead-token", "live-token")
    }
    assert all("notification" not in payload["message"] for _url, payload in session.calls)
    remaining = await Device.find_one(Device.user_id == "user-a")
    assert remaining is not None
    assert remaining.fcm_token == "live-token"


@pytest.mark.parametrize(
    "dead_response",
    [
        FakeResponse(404, {}),
        FakeResponse(400, {"error": {"status": "NOT_FOUND"}}),
        FakeResponse(
            400,
            {
                "error": {
                    "status": "INVALID_ARGUMENT",
                    "details": [{"errorCode": "UNREGISTERED"}],
                }
            },
        ),
    ],
)
async def test_fcm_push_prunes_only_the_dead_token(core_db, dead_response):
    await Device(user_id="user-a", fcm_token="dead-token").insert()
    await Device(user_id="user-a", fcm_token="live-token").insert()
    session = FakeSession({"dead-token": dead_response})

    await FcmPush("test-project", session).send_to_user("user-a", "Title", "Body")

    assert len(session.calls) == 2
    assert await Device.find(Device.user_id == "user-a").count() == 1
    remaining = await Device.find_one(Device.user_id == "user-a")
    assert remaining is not None
    assert remaining.fcm_token == "live-token"


async def test_one_exception_or_server_error_does_not_stop_or_prune_other_tokens(core_db):
    for token in ("raises", "server-error", "still-sent"):
        await Device(user_id="user-a", fcm_token=token).insert()
    session = FakeSession(
        {
            "raises": RuntimeError("transport failed"),
            "server-error": FakeResponse(500, {"error": {"status": "INTERNAL"}}),
        }
    )

    await FcmPush("test-project", session).send_to_user("user-a", "Title", "Body")

    assert {payload["message"]["token"] for _url, payload in session.calls} == {
        "raises",
        "server-error",
        "still-sent",
    }
    assert await Device.find(Device.user_id == "user-a").count() == 3


async def test_fcm_push_with_no_devices_posts_nothing(core_db):
    session = FakeSession()

    await FcmPush("test-project", session).send_to_user("nobody", "Title", "Body")

    assert session.calls == []


def test_push_is_disabled_by_default():
    app = create_app(settings=make_settings())

    assert isinstance(app.state.push, NoopPush)


def test_push_initialization_failure_falls_back_to_noop(monkeypatch):
    def fail(_path):
        raise ValueError("bad credentials")

    monkeypatch.setattr(FcmPush, "from_service_account_file", fail)

    app = create_app(
        settings=make_settings(
            fcm_enabled=True,
            fcm_credentials_path="unused-test-path.json",
        )
    )

    assert isinstance(app.state.push, NoopPush)


async def test_high_priority_data_push_asks_android_for_high_priority(core_db):
    await Device(user_id="user-a", fcm_token="tok").insert()
    session = FakeSession({})

    await FcmPush("test-project", session).send_data_to_user("user-a", {"type": "reminder"}, high_priority=True)
    await FcmPush("test-project", session).send_data_to_user("user-a", {"type": "todo_due"})

    first, second = (payload["message"] for _url, payload in session.calls)
    assert first["android"] == {"priority": "high"}
    assert "android" not in second


async def test_web_devices_get_webpush_headers_and_android_messages_stay_unchanged(core_db):
    await Device(user_id="user-a", fcm_token="android-token").insert()
    await Device(user_id="user-a", fcm_token="web-token", platform="web").insert()
    session = FakeSession()
    push = FcmPush("test-project", session)

    await push.send_data_to_user("user-a", {"type": "reminder", "text": "Gym"}, high_priority=True)
    await push.send_data_to_user("user-a", {"type": "todo_due", "todo_id": "42"})

    timed = {payload["message"]["token"]: payload["message"] for _url, payload in session.calls[:2]}
    normal = {payload["message"]["token"]: payload["message"] for _url, payload in session.calls[2:]}
    assert timed == {
        "android-token": {
            "token": "android-token",
            "data": {"type": "reminder", "text": "Gym"},
            "android": {"priority": "high"},
        },
        "web-token": {
            "token": "web-token",
            "data": {"type": "reminder", "text": "Gym"},
            "android": {"priority": "high"},
            "webpush": {"headers": {"Urgency": "high", "TTL": "86400"}},
        },
    }
    assert normal == {
        "android-token": {"token": "android-token", "data": {"type": "todo_due", "todo_id": "42"}},
        "web-token": {
            "token": "web-token",
            "data": {"type": "todo_due", "todo_id": "42"},
            "webpush": {"headers": {"Urgency": "normal", "TTL": "86400"}},
        },
    }


async def test_notification_push_to_a_web_device_carries_normal_urgency(core_db):
    await Device(user_id="user-a", fcm_token="android-token").insert()
    await Device(user_id="user-a", fcm_token="web-token", platform="web").insert()
    session = FakeSession()

    await FcmPush("test-project", session).send_to_user("user-a", "Todo due", "Buy milk", {"todo_id": "42"})

    sent = {payload["message"]["token"]: payload["message"] for _url, payload in session.calls}
    assert sent["web-token"]["webpush"] == {"headers": {"Urgency": "normal", "TTL": "86400"}}
    assert "webpush" not in sent["android-token"]
