import inspect
from dataclasses import dataclass
from typing import Any, Callable

from pydantic import create_model


@dataclass
class ToolDef:
    name: str
    description: str
    fn: Callable
    params_schema: dict[str, Any]


def _params_schema(fn: Callable) -> dict[str, Any]:
    sig = inspect.signature(fn)
    fields: dict[str, Any] = {}
    for pname, param in list(sig.parameters.items())[1:]:  # bỏ tham số ctx
        annotation = param.annotation if param.annotation is not inspect.Parameter.empty else str
        default = param.default if param.default is not inspect.Parameter.empty else ...
        fields[pname] = (annotation, default)
    model = create_model(f"{fn.__name__}_params", **fields)
    return model.model_json_schema()


def tool(name: str, description: str):
    def deco(fn: Callable) -> Callable:
        fn.__tool__ = ToolDef(
            name=name, description=description, fn=fn, params_schema=_params_schema(fn)
        )
        return fn

    return deco
