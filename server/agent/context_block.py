"""The preloaded lists in the chat prompt (tool contract v2 §5).

Each live app may export CONTEXT; this module gathers its lists and renders one block of them, which run_turn places
before the current-time line. Everything before that line is the same between turns while the data is, so DeepSeek's
prefix cache can reuse it: the rows come in each list tool's own order and the caps cut the same way every time.
"""

import asyncio
from collections.abc import Sequence
from dataclasses import replace

from server.logging_config import get_logger
from server.sdk import AppContext, ContextHook, ContextList

logger = get_logger(__name__)

# Defaults to tune from real list sizes; no published harness states a threshold (preload-research.md).
MAX_ROWS = 30
MAX_CHARS = 2_500
# A hook that hangs would hold up every turn's first token; past this it is skipped like a failed one.
HOOK_SECONDS = 1.5

HEADING = (
    "Your data (ids and names only; use these ids, never invent one). For balances, amounts, streaks or whether"
    " something is done, call the app's tool; when the thing the user means is not listed, call the tool named on"
    " its line."
)


async def gather(ctx: AppContext, hooks: Sequence[tuple[str, ContextHook]]) -> list[ContextList]:
    """Every live app's lists, in app-id order. An app whose hook fails is skipped, as a memory recall failure is."""
    lists: list[ContextList] = []
    for app_id, hook in sorted(hooks, key=lambda pair: pair[0]):
        try:
            async with asyncio.timeout(HOOK_SECONDS):
                lists += await hook(replace(ctx, app_id=app_id))
        except Exception:
            logger.exception("app_context_failed", app_id=app_id)
    return lists


def _row(row: str) -> str:
    # Names are the user's own text: squashed onto one line, a name can never pass for a row of its own.
    return "- " + " ".join(row.split())


def _line(entry: ContextList) -> str:
    """The list under its own line, one row per line."""
    shown = entry.rows[:MAX_ROWS]
    lines = [f"{entry.entity} ({entry.columns}):" + ("" if shown else " none"), *map(_row, shown)]
    if len(entry.rows) > len(shown):
        lines.append(f"- and {len(entry.rows) - len(shown)} more: call {entry.tool}")
    return "\n".join(lines)


def _count_line(entry: ContextList) -> str:
    return f"{entry.entity}: {len(entry.rows)}; call {entry.tool}"


def render(lists: Sequence[ContextList]) -> str | None:
    """The block, or None with no lists. Past MAX_CHARS, lists turn into count lines from the last app back, so a list
    is shortened but never dropped without a word. A count line is never cut further: only some fifteen apps' worth of
    them could pass the cap."""
    if not lists:
        return None
    parts = [_line(entry) for entry in lists]
    for i in reversed(range(len(lists))):
        if sum(len(part) + 1 for part in parts) + len(HEADING) <= MAX_CHARS:
            break
        parts[i] = _count_line(lists[i])
    return "\n".join([HEADING, *parts])
