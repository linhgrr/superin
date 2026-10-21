import asyncio

import pytest
from pydantic_ai.messages import ModelMessage, ModelResponse, ToolCallPart, UserPromptPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

import server.agent.memory as memory_module
from server.agent.memory import FactMemory, MemoryProvider, NoopMemory, drain_memory_tasks
from server.models import UserMemory
from server.sdk import AppContext
from server.tests.conftest import make_settings


class CannedModel:
    def __init__(self, output: object) -> None:
        self.output = output
        self.calls: list[list[ModelMessage]] = []
        self.model = FunctionModel(self._respond)

    def _respond(self, messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        self.calls.append(messages)
        if isinstance(self.output, Exception):
            raise self.output
        tool = info.output_tools[0]
        return ModelResponse(parts=[ToolCallPart(tool_name=tool.name, args={"response": self.output})])


class RecordingLogger:
    def __init__(self) -> None:
        self.warnings: list[tuple[str, dict]] = []
        self.exceptions: list[str] = []

    def warning(self, event: str, **values) -> None:
        self.warnings.append((event, values))

    def exception(self, event: str, **_values) -> None:
        self.exceptions.append(event)

    def info(self, _event: str, **_values) -> None:
        return None


async def test_noop_recall_returns_nothing():
    assert await NoopMemory().recall(AppContext(user_id="u1"), "hi") == []


async def test_noop_remember_is_a_no_op_and_does_not_raise():
    await NoopMemory().remember(AppContext(user_id="u1"), "hi", "hello")


def test_noop_satisfies_the_protocol():
    # A real provider must be swappable without touching the loop, which only
    # holds if the protocol is actually structural.
    assert isinstance(NoopMemory(), MemoryProvider)


async def test_recall_returns_only_the_users_capped_facts(core_db):
    await UserMemory(user_id="u1", facts=["one", "two", "three"]).insert()
    await UserMemory(user_id="u2", facts=["other"]).insert()
    memory = FactMemory(CannedModel([]).model, make_settings(memory_enabled=True, memory_max_facts=2))

    assert await memory.recall(AppContext(user_id="u1"), "ignored") == ["one", "two"]
    assert await memory.recall(AppContext(user_id="missing"), "ignored") == []


async def test_recall_skips_facts_about_the_users_language(core_db):
    # The merge no longer writes these, but one stored before it, or one a merge lets slip,
    # still answers that user's English messages in Vietnamese (tools/evals/language_drift.py).
    kept = [
        "User spent $14 on lunch today.",
        "User is planning a trip to Vietnam.",
        "User pays in Vietnamese dong.",
        "User has English class on Mondays at 18:00.",
        "Người dùng có mục tiêu uống đủ 8 ly nước mỗi ngày",
    ]
    language = [
        "User communicates in Vietnamese.",
        "User prefers replies in English",
        "User writes to the assistant in Vietnamese",
        "User's preferred language is Vietnamese.",
        "User prefers Vietnamese.",
        "User is learning English.",
        "Người dùng dùng tiếng Việt",
        "Người dùng giao tiếp bằng tiếng Anh",
        "Ngôn ngữ ưa thích: tiếng Việt",
    ]
    await UserMemory(user_id="u1", facts=[*language[:4], *kept, *language[4:]]).insert()
    memory = FactMemory(CannedModel([]).model, make_settings(memory_enabled=True, memory_max_facts=50))

    assert await memory.recall(AppContext(user_id="u1"), "Spent $14 on lunch") == kept


async def test_merge_normalizes_caps_and_upserts(core_db):
    await UserMemory(user_id="u1", facts=["old one", "old two"]).insert()
    raw = [
        "old one",
        "  likes tea\nvery much  ",
        "likes tea very much",
        "x" * 250,
        *[f"fact {i}" for i in range(60)],
    ]
    fake = CannedModel(raw)
    memory = FactMemory(fake.model, make_settings(memory_enabled=True, memory_max_facts=50))

    await memory.merge(AppContext(user_id="u1"), "u" * 700, "r" * 700)

    stored = await UserMemory.find_one(UserMemory.user_id == "u1")
    assert stored is not None
    assert await UserMemory.find(UserMemory.user_id == "u1").count() == 1
    assert len(stored.facts) == 50
    assert stored.facts[:3] == ["old one", "likes tea very much", "x" * 200]
    assert stored.facts[-1] == "fact 46"
    prompt = next(
        part.content
        for message in fake.calls[0]
        for part in message.parts
        if isinstance(part, UserPromptPart) and isinstance(part.content, str)
    )
    assert "u" * 700 in prompt
    assert "r" * 500 in prompt
    assert "r" * 501 not in prompt


def test_merge_never_keeps_a_fact_about_the_users_language():
    # A recalled "User communicates in Vietnamese." outvoted the reply-language rule for
    # every English message that user sent (tools/evals/language_drift.py). The merge is
    # where such a fact is born and the only place an existing one is dropped.
    prompt = memory_module._merge_prompt(["User communicates in Vietnamese."], "Spent $14 on lunch", "Logged.")
    assert "Never record which language the user writes in" in prompt
    assert "drop any such fact" in prompt


@pytest.mark.parametrize("proposed", [[], ["new one", "new two", "new three", "new four"]])
async def test_anti_wipe_keeps_established_profile_and_warns(core_db, monkeypatch, proposed):
    original = ["one", "two", "three", "four"]
    await UserMemory(user_id="u1", facts=original).insert()
    fake = CannedModel(proposed)
    logger = RecordingLogger()
    monkeypatch.setattr(memory_module, "logger", logger)

    await FactMemory(fake.model, make_settings(memory_enabled=True)).merge(AppContext(user_id="u1"), "hi", "ok")

    stored = await UserMemory.find_one(UserMemory.user_id == "u1")
    assert stored is not None
    assert stored.facts == original
    assert logger.warnings == [("memory_merge_rejected", {"existing_count": 4, "proposed_count": len(proposed)})]


async def test_empty_reply_skips_model_and_write(core_db):
    fake = CannedModel(["new fact"])
    memory = FactMemory(fake.model, make_settings(memory_enabled=True))

    await memory.remember(AppContext(user_id="u1"), "failed turn", "")
    await drain_memory_tasks()

    assert fake.calls == []
    assert await UserMemory.find(UserMemory.user_id == "u1").count() == 0


async def test_malformed_model_output_is_a_no_op_after_one_retry(core_db, monkeypatch):
    fake = CannedModel("not a list")
    logger = RecordingLogger()
    monkeypatch.setattr(memory_module, "logger", logger)

    await FactMemory(fake.model, make_settings(memory_enabled=True)).merge(AppContext(user_id="u1"), "hi", "ok")

    assert len(fake.calls) == 2
    assert await UserMemory.find(UserMemory.user_id == "u1").count() == 0
    assert logger.warnings == [("memory_merge_invalid_output", {})]


async def test_merge_and_recall_are_isolated_per_user(core_db):
    await UserMemory(user_id="u2", facts=["B stays"]).insert()
    memory = FactMemory(CannedModel(["new A"]).model, make_settings(memory_enabled=True))

    await memory.merge(AppContext(user_id="u1"), "changed", "noted")

    assert await memory.recall(AppContext(user_id="u1"), "ignored") == ["new A"]
    assert await memory.recall(AppContext(user_id="u2"), "ignored") == ["B stays"]


async def test_remember_never_raises_when_background_merge_fails(core_db, monkeypatch):
    fake = CannedModel(RuntimeError("model broke"))
    logger = RecordingLogger()
    monkeypatch.setattr(memory_module, "logger", logger)
    memory = FactMemory(fake.model, make_settings(memory_enabled=True))

    await memory.remember(AppContext(user_id="u1"), "hi", "ok")
    await drain_memory_tasks()

    assert len(fake.calls) == 1
    assert logger.exceptions == ["memory_merge_failed"]
    assert await UserMemory.find(UserMemory.user_id == "u1").count() == 0


async def test_pending_memory_work_is_bounded_per_user(core_db, monkeypatch):
    logger = RecordingLogger()
    monkeypatch.setattr(memory_module, "logger", logger)
    memory = FactMemory(
        CannedModel([]).model,
        make_settings(memory_enabled=True, memory_max_pending_tasks_per_user=1),
    )
    release = asyncio.Event()
    started = asyncio.Event()
    calls = 0

    async def slow_merge(*_args):
        nonlocal calls
        calls += 1
        started.set()
        await release.wait()

    monkeypatch.setattr(memory, "merge", slow_merge)
    await memory.remember(AppContext(user_id="u1"), "one", "reply")
    await started.wait()
    await memory.remember(AppContext(user_id="u1"), "two", "reply")
    await memory.remember(AppContext(user_id="u2"), "other user", "reply")
    await asyncio.sleep(0)

    assert calls == 2
    assert logger.warnings == [("memory_user_task_capacity_reached", {"user_id": "u1", "pending_count": 1})]
    release.set()
    await drain_memory_tasks()
