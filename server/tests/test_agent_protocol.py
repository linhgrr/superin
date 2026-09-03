import json

from server.agent.protocol import ChatCard, ChatEvent, ChatRequest


def test_a_text_event_carries_only_text():
    event = ChatEvent.text_delta("xin ")
    assert event.type == "text"
    assert event.text == "xin "
    # exclude_none keeps the stream small: this is sent once per token.
    assert json.loads(event.to_sse_data()) == {"type": "text", "text": "xin "}


def test_a_card_event_names_an_app_not_a_url():
    # The client owns route strings (AppRegistry.routeOf); a URL here would
    # have been silently invalidated by 2b's route change.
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
    for event in (
        ChatEvent.text_delta("a"),
        ChatEvent.tool_started("todo.add"),
        ChatEvent.tool_finished("todo.add", ok=True),
        ChatEvent.card_event(ChatCard(app_id="todo", title="t")),
        ChatEvent.done(message_id="m", conversation_id="c"),
        ChatEvent.error("internal_error"),
    ):
        payload = json.loads(event.to_sse_data())
        assert all(not isinstance(v, dict) for k, v in payload.items() if k != "card")


def test_a_chat_request_without_a_conversation_id_starts_a_new_one():
    assert ChatRequest(message="hi").conversation_id is None


def test_an_empty_message_is_rejected():
    import pytest
    from pydantic import ValidationError

    with pytest.raises(ValidationError):
        ChatRequest(message="   ")
