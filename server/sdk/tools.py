import inspect
from dataclasses import dataclass
from typing import Any, Callable

from pydantic import create_model


@dataclass
class ToolDef:
    name: str
    description: str
    # The callable the tool-execution engine invokes. Unread today — the only
    # current consumer (server/debug.py) lists name/description/params_schema —
    # but consumed by 2c's chat agent, which dispatches tool calls to `fn`.
    # Kept rather than cut so 2c need not re-wire every @tool decorator.
    fn: Callable
    params_schema: dict[str, Any]


def _params_schema(fn: Callable) -> dict[str, Any]:
    # eval_str=True resolves string annotations (e.g. from a plugin module
    # using `from __future__ import annotations`) against fn's own globals,
    # instead of handing pydantic a bare string it would treat as a forward
    # reference and try to resolve against *this* module's namespace.
    sig = inspect.signature(fn, eval_str=True)
    params = list(sig.parameters.values())
    if not params or params[0].name != "ctx":
        raise TypeError(f"tool {fn.__name__} must take ctx as its first parameter")
    fields: dict[str, Any] = {}
    for param in params[1:]:  # bỏ tham số ctx
        annotation = param.annotation if param.annotation is not inspect.Parameter.empty else str
        default = param.default if param.default is not inspect.Parameter.empty else ...
        fields[param.name] = (annotation, default)
    model = create_model(f"{fn.__name__}_params", **fields)
    return model.model_json_schema()


def tool(name: str, description: str):
    def deco(fn: Callable) -> Callable:
        fn.__tool__ = ToolDef(
            name=name, description=description, fn=fn, params_schema=_params_schema(fn)
        )
        return fn

    return deco
