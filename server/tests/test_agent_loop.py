import asyncio
import gc
import json
from dataclasses import fields
from datetime import UTC, datetime, timedelta

import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai.messages import (
    ModelMessage,
    ModelResponse,
    RetryPromptPart,
    SystemPromptPart,
    TextPart,
    ToolCallPart,
    UserPromptPart,
)
from pydantic_ai.models.function import AgentInfo, FunctionModel
from structlog.testing import capture_logs

from server.agent import loop
from server.agent.context_block import HEADING
from server.agent.loop import _AskNeverValid, _history, run_turn
from server.agent.memory import NoopMemory
from server.agent.models import AGENT_DOCUMENTS, AgentAction, ChatAnswer, ChatAsk, ChatAskOption, Conversation, Message
from server.agent.platform_tools import ASK_RULE, ASK_TOOL, AppOffers, Offer, first_sentence, install_tool, suggest_tool
from server.agent.protocol import ChatEvent, ChatRequest
from server.agent.registry import wire_name
from server.config import Settings
from server.models import AccountDeletion, PendingConfirm, UserApp
from server.sdk import AppContext, ContextList, tool, utc_now
from server.tests.conftest import TEST_DB, capture_system_prompt

CTX = AppContext(user_id="u1")


@tool("todo.add", "add a task")
async def todo_add(ctx: AppContext, title: str) -> dict:
    return {"id": "t1", "title": title, "display": {"app_id": "todo", "title": title}}


@tool("todo.boom", "always fails")
async def todo_boom(ctx: AppContext) -> dict:
    raise RuntimeError("kaboom")


@tool("todo.slow", "add a task slowly")
async def todo_slow(ctx: AppContext, title: str) -> dict:
    # A brief real await so a cancellation lands while the producer task is
    # genuinely mid-teardown (agent.iter()'s own nested `async with` layers),
    # not resolved on the same tick — see
    # test_cancelling_while_the_producer_drains_still_propagates.
    await asyncio.sleep(0.05)
    return {"id": "t1", "title": title}


@tool("todo.list", "list tasks", read_only=True)
async def todo_list(ctx: AppContext) -> list:
    return []


@tool("todo.miss", "answers a miss as a dict")
async def todo_miss(ctx: AppContext, task_id: str) -> dict:
    return {"error": "not_found", "entity": "task", "candidates": [], "hint": "Ask the user."}


@tool("trash.restore", "puts a deleted item back")
async def trash_restore_stub(ctx: AppContext) -> dict:
    return {"restored": [{"id": "1", "app": "todo", "kind": "task", "name": "Mua sua"}]}


@pytest.fixture
async def agent_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(
        database=client[TEST_DB], document_models=[AccountDeletion, PendingConfirm, UserApp, *AGENT_DOCUMENTS]
    )
    yield
    client.close()


def _replies(*scripted):
    """FunctionModel that returns each scripted response in turn."""
    calls = {"n": 0}

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        index = min(calls["n"], len(scripted) - 1)
        calls["n"] += 1
        return scripted[index]

    return FunctionModel(respond)


def _offers(**kw) -> AppOffers:
    return AppOffers(
        offers={
            "notes": Offer("notes", "Notes", False, False, ["Save a new note.", "Search the user's notes."]),
            "todo": Offer("todo", "Todo", False, False, ["Add a task."]),
            "expenses": Offer("expenses", "Expenses", True, False, ["Log an expense."]),
        },
        premium_active=False,
        **kw,
    )


async def _collect(events):
    return [event async for event in events]


async def test_a_text_only_turn_streams_text_then_done(agent_db):
    model = _replies(ModelResponse(parts=[TextPart("Xin chào")]))
    events = await _collect(run_turn(CTX, ChatRequest(message="hi"), [], Settings(), NoopMemory(), model=model))
    assert [e.type for e in events] == ["text", "done"]
    assert "".join(e.text or "" for e in events) == "Xin chào"


async def test_a_tool_call_emits_started_finished_and_a_card(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="thêm mua sữa"),
            [todo_add.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    types = [e.type for e in events]
    assert "tool_started" in types
    assert "tool_finished" in types
    assert "card" in types
    card = next(e for e in events if e.type == "card")
    assert card.card.title == "Mua sữa"


def test_a_tool_context_carries_no_chat_message():
    # Contract v2 §1.4: no tool reads the user's text, so the platform no longer hands it over.
    assert "user_message" not in {f.name for f in fields(AppContext)}


async def test_a_failing_tool_does_not_end_the_turn(agent_db):
    # The model gets a structured error and carries on.
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.boom"), {})]),
        ModelResponse(parts=[TextPart("Xin lỗi, không thực hiện được")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x"),
            [todo_boom.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    assert events[-1].type == "done"
    finished = next(e for e in events if e.type == "tool_finished")
    assert finished.ok is False
    assert any(e.type == "text" for e in events)


async def test_the_round_cap_is_enforced(agent_db):
    # A model that only ever calls tools must not loop forever.
    model = _replies(ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"})]))
    settings = Settings(agent_max_rounds=3)
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [todo_add.__tool__], settings, NoopMemory(), model=model)
    )
    assert sum(1 for e in events if e.type == "tool_started") <= 3
    # And it still terminates with an event the client can act on.
    assert events[-1].type in {"done", "error"}


async def test_the_turns_cards_are_persisted_with_it(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="thêm mua sữa"), [todo_add.__tool__], Settings(), NoopMemory(), model=model)
    )

    assistant = await CTX.repo(Message).find(Message.role == "assistant").first_or_none()
    assert assistant is not None
    assert [(card.app_id, card.title) for card in assistant.cards] == [("todo", "Mua sữa")]
    # Stored with the id the live turn streamed, so a reopened conversation keys the same card.
    streamed = [e.card for e in events if e.type == "card"]
    assert all(card.id for card in assistant.cards)
    assert [c.id for c in assistant.cards] == [c.id for c in streamed if c is not None]


async def test_the_turn_is_persisted_with_its_tool_calls(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="thêm mua sữa"),
            [todo_add.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    done = events[-1]
    stored = await CTX.repo(Message).find().sort("created_at").to_list()
    assert [m.role for m in stored] == ["user", "assistant"]
    assert stored[0].content == "thêm mua sữa"
    assert stored[1].tool_calls[0].tool == "todo.add"
    assert str(stored[1].id) == done.message_id


async def test_each_rounds_text_is_its_own_paragraph_in_the_stored_reply(agent_db):
    # One `text` event per round; the client joins them with a blank line
    # (`joinReplyChunk`), so a reloaded turn must read the same as the live one.
    model = _replies(
        ModelResponse(parts=[TextPart("Mình xem nhé."), ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    await _collect(
        run_turn(CTX, ChatRequest(message="thêm mua sữa"), [todo_add.__tool__], Settings(), NoopMemory(), model=model)
    )

    assistant = await CTX.repo(Message).find(Message.role == "assistant").first_or_none()
    assert assistant is not None
    assert assistant.content == "Mình xem nhé.\n\nĐã thêm"


async def test_an_existing_conversation_is_continued_not_duplicated(agent_db):
    first = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="one"),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("a")])),
        )
    )
    conversation_id = first[-1].conversation_id

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="two", conversation_id=conversation_id),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("b")])),
        )
    )
    assert await CTX.repo(Conversation).count() == 1
    assert await CTX.repo(Message).count() == 4


async def test_another_users_conversation_id_is_refused(agent_db):
    # Without this check, a caller could append to — and read — someone
    # else's conversation by guessing an id.
    stranger = await AppContext(user_id="bob").repo(Conversation).insert(title=None)
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x", conversation_id=str(stranger.id)),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("a")])),
        )
    )
    assert events[-1].type == "error"
    assert events[-1].error_code == "conversation_not_found"
    assert await AppContext(user_id="bob").repo(Message).count() == 0


async def test_memory_recall_is_consulted_and_a_failure_does_not_break_the_turn(agent_db):
    class Recalling:
        def __init__(self):
            self.asked = False

        async def recall(self, ctx, message):
            self.asked = True
            return ["user prefers Vietnamese"]

        async def remember(self, ctx, user_message, reply):
            raise RuntimeError("memory backend down")

    memory = Recalling()
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hi"),
            [],
            Settings(),
            memory,
            model=_replies(ModelResponse(parts=[TextPart("ok")])),
        )
    )
    assert memory.asked
    # A memory write failing must not fail a turn the user paid quota for.
    assert events[-1].type == "done"


# --- Nothing escapes run_turn as a raw exception ---------------------------


async def test_a_persistence_failure_after_the_first_event_becomes_an_error_event(agent_db, monkeypatch):
    # Once the stream has started, a DB failure while persisting the
    # assistant message must not escape run_turn as a raw exception — the
    # client is already reading a stream and can no longer receive an
    # envelope, only a ChatEvent{type: "error"}.
    calls = {"n": 0}
    original_insert = Message.insert

    async def flaky_insert(self):
        calls["n"] += 1
        if calls["n"] == 2:  # the assistant message write
            raise RuntimeError("mongo is down")
        return await original_insert(self)

    monkeypatch.setattr(Message, "insert", flaky_insert)

    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hi"),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("hi back")])),
        )
    )
    assert events[-1].type == "error"


async def test_a_persistence_failure_before_the_first_event_also_becomes_an_error_event(agent_db, monkeypatch):
    # "Before the first event" is not the safe half: `EventSourceResponse`
    # commits the 200 status line before `run_turn` is ever iterated, so even
    # here there is no HTTP envelope left for a raised exception to become.
    # A terminal `ChatEvent{type: "error"}`, exactly like a post-first-event
    # failure, and `run_turn` must not raise.
    async def always_fails(self):
        raise RuntimeError("mongo is down")

    monkeypatch.setattr(Message, "insert", always_fails)

    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hi"),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("hi back")])),
        )
    )
    assert events[-1].type == "error"
    assert events[-1].error_code == "internal_error"


async def test_the_round_cap_persists_the_turn(agent_db):
    # Finding 2: three real tool calls already ran side effects by the time
    # the cap trips, so the turn must still leave its record — the assistant
    # message, its ToolCallRecords, and the conversation's title/updated_at —
    # even though the loop never reaches a normal "done".
    model = _replies(ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"})]))
    settings = Settings(agent_max_rounds=3)
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [todo_add.__tool__], settings, NoopMemory(), model=model)
    )
    assert events[-1].type == "error"

    stored = await CTX.repo(Message).find().sort("created_at").to_list()
    assert [m.role for m in stored] == ["user", "assistant"]
    assert len(stored[1].tool_calls) >= 1

    conversation = await CTX.repo(Conversation).get(str(stored[0].conversation_id))
    assert conversation is not None
    assert conversation.title is not None


async def test_abandoning_the_stream_mid_turn_leaves_no_dangling_task(agent_db):
    # Finding 3: a mobile client disconnecting mid-reply is routine, not an
    # edge case. Abandoning the stream must not corrupt pydantic-ai's own
    # generator teardown (no RuntimeError from its finalisation) and must
    # not leak the background producer task.
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"})]),
        ModelResponse(parts=[TextPart("done")]),
    )
    before = {t for t in asyncio.all_tasks() if not t.done()}

    gen = run_turn(CTX, ChatRequest(message="x"), [todo_add.__tool__], Settings(), NoopMemory(), model=model)
    first = await gen.__anext__()
    assert first.type in {"text", "tool_started"}
    await gen.aclose()  # simulates a client disconnecting mid-stream

    await asyncio.sleep(0)  # let any cancelled task finish unwinding
    leaked = {t for t in asyncio.all_tasks() if not t.done()} - before
    assert not leaked


async def test_cancelling_while_the_producer_drains_still_propagates(agent_db, caplog):
    # _stream's cleanup cancels its producer task and awaits it to drain.
    # If a cancellation aimed at the *enclosing* task
    # (whatever task is actually driving run_turn/aclose()) lands on that
    # very `await` -- which it can, since draining a genuinely mid-teardown
    # producer (agent.iter()'s own nested `async with` layers) doesn't
    # resolve on the same tick -- a naive `except CancelledError: pass` there
    # swallows it, and the enclosing task completes normally instead of
    # ending up cancelled. That's invisible to a slow-model log line and
    # would silently defeat an asyncio.wait_for/timeout wrapped around a
    # turn. `todo.slow`'s real `asyncio.sleep` is what opens that window;
    # every other test's tools return instantly, which is exactly why this
    # needs its own tool and doesn't reproduce with `todo.add`.
    model = _replies(ModelResponse(parts=[ToolCallPart(wire_name("todo.slow"), {"title": "x"})]))
    gen = run_turn(CTX, ChatRequest(message="x"), [todo_slow.__tool__], Settings(), NoopMemory(), model=model)
    first = await gen.__anext__()
    assert first.type == "tool_started"

    before = {t for t in asyncio.all_tasks() if not t.done()}

    async def closer():
        await gen.aclose()  # enters _stream's finally while the producer is mid-sleep

    closer_task = asyncio.create_task(closer())
    await asyncio.sleep(0)  # let closer_task cancel the producer and reach `await task`
    assert not closer_task.done()

    closer_task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await closer_task
    assert closer_task.cancelled()

    await asyncio.sleep(0)  # let the producer finish unwinding
    leaked = {t for t in asyncio.all_tasks() if not t.done()} - before
    assert not leaked

    del closer_task
    gc.collect()
    assert "never retrieved" not in caplog.text


# --- The prompt the model actually receives ---------------------------------


async def test_the_prompt_has_the_current_time_in_the_users_timezone(agent_db, monkeypatch):
    seen: dict[str, str] = {}
    monkeypatch.setattr("server.agent.loop.utc_now", lambda: datetime(2026, 9, 8, 18, 42, tzinfo=UTC))

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="what time is it?", timezone="Asia/Ho_Chi_Minh"),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )

    assert "Current time: 2026-09-09 01:42 (Wednesday), timezone Asia/Ho_Chi_Minh (UTC+07:00)." in seen["prompt"]


async def test_a_missing_timezone_makes_the_prompt_say_utc(agent_db, monkeypatch):
    seen: dict[str, str] = {}
    monkeypatch.setattr("server.agent.loop.utc_now", lambda: datetime(2026, 9, 9, 17, 42, tzinfo=UTC))

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="what time is it?"),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )

    assert "Current time: 2026-09-09 17:42 (Wednesday), timezone UTC (UTC+00:00)." in seen["prompt"]


@pytest.mark.parametrize(
    ("clock", "line"),
    [
        (
            "12h",
            "Current time: 2026-09-08 5:51 PM (Tuesday), timezone UTC (UTC+00:00). "
            "Write clock times in 12-hour format with AM/PM.",
        ),
        (
            "24h",
            "Current time: 2026-09-08 17:51 (Tuesday), timezone UTC (UTC+00:00). Write clock times in 24-hour format.",
        ),
    ],
)
async def test_the_prompt_states_the_time_on_the_devices_clock(agent_db, monkeypatch, clock, line):
    # The cards in the same turn follow the device's 12/24-hour setting; the reply has to match them.
    seen: dict[str, str] = {}
    monkeypatch.setattr("server.agent.loop.utc_now", lambda: datetime(2026, 9, 8, 17, 51, tzinfo=UTC))

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="what time is it?", clock=clock),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )

    assert line in seen["prompt"]


async def test_a_12h_clock_says_12_at_noon_and_midnight(agent_db, monkeypatch):
    seen: dict[str, str] = {}
    monkeypatch.setattr("server.agent.loop.utc_now", lambda: datetime(2026, 9, 8, 0, 5, tzinfo=UTC))

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="what time is it?", clock="12h"),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )

    assert "2026-09-08 12:05 AM" in seen["prompt"]


async def test_the_prompt_handed_to_the_model_is_english_end_to_end(agent_db):
    """Asserted on what the model receives, not on `Settings`.

    `run_turn` assembles the prompt from three sources -- the configured system
    prompt plus a memory label and a history label built in this module -- and only
    the first is reachable from `Settings`. Checking the assembled result is what
    catches a Vietnamese label being reintroduced in either of the other two.

    ASCII is the property under test rather than any particular wording: Vietnamese
    cannot be written without diacritics, so `isascii()` fails the moment any part of
    the prompt goes back to Vietnamese, and it keeps passing through every rewording
    of the English. A test pinning the exact sentence would fail on a comma.
    """
    seen: dict[str, str] = {}
    recalled = ["prefers short answers"]

    class _Memory(NoopMemory):
        async def recall(self, ctx, message):
            return recalled

    # Two prior turns, so the history label is in the prompt too. Their content is
    # Vietnamese on purpose: the user's own words are data and must NOT be what makes
    # this assertion fail, so they are excluded from the ASCII check below.
    conversation = await Conversation(user_id=CTX.user_id).insert()
    for role, content in (("user", "chào bạn"), ("assistant", "Xin chào")):
        await Message(
            user_id=CTX.user_id,
            conversation_id=str(conversation.id),
            role=role,
            content=content,
        ).insert()

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hello", conversation_id=str(conversation.id)),
            [],
            Settings(),
            _Memory(),
            model=capture_system_prompt(seen),
        )
    )

    prompt = seen["prompt"]
    assert prompt, "no system prompt reached the model"
    # The labels this module contributes are present, so the ASCII assertion below is
    # actually covering them rather than passing because they were absent.
    assert "What you know about this user" in prompt
    assert "Recent conversation:" in prompt

    # The stored messages are echoed into the prompt verbatim, so strip them before
    # asserting: the user's Vietnamese is data, the instructions around it are not.
    instructions = prompt.replace("chào bạn", "").replace("Xin chào", "")
    assert instructions.isascii(), f"non-ASCII instruction text in prompt: {instructions!r}"


async def test_a_turn_logs_what_it_cost(agent_db):
    """Tool contract v2 §5.3: requests and tokens per turn, so the preload's effect on the cache can be read."""
    with capture_logs() as logs:
        events = await _collect(
            run_turn(
                CTX,
                ChatRequest(message="hi"),
                [],
                Settings(),
                NoopMemory(),
                model=_replies(ModelResponse([TextPart("ok")])),
            )
        )

    assert events[-1].type == "done"
    [used] = [log for log in logs if log["event"] == "turn_usage"]
    assert used["requests"] == 1 and used["input_tokens"] > 0 and "cache_hit_tokens" in used


async def test_the_preloaded_lists_sit_right_before_the_current_time(agent_db):
    """Tool contract v2 §5.2: the lists are the last stable part, so the prefix cache reuses all of it."""
    seen: dict[str, str] = {}
    contexts_seen: list[str | None] = []

    async def habits_lists(ctx: AppContext) -> list[ContextList]:
        contexts_seen.append(ctx.app_id)
        return [ContextList("habits", "id: name", ("h1: Đọc sách",), "habits.list")]

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hi"),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
            contexts=[("habits", habits_lists)],
        )
    )

    prompt = seen["prompt"]
    block = "\n".join([HEADING, "habits (id: name):", "- h1: Đọc sách"])
    assert contexts_seen == ["habits"]
    assert prompt.index(ASK_RULE) < prompt.index(block) < prompt.index("Current time:")


async def test_the_model_is_told_what_superin_is(agent_db):
    """The prompt has to define the product, because the model has no idea.

    Asked which apps were installed, it replied that it had no permission to
    inspect the apps on the user's phone and offered Android and iPhone settings
    instructions -- in an Android superapp, while holding an installed mini-app's
    tools. Every part of that answer is wrong, and all of it follows from a prompt
    that never said what Superin is or what "app" means inside it.

    Pinned on Settings, like the language instruction below: it is a property of
    the configured default, and a deployment overriding
    SUPERIN_AGENT_SYSTEM_PROMPT owns its own wording.
    """
    prompt = Settings().agent_system_prompt.lower()
    assert "superapp" in prompt
    assert "mini-app" in prompt
    # The specific answer that must never happen again.
    assert "never answer with device or operating-system instructions" in prompt
    # And the reason it happened at all: a missing capability got an invented
    # explanation instead of a plain "I cannot do that".
    assert "no tool for what is asked" in prompt
    # The second thing it got wrong on a device: asked what Superin is, it talked
    # about its own name and never named the product. The definition above was
    # already there -- being present is not the same as being the answer.
    assert "describe that product rather than yourself" in prompt
    # Expenses logged VND from memory on its first day: what the model recalls is not what was said.
    assert "rather than fill it in from memory" in prompt


async def test_the_model_is_told_to_answer_in_the_user_s_language(agent_db):
    # The behaviour a user in any locale depends on. Pinned on Settings rather than
    # end-to-end because it is a property of the configured default, and a deployment
    # that overrides SUPERIN_AGENT_SYSTEM_PROMPT owns its own instruction.
    prompt = Settings().agent_system_prompt.lower()
    assert "same language" in prompt
    # The instruction this replaced. A regression would most likely reinstate a fixed
    # output language, and naming one is how that reads.
    assert "vietnamese" not in prompt
    assert "in english" not in prompt
    # "Same language" turned out to be readable as "same spelling": a user who typed
    # without diacritics, as people do, was answered without them, which reads like a
    # machine that cannot spell. Asserted on both halves because the second is the
    # one a well-meaning edit would drop as redundant.
    assert "never the user's typing" in prompt
    assert "diacritics" in prompt


async def test_the_reply_language_is_set_last_from_the_current_message(agent_db):
    # Prod, 2026-10-07: English messages answered in Vietnamese, because the recalled
    # memory and history that follow a mid-prompt rule are what the model weighs last.
    # So the rule closes the prompt and quotes the message it is about, capped.
    seen: dict[str, str] = {}

    class _Memory(NoopMemory):
        async def recall(self, ctx, message):
            return ["Người dùng thích uống trà"]

    conversation = await Conversation(user_id=CTX.user_id).insert()
    await Message(user_id=CTX.user_id, conversation_id=str(conversation.id), role="user", content="chào bạn").insert()
    message = "Spent $14 on lunch " + "x" * 200

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message=message, conversation_id=str(conversation.id)),
            [],
            Settings(),
            _Memory(),
            model=capture_system_prompt(seen),
        )
    )

    last = seen["prompt"].split("\n\n")[-1]
    assert last.startswith("The user's current message begins")
    assert f'"{message[:80]}"' in last
    assert message[:81] not in seen["prompt"]
    assert seen["prompt"].index("What you know about this user") < seen["prompt"].index(last)
    assert seen["prompt"].index("Recent conversation:") < seen["prompt"].index(last)


async def test_a_long_conversation_cannot_grow_the_prompt_without_bound(agent_db):
    """The cost control, asserted in characters rather than in messages.

    History was bounded at 20 messages, and a message may be 4,000 characters
    (`ChatRequest.message`), so the prompt could carry 80,000 characters of history
    into every turn -- billed per turn, on the one cheap model every user shares.
    Twenty is still the query bound; this is the one that decides the bill.
    """
    seen: dict[str, str] = {}
    conversation = await Conversation(user_id=CTX.user_id).insert()
    # Ten messages of 1,000 characters against a 3,000-character budget: far enough
    # over that the cap has to drop most of them, and 3,000 rather than 2,000 because
    # two surviving lines is the smallest number that can be in the wrong order.
    for index in range(10):
        await Message(
            user_id=CTX.user_id,
            conversation_id=str(conversation.id),
            role="user",
            content=f"{index}" * 1_000,
        ).insert()

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hello", conversation_id=str(conversation.id)),
            [],
            Settings(prompt_history_chars=3_000),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )

    history = seen["prompt"].partition("Recent conversation:\n")[2]
    assert len(history) <= 3_000, f"history is {len(history)} characters"
    # The NEWEST turns are the ones kept: an assistant answering the oldest message
    # in the buffer would be answering the wrong question.
    assert "9" * 1_000 in history
    assert "0" * 1_000 not in history
    # And still oldest-first within what survived. The model reads this as a
    # transcript, so reversed history is a different conversation, not a tidier one.
    kept = [line.removeprefix("user: ")[0] for line in history.splitlines() if line]
    assert kept == sorted(kept), f"history is out of order: {kept}"


async def test_history_survives_one_message_larger_than_the_whole_budget(agent_db):
    # The degenerate case, pinned so it degrades rather than breaks: no history at
    # all is a worse answer than some, but a sentence cut in half is a worse answer
    # than none, and the turn still has to run.
    seen: dict[str, str] = {}
    conversation = await Conversation(user_id=CTX.user_id).insert()
    await Message(
        user_id=CTX.user_id,
        conversation_id=str(conversation.id),
        role="assistant",
        content="x" * 5_000,
    ).insert()

    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hello", conversation_id=str(conversation.id)),
            [],
            Settings(prompt_history_chars=100),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )

    assert events[-1].type == "done"
    # The block's header, with its colon: ASK_RULE names "Recent conversation" too.
    assert "Recent conversation:" not in seen["prompt"]


async def test_a_suggestion_becomes_an_event_and_is_kept_with_the_turn(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "notes"})]),
        ModelResponse(parts=[TextPart("Notes can do that.")]),
    )
    events = await _collect(
        run_turn(
            CTX, ChatRequest(message="save this idea"), [suggest_tool(_offers())], Settings(), NoopMemory(), model=model
        )
    )

    assert [e.app_id for e in events if e.type == "app_suggestion"] == ["notes"]
    # Not a step: the client would print the platform's wire name as one.
    assert not [e for e in events if e.type in ("tool_started", "tool_finished")]
    assistant = await CTX.repo(Message).find(Message.role == "assistant").first_or_none()
    assert assistant.suggested_apps == ["notes"]
    assert assistant.tool_calls == []


async def test_a_suggestion_for_an_app_that_is_not_installable_is_refused(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "bogus"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [suggest_tool(_offers())], Settings(), NoopMemory(), model=model)
    )

    assert not [e for e in events if e.type in ("app_suggestion", "tool_started", "tool_finished")]
    assert events[-1].type == "done"


async def test_an_install_unlocks_the_apps_tools_for_the_next_step(agent_db):
    offers = _offers(unlockable={"todo": [todo_add.__tool__]})
    seen: list[list[str]] = []

    def respond(messages, info):
        seen.append([t.name for t in info.function_tools])
        step = len(seen)
        if step == 1:
            return ModelResponse(parts=[ToolCallPart(wire_name("apps.install"), {"app_id": "todo"})])
        if step == 2:
            return ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sua"})])
        return ModelResponse(parts=[TextPart("Da them")])

    tools = [suggest_tool(offers), install_tool(offers)]
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="cai todo roi them mua sua"),
            tools,
            Settings(),
            NoopMemory(),
            offers=offers,
            model=FunctionModel(respond),
        )
    )
    assert wire_name("todo.add") not in seen[0]
    assert wire_name("todo.add") in seen[1]
    assert [e.app_id for e in events if e.type == "app_installed"] == ["todo"]
    assert [e.tool for e in events if e.type == "tool_started"] == ["todo.add"]  # the platform tool is no step
    assistant = await CTX.repo(Message).find(Message.role == "assistant").first_or_none()
    assert assistant.installed_apps == ["todo"]
    assert [r.tool for r in await CTX.repo(AgentAction).find().to_list()] == ["todo.add"]


async def test_needs_premium_draws_the_upgrade_card_and_installs_nothing(agent_db):
    offers = _offers()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.install"), {"app_id": "expenses"})]),
        ModelResponse(parts=[TextPart("Expenses is part of Premium.")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="cai app chi tieu"),
            [install_tool(offers)],
            Settings(),
            NoopMemory(),
            offers=offers,
            model=model,
        )
    )
    assert [e.app_id for e in events if e.type == "app_suggestion"] == ["expenses"]
    assert not [e for e in events if e.type in ("app_installed", "tool_started", "tool_finished")]


async def test_a_suggest_then_install_of_a_premium_app_in_one_turn_draws_one_card(agent_db):
    offers = _offers()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "expenses"})]),
        ModelResponse(parts=[ToolCallPart(wire_name("apps.install"), {"app_id": "expenses"})]),
        ModelResponse(parts=[TextPart("Premium")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="cai app chi tieu"),
            [suggest_tool(offers), install_tool(offers)],
            Settings(),
            NoopMemory(),
            offers=offers,
            model=model,
        )
    )
    assert [e.app_id for e in events if e.type == "app_suggestion"] == ["expenses"]
    assert not [e for e in events if e.type == "app_installed"]


async def test_an_app_offered_earlier_in_the_conversation_draws_no_second_card(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    await Message(
        user_id=CTX.user_id, conversation_id=str(conversation.id), role="assistant", suggested_apps=["notes"]
    ).insert()
    offers = _offers()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "notes"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x", conversation_id=str(conversation.id)),
            [suggest_tool(offers)],
            Settings(),
            NoopMemory(),
            offers=offers,
            model=model,
        )
    )
    assert not [e for e in events if e.type == "app_suggestion"]
    assert offers.offered_before == {"notes"}


async def test_history_lines_carry_no_markers_and_a_textless_turn_is_skipped(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="ghi chi tieu 50k").insert()
    await Message(user_id=CTX.user_id, conversation_id=cid, role="assistant", suggested_apps=["expenses"]).insert()
    await Message(
        user_id=CTX.user_id, conversation_id=cid, role="assistant", content="Done.", installed_apps=["habits"]
    ).insert()
    seen: dict = {}
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="ok", conversation_id=cid),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )
    assert "assistant: Done." in seen["prompt"]
    assert "[offered app" not in seen["prompt"] and "[added app" not in seen["prompt"]
    assert seen["prompt"].count("assistant:") == 1


async def test_an_earlier_offer_is_named_in_the_prompt_block(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    await Message(user_id=CTX.user_id, conversation_id=cid, role="assistant", suggested_apps=["notes"]).insert()
    seen: dict = {}
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="ok", conversation_id=cid),
            [],
            Settings(),
            NoopMemory(),
            offers=_offers(),
            model=capture_system_prompt(seen),
        )
    )
    assert "Already offered in this conversation: notes." in seen["prompt"]


async def test_a_replay_repeats_the_install_event(agent_db):
    offers = _offers(unlockable={"todo": [todo_add.__tool__]})
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.install"), {"app_id": "todo"})]),
        ModelResponse(parts=[TextPart("Added")]),
    )
    request = ChatRequest(message="add todo", client_message_id="k-install")
    live = await _collect(
        run_turn(CTX, request, [install_tool(offers)], Settings(), NoopMemory(), offers=offers, model=model)
    )
    replayed = await _collect(
        run_turn(CTX, request, [install_tool(offers)], Settings(), NoopMemory(), offers=offers, model=model)
    )
    assert [e.app_id for e in live if e.type == "app_installed"] == ["todo"]
    assert [e.app_id for e in replayed if e.type == "app_installed"] == ["todo"]
    assert replayed[-1].type == "done"


async def test_the_prompt_lists_the_apps_the_user_can_install(agent_db):
    seen: dict = {}
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x"),
            [],
            Settings(),
            NoopMemory(),
            offers=_offers(),
            model=capture_system_prompt(seen),
        )
    )
    assert "Apps the user can add" in seen["prompt"]
    assert "- notes: Save a new note. Search the user's notes." in seen["prompt"]
    assert seen["prompt"].isascii()


async def test_with_nothing_left_to_install_the_prompt_has_no_such_section(agent_db):
    seen: dict = {}
    await _collect(
        run_turn(CTX, ChatRequest(message="x"), [], Settings(), NoopMemory(), model=capture_system_prompt(seen))
    )
    assert "Apps the user can add" not in seen["prompt"]


def test_first_sentence_keeps_its_full_stop_and_drops_the_rest():
    assert (
        first_sentence("Add a new task to the user's to-do list. Due dates are local.")
        == "Add a new task to the user's to-do list."
    )
    assert first_sentence("No full stop here") == "No full stop here"


async def test_a_successful_action_is_logged_with_its_card(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="thêm mua sữa"), [todo_add.__tool__], Settings(), NoopMemory(), model=model)
    )
    rows = await CTX.repo(AgentAction).find().to_list()
    assert [(r.app_id, r.tool, r.card.title if r.card else None) for r in rows] == [("todo", "todo.add", "Mua sữa")]
    assert rows[0].conversation_id == events[-1].conversation_id


async def test_reads_and_failures_are_not_activity(agent_db):
    model = _replies(
        ModelResponse(
            parts=[
                ToolCallPart(wire_name("todo.list"), {}),
                ToolCallPart(wire_name("todo.boom"), {}),
            ]
        ),
        ModelResponse(parts=[TextPart("ok")]),
    )
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x"),
            [todo_list.__tool__, todo_boom.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    assert await CTX.repo(AgentAction).find().count() == 0


async def test_a_trash_restore_is_a_step_and_not_activity(agent_db):
    # "trash" is no app the Activity screen can name; the restore keeps its trace step and leaves no row.
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("trash.restore"), {})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [trash_restore_stub.__tool__], Settings(), NoopMemory(), model=model)
    )
    assert [(e.tool, e.ok) for e in events if e.type == "tool_finished"] == [("trash.restore", True)]
    assert await CTX.repo(AgentAction).find().count() == 0


async def test_a_returned_error_is_a_failed_step_and_not_activity(agent_db):
    # Contract v2 §1.2: a miss answered as a dict is no action, and its step finishes ok=false, live and stored.
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.miss"), {"task_id": "x"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [todo_miss.__tool__], Settings(), NoopMemory(), model=model)
    )
    assert [(e.tool, e.ok) for e in events if e.type == "tool_finished"] == [("todo.miss", False)]
    assert await CTX.repo(AgentAction).find().count() == 0
    stored = await CTX.repo(Message).find_one(Message.role == "assistant")
    assert [(c.tool, c.ok) for c in stored.tool_calls] == [("todo.miss", False)]


async def test_an_app_suggestion_is_not_activity(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "notes"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    await _collect(
        run_turn(CTX, ChatRequest(message="x"), [suggest_tool(_offers())], Settings(), NoopMemory(), model=model)
    )
    assert await CTX.repo(AgentAction).find().count() == 0


async def test_an_action_without_a_card_is_logged_without_one(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.slow"), {"title": "x"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    await _collect(run_turn(CTX, ChatRequest(message="x"), [todo_slow.__tool__], Settings(), NoopMemory(), model=model))
    rows = await CTX.repo(AgentAction).find().to_list()
    assert [(r.tool, r.card) for r in rows] == [("todo.slow", None)]


async def test_each_action_keeps_its_own_card_and_none_carries_forward(agent_db):
    # The pairing resets at every tool_finished: a failure logs nothing, and a card-less success
    # after a carded one is logged without a card rather than inheriting the last one.
    model = _replies(
        ModelResponse(
            parts=[
                ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"}),
                ToolCallPart(wire_name("todo.boom"), {}),
                ToolCallPart(wire_name("todo.slow"), {"title": "x"}),
                ToolCallPart(wire_name("todo.add"), {"title": "Gọi mẹ"}),
            ]
        ),
        ModelResponse(parts=[TextPart("ok")]),
    )
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x"),
            [todo_add.__tool__, todo_boom.__tool__, todo_slow.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    rows = await CTX.repo(AgentAction).find().to_list()
    assert sorted((r.tool, r.card.title if r.card else "") for r in rows) == [
        ("todo.add", "Gọi mẹ"),
        ("todo.add", "Mua sữa"),
        ("todo.slow", ""),
    ]


async def test_an_action_is_logged_even_when_the_turn_ends_on_the_round_cap(agent_db):
    # The data changed before the cap tripped, so the log keeps it (the persist block runs on
    # every exit, and the activity write follows it).
    model = _replies(ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"})]))
    events = await _collect(
        run_turn(
            CTX, ChatRequest(message="x"), [todo_add.__tool__], Settings(agent_max_rounds=2), NoopMemory(), model=model
        )
    )
    assert events[-1].type == "error"
    # One row per successful call that ran before the cap, no more and no fewer.
    finished = [e for e in events if e.type == "tool_finished" and e.ok]
    assert finished
    assert await CTX.repo(AgentAction).find().count() == len(finished)


async def test_a_failed_activity_write_does_not_fail_the_turn(agent_db, monkeypatch):
    async def boom(self, **fields):
        if self._model is AgentAction:
            raise RuntimeError("mongo hiccup")
        return await original(self, **fields)

    from server.sdk.context import ScopedRepo

    original = ScopedRepo.insert
    monkeypatch.setattr(ScopedRepo, "insert", boom)
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [todo_add.__tool__], Settings(), NoopMemory(), model=model)
    )
    assert events[-1].type == "done"


_CURRENCY_ASK = ChatAsk(
    question="Ghi 14 bang tien nao?",
    options=[ChatAskOption(label="VND", value="VND"), ChatAskOption(label="USD", value="USD")],
)


async def _asking_conversation() -> tuple[str, str]:
    """A conversation whose latest reply asked VND or USD: its id and that reply's id."""
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="lunch 14").insert()
    asked = await Message(
        user_id=CTX.user_id, conversation_id=cid, role="assistant", content=_CURRENCY_ASK.question, ask=_CURRENCY_ASK
    ).insert()
    return cid, str(asked.id)


def _capture_user_prompt(into: dict) -> FunctionModel:
    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        into["user"] = [part.content for part in messages[0].parts if isinstance(part, UserPromptPart)]
        return ModelResponse(parts=[TextPart("ok")])

    return FunctionModel(respond)


async def test_history_shows_an_asks_options_and_a_tapped_answers_values(agent_db):
    cid, asked = await _asking_conversation()
    await Message(
        user_id=CTX.user_id,
        conversation_id=cid,
        role="user",
        content="USD",
        answer=ChatAnswer(to=asked, values=["USD"]),
    ).insert()
    seen: dict = {}
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="thanks", conversation_id=cid),
            [],
            Settings(),
            NoopMemory(),
            model=capture_system_prompt(seen),
        )
    )
    assert "assistant: Ghi 14 bang tien nao? [options: VND=VND; USD=USD]" in seen["prompt"]
    assert "user: USD [chose: USD]" in seen["prompt"]


async def test_a_multi_asks_line_says_so_and_its_suffix_counts_against_the_budget(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    ask = ChatAsk(
        question="Q?", options=[ChatAskOption(label="A", value="a"), ChatAskOption(label="B", value="b")], multi=True
    )
    await Message(user_id=CTX.user_id, conversation_id=cid, role="assistant", content="Q?", ask=ask).insert()
    line = "assistant: Q? [options: A=a; B=b] (multi)"
    assert await _history(CTX, cid, max_chars=len(line)) == [line]
    assert await _history(CTX, cid, max_chars=len("assistant: Q?")) == []


async def test_an_answering_turn_hands_the_model_the_values_it_chose_and_stores_the_answer(agent_db):
    cid, asked = await _asking_conversation()
    answer = ChatAnswer(to=asked, values=["USD"])
    seen: dict = {}
    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="USD", conversation_id=cid, answer=answer),
            [],
            Settings(),
            NoopMemory(),
            model=_capture_user_prompt(seen),
        )
    )
    assert seen["user"] == ["USD [chose: USD]"]
    stored = await Message.find_one(Message.conversation_id == cid, Message.content == "USD")
    assert stored.answer == answer


async def test_a_replay_repeats_the_question_and_its_ask(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    prompt = await Message(
        user_id=CTX.user_id, conversation_id=cid, role="user", content="lunch 14", client_message_id="k-ask"
    ).insert()
    await Message(
        user_id=CTX.user_id,
        conversation_id=cid,
        role="assistant",
        content=_CURRENCY_ASK.question,
        ask=_CURRENCY_ASK,
        reply_to=str(prompt.id),
    ).insert()
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="lunch 14", client_message_id="k-ask"),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("never")])),
        )
    )
    assert [e.type for e in events] == ["text", "ask", "done"]
    assert events[0].text == _CURRENCY_ASK.question and events[1].ask == _CURRENCY_ASK


def _ask_call(*labels: str, question: str = "Ghi 14 bang tien nao?") -> ToolCallPart:
    options = [{"label": label, "value": label} for label in labels or ("VND", "USD")]
    return ToolCallPart(wire_name(ASK_TOOL), {"question": question, "options": options})


async def test_a_turn_that_ends_on_chat_ask_streams_the_question_then_the_ask(agent_db):
    # The round's own prose is dropped: the question is the reply (plan ruling 1).
    model = _replies(ModelResponse(parts=[TextPart("Let me ask which currency."), _ask_call()]))
    events = await _collect(run_turn(CTX, ChatRequest(message="lunch 14"), [], Settings(), NoopMemory(), model=model))
    assert [e.type for e in events] == ["text", "ask", "done"]
    assert events[0].text == "Ghi 14 bang tien nao?"
    assert [o.value for o in events[1].ask.options] == ["VND", "USD"]
    stored = await Message.find_one(Message.role == "assistant")
    assert (stored.content, stored.ask) == ("Ghi 14 bang tien nao?", events[1].ask)
    # A platform tool: no step, no record, no activity row.
    assert stored.tool_calls == [] and await AgentAction.find_all().count() == 0


async def test_an_earlier_rounds_text_and_steps_still_stream_before_the_question(agent_db):
    model = _replies(
        ModelResponse(parts=[TextPart("Checking."), ToolCallPart(wire_name("todo.list"), {})]),
        ModelResponse(parts=[_ask_call()]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="lunch 14"), [todo_list.__tool__], Settings(), NoopMemory(), model=model)
    )
    assert [e.type for e in events] == ["text", "tool_started", "tool_finished", "text", "ask", "done"]
    stored = await Message.find_one(Message.role == "assistant")
    assert stored.content == "Checking.\n\nGhi 14 bang tien nao?"


async def test_a_bad_ask_goes_back_to_the_model_with_its_reason(agent_db):
    seen: list[str] = []
    calls = {"n": 0}

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        calls["n"] += 1
        seen.extend(p.content for m in messages for p in m.parts if isinstance(p, RetryPromptPart))
        return ModelResponse(parts=[_ask_call("VND", "VND") if calls["n"] == 1 else _ask_call()])

    events = await _collect(
        run_turn(CTX, ChatRequest(message="lunch 14"), [], Settings(), NoopMemory(), model=FunctionModel(respond))
    )
    assert [e.type for e in events] == ["text", "ask", "done"]
    assert any("same label" in str(content) for content in seen)


async def test_an_ask_that_never_comes_right_ends_the_turn_as_unavailable(agent_db):
    model = _replies(ModelResponse(parts=[_ask_call("VND", "VND")]))
    events = await _collect(run_turn(CTX, ChatRequest(message="lunch 14"), [], Settings(), NoopMemory(), model=model))
    assert events[-1].type == "error" and events[-1].error_code == "llm_unavailable"
    assert not [e for e in events if e.type == "ask"]


async def test_the_model_is_offered_chat_ask_beside_plain_text_and_told_when_to_use_it(agent_db):
    seen: dict = {}

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        seen["tools"] = [(t.name, t.parameters_json_schema) for t in info.output_tools]
        seen["text"] = info.allow_text_output
        seen["prompt"] = "\n".join(p.content for p in messages[0].parts if isinstance(p, SystemPromptPart))
        return ModelResponse(parts=[TextPart("ok")])

    await _collect(run_turn(CTX, ChatRequest(message="hi"), [], Settings(), NoopMemory(), model=FunctionModel(respond)))
    [(name, schema)] = seen["tools"]
    assert name == "chat__ask" and seen["text"] is True
    assert set(schema["properties"]) == {"question", "options", "multi"} and json.dumps(schema).isascii()
    assert ASK_RULE in seen["prompt"]


async def test_a_round_that_runs_a_tool_and_asks_keeps_the_step_and_drops_only_its_own_text(agent_db):
    add = ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})
    model = _replies(
        ModelResponse(parts=[TextPart("Checking."), ToolCallPart(wire_name("todo.list"), {})]),
        ModelResponse(parts=[TextPart("Adding, then asking."), add, _ask_call()]),
        # The ask beside the add goes back to the model, which asks again once it has the add's result.
        ModelResponse(parts=[_ask_call()]),
    )
    tools = [todo_list.__tool__, todo_add.__tool__]
    events = await _collect(
        run_turn(CTX, ChatRequest(message="lunch 14"), tools, Settings(), NoopMemory(), model=model)
    )
    steps = [(e.type, e.tool) for e in events if e.type in ("tool_started", "tool_finished")]
    assert steps == [
        ("tool_started", "todo.list"),
        ("tool_finished", "todo.list"),
        ("tool_started", "todo.add"),
        ("tool_finished", "todo.add"),
    ]
    assert [e.type for e in events][-2:] == ["ask", "done"]
    assert [e.text for e in events if e.type == "text"] == ["Checking.", "Ghi 14 bang tien nao?"]
    stored = await Message.find_one(Message.role == "assistant")
    assert [(r.tool, r.ok) for r in stored.tool_calls] == [("todo.list", True), ("todo.add", True)]
    assert stored.ask == events[-2].ask


class _Refund:
    def __init__(self, fails: bool = False) -> None:
        self.calls = 0
        self.fails = fails

    async def __call__(self) -> None:
        self.calls += 1
        if self.fails:
            raise RuntimeError("mongo down")


async def _ask_never_valid(refund: _Refund, model, tools=()) -> list:
    with capture_logs() as logs:
        events = await _collect(
            run_turn(
                CTX, ChatRequest(message="lunch 14"), list(tools), Settings(), NoopMemory(), model=model, refund=refund
            )
        )
    assert events[-1].type == "error" and events[-1].error_code == "llm_unavailable"
    return logs


async def test_an_ask_that_never_comes_right_on_a_turn_that_did_nothing_gives_the_unit_back_once(agent_db):
    refund = _Refund()
    logs = await _ask_never_valid(refund, _replies(ModelResponse(parts=[_ask_call("VND", "VND")])))
    assert refund.calls == 1
    [exhausted] = [log for log in logs if log["event"] == "chat_ask_retries_exhausted"]
    assert exhausted["refunded"] is True
    # A ModelRetry's message is _ask's own fixed text, so it is logged as it is.
    assert exhausted["reason"] == (
        "Two options have the same label. Give every option its own label and call chat.ask again."
    )


async def test_an_ask_that_fails_validation_logs_only_the_error_class(agent_db):
    # Security ruling: a ValidationError's text echoes the model's arguments, and through them the user's words.
    one_option = ToolCallPart(
        wire_name(ASK_TOOL), {"question": "Xoa SECRET?", "options": [{"label": "SECRET", "value": "SECRET"}]}
    )
    logs = await _ask_never_valid(_Refund(), _replies(ModelResponse(parts=[one_option])))
    [exhausted] = [log for log in logs if log["event"] == "chat_ask_retries_exhausted"]
    assert exhausted["reason"] == "ValidationError"


async def test_a_refund_that_fails_is_logged_and_the_turn_still_ends_unavailable(agent_db):
    refund = _Refund(fails=True)
    logs = await _ask_never_valid(refund, _replies(ModelResponse(parts=[_ask_call("VND", "VND")])))
    assert refund.calls == 1
    assert [log["log_level"] for log in logs if log["event"] == "quota_refund_failed"] == ["error"]


async def test_no_refund_once_a_tool_ran_earlier_in_the_turn(agent_db):
    # Security ruling: work done before a broken ask is not given away.
    refund = _Refund()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.list"), {})]),
        ModelResponse(parts=[_ask_call("VND", "VND")]),
    )
    logs = await _ask_never_valid(refund, model, [todo_list.__tool__])
    assert refund.calls == 0
    [exhausted] = [log for log in logs if log["event"] == "chat_ask_retries_exhausted"]
    assert exhausted["refunded"] is False


async def test_no_refund_once_a_platform_tool_ran_earlier_in_the_turn(agent_db):
    # A platform tool leaves no ToolCallRecord; it is still a tool the turn ran.
    refund = _Refund()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "notes"})]),
        ModelResponse(parts=[_ask_call("VND", "VND")]),
    )
    await _ask_never_valid(refund, model, [suggest_tool(_offers())])
    assert refund.calls == 0


async def test_no_refund_once_text_streamed_earlier_in_the_turn(agent_db, monkeypatch):
    # Through pydantic-ai a round with text either ends the run or calls a tool, so the stream is stubbed to
    # isolate the text half of the rule.
    async def streamed_then_never_valid(*args, **kwargs):
        yield ChatEvent.text_delta("Here is a long answer.")
        raise _AskNeverValid("Two options have the same label.", ran_tool=False)

    monkeypatch.setattr(loop, "_stream", streamed_then_never_valid)
    refund = _Refund()
    await _ask_never_valid(refund, _replies(ModelResponse(parts=[TextPart("unused")])))
    assert refund.calls == 0


_seen: dict = {}


@tool("todo.peek", "records the context it was called with")
async def todo_peek(ctx: AppContext) -> dict:
    _seen.update(
        conversation=ctx.conversation_id,
        turn=ctx.turn_id,
        previous=ctx.previous_turn,
        answer=ctx.answer,
        asked=ctx.asked,
    )
    return {"ok": True}


async def test_a_tool_sees_its_conversation_its_turn_and_the_values_tapped(agent_db):
    _seen.clear()
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    before = await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="Xoa ghi chu").insert()
    question = ChatAsk(
        question="Xoa ghi chu?",
        options=[ChatAskOption(label="Xoa", value="tok", destructive=True), ChatAskOption(label="Giu", value="keep")],
    )
    asking = await Message(
        user_id=CTX.user_id, conversation_id=cid, role="assistant", content=question.question, ask=question
    ).insert()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.peek"), {})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    request = ChatRequest(message="Xoa", conversation_id=cid, answer=ChatAnswer(to=str(asking.id), values=["tok"]))
    await _collect(run_turn(CTX, request, [todo_peek.__tool__], Settings(), NoopMemory(), model=model))
    prompt = await Message.find_one(Message.role == "user", Message.content == "Xoa")
    assert _seen == {
        "conversation": cid,
        "turn": str(prompt.id),
        "previous": str(before.id),
        "answer": ("tok",),
        "asked": ("tok", "keep"),
    }


async def test_a_conversations_first_turn_has_no_previous_turn_and_nothing_asked(agent_db):
    _seen.clear()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.peek"), {})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    await _collect(
        run_turn(CTX, ChatRequest(message="Xoa"), [todo_peek.__tool__], Settings(), NoopMemory(), model=model)
    )
    assert (_seen["previous"], _seen["answer"], _seen["asked"]) == (None, (), ())


async def test_the_previous_turn_is_the_latest_by_time_then_id(agent_db):
    # The conversation's own order (created_at, then _id), as history and check_answer read it: two user messages in
    # the same millisecond go by _id, and one inserted last but stamped earlier is not the latest.
    _seen.clear()
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    at = datetime(2026, 1, 1, 8, 0, tzinfo=UTC)
    user = {"user_id": CTX.user_id, "conversation_id": cid, "role": "user"}
    await Message(**user, content="first", created_at=at).insert()
    second = await Message(**user, content="second", created_at=at).insert()
    await Message(**user, content="stamped earlier", created_at=at - timedelta(minutes=1)).insert()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.peek"), {})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    request = ChatRequest(message="Xoa", conversation_id=cid)
    await _collect(run_turn(CTX, request, [todo_peek.__tool__], Settings(), NoopMemory(), model=model))
    assert _seen["previous"] == str(second.id)


async def _a_turn_that_asked(content: str, ask: ChatAsk | None = None) -> tuple[str, str]:
    """A conversation whose latest turn ended on `content`: its id and that turn's user message id."""
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    user = await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="xoa ghi chu Lich hoc").insert()
    await Message(
        user_id=CTX.user_id, conversation_id=cid, role="assistant", content=content, ask=ask, reply_to=str(user.id)
    ).insert()
    return cid, str(user.id)


async def _token(cid: str, turn: str, token: str, tool: str, key: str, **fields) -> None:
    row = {
        "user_id": CTX.user_id,
        "conversation_id": cid,
        "issued_turn": turn,
        "expires_at": utc_now() + timedelta(minutes=5),
    }
    await PendingConfirm(token=token, tool=tool, key=key, **(row | fields)).insert()


_DELETE_ASK = ChatAsk(
    question="Xoa ghi chu Lich hoc?",
    options=[ChatAskOption(label="Xoa", value="tokA", destructive=True), ChatAskOption(label="Giu", value="keep")],
)


async def test_the_latest_ask_shows_its_live_token_with_the_tool_and_arguments_it_was_issued_for(agent_db):
    # Audit 2: the model never sees the call that issued a token, so the next turn hands it the arguments to repeat.
    cid, turn = await _a_turn_that_asked(_DELETE_ASK.question, _DELETE_ASK)
    await _token(cid, turn, "tokA", "notes.delete", '{"note_id":"n1"}')
    line = (
        "assistant: Xoa ghi chu Lich hoc? [options: Xoa=tokA; Giu=keep]"
        ' [confirm tokA for notes.delete {"note_id":"n1"}]'
    )
    assert (await _history(CTX, cid, max_chars=10_000))[-1] == line
    # The suffix counts against the budget like the rest of the line.
    assert await _history(CTX, cid, max_chars=len(line) + len("user: xoa ghi chu Lich hoc"))
    assert await _history(CTX, cid, max_chars=len(line) - 1) == []


async def test_a_delete_asked_in_prose_shows_its_token_too(agent_db):
    cid, turn = await _a_turn_that_asked("Ban chac chan muon xoa viec Mua sua?")
    await _token(cid, turn, "tokP", "todo.delete", '{"task_id":"t1"}')
    # A key field that is not an argument pins the target but is not shown (shopping.clear_checked's bought ids).
    await _token(cid, turn, "tokC", "shopping.clear_checked", '{"_ids":["i1","i2"]}')
    assert (await _history(CTX, cid, max_chars=10_000))[-1] == (
        'assistant: Ban chac chan muon xoa viec Mua sua? [confirm tokP for todo.delete {"task_id":"t1"}]'
        " [confirm tokC for shopping.clear_checked {}]"
    )


async def test_a_used_expired_older_or_someone_elses_token_is_never_shown(agent_db):
    cid, turn = await _a_turn_that_asked(_DELETE_ASK.question, _DELETE_ASK)
    older = await Message(
        user_id=CTX.user_id,
        conversation_id=cid,
        role="user",
        content="earlier",
        created_at=utc_now() - timedelta(hours=1),
    ).insert()
    key = '{"note_id":"n1"}'
    await _token(cid, turn, "used", "notes.delete", key, used_at=utc_now())
    await _token(cid, turn, "expired", "notes.delete", key, expires_at=utc_now() - timedelta(seconds=1))
    await _token(cid, str(older.id), "older", "notes.delete", key)
    await _token(cid, turn, "theirs", "notes.delete", key, user_id="u2")
    await _token("c-elsewhere", turn, "elsewhere", "notes.delete", key)
    assert (await _history(CTX, cid, max_chars=10_000))[-1] == (
        "assistant: Xoa ghi chu Lich hoc? [options: Xoa=tokA; Giu=keep]"
    )


async def test_tokens_are_not_shown_once_a_newer_message_has_no_reply(agent_db):
    # A turn that stored no reply: the latest reply answers an older message, whose tokens are dead.
    cid, turn = await _a_turn_that_asked(_DELETE_ASK.question, _DELETE_ASK)
    await _token(cid, turn, "tokA", "notes.delete", '{"note_id":"n1"}')
    await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="hello?").insert()
    assert "[confirm" not in "\n".join(await _history(CTX, cid, max_chars=10_000))


async def test_tokens_of_a_reply_stored_empty_ride_on_no_line(agent_db):
    # A delete ran, then the ask never came right: the reply is stored with no text, and its line is skipped. Its
    # tokens must not land on the older reply above it, whose turn never issued them.
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    first = await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="lunch 14").insert()
    await Message(
        user_id=CTX.user_id, conversation_id=cid, role="assistant", content="Logged.", reply_to=str(first.id)
    ).insert()
    second = await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="xoa ghi chu").insert()
    await Message(
        user_id=CTX.user_id,
        conversation_id=cid,
        role="assistant",
        content="",
        reply_to=str(second.id),
        error_code="llm_unavailable",
    ).insert()
    await _token(cid, str(second.id), "tokE", "notes.delete", '{"note_id":"n1"}')
    history = await _history(CTX, cid, max_chars=10_000)
    assert history == ["user: lunch 14", "assistant: Logged.", "user: xoa ghi chu"]


async def test_a_tapped_answer_anchors_the_reply_language_on_the_question_it_answers(agent_db):
    # Final review, Important 1: a tap's message is a label such as USD, which says nothing about the language.
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="Chi 14 cho bữa trưa").insert()
    question = "Ghi 14 bằng tiền nào?"
    ask = ChatAsk(
        question=question,
        options=[ChatAskOption(label="VND", value="VND"), ChatAskOption(label="USD", value="USD")],
    )
    asking = await Message(
        user_id=CTX.user_id, conversation_id=cid, role="assistant", content=question, ask=ask
    ).insert()
    seen: dict = {}
    request = ChatRequest(message="USD", conversation_id=cid, answer=ChatAnswer(to=str(asking.id), values=["USD"]))
    await _collect(run_turn(CTX, request, [], Settings(), NoopMemory(), model=capture_system_prompt(seen)))
    last = seen["prompt"].split("\n\n")[-1]
    assert last.startswith(f'The user is answering your question "{question}" by tapping an option.')
    assert "language that question is written in" in last
    assert "current message begins" not in last


async def test_an_ask_beside_another_tool_call_goes_back_until_the_model_has_seen_its_result(agent_db):
    # A delete and an ask in one response: the ask was written before the delete's token existed.
    seen: list[str] = []
    calls = {"n": 0}

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        calls["n"] += 1
        seen.extend(str(p.content) for m in messages for p in m.parts if isinstance(p, RetryPromptPart))
        if calls["n"] == 1:
            return ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"}), _ask_call()])
        return ModelResponse(parts=[_ask_call()])

    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="lunch 14"),
            [todo_add.__tool__],
            Settings(),
            NoopMemory(),
            model=FunctionModel(respond),
        )
    )
    assert [e.type for e in events][-2:] == ["ask", "done"]
    assert calls["n"] == 2
    assert any("same response as another tool" in content for content in seen)
