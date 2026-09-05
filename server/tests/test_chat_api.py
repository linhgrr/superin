import json

from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart
from pydantic_ai.models.function import FunctionModel

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, JWT_SECRET, TEST_DB, auth_headers


def _sse_events(body: str) -> list[dict]:
    return [
        json.loads(line[len("data: "):])
        for line in body.splitlines()
        if line.startswith("data: ")
    ]


async def _client(app):
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


def _app(**overrides):
    app = create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET, **overrides),
        apps_dir=FIXTURE_APPS,
    )
    # No test may reach a real provider (spec section 7).
    app.state.test_model = FunctionModel(
        lambda messages, info: ModelResponse(parts=[TextPart("Xin chào")])
    )
    return app


async def test_a_chat_turn_streams_sse(clean_db):
    async for c in _client(_app()):
        resp = await c.post(
            "/v1/chat",
            json={"message": "hi"},
            headers=auth_headers("d1"),
        )
    assert resp.status_code == 200
    assert resp.headers["content-type"].startswith("text/event-stream")
    events = _sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"


async def test_a_missing_token_is_refused_before_any_stream(clean_db):
    async for c in _client(_app()):
        resp = await c.post("/v1/chat", json={"message": "hi"})
    assert resp.status_code == 401
    assert resp.json()["error"]["code"] == "missing_token"


async def test_exceeding_quota_is_a_429_envelope_not_a_stream(clean_db):
    async for c in _client(_app(quota_free_monthly=1)):
        first = await c.post("/v1/chat", json={"message": "a"}, headers=auth_headers("d1"))
        second = await c.post("/v1/chat", json={"message": "b"}, headers=auth_headers("d1"))
    assert first.status_code == 200
    assert second.status_code == 429
    assert second.json()["error"]["code"] == "quota_exceeded"
    assert second.json()["error"]["params"]["limit"] == 1


async def test_a_blank_message_is_a_validation_error(clean_db):
    async for c in _client(_app()):
        resp = await c.post("/v1/chat", json={"message": "  "}, headers=auth_headers("d1"))
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"


async def test_a_422_body_does_not_consume_a_quota_unit(clean_db):
    # Carried finding from Task 6's review: the quota dependency used to
    # resolve before the body was validated, so a request that never should
    # have counted still burned a unit. With limit=1, a blank-message 422
    # (repeated) must not touch the counter — the first *valid* message still
    # succeeds, and only the second valid message is the one that trips the
    # limit.
    async for c in _client(_app(quota_free_monthly=1)):
        headers = auth_headers("d1")
        for _ in range(3):
            bad = await c.post("/v1/chat", json={"message": "  "}, headers=headers)
            assert bad.status_code == 422
        first_valid = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
        second_valid = await c.post("/v1/chat", json={"message": "again"}, headers=headers)
    assert first_valid.status_code == 200
    assert second_valid.status_code == 429
    assert second_valid.json()["error"]["code"] == "quota_exceeded"


async def test_only_installed_apps_tools_are_offered(clean_db):
    # Spec section 4 step 2 and section 5: an uninstalled app's tools must
    # not be reachable from chat. This is an entitlement boundary, not a
    # convenience.
    seen = {}

    def record(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.test_model = FunctionModel(record)
    async for c in _client(app):
        await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("d1"))
    assert seen["tools"] == []  # nothing installed for this device yet


async def test_conversations_are_listed_newest_first_and_paginated(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        await c.post("/v1/chat", json={"message": "one"}, headers=headers)
        await c.post("/v1/chat", json={"message": "two"}, headers=headers)
        page = (await c.get("/v1/conversations", params={"limit": 1}, headers=headers)).json()
    assert len(page["items"]) == 1
    assert page["next_cursor"] is not None


async def test_another_users_conversation_messages_are_not_readable(clean_db):
    async for c in _client(_app()):
        mine = await c.post("/v1/chat", json={"message": "x"}, headers=auth_headers("d1"))
        conversation_id = _sse_events(mine.text)[-1]["conversation_id"]
        resp = await c.get(
            f"/v1/conversations/{conversation_id}/messages",
            headers=auth_headers("d2"),
        )
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "conversation_not_found"


async def test_messages_are_returned_without_internal_fields(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        mine = await c.post("/v1/chat", json={"message": "x"}, headers=headers)
        conversation_id = _sse_events(mine.text)[-1]["conversation_id"]
        resp = await c.get(
            f"/v1/conversations/{conversation_id}/messages", headers=headers
        )
    assert resp.status_code == 200
    messages = resp.json()
    assert [m["role"] for m in messages] == ["user", "assistant"]
    assert all("user_id" not in m for m in messages)
