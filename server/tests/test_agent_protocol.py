import json

import pytest
from pydantic import ValidationError

from server.agent.models import ChatAsk, Message, ToolCallRecord
from server.agent.protocol import ChatCard, ChatEvent, ChatRequest, to_message_out


def test_a_text_event_carries_only_text():
    event = ChatEvent.text_delta("xin ")
    assert event.type == "text"
    assert event.text == "xin "
    # exclude_none keeps the stream small: this is sent once per token.
    assert json.loads(event.to_sse_data()) == {"type": "text", "text": "xin "}


def test_a_card_event_names_an_app_not_a_url():
    # The client owns route strings (AppRegistry.routeOf); a URL here would be
    # silently invalidated the next time those strings change.
    event = ChatEvent.card_event(ChatCard(app_id="todo", title="Mua sữa"))
    payload = json.loads(event.to_sse_data())
    assert payload["card"]["app_id"] == "todo"
    assert "url" not in payload["card"]
    assert "route" not in payload["card"]


def test_an_error_event_carries_a_code_not_prose():
    event = ChatEvent.error("quota_exceeded")
    assert json.loads(event.to_sse_data()) == {
        "type": "error",
        "error_code": "quota_exceeded",
    }


def test_a_done_event_names_the_persisted_message():
    # The client needs this to reconcile its optimistic local message with
    # the stored one.
    event = ChatEvent.done(message_id="abc", conversation_id="conv1")
    payload = json.loads(event.to_sse_data())
    assert payload["message_id"] == "abc"
    assert payload["conversation_id"] == "conv1"


def test_every_event_type_is_constructible_and_flat():
    # Guards the codegen constraint: if a variant ever becomes a nested
    # union, the generated Kotlin stops being one data class.
    ask = ChatAsk(question="Q?", options=[{"label": "A", "value": "a"}, {"label": "B", "value": "b"}])
    for event in (
        ChatEvent.text_delta("a"),
        ChatEvent.tool_started("todo.add"),
        ChatEvent.tool_finished("todo.add", ok=True),
        ChatEvent.card_event(ChatCard(app_id="todo", title="t")),
        ChatEvent.app_suggestion("notes"),
        ChatEvent.ask_event(ask),
        ChatEvent.done(message_id="m", conversation_id="c"),
        ChatEvent.error("internal_error"),
    ):
        payload = json.loads(event.to_sse_data())
        assert all(not isinstance(v, dict) for k, v in payload.items() if k not in ("card", "ask"))


def test_a_chat_request_without_a_conversation_id_starts_a_new_one():
    assert ChatRequest(message="hi").conversation_id is None


def test_a_known_timezone_is_kept():
    assert ChatRequest(message="hi", timezone="Asia/Ho_Chi_Minh").timezone == "Asia/Ho_Chi_Minh"


@pytest.mark.parametrize("value", ["Mars/Olympus", "../UTC"])
def test_an_unknown_or_unsafe_timezone_falls_back_instead_of_rejecting_the_turn(value):
    assert ChatRequest(message="hi", timezone=value).timezone is None


@pytest.mark.parametrize("value", ["12h", "24h"])
def test_a_known_clock_is_kept(value):
    assert ChatRequest(message="hi", clock=value).clock == value


def test_an_unknown_clock_falls_back_instead_of_rejecting_the_turn():
    assert ChatRequest(message="hi", clock="13h").clock is None


def test_an_empty_message_is_rejected():
    with pytest.raises(ValidationError):
        ChatRequest(message="   ")


@pytest.mark.parametrize(
    ("params", "why"),
    [
        pytest.param({"body": "x" * 201}, "one oversized value", id="value-too-long"),
        pytest.param({f"k{i}": "v" for i in range(13)}, "too many keys", id="too-many-keys"),
    ],
)
def test_an_unbounded_card_param_is_rejected(params, why):
    """`params` is bounded because of where it ends up, not for tidiness.

    The client Base64-encodes this map into a navigation route; that route lives in
    the NavController back stack, which Android writes to saved instance state
    through a Binder transaction. A plugin passing a note *body* instead of a note
    *id* would crash the app with TransactionTooLargeException when the user
    backgrounds it -- a crash far from the tap that caused it. Rejecting the card
    here blames the plugin that produced it instead.
    """
    with pytest.raises(ValidationError):
        ChatCard(app_id="todo", title="t", params=params)


def test_a_card_param_at_the_limit_is_accepted():
    # The bound has to leave room for a real id: a Mongo ObjectId is 24 chars, and
    # a compound key a plugin invents is still nowhere near 200.
    card = ChatCard(app_id="todo", title="t", params={"taskId": "x" * 200})
    assert len(card.params["taskId"]) == 200


def test_twelve_card_params_are_accepted():
    # The expense card carries ten keys plus its period's periodFrom/periodTo.
    card = ChatCard(app_id="expenses", title="t", params={f"k{i}": "v" for i in range(12)})
    assert len(card.params) == 12


def test_message_out_carries_the_turns_cards_and_steps():
    message = Message(
        user_id="u1",
        conversation_id="c1",
        role="assistant",
        content="Đã thêm",
        tool_calls=[ToolCallRecord(tool="todo.add", args={"title": "x"}, ok=True, result_summary="{}")],
        cards=[ChatCard(app_id="todo", title="Mua sữa", params={"taskId": "t1"})],
    )

    out = to_message_out(message)

    assert [(c.tool, c.ok) for c in out.tool_calls] == [("todo.add", True)]
    assert out.cards[0].title == "Mua sữa"
    assert out.cards[0].params == {"taskId": "t1"}


def test_message_out_carries_the_apps_the_turn_suggested():
    message = Message(user_id="u1", conversation_id="c1", role="assistant", suggested_apps=["notes"])

    assert to_message_out(message).suggested_apps == ["notes"]


def test_an_install_event_carries_its_app():
    assert json.loads(ChatEvent.app_installed("habits").to_sse_data()) == {"type": "app_installed", "app_id": "habits"}


def test_a_stored_install_reaches_the_client():
    message = Message(user_id="u1", conversation_id="c1", role="assistant", installed_apps=["habits"])
    assert to_message_out(message).installed_apps == ["habits"]


def test_an_ask_takes_two_to_six_options_of_bounded_size():
    option = {"label": "VND", "value": "VND"}
    for options in (
        [option],
        [option] * 7,
        [{"label": "x" * 41, "value": "v"}, option],
        [{"label": "a", "value": "v" * 129}, option],
    ):
        with pytest.raises(ValidationError):
            ChatAsk(question="Q?", options=options)
    with pytest.raises(ValidationError):
        ChatAsk(question="x" * 301, options=[option, option])
    stripped = ChatAsk(question=" Q? ", options=[option, {"label": " USD ", "value": "USD"}])
    assert (stripped.question, stripped.options[1].label, stripped.multi) == ("Q?", "USD", False)


@pytest.mark.parametrize("values", [[], ["v"] * 7, ["x" * 129]])
def test_an_answer_takes_one_to_six_bounded_values(values):
    with pytest.raises(ValidationError):
        ChatRequest(message="USD", answer={"to": "m1", "values": values})


def test_message_out_carries_the_ask_and_the_answer():
    ask = ChatAsk(question="Q?", options=[{"label": "A", "value": "a"}, {"label": "B", "value": "b"}])
    asked = Message(user_id="u", conversation_id="c", role="assistant", content="Q?", ask=ask)
    tapped = Message(user_id="u", conversation_id="c", role="user", content="A", answer={"to": "m1", "values": ["a"]})
    assert to_message_out(asked).ask == ask and to_message_out(asked).answer is None
    assert to_message_out(tapped).answer.values == ["a"] and to_message_out(tapped).ask is None
