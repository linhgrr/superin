"""Chat endpoints.

`POST /v1/chat` returns SSE. Note what is checked *before* the stream opens:
identity, quota, and request validation — all of which produce a normal JSON
error envelope. Once an EventSourceResponse has begun, the status code is
already 200 and any failure has to travel as an event, so anything that can
be decided up front is decided up front.
"""

from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, Query, Request
from sse_starlette.sse import EventSourceResponse

from server.agent.loop import run_turn
from server.agent.memory import NoopMemory
from server.agent.models import Conversation, Message
from server.agent.protocol import (
    ChatEvent,
    ChatRequest,
    ConversationOut,
    MessageOut,
    to_conversation_out,
    to_message_out,
)
from server.agent.quota import chat_quota
from server.errors import AppError
from server.models import UserApp
from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, Page, decode_cursor, encode_cursor
from server.sdk import AppContext, ToolDef, get_app_context

router = APIRouter(prefix="/v1")


class ConversationPage(Page[ConversationOut]):
    """Declared so codegen emits a Kotlin page type for conversations."""


async def _installed_tools(request: Request, ctx: AppContext) -> list[ToolDef]:
    """Tools of the apps this user has installed — and only those.

    An uninstalled app's tools being reachable from chat would be an
    entitlement bypass: install is the entitlement (spec section 5).
    """
    installed = {
        row.app_id for row in await ctx.repo(UserApp).find().to_list()
    }
    registry = request.app.state.registry
    return [
        tool_def
        for app_id, loaded in registry.apps.items()
        if app_id in installed
        for tool_def in loaded.tools
    ]


@router.post(
    "/chat",
    responses={
        200: {
            "description": (
                "Server-Sent Events. Each `data:` line is one ChatEvent JSON object; "
                "the stream ends with a `done` or `error` event."
            ),
            "model": ChatEvent,
        }
    },
)
async def chat(
    body: ChatRequest,
    request: Request,
    ctx: AppContext = Depends(chat_quota),
) -> EventSourceResponse:
    settings = request.app.state.settings
    tool_defs = await _installed_tools(request, ctx)
    # Tests inject a fake model here; production leaves it unset and the loop
    # falls back to settings.llm_model.
    model = getattr(request.app.state, "test_model", None)

    # No try/except here on purpose, and that is load-bearing rather than an
    # omission: `run_turn` guarantees it never raises after its first yield
    # (ruling R-T5a), turning any later failure — model, tool, or persistence —
    # into a `ChatEvent{type:"error"}` itself. The guard lives at that single
    # choke point instead of being re-implemented per caller. Do not "simplify"
    # that guard away in `loop.py`: without it this wrapper ends the stream with
    # neither `done` nor `error` and the client waits forever.
    async def stream():
        async for event in run_turn(
            ctx, body, tool_defs, settings, NoopMemory(), model=model
        ):
            yield {"data": event.to_sse_data()}

    return EventSourceResponse(stream())


@router.get("/conversations", response_model=ConversationPage)
async def list_conversations(
    ctx: AppContext = Depends(get_app_context),
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> ConversationPage:
    repo = ctx.repo(Conversation)
    clauses = []
    if cursor:
        at, doc_id = decode_cursor(cursor)
        # Strictly "older than the last row seen", with _id breaking ties on
        # identical timestamps so no row is returned twice or skipped. Same
        # clause as 2a Task 9's list_tasks, on updated_at instead of created_at.
        clauses.append(
            {
                "$or": [
                    {"updated_at": {"$lt": at}},
                    {"updated_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
                ]
            }
        )
    # Fetch one extra to learn whether another page exists without a count().
    rows = (
        await repo.find(*clauses)
        .sort("-updated_at", "-_id")
        .limit(limit + 1)
        .to_list()
    )
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = (
        encode_cursor(rows[-1].updated_at, str(rows[-1].id)) if has_more and rows else None
    )
    return ConversationPage(items=[to_conversation_out(c) for c in rows], next_cursor=next_cursor)


@router.get("/conversations/{conversation_id}/messages", response_model=list[MessageOut])
async def list_messages(
    conversation_id: str,
    ctx: AppContext = Depends(get_app_context),
) -> list[MessageOut]:
    conversation = await ctx.repo(Conversation).get(conversation_id)
    if conversation is None:
        # Another user's id and a nonexistent id are the same answer, so an
        # id cannot be probed for existence.
        raise AppError("conversation_not_found", status_code=404)
    messages = (
        await ctx.repo(Message)
        .find(Message.conversation_id == conversation_id)
        .sort("created_at", "_id")
        .to_list()
    )
    return [to_message_out(m) for m in messages]
