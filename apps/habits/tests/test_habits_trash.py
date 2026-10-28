"""A deleted habit comes back from the trash (trash spec §2.1): the row as it was under its own id, its check-ins and
streak with it, and at the cap the app's own limit code."""

import sys
from datetime import date

import pytest
from beanie import PydanticObjectId

from server.agent.trash_tools import trash_tools
from server.sdk import AppContext, TrashItem
from server.tests.confirming import confirmed

ZONE = "Asia/Ho_Chi_Minh"
TODAY = date(2026, 10, 5)


def models():
    return sys.modules["superin_apps.habits.service.models"]


@pytest.fixture
def tools(habits_client, monkeypatch):
    module = sys.modules["superin_apps.habits.service.tools"]
    monkeypatch.setattr(module, "_today", lambda ctx: TODAY)
    return module


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="habits", timezone=ZONE)


async def restore(user_id: str, *ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"habits": "Habits"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id=user_id, app_id="trash", timezone=ZONE), list(ids))


async def stored(doc_id: str) -> dict | None:
    return await models().Habit.get_motor_collection().find_one({"_id": PydanticObjectId(doc_id)})


async def checkin_days(habit_id: str) -> list[date]:
    rows = await models().CheckIn.find(models().CheckIn.habit_id == habit_id).sort("day").to_list()
    return [r.day for r in rows]


async def made_habit(user_id: str, tools) -> str:
    c = ctx(user_id)
    habit = await tools.habits_create(c, name="Chạy bộ")
    for day in (3, 4, 5):
        await tools.habits_check_in(c, habit_id=habit["id"], day=date(2026, 10, day))
    return habit["id"]


async def test_habit_comes_back_with_its_check_ins_and_streak(tools, habits_user):
    habit_id = await made_habit(habits_user, tools)
    before, days = await stored(habit_id), await checkin_days(habit_id)
    assert len(days) == 3 and before["run_len"] == 3

    assert await confirmed(tools.habits_delete, ctx(habits_user), habit_id) == {"deleted": habit_id}
    assert await stored(habit_id) is None and await checkin_days(habit_id) == []
    item = await TrashItem.find_one(TrashItem.item_id == habit_id)
    assert item is not None and item.extra == {"days": ["2026-10-03", "2026-10-04", "2026-10-05"]}

    out = await restore(habits_user, habit_id)
    assert out["restored"][0]["id"] == habit_id and out["restored"][0]["name"] == "Chạy bộ"
    assert await stored(habit_id) == before
    assert await checkin_days(habit_id) == days
    assert await TrashItem.find_one(TrashItem.item_id == habit_id) is None


async def test_habit_deleted_over_rest_comes_back_too(tools, habits_client, habits_user):
    habit_id = await made_habit(habits_user, tools)
    before, days = await stored(habit_id), await checkin_days(habit_id)
    assert (await habits_client.delete(f"/v1/apps/habits/habits/{habit_id}")).status_code == 204
    assert (await restore(habits_user, habit_id))["restored"][0]["id"] == habit_id
    assert await stored(habit_id) == before and await checkin_days(habit_id) == days


async def test_paused_habit_keeps_its_pauses(tools, habits_user):
    habit_id = await made_habit(habits_user, tools)
    await tools.habits_update(ctx(habits_user), habit_id=habit_id, paused=True)
    before = await stored(habit_id)
    assert before["pauses"]
    await confirmed(tools.habits_delete, ctx(habits_user), habit_id)
    await restore(habits_user, habit_id)
    assert await stored(habit_id) == before


async def test_at_the_cap_the_habit_stays_in_the_trash(tools, habits_user, monkeypatch):
    habit_id = await made_habit(habits_user, tools)
    await confirmed(tools.habits_delete, ctx(habits_user), habit_id)
    await tools.habits_create(ctx(habits_user), name="Other")
    monkeypatch.setattr(sys.modules["superin_apps.habits.service.trash"], "HABITS_CAP", 1)
    out = await restore(habits_user, habit_id)
    assert out["error"] == "habits_limit_reached"
    assert await stored(habit_id) is None
    assert await TrashItem.find_one(TrashItem.item_id == habit_id) is not None


async def test_a_check_in_write_failing_partway_leaves_the_habit_in_the_trash_for_another_try(
    tools, habits_user, monkeypatch
):
    from server.sdk.context import ScopedRepo

    habit_id = await made_habit(habits_user, tools)
    before, days = await stored(habit_id), await checkin_days(habit_id)
    await confirmed(tools.habits_delete, ctx(habits_user), habit_id)
    real_insert, inserts = ScopedRepo.insert, 0

    async def blip_on_second_check_in(self, **fields):
        nonlocal inserts
        if self._model is models().CheckIn:
            inserts += 1
            if inserts == 2:
                raise RuntimeError("mongo blip")
        return await real_insert(self, **fields)

    monkeypatch.setattr(ScopedRepo, "insert", blip_on_second_check_in)
    out = await restore(habits_user, habit_id)
    assert out["error"] == "restore_failed" and out["failed"][0]["id"] == habit_id
    # Not half back: the habit went again, and its days are still in the trash.
    assert await stored(habit_id) is None
    item = await TrashItem.find_one(TrashItem.item_id == habit_id)
    assert item is not None and len(item.extra["days"]) == 3

    monkeypatch.setattr(ScopedRepo, "insert", real_insert)
    again = await restore(habits_user, habit_id)
    assert again["restored"][0]["id"] == habit_id and again["restored"][0]["check_ins"] == 3
    assert await stored(habit_id) == before and await checkin_days(habit_id) == days
    assert await TrashItem.find_one(TrashItem.item_id == habit_id) is None
