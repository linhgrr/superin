"""One chat turn.

Pydantic AI owns the tool-calling loop, retries and provider abstraction. This
module owns what is ours: which tools exist for this user, the round cap,
turning the run into a stream of ChatEvents, persisting the turn, and making
sure no single failure — a tool, the memory backend, the model itself — takes
down a turn the user has already paid quota for.

The model is a parameter with a default rather than a module global so every
test can pass a FunctionModel. No test in this repo may reach a real provider
(spec section 7). The `Agent`/model is built INSIDE `run_turn`, never at
import time: the CI codegen gate calls `app.openapi()` with no API key or DB,
and constructing a real provider model eagerly would break that gate.
"""

from collections.abc import AsyncIterator
from typing import Any

from pydantic_ai import Agent
from pydantic_ai.exceptions import UsageLimitExceeded
from pydantic_ai.messages import (
    FunctionToolCallEvent,
    FunctionToolResultEvent,
    TextPart,
    ToolCallPart,
    ToolReturnPart,
)
from pydantic_ai.models import Model
from pydantic_ai.usage import UsageLimits

from server.agent.memory import MemoryProvider
from server.agent.models import Conversation, Message, ToolCallRecord
from server.agent.protocol import ChatEvent, ChatRequest
from server.agent.registry import build_toolset
from server.config import Settings
from server.logging_config import get_logger
from server.sdk import AppContext, ToolDef, utc_now

logger = get_logger(__name__)


async def _resolve_conversation(ctx: AppContext, conversation_id: str | None) -> Conversation | None:
    if conversation_id is None:
        return await ctx.repo(Conversation).insert(title=None)
    # ctx.repo scopes by user_id, so another user's id resolves to None —
    # indistinguishable from a nonexistent one, which is the point.
    return await ctx.repo(Conversation).get(conversation_id)


async def _history(ctx: AppContext, conversation_id: str, limit: int = 20) -> list[str]:
    """Recent turns as plain text, oldest first.

    Text rather than replayed ModelMessages: the stored shape is ours, not
    Pydantic AI's, and pinning our storage to a library's message format
    would make a library upgrade a data migration.
    """
    recent = (
        await ctx.repo(Message)
        .find(Message.conversation_id == conversation_id)
        .sort("-created_at", "-_id")
        .limit(limit)
        .to_list()
    )
    return [f"{m.role}: {m.content}" for m in reversed(recent) if m.content]


async def run_turn(
    ctx: AppContext,
    request: ChatRequest,
    tool_defs: list[ToolDef],
    settings: Settings,
    memory: MemoryProvider,
    model: Model | str | None = None,
) -> AsyncIterator[ChatEvent]:
    conversation = await _resolve_conversation(ctx, request.conversation_id)
    if conversation is None:
        yield ChatEvent.error("conversation_not_found")
        return

    conversation_id = str(conversation.id)
    await ctx.repo(Message).insert(
        conversation_id=conversation_id, role="user", content=request.message
    )

    # `build_toolset` is per-request and only ever sees `tool_defs` — the
    # caller's own toolset. The model can never widen it (R112): a
    # ToolCallPart naming anything else is unknown to pydantic-ai and never
    # reaches `dispatch`.
    tools, by_wire = build_toolset(tool_defs, ctx, settings.tool_max_result_chars)

    try:
        recalled = await memory.recall(ctx, request.message)
    except Exception:
        # Memory is an enhancement; its failure is not the user's problem.
        logger.exception("memory_recall_failed")
        recalled = []

    prompt_parts = [settings.agent_system_prompt]
    if recalled:
        prompt_parts.append("Ghi nhớ về user: " + "; ".join(recalled))
    history = await _history(ctx, conversation_id)
    if history:
        prompt_parts.append("Lịch sử gần đây:\n" + "\n".join(history))

    agent = Agent(
        model or settings.llm_model,
        tools=tools,
        system_prompt="\n\n".join(prompt_parts),
    )

    reply_chunks: list[str] = []
    tool_records: list[ToolCallRecord] = []

    try:
        async for event in _stream(agent, request.message, by_wire, settings, tool_records):
            if event.type == "text" and event.text:
                reply_chunks.append(event.text)
            yield event
    except UsageLimitExceeded:
        # The round cap (spec section 4) tripped: the model never stopped
        # calling tools on its own. Distinct from a genuine model/provider
        # failure so the client (and our logs) can tell the two apart.
        logger.info("agent_round_cap_hit", conversation_id=conversation_id)
        yield ChatEvent.error("turn_limit_exceeded")
        return
    except Exception:
        logger.exception("agent_run_failed")
        yield ChatEvent.error("llm_unavailable")
        return

    reply = "".join(reply_chunks)
    assistant = await ctx.repo(Message).insert(
        conversation_id=conversation_id,
        role="assistant",
        content=reply,
        tool_calls=tool_records,
    )

    conversation.updated_at = utc_now()
    if conversation.title is None:
        conversation.title = request.message[:60]
    await conversation.save()

    try:
        await memory.remember(ctx, request.message, reply)
    except Exception:
        # Memory is an enhancement; a turn the user already paid quota for
        # must not fail because the memory backend is down.
        logger.exception("memory_remember_failed")

    yield ChatEvent.done(message_id=str(assistant.id), conversation_id=conversation_id)


async def _stream(
    agent: Agent,
    message: str,
    by_wire: dict[str, ToolDef],
    settings: Settings,
    tool_records: list[ToolCallRecord],
) -> AsyncIterator[ChatEvent]:
    """Walk the run graph, translating nodes into ChatEvents.

    `UsageLimits(request_limit=...)` is the round cap from spec section 4 — a
    library-enforced bound rather than a counter of our own, so it cannot
    drift from the retries Pydantic AI does internally. It raises
    `UsageLimitExceeded` once the next model request would exceed it; the
    caller (`run_turn`) turns that into an `error` event.

    Every `ModelResponse` — text-only or carrying tool calls — arrives on a
    `CallToolsNode` (pydantic-ai always routes through it), so that is the
    only node type this walks. `ModelRequestNode` is left to advance on its
    own via the run's default `next()`: we don't need token-level text
    deltas, since the full text is already sitting on the `CallToolsNode`
    that follows it.
    """
    limits = UsageLimits(request_limit=settings.agent_max_rounds)
    async with agent.iter(message, usage_limits=limits) as run:
        async for node in run:
            if not Agent.is_call_tools_node(node):
                continue

            text = "".join(
                part.content for part in node.model_response.parts if isinstance(part, TextPart)
            )
            if text:
                yield ChatEvent.text_delta(text)

            calls_by_id: dict[str, ToolCallPart] = {}
            async with node.stream(run.ctx) as handle_stream:
                async for event in handle_stream:
                    if isinstance(event, FunctionToolCallEvent):
                        calls_by_id[event.part.tool_call_id] = event.part
                        yield ChatEvent.tool_started(_tool_name(by_wire, event.part.tool_name))
                    elif isinstance(event, FunctionToolResultEvent):
                        async for chat_event in _tool_finished(event, calls_by_id, by_wire, tool_records):
                            yield chat_event


def _tool_name(by_wire: dict[str, ToolDef], wire: str) -> str:
    tool_def = by_wire.get(wire)
    return tool_def.name if tool_def is not None else wire


async def _tool_finished(
    event: FunctionToolResultEvent,
    calls_by_id: dict[str, ToolCallPart],
    by_wire: dict[str, ToolDef],
    tool_records: list[ToolCallRecord],
) -> AsyncIterator[ChatEvent]:
    part = event.part
    call = calls_by_id.get(part.tool_call_id)
    name = _tool_name(by_wire, call.tool_name if call is not None else part.tool_name)
    args = call.args_as_dict() if call is not None else {}

    if isinstance(part, ToolReturnPart):
        # `metadata` is what `registry._as_agent_tool` attached — the ok flag
        # and card that `dispatch` produced, carried out-of-band because
        # `return_value` (the model-facing content) never has the card in it.
        metadata: dict[str, Any] = part.metadata or {}
        ok = bool(metadata.get("ok", part.outcome == "success"))
        card = metadata.get("card")
    else:
        # A `RetryPromptPart`: pydantic-ai rejected the call before `dispatch`
        # ever ran (e.g. arguments that don't match the schema at all).
        ok = False
        card = None

    tool_records.append(
        ToolCallRecord(tool=name, args=args, ok=ok, result_summary=str(part.content)[:2000])
    )
    if card is not None:
        yield ChatEvent.card_event(card)
    yield ChatEvent.tool_finished(name, ok)
