import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager


@pytest.fixture
async def reminders_app(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app):
        yield app


@pytest.fixture
async def reminders_client(reminders_app):
    transport = ASGITransport(app=reminders_app)
    async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers("r1")) as client:
        await client.post("/v1/store/apps/reminders/install")
        yield client
