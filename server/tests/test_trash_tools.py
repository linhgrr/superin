from datetime import timedelta

import pytest
from beanie import Document

from server.agent.dispatch import dispatch
from server.agent.trash_tools import NOT_RESTORABLE_HINT, RESTORE_FAILED_HINT, trash_tools
from server.errors import AppError
from server.models import DeletedId
from server.sdk import HINTS, AppContext, TrashItem, TrashKind, utc_now
from server.sdk import trash as trash_registry


class Thing(Document):
    user_id: str
    label: str

    class Settings:
        name = "alpha.things"


class Gadget(Document):
    user_id: str
    label: str

    class Settings:
        name = "beta.gadgets"


class Ghost(Document):
    user_id: str
    label: str

    class Settings:
        name = "gamma.ghosts"


# The app each restore ran as: a kind runs as its own app, never as "trash".
RAN_AS: list[str | None] = []
# Items whose "half" restore already failed once after putting its row back: the next try succeeds.
HALF_FAILED: set[str] = set()


def _restorer(model):
    async def restore(ctx: AppContext, item: TrashItem) -> dict:
        RAN_AS.append(ctx.app_id)
        label = item.snapshot["label"]
        if label == "refuse":
            return {"error": "beta_limit", "hint": "The user has too many."}
        if label == "raise":
            raise AppError("beta_cap")
        if label == "crash":
            raise RuntimeError("boom")
        if label == "gone":
            return {"error": "beta_not_found"}
        back = await ctx.repo(model).restore(item.item_id, **item.snapshot)
        if back is None:
            return {"error": "not_found"}
        if label == "half" and item.item_id not in HALF_FAILED:
            # A follow-up write (a check-in, a history row) failing after the row is back.
            HALF_FAILED.add(item.item_id)
            raise RuntimeError("blip")
        out = {"id": str(back.id), "name": back.label}
        if label == "noted":
            out["moved_to_other"] = 2
        return out

    return restore


KINDS = {
    "alpha": [TrashKind("alpha.things", "thing", lambda s: s["label"], _restorer(Thing))],
    "beta": [TrashKind("beta.gadgets", "gadget", lambda s: s["label"], _restorer(Gadget))],
    "gamma": [TrashKind("gamma.ghosts", "ghost", lambda s: s["label"], _restorer(Ghost))],
}
# The user's live apps; gamma is a lapsed Premium app, "plain" a live app with no trash.
LIVE = {"alpha": "Alpha", "beta": "Beta", "plain": "Plain"}
CTX = AppContext(user_id="alice", app_id="trash", timezone="Asia/Ho_Chi_Minh")


@pytest.fixture
async def trash_db(clean_db):
    from beanie import init_beanie
    from motor.motor_asyncio import AsyncIOMotorClient

    from server.config import Settings
    from server.models import CORE_DOCUMENTS
    from server.tests.conftest import TEST_DB

    client = AsyncIOMotorClient(Settings().mongodb_uri)
    # Fake kinds, taken back out after the test: the registry is process-wide (the loader fills it).
    for app_id, kinds in KINDS.items():
        trash_registry.register(app_id, kinds)
    RAN_AS.clear()
    HALF_FAILED.clear()
    try:
        await init_beanie(database=client[TEST_DB], document_models=[*CORE_DOCUMENTS, Thing, Gadget, Ghost])
        yield
    finally:
        for app_id in KINDS:
            trash_registry.unregister(app_id)
        client.close()


def _tools(live=LIVE):
    tools = {t.name: t for t in trash_tools(live)}
    return tools["trash.list"], tools["trash.restore"]


async def _trashed(model, label: str, *, user: str = "alice", minutes_ago: int = 0) -> str:
    repo = AppContext(user_id=user).repo(model)
    doc = await repo.insert(label=label)
    await repo.delete(str(doc.id))
    if minutes_ago:
        await TrashItem.find(TrashItem.item_id == str(doc.id)).update(
            {"$set": {"deleted_at": utc_now() - timedelta(minutes=minutes_ago)}}
        )
    return str(doc.id)


def test_no_tools_without_a_live_app_that_keeps_a_trash(trash_db):
    assert trash_tools({"plain": "Plain"}) == []
    assert trash_tools({"gamma": "Gamma"}) != []  # registered: offered when live
    listing, restoring = _tools()
    assert listing.read_only is True and restoring.read_only is False
    assert listing.description.isascii() and restoring.description.isascii()
    # Ids come from trash.list: a delete's own result is not always one.
    assert "from trash.list" in restoring.description and "the id a delete returned" not in restoring.description
    for outcome in ("restored", "failed", "not_found", "not_restorable", "restore_failed", "schedule_ended", "hint"):
        assert outcome in restoring.description


async def test_list_shows_the_newest_first_on_the_users_clock(trash_db):
    old = await _trashed(Thing, "Pho", minutes_ago=90)
    new = await _trashed(Gadget, "x" * 80, minutes_ago=5)
    await _trashed(Thing, "bob's", user="bob")
    listing, _ = _tools()

    out = await listing.fn(CTX)
    assert out["total"] == 2
    assert [r["id"] for r in out["items"]] == [new, old]
    first = out["items"][0]
    assert first["app"] == "beta" and first["kind"] == "gadget" and first["name"] == "x" * 60
    assert set(first) == {"id", "app", "kind", "name", "deleted_at"}
    item = await TrashItem.find_one(TrashItem.item_id == new)
    from zoneinfo import ZoneInfo

    from server.sdk import as_utc

    local = as_utc(item.deleted_at).astimezone(ZoneInfo("Asia/Ho_Chi_Minh")).strftime("%Y-%m-%d %H:%M")
    assert first["deleted_at"] == local

    utc = await listing.fn(AppContext(user_id="alice"))
    assert utc["items"][0]["deleted_at"].endswith(" UTC")


async def test_list_keeps_twenty_and_counts_them_all(trash_db):
    for n in range(23):
        await _trashed(Thing, f"t{n}", minutes_ago=n + 1)
    listing, _ = _tools()
    out = await listing.fn(CTX)
    assert out["total"] == 23 and len(out["items"]) == 20
    assert out["items"][0]["name"] == "t0"


async def test_list_narrows_to_one_app_and_misses_with_candidates(trash_db):
    await _trashed(Thing, "Pho")
    await _trashed(Gadget, "Lamp")
    listing, _ = _tools()
    out = await listing.fn(CTX, app_id="beta")
    assert [r["name"] for r in out["items"]] == ["Lamp"] and out["total"] == 1

    for wrong in ("gamma", "plain", "nope"):
        miss = await listing.fn(CTX, app_id=wrong)
        assert miss["error"] == "not_found" and miss["entity"] == "app"
        assert miss["candidates"] == [{"id": "alpha", "name": "Alpha"}, {"id": "beta", "name": "Beta"}]


async def test_an_app_that_is_not_live_is_neither_listed_nor_restored(trash_db):
    ghost = await _trashed(Ghost, "Boo")
    listing, restoring = _tools()
    assert (await listing.fn(CTX))["items"] == []
    out = await restoring.fn(CTX, item_ids=[ghost])
    assert out["error"] == "not_found" and out["ids"] == [ghost]
    assert await TrashItem.find_all().count() == 1


async def test_an_empty_trash_lists_nothing(trash_db):
    listing, _ = _tools()
    assert await listing.fn(CTX) == {"items": [], "total": 0}


async def test_an_expired_row_the_ttl_monitor_has_not_reached_is_gone(trash_db):
    item_id = await _trashed(Thing, "Pho")
    await TrashItem.find_all().update({"$set": {"expires_at": utc_now() - timedelta(seconds=1)}})
    listing, restoring = _tools()
    assert (await listing.fn(CTX))["total"] == 0
    assert (await restoring.fn(CTX, item_ids=[item_id]))["error"] == "not_found"


async def test_restore_puts_one_back_under_its_old_id(trash_db):
    item_id = await _trashed(Thing, "Pho")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[item_id])
    assert out == {"restored": [{"id": item_id, "app": "alpha", "kind": "thing", "name": "Pho"}]}
    back = await AppContext(user_id="alice").repo(Thing).get(item_id)
    assert back is not None and back.label == "Pho"
    assert await TrashItem.find_all().count() == 0
    assert RAN_AS == ["alpha"]


async def test_restore_several_keeps_the_kinds_notes_and_reads_one_id_once(trash_db):
    a = await _trashed(Thing, "noted")
    b = await _trashed(Gadget, "Lamp")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[a, b, a])
    assert out["restored"] == [
        {"id": a, "app": "alpha", "kind": "thing", "name": "noted", "moved_to_other": 2},
        {"id": b, "app": "beta", "kind": "gadget", "name": "Lamp"},
    ]
    assert RAN_AS == ["alpha", "beta"]


async def test_a_missing_id_beside_a_restore_answers_with_candidates(trash_db):
    kept = await _trashed(Gadget, "Lamp")
    back = await _trashed(Thing, "Pho")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[back, "0" * 24])
    assert [r["id"] for r in out["restored"]] == [back]
    miss = out["not_found"]
    assert miss["ids"] == ["0" * 24] and [c["id"] for c in miss["candidates"]] == [kept]
    assert miss["hint"] == HINTS["trash"] and "error" not in miss


async def test_nothing_in_the_trash_is_a_not_found_error(trash_db):
    kept = await _trashed(Thing, "Pho")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=["garbage"])
    assert out["error"] == "not_found" and out["entity"] == "trash" and out["ids"] == ["garbage"]
    assert [c["id"] for c in out["candidates"]] == [kept] and out["hint"].isascii()
    # Another user's trashed id is no id of this user's.
    bobs = await _trashed(Thing, "bob's", user="bob")
    assert (await restoring.fn(CTX, item_ids=[bobs]))["error"] == "not_found"


async def test_a_refusing_kind_fails_its_row_and_the_rest_still_restore(trash_db):
    refused = await _trashed(Gadget, "refuse")
    raised = await _trashed(Gadget, "raise")
    crashed = await _trashed(Gadget, "crash")
    fine = await _trashed(Thing, "Pho")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[refused, raised, crashed, fine])
    assert [r["id"] for r in out["restored"]] == [fine]
    assert out["failed"] == [
        {"id": refused, "error": "beta_limit", "hint": "The user has too many."},
        {"id": raised, "error": "beta_cap"},
        {"id": crashed, "error": "restore_failed", "hint": RESTORE_FAILED_HINT},
    ]
    # A refused item stays in the trash for a later try.
    assert {i.item_id for i in await TrashItem.find_all().to_list()} == {refused, raised, crashed}


async def test_when_nothing_came_back_the_first_error_is_the_result(trash_db):
    refused = await _trashed(Gadget, "refuse")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[refused, "0" * 24])
    assert out["error"] == "beta_limit"
    assert out["failed"] == [{"id": refused, "error": "beta_limit", "hint": "The user has too many."}]
    assert out["ids"] == ["0" * 24] and "candidates" in out


async def test_through_dispatch_a_failed_restore_is_a_failure_and_ids_are_bounded(trash_db):
    item_id = await _trashed(Thing, "Pho")
    _, restoring = _tools()
    ctx = AppContext(user_id="alice", timezone="Asia/Ho_Chi_Minh")
    missed = await dispatch(restoring, ctx, {"item_ids": ["0" * 24]})
    assert missed.ok is False and missed.error_code == "not_found"
    too_many = await dispatch(restoring, ctx, {"item_ids": [str(n) for n in range(21)]})
    assert too_many.error_code == "tool_invalid_arguments"
    assert (await dispatch(restoring, ctx, {"item_ids": []})).error_code == "tool_invalid_arguments"
    done = await dispatch(restoring, ctx, {"item_ids": [item_id]})
    assert done.ok is True and RAN_AS == ["alpha"]


async def test_the_chat_turn_offers_the_trash_only_with_a_live_app_that_keeps_one(clean_db):
    from httpx import ASGITransport, AsyncClient
    from pydantic_ai.messages import ModelResponse, TextPart
    from pydantic_ai.models.function import FunctionModel

    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings
    from server.tests.lifespan import LifespanManager

    seen: list[list[str]] = []

    def record(messages, info):
        seen.append(sorted(t.name for t in info.function_tools))
        return ModelResponse(parts=[TextPart("ok")])

    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    app.state.model = FunctionModel(record)
    # After create_app: its discover_apps replaces the registry with what the fixture apps export.
    trash_registry.register("demo", [TrashKind("demo.things", "thing", lambda s: "", _restorer(Thing))])
    try:
        async with LifespanManager(app) as manager:
            transport = ASGITransport(app=manager.app)
            async with AsyncClient(transport=transport, base_url="http://test") as c:
                headers = auth_headers("u-trash")
                await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
                assert (await c.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
                await c.post("/v1/chat", json={"message": "hi"}, headers=headers)
    finally:
        trash_registry.unregister("demo")
    assert "trash__list" not in seen[0]
    assert {"trash__list", "trash__restore"} <= set(seen[1])


async def test_a_kind_failing_after_its_row_is_back_leaves_the_item_whole_in_the_trash(trash_db):
    item_id = await _trashed(Thing, "half")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[item_id])
    assert out["error"] == "restore_failed" and out["failed"][0]["id"] == item_id
    # Its row went again with its marker back: nothing half-restored, and the item still restorable.
    assert await AppContext(user_id="alice").repo(Thing).get(item_id) is None
    assert await DeletedId.find_all().count() == 1
    assert await TrashItem.find_one(TrashItem.item_id == item_id) is not None

    again = await restoring.fn(CTX, item_ids=[item_id])
    assert again == {"restored": [{"id": item_id, "app": "alpha", "kind": "thing", "name": "half"}]}
    assert await TrashItem.find_all().count() == 0 and await DeletedId.find_all().count() == 0


async def test_after_a_failed_trash_restore_the_apps_undo_still_works_once(trash_db):
    item_id = await _trashed(Thing, "half")
    _, restoring = _tools()
    assert (await restoring.fn(CTX, item_ids=[item_id]))["error"] == "restore_failed"
    repo = AppContext(user_id="alice").repo(Thing)
    # The REST Undo, with the body its client held: back, and out of the trash.
    assert await repo.restore(item_id, label="half") is not None
    assert await TrashItem.find_all().count() == 0
    assert await repo.restore(item_id, label="half") is None
    assert (await restoring.fn(CTX, item_ids=[item_id]))["error"] == "not_found"


async def test_a_trash_restore_spends_the_apps_undo(trash_db):
    item_id = await _trashed(Thing, "Pho")
    _, restoring = _tools()
    assert (await restoring.fn(CTX, item_ids=[item_id]))["restored"][0]["id"] == item_id
    assert await AppContext(user_id="alice").repo(Thing).restore(item_id, label="Pho") is None


async def test_an_item_whose_marker_is_gone_is_not_restorable_with_a_hint(trash_db):
    stuck = await _trashed(Thing, "Pho")
    await DeletedId.find_all().delete()  # expired a moment before its trash row
    gone = await _trashed(Gadget, "gone")
    _, restoring = _tools()
    out = await restoring.fn(CTX, item_ids=[stuck, gone])
    assert out["error"] == "not_restorable"
    assert out["failed"] == [
        {"id": stuck, "error": "not_restorable", "hint": NOT_RESTORABLE_HINT},
        {"id": gone, "error": "not_restorable", "hint": NOT_RESTORABLE_HINT},
    ]
    assert NOT_RESTORABLE_HINT.isascii() and RESTORE_FAILED_HINT.isascii()
