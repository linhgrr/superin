"""Fixtures for the shopping plugin's own tests.

Shopping is free (app.toml), so a user installs it with no entitlement. Nothing here reads a
clock or a zone: the list has no dates.
"""

import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager

_USER = "dev-shopping"


@pytest.fixture
def shopping_user() -> str:
    return _USER


@pytest.fixture
async def shopping_client(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers(user_id=_USER)) as c:
            assert (await c.post("/v1/store/apps/shopping/install")).status_code == 204
            yield c


@pytest.fixture
def installed_user(shopping_client):
    """A second user with Shopping installed: someone who can reach the routes and still must see nothing."""

    async def make(user_id: str) -> dict:
        headers = auth_headers(user_id=user_id)
        assert (await shopping_client.post("/v1/store/apps/shopping/install", headers=headers)).status_code == 204
        return headers

    return make
