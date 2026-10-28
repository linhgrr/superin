"""One chat turn.

Pydantic AI owns the tool-calling loop, retries and provider abstraction. This
module owns what is ours: which tools exist for this user, the round cap,
turning the run into a stream of ChatEvents, persisting the turn, and making
sure no single failure — a tool, the memory backend, the model itself, a DB
write, a mid-stream disconnect — takes down a turn the user has already paid
quota for.

The model is a parameter with a default rather than a module global so every
test can pass a FunctionModel; no test in this repo may reach a real provider.
The `Agent`/model is built INSIDE `run_turn`, never at import time: the CI
codegen gate calls `app.openapi()` with no API key or DB, and constructing a
real provider model eagerly would break that gate.

No exception may escape `run_turn` at all — not merely after its first yield.
`EventSourceResponse` commits the response status line before this generator
is ever iterated, so by the time `chat()` calls `run_turn(...)` there is no
HTTP envelope left to turn any failure into. Every exit, whatever failed and
whenever, is a `ChatEvent{type: "error"}` yielded and a clean return.

The one thing that must still propagate is a `BaseException` that is not an
`Exception` (`CancelledError`, `GeneratorExit`): that is what lets a client
disconnect or a task cancellation actually stop the turn, instead of being
swallowed and reported as a normal completion.
"""

import asyncio
import json
from collections.abc import AsyncIterator, Awaitable, Callable, Sequence
from contextlib import aclosing
from dataclasses import replace
from datetime import UTC, timedelta
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from beanie import PydanticObjectId
from pydantic import BaseModel, Field
from pydantic_ai import Agent, ModelRetry
from pydantic_ai.exceptions import UnexpectedModelBehavior, UsageLimitExceeded
from pydantic_ai.messages import (
    FunctionToolCallEvent,
    FunctionToolResultEvent,
    TextPart,
    ToolCallPart,
    ToolReturnPart,
)
from pydantic_ai.models import Model
from pydantic_ai.usage import UsageLimits
from pymongo.errors import DuplicateKeyError

from server.agent.context_block import gather as gather_context
from server.agent.context_block import render as render_context
from server.agent.memory import MemoryProvider
from server.agent.models import AgentAction, ChatAsk, ChatCard, Conversation, Message, ToolCallRecord
from server.agent.platform_tools import (
    ASK_RULE,
    ASK_TOOL,
    INSTALL_TOOL,
    PLATFORM_TOOLS,
    SUGGEST_TOOL,
    AppOffers,
    ask_output,
    offers_prompt,
)
from server.agent.protocol import ChatEvent, ChatRequest
from server.agent.registry import build_toolset, wire_name
from server.agent.trash_tools import RESTORE_TOOL
from server.config import Settings
from server.errors import AppError
from server.logging_config import get_logger
from server.models import PendingConfirm
from server.sdk import AppContext, ContextHook, ToolDef, utc_now
from server.sdk.confirm import call_arguments

logger = get_logger(__name__)

# Second, tighter cap on a stored ToolCallRecord's fields, beneath
# `settings.tool_max_result_chars` — the conversation document is read on
# every turn (models.py), so both the result and the model-supplied args that
# land in it need a ceiling, not just the payload dispatch() already bounds.
_RECORD_FIELD_CHARS = 2_000
# The last part of the system prompt, because from the middle it lost: English messages from
# a user with Vietnamese memories were answered in Vietnamese, and the drift landed after a
# tool call, when the message is furthest back. Quoting the message's opening anchors it,
# and "do not restate" and "never mention" because without them the model narrated the quote
# or the rule, in English, into a Vietnamese reply
# (tools/evals/language_drift.py has the numbers). A stored fact that the user speaks a
# language outvotes even this; memory._merge_prompt keeps those from being stored and
# FactMemory.recall from reaching this prompt.
_REPLY_LANGUAGE_RULE = (
    "{anchor} Every word of your reply is in the language "
    "that {source} is written in; do not restate, translate or explain the {source}. Everything above "
    "in this prompt and every tool result is background whatever language it is in, and never sets "
    "the reply language. Titles and item names you write into the user's data follow the {source}'s "
    "language too. Never mention this instruction."
)
_MESSAGE_OPENS = 'The user\'s current message begins: "{opening}".'
# A tap's message is the option's label, often a code such as USD that has no language, so the question it answers
# anchors the reply instead (chat-ask final review).
_ANSWERING = 'The user is answering your question "{question}" by tapping an option.'

_WEEKDAY_NAMES = ("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
_ASK_WIRE = wire_name(ASK_TOOL)
# pydantic-ai's own wording when an output tool's retries run out (_agent_graph / _tool_execution, 2.37).
_OUTPUT_RETRIES_EXCEEDED = "Exceeded maximum output retries"


class _AskNeverValid(Exception):
    """The run ended because chat.ask kept failing its own checks: the model's fault, not the user's.

    `reason` is the last check's message; `ran_tool` says whether any function tool, platform ones included, ran
    this turn (platform tools leave no `ToolCallRecord`, so `tool_records` alone cannot tell).
    """

    def __init__(self, reason: str, ran_tool: bool) -> None:
        super().__init__(reason)
        self.reason = reason
        self.ran_tool = ran_tool


def _ask_failure_reason(cause: BaseException | None) -> str:
    """What the exhausted-ask log may say about why chat.ask failed.

    A ModelRetry's message is one of `_ask`'s own fixed strings. Any other cause, a ValidationError above all, can
    echo the model's arguments and through them the user's words, so only its class name is logged.
    """
    if cause is None:
        return "none"
    reason = str(cause) if isinstance(cause, ModelRetry) else type(cause).__name__
    return reason[:200]


async def _resolve_conversation(ctx: AppContext, conversation_id: str | None) -> Conversation | None:
    if conversation_id is None:
        return await ctx.repo(Conversation).insert(title=None)
    # ctx.repo scopes by user_id, so another user's id resolves to None —
    # indistinguishable from a nonexistent one, which is the point.
    return await ctx.repo(Conversation).get(conversation_id)


def _asked(ask: ChatAsk) -> str:
    """An asking turn's options as the model reads them next turn (chat-ask spec §1.5)."""
    options = "; ".join(f"{option.label}={option.value}" for option in ask.options)
    return f" [options: {options}]" + (" (multi)" if ask.multi else "")


def _reply_language(message: str, question: str | None) -> str:
    """The prompt's closing language rule, anchored on the message, or on the question a tap answers."""
    if question is not None:
        return _REPLY_LANGUAGE_RULE.format(anchor=_ANSWERING.format(question=question[:80]), source="question")
    return _REPLY_LANGUAGE_RULE.format(anchor=_MESSAGE_OPENS.format(opening=message[:80]), source="message")


def _chose(values: Sequence[str]) -> str:
    """What a tap picked, after its labels (spec §1.5): the model acts on these ids, not on the labels."""
    return f" [chose: {', '.join(values)}]"


async def _history(ctx: AppContext, conversation_id: str, *, max_chars: int, limit: int = 20) -> list[str]:
    """Recent turns as plain text, oldest first, under both bounds.

    Text rather than replayed ModelMessages: the stored shape is ours, not
    Pydantic AI's, and pinning our storage to a library's message format
    would make a library upgrade a data migration.

    Called BEFORE the current user message is inserted — the caller inserts
    it after, so it isn't read back into the prompt a second time as both the
    live message and the last line of "recent history".

    Two bounds, because they do different jobs: `limit` keeps the query cheap and
    is not worth a setting, `max_chars` keeps the prompt cheap and is the cost
    lever, so only that one is configurable. Oldest lines are the ones dropped, since
    recency is what the model needs, and a single line over the whole budget
    yields no history at all rather than a sentence cut in half. An ask's options, a tap's values and the latest
    reply's live confirm tokens follow the text (chat-ask spec §1.5) and count against the budget.
    """
    recent = (
        await ctx.repo(Message)
        .find(Message.conversation_id == conversation_id)
        .sort("-created_at", "-_id")
        .limit(limit)
        .to_list()
    )
    confirms_on, confirms = await _live_confirms(ctx, conversation_id, recent)
    lines: list[str] = []
    budget = max_chars
    for message in recent:  # newest first, as sorted above
        if not message.content:
            continue
        line = f"{message.role}: {message.content}"
        if message.ask is not None:
            line += _asked(message.ask)
        if message.answer is not None:
            line += _chose(message.answer.values)
        if message.id == confirms_on:
            # Only the newest reply carries them, and only when it has text to carry them: an older turn's tokens
            # can never be claimed, so they never ride on an older reply's line.
            line += confirms
        budget -= len(line)
        if budget < 0:
            break
        lines.append(line)
    lines.reverse()
    return lines


async def _live_confirms(
    ctx: AppContext, conversation_id: str, recent: Sequence[Message]
) -> tuple[PydanticObjectId | None, str]:
    """The tokens the latest reply's turn issued that the next message can still claim, as that reply's suffix, with
    the id of the reply that carries it (None when there is nothing to show).

    The model never sees an earlier turn's tool calls, only this text. Shown the token alone it re-derives the id it
    was issued for, and any mismatch asks again, so a correct model could loop (chat-ask final review). Each token
    comes with its tool and the arguments it was issued for. Only the newest turn's: a token is good in the next
    message only (spec §3.3), so the latest reply must answer the latest user message, and older tokens are dead.
    """
    latest_user = next((m for m in recent if m.role == "user"), None)
    latest_reply = next((m for m in recent if m.role == "assistant"), None)
    if latest_user is None or latest_reply is None or latest_reply.reply_to != str(latest_user.id):
        return None, ""
    rows = (
        await ctx.repo(PendingConfirm)
        .find(
            PendingConfirm.conversation_id == conversation_id,
            PendingConfirm.issued_turn == latest_reply.reply_to,
            PendingConfirm.used_at == None,  # noqa: E711 -- Beanie builds the Mongo query from ==
            PendingConfirm.expires_at > utc_now(),
        )
        .sort("_id")
        .to_list()
    )
    suffix = "".join(f" [confirm {row.token} for {row.tool} {call_arguments(row.key)}]" for row in rows)
    return (latest_reply.id if suffix else None), suffix


class _Offered(BaseModel):
    """The one field `_offered_in` reads, so a long conversation's text and tool records never leave Mongo."""

    suggested_apps: list[str] = Field(default_factory=list)


async def _offered_in(ctx: AppContext, conversation_id: str) -> set[str]:
    """Every app this conversation offered, however long it is (spec §2.4); only messages with an offer are read."""
    rows = (
        await ctx.repo(Message)
        .find(Message.conversation_id == conversation_id, {"suggested_apps.0": {"$exists": True}})
        .project(_Offered)
        .to_list()
    )
    return {app_id for row in rows for app_id in row.suggested_apps}


async def _bind_turn(
    ctx: AppContext, request: ChatRequest, conversation_id: str, prompt: Message
) -> tuple[AppContext, str | None]:
    """ctx bound to this chat turn, for a delete's confirm gate (chat-ask spec §3.3), and the question a tap answers.

    It carries the turn's conversation and user message, the user message right before it (a token is good only in
    the turn after the one that issued it), the values this turn tapped, and every option value of the ask it answers
    (a token offered there but not tapped was declined). api.check_answer already proved the ask is the conversation's
    latest. The question is None unless this turn is a tap.
    """
    # Ordered as _history and api.check_answer order a conversation: created_at, then _id.
    before = (
        await ctx.repo(Message)
        .find(
            Message.conversation_id == conversation_id,
            Message.role == "user",
            Message.created_at <= prompt.created_at,
            Message.id != prompt.id,
        )
        .sort("-created_at", "-_id")
        .limit(1)
        .to_list()
    )
    answer: tuple[str, ...] = ()
    asked: tuple[str, ...] = ()
    question: str | None = None
    if request.answer is not None:
        answer = tuple(request.answer.values)
        answered = await ctx.repo(Message).get(request.answer.to)
        if answered is not None and answered.conversation_id == conversation_id and answered.ask is not None:
            asked = tuple(option.value for option in answered.ask.options)
            question = answered.ask.question
    bound = replace(
        ctx,
        conversation_id=conversation_id,
        turn_id=str(prompt.id),
        answer=answer,
        previous_turn=str(before[0].id) if before else None,
        asked=asked,
    )
    return bound, question


def _bounded(value: Any, limit: int = _RECORD_FIELD_CHARS) -> Any:
    """Cap a value's JSON size before it goes into a stored ToolCallRecord.

    Mirrors dispatch._serialize's shape: truncate the *serialized* form
    rather than mangling the value, and only when it's actually too big — a
    model's tool-call arguments are ordinary small JSON almost always, so
    this is a safety ceiling, not a normal-path transform.
    """
    text = json.dumps(value, ensure_ascii=False, default=str)
    if len(text) <= limit:
        return value
    return {"_truncated": text[:limit]}


def _current_time_prompt(timezone_name: str | None, clock: str | None = None) -> str:
    zone_name = timezone_name or "UTC"
    try:
        zone = ZoneInfo(zone_name)
    except (ZoneInfoNotFoundError, ValueError):
        # Validation normally converts unknown zones to None. Keep prompt assembly
        # safe if the host's timezone database changes between validation and use.
        zone_name = "UTC"
        zone = UTC

    local_now = utc_now().astimezone(zone)
    compact_offset = local_now.strftime("%z")
    offset = f"{compact_offset[:3]}:{compact_offset[3:]}"
    # `%A` follows process-global LC_TIME, so a dependency calling setlocale()
    # could silently put localized, non-ASCII model-facing text in this prompt.
    weekday = _WEEKDAY_NAMES[local_now.weekday()]
    # Spelled out rather than `%I %p`: `%p` follows LC_TIME just like `%A` does.
    if clock == "12h":
        hour = local_now.hour % 12 or 12
        meridiem = "AM" if local_now.hour < 12 else "PM"
        clock_time, rule = f"{hour}:{local_now:%M} {meridiem}", " Write clock times in 12-hour format with AM/PM."
    else:
        clock_time, rule = f"{local_now:%H:%M}", " Write clock times in 24-hour format." if clock == "24h" else ""
    return f"Current time: {local_now:%Y-%m-%d} {clock_time} ({weekday}), timezone {zone_name} (UTC{offset}).{rule}"


async def run_turn(
    ctx: AppContext,
    request: ChatRequest,
    tool_defs: list[ToolDef],
    settings: Settings,
    memory: MemoryProvider,
    installed_apps: Sequence[str] = (),
    offers: AppOffers | None = None,
    model: Model | str | None = None,
    refund: Callable[[], Awaitable[object]] | None = None,
    contexts: Sequence[tuple[str, ContextHook]] = (),
) -> AsyncIterator[ChatEvent]:
    """`refund` gives back the quota unit the caller spent on this turn.

    It runs only when chat.ask never came right on a turn that did no work: no tool ran and no text streamed.
    """
    # Setup raises too: a Mongo hiccup resolving the conversation, or a
    # wire-name collision in `build_toolset`. Both land before the first
    # yield, which is exactly where an escape is unrecoverable — the 200 is
    # already committed. Only `Exception`, so a cancellation
    # (`CancelledError`/`GeneratorExit`) still propagates.
    try:
        key = request.client_message_id
        prompt = await ctx.repo(Message).find_one(Message.client_message_id == key) if key else None
        if prompt is not None:
            # A retry of a message the server already has: its tools ran once, and they run once.
            async for event in _replay(ctx, prompt):
                yield event
            return

        conversation = await _resolve_conversation(ctx, request.conversation_id)
        if conversation is None:
            # An unknown conversation id is a client mistake, not a
            # failure: an event, so the `except` below never sees it.
            yield ChatEvent.error("conversation_not_found")
            return

        conversation_id = str(conversation.id)
        if offers is not None:
            offers.offered_before = await _offered_in(ctx, conversation_id)
        # History read BEFORE the insert below, so the message this turn is
        # about to answer isn't also replayed back as the last line of
        # "recent history" in the same prompt.
        history = await _history(ctx, conversation_id, max_chars=settings.prompt_history_chars)
        try:
            prompt = await ctx.repo(Message).insert(
                conversation_id=conversation_id,
                role="user",
                content=request.message,
                client_message_id=key,
                answer=request.answer,
            )
        except DuplicateKeyError:
            # The same message raced in on another request since the read above, and that one runs
            # the turn. The conversation this one just opened for it would stay behind empty.
            if request.conversation_id is None:
                await ctx.repo(Conversation).delete(conversation_id)
            prompt = await ctx.repo(Message).find_one(Message.client_message_id == key)
            async for event in _replay(ctx, prompt):
                yield event
            return

        # What a delete's confirm gate checks (chat-ask spec §3.3). Bound before the toolset, which closes over ctx.
        ctx, answering = await _bind_turn(ctx, request, conversation_id, prompt)

        # `build_toolset` is per-request and only ever sees `tool_defs` — the
        # caller's own toolset. The model can never widen it: a
        # ToolCallPart naming anything else is unknown to pydantic-ai and
        # never reaches `dispatch`.
        tools, by_wire = build_toolset(
            tool_defs,
            ctx,
            settings.tool_max_result_chars,
            hidden=offers.unlockable if offers else None,
            unlocked=offers.unlocked if offers else (),
        )

        try:
            recalled = await memory.recall(ctx, request.message)
        except Exception:
            # Memory is an enhancement; its failure is not the user's problem.
            logger.exception("memory_recall_failed")
            recalled = []

        # English for the same reason as `agent_system_prompt`: these labels are
        # model-facing, and a Vietnamese label inside an English prompt is one more
        # signal pulling the reply away from the user's own language.
        prompt_parts = [settings.agent_system_prompt]
        # Appended on every turn, including when the list is empty. The model has
        # no other way to learn what the user installed -- a mini-app with no
        # tools contributes nothing to the toolset at all -- and left to infer the
        # empty case it invents one, which is how "no apps installed" became a
        # claim about phone permissions. An absence has to be stated.
        prompt_parts.append(
            f"Mini-apps installed: {', '.join(installed_apps)}"
            if installed_apps
            else "Mini-apps installed: none yet. The user can install some from Superin's Store."
        )
        if offers is not None and (block := offers_prompt(offers)):
            prompt_parts.append(block)
        prompt_parts.append(ASK_RULE)
        # The live apps' preloaded lists (tool contract v2 §5), last of the parts that stay the same between turns.
        if block := render_context(await gather_context(ctx, contexts)):
            prompt_parts.append(block)
        prompt_parts.append(_current_time_prompt(request.timezone, request.clock))
        if recalled:
            prompt_parts.append("What you know about this user: " + "; ".join(recalled))
        if history:
            prompt_parts.append("Recent conversation:\n" + "\n".join(history))
        prompt_parts.append(_reply_language(request.message, answering))

        # A tap's values ride on the live message as they do in history, so this turn acts on the ids (plan ruling 2).
        prompt_text = request.message + (_chose(request.answer.values) if request.answer is not None else "")
        agent = Agent(
            model or settings.llm_model,
            tools=tools,
            system_prompt="\n\n".join(prompt_parts),
            # A plain text reply ends a turn as before; chat.ask ends it on a question (spec §1.1).
            output_type=[str, ask_output()],
        )
    except Exception:
        logger.exception("agent_setup_failed")
        yield ChatEvent.error("internal_error")
        return

    reply_chunks: list[str] = []
    tool_records: list[ToolCallRecord] = []
    cards: list[ChatCard] = []
    suggested: list[str] = []
    installed: list[str] = []
    actions: list[tuple[str, ChatCard | None]] = []
    # `_tool_finished` yields a call's card immediately before that call's `tool_finished`,
    # from the one producer, so the card held here is always the finishing call's own.
    call_card: ChatCard | None = None
    # Hidden tools too: an install unlocks them mid-turn.
    defs = {tool_def.name: tool_def for tool_def in by_wire.values()}
    error_code: str | None = None
    asked: ChatAsk | None = None

    # Same invariant as above: nothing may escape as a raw exception.
    # `aclosing` guarantees `_stream`'s generator is closed
    # (and so its background producer task cancelled and drained — see
    # `_stream`'s docstring) no matter how this loop exits: normal
    # completion, an exception here, or `run_turn` itself being abandoned by
    # its caller.
    try:
        async with aclosing(_stream(agent, prompt_text, by_wire, settings, tool_records)) as stream:
            async for event in stream:
                if event.type == "text" and event.text:
                    reply_chunks.append(event.text)
                elif event.type == "card" and event.card is not None:
                    cards.append(event.card)
                    call_card = event.card
                elif event.type == "tool_finished":
                    tool_def = defs.get(event.tool or "")
                    # What the agent *did* (spec §5): reads and failures change nothing. A restore brings back
                    # what an app already logged as deleted, and "trash" is no app the Activity screen can name,
                    # so it keeps its trace step and leaves no row (trash plan, task 5).
                    if event.ok and tool_def is not None and not tool_def.read_only and tool_def.name != RESTORE_TOOL:
                        actions.append((tool_def.name, call_card))
                    call_card = None
                elif event.type == "app_suggestion" and event.app_id and event.app_id not in suggested:
                    suggested.append(event.app_id)
                elif event.type == "app_installed" and event.app_id and event.app_id not in installed:
                    installed.append(event.app_id)
                elif event.type == "ask" and event.ask is not None:
                    asked = event.ask
                yield event
    except UsageLimitExceeded:
        # The round cap tripped: the model never stopped calling tools on
        # its own. Distinct from a genuine model/provider
        # failure so the client (and our logs) can tell the two apart.
        logger.info("agent_round_cap_hit", conversation_id=conversation_id)
        error_code = "turn_limit_exceeded"
    except _AskNeverValid as exc:
        # chat.ask failed its checks past ASK_RETRIES. Still llm_unavailable to the user, but the unit comes back
        # (owner decision, chat-ask plan review): the model could not form a question, the user asked nothing wrong.
        # Only for a turn that did no work, though: otherwise a user could steer the model through tools or a long
        # answer and then into a broken ask, and have the work free (security ruling, chat-ask fix round 1).
        refundable = not tool_records and not exc.ran_tool and not reply_chunks
        logger.warning(
            "chat_ask_retries_exhausted", conversation_id=conversation_id, reason=exc.reason, refunded=refundable
        )
        error_code = "llm_unavailable"
        if refundable and refund is not None:
            try:
                await refund()
            except Exception:
                # The turn's outcome stands either way; a lost refund is one unit, not a failed turn.
                logger.exception("quota_refund_failed")
    except Exception:
        logger.exception("agent_run_failed")
        error_code = "llm_unavailable"
        # ponytail: no refund for the quota unit this turn already burned (chat.ask's exhausted retries, above, are
        # the one exception).
        # Metering the attempt rather than the success is the industry norm —
        # OpenAI counts a failed request against the per-minute limit too.
        # Ceiling: if `llm_unavailable` with an empty reply shows up in
        # metrics as a real user complaint, the upgrade is one `$inc: -1` on
        # the same ai_chat RateCounter bucket, right here in this except.

    # Persist on EVERY exit above, the two error_code cases included: tools
    # may already have changed the user's data by the time a round cap or a
    # model failure ends the loop, and that must not vanish from the
    # conversation record. One chunk per model round, a paragraph each: the
    # client joins them the same way live (`joinReplyChunk`), so a reloaded
    # turn reads as it streamed.
    reply = "\n\n".join(reply_chunks)
    try:
        assistant = await ctx.repo(Message).insert(
            conversation_id=conversation_id,
            role="assistant",
            content=reply,
            tool_calls=tool_records,
            cards=cards,
            suggested_apps=suggested,
            installed_apps=installed,
            ask=asked,
            reply_to=str(prompt.id),
            error_code=error_code,
        )
        fields = {"updated_at": utc_now()}
        if conversation.title is None:
            fields["title"] = request.message[:60]
        if await ctx.repo(Conversation).update(conversation_id, fields) is None:
            raise RuntimeError("conversation disappeared before persistence completed")
    except Exception:
        # A write failing here must not escape as a raw exception (finding
        # 1) — the client is already mid-stream. `error_code` above (if any)
        # is superseded: persistence is the more specific failure.
        logger.exception("turn_persist_failed")
        yield ChatEvent.error("turn_persist_failed")
        return

    # ponytail: one insert per action before `done` (each also re-checks the account), a few
    # Mongo round trips on a tool-heavy turn; one insert_many on the collection if that shows.
    try:
        for tool_name, card in actions:
            await ctx.repo(AgentAction).insert(
                conversation_id=conversation_id,
                # The loader guarantees the `<app>.<tool>` shape (dispatch._app_id).
                app_id=tool_name.partition(".")[0],
                tool=tool_name,
                card=card,
            )
    except AppError:
        # The account is being deleted (ScopedRepo.insert refuses): expected, not a fault.
        logger.info("activity_persist_skipped")
    except Exception:
        # A log of the turn, not the turn: the user's data already changed and the reply is
        # stored, so a lost row must not turn a finished turn into an error.
        logger.exception("activity_persist_failed")

    try:
        await memory.remember(ctx, request.message, reply)
    except Exception:
        # Memory is an enhancement; a turn the user already paid quota for
        # must not fail because the memory backend is down.
        logger.exception("memory_remember_failed")

    if error_code is not None:
        yield ChatEvent.error(error_code)
    else:
        yield ChatEvent.done(message_id=str(assistant.id), conversation_id=conversation_id)


# How long after its message a turn may still be running: past the slowest turn the round cap allows.
_REPLAY_WAIT_SECONDS = 120.0
_REPLAY_POLL_SECONDS = 0.5


async def _replay(ctx: AppContext, prompt: Message) -> AsyncIterator[ChatEvent]:
    """The turn that answered `prompt`, streamed again from what was stored: no model, no tools.

    A retry usually arrives while that turn still runs -- the client lost the stream, the server
    did not stop (api.py) -- so it waits for the reply to be stored first. The wait runs from the
    message's own time, not the retry's: a turn that never stored a reply (the process died
    mid-turn, its setup or its persistence failed) is lost, and every later retry says so at once
    rather than waiting again. Lost is not retryable under the same key -- its tools may have run.
    """
    # ponytail: polls Mongo; an in-process wait on the running turn if replays ever get common.
    deadline = prompt.created_at + timedelta(seconds=_REPLAY_WAIT_SECONDS)
    while (reply := await ctx.repo(Message).find_one(Message.reply_to == str(prompt.id))) is None:
        if utc_now() >= deadline:
            yield ChatEvent.error("turn_lost")
            return
        await asyncio.sleep(_REPLAY_POLL_SECONDS)
    for record in reply.tool_calls:
        yield ChatEvent.tool_started(record.tool)
        yield ChatEvent.tool_finished(record.tool, record.ok)
    for card in reply.cards:
        yield ChatEvent.card_event(card)
    for app_id in reply.suggested_apps:
        yield ChatEvent.app_suggestion(app_id)
    for app_id in reply.installed_apps:
        yield ChatEvent.app_installed(app_id)
    if reply.content:
        # Stored joined, so one chunk reads exactly as the live ones did once joined.
        yield ChatEvent.text_delta(reply.content)
    if reply.ask is not None:
        yield ChatEvent.ask_event(reply.ask)
    if reply.error_code is not None:
        # The turn failed after doing what it did; its replay fails the same way, not as a success.
        yield ChatEvent.error(reply.error_code)
    else:
        yield ChatEvent.done(message_id=str(reply.id), conversation_id=reply.conversation_id)


_STREAM_DONE = object()  # sentinel: the producer task has nothing more to send


async def _stream(
    agent: Agent,
    message: str,
    by_wire: dict[str, ToolDef],
    settings: Settings,
    tool_records: list[ToolCallRecord],
) -> AsyncIterator[ChatEvent]:
    """Walk the run graph, translating nodes into ChatEvents.

    `UsageLimits(request_limit=...)` is the round cap — a library-enforced
    bound rather than a counter of our own, so it cannot
    drift from the retries Pydantic AI does internally. It raises
    `UsageLimitExceeded` once the next model request would exceed it; the
    caller (`run_turn`) turns that into an `error` event.

    Every `ModelResponse` — text-only or carrying tool calls — arrives on a
    `CallToolsNode` (pydantic-ai always routes through it), so that is the
    only node type this walks. `ModelRequestNode` is left to advance on its
    own via the run's default `next()`: we don't need token-level text
    deltas, since the full text is already sitting on the `CallToolsNode`
    that follows it.

    Why a background task + queue instead of `async with agent.iter(...) as
    run: async for node in run: ... yield`: `agent.iter` owns an anyio cancel
    scope, and suspending a `yield` across it (as the straightforward version
    of this function used to) means the scope is entered in this coroutine's
    task and can only be exited from an `athrow()` during generator
    finalisation — a different context. Abandoning the stream mid-turn (a
    routine event: a phone backgrounds the app mid-reply) then corrupts
    teardown: `aclose()` returns, but the *consuming* task gets cancelled out
    from under it, and pydantic-ai's own generators raise `RuntimeError:
    aclose(): asynchronous generator is already running`.

    Pydantic-ai 2.37.0 ships a purpose-built fix for exactly this —
    `Agent.run_stream_events()` — which runs the graph in its own background
    `asyncio.Task` and forwards events over an `anyio` memory stream (see its
    `AgentRunEvents`/`aclose()`); a consumer can abandon it safely by design.
    It was not used here: it always drives the model through
    `model.request_stream(...)`, which `pydantic_ai.models.function.
    FunctionModel` only supports when constructed with a `stream_function` —
    every test in this repo constructs `FunctionModel(respond)`
    without one, so adopting it would mean rewriting every fixture, a far
    bigger change than this fix warrants. This function borrows the same
    *shape* — a background task owns `agent.iter()` end to end; this
    generator only ever awaits a plain `asyncio.Queue` — built from `asyncio`
    (stdlib) instead.

    A run that ends on chat.ask (an output tool) leaves a ChatAsk as its
    output. Output-tool calls are never FunctionToolCallEvents, so they make
    no step. The question goes out as text and then as the ask once the run
    is over. A run whose chat.ask calls never pass `_ask`'s checks raises
    `_AskNeverValid`, so `run_turn` can give the quota unit back when the
    turn did no work.
    """
    limits = UsageLimits(request_limit=settings.agent_max_rounds)
    queue: asyncio.Queue[ChatEvent | Exception | object] = asyncio.Queue()

    carded: set[str] = set()

    async def produce() -> None:
        asks = False
        ran_tool = False
        try:
            async with agent.iter(message, usage_limits=limits) as run:
                async for node in run:
                    if not Agent.is_call_tools_node(node):
                        continue

                    parts = node.model_response.parts
                    # The round that asks is the question: its own prose would show it twice (plan ruling 1).
                    asks = any(isinstance(part, ToolCallPart) and part.tool_name == _ASK_WIRE for part in parts)
                    text = "" if asks else "".join(part.content for part in parts if isinstance(part, TextPart))
                    if text:
                        await queue.put(ChatEvent.text_delta(text))

                    calls_by_id: dict[str, ToolCallPart] = {}
                    async with node.stream(run.ctx) as handle_stream:
                        async for event in handle_stream:
                            if isinstance(event, FunctionToolCallEvent):
                                ran_tool = True
                                calls_by_id[event.part.tool_call_id] = event.part
                                name = _tool_name(by_wire, event.part.tool_name)
                                # Offering an app is not a step an app takes; it shows as its own card.
                                if name not in PLATFORM_TOOLS:
                                    await queue.put(ChatEvent.tool_started(name))
                            elif isinstance(event, FunctionToolResultEvent):
                                async for chat_event in _tool_finished(
                                    event, calls_by_id, by_wire, tool_records, carded
                                ):
                                    await queue.put(chat_event)
                output = run.result.output if run.result is not None else None
                if isinstance(output, ChatAsk):
                    # The question first, as text: an older client shows it as the reply and ignores the ask.
                    await queue.put(ChatEvent.text_delta(output.question))
                    await queue.put(ChatEvent.ask_event(output))
                # What the turn cost, and how much of its prompt the provider's prefix cache served (tool contract v2
                # §5.3). DeepSeek reports the hit as prompt_cache_hit_tokens, which pydantic-ai keeps in details.
                used = run.usage
                logger.info(
                    "turn_usage",
                    requests=used.requests,
                    tool_calls=used.tool_calls,
                    input_tokens=used.input_tokens,
                    output_tokens=used.output_tokens,
                    cache_hit_tokens=used.details.get("prompt_cache_hit_tokens", used.cache_read_tokens),
                )
        except Exception as exc:
            # Not `BaseException`: a cancellation (ours, cleaning up below, or
            # an external one) must propagate through the task normally
            # rather than being swallowed and reported as a queue item.
            if asks and isinstance(exc, UnexpectedModelBehavior) and str(exc).startswith(_OUTPUT_RETRIES_EXCEEDED):
                # pydantic-ai chains the last ModelRetry under its own error: that is `_ask`'s reason.
                never_valid = _AskNeverValid(_ask_failure_reason(exc.__cause__), ran_tool)
                never_valid.__cause__ = exc
                exc = never_valid
            await queue.put(exc)
        finally:
            await queue.put(_STREAM_DONE)

    task = asyncio.create_task(produce())
    try:
        while True:
            item = await queue.get()
            if item is _STREAM_DONE:
                break
            if isinstance(item, Exception):
                raise item
            yield item
    finally:
        # Reached on normal completion, on the exception re-raised above, and
        # on this generator being closed early (a client disconnect): either
        # way the producer must not outlive it. If it already finished this
        # is a harmless no-op; if not, cancel it and wait for the `async
        # with agent.iter(...)` inside it to unwind in its own task, which is
        # exactly the ordinary (non-cancel-scope-crossing) way to do it.
        if not task.done():
            task.cancel()
        try:
            await task
        except asyncio.CancelledError:
            # When the producer isn't already done, this await genuinely
            # suspends — and a cancellation aimed at the task
            # *driving this generator* (not the producer) can land right
            # here. `Task.cancelling()` (3.11+; repo requires >=3.12) is the
            # documented way to tell "my own pending cancellation" from "a
            # CancelledError that just happens to surface here": it's
            # nonzero only when someone called `.cancel()` on the current
            # task itself, which is exactly the case that must keep
            # propagating rather than being read as the producer's own.
            if (current := asyncio.current_task()) is not None and current.cancelling():
                raise
        except Exception:
            pass


def _tool_name(by_wire: dict[str, ToolDef], wire: str) -> str:
    tool_def = by_wire.get(wire)
    return tool_def.name if tool_def is not None else wire


async def _tool_finished(
    event: FunctionToolResultEvent,
    calls_by_id: dict[str, ToolCallPart],
    by_wire: dict[str, ToolDef],
    tool_records: list[ToolCallRecord],
    carded: set[str],
) -> AsyncIterator[ChatEvent]:
    """`carded` is the app ids this turn already drew an upgrade/offer card for; the producer owns it."""
    part = event.part
    call = calls_by_id.get(part.tool_call_id)
    name = _tool_name(by_wire, call.tool_name if call is not None else part.tool_name)
    args = _bounded(call.args_as_dict()) if call is not None else {}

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

    if name in PLATFORM_TOOLS:
        # No step and no record: the client would print the platform's wire name as a step. The card is the trace.
        app_id = args.get("app_id")
        result = (part.metadata or {}).get("result") if isinstance(part, ToolReturnPart) else None
        if not isinstance(app_id, str) or not isinstance(result, dict):
            return
        if name == SUGGEST_TOOL and ok and not result.get("already_offered"):
            carded.add(app_id)
            yield ChatEvent.app_suggestion(app_id)
        elif name == INSTALL_TOOL and ok and not result.get("already"):
            yield ChatEvent.app_installed(app_id)
        elif name == INSTALL_TOOL and result.get("error") == "needs_premium" and app_id not in carded:
            # The user asked for it this time, so the upgrade card draws even after an earlier offer (spec §2.5).
            carded.add(app_id)
            yield ChatEvent.app_suggestion(app_id)
        return

    tool_records.append(
        ToolCallRecord(tool=name, args=args, ok=ok, result_summary=str(part.content)[:_RECORD_FIELD_CHARS])
    )
    if card is not None:
        yield ChatEvent.card_event(card)
    yield ChatEvent.tool_finished(name, ok)
