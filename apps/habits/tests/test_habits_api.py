import asyncio
import sys
from datetime import date

import pytest

from server.sdk import AppContext
from server.tests.conftest import auth_headers

BASE = "/v1/apps/habits/habits"
TODAY = {"today": "2026-10-05"}


def models():
    return sys.modules["superin_apps.habits.service.models"]


async def new_habit(client, name: str = "Read") -> dict:
    resp = await client.post(BASE, json={"name": name}, params=TODAY)
    assert resp.status_code == 201, resp.text
    return resp.json()


async def check(client, habit_id: str, day: str) -> dict:
    resp = await client.put(f"{BASE}/{habit_id}/checkins/{day}", params=TODAY)
    assert resp.status_code == 200, resp.text
    return resp.json()


async def test_a_new_habit_has_no_streak_and_the_list_is_in_creation_order(habits_client):
    read = await new_habit(habits_client, "  Read  ")
    assert read == {"id": read["id"], "name": "Read", "streak": 0, "checked_today": False, "week": [False] * 7}
    water = await new_habit(habits_client, "Drink water")
    listed = (await habits_client.get(BASE, params=TODAY)).json()
    assert [h["id"] for h in listed] == [read["id"], water["id"]]


async def test_a_check_in_today_starts_a_streak_and_a_second_one_changes_nothing(habits_client):
    habit = await new_habit(habits_client)
    first = await check(habits_client, habit["id"], "2026-10-05")
    assert first["streak"] == 1 and first["checked_today"] is True
    assert first["week"] == [False] * 6 + [True]
    assert await check(habits_client, habit["id"], "2026-10-05") == first
    stats = (await habits_client.get(f"{BASE}/{habit['id']}/stats", params=TODAY)).json()
    assert stats == {"streak": 1, "best_streak": 1, "total": 1, "days": ["2026-10-05"]}


async def test_two_concurrent_check_ins_leave_one_row(habits_client):
    habit = await new_habit(habits_client)
    url = f"{BASE}/{habit['id']}/checkins/2026-10-05"
    first, second = await asyncio.gather(habits_client.put(url, params=TODAY), habits_client.put(url, params=TODAY))
    assert first.status_code == second.status_code == 200
    assert await models().CheckIn.find_all().count() == 1


async def test_a_streak_that_ended_yesterday_is_alive_today_and_gone_the_day_after(habits_client):
    habit = await new_habit(habits_client)
    await check(habits_client, habit["id"], "2026-10-03")
    await check(habits_client, habit["id"], "2026-10-04")
    today = (await habits_client.get(BASE, params=TODAY)).json()[0]
    assert today["streak"] == 2 and today["checked_today"] is False
    assert today["week"] == [False, False, False, False, True, True, False]
    tomorrow = (await habits_client.get(BASE, params={"today": "2026-10-06"})).json()[0]
    assert tomorrow["streak"] == 0


async def test_undoing_a_middle_day_splits_the_run(habits_client):
    habit = await new_habit(habits_client)
    for day in ("2026-10-03", "2026-10-04", "2026-10-05"):
        await check(habits_client, habit["id"], day)
    undone = await habits_client.delete(f"{BASE}/{habit['id']}/checkins/2026-10-04", params=TODAY)
    assert undone.status_code == 200
    assert undone.json()["streak"] == 1 and undone.json()["week"][-3:] == [True, False, True]
    stats = (await habits_client.get(f"{BASE}/{habit['id']}/stats", params=TODAY)).json()
    assert stats == {"streak": 1, "best_streak": 1, "total": 2, "days": ["2026-10-03", "2026-10-05"]}


@pytest.mark.parametrize(("day", "status"), [("2026-09-29", 200), ("2026-09-28", 422), ("2026-10-06", 422)])
async def test_a_check_in_lands_only_in_the_last_seven_days(habits_client, day, status):
    habit = await new_habit(habits_client)
    for method in (habits_client.put, habits_client.delete):
        resp = await method(f"{BASE}/{habit['id']}/checkins/{day}", params=TODAY)
        assert resp.status_code == status
        if status == 422:
            assert resp.json()["error"]["code"] == "habits_bad_day"


@pytest.mark.parametrize(
    ("today", "status"), [("2026-10-04", 200), ("2026-10-06", 200), ("2026-10-03", 422), ("2026-10-07", 422)]
)
async def test_the_clients_today_must_be_within_a_day_of_the_servers(habits_client, today, status):
    resp = await habits_client.get(BASE, params={"today": today})
    assert resp.status_code == status
    if status == 422:
        assert resp.json()["error"]["code"] == "habits_bad_day"


async def test_today_is_required(habits_client):
    assert (await habits_client.get(BASE)).status_code == 422


async def test_at_most_fifty_habits(habits_client, habits_user):
    repo = AppContext(user_id=habits_user).repo(models().Habit)
    for i in range(50):
        await repo.insert(name=f"Habit {i}")
    full = await habits_client.post(BASE, json={"name": "One more"}, params=TODAY)
    assert full.status_code == 409 and full.json()["error"]["code"] == "habits_limit_reached"
    assert len((await habits_client.get(BASE, params=TODAY)).json()) == 50


@pytest.mark.parametrize("name", ["", "   ", "x" * 81])
async def test_a_name_is_one_to_eighty_characters(habits_client, name):
    assert (await habits_client.post(BASE, json={"name": name}, params=TODAY)).status_code == 422


async def test_a_rename_keeps_the_streak(habits_client):
    habit = await new_habit(habits_client)
    await check(habits_client, habit["id"], "2026-10-05")
    renamed = await habits_client.patch(f"{BASE}/{habit['id']}", json={"name": "Read 20 minutes"}, params=TODAY)
    assert renamed.status_code == 200
    assert renamed.json()["name"] == "Read 20 minutes" and renamed.json()["streak"] == 1


async def test_unknown_or_malformed_ids_are_404(habits_client):
    for habit_id in ("0" * 24, "nope"):
        assert (await habits_client.patch(f"{BASE}/{habit_id}", json={"name": "x"}, params=TODAY)).status_code == 404
        assert (await habits_client.delete(f"{BASE}/{habit_id}")).status_code == 404
        assert (await habits_client.get(f"{BASE}/{habit_id}/stats", params=TODAY)).status_code == 404
        resp = await habits_client.put(f"{BASE}/{habit_id}/checkins/2026-10-05", params=TODAY)
        assert resp.status_code == 404 and resp.json()["error"]["code"] == "habits_not_found"


async def test_deleting_a_habit_deletes_its_check_ins(habits_client):
    keep = await new_habit(habits_client, "Keep")
    drop = await new_habit(habits_client, "Drop")
    for habit in (keep, drop):
        await check(habits_client, habit["id"], "2026-10-05")
    assert (await habits_client.delete(f"{BASE}/{drop['id']}")).status_code == 204
    checkins = await models().CheckIn.find_all().to_list()
    assert [c.habit_id for c in checkins] == [keep["id"]]
    assert [h["id"] for h in (await habits_client.get(BASE, params=TODAY)).json()] == [keep["id"]]


async def test_stats_hold_only_the_last_84_days(habits_client, habits_user):
    habit = await new_habit(habits_client)
    repo = AppContext(user_id=habits_user).repo(models().CheckIn)
    # Older than the 7-day window, so written straight to the collection, as history would be.
    await repo.insert(habit_id=habit["id"], day=date(2026, 7, 13))  # today - 84
    await repo.insert(habit_id=habit["id"], day=date(2026, 7, 14))  # today - 83
    await check(habits_client, habit["id"], "2026-10-05")  # recomputes from every stored day
    stats = (await habits_client.get(f"{BASE}/{habit['id']}/stats", params=TODAY)).json()
    assert stats["days"] == ["2026-07-14", "2026-10-05"]
    assert (stats["streak"], stats["best_streak"], stats["total"]) == (1, 2, 3)


async def test_users_never_see_or_touch_each_others_habits(habits_client, installed_user):
    habit = await new_habit(habits_client)
    await check(habits_client, habit["id"], "2026-10-05")
    other = await installed_user("dev-habits-other")
    assert (await habits_client.get(BASE, params=TODAY, headers=other)).json() == []
    url = f"{BASE}/{habit['id']}"
    assert (await habits_client.get(f"{url}/stats", params=TODAY, headers=other)).status_code == 404
    assert (await habits_client.patch(url, json={"name": "x"}, params=TODAY, headers=other)).status_code == 404
    assert (await habits_client.put(f"{url}/checkins/2026-10-04", params=TODAY, headers=other)).status_code == 404
    assert (await habits_client.delete(f"{url}/checkins/2026-10-05", params=TODAY, headers=other)).status_code == 404
    assert (await habits_client.delete(url, headers=other)).status_code == 404
    mine = (await habits_client.get(BASE, params=TODAY)).json()
    assert [(h["name"], h["streak"]) for h in mine] == [("Read", 1)]


async def test_routes_require_install(habits_client):
    resp = await habits_client.get(BASE, params=TODAY, headers=auth_headers(user_id="dev-nobody"))
    assert resp.status_code == 403


async def test_the_schema_is_one_plain_model_per_shape(habits_client):
    # What codegen reads (Task 3): no -Input/-Output split, and the week is a list of booleans.
    schemas = (await habits_client.get("/openapi.json")).json()["components"]["schemas"]
    assert {"HabitIn", "HabitSummary", "HabitStats"} <= set(schemas)
    assert not [name for name in schemas if name.startswith("Habit") and "-" in name]
    assert schemas["HabitSummary"]["properties"]["week"]["items"] == {"type": "boolean"}
