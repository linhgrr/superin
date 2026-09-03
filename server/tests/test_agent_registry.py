import re

from server.agent.registry import build_toolset, wire_name
from server.sdk import AppContext, tool


@tool("todo.add", "add a task")
async def todo_add(ctx: AppContext, title: str) -> dict:
    return {"title": title, "user": ctx.user_id}


@tool("expense.log", "log an expense")
async def expense_log(ctx: AppContext, amount: int, note: str = "") -> dict:
    return {"amount": amount, "note": note}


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
    _, by_wire = build_toolset([todo_add.__tool__], AppContext(user_id="u1"), 8_000)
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
    _, by_wire = build_toolset([todo_add.__tool__], AppContext(user_id="u1"), 8_000)
    from server.agent.dispatch import dispatch

    result = await dispatch(by_wire[wire_name("todo.add")], AppContext(user_id="u1"), {"title": "x"})
    assert result.payload["user"] == "u1"
