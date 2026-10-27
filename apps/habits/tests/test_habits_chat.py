"""Habits' check-in tool, exercised through the whole chain in a single request.

Store install -> tool visibility -> agent dispatch -> this plugin's own write -> this plugin's
own REST read. Mirrors apps/todo/tests/test_todo_chat.py: the model is a FunctionModel, so no
provider is contacted. Habits is free, so there is no entitlement to grant. The request carries
a zone, because a check-in needs the user's local today.
"""

import json
from datetime import datetime
from zoneinfo import ZoneInfo

import pytest
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models.function import FunctionModel

from server.agent.registry import wire_name
from server.main import create_app
from server.tests.conftest import auth_headers, make_settings, sse_events
from server.tests.lifespan import LifespanManager

ZONE = "Asia/Ho_Chi_Minh"
NAME = "Drink 8 glasses of water"


@pytest.fixture
async def chat_client(clean_db):
    """This plugin loaded for real and installed, with a model scripted to create a habit, then check it in.

    Yields `(client, offered)`; `offered` collects the tool names put in front of the model per round.
    """
    offered: list[list[str]] = []

    async def check_in_then_answer(messages, info):
        offered.append([t.name for t in info.function_tools])
        returns = [
            part for message in messages for part in getattr(message, "parts", []) if isinstance(part, ToolReturnPart)
        ]
        if not returns:
            # check_in takes an id only (tool contract v2 §3.1): a new habit is created first.
            return ModelResponse(parts=[ToolCallPart(wire_name("habits.create"), {"name": NAME})])
        if len(returns) == 1:
            habit_id = json.loads(returns[0].content)["id"]
            return ModelResponse(parts=[ToolCallPart(wire_name("habits.check_in"), {"habit_id": habit_id})])
        return ModelResponse(parts=[TextPart("Logged.")])

    app = create_app(settings=make_settings())
    app.state.model = FunctionModel(check_in_then_answer)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-habits-e2e"),
        ) as c:
            assert (await c.post("/v1/store/apps/habits/install")).status_code == 204
            yield c, offered


async def test_a_chat_turn_checks_in_a_real_habit_through_the_plugin(chat_client):
    client, offered = chat_client
    resp = await client.post("/v1/chat", json={"message": "Drank 8 glasses of water", "timezone": ZONE})
    assert resp.status_code == 200

    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"
    assert offered and wire_name("habits.check_in") in offered[0]

    cards = [e["card"] for e in events if e["type"] == "card"]
    assert [c["params"]["event"] for c in cards] == ["created", "checked_in"]
    card = cards[1]
    assert card["app_id"] == "habits" and card["title"] == NAME and card["id"] is not None
    today = datetime.now(ZoneInfo(ZONE)).date().isoformat()
    assert card["params"] | {"habitId": "-"} == {
        "habitId": "-",
        "day": today,
        "streak": "1",
        "week": "0000001",
        "week_paused": "0000000",
        "event": "checked_in",
    }

    listed = (await client.get("/v1/apps/habits/habits", params={"today": today})).json()
    assert [(h["id"], h["streak"], h["checked_today"]) for h in listed] == [(card["params"]["habitId"], 1, True)]
