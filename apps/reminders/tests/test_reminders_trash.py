"""A deleted reminder comes back from the trash (trash spec §2.1): same key, same schedule; a one-time reminder whose
time has passed answers schedule_ended."""

import sys
from datetime import date, timedelta

import pytest

from server.agent.trash_tools import trash_tools
from server.models import ScheduledJob
from server.sdk import AppContext, TrashItem, utc_now
from server.tests.confirming import confirmed

TZ = "Asia/Ho_Chi_Minh"
BASE = "/v1/apps/reminders/reminders"
KEYS = ("key", "type", "params", "at", "repeat", "next_fire_at", "deliver_late")


def tools():
    return sys.modules["superin_apps.reminders.service.tools"]


def ctx() -> AppContext:
    return AppContext(user_id="r1", app_id="reminders", timezone=TZ)


async def restore(*ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"reminders": "Reminders"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id="r1", app_id="trash", timezone=TZ), list(ids))


async def job(key: str) -> dict | None:
    """The schedule row on what the user sees of it (its own _id and bookkeeping times may differ)."""
    row = await ScheduledJob.get_motor_collection().find_one({"app_id": "reminders", "key": key})
    return None if row is None else {k: row.get(k) for k in KEYS}


async def test_repeating_reminder_with_until_comes_back_through_the_tool(reminders_client):
    until = date.today() + timedelta(days=30)
    made = await tools().reminders_add(ctx(), text="Uống thuốc", time="07:00", every="day", until=until)
    key = made["id"]
    before = await job(key)
    out = await confirmed(tools().reminders_delete, ctx(), [key])
    assert [row["id"] for row in out["deleted"]] == [key]
    assert await job(key) is None
    item = await TrashItem.find_one(TrashItem.item_id == key)
    assert item is not None and item.collection == "scheduled_jobs"

    out = await restore(key)
    assert out["restored"][0] == {"id": key, "app": "reminders", "kind": "reminder", "name": "Uống thuốc"}
    assert await job(key) == before
    assert await TrashItem.find_one(TrashItem.item_id == key) is None


async def test_one_time_reminder_deleted_over_rest_comes_back_through_the_rest_route_and_clears_the_trash(
    reminders_client,
):
    at = (utc_now() + timedelta(hours=2)).isoformat()
    made = (await reminders_client.post(BASE, json={"text": "Gọi mẹ", "at": at})).json()
    before = await job(made["id"])
    assert (await reminders_client.delete(f"{BASE}/{made['id']}")).status_code == 204
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is not None

    restored = await reminders_client.post(f"{BASE}/{made['id']}/restore", json={"text": "Gọi mẹ", "at": at})
    assert restored.status_code == 200
    assert await job(made["id"]) == before
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is None


async def test_one_time_reminder_deleted_over_rest_restores_through_trash_restore(reminders_client):
    at = (utc_now() + timedelta(hours=2)).isoformat()
    made = (await reminders_client.post(BASE, json={"text": "Gọi mẹ", "at": at})).json()
    before = await job(made["id"])
    await reminders_client.delete(f"{BASE}/{made['id']}")
    assert (await restore(made["id"]))["restored"][0]["id"] == made["id"]
    assert await job(made["id"]) == before


async def test_one_time_reminder_whose_time_passed_answers_schedule_ended(reminders_client):
    at = (utc_now() + timedelta(hours=2)).isoformat()
    made = (await reminders_client.post(BASE, json={"text": "Gọi mẹ", "at": at})).json()
    await reminders_client.delete(f"{BASE}/{made['id']}")
    await TrashItem.get_motor_collection().update_one(
        {"item_id": made["id"]}, {"$set": {"snapshot.at": utc_now() - timedelta(minutes=5)}}
    )
    out = await restore(made["id"])
    assert out["error"] == "schedule_ended"
    assert await job(made["id"]) is None
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is not None


async def test_repeat_past_its_until_answers_schedule_ended(reminders_client):
    until = date.today() + timedelta(days=5)
    made = await tools().reminders_add(ctx(), text="Uống thuốc", time="07:00", every="day", until=until)
    await confirmed(tools().reminders_delete, ctx(), [made["id"]])
    yesterday = (date.today() - timedelta(days=1)).isoformat()
    await TrashItem.get_motor_collection().update_one(
        {"item_id": made["id"]}, {"$set": {"snapshot.repeat.until": yesterday}}
    )
    assert (await restore(made["id"]))["error"] == "schedule_ended"


async def test_an_unschedule_that_raises_leaves_the_reminder_live_and_out_of_the_trash(reminders_client, monkeypatch):
    made = await tools().reminders_add(ctx(), text="Uống thuốc", time="07:00", every="day")
    before = await job(made["id"])

    async def blip(self, key):
        raise RuntimeError("mongo blip")

    monkeypatch.setattr(AppContext, "unschedule", blip)
    store = sys.modules["superin_apps.reminders.service.store"]
    with pytest.raises(RuntimeError):
        await store.delete_reminder_row(ctx(), made["id"])
    assert await job(made["id"]) == before
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is None
