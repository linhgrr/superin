import re

import pytest
from pydantic_ai import Agent
from pydantic_ai.messages import ModelMessage, ModelResponse, TextPart, ToolCallPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

from apps.todo.service.tools import todo_add, todo_list
from server.agent.registry import build_toolset, wire_name
from server.sdk import AppContext, TriggerEvent, tool


@tool("todo.add", "add a task")
async def registry_todo_add(ctx: AppContext, title: str) -> dict:
    return {"title": title, "user": ctx.user_id}


@tool("expense.log", "log an expense")
async def expense_log(ctx: AppContext, amount: int, note: str = "") -> dict:
    return {"amount": amount, "note": note}


# Finding 1 regression: a plugin tool that happens to declare a parameter
# literally named `run_ctx` used to crash before dispatch() ever ran, because
# the wrapper itself took a same-named `run_ctx` parameter and pydantic-ai
# passes its RunContext positionally — a same-named model kwarg then
# double-bound. Name chosen to match the review's own repro.
@tool("runner.start", "start a run")
async def runner_start(ctx: AppContext, run_ctx: str) -> dict:
    return {"run_ctx": run_ctx, "user": ctx.user_id}


def test_wire_names_satisfy_the_provider_pattern():
    # OpenAI requires ^[a-zA-Z0-9_-]{1,64}$ for a function name, so the dot
    # in "todo.add" cannot go on the wire. This is the concrete reason this
    # mapping exists.
    for name in ("todo.add", "expense.log"):
        assert re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", wire_name(name)), name


def test_wire_names_stay_unique_across_apps():
    assert wire_name("todo.add") != wire_name("expense.add")


def test_the_reverse_map_resolves_a_wire_name_to_its_tool():
    # A dict, not string parsing: app ids and tool names both allow
    # underscores, so splitting a wire name back apart is ambiguous.
    _, by_wire = build_toolset([registry_todo_add.__tool__], AppContext(user_id="u1"), 8_000)
    assert by_wire[wire_name("todo.add")].name == "todo.add"


def test_the_schema_handed_to_the_model_comes_from_the_params_model():
    tools, _ = build_toolset([expense_log.__tool__], AppContext(user_id="u1"), 8_000)
    schema = expense_log.__tool__.params_schema
    assert set(schema["properties"]) == {"amount", "note"}
    # ctx is the platform's, not the model's, and must never be advertised.
    assert "ctx" not in schema["properties"]
    assert len(tools) == 1


async def test_a_tool_call_receives_the_request_context_not_a_model_supplied_one():
    # The user identity comes from the request, never from the model. If the
    # model could supply it, a prompt could read another user's data.
    _, by_wire = build_toolset([registry_todo_add.__tool__], AppContext(user_id="u1"), 8_000)
    from server.agent.dispatch import dispatch

    result = await dispatch(by_wire[wire_name("todo.add")], AppContext(user_id="u1"), {"title": "x"})
    assert result.payload["user"] == "u1"


async def test_a_tool_parameter_literally_named_run_ctx_is_callable_end_to_end():
    # The wrapper must not take a parameter named `run_ctx`: a plugin tool with
    # its own `run_ctx` parameter would then double-bind against it and raise
    # a TypeError before dispatch() ever ran — a plugin doing nothing wrong,
    # breaking the "zero changes to be usable from chat" constraint. Drives a
    # real Agent + FunctionModel round trip,
    # and must complete without raising.
    tools, _ = build_toolset([runner_start.__tool__], AppContext(user_id="u1"), 8_000)

    calls = {"n": 0}

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        calls["n"] += 1
        if calls["n"] == 1:
            return ModelResponse(
                parts=[
                    ToolCallPart(
                        tool_name=wire_name("runner.start"),
                        args={"run_ctx": "nightly-job-42"},
                    )
                ]
            )
        return ModelResponse(parts=[TextPart(content="done")])

    agent = Agent(FunctionModel(respond), tools=tools)
    result = await agent.run("start it")

    assert result.output == "done"


def test_duplicate_wire_names_raise_loudly_naming_both_tools():
    # wire_name is not injective — "todo.add"
    # and "todo__add" both map to "todo__add" — so build_toolset must refuse
    # to build a toolset that would otherwise silently shadow one ToolDef in
    # `by_wire` and hand pydantic_ai two identically-named Tool objects.
    @tool("todo__add", "a differently-named tool that collides on the wire")
    async def todo_add_collision(ctx: AppContext, title: str) -> dict:
        return {"title": title}

    # re.escape: the tool name contains a dot, and an unescaped one would also
    # match a message naming some other tool like "todoXadd".
    with pytest.raises(ValueError, match=re.escape("todo.add")) as exc_info:
        build_toolset(
            [registry_todo_add.__tool__, todo_add_collision.__tool__],
            AppContext(user_id="u1"),
            8_000,
        )
    assert "todo.add" in str(exc_info.value)
    assert "todo__add" in str(exc_info.value)


def test_trigger_event_defaults_to_templated():
    assert TriggerEvent(key="k", type="t", params={}).compose is False


def test_read_tools_are_marked_read_only_and_writers_are_not():
    assert todo_list.__tool__.read_only is True
    assert todo_add.__tool__.read_only is False


def test_write_tools_run_sequentially_and_read_only_tools_in_parallel():
    tools, _ = build_toolset([todo_add.__tool__, todo_list.__tool__], AppContext(user_id="u1"), 8_000)
    by_name = {t.name: t for t in tools}
    assert by_name[wire_name(todo_add.__tool__.name)].sequential is True
    assert by_name[wire_name(todo_list.__tool__.name)].sequential is False


async def test_a_hidden_tool_is_offered_only_once_its_app_is_unlocked():
    unlocked: set[str] = set()
    tools, by_wire = build_toolset(
        [], AppContext(user_id="u1"), 8_000, hidden={"todo": [registry_todo_add.__tool__]}, unlocked=unlocked
    )
    assert wire_name("todo.add") in by_wire
    (tool,) = tools
    assert await tool.prepare_tool_def(None) is None
    unlocked.add("todo")
    assert (await tool.prepare_tool_def(None)).name == wire_name("todo.add")
