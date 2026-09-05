import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai.messages import ModelMessage, ModelResponse, TextPart, ToolCallPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

from server.agent.memory import NoopMemory
from server.agent.models import AGENT_DOCUMENTS, Conversation, Message
from server.agent.protocol import ChatRequest
from server.agent.registry import wire_name
from server.agent.loop import run_turn
from server.config import Settings
from server.sdk import AppContext, tool
from server.tests.conftest import TEST_DB

CTX = AppContext(user_id="u1")


@tool("todo.add", "add a task")
async def todo_add(ctx: AppContext, title: str) -> dict:
    return {"id": "t1", "title": title, "display": {"app_id": "todo", "title": title}}


@tool("todo.boom", "always fails")
async def todo_boom(ctx: AppContext) -> dict:
    raise RuntimeError("kaboom")


@pytest.fixture
async def agent_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(database=client[TEST_DB], document_models=AGENT_DOCUMENTS)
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


async def _collect(events):
    return [event async for event in events]


async def test_a_text_only_turn_streams_text_then_done(agent_db):
    model = _replies(ModelResponse(parts=[TextPart("Xin chào")]))
    events = await _collect(
        run_turn(CTX, ChatRequest(message="hi"), [], Settings(), NoopMemory(), model=model)
    )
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


async def test_a_failing_tool_does_not_end_the_turn(agent_db):
    # Spec section 4: the model gets a structured error and carries on.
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
        run_turn(
            CTX, ChatRequest(message="x"), [todo_add.__tool__], settings, NoopMemory(), model=model
        )
    )
    assert sum(1 for e in events if e.type == "tool_started") <= 3
    # And it still terminates with an event the client can act on.
    assert events[-1].type in {"done", "error"}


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
