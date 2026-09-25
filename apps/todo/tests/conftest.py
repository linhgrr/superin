"""Fixtures for the todo plugin's own tests.

Lives here, not in `server/tests/conftest.py`: a plugin's tests belong in the
plugin's folder, same as its service code and its UI. The platform's test suite
must not know that `todo` exists — after this move nothing under `server/tests`
loads a shipping plugin, so the platform's own tests run entirely against
`server/tests/fixtures/apps` and stay green if every plugin is deleted.

The generic helpers still come from `server.tests.conftest`. That is the seam
today because every plugin lives in this monorepo; if a plugin ever ships from
outside it, these move to a `server.sdk.testing` module — the
one `server.*` import the isolation rule already allows.
"""

import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager


@pytest.fixture
async def todo_app(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app):
        yield app


@pytest.fixture
async def todo_client(clean_db):
    # No `apps_dir` override: create_app already defaults to the repo's real
    # `apps/` (server.main.REPO_APPS_DIR), which is the directory these tests
    # are about. The platform's own tests are the ones that pass a fixture dir.
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-todo"),
        ) as c:
            await c.post("/v1/store/apps/todo/install")
            yield c
