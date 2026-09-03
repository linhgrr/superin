"""Conversation storage.

History is server-side (spec section 4): the phone is a view, not the record.
Two reasons this matters beyond convenience — a turn's tool calls are stored
structurally so sub-project 5's memory has something to read (section 8), and
a user switching devices keeps their conversations.

`user_id` is denormalized onto Message on purpose. Without it, listing a
conversation's messages would mean trusting a `conversation_id` from the
caller and doing a join to check ownership; with it, every read goes through
`ctx.repo(Message)` and carries the owner filter automatically.
"""

from typing import Any, Literal

from beanie import Document
from pydantic import BaseModel, Field
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

Role = Literal["user", "assistant"]


class ToolCallRecord(BaseModel):
    tool: str
    args: dict[str, Any]
    ok: bool
    # A summary rather than the full payload: a tool can return a large list,
    # and the conversation document is read on every turn.
    result_summary: str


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
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "messages"
        indexes = [
            IndexModel([("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]),
        ]


AGENT_DOCUMENTS = [Conversation, Message]
