from datetime import timedelta

import pytest
from beanie import Document, PydanticObjectId
from pydantic import ValidationError

from server.errors import AppError
from server.models import DeletedId
from server.sdk import AppContext, utc_now


class Thing(Document):
    user_id: str
    label: str

    class Settings:
        name = "test.things"


@pytest.fixture
async def things(clean_db):
    # conftest's `core_db` registers CORE_DOCUMENTS only; this test needs a
    # throwaway Document of its own registered too, so it initialises Beanie
    # itself rather than layering on core_db.
    from beanie import init_beanie
    from motor.motor_asyncio import AsyncIOMotorClient

    from server.config import Settings
    from server.models import CORE_DOCUMENTS
    from server.tests.conftest import TEST_DB

    client = AsyncIOMotorClient(Settings().mongodb_uri)
    try:
        await init_beanie(database=client[TEST_DB], document_models=[*CORE_DOCUMENTS, Thing, Other])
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


async def test_update_is_atomic_scoped_and_never_upserts(things):
    mine = await AppContext(user_id="alice").repo(Thing).insert(label="old")
    repo = AppContext(user_id="alice").repo(Thing)

    updated = await repo.update(str(mine.id), {"label": "new"})

    assert updated is not None and updated.label == "new"
    assert await AppContext(user_id="bob").repo(Thing).update(str(mine.id), {"label": "stolen"}) is None
    assert await repo.update("000000000000000000000000", {"label": "created"}) is None
    assert await Thing.find_all().count() == 1


async def test_insert_rolls_back_if_account_deletion_crosses_the_write(things, monkeypatch):
    calls = 0

    async def deletion_fence(_user_id):
        nonlocal calls
        calls += 1
        if calls == 2:
            raise AppError("invalid_token", status_code=401)

    monkeypatch.setattr("server.account_state.ensure_account_active", deletion_fence)

    with pytest.raises(AppError):
        await AppContext(user_id="alice").repo(Thing).insert(label="too late")

    assert await Thing.find_all().count() == 0


async def test_delete_then_restore_returns_the_row_under_its_own_id_once(things):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    assert await ctx.repo(Thing).delete(str(thing.id))
    restored = await ctx.repo(Thing).restore(str(thing.id), label="mine")
    assert restored is not None and restored.id == thing.id and restored.user_id == "alice"
    assert await ctx.repo(Thing).restore(str(thing.id), label="mine") is None  # the tombstone is consumed


async def test_delete_returns_the_deleted_document_and_none_otherwise(things):
    alice, bob = AppContext(user_id="alice"), AppContext(user_id="bob")
    thing = await alice.repo(Thing).insert(label="mine")
    assert await bob.repo(Thing).delete(str(thing.id)) is None
    assert await alice.repo(Thing).delete("0" * 24) is None
    assert await alice.repo(Thing).delete("garbage") is None
    assert await DeletedId.find_all().count() == 0  # a marker only when a document came back
    gone = await alice.repo(Thing).delete(str(thing.id))
    assert gone is not None and gone.id == thing.id and gone.label == "mine"
    assert await DeletedId.find_all().count() == 1


async def test_restore_refuses_every_id_this_user_did_not_delete(things):
    alice, bob = AppContext(user_id="alice"), AppContext(user_id="bob")
    live = await alice.repo(Thing).insert(label="live")
    assert await alice.repo(Thing).restore(str(live.id), label="x") is None  # own live row
    assert await bob.repo(Thing).restore(str(live.id), label="x") is None  # another user's live row
    assert await alice.repo(Thing).restore("0" * 24, label="x") is None  # never existed
    assert await alice.repo(Thing).restore("garbage", label="x") is None  # malformed
    assert await DeletedId.find_all().count() == 0


async def test_a_delete_that_deletes_nothing_writes_no_tombstone(things):
    alice, bob = AppContext(user_id="alice"), AppContext(user_id="bob")
    thing = await alice.repo(Thing).insert(label="mine")
    assert not await bob.repo(Thing).delete(str(thing.id))
    assert not await alice.repo(Thing).delete("0" * 24)
    assert await DeletedId.find_all().count() == 0


async def test_another_user_cannot_claim_a_deleted_id_and_the_owner_still_can(things):
    alice, bob = AppContext(user_id="alice"), AppContext(user_id="bob")
    thing = await alice.repo(Thing).insert(label="mine")
    await alice.repo(Thing).delete(str(thing.id))
    assert await bob.repo(Thing).restore(str(thing.id), label="squat") is None
    assert await bob.repo(Thing).find().to_list() == []
    assert (await alice.repo(Thing).restore(str(thing.id), label="mine")).id == thing.id


async def test_a_tombstone_past_the_window_cannot_be_claimed(things):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    await ctx.repo(Thing).delete(str(thing.id))
    # Mongo's TTL monitor runs about once a minute, so restore() must check expires_at itself.
    await DeletedId.find_all().update({"$set": {"expires_at": utc_now() - timedelta(seconds=1)}})
    assert await ctx.repo(Thing).restore(str(thing.id), label="mine") is None


async def test_the_tombstone_holds_ids_only(things):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="secret words")
    await ctx.repo(Thing).delete(str(thing.id))
    raw = await DeletedId.get_motor_collection().find_one({})
    assert set(raw) == {"_id", "user_id", "collection", "doc_id", "expires_at"}
    assert raw["collection"] == "test.things" and raw["doc_id"] == thing.id


async def test_insert_refuses_a_caller_chosen_id(things):
    with pytest.raises(TypeError):
        await AppContext(user_id="alice").repo(Thing).insert(id=PydanticObjectId(), label="x")
    # Beanie populates by name with an id -> _id alias, so _id= is the same bypass.
    with pytest.raises(TypeError):
        await AppContext(user_id="alice").repo(Thing).insert(_id=PydanticObjectId(), label="x")


async def test_a_restore_with_bad_fields_leaves_the_marker_claimable(things):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    await ctx.repo(Thing).delete(str(thing.id))
    with pytest.raises(ValidationError):
        await ctx.repo(Thing).restore(str(thing.id), label=None)
    assert (await ctx.repo(Thing).restore(str(thing.id), label="mine")).id == thing.id


async def test_delete_removes_its_marker_if_account_deletion_crosses_the_write(things, monkeypatch):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    calls = 0

    async def deletion_fence(_user_id):
        nonlocal calls
        calls += 1
        if calls == 2:
            raise AppError("invalid_token", status_code=401)

    monkeypatch.setattr("server.account_state.ensure_account_active", deletion_fence)
    with pytest.raises(AppError):
        await ctx.repo(Thing).delete(str(thing.id))
    assert await DeletedId.find_all().count() == 0


class Other(Document):
    user_id: str

    class Settings:
        name = "test.others"


async def test_a_marker_from_one_collection_cannot_restore_into_another(things):
    from server.models import DeletedId as Marker

    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    await ctx.repo(Thing).delete(str(thing.id))
    assert await ctx.repo(Other).restore(str(thing.id)) is None
    assert await Marker.find_all().count() == 1
