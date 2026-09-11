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

from contextlib import aclosing

from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, Query, Request
from sse_starlette.sse import EventSourceResponse
from starlette.background import BackgroundTask

from server.agent.loop import run_turn
from server.agent.memory import FactMemory, NoopMemory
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
from server.loader import LoadedApp
from server.models import UserApp
from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, Page, decode_cursor, encode_cursor
from server.sdk import AppContext, get_app_context, utc_now

router = APIRouter(prefix="/v1")


class ConversationPage(Page[ConversationOut]):
    """Declared so codegen emits a Kotlin page type for conversations."""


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
    installed = {row.app_id for row in await ctx.repo(UserApp).find().to_list()}
    registry = request.app.state.registry
    apps = [loaded for app_id, loaded in registry.apps.items() if app_id in installed]

    # One entitlement read per request, not one per app (require_app_entitlement
    # would be N reads) -- and skipped entirely when nothing installed is
    # premium, which is the common case.
    premium_ok = True
    if any(loaded.manifest.premium for loaded in apps):
        premium_ok = (await resolve_entitlement(ctx.user_id)).premium_active(utc_now())

    return [loaded for loaded in apps if premium_ok or not loaded.manifest.premium]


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
    memory = (
        FactMemory(model=model, settings=settings) if settings.memory_enabled and model is not None else NoopMemory()
    )

    # Held outside `stream()` so the `background` task below can close this
    # same generator object.
    events = run_turn(
        ctx,
        body,
        [tool_def for loaded in apps for tool_def in loaded.tools],
        settings,
        memory,
        installed_apps=[loaded.manifest.name for loaded in apps],
        model=model,
    )

    # `aclosing` here is harmless but NOT what makes closing happen on
    # disconnect -- it measures as a strict no-op, because sse-starlette
    # signals a client disconnect by
    # CANCELLING the task driving this response, not by closing `stream()`.
    # Whenever that cancellation lands in sse-starlette's own `await
    # send(...)` (reached anytime an event is already buffered -- the common
    # case) rather than inside `stream().__anext__()`, both `stream()` and
    # `events` are parked at their `yield`s, off that task's call stack, and
    # this `async with` never runs its `__aexit__`. Measured: 21-22 leaked
    # model rounds with only this guard in place.
    async def stream():
        async with aclosing(events) as evs:
            async for event in evs:
                yield {"data": event.to_sse_data()}

    # This is what actually closes `events` on disconnect: `background` runs
    # only after EventSourceResponse's whole task group has exited (cancelled
    # tasks included), so by the time it runs nothing is inside `__anext__`
    # anymore and this `aclose()` is race-free -- it is what reaches
    # `_stream`'s `finally` in loop.py and cancels the abandoned producer.
    # Measured: 0 further rounds, closed within one event loop tick of the
    # disconnect.
    #
    # Must be this `async def` wrapper, NOT `BackgroundTask(events.aclose)`:
    # starlette's `is_async_callable()` returns False for a bound
    # async-generator `.aclose` method, so THAT form runs it in a threadpool
    # and drops the returned coroutine unawaited -- a silent no-op (measured:
    # 21 leaked rounds again, with every test still green). The broken form
    # reads more naturally than this one; do not "simplify" back to it.
    async def _close_events() -> None:
        await events.aclose()

    return EventSourceResponse(stream(), background=BackgroundTask(_close_events))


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
        # clause as the todo plugin's list_tasks, on updated_at not created_at.
        clauses.append(
            {
                "$or": [
                    {"updated_at": {"$lt": at}},
                    {"updated_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
                ]
            }
        )
    # Fetch one extra to learn whether another page exists without a count().
    rows = await repo.find(*clauses).sort("-updated_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = encode_cursor(rows[-1].updated_at, str(rows[-1].id)) if has_more and rows else None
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
        await ctx.repo(Message).find(Message.conversation_id == conversation_id).sort("created_at", "_id").to_list()
    )
    return [to_message_out(m) for m in messages]
