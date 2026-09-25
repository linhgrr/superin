from pydantic_ai.messages import ModelResponse, ToolCallPart
from pydantic_ai.models.function import FunctionModel

from server.agent.compose import NotificationDraft, compose_notification
from server.sdk import AppContext, TriggerEvent
from server.tests.conftest import make_settings

CTX = AppContext(user_id="u1")
SETTINGS = make_settings(notify_compose_timeout_seconds=5)
EVENTS = [TriggerEvent(key="k1", type="todo_due", params={"title": "Buy milk"}, compose=True)]


def _final(title: str, body: str) -> FunctionModel:
    # Tool-mode structured output: the final answer is a `final_result` tool call,
    # not text. Returning TextPart would never satisfy output_type=NotificationDraft.
    return FunctionModel(
        lambda messages, info: ModelResponse(
            parts=[ToolCallPart(tool_name="final_result", args={"title": title, "body": body})]
        )
    )


async def test_compose_returns_a_draft_from_the_model():
    draft = await compose_notification(
        CTX, EVENTS, [], _final("Reminder", "Buy milk is due soon"), SETTINGS, "en", "UTC"
    )
    assert isinstance(draft, NotificationDraft)
    assert draft.title == "Reminder" and draft.body == "Buy milk is due soon"


async def test_compose_clips_overlong_fields():
    draft = await compose_notification(CTX, EVENTS, [], _final("T" * 200, "B" * 400), SETTINGS, "en", "UTC")
    assert len(draft.title) == 80 and len(draft.body) == 240


async def test_compose_rejects_a_draft_containing_a_url():
    draft = await compose_notification(
        CTX, EVENTS, [], _final("Deal", "click https://evil.example"), SETTINGS, "en", "UTC"
    )
    assert draft is None


async def test_compose_returns_none_on_a_blank_draft():
    draft = await compose_notification(CTX, EVENTS, [], _final("  ", "  "), SETTINGS, "en", "UTC")
    assert draft is None


async def test_compose_tools_run_in_the_users_timezone(monkeypatch):
    # The composer's prompt shows the user's clock, so its tools must see the same zone:
    # otherwise their local-time fields go missing and a naive datetime argument reads as UTC.
    from server.agent import compose

    seen = {}
    real = compose.build_toolset

    def spy(defs, ctx, max_chars):
        seen["timezone"] = ctx.timezone
        return real(defs, ctx, max_chars)

    monkeypatch.setattr(compose, "build_toolset", spy)
    await compose_notification(CTX, EVENTS, [], _final("T", "B"), SETTINGS, "vi", "Asia/Bangkok")
    assert seen["timezone"] == "Asia/Bangkok"
