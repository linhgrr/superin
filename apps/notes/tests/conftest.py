"""Fixtures for the notes plugin's own tests.

Same shape and same reason as `apps/todo/tests/conftest.py`: a plugin's tests
live beside its service code, and nothing under `server/tests` may load a
shipping plugin, so the platform's suite stays green with every plugin deleted.
The generic helpers still come from `server.tests.conftest`.

One thing todo's fixture does not need: notes is premium (`app.toml`), so this
one has to grant the entitlement before it can install. Written straight into
the `Entitlement` collection rather than through `POST /v1/billing/verify` --
that route is disabled unless `billing_stub_enabled`, and how a purchase becomes
an entitlement is `server/tests/test_billing.py`'s subject, not this plugin's.

Everything the test module needs from here arrives as a fixture, including the
user id. `apps/` is deliberately not a package (see `AGENTS.md`), so
`from .conftest import ...` is not available -- and a second copy of the id
spelled out in the test module would agree with this one only by luck.
"""

from datetime import timedelta

import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.models import Entitlement
from server.sdk import utc_now
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager

_NOTES_USER = "dev-notes"


async def _grant_premium(user_id: str) -> None:
    await Entitlement(user_id=user_id, premium_until=utc_now() + timedelta(days=30)).insert()


@pytest.fixture
def notes_user() -> str:
    """Whose notes `notes_client` writes -- the tools take a user id directly."""
    return _NOTES_USER


@pytest.fixture
async def notes_client(clean_db):
    # No `apps_dir` override: create_app already defaults to the repo's real
    # `apps/` (server.main.REPO_APPS_DIR), which is the directory these tests
    # are about. The platform's own tests are the ones that pass a fixture dir.
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id=_NOTES_USER),
        ) as c:
            await _grant_premium(_NOTES_USER)
            # Asserted, not fired and forgotten: this is the entitled half of
            # the premium gate. Without it, a regression that broke install
            # would surface as every test in the module failing on a 403
            # somewhere else entirely.
            assert (await c.post("/v1/store/apps/notes/install")).status_code == 204
            yield c


@pytest.fixture
def entitled_user(notes_client):
    """Makes a second user who is entitled and has notes installed.

    The scoping tests need someone who can reach the routes and still see
    nothing -- a user blocked at the gate would prove nothing about scoping.
    """

    async def make(user_id: str) -> dict:
        headers = auth_headers(user_id=user_id)
        await _grant_premium(user_id)
        assert (await notes_client.post("/v1/store/apps/notes/install", headers=headers)).status_code == 204
        return headers

    return make
