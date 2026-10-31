"""A deleted journal entry comes back from the trash (trash spec §2.1): the row as it was, times included."""

import sys
from datetime import date

from beanie import PydanticObjectId

from server.agent.trash_tools import trash_tools
from server.sdk import AppContext, TrashItem
from server.tests.confirming import confirmed

ZONE = "Asia/Ho_Chi_Minh"


def models():
    return sys.modules["superin_apps.journal.service.models"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="journal", timezone=ZONE)


async def restore(user_id: str, *ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"journal": "Journal"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id=user_id, app_id="trash", timezone=ZONE), list(ids))


async def stored(doc_id: str) -> dict | None:
    return await models().Entry.get_motor_collection().find_one({"_id": PydanticObjectId(doc_id)})


async def test_entry_comes_back_as_it_was(journal_client, journal_user):
    tools = sys.modules["superin_apps.journal.service.tools"]
    made = await tools.journal_write(ctx(journal_user), "Hôm nay đi Đà Lạt " + "x" * 80, "good", date(2026, 10, 4))
    before = await stored(made["id"])
    out = await confirmed(tools.journal_delete, ctx(journal_user), [made["id"]])
    assert [row["id"] for row in out["deleted"]] == [made["id"]]
    assert await stored(made["id"]) is None
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is not None

    out = await restore(journal_user, made["id"])
    assert out["restored"][0]["id"] == made["id"] and len(out["restored"][0]["name"]) == 60
    assert await stored(made["id"]) == before
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is None


async def test_entry_deleted_over_rest_comes_back_too(journal_client, journal_user):
    entry = {"text": "Một ngày", "mood": "okay", "day": "2026-10-04"}
    made = (await journal_client.post("/v1/apps/journal/entries", json=entry)).json()
    before = await stored(made["id"])
    assert (await journal_client.delete(f"/v1/apps/journal/entries/{made['id']}")).status_code == 200
    assert (await restore(journal_user, made["id"]))["restored"][0]["id"] == made["id"]
    assert await stored(made["id"]) == before
