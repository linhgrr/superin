import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from motor.motor_asyncio import AsyncIOMotorClient

from server.config import Settings
from server.main import create_app

TEST_DB = "superin_test"


def test_settings() -> Settings:
    return Settings(mongo_db=TEST_DB)


@pytest.fixture
async def clean_db():
    settings = test_settings()
    mc = AsyncIOMotorClient(settings.mongodb_uri)
    await mc.drop_database(TEST_DB)
    mc.close()


@pytest.fixture
async def client(clean_db):
    app = create_app(settings=test_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c
