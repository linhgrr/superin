import asyncio
import json
from types import SimpleNamespace

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.exceptions import UserError
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart
from pydantic_ai.models import infer_model
from pydantic_ai.models.function import FunctionModel

from server.agent.api import chat
from server.agent.protocol import ChatRequest
from server.agent.registry import wire_name
from server.main import create_app
from server.models import UserApp
from server.sdk import AppContext
from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings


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
    # Routed through make_settings() (fix round 2, C2/N3), not a bare
    # Settings(...): that pins llm_model to a provider name that can never
    # resolve (see test_conftest_llm_model_can_never_resolve_a_real_provider)
    # -- these chat tests are exactly the ones that would make a live call if
    # a real provider key were ever present and this were forgotten.
    app = create_app(
        settings=make_settings().model_copy(update=overrides),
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
    # F2 / R-T7d, fix round 2 -- see task-7-review-fix-1.md. sse-starlette
    # signals a disconnect by CANCELLING the task driving the response, not
    # by closing the generator. Whether that reaches loop.py's `_stream`
    # cleanup depends on exactly where the task is suspended when the cancel
    # lands: inside `body_iterator.__anext__()` is safe (the generator frames
    # are on that task's own call stack); inside sse-starlette's own `await
    # send(...)` for an already-buffered event is NOT (both `stream()` and
    # `run_turn`'s generator are parked at their `yield`s, off the stack, and
    # nothing runs their `finally`). Round 1's version of this test
    # disconnected only from the always-safe window and asserted the instant
    # the ASGI app call returned -- before the *detached* producer task
    # inside `_stream` (a plain `asyncio.create_task`, deliberately outliving
    # the app task so a slow tool doesn't hang the response) had any chance
    # to leak, so it could not fail either way.
    #
    # This version calls `chat(...)` directly and drives the returned
    # EventSourceResponse itself, so the disconnect can be forced
    # DETERMINISTICALLY: `send()` parks on an `asyncio.Event` that is never
    # set, guaranteeing whatever cancellation eventually arrives lands
    # *inside* `send()` -- the unsafe, off-stack window -- rather than racing
    # for it. The call count is only read after a real wall-clock window,
    # since the producer is detached.
    #
    # The bypass is a deliberate trade, not a limitation of the full app: a
    # full-app version of this test IS possible (the reviewer ran one, 0
    # leaked rounds at this commit against 22 at the previous one) but it is
    # a race, hitting the unsafe window only by timing. This one is the
    # stronger guard. Its blind spot is what the bypass costs: no routing, no
    # DI, `_model_ok` passed explicitly, so it can never catch a
    # `require_model` regression -- that is covered by
    # test_no_model_configured_refuses_before_any_quota_is_burned instead.
    calls = {"n": 0}

    async def respond(messages, info):
        calls["n"] += 1
        return ModelResponse(parts=[ToolCallPart(wire_name("demo.echo"), {"text": "x"})])

    app = _app(agent_max_rounds=50)
    app.state.model = FunctionModel(respond)

    async with LifespanManager(app):
        await UserApp(user_id="d1", app_id="demo").insert()

        response = await chat(
            body=ChatRequest(message="hi"),
            request=SimpleNamespace(app=app),
            _model_ok=None,
            ctx=AppContext(user_id="d1"),
        )

        recv_queue: asyncio.Queue = asyncio.Queue()
        disconnected = {"sent": False}
        # Never set. Parking send() on this deterministically reproduces
        # "cancellation lands in send()" instead of racing for it: once
        # send() suspends here, `stream()`/`events`/`_stream()` have already
        # returned control up to sse-starlette and are parked at their own
        # `yield`s -- off this task's call stack -- so whatever cancellation
        # eventually arrives is guaranteed to land right here, not inside one
        # of those generators' `__anext__()`.
        stay_parked = asyncio.Event()

        async def receive():
            return await recv_queue.get()

        async def send(message):
            if (
                not disconnected["sent"]
                and message["type"] == "http.response.body"
                and message.get("body")
            ):
                disconnected["sent"] = True
                # Exactly what a real ASGI server delivers on a genuine TCP
                # disconnect (see EventSourceResponse._listen_for_disconnect).
                await recv_queue.put({"type": "http.disconnect"})
                # Suspending here (rather than returning) gives the event
                # loop room to run _listen_for_disconnect's task, which
                # processes the queued disconnect and cancels the whole
                # task group -- landing that cancellation right here.
                await stay_parked.wait()

        task = asyncio.create_task(response({"type": "http"}, receive, send))
        try:
            await asyncio.wait_for(task, timeout=5)
            calls_at_disconnect = calls["n"]
            # The producer is detached from the ASGI app task on purpose
            # (see docstring); give a leaking one real wall-clock time to
            # keep going before reading the final count.
            await asyncio.sleep(1.0)
        finally:
            if not task.done():
                task.cancel()

    assert calls["n"] <= calls_at_disconnect + 1
