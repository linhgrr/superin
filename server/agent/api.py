"""Chat endpoints.

`POST /v1/chat` returns SSE. Note what is checked *before* the stream opens:
identity, quota, model availability, and request validation — all of which
produce a normal JSON error envelope. Once an EventSourceResponse has begun,
the status code is already 200 and any failure has to travel as an event, so
anything that can be decided up front is decided up front.

Every stream ends with exactly one terminal event, `done` or `error`.
Nothing follows it. A stream that reaches EOF without one is itself an
error; the client must synthesize a local failure rather than treat the
turn as complete. Clients must ignore event `type`s they do not know.
"""

import asyncio
from dataclasses import replace

from fastapi import APIRouter, Depends, Query, Request, Response
from pymongo.errors import DuplicateKeyError
from sse_starlette.sse import EventSourceResponse

from server.agent.loop import run_turn
from server.agent.memory import FactMemory, NoopMemory
from server.agent.models import AgentAction, Conversation, Message, Report
from server.agent.platform_tools import first_sentence, suggest_tool
from server.agent.protocol import (
    ActivityOut,
    ChatEvent,
    ChatRequest,
    ConversationOut,
    MessageOut,
    ReportRequest,
    to_activity_out,
    to_conversation_out,
    to_message_out,
)
from server.agent.quota import chat_quota
from server.errors import AppError
from server.loader import LoadedApp
from server.logging_config import get_logger
from server.models import UserApp
from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, Page, encode_cursor, older_than
from server.sdk import AppContext, get_app_context

router = APIRouter(prefix="/v1")
logger = get_logger(__name__)

# The turns still running. The event loop holds a task only weakly, and a turn whose client has
# gone is referenced by nothing else.
_turns: set[asyncio.Task[None]] = set()


async def drain_chat_turns(timeout_seconds: float = 5.0) -> None:
    """Give running turns a bounded chance to finish before Mongo closes (a deploy's restart).

    A turn cut off here never stores its reply, and its message then answers every retry with
    `turn_lost`. Five seconds of the container's ten-second stop grace: most turns end inside it.
    """
    tasks = set(_turns)
    if not tasks:
        return
    try:
        await asyncio.wait_for(asyncio.gather(*tasks, return_exceptions=True), timeout=timeout_seconds)
    except TimeoutError:
        logger.warning("chat_shutdown_drain_timed_out", pending_count=len(_turns))


class ConversationPage(Page[ConversationOut]):
    """Declared so codegen emits a Kotlin page type for conversations."""


class MessagePage(Page[MessageOut]):
    """A bounded, cursor-paginated slice of one conversation's transcript."""


class ActivityPage(Page[ActivityOut]):
    """Declared so codegen emits a Kotlin page type for the activity log."""


async def _live_apps(request: Request, ctx: AppContext) -> list[LoadedApp]:
    """The mini-apps this user has installed AND is currently entitled to.

    Installed-only filtering (UserApp) is necessary but not sufficient: a
    premium app's own REST routes (`server/entitlements.py`'s
    `installed_context`, attached at mount) and its install route (`server/store.py`) both
    re-check live entitlement on every call — a lapsed subscription loses
    access immediately, not just at install. Chat is the third such surface.
    Filters instead of raising: one installed app losing entitlement must not
    break the rest of the turn, only remove that app from it.

    Returns the apps rather than their tools because the turn needs two
    projections of this one list -- the toolset, and the names that go into the
    prompt so the assistant can answer "which apps have I installed?" -- and both
    must come out of the same filter. Naming a premium mini-app whose
    entitlement has lapsed would disclose something the user can no longer use.
    """
    from server.entitlements import entitled_apps

    return await entitled_apps(request.app.state, ctx.user_id)


async def require_model(request: Request) -> None:
    """Refuse before the stream opens if no LLM is configured.

    `app.state.model` is resolved once at startup (`create_app`); a missing
    or broken provider leaves it `None` rather than crashing the app. Without
    this check, `run_turn` would be the first thing to discover that, after
    `EventSourceResponse` has already committed the 200 -- a failure that can
    no longer become an HTTP envelope, only an error event.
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
    apps = await _live_apps(request, ctx)
    registry = request.app.state.registry
    # The raw install set, not `apps`: a lapsed-premium app is installed, so it is never
    # offered for install (refinement R4-2).
    # ponytail: a second UserApp read beside entitled_apps'; fold them if chat latency matters.
    installed_ids = {row.app_id for row in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()}
    installable = {
        app_id: [first_sentence(t.description) for t in loaded.tools]
        for app_id, loaded in registry.apps.items()
        if app_id not in installed_ids
    }
    tool_defs = [tool_def for loaded in apps for tool_def in loaded.tools]
    if installable:
        tool_defs.append(suggest_tool(installable.keys()))
    memory = (
        FactMemory(model=model, settings=settings) if settings.memory_enabled and model is not None else NoopMemory()
    )

    events = run_turn(
        replace(ctx, timezone=body.timezone),
        body,
        tool_defs,
        settings,
        memory,
        installed_apps=[loaded.manifest.name for loaded in apps],
        installable_apps=installable,
        model=model,
    )

    # The turn runs in a task of its own, not in the response's. A client that stops listening --
    # a dropped mobile connection is routine -- must not stop a turn whose tools may already have
    # changed the user's data: it finishes and stores its reply, so the client's retry of the same
    # message replays it (loop._replay) instead of running its tools a second time. sse-starlette
    # cancels the response on a disconnect, which now cancels only a read of this queue.
    # The cost: an abandoned turn spends its remaining model rounds, at most agent_max_rounds.
    queue: asyncio.Queue[ChatEvent | None] = asyncio.Queue()

    async def drive() -> None:
        try:
            async for event in events:
                await queue.put(event)
        finally:
            await queue.put(None)

    task = asyncio.create_task(drive())
    _turns.add(task)
    task.add_done_callback(_turns.discard)

    async def stream():
        while (event := await queue.get()) is not None:
            yield {"data": event.to_sse_data()}

    # A ping every 5 s, inside OkHttp's 10 s read timeout: at sse-starlette's default 15 s, a model
    # round slower than 10 s read as a dead connection to the client while the turn went on here.
    return EventSourceResponse(stream(), ping=5)


@router.get("/conversations", response_model=ConversationPage)
async def list_conversations(
    ctx: AppContext = Depends(get_app_context),
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> ConversationPage:
    repo = ctx.repo(Conversation)
    clauses = [older_than("updated_at", cursor)] if cursor else []
    # Fetch one extra to learn whether another page exists without a count().
    rows = await repo.find(*clauses).sort("-updated_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = encode_cursor(rows[-1].updated_at, str(rows[-1].id)) if has_more and rows else None
    return ConversationPage(items=[to_conversation_out(c) for c in rows], next_cursor=next_cursor)


@router.get("/conversations/{conversation_id}/messages", response_model=MessagePage)
async def list_messages(
    conversation_id: str,
    ctx: AppContext = Depends(get_app_context),
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> MessagePage:
    conversation = await ctx.repo(Conversation).get(conversation_id)
    if conversation is None:
        # Another user's id and a nonexistent id are the same answer, so an
        # id cannot be probed for existence.
        raise AppError("conversation_not_found", status_code=404)
    clauses: list[object] = [Message.conversation_id == conversation_id]
    if cursor:
        clauses.append(older_than("created_at", cursor))
    # Read newest-first so the initial request stays bounded even for a very
    # long transcript, then return each page in display order for the client.
    rows = await ctx.repo(Message).find(*clauses).sort("-created_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = encode_cursor(rows[-1].created_at, str(rows[-1].id)) if has_more and rows else None
    return MessagePage(items=[to_message_out(message) for message in reversed(rows)], next_cursor=next_cursor)


@router.get("/activity", response_model=ActivityPage)
async def list_activity(
    ctx: AppContext = Depends(get_app_context),
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> ActivityPage:
    clauses = [older_than("created_at", cursor)] if cursor else []
    rows = await ctx.repo(AgentAction).find(*clauses).sort("-created_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = encode_cursor(rows[-1].created_at, str(rows[-1].id)) if has_more and rows else None
    return ActivityPage(items=[to_activity_out(a) for a in rows], next_cursor=next_cursor)


@router.delete("/conversations/{conversation_id}", status_code=204)
async def delete_conversation(conversation_id: str, ctx: AppContext = Depends(get_app_context)) -> Response:
    if await ctx.repo(Conversation).get(conversation_id) is None:
        # Same answer for another user's id as for a missing one -- see list_messages.
        raise AppError("conversation_not_found", status_code=404)
    # Messages and activity first: a failure part-way leaves a conversation the user can
    # still see and delete again, never rows no conversation points at.
    # ponytail: a turn still streaming into this conversation can persist its reply (and its
    # activity rows) after the delete; the sheet cannot open mid-turn, so only another device
    # races it, and such a row's tap answers conversation_not_found.
    await ctx.repo(Message).find(Message.conversation_id == conversation_id).delete()
    # ponytail: no conversation_id index on agent_actions; the user_id prefix bounds this scan.
    await ctx.repo(AgentAction).find(AgentAction.conversation_id == conversation_id).delete()
    await ctx.repo(Conversation).delete(conversation_id)
    return Response(status_code=204)


@router.post("/chat/messages/{message_id}/report", status_code=204)
async def report_message(message_id: str, body: ReportRequest, ctx: AppContext = Depends(get_app_context)) -> Response:
    """Flags an assistant reply for the owner's review. Idempotent: a second report is a no-op."""
    message = await ctx.repo(Message).get(message_id)
    if message is None or message.role != "assistant":
        # Another user's message, a missing one and the user's own words: the same answer.
        raise AppError("not_found", status_code=404)
    try:
        await ctx.repo(Report).insert(
            message_id=message_id,
            conversation_id=message.conversation_id,
            text=message.content,
            reason=body.reason,
            note=(body.note or "").strip() or None,
        )
    except DuplicateKeyError:
        return Response(status_code=204)
    # The owner's review queue: grep the logs, then read the row in `reports`.
    logger.info("ai_reply_reported", user_id=ctx.user_id, message_id=message_id, reason=body.reason)
    return Response(status_code=204)
