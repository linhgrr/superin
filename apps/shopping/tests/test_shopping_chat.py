"""Shopping's add tool, exercised through the whole chain in a single request.

Store install -> tool visibility -> agent dispatch -> this plugin's own write -> this plugin's
own REST read. Mirrors apps/habits/tests/test_habits_chat.py: the model is a FunctionModel, so
no provider is contacted. It also pins what the model is offered for the first tool whose
parameter is a list of objects: the item schema under $defs.
"""

import pytest
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models.function import FunctionModel

from server.agent.registry import wire_name
from server.main import create_app
from server.tests.conftest import auth_headers, make_settings, sse_events
from server.tests.lifespan import LifespanManager

MESSAGE = "Add eggs, milk and bread"
ITEMS = [
    {"name": "eggs", "aisle": "dairy_eggs"},
    {"name": "milk", "aisle": "dairy_eggs"},
    {"name": "bread", "aisle": "bakery"},
]


@pytest.fixture
async def chat_client(clean_db):
    """This plugin loaded for real and installed, with a model scripted to add three items.

    Yields `(client, offered)`; `offered` collects the tool definitions put in front of the model per round.
    """
    offered: list[list] = []

    async def add_then_answer(messages, info):
        offered.append(list(info.function_tools))
        answered = any(
            isinstance(part, ToolReturnPart) for message in messages for part in getattr(message, "parts", [])
        )
        if answered:
            return ModelResponse(parts=[TextPart("Added.")])
        return ModelResponse(parts=[ToolCallPart(wire_name("shopping.add"), {"items": ITEMS})])

    app = create_app(settings=make_settings())
    app.state.model = FunctionModel(add_then_answer)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-shopping-e2e"),
        ) as c:
            assert (await c.post("/v1/store/apps/shopping/install")).status_code == 204
            yield c, offered


async def test_a_chat_turn_adds_three_items_through_the_plugin(chat_client):
    client, offered = chat_client
    resp = await client.post("/v1/chat", json={"message": MESSAGE, "timezone": "Asia/Ho_Chi_Minh"})
    assert resp.status_code == 200

    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"
    add = next(t for t in offered[0] if t.name == wire_name("shopping.add"))
    assert add.parameters_json_schema["properties"]["items"]["items"] == {"$ref": "#/$defs/ShoppingItemIn"}
    assert "ShoppingItemIn" in add.parameters_json_schema["$defs"]

    cards = [e["card"] for e in events if e["type"] == "card"]
    assert len(cards) == 1
    card = cards[0]
    assert card["app_id"] == "shopping" and card["title"] == "eggs, milk, bread" and card["id"] is not None

    listed = (await client.get("/v1/apps/shopping/items")).json()["items"]
    assert [(i["name"], i["aisle"], i["checked"]) for i in listed] == [
        ("eggs", "dairy_eggs", False),
        ("milk", "dairy_eggs", False),
        ("bread", "bakery", False),
    ]
    rows = {f"i{n}": f"{i['id']}:{i['name']}" for n, i in enumerate(listed)}
    assert card["params"] == {"event": "added", "count": "3"} | rows
