"""Turn the plugin tool registry into an agent toolset.

A plugin declares tools with `@tool("todo.add", ...)` and knows nothing about
the agent — that is the isolation guarantee, and this module is what preserves
it.

Two things happen here:

1. **Wire naming.** Providers restrict function names (OpenAI:
   `^[a-zA-Z0-9_-]{1,64}$`), so the plugin-facing `todo.add` cannot go on the
   wire. It becomes `todo__add`, and a dict maps back — not string splitting,
   because both app ids and tool names may contain underscores, which makes
   splitting ambiguous. `wire_name` is not injective (a tool literally named
   `todo__add` collides with `todo.add`), so `build_toolset` raises loudly on
   a collision instead of letting `by_wire` silently shadow one of the two.
2. **Context injection.** The tool's first parameter is the platform's
   `AppContext`, carrying the authenticated user. `ToolDef.params_model`
   already excludes `ctx` (see `server/sdk/tools.py`), so the schema handed
   to the model never advertises it; the request's `ctx` is instead closed
   over here and passed straight to `dispatch`, so no prompt can choose whose
   data a tool reads.
"""

from collections.abc import Container, Mapping, Sequence
from typing import Any

from pydantic_ai.messages import ToolReturn
from pydantic_ai.tools import Tool

from server.agent.dispatch import dispatch
from server.sdk import AppContext, ToolDef


def wire_name(tool_name: str) -> str:
    return tool_name.replace(".", "__")


def build_toolset(
    tool_defs: list[ToolDef],
    ctx: AppContext,
    max_result_chars: int,
    hidden: Mapping[str, Sequence[ToolDef]] | None = None,
    unlocked: Container[str] = (),
) -> tuple[list[Tool], dict[str, ToolDef]]:
    """Toolset for one request, plus a wire-name -> ToolDef map.

    Built per request because `ctx` is per request. Sharing one toolset
    across users would mean a captured identity, which is the failure mode
    worth paying an object allocation to make impossible.

    `hidden` maps an app id to tools the model must not see until `unlocked` names that app: apps.install adds to it
    mid-turn and pydantic-ai re-asks `prepare` on every model request (install-upsell spec §2.6).
    """
    tools: list[Tool] = []
    by_wire: dict[str, ToolDef] = {}

    def add(tool_def: ToolDef) -> Tool:
        name = wire_name(tool_def.name)
        if name in by_wire:
            raise ValueError(
                f"tool name collision on the wire: {by_wire[name].name!r} and {tool_def.name!r} both map to {name!r}"
            )
        by_wire[name] = tool_def
        tool = _as_agent_tool(tool_def, name, ctx, max_result_chars)
        tools.append(tool)
        return tool

    for tool_def in tool_defs:
        add(tool_def)
    for app_id, defs in (hidden or {}).items():
        for tool_def in defs:
            # Assigned, not passed: Tool.from_schema takes no `prepare` in 2.37.0.
            add(tool_def).prepare = _until_added(app_id, unlocked)

    return tools, by_wire


def _until_added(app_id: str, unlocked: Container[str]):
    def prepare(run_ctx, tool_definition):
        return tool_definition if app_id in unlocked else None

    return prepare


def _as_agent_tool(tool_def: ToolDef, name: str, ctx: AppContext, max_result_chars: int) -> Tool:
    # No `RunContext` parameter here (and `takes_ctx` stays False, below):
    # this wrapper never reads pydantic-ai's context, only the request's own
    # `ctx`, closed over above. Keeping the wrapper free of any reserved
    # parameter name means it cannot be broken by a plugin tool that happens
    # to declare a same-named parameter of its own — the model's kwargs land
    # entirely in `**kwargs`, never double-bound against a positional arg.
    async def call(**kwargs: Any) -> ToolReturn:
        # `dispatch` also turns a raising tool into a structured error so one
        # bad tool cannot end the turn.
        result = await dispatch(tool_def, ctx, kwargs, max_result_chars=max_result_chars)
        # `ToolReturn.metadata` is pydantic-ai's own channel for data the model
        # never sees but the app needs back: `return_value` is exactly the
        # string the model used to get, so this is a no-op for the model and
        # the only way the agent loop learns whether the call ok'd and whether
        # it produced a card — dispatch already popped the card out of
        # `result.serialized`, so that information exists nowhere else once
        # this call returns. This also keeps dispatch a single call site: the
        # loop reads the outcome off this event instead of invoking it again.
        # The platform tools' outcome (offered, installed, needs_premium) is read from `result`.
        return ToolReturn(
            return_value=result.serialized,
            metadata={"ok": result.ok, "card": result.card, "error": result.error_code, "result": result.payload},
        )

    # tool_def.params_model already excludes `ctx` (server/sdk/tools.py), so
    # this schema — and the tool call signature above — never mention it.
    return Tool.from_schema(
        call,
        name=name,
        description=tool_def.description,
        json_schema=tool_def.params_schema,
        # Write tools read-modify-write whole rows, so two in one reply would lose a write: a
        # sequential tool runs alone as a barrier. Read-only tools stay parallel.
        sequential=not tool_def.read_only,
    )
