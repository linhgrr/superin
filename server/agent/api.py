"""Chat endpoints.

`POST /v1/chat` returns SSE. Note what is checked *before* the stream opens:
identity, quota, model availability, and request validation — all of which
produce a normal JSON error envelope. Once an EventSourceResponse has begun,
the status code is already 200 and any failure has to travel as an event, so
anything that can be decided up front is decided up front.

Every stream ends with exactly one terminal event, `done` or `error`.
Nothing follows it. A stream that reaches EOF without one is itself an
error; the client must synthesize a local failure rather than treat the
turn as complete. Clients must ignore event `type`s they do not know
(R-T7f).
"""

from contextlib import aclosing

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
from server.entitlements import resolve_entitlement
from server.errors import AppError
from server.models import UserApp
from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, Page, decode_cursor, encode_cursor
from server.sdk import AppContext, ToolDef, get_app_context

router = APIRouter(prefix="/v1")


class ConversationPage(Page[ConversationOut]):
    """Declared so codegen emits a Kotlin page type for conversations."""


async def _installed_tools(request: Request, ctx: AppContext) -> list[ToolDef]:
    """Tools of the apps this user has installed AND currently entitled to.

    Installed-only filtering (UserApp) is necessary but not sufficient: a
    premium app's own REST route (`server/sdk/context.py`'s
    `installed_context`) and its install route (`server/store.py`) both
    re-check live entitlement on every call — a lapsed subscription loses
    access immediately, not just at install. Chat was the one surface that
    skipped this (R-T7a / spec section 5). Filters the toolset instead of
    raising: one installed app losing entitlement must not break the rest of
    the turn, only remove that app's tools from it.
    """
    installed = {
        row.app_id for row in await ctx.repo(UserApp).find().to_list()
    }
    registry = request.app.state.registry
    apps = [loaded for app_id, loaded in registry.apps.items() if app_id in installed]

    # One entitlement read per request, not one per app (require_app_entitlement
    # would be N reads) -- and skipped entirely when nothing installed is
    # premium, which is the common case.
    premium_ok = True
    if any(loaded.manifest.premium for loaded in apps):
        premium_ok = (await resolve_entitlement(ctx.user_id)).premium_apps

    return [
        tool_def
        for loaded in apps
        if premium_ok or not loaded.manifest.premium
        for tool_def in loaded.tools
    ]


async def require_model(request: Request) -> None:
    """Refuse before the stream opens if no LLM is configured (R-T7b).

    `app.state.model` is resolved once at startup (`create_app`); a missing
    or broken provider leaves it `None` rather than crashing the app. Without
    this check, `run_turn` would be the first thing to discover that, after
    `EventSourceResponse` has already committed the 200 -- a failure that can
    no longer become an HTTP envelope, only a swallowed one (see R-T7c).
    Declared before `chat_quota` in `chat`'s own signature: FastAPI resolves
    dependencies in parameter-declaration order, so an unconfigured server
    refuses before a quota unit is ever burned.
    """
    if request.app.state.model is None:
        raise AppError("service_unavailable", status_code=503)


@router.post(
    "/chat",
    responses={
        200: {
            "description": (
                "Server-Sent Events. Each `data:` line is one ChatEvent JSON object. "
                "Every stream ends with exactly one terminal event, `done` or `error`; "
                "nothing follows it. A stream that reaches EOF without one is itself "
                "an error -- the client must synthesize a local failure rather than "
                "treat the turn as complete. Clients must ignore event `type`s they "
                "do not know."
            ),
            "model": ChatEvent,
        }
    },
)
async def chat(
    body: ChatRequest,
    request: Request,
    _model_ok: None = Depends(require_model),
    ctx: AppContext = Depends(chat_quota),
) -> EventSourceResponse:
    settings = request.app.state.settings
    model = request.app.state.model
    tool_defs = await _installed_tools(request, ctx)

    # `aclosing` (R-T7d) is the only guard this endpoint gets -- it is not a
    # try/except, error handling stays at run_turn's single choke point
    # (R-T7c). Without it, sse-starlette *cancelling* the task driving this
    # generator (rather than closing it) leaves run_turn's own generator
    # object referenced only by this frame's local variable; closing it is
    # then deferred to whenever the asyncgen GC finalizer happens to run,
    # not the moment the client disconnects -- measured as 21 further model
    # rounds and tool executions in review. Explicit `aclosing` makes closing
    # (and so cancelling the background producer task inside run_turn/_stream)
    # part of this frame's own unwind, synchronous with the disconnect.
    async def stream():
        async with aclosing(
            run_turn(ctx, body, tool_defs, settings, NoopMemory(), model=model)
        ) as events:
            async for event in events:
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
