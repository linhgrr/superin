import asyncio
import sys
from datetime import UTC, date, datetime, timedelta

import pytest

from server.agent.dispatch import dispatch
from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"
TODAY = date(2026, 10, 5)


def models():
    return sys.modules["superin_apps.habits.service.models"]


@pytest.fixture
def tools(habits_client, monkeypatch):
    """The plugin's tools module, with the user's today pinned to TODAY whenever a zone is known."""
    module = sys.modules["superin_apps.habits.service.tools"]
    monkeypatch.setattr(module, "_today", lambda ctx: TODAY if ctx.timezone else None)
    return module


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="habits", timezone=timezone)


async def test_check_in_by_name_creates_the_habit_once_and_another_case_reuses_it(tools, habits_user):
    c = ctx(habits_user)
    first = await tools.habits_check_in(c, name="Drink water")
    card = first.pop("display")
    assert first["created"] is True and first["name"] == "Drink water" and first["streak"] == 1
    assert card == {
        "app_id": "habits",
        "title": "Drink water",
        "params": {
            "habitId": first["id"],
            "day": "2026-10-05",
            "streak": "1",
            "week": "0000001",
            "event": "checked_in",
        },
    }
    again = await tools.habits_check_in(c, name="  drink WATER ")
    assert again["created"] is False and again["id"] == first["id"]
    assert len(await tools.habits_list(c)) == 1


async def test_check_in_by_id_twice_on_one_day_is_one_check_in(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    await tools.habits_check_in(c, habit_id=habit["id"])
    again = await tools.habits_check_in(c, habit_id=habit["id"])
    assert again["streak"] == 1 and again["created"] is False
    assert await models().CheckIn.find_all().count() == 1


async def test_a_past_check_in_anchors_the_card_at_that_day(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    out = await tools.habits_check_in(c, habit_id=habit["id"], day=TODAY - timedelta(days=1))
    assert out["display"]["params"] | {"habitId": "-"} == {
        "habitId": "-",
        "day": "2026-10-04",
        "streak": "1",
        "week": "0000001",
        "event": "checked_in",
    }
    assert out["checked_today"] is False and out["week"] == [False] * 5 + [True, False]


async def test_a_day_outside_the_window_is_refused(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    for day in (TODAY - timedelta(days=7), TODAY + timedelta(days=1)):
        assert await tools.habits_check_in(c, habit_id=habit["id"], day=day) == {"error": "bad_day"}
        assert await tools.habits_undo_check_in(c, habit["id"], day=day) == {"error": "bad_day"}


async def test_without_a_zone_only_delete_works(tools, habits_user):
    habit = await tools.habits_create(ctx(habits_user), name="Read")
    no_zone = ctx(habits_user, timezone=None)
    assert await tools.habits_list(no_zone) == {"error": "timezone_unknown"}
    assert await tools.habits_create(no_zone, name="Run") == {"error": "timezone_unknown"}
    assert await tools.habits_check_in(no_zone, habit_id=habit["id"], day=TODAY) == {"error": "timezone_unknown"}
    assert await tools.habits_undo_check_in(no_zone, habit["id"]) == {"error": "timezone_unknown"}
    assert await tools.habits_delete(no_zone, habit["id"]) == {"deleted": habit["id"]}


async def test_undo_removes_the_check_in_and_recomputes_the_streak(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    for days_back in (2, 1, 0):
        await tools.habits_check_in(c, habit_id=habit["id"], day=TODAY - timedelta(days=days_back))
    out = await tools.habits_undo_check_in(c, habit["id"])
    assert out["streak"] == 2 and out["checked_today"] is False and out["day"] == "2026-10-05"
    assert "display" not in out


async def test_create_cards_a_new_habit_and_returns_an_existing_one_unchanged(tools, habits_user):
    c = ctx(habits_user)
    out = await tools.habits_create(c, name="Meditate")
    card = out.pop("display")
    assert out["created"] is True and out["streak"] == 0
    assert card["params"] == {
        "habitId": out["id"],
        "day": "2026-10-05",
        "streak": "0",
        "week": "0000000",
        "event": "created",
    }
    again = await tools.habits_create(c, name="meditate")
    assert again["created"] is False and again["id"] == out["id"] and "display" not in again


async def test_fifty_habits_is_the_limit_for_create_and_for_check_in_by_name(tools, habits_user):
    repo = AppContext(user_id=habits_user).repo(models().Habit)
    for i in range(50):
        await repo.insert(name=f"Habit {i}")
    c = ctx(habits_user)
    assert await tools.habits_create(c, name="One more") == {"error": "limit_reached"}
    assert await tools.habits_check_in(c, name="One more") == {"error": "limit_reached"}
    assert (await tools.habits_check_in(c, name="habit 7"))["created"] is False


async def test_unknown_ids_and_a_call_with_no_habit_say_so(tools, habits_user):
    c = ctx(habits_user)
    assert await tools.habits_check_in(c, habit_id="0" * 24) == {"error": "not_found"}
    assert await tools.habits_check_in(c, habit_id="garbage") == {"error": "not_found"}
    assert await tools.habits_undo_check_in(c, "0" * 24) == {"error": "not_found"}
    assert await tools.habits_delete(c, "0" * 24) == {"error": "not_found"}
    assert await tools.habits_check_in(c) == {"error": "habit_id_or_name_required"}


async def test_delete_takes_the_history_with_it(tools, habits_user):
    c = ctx(habits_user)
    out = await tools.habits_check_in(c, name="Read")
    # Another spelling of the same id: the cascade and the answer use the stored one.
    assert await tools.habits_delete(c, out["id"].upper()) == {"deleted": out["id"]}
    assert await tools.habits_list(c) == []
    assert await models().CheckIn.find_all().count() == 0


async def test_another_users_tools_cannot_touch_my_habit(tools, habits_user):
    mine = await tools.habits_check_in(ctx(habits_user), name="Read")
    other = ctx("someone-else")
    assert await tools.habits_list(other) == []
    assert await tools.habits_check_in(other, habit_id=mine["id"]) == {"error": "not_found"}
    assert await tools.habits_undo_check_in(other, mine["id"]) == {"error": "not_found"}
    assert await tools.habits_delete(other, mine["id"]) == {"error": "not_found"}
    # Their "read" is a habit of their own, not a match on mine.
    theirs = await tools.habits_check_in(other, name="read")
    assert theirs["created"] is True and theirs["id"] != mine["id"]


async def test_two_concurrent_check_ins_leave_one_row(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    first, second = await asyncio.gather(
        tools.habits_check_in(c, habit_id=habit["id"]),
        tools.habits_check_in(c, habit_id=habit["id"]),
    )
    assert first["streak"] == second["streak"] == 1
    assert await models().CheckIn.find_all().count() == 1


async def test_today_is_the_zones_date_not_utcs(habits_client, monkeypatch):
    # 2026-10-31 17:30 UTC is already 2026-11-01 00:30 in Ho Chi Minh City.
    module = sys.modules["superin_apps.habits.service.tools"]

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 31, 17, 30, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(module, "datetime", Frozen)
    assert module._today(ctx("u")) == date(2026, 11, 1)
    assert module._today(ctx("u", timezone=None)) is None


@pytest.mark.parametrize("args", [{"name": ""}, {"name": "   "}, {"name": "x" * 81}, {"day": "2026-13-01"}])
async def test_dispatch_rejects_what_rest_rejects(tools, habits_user, args):
    result = await dispatch(tools.habits_check_in.__tool__, ctx(habits_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_check_in_description_steers_the_model_to_the_list(tools):
    description = tools.habits_check_in.__tool__.description
    assert "Call habits.list first" in description and "pass name only when none matches" in description


async def test_five_tools_registered(habits_client):
    names = {t["name"] for t in (await habits_client.get("/v1/debug/tools")).json()}
    assert {"habits.list", "habits.create", "habits.check_in", "habits.undo_check_in", "habits.delete"} <= names
