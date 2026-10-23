import json

import pytest
from pydantic_ai.exceptions import UnexpectedModelBehavior
from pydantic_ai.messages import ModelMessage, ModelResponse, ToolCallPart, UserPromptPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

from server.agent.memory import MergedFact
from server.maintenance import purge_language_facts as purge_module
from server.maintenance.purge_language_facts import classify, purge, split_facts
from server.models import UserMemory


def _facts_in(messages: list[ModelMessage]) -> list[str]:
    prompt = next(
        part.content
        for message in messages
        for part in message.parts
        if isinstance(part, UserPromptPart) and isinstance(part.content, str)
    )
    return json.loads(prompt.rsplit("Facts:\n", 1)[1])


def _answer(info: AgentInfo, out: list[dict]) -> ModelResponse:
    return ModelResponse(parts=[ToolCallPart(tool_name=info.output_tools[0].name, args={"response": out})])


def _flagging_model(marker: str) -> FunctionModel:
    """Echoes the prompt's facts in order, flagging those that contain `marker`."""

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        return _answer(info, [{"text": f, "about_language": marker in f} for f in _facts_in(messages)])

    return FunctionModel(respond)


def _counting(respond) -> tuple[FunctionModel, list[int]]:
    calls: list[int] = []

    def wrapped(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        calls.append(1)
        return respond(messages, info)

    return FunctionModel(wrapped), calls


async def test_classify_returns_every_fact_with_its_flag():
    result = await classify(_flagging_model("speaks"), ["User likes cats", "User speaks Japanese"])

    assert [(f.text, f.about_language) for f in result] == [
        ("User likes cats", False),
        ("User speaks Japanese", True),
    ]


def test_split_facts_pairs_by_position():
    verdict = [MergedFact(text="a", about_language=False), MergedFact(text="b", about_language=True)]

    assert split_facts(["a", "b"], verdict) == (["a"], ["b"])


@pytest.mark.parametrize(
    "echo",
    [
        [("b", True), ("a", False)],  # reordered
        [("a", False)],  # one dropped
        [("a", False), ("B (reworded)", True)],  # reworded
    ],
)
async def test_a_bad_echo_retries_then_fails_loudly(echo):
    model, calls = _counting(lambda messages, info: _answer(info, [{"text": t, "about_language": f} for t, f in echo]))

    with pytest.raises(UnexpectedModelBehavior):
        await classify(model, ["a", "b"])

    assert len(calls) == 2


async def test_an_echo_that_only_collapses_whitespace_is_accepted():
    model, _ = _counting(lambda messages, info: _answer(info, [{"text": "a   b\n", "about_language": True}]))

    assert [f.about_language for f in await classify(model, ["a b"])] == [True]


async def test_a_reworded_echo_retries_then_the_user_is_skipped_not_dropped(core_db):
    await UserMemory(user_id="u1", facts=["User likes cats", "User speaks Japanese"]).insert()
    model, calls = _counting(
        lambda messages, info: _answer(
            info,
            [
                {"text": "User likes cats", "about_language": False},
                {"text": "The user speaks Japanese", "about_language": True},
            ],
        )
    )

    dropped, skipped = await purge(model, apply=True, echo=lambda _line: None)

    assert dropped == {}
    assert list(skipped) == ["u1"]
    assert len(calls) == 2
    stored = await UserMemory.find_one(UserMemory.user_id == "u1")
    assert stored is not None
    assert stored.facts == ["User likes cats", "User speaks Japanese"]


async def test_one_failing_user_does_not_stop_the_next_and_is_reported(core_db):
    await UserMemory(user_id="u1", facts=["User fails"]).insert()
    await UserMemory(user_id="u2", facts=["User likes cats", "User speaks Japanese"]).insert()

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        facts = _facts_in(messages)
        if facts == ["User fails"]:
            raise ConnectionError("network down")
        return _answer(info, [{"text": f, "about_language": "speaks" in f} for f in facts])

    lines: list[str] = []
    dropped, skipped = await purge(FunctionModel(respond), apply=True, echo=lines.append)

    assert dropped == {"u2": ["User speaks Japanese"]}
    assert set(skipped) == {"u1"}
    assert "ConnectionError" in skipped["u1"]
    assert any("u1" in line and "skipped" in line and "ConnectionError" in line for line in lines)
    assert any("u2" in line and "User speaks Japanese" in line for line in lines)
    stored = await UserMemory.find_one(UserMemory.user_id == "u2")
    assert stored is not None
    assert stored.facts == ["User likes cats"]


async def test_dry_run_reports_but_writes_nothing(core_db):
    await UserMemory(user_id="u1", facts=["User likes cats", "User speaks Japanese"]).insert()
    await UserMemory(user_id="u2", facts=["User likes tea"]).insert()

    dropped, skipped = await purge(_flagging_model("speaks"), apply=False, echo=lambda _line: None)

    assert dropped == {"u1": ["User speaks Japanese"]}
    assert skipped == {}
    stored = await UserMemory.find_one(UserMemory.user_id == "u1")
    assert stored is not None
    assert stored.facts == ["User likes cats", "User speaks Japanese"]


async def test_a_fact_a_live_merge_writes_during_the_run_survives_apply(core_db, monkeypatch):
    await UserMemory(user_id="u1", facts=["User likes cats", "User speaks Japanese"]).insert()
    real_classify = purge_module.classify

    async def classify_then_merge(model, facts):
        verdict = await real_classify(model, facts)
        # A live merge lands between the verdict and the write.
        await UserMemory.find_one(UserMemory.user_id == "u1").update({"$push": {"facts": "User likes tea"}})
        return verdict

    monkeypatch.setattr(purge_module, "classify", classify_then_merge)

    await purge(_flagging_model("speaks"), apply=True, echo=lambda _line: None)

    stored = await UserMemory.find_one(UserMemory.user_id == "u1")
    assert stored is not None
    assert stored.facts == ["User likes cats", "User likes tea"]


async def test_apply_drops_only_the_flagged_facts_by_position(core_db):
    await UserMemory(user_id="u1", facts=["User likes cats", "User speaks Japanese"]).insert()
    await UserMemory(user_id="u2", facts=["User likes tea"]).insert()

    await purge(_flagging_model("speaks"), apply=True, echo=lambda _line: None)

    u1 = await UserMemory.find_one(UserMemory.user_id == "u1")
    u2 = await UserMemory.find_one(UserMemory.user_id == "u2")
    assert u1 is not None and u2 is not None
    assert u1.facts == ["User likes cats"]
    assert u2.facts == ["User likes tea"]
