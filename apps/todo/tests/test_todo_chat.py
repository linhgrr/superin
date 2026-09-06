"""Todo's tools, exercised through the whole chain in a single request.

Store install -> tool visibility -> agent dispatch -> this plugin's own write ->
this plugin's own REST read. The platform's chat tests all run against
`server/tests/fixtures/apps` so they never depend on a shipping plugin; this one is
the mirror image, and belongs to the plugin: it is todo asserting that its own
`@tool` declarations really reach the model and really write to its own collection,
with no wiring beyond the `@tool` decorator.

It costs nothing: the model is a FunctionModel, so no provider is contacted.

Deliberately NOT here: the negative case. `test_only_installed_apps_tools_are_offered`
in test_chat_api.py already proves an uninstalled app's tools never reach the toolset,
and it asserts on `info.function_tools` directly. Re-testing it through this endpoint
would only be able to observe the generic `llm_unavailable` the stream reports for any
model-side failure, which is the same code an unconfigured model produces -- an
assertion that cannot tell the two apart is worse than no assertion.
"""

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models.function import FunctionModel

from server.agent.registry import wire_name
from server.main import create_app
from server.tests.conftest import auth_headers, make_settings, sse_events


@pytest.fixture
async def chat_client(clean_db):
    """This plugin loaded for real, installed, and a model scripted to call its tool.

    Yields `(client, offered)` where `offered` collects the tool names the agent put in
    front of the model on each round -- see the test for why that matters.
    """
    offered: list[list[str]] = []

    async def add_then_answer(messages, info):
        offered.append([t.name for t in info.function_tools])
        # Branch on whether a tool result is already in the history rather than counting
        # calls: the round the agent is on is a fact about the message list, and a
        # counter would keep calling the tool if the loop ever retried a round.
        answered = any(
            isinstance(part, ToolReturnPart)
            for message in messages
            for part in getattr(message, "parts", [])
        )
        if answered:
            return ModelResponse(parts=[TextPart("Đã thêm việc.")])
        return ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})])

    app = create_app(settings=make_settings())
    # Set after create_app, like the other chat tests: production resolves the model
    # eagerly in create_app (R-T7b) and there is no test-only attribute the endpoint
    # branches on.
    app.state.model = FunctionModel(add_then_answer)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-e2e"),
        ) as c:
            await c.post("/v1/store/apps/todo/install")
            yield c, offered


async def test_a_chat_turn_creates_a_real_task_through_the_plugin(chat_client):
    client, offered = chat_client
    resp = await client.post("/v1/chat", json={"message": "thêm việc mua sữa"})
    assert resp.status_code == 200

    events = sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"

    # The shipping plugin's tool really reached the model, under its wire name. Asserted
    # on the offered list rather than inferred from the turn succeeding: if the toolset
    # were empty the stream would fail with `llm_unavailable`, which is also what an
    # unconfigured model reports, so success alone would not tell us which happened.
    assert offered and wire_name("todo.add") in offered[0]

    # The card comes from the `display` key the tool sets on its result, which the
    # platform strips before the model sees it -- so this asserts the convention, not
    # merely that some card arrived.
    cards = [e["card"] for e in events if e["type"] == "card"]
    assert len(cards) == 1
    assert cards[0]["app_id"] == "todo"
    assert cards[0]["title"] == "Mua sữa"

    # The point of the whole test: the task is really in the plugin's own collection,
    # readable through the plugin's own endpoint, not just reported in the tool result.
    listed = (await client.get("/v1/apps/todo/tasks")).json()
    assert [t["title"] for t in listed["items"]] == ["Mua sữa"]

    # And the card points at that row rather than at Todo's list. `taskId` is
    # Todo's own key; the platform carries it without reading it, and
    # TodoAppEntry is what turns it back into a highlighted task.
    assert cards[0]["params"] == {"taskId": listed["items"][0]["id"]}
