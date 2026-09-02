import importlib.util
from pathlib import Path

import pytest

from server.sdk import tool


def test_tool_without_ctx_first_param_raises_type_error():
    with pytest.raises(TypeError, match="ctx"):

        @tool("bad.tool", "missing ctx parameter")
        async def bad_tool(text: str) -> dict:
            return {"text": text}


def test_future_annotations_tool_resolves_plugin_local_type(tmp_path: Path):
    # Regression for: a plugin module using `from __future__ import
    # annotations` (an ordinary modern idiom) stores annotations as strings.
    # Without eval_str=True, create_model would receive the literal string
    # "TodoIn" and pydantic would try to resolve it as a forward reference
    # against server.sdk.tools' namespace instead of the plugin's, raising
    # PydanticUndefinedAnnotation at decoration time.
    src = '''
from __future__ import annotations

from pydantic import BaseModel

from server.sdk import tool


class TodoIn(BaseModel):
    text: str


@tool("demo.future_annotations", "uses future annotations")
async def make(ctx, item: TodoIn) -> dict:
    return {"text": item.text}
'''
    mod_path = tmp_path / "future_annotations_fixture.py"
    mod_path.write_text(src)
    spec = importlib.util.spec_from_file_location(
        "future_annotations_fixture", mod_path
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)  # must not raise

    schema = module.make.__tool__.params_schema
    assert schema["$defs"]["TodoIn"]["properties"]["text"]["type"] == "string"
