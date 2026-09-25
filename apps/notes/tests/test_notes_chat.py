"""Notes' tools, exercised through the whole chain in a single request.

Store install -> tool visibility -> agent dispatch -> this plugin's own write ->
this plugin's own REST read. The platform's chat tests all run against
`server/tests/fixtures/apps` so they never depend on a shipping plugin; this one is
the mirror image, and belongs to the plugin: it is notes asserting that its own
`@tool` declarations really reach the model and really write to its own collection,
with no wiring beyond the `@tool` decorator.

It costs nothing: the model is a FunctionModel, so no provider is contacted.

Notes carries one thing todo's version cannot: it is premium, so the entitlement
filter in `server/agent/api.py` applies to it. That filter is why the second test
here exists at all -- a lapsed subscription has to take the tools away mid-life,
not merely refuse the next install.
"""

import sys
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

CHAT_USER = "dev-notes-e2e"
NOTES = "/v1/apps/notes/notes"


@pytest.fixture
async def chat_client(clean_db):
    """This plugin loaded for real, installed, entitled, and a model scripted to
    call its tool.

    Yields `(client, offered)` where `offered` collects the tool names the agent
    put in front of the model on each round -- see the tests for why that matters.
    """
    offered: list[list[str]] = []

    async def add_then_answer(messages, info):
        names = [t.name for t in info.function_tools]
        offered.append(names)
        # Branch on whether a tool result is already in the history rather than
        # counting calls: the round the agent is on is a fact about the message
        # list, and a counter would keep calling the tool if the loop retried.
        answered = any(
            isinstance(part, ToolReturnPart) for message in messages for part in getattr(message, "parts", [])
        )
        # The second guard is for the lapsed-entitlement test, where the tool is
        # deliberately absent: asking for a tool nobody offered would turn that
        # test into an assertion about pydantic-ai's error handling. It cannot
        # make the positive test pass vacuously -- that test asserts the name is
        # in `offered` directly rather than inferring it from the turn working.
        if answered or wire_name("notes.add") not in names:
            return ModelResponse(parts=[TextPart("Đã lưu ghi chú.")])
        return ModelResponse(parts=[ToolCallPart(wire_name("notes.add"), {"title": "Mua sữa", "body": "2 hộp"})])

    app = create_app(settings=make_settings())
    # Set after create_app, like the other chat tests: production resolves the
    # model eagerly in create_app, and the endpoint has no test-only attribute
    # to branch on.
    app.state.model = FunctionModel(add_then_answer)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id=CHAT_USER),
        ) as c:
            await Entitlement(user_id=CHAT_USER, premium_until=utc_now() + timedelta(days=30)).insert()
            assert (await c.post("/v1/store/apps/notes/install")).status_code == 204
            yield c, offered


async def test_a_chat_turn_creates_a_real_note_through_the_plugin(chat_client):
    client, offered = chat_client
    resp = await client.post("/v1/chat", json={"message": "lưu ghi chú mua sữa"})
    assert resp.status_code == 200

    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"

    # The shipping plugin's tool really reached the model, under its wire name.
    # Asserted on the offered list rather than inferred from the turn
    # succeeding: if the toolset were empty the stream would fail with
    # `llm_unavailable`, which is also what an unconfigured model reports, so
    # success alone would not tell us which happened.
    assert offered and wire_name("notes.add") in offered[0]

    # The card comes from the `display` key the tool sets on its result, which
    # the platform strips before the model sees it -- so this asserts the
    # convention, not merely that some card arrived.
    cards = [e["card"] for e in events if e["type"] == "card"]
    assert len(cards) == 1
    assert cards[0]["app_id"] == "notes"
    assert cards[0]["title"] == "Mua sữa"

    # The point of the whole test: the note is really in the plugin's own
    # collection, readable through the plugin's own endpoint, not just reported
    # in the tool result.
    listed = (await client.get(NOTES)).json()
    assert [(n["title"], n["body"]) for n in listed["items"]] == [("Mua sữa", "2 hộp")]

    # And the card points at that row rather than at Notes' list. `noteId` is
    # notes' own key; the platform carries it without reading it, and
    # NotesAppEntry is what turns it back into a highlighted note.
    assert cards[0]["params"] == {"noteId": listed["items"][0]["id"]}


async def test_a_lapsed_subscription_takes_the_notes_tools_away(chat_client):
    # The premium half, and the reason it is here rather than in server/tests:
    # notes is the first shipping plugin that is premium, so it is the first one
    # whose tools the entitlement filter can remove. The install row stays --
    # what changes is only the entitlement, and the tools have to go with it on
    # the very next turn.
    client, offered = chat_client
    await Entitlement.find(Entitlement.user_id == CHAT_USER).delete()

    resp = await client.post("/v1/chat", json={"message": "lưu ghi chú mua sữa"})
    assert resp.status_code == 200
    assert [e["type"] for e in sse_events(resp.text)][-1] == "done"

    # Every round of the turn, not just the first: a filter applied once and
    # then forgotten would still leak the tool into a later round.
    assert offered
    assert all(not any(name.startswith("notes__") for name in names) for names in offered)

    # And nothing was written. Read out of the collection rather than through
    # the REST list, which this same lapse has just closed with a 403 -- the
    # assertion above is about the tool being absent, this one is about it not
    # having run by some other route.
    notes_models = sys.modules["superin_apps.notes.service.models"]
    assert await notes_models.Note.find_all().count() == 0
