"""Fixtures for the habits plugin's own tests.

Habits is free (app.toml), so a user installs it with no entitlement. The REST routes check a
client's `today` against the server's UTC date, so the clock they read is frozen at NOW and
every REST test can say `today=2026-10-05` and mean it.
"""

import sys
from datetime import UTC, datetime

import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager

_USER = "dev-habits"
# Monday 2026-10-05 at noon UTC: client dates 2026-10-04 .. 2026-10-06 are within a day of it.
NOW = datetime(2026, 10, 5, 12, 0, tzinfo=UTC)


@pytest.fixture
def habits_user() -> str:
    return _USER


@pytest.fixture
async def habits_client(clean_db, monkeypatch):
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        # The loader imported the plugin as superin_apps.habits.service: patch the clock its own
        # routes read, not the platform's.
        monkeypatch.setattr(sys.modules["superin_apps.habits.service.api"], "utc_now", lambda: NOW)
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers(user_id=_USER)) as c:
            assert (await c.post("/v1/store/apps/habits/install")).status_code == 204
            yield c


@pytest.fixture
def installed_user(habits_client):
    """A second user with Habits installed: someone who can reach the routes and still must see nothing."""

    async def make(user_id: str) -> dict:
        headers = auth_headers(user_id=user_id)
        assert (await habits_client.post("/v1/store/apps/habits/install", headers=headers)).status_code == 204
        return headers

    return make
