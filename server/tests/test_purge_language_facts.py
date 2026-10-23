import json

from pydantic_ai.messages import ModelMessage, ModelResponse, ToolCallPart, UserPromptPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

from server.maintenance.purge_language_facts import classify, purge
from server.models import UserMemory


def _flagging_model(marker: str) -> FunctionModel:
    """Flags every fact in the prompt's facts list that contains `marker`, returns the rest unchanged."""

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        prompt = next(
            part.content
            for message in messages
            for part in message.parts
            if isinstance(part, UserPromptPart) and isinstance(part.content, str)
        )
        facts = json.loads(prompt.rsplit("Facts:\n", 1)[1])
        out = [{"text": f, "about_language": marker in f} for f in facts]
        return ModelResponse(parts=[ToolCallPart(tool_name=info.output_tools[0].name, args={"response": out})])

    return FunctionModel(respond)


async def test_classify_returns_every_fact_with_its_flag():
    result = await classify(_flagging_model("speaks"), ["User likes cats", "User speaks Japanese"])

    assert [(f.text, f.about_language) for f in result] == [
        ("User likes cats", False),
        ("User speaks Japanese", True),
    ]


async def test_dry_run_reports_but_writes_nothing(core_db):
    await UserMemory(user_id="u1", facts=["User likes cats", "User speaks Japanese"]).insert()
    await UserMemory(user_id="u2", facts=["User likes tea"]).insert()

    dropped = await purge(_flagging_model("speaks"), apply=False)

    assert dropped == {"u1": ["User speaks Japanese"]}
    stored = await UserMemory.find_one(UserMemory.user_id == "u1")
    assert stored is not None
    assert stored.facts == ["User likes cats", "User speaks Japanese"]


async def test_apply_drops_only_the_flagged_facts(core_db):
    await UserMemory(user_id="u1", facts=["User likes cats", "User speaks Japanese"]).insert()
    await UserMemory(user_id="u2", facts=["User likes tea"]).insert()

    await purge(_flagging_model("speaks"), apply=True)

    u1 = await UserMemory.find_one(UserMemory.user_id == "u1")
    u2 = await UserMemory.find_one(UserMemory.user_id == "u2")
    assert u1 is not None and u2 is not None
    assert u1.facts == ["User likes cats"]
    assert u2.facts == ["User likes tea"]
