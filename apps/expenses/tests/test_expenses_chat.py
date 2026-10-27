"""Expenses' tools, exercised through the whole chain in a single request.

Store install -> tool visibility -> agent dispatch -> this plugin's own write ->
this plugin's own REST read. Mirrors apps/notes/tests/test_notes_chat.py: the model
is a FunctionModel, so no provider is contacted, and expenses is premium so the
entitlement filter applies to its tools.
"""

from datetime import timedelta

import pytest
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models.function import FunctionModel

from server.agent.registry import wire_name
from server.main import create_app
from server.models import Entitlement
from server.sdk import utc_now
from server.tests.conftest import auth_headers, make_settings, sse_events
from server.tests.lifespan import LifespanManager

CHAT_USER = "dev-expenses-e2e"
EXPENSES = "/v1/apps/expenses/expenses"
ARGS = {
    "amount": "14.00",
    "currency": "USD",
    "title": "Lunch",
    "category": "food",
    "spent_on": "2026-10-05",
}


@pytest.fixture
async def chat_client(clean_db):
    """This plugin loaded for real, installed, entitled, and a model scripted to call its tool.

    Yields `(client, offered)`; `offered` collects the tool names put in front of the model per round.
    """
    offered: list[list[str]] = []

    async def log_then_answer(messages, info):
        names = [t.name for t in info.function_tools]
        offered.append(names)
        answered = any(
            isinstance(part, ToolReturnPart) for message in messages for part in getattr(message, "parts", [])
        )
        # Absent tool (lapsed test): just answer rather than asking for a tool nobody offered.
        if answered or wire_name("expenses.log") not in names:
            return ModelResponse(parts=[TextPart("Logged.")])
        # A model that names no currency for "50k": currency is required, so the call is refused and writes nothing.
        unnamed = {k: v for k, v in ARGS.items() if k != "currency"} | {"amount": "50"}
        args = unnamed if "50k" in str(messages) else ARGS
        return ModelResponse(parts=[ToolCallPart(wire_name("expenses.log"), args)])

    app = create_app(settings=make_settings())
    app.state.model = FunctionModel(log_then_answer)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id=CHAT_USER),
        ) as c:
            await Entitlement(user_id=CHAT_USER, premium_until=utc_now() + timedelta(days=30)).insert()
            assert (await c.post("/v1/store/apps/expenses/install")).status_code == 204
            yield c, offered


async def test_a_chat_turn_logs_a_real_expense_through_the_plugin(chat_client):
    client, offered = chat_client
    resp = await client.post("/v1/chat", json={"message": "lunch 14 usd"})
    assert resp.status_code == 200

    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"
    assert offered and wire_name("expenses.log") in offered[0]

    cards = [e["card"] for e in events if e["type"] == "card"]
    assert len(cards) == 1
    assert cards[0]["app_id"] == "expenses"
    assert cards[0]["params"]["event"] == "logged"
    assert cards[0]["id"] is not None

    listed = (await client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [e["title"] for e in listed["items"]] == ["Lunch"]


async def test_a_lapsed_subscription_takes_the_expenses_tools_away(chat_client):
    client, offered = chat_client
    await Entitlement.find(Entitlement.user_id == CHAT_USER).delete()

    resp = await client.post("/v1/chat", json={"message": "lunch 14 usd"})
    assert resp.status_code == 200
    assert [e["type"] for e in sse_events(resp.text)][-1] == "done"

    assert offered
    assert all(not any(name.startswith("expenses__") for name in names) for names in offered)


async def test_a_call_without_a_currency_never_reaches_the_ledger(chat_client):
    client, _ = chat_client
    resp = await client.post("/v1/chat", json={"message": "ăn trưa 50k"})
    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"
    assert not [e for e in events if e["type"] == "card"]
    assert (await client.get(EXPENSES, params={"month": "2026-10"})).json()["items"] == []
