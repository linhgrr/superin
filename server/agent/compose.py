"""Bounded, non-streaming agent call that composes one proactive push.

Not run_turn: that is chat/SSE-specific. This is a single Agent.run with
structured output, a read-only toolset, hard caps, and best-effort failure
(returns None so the scheduler can fall back to templated delivery).
"""

import asyncio
import re
from dataclasses import replace

from pydantic import BaseModel
from pydantic_ai import Agent
from pydantic_ai.models import Model
from pydantic_ai.usage import UsageLimits

from server.agent.loop import _current_time_prompt
from server.agent.registry import build_toolset
from server.config import Settings
from server.loader import LoadedApp
from server.logging_config import get_logger
from server.sdk import AppContext, TriggerEvent

logger = get_logger(__name__)

_URL_RE = re.compile(r"https?://", re.IGNORECASE)
_TITLE_MAX = 80
_BODY_MAX = 240

_COMPOSER_PROMPT = (
    "You write ONE short push notification telling the user about the proactive "
    "events listed below; summarize them into a single title and body. You MAY "
    "call the available read-only tools to add useful, factual context. Never "
    "state a fact not supported by the events or a tool result. Do not use "
    "urgency, scarcity, or pressure language beyond the plain facts. Do not "
    "include any link or URL. Return only a title and a body."
)


class NotificationDraft(BaseModel):
    title: str
    body: str


def _events_prompt(events: list[TriggerEvent], app_names: list[str]) -> str:
    installed = ", ".join(app_names) if app_names else "(none)"
    lines = [f"- type={e.type} " + " ".join(f"{k}={v}" for k, v in e.params.items()) for e in events]
    return f"Installed apps: {installed}\nProactive events:\n" + "\n".join(line.rstrip() for line in lines)


async def compose_notification(
    ctx: AppContext,
    events: list[TriggerEvent],
    apps: list[LoadedApp],
    model: Model,
    settings: Settings,
    locale: str | None,
    timezone: str | None,
) -> NotificationDraft | None:
    try:
        read_defs = [td for loaded in apps for td in loaded.tools if td.read_only]
        # The same zone the prompt's clock is in, so tools localize as they do in chat.
        tools, _by_wire = build_toolset(read_defs, replace(ctx, timezone=timezone), settings.tool_max_result_chars)
        language = f"The user's language is {locale}." if locale else "The user's language is English."
        system = "\n".join([_current_time_prompt(timezone), _COMPOSER_PROMPT, language])
        agent = Agent(model, tools=tools, output_type=NotificationDraft, system_prompt=system)
        prompt = _events_prompt(events, [loaded.manifest.name for loaded in apps])
        async with asyncio.timeout(settings.notify_compose_timeout_seconds):
            result = await agent.run(
                prompt,
                usage_limits=UsageLimits(
                    request_limit=settings.notify_compose_max_rounds,
                    tool_calls_limit=settings.notify_compose_max_tool_calls,
                ),
            )
        title = result.output.title.strip()[:_TITLE_MAX]
        body = result.output.body.strip()[:_BODY_MAX]
        if not title or not body:
            return None
        if _URL_RE.search(title) or _URL_RE.search(body):
            logger.warning("notify_compose_rejected_url", user_id=ctx.user_id)
            return None
        return NotificationDraft(title=title, body=body)
    except Exception:
        # Best-effort, like the scheduler: a timeout, usage-limit, provider error,
        # or validation failure degrades to templated delivery, never escapes.
        logger.exception("notify_compose_failed", user_id=ctx.user_id)
        return None
