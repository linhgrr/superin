"""The chat wire contract.

Deliberately ONE flat model with a `type` discriminator rather than a union
of per-variant models. The natural Python shape would be
`Union[TextDelta, ToolStarted, ...]`, but openapi-generator's Kotlin output
for a `oneOf` is a version-dependent sealed-class approximation that does not
round-trip cleanly with kotlinx-serialization — and "the backend generates the
client's types" is a project rule with a CI gate behind it. A shape that
generates cleanly wins over a shape that reads better in Python.
"""

from typing import Annotated, Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import BaseModel, Field, StringConstraints, field_validator

from server.agent.models import Conversation, Message
from server.sdk import UtcMillis

EventType = Literal["text", "tool_started", "tool_finished", "card", "done", "error"]


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=4_000)
    conversation_id: str | None = None
    timezone: str | None = None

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
        if value is None:
            return None
        try:
            ZoneInfo(value)
        except (ZoneInfoNotFoundError, ValueError):
            # A phone can report a zone its server does not know yet. Losing the
            # user's zone must degrade the clock to UTC, not reject the whole turn.
            return None
        return value


class ChatCard(BaseModel):
    """A tappable result in the chat stream.

    Names an app rather than a URL: the client derives the destination with
    AppRegistry.routeOf(app_id). The backend does not know the client's route
    strings, and should not — a locale change rewrites them.

    `title` and `subtitle` carry **data** — the user's own text, a date, a count —
    and never a sentence the backend wrote: the backend emits codes, the client
    renders prose, because only the client knows the locale. Todo's `todo.add`
    once shipped `subtitle="Đã thêm"`, which put untranslated Vietnamese on
    every user's screen; a plugin author reaching for a subtitle here should be
    putting a value in it, not a message.
    """

    app_id: str
    title: str
    subtitle: str | None = None
    # What the card is *about*, so tapping it can open that thing rather than
    # just that app. Notes opening the note the user asked about, Expense the
    # entry it just recorded -- without this a card can only ever land on a
    # plugin's front page, and pinning the contract now is far cheaper than
    # once three plugins depend on the current shape.
    #
    # Opaque to the platform: only the plugin knows what its keys mean, so the
    # shell forwards them to `AppEntry.Content` uninterpreted. Values are
    # strings because they travel through a navigation route, not because a
    # plugin can only ever want strings -- anything richer belongs behind an id
    # the plugin looks up itself.
    #
    # Bounded because of where it ends up: the client Base64-encodes this map into
    # a navigation route, and that route string lives in the NavController back
    # stack, which Android writes to saved instance state through a Binder
    # transaction. A plugin passing a note body instead of a note id would crash
    # the app with TransactionTooLargeException when the user backgrounds it --
    # far from the tap, so it reads as an unrelated crash. An id is what belongs
    # here, and 200 characters is generous for one.
    params: dict[str, Annotated[str, StringConstraints(max_length=200)]] = Field(
        default_factory=dict,
        max_length=10,
    )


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
    created_at: UtcMillis


def to_message_out(message: Message) -> MessageOut:
    return MessageOut(
        id=str(message.id),
        role=message.role,
        content=message.content,
        tool_calls=[ToolCallOut(tool=t.tool, ok=t.ok) for t in message.tool_calls],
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
