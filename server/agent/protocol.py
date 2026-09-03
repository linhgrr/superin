"""The chat wire contract.

Deliberately ONE flat model with a `type` discriminator rather than a union
of per-variant models. The natural Python shape would be
`Union[TextDelta, ToolStarted, ...]`, but openapi-generator's Kotlin output
for a `oneOf` is a version-dependent sealed-class approximation that does not
round-trip cleanly with kotlinx-serialization — and "the backend generates the
client's types" is a project rule with a CI gate behind it. A shape that
generates cleanly wins over a shape that reads better in Python.
"""

from typing import Literal

from pydantic import BaseModel, Field, field_validator

EventType = Literal["text", "tool_started", "tool_finished", "card", "done", "error"]


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=4_000)
    conversation_id: str | None = None

    @field_validator("message")
    @classmethod
    def _not_blank(cls, value: str) -> str:
        stripped = value.strip()
        if not stripped:
            raise ValueError("message must not be blank")
        return stripped


class ChatCard(BaseModel):
    """A tappable result in the chat stream.

    Names an app rather than a URL: the client derives the destination with
    AppRegistry.routeOf(app_id). The backend does not know the client's route
    strings, and should not — 2b changed them.
    """

    app_id: str
    title: str
    subtitle: str | None = None


class ChatEvent(BaseModel):
    type: EventType
    text: str | None = None
    tool: str | None = None
    ok: bool | None = None
    card: ChatCard | None = None
    message_id: str | None = None
    conversation_id: str | None = None
    error_code: str | None = None

    def to_sse_data(self) -> str:
        # exclude_none because this is emitted once per streamed token; the
        # difference between 8 null fields and 0 is most of the payload.
        return self.model_dump_json(exclude_none=True)

    # Constructors are named `text_delta`/`card_event` rather than `text`/
    # `card` because a classmethod cannot share a name with a field on the
    # same model (R114) — the wire field names `text`/`card` are the actual
    # contract and are unaffected.
    @classmethod
    def text_delta(cls, value: str) -> "ChatEvent":
        return cls(type="text", text=value)

    @classmethod
    def tool_started(cls, tool: str) -> "ChatEvent":
        return cls(type="tool_started", tool=tool)

    @classmethod
    def tool_finished(cls, tool: str, ok: bool) -> "ChatEvent":
        return cls(type="tool_finished", tool=tool, ok=ok)

    @classmethod
    def card_event(cls, card: ChatCard) -> "ChatEvent":
        return cls(type="card", card=card)

    @classmethod
    def done(cls, message_id: str, conversation_id: str) -> "ChatEvent":
        return cls(type="done", message_id=message_id, conversation_id=conversation_id)

    @classmethod
    def error(cls, code: str) -> "ChatEvent":
        return cls(type="error", error_code=code)
