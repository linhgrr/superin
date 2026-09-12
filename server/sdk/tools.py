import inspect
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from pydantic import BaseModel, create_model


@dataclass
class ToolDef:
    name: str
    description: str
    # The plugin function a tool call actually runs (server/agent/dispatch.py
    # validates the model's arguments against params_model, then awaits this).
    fn: Callable
    params_model: type[BaseModel]
    # A tool the unattended notification composer may call. Default False keeps
    # every existing tool out of the composer's reach until explicitly opted in.
    read_only: bool = False

    @property
    def params_schema(self) -> dict[str, Any]:
        """JSON schema advertised to the model. Derived from params_model so
        the schema and the validation can never disagree — they used to be
        able to, because the model was built and then thrown away."""
        return self.params_model.model_json_schema()


def _params_model(fn: Callable) -> type[BaseModel]:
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
    return create_model(f"{fn.__name__}_params", **fields)


def tool(name: str, description: str, *, read_only: bool = False):
    def deco(fn: Callable) -> Callable:
        fn.__tool__ = ToolDef(
            name=name,
            description=description,
            fn=fn,
            params_model=_params_model(fn),
            read_only=read_only,
        )
        return fn

    return deco
