"""Turn the plugin tool registry into an agent toolset.

A plugin declares tools with `@tool("todo.add", ...)` and knows nothing about
the agent — that is the isolation guarantee, and this module is what preserves
it.

Two things happen here:

1. **Wire naming.** Providers restrict function names (OpenAI:
   `^[a-zA-Z0-9_-]{1,64}$`), so the plugin-facing `todo.add` cannot go on the
   wire. It becomes `todo__add`, and a dict maps back — not string splitting,
   because both app ids and tool names may contain underscores, which makes
   splitting ambiguous.
2. **Context injection.** The tool's first parameter is the platform's
   `AppContext`, carrying the authenticated user. `ToolDef.params_model`
   already excludes `ctx` (see `server/sdk/tools.py`), so the schema handed
   to the model never advertises it; the request's `ctx` is instead closed
   over here and passed straight to `dispatch`, so no prompt can choose whose
   data a tool reads.
"""

from typing import Any

from pydantic_ai.tools import Tool

from server.agent.dispatch import dispatch
from server.sdk import AppContext, ToolDef


def wire_name(tool_name: str) -> str:
    return tool_name.replace(".", "__")


def build_toolset(
    tool_defs: list[ToolDef],
    ctx: AppContext,
    max_result_chars: int,
) -> tuple[list[Tool], dict[str, ToolDef]]:
    """Toolset for one request, plus a wire-name -> ToolDef map.

    Built per request because `ctx` is per request. Sharing one toolset
    across users would mean a captured identity, which is the failure mode
    worth paying an object allocation to make impossible.
    """
    tools: list[Tool] = []
    by_wire: dict[str, ToolDef] = {}

    for tool_def in tool_defs:
        name = wire_name(tool_def.name)
        by_wire[name] = tool_def
        tools.append(_as_agent_tool(tool_def, name, ctx, max_result_chars))

    return tools, by_wire


def _as_agent_tool(
    tool_def: ToolDef, name: str, ctx: AppContext, max_result_chars: int
) -> Tool:
    async def call(run_ctx: Any, **kwargs: Any) -> str:
        # `ctx` here is the request's AppContext, closed over above — never
        # the model's `run_ctx` and never taken from `kwargs`. `dispatch`
        # also turns a raising tool into a structured error so one bad tool
        # cannot end the turn.
        result = await dispatch(tool_def, ctx, kwargs, max_result_chars=max_result_chars)
        return result.serialized

    # tool_def.params_model already excludes `ctx` (server/sdk/tools.py), so
    # this schema — and the tool call signature above — never mention it.
    return Tool.from_schema(
        call,
        name=name,
        description=tool_def.description,
        json_schema=tool_def.params_schema,
        takes_ctx=True,
    )
