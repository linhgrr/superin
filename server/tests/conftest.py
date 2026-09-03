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


def make_settings() -> Settings:
    return Settings(mongo_db=TEST_DB, debug_endpoints=True, jwt_secret=JWT_SECRET)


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
