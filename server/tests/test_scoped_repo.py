import pytest
from beanie import Document

from server.sdk import AppContext


class Thing(Document):
    user_id: str
    label: str

    class Settings:
        name = "test.things"


@pytest.fixture
async def things(clean_db):
    # Task 6 added a `core_db` fixture for CORE_DOCUMENTS; this test needs a
    # throwaway Document of its own registered too, so it initialises Beanie
    # itself rather than layering on core_db.
    from beanie import init_beanie
    from motor.motor_asyncio import AsyncIOMotorClient

    from server.config import Settings
    from server.models import CORE_DOCUMENTS
    from server.tests.conftest import TEST_DB

    client = AsyncIOMotorClient(Settings().mongodb_uri)
    try:
        await init_beanie(
            database=client[TEST_DB], document_models=[*CORE_DOCUMENTS, Thing]
        )
        yield
    finally:
        client.close()


async def test_insert_stamps_the_owner(things):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    assert thing.user_id == "alice"


async def test_find_only_returns_the_callers_documents(things):
    await AppContext(user_id="alice").repo(Thing).insert(label="a")
    await AppContext(user_id="bob").repo(Thing).insert(label="b")

    labels = [t.label for t in await AppContext(user_id="alice").repo(Thing).find().to_list()]
    assert labels == ["a"]


async def test_get_refuses_another_users_document(things):
    other = await AppContext(user_id="bob").repo(Thing).insert(label="b")
    # Guessing a real id must be indistinguishable from a missing one.
    assert await AppContext(user_id="alice").repo(Thing).get(str(other.id)) is None


async def test_get_tolerates_a_malformed_id(things):
    assert await AppContext(user_id="alice").repo(Thing).get("not-an-object-id") is None


async def test_extra_clauses_are_combined_with_the_owner_filter(things):
    repo = AppContext(user_id="alice").repo(Thing)
    await repo.insert(label="keep")
    await repo.insert(label="skip")
    found = await repo.find(Thing.label == "keep").to_list()
    assert [t.label for t in found] == ["keep"]


async def test_count_is_scoped(things):
    await AppContext(user_id="alice").repo(Thing).insert(label="a")
    await AppContext(user_id="bob").repo(Thing).insert(label="b")
    assert await AppContext(user_id="alice").repo(Thing).count() == 1
