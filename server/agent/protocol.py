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

# ChatCard lives in models because Message stores it; re-exported here as the wire contract.
from server.agent.models import AgentAction, ChatAnswer, ChatAsk, ChatCard, Conversation, Message, ReportReason
from server.sdk import UtcMillis

EventType = Literal[
    "text", "tool_started", "tool_finished", "card", "app_suggestion", "app_installed", "ask", "done", "error"
]


class ReportRequest(BaseModel):
    reason: ReportReason
    note: str | None = Field(default=None, max_length=500)


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=4_000)
    conversation_id: str | None = None
    timezone: str | None = None
    # The device's 12/24-hour setting, which every card in the turn is drawn with: the reply's
    # clock times follow it too. Absent from older clients.
    clock: Literal["12h", "24h"] | None = None
    # Minted by the client once per message and resent on every retry of it: a retry of a turn
    # the server already ran replays it rather than running its tools again.
    client_message_id: str | None = Field(default=None, min_length=1, max_length=64)
    # A tap on the latest reply's options (chat-ask spec §1.4); `message` still carries the labels the user sees.
    # Checked against the stored ask before the stream opens (api.check_answer).
    answer: ChatAnswer | None = None

    @field_validator("message")
    @classmethod
    def _not_blank(cls, value: str) -> str:
        stripped = value.strip()
        if not stripped:
            raise ValueError("message must not be blank")
        return stripped

    @field_validator("timezone")
    @classmethod
    def _known_timezone_or_none(cls, value: str | None) -> str | None:
        from server.sdk.datetime_utils import known_timezone_or_none

        return known_timezone_or_none(value)

    @field_validator("clock", mode="before")
    @classmethod
    def _known_clock_or_none(cls, value: object) -> object:
        # Like the timezone: a value a newer client invents must not cost the user the turn.
        return value if value in ("12h", "24h") else None


class ChatEvent(BaseModel):
    """One `data:` line of `POST /v1/chat`'s SSE stream.

    Wire contract: every stream ends with exactly one terminal event, `done`
    or `error`. Nothing follows it. A stream that reaches EOF without one is
    itself an error; the client must synthesize a local failure rather than
    treat the turn as complete — Anthropic's and OpenAI's own SDKs raise on a
    stream that ends before its terminal event. Clients must ignore event
    `type`s they do not know, so a future event type can be added without
    breaking an older client.

    `error`'s `error_code` is deliberately flat rather than the
    `{code, params, request_id}` shape `server/errors.py` uses for a normal
    HTTP error envelope: no stream error carries `params` today, and
    `request_id` already travels on this same response as the
    `X-Request-Id` header (`server/middleware.py`). Revisit if a stream error
    ever needs to carry structured params.
    """

    type: EventType
    text: str | None = None
    tool: str | None = None
    ok: bool | None = None
    card: ChatCard | None = None
    message_id: str | None = None
    conversation_id: str | None = None
    error_code: str | None = None
    app_id: str | None = None  # set on `app_suggestion` and `app_installed`
    ask: ChatAsk | None = None  # set on `ask`

    def to_sse_data(self) -> str:
        # exclude_none because this is emitted once per streamed token; the
        # difference between 8 null fields and 0 is most of the payload.
        return self.model_dump_json(exclude_none=True)

    # Constructors are named `text_delta`/`card_event` rather than `text`/
    # `card` because a classmethod cannot share a name with a field on the
    # same model — the wire field names `text`/`card` are the actual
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
    def app_suggestion(cls, app_id: str) -> "ChatEvent":
        return cls(type="app_suggestion", app_id=app_id)

    @classmethod
    def app_installed(cls, app_id: str) -> "ChatEvent":
        return cls(type="app_installed", app_id=app_id)

    @classmethod
    def ask_event(cls, ask: ChatAsk) -> "ChatEvent":
        return cls(type="ask", ask=ask)

    @classmethod
    def done(cls, message_id: str, conversation_id: str) -> "ChatEvent":
        return cls(type="done", message_id=message_id, conversation_id=conversation_id)

    @classmethod
    def error(cls, code: str) -> "ChatEvent":
        return cls(type="error", error_code=code)


class ToolCallOut(BaseModel):
    tool: str
    ok: bool


class MessageOut(BaseModel):
    """Public shape of a stored message.

    Deliberately excludes `user_id` (the caller's own id, of no use to them
    and a habit worth not forming) and tool arguments (they can contain the
    user's data verbatim, and the client has no use for them).
    """

    id: str
    role: str
    content: str
    tool_calls: list[ToolCallOut] = Field(default_factory=list)
    cards: list[ChatCard] = Field(default_factory=list)
    suggested_apps: list[str] = Field(default_factory=list)
    installed_apps: list[str] = Field(default_factory=list)
    ask: ChatAsk | None = None
    answer: ChatAnswer | None = None
    created_at: UtcMillis


def to_message_out(message: Message) -> MessageOut:
    return MessageOut(
        id=str(message.id),
        role=message.role,
        content=message.content,
        tool_calls=[ToolCallOut(tool=t.tool, ok=t.ok) for t in message.tool_calls],
        cards=message.cards,
        suggested_apps=message.suggested_apps,
        installed_apps=message.installed_apps,
        ask=message.ask,
        answer=message.answer,
        created_at=message.created_at,
    )


class ConversationOut(BaseModel):
    """Public shape of a stored conversation — excludes `user_id` for the
    same reason MessageOut does."""

    id: str
    title: str | None = None
    created_at: UtcMillis
    updated_at: UtcMillis


def to_conversation_out(conversation: Conversation) -> ConversationOut:
    return ConversationOut(
        id=str(conversation.id),
        title=conversation.title,
        created_at=conversation.created_at,
        updated_at=conversation.updated_at,
    )


class ActivityOut(BaseModel):
    """One row of the Activity timeline (spec §5). Excludes `user_id`, as MessageOut does."""

    id: str
    app_id: str
    tool: str
    card: ChatCard | None = None
    conversation_id: str
    created_at: UtcMillis


def to_activity_out(action: AgentAction) -> ActivityOut:
    return ActivityOut(
        id=str(action.id),
        app_id=action.app_id,
        tool=action.tool,
        card=action.card,
        conversation_id=action.conversation_id,
        created_at=action.created_at,
    )
