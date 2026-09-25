import json
from dataclasses import FrozenInstanceError

import pytest
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models.function import FunctionModel

from server.agent.dispatch import dispatch
from server.agent.registry import wire_name
from server.main import create_app
from server.models import UserApp
from server.sdk import AppContext
from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings
from server.tests.lifespan import LifespanManager


async def test_a_plugin_route_sees_its_own_app_id(demo_client):
    await demo_client.post("/v1/store/apps/demo/install")

    response = await demo_client.get("/v1/apps/demo/whoami")

    assert response.status_code == 200
    assert response.json() == {"app_id": "demo"}


def test_a_plugin_cannot_rebind_its_context():
    # Reassigning app_id would schedule as another app; reassigning user_id would read
    # another user's rows through ctx.repo. Only the platform binds these.
    ctx = AppContext(user_id="u1", app_id="demo")
    for field in ("user_id", "app_id", "timezone"):
        with pytest.raises(FrozenInstanceError):
            setattr(ctx, field, "other")


async def test_dispatch_binds_the_tools_app_and_keeps_the_timezone(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    tool_def = next(t for t in app.state.registry.all_tools() if t.name == "demo.whoami")

    result = await dispatch(tool_def, AppContext(user_id="u1", timezone="Asia/Tokyo"), {})

    assert result.ok is True
    assert result.payload == {"app_id": "demo", "timezone": "Asia/Tokyo"}


async def test_a_chat_turn_hands_the_request_timezone_to_its_tools(clean_db):
    seen: dict = {}

    def respond(messages, info):
        for message in messages:
            for part in message.parts:
                if isinstance(part, ToolReturnPart):
                    seen["result"] = part.content
                    return ModelResponse(parts=[TextPart("done")])
        return ModelResponse(parts=[ToolCallPart(wire_name("demo.whoami"), {})])

    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        app.state.model = FunctionModel(respond)
        await UserApp(user_id="tz1", app_id="demo").insert()
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers("tz1")) as client:
            response = await client.post("/v1/chat", json={"message": "hi", "timezone": "Asia/Tokyo"})

    assert response.status_code == 200
    assert json.loads(seen["result"]) == {"app_id": "demo", "timezone": "Asia/Tokyo"}
