import asyncio
import json

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.exceptions import UserError
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart
from pydantic_ai.models import infer_model
from pydantic_ai.models.function import FunctionModel

from server.agent.registry import wire_name
from server.config import Settings
from server.main import create_app
from server.models import UserApp
from server.tests.conftest import FIXTURE_APPS, JWT_SECRET, TEST_DB, auth_headers, make_settings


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
    # No test may reach a real provider (spec section 7). Tests set state
    # directly on the app after create_app(); production leaves this to
    # create_app's own eager resolution (R-T7b) -- there is no test-only
    # attribute name for the endpoint to branch on.
    app.state.model = FunctionModel(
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
    app.state.model = FunctionModel(record)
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


# --- Fix round 1 (task-7-fix-1.md) -----------------------------------------


async def test_no_model_configured_refuses_before_any_quota_is_burned(clean_db):
    # F2 / R-T7b: an unconfigured (or misconfigured) provider must refuse
    # with a pre-stream 503 -- not raise inside run_turn after the 200 is
    # already committed -- and the `require_model` dependency must be
    # ordered before `chat_quota` so the refusal doesn't burn a unit either.
    app = _app(quota_free_monthly=1)
    app.state.model = None  # what create_app leaves it as when infer_model fails
    async for c in _client(app):
        headers = auth_headers("d1")
        refused = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
        # If the refusal had wrongly burned the single unit, this real turn
        # (limit=1) would 429 instead of succeeding.
        app.state.model = FunctionModel(
            lambda messages, info: ModelResponse(parts=[TextPart("ok")])
        )
        ok = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
    assert refused.status_code == 503
    assert refused.json()["error"]["code"] == "service_unavailable"
    assert ok.status_code == 200


async def test_conftest_llm_model_can_never_resolve_a_real_provider():
    # R-T7e safety requirement: once a real provider key exists in .env
    # (load_dotenv()), create_app's eager model resolution would succeed for
    # the real default model string -- any test that forgot to override
    # app.state.model would then be one un-mocked turn away from a live
    # network call. conftest.make_settings() pins an unrecognized provider
    # prefix specifically so this can never happen, independent of whatever
    # keys happen to be in the environment the tests run in.
    with pytest.raises(UserError, match="Unknown model"):
        infer_model(make_settings().llm_model)


async def test_a_client_disconnect_stops_the_model_promptly(clean_db):
    # F2 / R-T7d, verified rather than assumed: sse-starlette *cancels* the
    # task driving the response body on client disconnect, it does not
    # aclose() it -- so without an explicit aclosing() around run_turn's
    # iteration, the background producer task inside loop.py's _stream can
    # keep calling the model long after the client is gone (measured in
    # review as 21 further rounds). httpx's ASGITransport can't reproduce a
    # real disconnect (it awaits the whole app call to completion before
    # returning anything to the client), so this drives the ASGI app
    # directly with a hand-built receive()/send(), the same way a real
    # server delivers `http.disconnect`.
    calls = {"n": 0}

    async def respond(messages, info):
        calls["n"] += 1
        await asyncio.sleep(0.05)  # gives the test a window to disconnect
        return ModelResponse(parts=[ToolCallPart(wire_name("demo.echo"), {"text": "x"})])

    app = _app(agent_max_rounds=50)
    app.state.model = FunctionModel(respond)

    async with LifespanManager(app) as manager:
        await UserApp(user_id="d1", app_id="demo").insert()

        body = json.dumps({"message": "hi"}).encode()
        token = auth_headers("d1")["Authorization"].encode()
        scope = {
            "type": "http",
            "asgi": {"version": "3.0"},
            "http_version": "1.1",
            "method": "POST",
            "path": "/v1/chat",
            "raw_path": b"/v1/chat",
            "query_string": b"",
            "headers": [
                (b"content-type", b"application/json"),
                (b"authorization", token),
                (b"content-length", str(len(body)).encode()),
            ],
            "server": ("test", 80),
            "client": ("test", 123),
            "root_path": "",
        }

        recv_queue: asyncio.Queue = asyncio.Queue()
        await recv_queue.put({"type": "http.request", "body": body, "more_body": False})
        got_first_chunk = asyncio.Event()

        async def receive():
            return await recv_queue.get()

        async def send(message):
            if message["type"] == "http.response.body" and message.get("body"):
                got_first_chunk.set()

        task = asyncio.create_task(manager.app(scope, receive, send))
        try:
            await asyncio.wait_for(got_first_chunk.wait(), timeout=5)
            calls_at_disconnect = calls["n"]

            # This is exactly what a real ASGI server delivers on a genuine
            # TCP disconnect (see EventSourceResponse._listen_for_disconnect).
            await recv_queue.put({"type": "http.disconnect"})
            await asyncio.wait_for(task, timeout=5)
        finally:
            if not task.done():
                task.cancel()

    # Measured (see report): 1 -> 1 both with and without the `aclosing`
    # wrap in this specific reproduction -- sse-starlette's actual disconnect
    # path (task-group cancellation, not generator .aclose()) already
    # propagates CancelledError to the innermost await inside `_stream`'s
    # `queue.get()`, which its own `finally` handles regardless of this
    # wrapper. Kept anyway (R-T7d ruling; matches loop.py's own defensive
    # pattern) as a guard against the *other* abandonment path this test does
    # not exercise: the generator being dropped and left to a GC/asyncgen
    # finalizer instead of being cancelled or closed explicitly.
    assert calls["n"] <= calls_at_disconnect + 1
