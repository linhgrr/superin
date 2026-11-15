"""Conversation storage.

History is server-side: the phone is a view, not the record. Two reasons this
matters beyond convenience — a turn's tool calls are stored structurally, so a
memory provider has something to read, and a user switching devices keeps
their conversations.

`user_id` is denormalized onto Message on purpose. Without it, listing a
conversation's messages would mean trusting a `conversation_id` from the
caller and doing a join to check ownership; with it, every read goes through
`ctx.repo(Message)` and carries the owner filter automatically.
"""

from typing import Annotated, Any, Literal

from beanie import Document
from pydantic import BaseModel, Field, StringConstraints
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

Role = Literal["user", "assistant"]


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

    # This card's own identity, stamped by the platform when a tool emits it and stored with
    # the turn, so the live card and the same card reopened from history share it. A plugin
    # keys per-card state by it: two cards about the same item are still two cards. Null on
    # cards stored before it existed.
    id: str | None = None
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
        # 12 keys of at most 200 characters keep the route a few KB, far under the Binder limit. Raised from 10
        # for Expenses' expense card, which carries its user month's days (pay-period spec §2.6).
        max_length=12,
    )


class ToolCallRecord(BaseModel):
    tool: str
    args: dict[str, Any]
    ok: bool
    # A summary rather than the full payload: a tool can return a large list,
    # and the conversation document is read on every turn.
    result_summary: str


AskQuestion = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=300)]
AskLabel = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
AskValue = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=128)]


# No docstring: chat.ask's parameter schema is built from this model (platform_tools), and a docstring would land in
# it as a description the model reads.
class ChatAskOption(BaseModel):
    label: AskLabel
    value: AskValue
    # Marks the option that deletes or overwrites: the client outlines it in red and never fills it.
    destructive: bool = False


AskOptions = Annotated[list[ChatAskOption], Field(min_length=2, max_length=6)]


class ChatAsk(BaseModel):
    """A question with option chips (chat-ask spec §1): what a run that ends on chat.ask leaves behind."""

    question: AskQuestion
    options: AskOptions
    multi: bool = False


class ChatAnswer(BaseModel):
    """A tap on an ask's options (spec §1.4): the asking message's id and the values picked."""

    to: str = Field(min_length=1, max_length=64)
    # Not stripped: compared exactly with the stored option values.
    values: list[Annotated[str, StringConstraints(min_length=1, max_length=128)]] = Field(min_length=1, max_length=6)


class Conversation(Document):
    user_id: str
    title: str | None = None
    created_at: UtcMillis = Field(default_factory=utc_now)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "conversations"
        indexes = [
            IndexModel([("user_id", 1), ("updated_at", -1), ("_id", -1)]),
        ]


class Message(Document):
    user_id: str
    conversation_id: str
    role: Role
    content: str = ""
    tool_calls: list[ToolCallRecord] = Field(default_factory=list)
    # The turn's result cards, as streamed (spec §8.2): reopening a conversation shows what
    # each tool did, not only the prose. Their state is the state at creation (spec §3).
    cards: list[ChatCard] = Field(default_factory=list)
    # Apps the agent proposed installing in this turn (spec §2.7, §8.2): reopening a
    # conversation shows the suggestion card again.
    suggested_apps: list[str] = Field(default_factory=list)
    # Apps the agent added in this turn (install-upsell spec §2.5): the client draws an "Added" card with Undo.
    installed_apps: list[str] = Field(default_factory=list)
    # The question an assistant message ended on (chat-ask spec §1.3); its text is `content` too.
    ask: ChatAsk | None = None
    # A user message that tapped an ask's options (spec §1.4): `content` is the labels it shows.
    answer: ChatAnswer | None = None
    # A user message's id as the client minted it, the same on every retry of that message: what
    # makes a retry replay the turn instead of running its tools again. Null from older clients.
    client_message_id: str | None = None
    # An assistant message's user message (its id), so a retry finds the reply to replay.
    reply_to: str | None = None
    # How an assistant message's turn ended, when it ended in a stream error: a replay ends the same way.
    error_code: str | None = None
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "messages"
        indexes = [
            IndexModel([("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]),
            # Partial rather than sparse: a null is stored, and a sparse unique index counts nulls.
            IndexModel(
                [("user_id", 1), ("client_message_id", 1)],
                unique=True,
                partialFilterExpression={"client_message_id": {"$type": "string"}},
            ),
        ]


class AgentAction(Document):
    """One thing the agent did for the user (spec §5, §8.3): a successful, non-read-only tool
    call, written once its turn is persisted. The card is the call's own, as streamed, so the
    Activity row can open what it is about; its state is the state at creation."""

    user_id: str
    conversation_id: str
    app_id: str
    tool: str
    card: ChatCard | None = None
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "agent_actions"
        indexes = [
            IndexModel([("user_id", 1), ("created_at", -1), ("_id", -1)]),
        ]


ReportReason = Literal["offensive", "misleading", "other"]


class Report(Document):
    """A user's flag on one assistant reply (Play's AI-Generated Content policy: in-app reporting).

    `text` is the reply as it was when reported: deleting the conversation must not erase the
    evidence the owner reviews. One per user and message -- a second report is a no-op.
    """

    user_id: str
    message_id: str
    conversation_id: str
    text: str
    reason: ReportReason
    note: str | None = None
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "reports"
        indexes = [IndexModel([("user_id", 1), ("message_id", 1)], unique=True)]


AGENT_DOCUMENTS = [Conversation, Message, AgentAction, Report]
