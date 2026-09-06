import json
from pathlib import Path

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from motor.motor_asyncio import AsyncIOMotorClient

from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app

TEST_DB = "superin_test"
JWT_SECRET = "test-secret-not-for-prod"

FIXTURE_APPS = Path(__file__).parent / "fixtures" / "apps"


# Spec section 7: no test may reach a real provider. `create_app` now
# resolves `settings.llm_model` into `app.state.model` eagerly at startup
# (R-T7b) and, once a real provider key exists in `.env` (load_dotenv(),
# R-T7e), that resolution would succeed for the real default
# ("openai:gpt-4o-mini") -- any test that forgot to override
# `app.state.model` with a FunctionModel would then be one un-mocked chat
# turn away from a live network call. Pinning an unknown provider prefix
# here makes `infer_model` fail closed (a caught UserError -> `app.state.model
# = None`) regardless of what keys happen to be configured in the
# environment the tests run in.
_NEVER_A_REAL_PROVIDER = "test-never-real:not-a-provider"


def make_settings() -> Settings:
    return Settings(
        mongo_db=TEST_DB,
        debug_endpoints=True,
        jwt_secret=JWT_SECRET,
        llm_model=_NEVER_A_REAL_PROVIDER,
    )


def auth_headers(user_id: str = "u1") -> dict:
    """Authorization header for `user_id`, signed with make_settings()'s secret."""
    return {"Authorization": f"Bearer {issue_access_token(user_id, JWT_SECRET, 900)}"}


@pytest.fixture
async def clean_db():
    settings = make_settings()
    mc = AsyncIOMotorClient(settings.mongodb_uri)
    await mc.drop_database(TEST_DB)
    mc.close()


@pytest.fixture
async def core_db(clean_db):
    """Beanie initialised against the test database.

    `clean_db` only drops the database. Tests that go through an HTTP request
    get Beanie initialised by the app's lifespan; tests that call a Document
    or a repo directly need this.
    """
    from beanie import init_beanie

    from server.models import CORE_DOCUMENTS

    settings = make_settings()
    mc = AsyncIOMotorClient(settings.mongodb_uri)
    try:
        await init_beanie(database=mc[TEST_DB], document_models=CORE_DOCUMENTS)
        yield
    finally:
        mc.close()


@pytest.fixture
async def client(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


@pytest.fixture
async def demo_client(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-loader"),
        ) as c:
            yield c



def sse_events(body: str) -> list[dict]:
    """Every `data:` line of an SSE response body, decoded, in order."""
    return [
        json.loads(line[len("data: "):])
        for line in body.splitlines()
        if line.startswith("data: ")
    ]


REPO_APPS = Path(__file__).resolve().parents[2] / "apps"


@pytest.fixture
async def todo_client(clean_db):
    app = create_app(settings=make_settings(), apps_dir=REPO_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-todo"),
        ) as c:
            await c.post("/v1/store/apps/todo/install")
            yield c
