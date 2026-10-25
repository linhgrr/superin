import json
from datetime import UTC, datetime

from pydantic import BaseModel

import server.agent.dispatch as dispatch_module
from server.agent.dispatch import dispatch
from server.sdk import AppContext, UtcMillis, tool


@tool("t.echo", "echo a bounded string")
async def echo(ctx: AppContext, text: str, times: int = 1) -> dict:
    return {"text": text * times}


@tool("t.card", "return a display card")
async def with_card(ctx: AppContext) -> dict:
    return {"value": 1, "display": {"app_id": "todo", "title": "Card title"}}


@tool("t.boom", "always fails")
async def boom(ctx: AppContext) -> dict:
    raise LookupError("no such thing")


@tool("t.big", "returns a lot")
async def big(ctx: AppContext) -> list[dict]:
    return [{"i": i, "pad": "x" * 200} for i in range(500)]


CTX = AppContext(user_id="u1")


async def test_valid_arguments_reach_the_tool():
    result = await dispatch(echo.__tool__, CTX, {"text": "ab", "times": 2})
    assert result.ok
    assert result.payload == {"text": "abab"}


async def test_a_missing_required_argument_is_refused_before_the_tool_runs():
    result = await dispatch(echo.__tool__, CTX, {})
    assert not result.ok
    assert result.error_code == "tool_invalid_arguments"
    # The tool must not have been entered at all.
    assert result.payload is None


async def test_a_wrong_typed_argument_is_coerced_or_refused_not_passed_through():
    # The concrete hole: nothing checked the LLM's arguments against the
    # schema the tool advertised.
    result = await dispatch(echo.__tool__, CTX, {"text": "a", "times": "not-an-int"})
    assert not result.ok
    assert result.error_code == "tool_invalid_arguments"


async def test_an_unexpected_argument_does_not_reach_the_tool():
    result = await dispatch(echo.__tool__, CTX, {"text": "a", "nonsense": True})
    # Either refused or dropped — but never forwarded as a kwarg, which
    # would be a TypeError surfacing as an opaque 500.
    if result.ok:
        assert result.payload == {"text": "a"}
    else:
        assert result.error_code == "tool_invalid_arguments"


async def test_a_display_key_becomes_a_card_and_leaves_the_payload():
    result = await dispatch(with_card.__tool__, CTX, {})
    assert result.card is not None
    assert result.card.title == "Card title"
    # The model must not see the card: it is UI, not information.
    assert result.payload == {"value": 1}


@tool("t.card_with_id", "return a display card that names its own id")
async def card_with_id(ctx: AppContext) -> dict:
    return {"display": {"app_id": "todo", "title": "Card title", "id": "chosen"}}


async def test_each_card_gets_its_own_id_from_the_platform():
    first = await dispatch(with_card.__tool__, CTX, {})
    second = await dispatch(with_card.__tool__, CTX, {})
    assert first.card is not None and second.card is not None
    assert first.card.id and second.card.id
    assert first.card.id != second.card.id
    # The platform owns it: a tool cannot pick an id that collides with another card's.
    picked = await dispatch(card_with_id.__tool__, CTX, {})
    assert picked.card is not None and picked.card.id != "chosen"


async def test_a_tool_exception_is_a_structured_failure_not_a_crash():
    # A tool raising must not kill the chat turn; the model
    # gets a structured error and decides what to do.
    result = await dispatch(boom.__tool__, CTX, {})
    assert not result.ok
    assert result.error_code == "tool_failed"
    assert "no such thing" not in str(result.payload or "")


async def test_an_oversized_result_is_capped():
    result = await dispatch(big.__tool__, CTX, {}, max_result_chars=2_000)
    assert result.ok
    assert result.truncated
    assert len(result.serialized) <= 2_000 + 200  # cap plus the notice


async def test_a_result_within_the_cap_is_not_marked_truncated():
    result = await dispatch(echo.__tool__, CTX, {"text": "a"}, max_result_chars=2_000)
    assert not result.truncated


@tool("t.when", "echo a datetime back")
async def when(ctx: AppContext, at: UtcMillis) -> dict:
    return {"at": at}


async def test_a_naive_datetime_argument_is_read_in_the_users_timezone():
    # The model writes the user's wall time (its prompt shows that clock); read as UTC it
    # landed a Todo deadline 7h late for a +07 user.
    ctx = AppContext(user_id="u1", timezone="Asia/Bangkok")
    result = await dispatch(when.__tool__, ctx, {"at": "2026-09-25T11:32:00"})
    assert result.ok
    assert result.payload == {"at": datetime(2026, 9, 25, 4, 32, tzinfo=UTC)}


class _Line(BaseModel):
    name: str
    qty: int = 1


@tool("t.lines", "take a list of objects")
async def lines(ctx: AppContext, items: list[_Line]) -> dict:
    # Attribute access: this fails on a dict, which is what model_dump() used to hand over.
    return {"names": [i.name for i in items], "qty": [i.qty for i in items]}


async def test_a_list_of_objects_reaches_the_tool_as_its_models():
    # shopping.add is the first tool shaped like this: its schema carries the item under $defs.
    assert lines.__tool__.params_schema["properties"]["items"]["items"] == {"$ref": "#/$defs/_Line"}
    result = await dispatch(lines.__tool__, CTX, {"items": [{"name": "eggs"}, {"name": "milk", "qty": 2}]})
    assert result.ok, result.serialized
    assert result.payload == {"names": ["eggs", "milk"], "qty": [1, 2]}


async def test_a_bad_object_in_the_list_is_refused_with_its_path():
    result = await dispatch(lines.__tool__, CTX, {"items": [{"name": "eggs"}, {"qty": 2}]})
    assert not result.ok and result.error_code == "tool_invalid_arguments"
    # The path is what the model reads to fix its call: the second item's name.
    assert json.loads(result.serialized) == {"error": "invalid_arguments", "fields": ["items.1.name"]}


@tool("t.miss", "answer a miss, with a card the tool should not have added")
async def miss(ctx: AppContext) -> dict:
    return {
        "error": "not_found",
        "entity": "task",
        "candidates": [{"id": "a" * 24, "name": "Mua sữa"}],
        "hint": "Pick one.",
        "display": {"app_id": "todo", "title": "never shown"},
    }


async def test_a_returned_error_is_a_failure_the_model_still_reads_whole():
    # Contract v2 §1.2: Activity and the trace see a failure; the model sees everything but the card.
    result = await dispatch(miss.__tool__, CTX, {})
    assert result.ok is False and result.error_code == "not_found"
    assert result.payload == {
        "error": "not_found",
        "entity": "task",
        "candidates": [{"id": "a" * 24, "name": "Mua sữa"}],
        "hint": "Pick one.",
    }
    assert json.loads(result.serialized) == result.payload


async def test_a_failed_result_carries_no_card_and_says_so_in_the_log(monkeypatch):
    seen: list[str] = []

    class Spy:
        def warning(self, event: str, **_: object) -> None:
            seen.append(event)

    monkeypatch.setattr(dispatch_module, "logger", Spy())
    result = await dispatch(miss.__tool__, CTX, {})
    assert result.card is None and "display" not in result.serialized
    assert seen == ["tool_bad_display"]
