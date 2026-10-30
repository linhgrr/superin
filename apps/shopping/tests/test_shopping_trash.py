"""Deleted shopping items come back from the trash (trash spec §2.1), including each row of a clear of the bought."""

import sys

from beanie import PydanticObjectId

from server.agent.trash_tools import trash_tools
from server.sdk import AppContext, TrashItem
from server.tests.confirming import confirmed

ZONE = "Asia/Ho_Chi_Minh"


def models():
    return sys.modules["superin_apps.shopping.service.models"]


def tools():
    return sys.modules["superin_apps.shopping.service.tools"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="shopping", timezone=ZONE)


async def restore(user_id: str, *ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"shopping": "Shopping"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id=user_id, app_id="trash", timezone=ZONE), list(ids))


async def stored(doc_id: str) -> dict | None:
    return await models().ShoppingItem.get_motor_collection().find_one({"_id": PydanticObjectId(doc_id)})


async def test_removed_item_comes_back_as_it_was(shopping_client, shopping_user):
    wanted = [models().ShoppingItemIn(name="Eggs", quantity="6", aisle="dairy_eggs")]
    made = await tools().shopping_add(ctx(shopping_user), wanted)
    item_id = made["added"][0]["id"]
    before = await stored(item_id)
    out = await confirmed(tools().shopping_delete, ctx(shopping_user), [item_id])
    assert out["deleted"][0]["id"] == item_id and await stored(item_id) is None

    back = await restore(shopping_user, item_id)
    assert back["restored"][0]["id"] == item_id and back["restored"][0]["name"] == "Eggs"
    assert await stored(item_id) == before
    assert await TrashItem.find_one(TrashItem.item_id == item_id) is None


async def test_every_item_a_clear_of_the_bought_deleted_is_restorable(shopping_client, shopping_user):
    c = ctx(shopping_user)
    wanted = [models().ShoppingItemIn(name=n, aisle="other") for n in ("Milk", "Bread", "Rice")]
    made = await tools().shopping_add(c, wanted)
    ids = [row["id"] for row in made["added"]]
    await tools().shopping_check(c, item_ids=ids[:2])
    before = {i: await stored(i) for i in ids}
    assert (await confirmed(tools().shopping_clear_checked, c))["removed"] == 2
    assert await stored(ids[0]) is None and await stored(ids[1]) is None and await stored(ids[2]) is not None
    for i in ids[:2]:
        assert await TrashItem.find_one(TrashItem.item_id == i) is not None
    assert await TrashItem.find_one(TrashItem.item_id == ids[2]) is None

    back = await restore(shopping_user, *ids[:2])
    assert [r["id"] for r in back["restored"]] == ids[:2]
    for i in ids:
        assert await stored(i) == before[i]
        assert await TrashItem.find_one(TrashItem.item_id == i) is None


async def test_item_deleted_over_rest_comes_back_too(shopping_client, shopping_user):
    made = await tools().shopping_add(ctx(shopping_user), [models().ShoppingItemIn(name="Tea", aisle="other")])
    item_id = made["added"][0]["id"]
    before = await stored(item_id)
    assert (await shopping_client.delete(f"/v1/apps/shopping/items/{item_id}")).status_code == 200
    assert (await restore(shopping_user, item_id))["restored"][0]["id"] == item_id
    assert await stored(item_id) == before


async def test_a_full_list_keeps_the_item_in_the_trash(shopping_client, shopping_user, monkeypatch):
    c = ctx(shopping_user)
    made = await tools().shopping_add(c, [models().ShoppingItemIn(name=n, aisle="other") for n in ("Tea", "Milk")])
    tea = made["added"][0]["id"]
    await confirmed(tools().shopping_delete, c, [tea])
    await tools().shopping_add(c, [models().ShoppingItemIn(name="Rice", aisle="other")])
    # Two rows on the list, a cap of two: the restore would push the newest off it.
    monkeypatch.setattr(sys.modules["superin_apps.shopping.service.trash"], "SHOPPING_CAP", 2)
    out = await restore(shopping_user, tea)
    assert out["error"] == "shopping_list_full" and out["failed"][0]["id"] == tea
    assert await stored(tea) is None
    assert await TrashItem.find_one(TrashItem.item_id == tea) is not None

    monkeypatch.setattr(sys.modules["superin_apps.shopping.service.trash"], "SHOPPING_CAP", 3)
    assert (await restore(shopping_user, tea))["restored"][0]["id"] == tea
