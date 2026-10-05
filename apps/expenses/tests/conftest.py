"""Fixtures for the expenses plugin's own tests.

Same shape as apps/notes/tests/conftest.py, and for the same reason: Expenses is premium
(app.toml), so a user is granted the entitlement before installing. It is written straight
into the Entitlement collection, because how a purchase becomes an entitlement is
server/tests/test_billing.py's subject, not this plugin's.
"""

from datetime import timedelta

import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.models import Entitlement
from server.sdk import utc_now
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager

_USER = "dev-expenses"


async def _grant_premium(user_id: str) -> None:
    await Entitlement(user_id=user_id, premium_until=utc_now() + timedelta(days=30)).insert()


@pytest.fixture
def expenses_user() -> str:
    return _USER


@pytest.fixture
async def expenses_client(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers(user_id=_USER)) as c:
            await _grant_premium(_USER)
            assert (await c.post("/v1/store/apps/expenses/install")).status_code == 204
            yield c


@pytest.fixture
def entitled_user(expenses_client):
    """A second entitled user with Expenses installed: someone who can reach the routes and still must see nothing."""

    async def make(user_id: str) -> dict:
        headers = auth_headers(user_id=user_id)
        await _grant_premium(user_id)
        assert (await expenses_client.post("/v1/store/apps/expenses/install", headers=headers)).status_code == 204
        return headers

    return make
