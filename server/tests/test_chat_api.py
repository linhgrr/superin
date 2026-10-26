import asyncio
from datetime import UTC, datetime, timedelta
from types import SimpleNamespace

import pytest
from beanie import PydanticObjectId
from httpx import ASGITransport, AsyncClient
from pydantic_ai.exceptions import UserError
from pydantic_ai.messages import ModelResponse, SystemPromptPart, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models import infer_model
from pydantic_ai.models.function import FunctionModel

from server.agent.api import chat, drain_chat_turns
from server.agent.models import AgentAction, ChatAsk, ChatAskOption, Conversation, Message, Report
from server.agent.protocol import ChatRequest
from server.agent.registry import wire_name
from server.auth.quota import ai_quota_usage
from server.main import create_app
from server.models import PREMIUM_GRACE, Entitlement, UserApp
from server.sdk import AppContext, utc_now
from server.tests.conftest import (
    FIXTURE_APPS,
    auth_headers,
    capture_system_prompt,
    make_settings,
    sse_events,
)
from server.tests.lifespan import LifespanManager


async def _client(app):
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


def _app(**overrides):
    # Routed through make_settings(), not a bare Settings(...): that pins
    # llm_model to a provider name that can never
    # resolve (see test_conftest_llm_model_can_never_resolve_a_real_provider)
    # -- these chat tests are exactly the ones that would make a live call if
    # a real provider key were ever present and this were forgotten.
    app = create_app(
        settings=make_settings().model_copy(update=overrides),
        apps_dir=FIXTURE_APPS,
    )
    # No test may reach a real provider. Tests set state directly on the app
    # after create_app(); production leaves this to create_app's own eager
    # resolution -- the endpoint has no test-only attribute to branch on.
    app.state.model = FunctionModel(lambda messages, info: ModelResponse(parts=[TextPart("Xin chào")]))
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
    events = sse_events(resp.text)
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
    # When the messages come back reaches the client, as an ISO-8601 instant.
    assert datetime.fromisoformat(second.json()["error"]["params"]["resets_at"]) > datetime.now(UTC)


async def test_a_blank_message_is_a_validation_error(clean_db):
    async for c in _client(_app()):
        resp = await c.post("/v1/chat", json={"message": "  "}, headers=auth_headers("d1"))
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"


async def test_a_422_body_does_not_consume_a_quota_unit(clean_db):
    # The quota dependency must not resolve before the body is validated, or
    # a request that never should have counted burns a unit anyway. With
    # limit=1, a blank-message 422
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
    # An uninstalled app's tools must not be reachable from chat. This is an
    # entitlement boundary, not a convenience.
    seen = {}

    def record(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.model = FunctionModel(record)
    async for c in _client(app):
        await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("d1"))
    # Nothing installed for this device yet: only the platform's own tools, which can name
    # nothing but an app that is not live; the apps' own tools stay hidden until an install.
    assert sorted(seen["tools"]) == ["apps__install", "apps__suggest"]


async def test_with_every_app_installed_nothing_is_suggested(clean_db):
    seen = {}

    def record(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        seen["prompt"] = messages[0].parts[0].content
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.model = FunctionModel(record)
    async for c in _client(app):
        headers = auth_headers("d-all")
        for app_id in app.state.registry.apps:
            assert (await c.post(f"/v1/store/apps/{app_id}/install", headers=headers)).status_code == 204
        await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
    assert "apps__suggest" not in seen["tools"]
    assert "Apps the user can add" not in seen["prompt"]


async def test_a_free_app_is_added_and_used_in_the_same_turn(clean_db):
    seen: list[list[str]] = []

    def respond(messages, info):
        seen.append([t.name for t in info.function_tools])
        if len(seen) == 1:
            return ModelResponse(parts=[ToolCallPart("apps__install", {"app_id": "demo"})])
        if len(seen) == 2:
            return ModelResponse(parts=[ToolCallPart("demo__echo", {"text": "hi"})])
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        resp = await c.post("/v1/chat", json={"message": "add demo"}, headers=auth_headers("u-add"))
        installs = await UserApp.find(UserApp.user_id == "u-add", UserApp.app_id == "demo").count()
    events = sse_events(resp.text)
    assert "demo__echo" not in seen[0] and "demo__echo" in seen[1]
    assert [e["app_id"] for e in events if e["type"] == "app_installed"] == ["demo"]
    assert installs == 1


async def test_a_free_user_is_told_the_plan_and_never_sees_a_premium_apps_tools(clean_db):
    seen: dict = {}

    def respond(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        seen["prompt"] = "\n".join(p.content for p in messages[0].parts if isinstance(p, SystemPromptPart))
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.registry.apps["demo"].manifest.premium = True
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("u-free"))
    assert "The user is on the free plan" in seen["prompt"]
    assert "- demo (Premium):" in seen["prompt"]
    assert sorted(seen["tools"]) == ["apps__install", "apps__suggest"]


async def test_a_premium_apps_tools_do_not_exist_for_a_free_user(clean_db):
    # Hidden is enforced too (a hidden tool the model names gets a retry prompt and never runs), but a premium
    # app's tools must not even be registered for a free user.
    calls: list = []

    def respond(messages, info):
        calls.append(messages)
        if len(calls) == 1:
            return ModelResponse(parts=[ToolCallPart("demo__echo", {"text": "hi"})])
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.registry.apps["demo"].manifest.premium = True
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("u-free2"))
        actions = await AgentAction.find(AgentAction.user_id == "u-free2").count()
    retry = calls[1][-1].parts[0]
    assert type(retry).__name__ == "RetryPromptPart" and "demo__echo" in str(retry.content)
    assert actions == 0


async def test_a_lapsed_premium_install_is_offered_as_an_upgrade(clean_db):
    seen: dict = {}
    app = _app()
    app.state.registry.apps["demo"].manifest.premium = True
    async for c in _client(app):
        headers = auth_headers("u-lapsed")
        await Entitlement(user_id="u-lapsed", premium_until=utc_now() + timedelta(days=1)).insert()
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
        # Past the renewal grace, with no purchase token to re-verify against: the plan is over.
        await Entitlement.find(Entitlement.user_id == "u-lapsed").update(
            {"$set": {"premium_until": utc_now() - PREMIUM_GRACE - timedelta(days=1)}}
        )
        app.state.model = capture_system_prompt(seen)
        await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
    assert "- demo (Premium, already installed; Premium lapsed):" in seen["prompt"]


async def test_uninstalling_mid_conversation_takes_effect_on_the_next_turn(clean_db):
    """An uninstall lands on the very next message, in the same conversation.

    Both halves have to go, and for different reasons: the tools, because the app's
    data stops being reachable the moment the install row does, and the name, because
    an assistant still told it has Todo will keep offering to add tasks and then fail.

    The sibling test above covers the app that was never installed. This one covers
    the transition, which is the case a per-conversation cache would break while
    leaving that one green -- and "one registry read per conversation instead of per
    turn" is exactly the optimisation someone will reach for.
    """
    seen: dict[str, object] = {}

    def record(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        seen["prompt"] = "\n".join(p.content for p in messages[0].parts if isinstance(p, SystemPromptPart))
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.model = FunctionModel(record)
    async for c in _client(app):
        headers = auth_headers("u-uninstall")
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204

        first = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
        assert first.status_code == 200
        conversation_id = sse_events(first.text)[-1]["conversation_id"]
        # The precondition, asserted rather than assumed: without it the assertions
        # after the uninstall would pass on an app that was never there.
        assert "demo__echo" in seen["tools"]
        assert "Demo" in seen["prompt"]

        assert (await c.delete("/v1/store/apps/demo/install", headers=headers)).status_code == 204

        # Same conversation, so the history of the turns that DID have the app is still
        # in the prompt. That history must not put the app back into either list.
        second = await c.post(
            "/v1/chat",
            json={"message": "again", "conversation_id": conversation_id},
            headers=headers,
        )
        assert second.status_code == 200

    # Uninstalled, demo is merely addable again: only the platform tools remain,
    # and it is named under the addable section, never as installed.
    assert sorted(seen["tools"]) == ["apps__install", "apps__suggest"]
    installed_line = seen["prompt"].partition("Mini-apps installed:")[2].partition("\n")[0]
    assert installed_line.strip(), "the installed line is missing, so the next assert would pass vacuously"
    assert "Demo" not in installed_line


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
        conversation_id = sse_events(mine.text)[-1]["conversation_id"]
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
        conversation_id = sse_events(mine.text)[-1]["conversation_id"]
        resp = await c.get(f"/v1/conversations/{conversation_id}/messages", headers=headers)
    assert resp.status_code == 200
    messages = resp.json()["items"]
    assert [m["role"] for m in messages] == ["user", "assistant"]
    assert all("user_id" not in m for m in messages)


async def test_messages_are_bounded_and_cursor_pages_walk_oldest_to_newest(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        first_turn = await c.post("/v1/chat", json={"message": "one"}, headers=headers)
        conversation_id = sse_events(first_turn.text)[-1]["conversation_id"]
        await c.post(
            "/v1/chat",
            json={"message": "two", "conversation_id": conversation_id},
            headers=headers,
        )
        latest = (
            await c.get(
                f"/v1/conversations/{conversation_id}/messages",
                params={"limit": 2},
                headers=headers,
            )
        ).json()
        older = (
            await c.get(
                f"/v1/conversations/{conversation_id}/messages",
                params={"limit": 2, "cursor": latest["next_cursor"]},
                headers=headers,
            )
        ).json()

    assert [message["role"] for message in latest["items"]] == ["user", "assistant"]
    assert [message["role"] for message in older["items"]] == ["user", "assistant"]
    assert latest["next_cursor"] is not None
    assert older["next_cursor"] is None
    assert {message["id"] for message in latest["items"]}.isdisjoint(message["id"] for message in older["items"])


# --- What must be decided before the stream opens --------------------------


async def test_no_model_configured_refuses_before_any_quota_is_burned(clean_db):
    # An unconfigured (or misconfigured) provider must refuse with a
    # pre-stream 503 -- not raise inside run_turn after the 200 is
    # already committed -- and the `require_model` dependency must be
    # ordered before `chat_quota` so the refusal doesn't burn a unit either.
    app = _app(quota_free_monthly=1)
    app.state.model = None  # what create_app leaves it as when infer_model fails
    async for c in _client(app):
        headers = auth_headers("d1")
        refused = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
        # If the refusal had wrongly burned the single unit, this real turn
        # (limit=1) would 429 instead of succeeding.
        app.state.model = FunctionModel(lambda messages, info: ModelResponse(parts=[TextPart("ok")]))
        ok = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
    assert refused.status_code == 503
    assert refused.json()["error"]["code"] == "service_unavailable"
    assert ok.status_code == 200


async def test_conftest_llm_model_can_never_resolve_a_real_provider():
    # Once a real provider key exists in .env, create_app's eager model
    # resolution would succeed for
    # the real default model string -- any test that forgot to override
    # app.state.model would then be one un-mocked turn away from a live
    # network call. conftest.make_settings() pins an unrecognized provider
    # prefix specifically so this can never happen, independent of whatever
    # keys happen to be in the environment the tests run in.
    with pytest.raises(UserError, match="Unknown model"):
        infer_model(make_settings().llm_model)


def _tool_then_text(calls: dict, gate: asyncio.Event | None = None):
    """Round 1 calls demo.echo, round 2 answers: one write per turn, counted in `calls`."""

    async def respond(messages, info):
        calls["n"] += 1
        if gate is not None:
            await gate.wait()
        if any(isinstance(p, ToolReturnPart) for m in messages for p in m.parts):
            return ModelResponse(parts=[TextPart("Logged")])
        return ModelResponse(parts=[ToolCallPart(wire_name("demo.echo"), {"text": "lunch"})])

    return FunctionModel(respond)


async def _wait_for(predicate, timeout: float = 5.0) -> None:
    deadline = asyncio.get_running_loop().time() + timeout
    while not await predicate():
        assert asyncio.get_running_loop().time() < deadline, "timed out"
        await asyncio.sleep(0.05)


async def test_a_client_disconnect_does_not_stop_the_turn(clean_db):
    # The reported bug: the phone lost the stream after the server had already logged an
    # expense, the turn died with the connection, and the retry logged it again. A turn whose
    # client has gone must finish and store its reply, so that retry has something to replay.
    #
    # Drives `chat(...)` directly so the disconnect is deterministic: `send()` queues an
    # http.disconnect at the first body chunk and parks, so sse-starlette's cancellation lands
    # inside `send()` -- the window where the old wiring leaked or killed the turn.
    calls = {"n": 0}
    app = _app()
    app.state.model = _tool_then_text(calls)

    async with LifespanManager(app):
        await UserApp(user_id="d1", app_id="demo").insert()
        response = await chat(
            body=ChatRequest(message="Spent $14 on lunch", client_message_id="k-1"),
            request=SimpleNamespace(app=app),
            _model_ok=None,
            ctx=AppContext(user_id="d1"),
        )
        recv_queue: asyncio.Queue = asyncio.Queue()
        stay_parked = asyncio.Event()

        async def receive():
            return await recv_queue.get()

        async def send(message):
            if message["type"] == "http.response.body" and message.get("body"):
                await recv_queue.put({"type": "http.disconnect"})
                await stay_parked.wait()

        await asyncio.wait_for(response({"type": "http"}, receive, send), timeout=5)

        # Wait for the turn itself, not for its reply: the reply is stored before the turn's
        # AgentAction rows, so polling for it raced those inserts under a loaded full suite.
        await drain_chat_turns()
        reply = await Message.find_one(Message.user_id == "d1", Message.role == "assistant")
        assert reply.content == "Logged"
        assert [r.tool for r in reply.tool_calls] == ["demo.echo"]
        assert await AgentAction.find(AgentAction.user_id == "d1").count() == 1
        assert calls["n"] == 2


async def test_a_retry_with_the_same_key_replays_the_turn_without_running_it_again(clean_db):
    calls = {"n": 0}
    # One message a month: the replay must not cost a second.
    app = _app(quota_free_monthly=1)
    app.state.model = _tool_then_text(calls)
    async for c in _client(app):
        headers = auth_headers("d1")
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
        body = {"message": "Spent $14 on lunch", "client_message_id": "k-1"}
        first = await c.post("/v1/chat", json=body, headers=headers)
        rounds = calls["n"]
        retry = await c.post("/v1/chat", json=body, headers=headers)
        actions = await AgentAction.find(AgentAction.user_id == "d1").count()
        messages = await Message.find(Message.user_id == "d1").count()

    assert retry.status_code == 200
    live, replayed = sse_events(first.text), sse_events(retry.text)
    assert calls["n"] == rounds, "the retry reached the model"
    assert actions == 1
    # The same reply, cards and steps, and the same stored message and conversation.
    assert [e for e in replayed if e["type"] == "text"] == [e for e in live if e["type"] == "text"]
    assert [e for e in replayed if e["type"] == "card"] == [e for e in live if e["type"] == "card"]
    steps = [(e["type"], e.get("tool"), e.get("ok")) for e in live if e["type"].startswith("tool_")]
    assert [(e["type"], e.get("tool"), e.get("ok")) for e in replayed if e["type"].startswith("tool_")] == steps
    assert replayed[-1] == live[-1]
    assert replayed[-1]["type"] == "done"
    assert messages == 2


async def test_a_different_key_is_a_new_turn(clean_db):
    calls = {"n": 0}
    app = _app()
    app.state.model = _tool_then_text(calls)
    async for c in _client(app):
        headers = auth_headers("d1")
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
        for key in ("k-1", "k-2"):
            resp = await c.post(
                "/v1/chat", json={"message": "Spent $14 on lunch", "client_message_id": key}, headers=headers
            )
            assert sse_events(resp.text)[-1]["type"] == "done"
        actions = await AgentAction.find(AgentAction.user_id == "d1").count()
    assert calls["n"] == 4
    assert actions == 2


async def test_a_retry_while_the_turn_still_runs_waits_for_it_instead_of_running_it_twice(clean_db):
    # Sent together, so both requests can miss each other's message: one turn runs, the other
    # (here or through the unique index) waits for it and replays it.
    calls = {"n": 0}
    gate = asyncio.Event()
    app = _app()
    app.state.model = _tool_then_text(calls, gate)
    async for c in _client(app):
        headers = auth_headers("d1")
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
        body = {"message": "Spent $14 on lunch", "client_message_id": "k-1"}
        both = asyncio.gather(*(c.post("/v1/chat", json=body, headers=headers) for _ in range(2)))

        async def started():
            return calls["n"] >= 1

        await _wait_for(started)
        gate.set()
        first, second = await both
        actions = await AgentAction.find(AgentAction.user_id == "d1").count()
        conversations = await Conversation.find(Conversation.user_id == "d1").count()

    assert sse_events(first.text)[-1] == sse_events(second.text)[-1]
    assert sse_events(first.text)[-1]["type"] == "done"
    assert calls["n"] == 2
    assert actions == 1
    # The request that lost the race leaves no empty conversation behind.
    assert conversations == 1


async def test_a_turn_that_failed_replays_its_failure_not_a_success(clean_db):
    # The model gave up after the tool ran: the turn stored its record and its error. A retry
    # must end the way the turn did, or the user reads a broken turn as a finished one.
    calls = {"n": 0}

    async def respond(messages, info):
        calls["n"] += 1
        if calls["n"] > 1:
            raise RuntimeError("provider down")
        return ModelResponse(parts=[ToolCallPart(wire_name("demo.echo"), {"text": "lunch"})])

    app = _app()
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        headers = auth_headers("d1")
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
        body = {"message": "Spent $14 on lunch", "client_message_id": "k-1"}
        first = await c.post("/v1/chat", json=body, headers=headers)
        retry = await c.post("/v1/chat", json=body, headers=headers)

    assert sse_events(first.text)[-1] == {"type": "error", "error_code": "llm_unavailable"}
    assert sse_events(retry.text)[-1] == {"type": "error", "error_code": "llm_unavailable"}
    assert calls["n"] == 2


async def test_an_ask_that_never_comes_right_gives_the_turns_quota_unit_back(clean_db):
    # Owner decision (plan review): a model that cannot form a valid chat.ask is not the user's turn to pay for.
    bad = ToolCallPart(
        wire_name("chat.ask"),
        {"question": "Ghi 14 bang tien nao?", "options": [{"label": "VND", "value": "v"}] * 2},
    )
    calls = {"n": 0}

    def respond(messages, info):
        calls["n"] += 1
        return ModelResponse(parts=[bad])

    app = _app()
    async for c in _client(app):
        headers = auth_headers("d1")
        assert (
            sse_events((await c.post("/v1/chat", json={"message": "hi"}, headers=headers)).text)[-1]["type"] == "done"
        )
        before = await ai_quota_usage("d1", False, make_settings())
        app.state.model = FunctionModel(respond)
        failed = await c.post("/v1/chat", json={"message": "lunch 14"}, headers=headers)
        after = await ai_quota_usage("d1", False, make_settings())

    assert sse_events(failed.text)[-1] == {"type": "error", "error_code": "llm_unavailable"}
    # The first call and its two retries, then the turn gives up.
    assert calls["n"] == 3
    assert before[0] == after[0] == 1


async def test_only_three_refunds_a_window_the_fourth_broken_ask_spends_its_unit(clean_db):
    bad = ToolCallPart(
        wire_name("chat.ask"),
        {"question": "Ghi 14 bang tien nao?", "options": [{"label": "VND", "value": "v"}] * 2},
    )
    app = _app()
    app.state.model = FunctionModel(lambda messages, info: ModelResponse(parts=[bad]))
    used = []
    async for c in _client(app):
        headers = auth_headers("d1")
        for _ in range(4):
            failed = await c.post("/v1/chat", json={"message": "lunch 14"}, headers=headers)
            assert sse_events(failed.text)[-1] == {"type": "error", "error_code": "llm_unavailable"}
            used.append((await ai_quota_usage("d1", False, make_settings()))[0])

    assert used == [0, 0, 0, 1]


async def test_a_turn_that_fails_otherwise_still_spends_its_unit(clean_db):
    def respond(messages, info):
        raise RuntimeError("provider down")

    app = _app()
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        failed = await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("d1"))
        used, _, _ = await ai_quota_usage("d1", False, make_settings())

    assert sse_events(failed.text)[-1] == {"type": "error", "error_code": "llm_unavailable"}
    assert used == 1


async def test_a_message_whose_turn_never_answered_is_lost_at_once_on_retry(clean_db):
    # The process died mid-turn, so no reply was ever stored. Past the longest a turn can run,
    # a retry says so straight away instead of waiting for an answer that cannot come.
    app = _app()
    async for c in _client(app):
        headers = auth_headers("d1")
        conversation = await Conversation(user_id="d1").insert()
        await Message(
            user_id="d1",
            conversation_id=str(conversation.id),
            role="user",
            content="Spent $14 on lunch",
            client_message_id="k-1",
            created_at=datetime.now(UTC) - timedelta(minutes=10),
        ).insert()
        started = asyncio.get_running_loop().time()
        resp = await c.post(
            "/v1/chat", json={"message": "Spent $14 on lunch", "client_message_id": "k-1"}, headers=headers
        )
        elapsed = asyncio.get_running_loop().time() - started

    assert sse_events(resp.text)[-1] == {"type": "error", "error_code": "turn_lost"}
    assert elapsed < 5


# --- What the assistant is told it can do -----------------------------------
#
# The bug these cover: asked "which apps have I installed", the assistant said it
# had no permission to inspect the apps on the user's phone and gave Android and
# iPhone settings instructions. The installed list was never in the prompt and
# there is no tool that returns it, so the model had nothing to answer from --
# and a model with nothing to answer from does not say so, it invents.
#
# Asserted through the endpoint rather than against `run_turn` directly: the list
# has to survive the whole path (install rows, entitlement filter, the endpoint,
# the loop's prompt assembly), and the entitlement filter is only on that path.


async def test_an_unknown_timezone_reaches_the_turn_as_a_utc_fallback(clean_db, monkeypatch):
    seen: dict[str, str] = {}
    app = _app()
    app.state.model = capture_system_prompt(seen)
    monkeypatch.setattr("server.agent.loop.utc_now", lambda: datetime(2026, 9, 9, 17, 42, tzinfo=UTC))

    async for c in _client(app):
        turn = await c.post(
            "/v1/chat",
            json={"message": "what time is it?", "timezone": "Mars/Olympus"},
            headers=auth_headers("u-unknown-zone"),
        )

    assert turn.status_code == 200
    assert "Current time: 2026-09-09 17:42 (Wednesday), timezone UTC (UTC+00:00)." in seen["prompt"]


async def test_the_prompt_names_the_mini_apps_the_user_has_installed(clean_db):
    seen: dict[str, str] = {}
    app = _app()
    app.state.model = capture_system_prompt(seen)

    async for c in _client(app):
        headers = auth_headers("u-installed")
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
        turn = await c.post("/v1/chat", json={"message": "cac app da tai"}, headers=headers)
        assert turn.status_code == 200

    # The manifest's display name, which is what the user sees in the Store and
    # therefore the only name they can be expected to use in a question.
    assert "Demo" in seen["prompt"]
    # "minimal" is in the registry and NOT installed. This is the assertion that
    # separates "the installed list" from "the catalogue": telling the user about
    # a mini-app they never installed is the same class of mistake as the bug.
    installed_line = seen["prompt"].partition("Mini-apps installed:")[2].partition("\n")[0]
    assert installed_line.strip(), "the installed line is missing, so the next assert would pass vacuously"
    assert "Minimal" not in installed_line


async def test_the_prompt_says_outright_when_nothing_is_installed(clean_db):
    # The empty case has to be stated, not left as an absence. A prompt that
    # simply omits the list is the state the bug was reported from: the model
    # cannot tell "installed nothing" from "was not told", and it guessed.
    seen: dict[str, str] = {}
    app = _app()
    app.state.model = capture_system_prompt(seen)

    async for c in _client(app):
        turn = await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("u-empty"))
        assert turn.status_code == 200

    line = seen["prompt"].partition("Mini-apps installed:")[2].partition("\n")[0]
    assert line.strip(), "the installed list is missing or blank instead of saying there is nothing"
    assert "Demo" not in line and "Minimal" not in line


async def test_a_mini_app_whose_entitlement_lapsed_is_not_named_either(clean_db):
    # Same filter as the toolset, and it has to be the same one. Naming a premium
    # mini-app the user can no longer use tells them about access they have lost
    # -- and invites them to ask for something the tools can no longer do.
    seen: dict[str, str] = {}
    app = _app()
    # Registry is built synchronously in create_app, before the lifespan starts,
    # so flipping the manifest here makes "demo" premium for this test.
    app.state.registry.apps["demo"].manifest.premium = True
    app.state.model = capture_system_prompt(seen)

    async for c in _client(app):
        headers = auth_headers("u-lapsed")
        await Entitlement(user_id="u-lapsed", premium_until=datetime.now(UTC) + timedelta(days=30)).insert()
        assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204

        # Downgrade: entitlement gone, the install row untouched.
        await Entitlement.find(Entitlement.user_id == "u-lapsed").delete()
        turn = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
        assert turn.status_code == 200
        # Inside the client, because the Mongo connection closes with it. The
        # install row surviving is what makes the assertion below about the
        # entitlement filter rather than about an uninstall.
        assert await UserApp.find(UserApp.user_id == "u-lapsed").count() == 1

    assert "Demo" not in seen["prompt"]
    # Installed, so never offered either (refinement R4-2): the install set is the raw rows.
    assert "- demo:" not in seen["prompt"]


async def test_deleting_a_conversation_removes_it_and_its_messages(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        first = await c.post("/v1/chat", json={"message": "one"}, headers=headers)
        conversation_id = sse_events(first.text)[-1]["conversation_id"]
        await c.post("/v1/chat", json={"message": "two"}, headers=headers)

        resp = await c.delete(f"/v1/conversations/{conversation_id}", headers=headers)
        listed = (await c.get("/v1/conversations", headers=headers)).json()["items"]
        messages = await c.get(f"/v1/conversations/{conversation_id}/messages", headers=headers)
        # The 404 below is raised by the conversation lookup; this is the cascade itself. Read
        # inside the loop: leaving it closes the database client.
        left = await Message.find(Message.conversation_id == conversation_id).count()
    assert resp.status_code == 204
    assert left == 0
    assert conversation_id not in [item["id"] for item in listed]
    assert len(listed) == 1
    assert messages.status_code == 404


async def test_another_users_conversation_cannot_be_deleted(clean_db):
    async for c in _client(_app()):
        mine = await c.post("/v1/chat", json={"message": "x"}, headers=auth_headers("d1"))
        conversation_id = sse_events(mine.text)[-1]["conversation_id"]
        resp = await c.delete(f"/v1/conversations/{conversation_id}", headers=auth_headers("d2"))
        still_there = await c.get(f"/v1/conversations/{conversation_id}/messages", headers=auth_headers("d1"))
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "conversation_not_found"
    assert still_there.status_code == 200


async def test_deleting_a_missing_conversation_is_not_found(clean_db):
    async for c in _client(_app()):
        resp = await c.delete("/v1/conversations/000000000000000000000000", headers=auth_headers("d1"))
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "conversation_not_found"


async def _act(user_id: str, conversation_id: str, tool: str = "todo.add", title: str | None = "Mua sữa"):
    card = {"app_id": tool.partition(".")[0], "title": title} if title else None
    return await AgentAction(
        user_id=user_id, conversation_id=conversation_id, app_id=tool.partition(".")[0], tool=tool, card=card
    ).insert()


async def test_activity_is_listed_newest_first_and_paginated(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        turn = await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
        conversation_id = sse_events(turn.text)[-1]["conversation_id"]
        owner = (await Message.find(Message.conversation_id == conversation_id).first_or_none()).user_id
        for title in ("one", "two", "three"):
            await _act(owner, conversation_id, title=title)
        first = (await c.get("/v1/activity", params={"limit": 2}, headers=headers)).json()
        second = (
            await c.get("/v1/activity", params={"limit": 2, "cursor": first["next_cursor"]}, headers=headers)
        ).json()
    assert [i["card"]["title"] for i in first["items"]] == ["three", "two"]
    assert [i["card"]["title"] for i in second["items"]] == ["one"]
    assert second["next_cursor"] is None
    item = first["items"][0]
    assert set(item) == {"id", "app_id", "tool", "card", "conversation_id", "created_at"}
    assert item["conversation_id"] == conversation_id
    assert datetime.fromisoformat(item["created_at"]).tzinfo is not None  # an ISO instant, as MessageOut


async def test_another_users_activity_is_not_listed(clean_db):
    async for c in _client(_app()):
        turn = await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("d1"))
        conversation_id = sse_events(turn.text)[-1]["conversation_id"]
        owner = (await Message.find(Message.conversation_id == conversation_id).first_or_none()).user_id
        await _act(owner, conversation_id)
        theirs = (await c.get("/v1/activity", headers=auth_headers("d2"))).json()
    assert theirs["items"] == []


async def test_a_crafted_activity_cursor_is_a_400(clean_db):
    async for c in _client(_app()):
        resp = await c.get("/v1/activity", params={"cursor": "not-a-cursor"}, headers=auth_headers("d1"))
    assert resp.status_code == 400
    assert resp.json()["error"]["code"] == "invalid_cursor"


async def test_deleting_a_conversation_removes_its_activity(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        first = await c.post("/v1/chat", json={"message": "one"}, headers=headers)
        gone = sse_events(first.text)[-1]["conversation_id"]
        second = await c.post("/v1/chat", json={"message": "two"}, headers=headers)
        kept = sse_events(second.text)[-1]["conversation_id"]
        owner = (await Message.find(Message.conversation_id == gone).first_or_none()).user_id
        await _act(owner, gone)
        await _act(owner, kept)
        await c.delete(f"/v1/conversations/{gone}", headers=headers)
        left = [a.conversation_id for a in await AgentAction.find().to_list()]
    assert left == [kept]


async def _reply_id(c, user_id: str) -> str:
    resp = await c.post("/v1/chat", json={"message": "x"}, headers=auth_headers(user_id))
    return sse_events(resp.text)[-1]["message_id"]


async def test_reporting_a_reply_stores_it_with_the_reply_text(clean_db):
    async for c in _client(_app()):
        message_id = await _reply_id(c, "d1")
        resp = await c.post(
            f"/v1/chat/messages/{message_id}/report",
            json={"reason": "offensive", "note": "  rude  "},
            headers=auth_headers("d1"),
        )
        reports = await Report.find(Report.user_id == "d1").to_list()
    assert resp.status_code == 204
    assert [(r.message_id, r.text, r.reason, r.note) for r in reports] == [
        (message_id, "Xin chào", "offensive", "rude")
    ]


async def test_reporting_a_reply_twice_leaves_one_report(clean_db):
    async for c in _client(_app()):
        message_id = await _reply_id(c, "d1")
        for reason in ("offensive", "other"):
            resp = await c.post(
                f"/v1/chat/messages/{message_id}/report", json={"reason": reason}, headers=auth_headers("d1")
            )
            assert resp.status_code == 204
        reports = await Report.find(Report.user_id == "d1").to_list()
    assert [r.reason for r in reports] == ["offensive"]


async def test_another_users_reply_cannot_be_reported(clean_db):
    async for c in _client(_app()):
        message_id = await _reply_id(c, "d1")
        resp = await c.post(
            f"/v1/chat/messages/{message_id}/report", json={"reason": "other"}, headers=auth_headers("d2")
        )
        left = await Report.count()
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "not_found"
    assert left == 0


async def test_the_users_own_message_cannot_be_reported(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        mine = await c.post("/v1/chat", json={"message": "x"}, headers=headers)
        conversation_id = sse_events(mine.text)[-1]["conversation_id"]
        items = (await c.get(f"/v1/conversations/{conversation_id}/messages", headers=headers)).json()["items"]
        user_message_id = next(m["id"] for m in items if m["role"] == "user")
        resp = await c.post(f"/v1/chat/messages/{user_message_id}/report", json={"reason": "other"}, headers=headers)
    assert resp.status_code == 404


async def _asked(c, headers: dict, *, multi: bool = False) -> tuple[str, str]:
    """A conversation whose latest reply asks VND, USD or EUR: its id and that reply's id."""
    done = sse_events((await c.post("/v1/chat", json={"message": "lunch 14"}, headers=headers)).text)[-1]
    reply = await Message.get(PydanticObjectId(done["message_id"]))
    reply.ask = ChatAsk(
        question="Which currency?",
        options=[ChatAskOption(label=code, value=code) for code in ("VND", "USD", "EUR")],
        multi=multi,
    )
    await reply.save()
    return done["conversation_id"], done["message_id"]


def _answering(cid: str | None, to: str, values: list[str], **extra) -> dict:
    return {"message": ", ".join(values) or "x", "conversation_id": cid, "answer": {"to": to, "values": values}} | extra


async def test_a_tap_on_the_latest_ask_runs_the_turn_and_is_stored(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        cid, asked = await _asked(c, headers)
        resp = await c.post("/v1/chat", json=_answering(cid, asked, ["USD"]), headers=headers)
        stored = await Message.find_one(Message.user_id == "d1", Message.content == "USD")
    assert resp.status_code == 200 and sse_events(resp.text)[-1]["type"] == "done"
    assert (stored.answer.to, stored.answer.values) == (asked, ["USD"])


async def test_an_answer_that_does_not_fit_the_latest_ask_is_refused_before_any_quota(clean_db):
    # Two units: the asking turn and the good answer. Every refusal below must cost none, the last one included,
    # which would otherwise be a 429.
    async for c in _client(_app(quota_free_monthly=2)):
        headers = auth_headers("d1")
        cid, asked = await _asked(c, headers)
        refused = [
            await c.post("/v1/chat", json=body, headers=headers)
            for body in (
                _answering(cid, asked, ["GBP"]),  # not an option
                _answering(cid, asked, ["VND", "USD"]),  # two on a single-choice ask
                _answering(cid, "0" * 24, ["USD"]),  # not the latest assistant message
                _answering(None, asked, ["USD"]),  # no conversation
            )
        ]
        good = await c.post("/v1/chat", json=_answering(cid, asked, ["USD"]), headers=headers)
        # Its reply is the latest assistant message now, and it asks nothing.
        stale = await c.post("/v1/chat", json=_answering(cid, asked, ["EUR"]), headers=headers)
    for resp in (*refused, stale):
        assert (resp.status_code, resp.json()["error"]["code"]) == (422, "invalid_answer")
    assert good.status_code == 200


async def test_an_answer_to_another_users_ask_is_refused(clean_db):
    # Final review: d2 names d1's conversation and d1's asking message; ctx.repo scopes both to d2, so neither exists.
    async for c in _client(_app()):
        cid, asked = await _asked(c, auth_headers("d1"))
        resp = await c.post("/v1/chat", json=_answering(cid, asked, ["USD"]), headers=auth_headers("d2"))
        tapped = await Message.find_one(Message.user_id == "d2", Message.content == "USD")
    assert (resp.status_code, resp.json()["error"]["code"]) == (422, "invalid_answer")
    assert tapped is None


async def test_a_multi_answer_takes_several_values_but_never_one_twice(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        cid, asked = await _asked(c, headers, multi=True)
        twice = await c.post("/v1/chat", json=_answering(cid, asked, ["USD", "USD"]), headers=headers)
        both = await c.post("/v1/chat", json=_answering(cid, asked, ["VND", "USD"]), headers=headers)
    assert (twice.status_code, twice.json()["error"]["code"]) == (422, "invalid_answer")
    assert both.status_code == 200


async def test_an_answer_with_no_values_is_a_validation_error(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        cid, asked = await _asked(c, headers)
        resp = await c.post("/v1/chat", json=_answering(cid, asked, []), headers=headers)
    assert (resp.status_code, resp.json()["error"]["code"]) == (422, "validation_error")


async def test_a_retried_answer_replays_instead_of_being_checked_again(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        cid, asked = await _asked(c, headers)
        body = _answering(cid, asked, ["USD"], client_message_id="k-answer")
        first = await c.post("/v1/chat", json=body, headers=headers)
        # The ask is no longer the latest reply; the retry is still the same message and replays.
        retry = await c.post("/v1/chat", json=body, headers=headers)
    assert first.status_code == retry.status_code == 200
    assert sse_events(retry.text)[-1] == sse_events(first.text)[-1]
