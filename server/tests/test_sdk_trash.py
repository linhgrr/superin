from datetime import datetime

import pytest
from beanie import Document

from server.account import delete_user_data
from server.errors import AppError
from server.loader import discover_apps
from server.models import RESTORE_WINDOW, DeletedId
from server.sdk import AppContext, TrashItem, TrashKind, as_utc, drop_from_trash, put_in_trash, utc_now
from server.sdk import trash as trash_registry
from server.tests.test_loader import _write_app


class Kept(Document):
    user_id: str
    label: str
    at: datetime | None = None

    class Settings:
        name = "test.kept"


class Unkept(Document):
    user_id: str
    label: str

    class Settings:
        name = "test.unkept"


async def _never(ctx, item):
    return {"error": "unused"}


KEPT = TrashKind(collection="test.kept", kind="thing", name=lambda snap: snap["label"], restore=_never)


@pytest.fixture
async def trash_db(clean_db):
    from beanie import init_beanie
    from motor.motor_asyncio import AsyncIOMotorClient

    from server.config import Settings
    from server.models import CORE_DOCUMENTS
    from server.tests.conftest import TEST_DB

    client = AsyncIOMotorClient(Settings().mongodb_uri)
    # A fake kind, taken back out after the test: the registry is process-wide (the loader fills it).
    trash_registry.register("test", [KEPT])
    try:
        await init_beanie(database=client[TEST_DB], document_models=[*CORE_DOCUMENTS, Kept, Unkept])
        yield
    finally:
        trash_registry.unregister("test")
        client.close()


async def test_a_delete_in_a_registered_collection_keeps_the_body_with_extra(trash_db):
    ctx = AppContext(user_id="alice")
    at = utc_now()
    thing = await ctx.repo(Kept).insert(label="Pho", at=at)
    assert await ctx.repo(Kept).delete(str(thing.id), extra={"days": ["2026-10-27"]}) is not None

    items = await TrashItem.find_all().to_list()
    assert len(items) == 1
    item = items[0]
    assert (item.user_id, item.app_id, item.collection, item.item_id) == ("alice", "test", "test.kept", str(thing.id))
    # As stored, Mongo types kept; the id and the owner live beside it, not in it.
    assert item.snapshot == {"label": "Pho", "at": at.replace(tzinfo=None)}
    assert item.extra == {"days": ["2026-10-27"]}
    assert as_utc(item.expires_at) - item.deleted_at == RESTORE_WINDOW
    # The id marker is still written beside it: restore() claims that.
    assert await DeletedId.find_all().count() == 1


async def test_a_delete_without_extra_stores_an_empty_one(trash_db):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    await ctx.repo(Kept).delete(str(thing.id))
    assert (await TrashItem.find_one()).extra == {}


async def test_a_collection_no_app_registered_never_reaches_the_trash(trash_db):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Unkept).insert(label="secret")
    assert await ctx.repo(Unkept).delete(str(thing.id), extra={"x": 1}) is not None
    assert await TrashItem.find_all().count() == 0
    assert await DeletedId.find_all().count() == 1


async def test_a_delete_that_deleted_nothing_keeps_nothing(trash_db):
    alice, bob = AppContext(user_id="alice"), AppContext(user_id="bob")
    thing = await bob.repo(Kept).insert(label="bob's")
    assert await alice.repo(Kept).delete(str(thing.id)) is None
    assert await alice.repo(Kept).delete("garbage") is None
    assert await TrashItem.find_all().count() == 0


async def test_restore_takes_the_item_out_of_the_trash(trash_db):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    await ctx.repo(Kept).delete(str(thing.id))
    restored = await ctx.repo(Kept).restore(str(thing.id), label="Pho")
    assert restored is not None and restored.id == thing.id
    assert await TrashItem.find_all().count() == 0


async def test_another_users_restore_touches_nothing(trash_db):
    alice, bob = AppContext(user_id="alice"), AppContext(user_id="bob")
    thing = await alice.repo(Kept).insert(label="Pho")
    await alice.repo(Kept).delete(str(thing.id))
    assert await bob.repo(Kept).restore(str(thing.id), label="squat") is None
    assert await TrashItem.find_all().count() == 1
    assert await DeletedId.find_all().count() == 1


async def test_a_refused_restore_leaves_the_item_in_the_trash(trash_db):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    await ctx.repo(Kept).delete(str(thing.id))
    await DeletedId.find_all().delete()  # the marker expired: restore() refuses
    assert await ctx.repo(Kept).restore(str(thing.id), label="Pho") is None
    assert await TrashItem.find_all().count() == 1


async def test_a_failed_save_puts_the_claimed_marker_back(trash_db, monkeypatch):
    from server.sdk.context import ScopedRepo

    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    await ctx.repo(Kept).delete(str(thing.id))
    real_save = ScopedRepo._save

    async def lost_race(self, doc):
        raise RuntimeError("duplicate key")  # a unique index lost to a race, a Mongo blip

    monkeypatch.setattr(ScopedRepo, "_save", lost_race)
    with pytest.raises(RuntimeError):
        await ctx.repo(Kept).restore(str(thing.id), label="Pho")
    assert await DeletedId.find_all().count() == 1
    assert await TrashItem.find_all().count() == 1

    monkeypatch.setattr(ScopedRepo, "_save", real_save)
    assert await ctx.repo(Kept).restore(str(thing.id), label="Pho") is not None
    assert await TrashItem.find_all().count() == 0


async def test_a_trash_write_that_fails_fails_the_delete_with_the_document_kept(trash_db, monkeypatch):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")

    async def broken(*args, **kwargs):
        raise RuntimeError("mongo blip")

    monkeypatch.setattr(trash_registry, "write_trash", broken)
    with pytest.raises(RuntimeError):
        await ctx.repo(Kept).delete(str(thing.id))
    assert await ctx.repo(Kept).get(str(thing.id)) is not None
    assert await DeletedId.find_all().count() == 0 and await TrashItem.find_all().count() == 0


async def test_a_delete_another_call_won_keeps_no_trash_row_of_its_own(trash_db, monkeypatch):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    real = trash_registry.write_trash

    async def raced(*args, **kwargs):
        item = await real(*args, **kwargs)
        await Kept.get_motor_collection().delete_one({"_id": thing.id})  # the other call's delete lands first
        return item

    monkeypatch.setattr(trash_registry, "write_trash", raced)
    assert await ctx.repo(Kept).delete(str(thing.id)) is None
    assert await TrashItem.find_all().count() == 0 and await DeletedId.find_all().count() == 0


async def test_the_trash_keeps_the_body_the_delete_took(trash_db, monkeypatch):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    real = trash_registry.write_trash

    async def edited(*args, **kwargs):
        item = await real(*args, **kwargs)
        await Kept.get_motor_collection().update_one({"_id": thing.id}, {"$set": {"label": "Pho bo"}})
        return item

    monkeypatch.setattr(trash_registry, "write_trash", edited)
    assert (await ctx.repo(Kept).delete(str(thing.id))).label == "Pho bo"
    assert (await TrashItem.find_one()).snapshot["label"] == "Pho bo"


async def test_a_delete_leaves_one_trash_row_per_item(trash_db):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    await TrashItem(
        user_id="alice",
        app_id="test",
        collection="test.kept",
        item_id=str(thing.id),
        snapshot={"label": "older"},
        expires_at=utc_now() + RESTORE_WINDOW,
    ).insert()
    await ctx.repo(Kept).delete(str(thing.id))
    assert [i.snapshot["label"] for i in await TrashItem.find_all().to_list()] == ["Pho"]


async def test_a_delete_crossing_account_deletion_keeps_no_body(trash_db, monkeypatch):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    calls = 0

    async def deletion_fence(_user_id):
        nonlocal calls
        calls += 1
        if calls == 2:
            raise AppError("invalid_token", status_code=401)

    monkeypatch.setattr("server.account_state.ensure_account_active", deletion_fence)
    with pytest.raises(AppError):
        await ctx.repo(Kept).delete(str(thing.id))
    assert await TrashItem.find_all().count() == 0
    assert await DeletedId.find_all().count() == 0


async def test_account_deletion_erases_the_trash(trash_db):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Kept).insert(label="Pho")
    await ctx.repo(Kept).delete(str(thing.id))
    other = await AppContext(user_id="bob").repo(Kept).insert(label="bob's")
    await AppContext(user_id="bob").repo(Kept).delete(str(other.id))

    removed = await delete_user_data("alice", [])
    assert removed["trash"] == 1
    assert [i.user_id for i in await TrashItem.find_all().to_list()] == ["bob"]


async def test_the_trash_expires_on_its_own(trash_db):
    indexes = await TrashItem.get_motor_collection().index_information()
    ttl = [spec for spec in indexes.values() if spec.get("expireAfterSeconds") is not None]
    assert ttl == [{"v": ttl[0]["v"], "key": [("expires_at", 1)], "expireAfterSeconds": 0}]


async def test_put_in_trash_keeps_a_delete_that_bypasses_the_repo(trash_db):
    ctx = AppContext(user_id="alice", app_id="test")
    await put_in_trash(ctx, "test.kept", "a" * 32, {"_id": "x", "user_id": "alice", "label": "Pills"}, {"n": 1})
    # The same item twice is in the trash once.
    await put_in_trash(ctx, "test.kept", "a" * 32, {"label": "Pills again"})
    items = await TrashItem.find_all().to_list()
    assert [(i.item_id, i.snapshot, i.extra) for i in items] == [("a" * 32, {"label": "Pills again"}, {})]

    assert await drop_from_trash(ctx, "test.kept", "a" * 32) is True
    assert await drop_from_trash(ctx, "test.kept", "a" * 32) is False
    assert await TrashItem.find_all().count() == 0


async def test_put_in_trash_skips_an_unregistered_collection_and_refuses_another_apps(trash_db):
    await put_in_trash(AppContext(user_id="alice", app_id="test"), "test.unkept", "1", {"label": "x"})
    assert await TrashItem.find_all().count() == 0
    with pytest.raises(ValueError, match="belongs to 'test'"):
        await put_in_trash(AppContext(user_id="alice", app_id="other"), "test.kept", "1", {"label": "x"})


async def test_drop_from_trash_is_scoped_to_the_caller(trash_db):
    await put_in_trash(AppContext(user_id="alice", app_id="test"), "test.kept", "k1", {"label": "x"})
    assert await drop_from_trash(AppContext(user_id="bob", app_id="test"), "test.kept", "k1") is False
    assert await TrashItem.find_all().count() == 1


async def test_put_in_trash_crossing_account_deletion_keeps_nothing(trash_db, monkeypatch):
    calls = 0

    async def deletion_fence(_user_id):
        nonlocal calls
        calls += 1
        if calls == 2:
            raise AppError("invalid_token", status_code=401)

    monkeypatch.setattr("server.account_state.ensure_account_active", deletion_fence)
    with pytest.raises(AppError):
        await put_in_trash(AppContext(user_id="alice", app_id="test"), "test.kept", "k1", {"label": "x"})
    assert await TrashItem.find_all().count() == 0


_KIND_SRC = (
    "from server.sdk import TrashKind\n"
    "async def back(ctx, item):\n    return {'error': 'unused'}\n"
    "TRASH = [TrashKind(collection=COLLECTION, kind='thing', name=lambda s: '', restore=back)]\n"
)


def _kind_src(collection: str) -> str:
    return _KIND_SRC.replace("COLLECTION", repr(collection))


def test_the_loader_registers_a_kind_on_the_schedule_rows(tmp_path):
    _write_app(tmp_path / "x", "x", service=_kind_src("scheduled_jobs"))
    try:
        registry = discover_apps(tmp_path)
        assert [k.collection for k in registry.apps["x"].trash] == ["scheduled_jobs"]
        assert trash_registry.kind_of("scheduled_jobs")[0] == "x"
    finally:
        trash_registry.unregister("x")


def test_the_loader_rejects_a_kind_on_another_apps_collection(tmp_path):
    _write_app(tmp_path / "x", "x", service=_kind_src("y.things"))
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "names 'y.things', not one of its collections" in str(excinfo.value.__cause__)


def test_the_loader_rejects_a_trash_entry_that_is_not_a_kind(tmp_path):
    _write_app(tmp_path / "x", "x", service="TRASH = ['expenses']\n")
    with pytest.raises(RuntimeError) as excinfo:
        discover_apps(tmp_path)
    assert "TRASH entry 'expenses' is not a TrashKind" in str(excinfo.value.__cause__)


def test_two_apps_cannot_claim_one_collection(tmp_path):
    for app_id in ("x", "y"):
        _write_app(tmp_path / app_id, app_id, service=_kind_src("scheduled_jobs"))
    try:
        with pytest.raises(TypeError, match="already registered by 'x'"):
            discover_apps(tmp_path)
    finally:
        trash_registry.unregister("x")
        trash_registry.unregister("y")


def test_the_real_apps_load_with_their_kinds():
    from server.main import REPO_APPS_DIR

    registry = discover_apps(REPO_APPS_DIR)
    for app_id, loaded in registry.apps.items():
        for kind in loaded.trash:
            assert trash_registry.kind_of(kind.collection) == (app_id, kind)
