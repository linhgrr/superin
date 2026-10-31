"""A deleted note comes back from the trash (trash spec §2.1): the row as it was under its own id."""

import sys

from beanie import PydanticObjectId

from server.agent.trash_tools import trash_tools
from server.sdk import AppContext, TrashItem
from server.tests.confirming import confirmed

ZONE = "Asia/Ho_Chi_Minh"


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="notes", timezone=ZONE)


async def restore(user_id: str, *ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"notes": "Notes"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id=user_id, app_id="trash", timezone=ZONE), list(ids))


async def stored(doc_id: str) -> dict | None:
    note = sys.modules["superin_apps.notes.service.models"].Note
    return await note.get_motor_collection().find_one({"_id": PydanticObjectId(doc_id)})


async def test_note_comes_back_as_it_was(notes_client, notes_user):
    tools = sys.modules["superin_apps.notes.service.tools"]
    made = await tools.notes_add(ctx(notes_user), "Shopping ideas", "Milk, eggs", ["home", "food"])
    before = await stored(made["id"])
    out = await confirmed(tools.notes_delete, ctx(notes_user), [made["id"]])
    assert [row["id"] for row in out["deleted"]] == [made["id"]]
    assert await stored(made["id"]) is None
    item = await TrashItem.find_one(TrashItem.item_id == made["id"])
    assert item is not None and item.snapshot["title"] == "Shopping ideas"

    out = await restore(notes_user, made["id"])
    assert out["restored"][0] == {"id": made["id"], "app": "notes", "kind": "note", "name": "Shopping ideas"}
    assert await stored(made["id"]) == before
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is None


async def test_note_deleted_over_rest_comes_back_too(notes_client, notes_user):
    made = (await notes_client.post("/v1/apps/notes/notes", json={"title": "T", "body": "b"})).json()
    before = await stored(made["id"])
    assert (await notes_client.delete(f"/v1/apps/notes/notes/{made['id']}")).status_code == 204
    assert (await restore(notes_user, made["id"]))["restored"][0]["id"] == made["id"]
    assert await stored(made["id"]) == before
