"""Invoke a plugin tool on behalf of the model.

Four jobs the agent loop must not have to think about:

1. **Validate arguments** against the tool's own params model. The arguments
   come from a language model, so a missing required field or a wildly wrong
   type is routine. Before this existed, `ToolDef.params_schema` advertised
   a contract nothing enforced.
2. **Never let a tool failure kill the turn.** A raising tool becomes a
   structured error the model can read and react to.
3. **Bound the result.** A tool can return an unbounded list; injecting all
   of it into the model's context costs money and can exceed the window.
4. **Report a returned error as a failure** (tool contract v2 §1.2). A tool
   answers a miss, a refusal or a question as a dict with a top-level
   `error` rather than raising; the loop must not count it as an action.
"""

import json
from dataclasses import dataclass, replace
from typing import Any
from uuid import uuid4

from pydantic import ValidationError

from server.agent.protocol import ChatCard
from server.logging_config import get_logger
from server.sdk import AppContext, ToolDef

logger = get_logger(__name__)


def _app_id(tool_def: ToolDef) -> str:
    """The plugin a tool belongs to. `build_toolset` guarantees the `<app>.<tool>`
    shape, so the prefix is the id -- and it is what makes a plugin's failures
    filterable in the logs without the platform holding a second mapping."""
    return tool_def.name.partition(".")[0]


DEFAULT_MAX_RESULT_CHARS = 8_000


@dataclass
class DispatchResult:
    ok: bool
    payload: Any = None
    serialized: str = ""
    card: ChatCard | None = None
    error_code: str | None = None
    truncated: bool = False


def _serialize(payload: Any, max_chars: int) -> tuple[str, bool]:
    text = json.dumps(payload, ensure_ascii=False, default=str)
    if len(text) <= max_chars:
        return text, True
    # Truncate the serialized form rather than the payload: the payload's
    # shape is the tool's business, and a half-removed list is more
    # confusing to a model than an explicit notice.
    return (
        text[:max_chars] + f"… [truncated at {max_chars} characters]",
        False,
    )


async def dispatch(
    tool_def: ToolDef,
    ctx: AppContext,
    raw_args: dict[str, Any],
    max_result_chars: int = DEFAULT_MAX_RESULT_CHARS,
) -> DispatchResult:
    try:
        # The timezone context makes a naive datetime argument the user's wall time, not
        # UTC: that is the clock the model's prompt shows (server/sdk/datetime_utils.py).
        validated = tool_def.params_model.model_validate(raw_args, context={"timezone": ctx.timezone})
    except ValidationError as exc:
        # Log the detail, tell the model only that its arguments were wrong
        # plus which fields — enough to retry, without echoing back data.
        fields = [".".join(str(p) for p in e["loc"]) for e in exc.errors()]
        logger.info("tool_invalid_arguments", tool=tool_def.name, app_id=_app_id(tool_def), fields=fields)
        payload = {"error": "invalid_arguments", "fields": fields}
        serialized, _ = _serialize(payload, max_result_chars)
        return DispatchResult(ok=False, error_code="tool_invalid_arguments", serialized=serialized)

    try:
        # The platform, not the plugin, says which app this call acts for: the tool's
        # `<app_id>.` prefix (enforced by the loader). AppContext.schedule scopes on it.
        # Field by field, not model_dump(): a parameter typed as a model (shopping.add's list of
        # items) reaches the tool as that model, not as a dict its annotation says it is not.
        result = await tool_def.fn(replace(ctx, app_id=_app_id(tool_def)), **dict(validated))
    except Exception:
        # Structured, and deliberately without the exception message: a
        # tool's message can carry another user's data or internal detail,
        # and it would go straight into the model's context and from there
        # into the reply text.
        logger.exception("tool_failed", tool=tool_def.name, app_id=_app_id(tool_def))
        payload = {"error": "tool_failed", "tool": tool_def.name}
        serialized, _ = _serialize(payload, max_result_chars)
        return DispatchResult(ok=False, error_code="tool_failed", serialized=serialized)

    if isinstance(result, dict) and "error" in result:
        # A failure to the loop -- no Activity row, a step the clients end red unless a later call of the same tool
        # corrects it -- though the model reads all of it, candidates and hint included. A failed call carries no card.
        if result.pop("display", None) is not None:
            logger.warning("tool_bad_display", tool=tool_def.name, app_id=_app_id(tool_def))
        serialized, fit = _serialize(result, max_result_chars)
        return DispatchResult(
            ok=False, payload=result, serialized=serialized, error_code=str(result["error"]), truncated=not fit
        )

    card = None
    if isinstance(result, dict) and "display" in result:
        # A tool opts into a card by adding a `display` key. The platform
        # takes it out before the model sees the result: a card is UI, and
        # feeding it back to the model wastes context and invites it to
        # describe the card instead of the fact.
        raw_card = result.pop("display")
        try:
            # The platform's id, never the tool's: a tool reusing one would merge two cards' state.
            card = ChatCard.model_validate(raw_card).model_copy(update={"id": uuid4().hex})
        except ValidationError:
            logger.warning("tool_bad_display", tool=tool_def.name, app_id=_app_id(tool_def))

    serialized, fit = _serialize(result, max_result_chars)
    return DispatchResult(ok=True, payload=result, serialized=serialized, card=card, truncated=not fit)
