"""Journal's tools, exercised through the whole chain in a single request.

Store install -> tool visibility -> agent dispatch -> this plugin's own write -> this plugin's own
REST read. Mirrors apps/expenses/tests/test_expenses_chat.py: the model is a FunctionModel, so no
provider is contacted, and journal is premium so the entitlement filter applies to its tools.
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

CHAT_USER = "dev-journal-e2e"
ENTRIES = "/v1/apps/journal/entries"
SAID = "Great day — finished the project and went for a run"


@pytest.fixture
async def chat_client(clean_db):
    """This plugin loaded for real, installed, entitled, and a model scripted to call its tool.

    Yields `(client, offered)`; `offered` collects the tool names put in front of the model per round.
    """
    offered: list[list[str]] = []

    async def write_then_answer(messages, info):
        names = [t.name for t in info.function_tools]
        offered.append(names)
        answered = any(
            isinstance(part, ToolReturnPart) for message in messages for part in getattr(message, "parts", [])
        )
        # Absent tool (lapsed test): just answer rather than asking for a tool nobody offered.
        if answered or wire_name("journal.write") not in names:
            return ModelResponse(parts=[TextPart("Saved.")])
        # A model that words it its own way: it saves its own English text for a Vietnamese message.
        text = "I was very tired today." if "mệt" in str(messages) else SAID
        args = {"text": text, "mood": "great", "day": "2026-10-05"}
        return ModelResponse(parts=[ToolCallPart(wire_name("journal.write"), args)])

    app = create_app(settings=make_settings())
    app.state.model = FunctionModel(write_then_answer)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id=CHAT_USER),
        ) as c:
            await Entitlement(user_id=CHAT_USER, premium_until=utc_now() + timedelta(days=30)).insert()
            assert (await c.post("/v1/store/apps/journal/install")).status_code == 204
            yield c, offered


async def test_a_chat_turn_saves_the_users_words_through_the_plugin(chat_client):
    client, offered = chat_client
    resp = await client.post("/v1/chat", json={"message": SAID})
    assert resp.status_code == 200

    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"
    assert offered and wire_name("journal.write") in offered[0]

    cards = [e["card"] for e in events if e["type"] == "card"]
    assert len(cards) == 1
    assert cards[0]["app_id"] == "journal"
    assert cards[0]["params"]["event"] == "saved"
    assert cards[0]["id"] is not None

    listed = (await client.get(ENTRIES, params={"month": "2026-10"})).json()
    assert [e["text"] for e in listed["items"]] == [SAID]


async def test_a_lapsed_subscription_takes_the_journal_tools_away(chat_client):
    client, offered = chat_client
    await Entitlement.find(Entitlement.user_id == CHAT_USER).delete()

    resp = await client.post("/v1/chat", json={"message": SAID})
    assert resp.status_code == 200
    assert [e["type"] for e in sse_events(resp.text)][-1] == "done"

    assert offered
    assert all(not any(name.startswith("journal__") for name in names) for names in offered)


async def test_the_models_text_reaches_the_journal_as_written(chat_client):
    # Contract v2 §3.4: no check reads the user's message, so the scripted model's own wording is saved.
    client, _ = chat_client
    resp = await client.post("/v1/chat", json={"message": "nhật ký: hôm nay mệt quá"})
    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"
    assert [e["card"]["params"]["event"] for e in events if e["type"] == "card"] == ["saved"]
    listed = (await client.get(ENTRIES, params={"month": "2026-10"})).json()
    assert [e["text"] for e in listed["items"]] == ["I was very tired today."]
