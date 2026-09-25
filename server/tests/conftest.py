import json
from pathlib import Path

import pytest
from httpx import ASGITransport, AsyncClient
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai.messages import ModelMessage, ModelResponse, SystemPromptPart, TextPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app
from server.tests.lifespan import LifespanManager

TEST_DB = "superin_test"
JWT_SECRET = "test-secret-not-for-prod"

FIXTURE_APPS = Path(__file__).parent / "fixtures" / "apps"


# No test may reach a real provider. `create_app` resolves
# `settings.llm_model` into `app.state.model` eagerly at startup, and once a
# real provider key exists in `.env` that resolution succeeds for the real
# default -- any test that forgot to override `app.state.model` with a
# FunctionModel would then be one un-mocked chat turn away from a live
# network call. Pinning an unknown provider prefix
# here makes `infer_model` fail closed (a caught UserError -> `app.state.model
# = None`) regardless of what keys happen to be configured in the
# environment the tests run in.
_NEVER_A_REAL_PROVIDER = "test-never-real:not-a-provider"


def make_settings(**overrides) -> Settings:
    values = {
        "mongo_db": TEST_DB,
        "debug_endpoints": True,
        "jwt_secret": JWT_SECRET,
        "llm_model": _NEVER_A_REAL_PROVIDER,
        # Endpoint tests use chat models scripted for one user-facing turn;
        # memory behavior is enabled explicitly by its own tests.
        "memory_enabled": False,
        # Tests must never load credentials or reach the live FCM API, even if
        # a developer has enabled push in the checkout's local .env.
        "fcm_enabled": False,
        "fcm_credentials_path": "",
    }
    values.update(overrides)
    return Settings(**values)


@pytest.fixture
def settings() -> Settings:
    return make_settings()


def auth_headers(user_id: str = "u1") -> dict:
    """Authorization header for `user_id`, signed with make_settings()'s secret."""
    return {"Authorization": f"Bearer {issue_access_token(user_id, JWT_SECRET, 900)}"}


async def make_user(**fields) -> str:
    """Insert a real `User` row and return its id.

    Issuing a session now requires the identity to exist (`server/auth/refresh.py`),
    because the `User` row is the only statement about a deleted account that outlives
    the short-lived deletion tombstone. A synthetic `"user-1"` therefore no longer
    stands in for a signed-in user in any test that issues or rotates a refresh token.
    """
    import secrets

    from server.models import User

    fields.setdefault("google_sub", f"sub-{secrets.token_hex(8)}")
    user = await User(**fields).insert()
    return str(user.id)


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
    return [json.loads(line[len("data: ") :]) for line in body.splitlines() if line.startswith("data: ")]


def capture_system_prompt(into: dict) -> FunctionModel:
    """A model that records the system prompt it was handed, into `into["prompt"]`.

    Here rather than in one test module because the prompt is assembled from
    pieces owned by different layers -- the configured text, the labels
    `agent/loop.py` adds, and the installed-mini-app list the chat endpoint
    passes down -- so both the loop tests and the endpoint tests need to read
    what actually arrived.
    """

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        into["prompt"] = "\n".join(part.content for part in messages[0].parts if isinstance(part, SystemPromptPart))
        return ModelResponse(parts=[TextPart("ok")])

    return FunctionModel(respond)
