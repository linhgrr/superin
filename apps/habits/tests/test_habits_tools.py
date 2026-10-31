import asyncio
import sys
from datetime import UTC, date, datetime, timedelta

import pytest

from server.agent.dispatch import dispatch
from server.sdk import CONFIRM_HINT, AppContext, not_found
from server.tests.confirming import confirmed, in_chat, refusals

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


async def test_check_in_by_id_cards_the_check_in(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Drink water")
    first = await tools.habits_check_in(c, habit_id=habit["id"])
    card = first.pop("display")
    # check_in can no longer create, so its answer says nothing about creating (plan ruling 9).
    assert first["name"] == "Drink water" and first["streak"] == 1 and "created" not in first
    assert card == {
        "app_id": "habits",
        "title": "Drink water",
        "params": {
            "habitId": habit["id"],
            "day": "2026-10-05",
            "streak": "1",
            "week": "0000001",
            "week_paused": "0000000",
            "event": "checked_in",
        },
    }


async def test_check_in_by_id_twice_on_one_day_is_one_check_in(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    await tools.habits_check_in(c, habit_id=habit["id"])
    again = await tools.habits_check_in(c, habit_id=habit["id"])
    assert again["streak"] == 1 and "created" not in again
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
        "week_paused": "0000000",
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
    assert await confirmed(tools.habits_delete, no_zone, habit["id"]) == {"deleted": habit["id"]}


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
        "week_paused": "0000000",
        "event": "created",
    }
    again = await tools.habits_create(c, name="meditate")
    assert again["created"] is False and again["id"] == out["id"] and "display" not in again


async def test_create_finds_doc_sach_as_doc_sach(tools, habits_user):
    # The create guard folds (tool contract v2 §3.3): Vietnamese marks, case and spacing do not count.
    c = ctx(habits_user)
    first = await tools.habits_create(c, name="Đọc sách")
    again = await tools.habits_create(c, name="  doc   SACH ")
    assert again["created"] is False and again["id"] == first["id"] and "display" not in again
    # Never fuzzy: another word is another habit.
    assert (await tools.habits_create(c, name="Đọc báo"))["created"] is True
    assert [h["name"] for h in (await tools.habits_list(c))["habits"]] == ["Đọc sách", "Đọc báo"]


async def test_create_keeps_two_marked_words_apart(tools, habits_user):
    c = ctx(habits_user)
    await tools.habits_create(c, name="Ăn cá")
    assert (await tools.habits_create(c, name="Ăn cà"))["created"] is True
    assert [h["name"] for h in (await tools.habits_list(c))["habits"]] == ["Ăn cá", "Ăn cà"]


async def test_fifty_habits_is_the_limit_for_create(tools, habits_user):
    repo = AppContext(user_id=habits_user).repo(models().Habit)
    for i in range(50):
        await repo.insert(name=f"Habit {i}")
    c = ctx(habits_user)
    assert await tools.habits_create(c, name="One more") == {"error": "limit_reached"}
    # At the cap, a name the user already tracks is still found, not refused.
    assert (await tools.habits_create(c, name="habit 7"))["created"] is False


async def test_a_habit_miss_lists_every_habit(tools, habits_user):
    c = ctx(habits_user)
    read = await tools.habits_create(c, name="Read")
    run = await tools.habits_create(c, name="Run")
    expected = not_found("habit", [{"id": read["id"], "name": "Read"}, {"id": run["id"], "name": "Run"}])
    # A missing id, a malformed one and a name all answer alike, and nothing is written.
    for wrong in ("0" * 24, "garbage", "Read"):
        assert await tools.habits_check_in(c, habit_id=wrong) == expected
        assert await tools.habits_undo_check_in(c, wrong) == expected
        assert await tools.habits_delete(c, wrong) == expected
    assert [h["checked_today"] for h in (await tools.habits_list(c))["habits"]] == [False, False]


async def test_check_in_requires_an_id_and_never_creates(tools, habits_user):
    c = ctx(habits_user)
    for args in ({}, {"name": "Read"}):
        result = await dispatch(tools.habits_check_in.__tool__, c, args)
        assert result.ok is False and result.error_code == "tool_invalid_arguments"
    assert tools.habits_check_in.__tool__.params_schema["required"] == ["habit_id"]
    assert "name" not in tools.habits_check_in.__tool__.params_schema["properties"]
    assert (await tools.habits_list(c))["habits"] == []


async def test_delete_takes_the_history_with_it(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    await tools.habits_check_in(c, habit_id=habit["id"])
    # Another spelling of the same id: the cascade and the answer use the stored one.
    assert await confirmed(tools.habits_delete, c, habit["id"].upper()) == {"deleted": habit["id"]}
    assert (await tools.habits_list(c))["habits"] == []
    assert await models().CheckIn.find_all().count() == 0


async def test_another_users_tools_cannot_touch_my_habit(tools, habits_user):
    mine = await tools.habits_create(ctx(habits_user), name="Read")
    await tools.habits_check_in(ctx(habits_user), habit_id=mine["id"])
    other = ctx("someone-else")
    assert (await tools.habits_list(other))["habits"] == []
    assert await tools.habits_check_in(other, habit_id=mine["id"]) == not_found("habit", [])
    assert await tools.habits_undo_check_in(other, mine["id"]) == not_found("habit", [])
    assert await tools.habits_delete(other, mine["id"]) == not_found("habit", [])
    # Their "read" is a habit of their own, not a match on mine.
    theirs = await tools.habits_create(other, name="read")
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


@pytest.mark.parametrize(
    ("name", "args"),
    [
        ("habits_create", {"name": ""}),
        ("habits_create", {"name": "   "}),
        ("habits_create", {"name": "x" * 81}),
        ("habits_check_in", {"habit_id": "a" * 24, "day": "2026-13-01"}),
        ("habits_update", {"habit_id": "a" * 24, "name": "   "}),
        ("habits_update", {"habit_id": "a" * 24, "name": "x" * 81}),
    ],
)
async def test_dispatch_rejects_what_rest_rejects(tools, habits_user, name, args):
    result = await dispatch(getattr(tools, name).__tool__, ctx(habits_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_check_in_description_takes_an_id_and_sends_new_habits_to_create(tools):
    description = tools.habits_check_in.__tool__.description
    assert "habit_id is the id from 'Your data' (or habits.list)" in description and "call habits.create" in description
    assert "not_found" in description and "pass name" not in description
    for t in tools.TOOLS:
        assert t.__tool__.description.isascii()


async def test_five_tools_registered(habits_client):
    names = {t["name"] for t in (await habits_client.get("/v1/debug/tools")).json()}
    assert {"habits.list", "habits.create", "habits.check_in", "habits.undo_check_in", "habits.delete"} <= names


async def test_delete_asks_first_with_the_habit_and_refuses_a_bad_token(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    asked = await tools.habits_delete(in_chat(c, "t1"), habit["id"])
    assert (asked["error"], asked["target"], asked["hint"]) == (
        "confirm_needed",
        {"id": habit["id"], "name": "Read"},
        CONFIRM_HINT,
    )
    assert [r["error"] for r in await refusals(tools.habits_delete, c, habit["id"])] == ["confirm_needed"] * 2
    assert [h["name"] for h in (await tools.habits_list(c))["habits"]] == ["Read"]


async def test_update_renames_a_habit_and_keeps_its_check_ins_and_streak(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    await tools.habits_check_in(c, habit_id=habit["id"], day=TODAY - timedelta(days=1))
    await tools.habits_check_in(c, habit_id=habit["id"])

    out = await tools.habits_update(c, habit_id=habit["id"], name="Read books")

    card = out.pop("display")
    assert out == {
        "id": habit["id"],
        "name": "Read books",
        "streak": 2,
        "checked_today": True,
        "week": [False] * 5 + [True, True],
        "paused": False,
        "resume_on": None,
        "week_paused": [False] * 7,
    }
    assert card == {
        "app_id": "habits",
        "title": "Read books",
        "params": {
            "habitId": habit["id"],
            "day": "2026-10-05",
            "streak": "2",
            "week": "0000011",
            "week_paused": "0000000",
            "event": "renamed",
        },
    }
    assert await models().CheckIn.find_all().count() == 2
    assert [h["name"] for h in (await tools.habits_list(c))["habits"]] == ["Read books"]


async def test_update_to_another_habits_name_answers_exists(tools, habits_user):
    c = ctx(habits_user)
    read = await tools.habits_create(c, name="Đọc sách")
    run = await tools.habits_create(c, name="Run")

    out = await tools.habits_update(c, habit_id=run["id"], name="doc  SACH")

    assert (out["error"], out["entity"], out["id"], out["name"]) == ("exists", "habit", read["id"], "Đọc sách")
    assert "Another habit already has that name" in out["hint"]
    assert [h["name"] for h in (await tools.habits_list(c))["habits"]] == ["Đọc sách", "Run"]


async def test_update_may_respell_a_habits_own_name(tools, habits_user):
    """Fable gate 2a item 6: the twin guard looks at another habit, never the habit itself."""
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="chay bo")

    out = await tools.habits_update(c, habit_id=habit["id"], name="Chạy bộ")

    assert (out["id"], out["name"]) == (habit["id"], "Chạy bộ")


async def test_update_answers_errors_as_data(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    assert await tools.habits_update(c, habit_id=habit["id"]) == {"error": "nothing_to_change"}
    assert await tools.habits_update(ctx(habits_user, None), habit_id=habit["id"], name="X") == {
        "error": "timezone_unknown"
    }
    expected = not_found("habit", [{"id": habit["id"], "name": "Read"}])
    for wrong in ("0" * 24, "garbage", "Read"):
        assert await tools.habits_update(c, habit_id=wrong, name="Write") == expected
    assert await tools.habits_update(ctx("someone-else"), habit_id=habit["id"], name="X") == not_found("habit", [])
    assert [h["name"] for h in (await tools.habits_list(c))["habits"]] == ["Read"]


async def test_the_habit_tools_point_to_update_for_a_rename(tools, habits_client):
    update = tools.habits_update.__tool__.description
    for phrase in (
        "habit_id is the id from 'Your data' (or habits.list)",
        "keeps its check-ins and streak",
        "nothing_to_change",
        "exists",
        "timezone_unknown",
        "not_found lists every habit as candidates",
    ):
        assert phrase in update, phrase
    assert update.startswith("Rename, pause or resume")
    for phrase in (
        "paused=true pauses the habit from today: on paused days the streak neither grows nor breaks, and check-ins"
        " still count.",
        "resume_on (YYYY-MM-DD, after today) is the first day back: 'pause running this week' means next Monday;"
        " work it out from today's date and name it in the reply.",
        "Without resume_on it stays paused until the user resumes.",
        "paused=true on an already paused habit without resume_on makes it open-ended",
        "paused=false resumes today.",
        "resume_on alone moves the day back.",
        "not_paused means the habit is not paused.",
        "invalid_resume_on means resume_on is not after today, or came with paused=false.",
    ):
        assert phrase in update, phrase
    assert "To rename, pause or resume a habit the user already tracks use habits.update with its id." in (
        tools.habits_create.__tool__.description
    )
    assert (
        "If the user wants a break for a while, use habits.update with paused=true instead: it keeps the streak."
        in tools.habits_delete.__tool__.description
    )
    listing = tools.habits_list.__tool__.description
    assert "paused" in listing and "resume_on" in listing and "week_paused" in listing
    assert update.isascii()
    for name in ("habits_create", "habits_list"):
        assert "habits.update" in getattr(tools, name).__tool__.description, name
    names = {t["name"] for t in (await habits_client.get("/v1/debug/tools")).json()}
    assert "habits.update" in names


# Pausing (plan 2c) -------------------------------------------------------------------------------------------------


async def test_update_pauses_and_cards_it(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Run")
    await tools.habits_check_in(c, habit_id=habit["id"], day=TODAY - timedelta(days=1))

    out = await tools.habits_update(c, habit_id=habit["id"], paused=True)

    card = out.pop("display")
    assert (out["paused"], out["resume_on"], out["streak"]) == (True, None, 1)
    assert out["week_paused"] == [False] * 6 + [True]
    assert card["params"] == {
        "habitId": habit["id"],
        "day": "2026-10-05",
        "streak": "1",
        "week": "0000010",
        "week_paused": "0000001",
        "event": "paused",
    }
    listed = (await tools.habits_list(c))["habits"]
    assert (listed[0]["paused"], listed[0]["resume_on"], listed[0]["week_paused"][-1]) == (True, None, True)


async def test_update_pauses_until_resume_on_and_moves_it(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Run")
    out = await tools.habits_update(c, habit_id=habit["id"], paused=True, resume_on=date(2026, 10, 12))
    assert (out["paused"], out["resume_on"]) == (True, "2026-10-12")
    moved = await tools.habits_update(c, habit_id=habit["id"], resume_on=date(2026, 10, 9))
    # Still paused: the card says so.
    assert (moved["resume_on"], moved["display"]["params"]["event"]) == ("2026-10-09", "paused")
    opened = await tools.habits_update(c, habit_id=habit["id"], paused=True)
    assert (opened["paused"], opened["resume_on"]) == (True, None)


async def test_update_resumes_and_cards_it(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Run")
    await tools.habits_update(c, habit_id=habit["id"], paused=True)
    out = await tools.habits_update(c, habit_id=habit["id"], paused=False)
    assert (out["paused"], out["week_paused"]) == (False, [False] * 7)
    assert out["display"]["params"]["event"] == "resumed"


async def test_update_answers_pause_errors_as_data_and_changes_nothing(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Run")
    assert await tools.habits_update(c, habit_id=habit["id"], paused=False) == {"error": "not_paused"}
    # Fable gate 2c item 10: resume_on alone with no pause.
    assert await tools.habits_update(c, habit_id=habit["id"], resume_on=date(2026, 10, 9)) == {"error": "not_paused"}
    for paused, resume_on in ((True, TODAY), (False, date(2026, 10, 9))):
        out = await tools.habits_update(c, habit_id=habit["id"], name="Jog", paused=paused, resume_on=resume_on)
        assert out == {"error": "invalid_resume_on"}
    assert await tools.habits_update(c, habit_id=habit["id"], name="Jog", paused=False) == {"error": "not_paused"}
    [row] = (await tools.habits_list(c))["habits"]
    assert (row["name"], row["paused"]) == ("Run", False)
    assert await tools.habits_update(ctx(habits_user, None), habit_id=habit["id"], paused=True) == {
        "error": "timezone_unknown"
    }
    expected = not_found("habit", [{"id": habit["id"], "name": "Run"}])
    assert await tools.habits_update(c, habit_id="0" * 24, paused=True) == expected


async def test_update_renames_and_pauses_together(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Run")
    out = await tools.habits_update(c, habit_id=habit["id"], name="Run 5k", paused=True)
    assert (out["name"], out["paused"], out["display"]["params"]["event"]) == ("Run 5k", True, "paused")
    assert out["display"]["title"] == "Run 5k"


async def test_a_twin_name_with_a_pause_changes_nothing(tools, habits_user):
    c = ctx(habits_user)
    await tools.habits_create(c, name="Read")
    run = await tools.habits_create(c, name="Run")
    out = await tools.habits_update(c, habit_id=run["id"], name="read", paused=True)
    assert out["error"] == "exists"
    assert [(h["name"], h["paused"]) for h in (await tools.habits_list(c))["habits"]] == [
        ("Read", False),
        ("Run", False),
    ]


async def test_dispatch_rejects_a_bad_resume_on(tools, habits_user):
    args = {"habit_id": "a" * 24, "resume_on": "2026-13-01"}
    result = await dispatch(tools.habits_update.__tool__, ctx(habits_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def _seed(habits_user, name, days, created_at=None):
    """A habit with check-ins on these days, written straight to the collections (the tools only reach back a week)."""
    m = models()
    extra = {"created_at": created_at} if created_at else {}
    habit = await m.Habit(user_id=habits_user, name=name, **extra).insert()
    for d in days:
        await m.CheckIn(user_id=habits_user, habit_id=str(habit.id), day=d).insert()
    return habit


async def test_list_rows_carry_the_stored_best_and_checkins(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, "Run")
    for back in (2, 1, 0):
        await tools.habits_check_in(c, habit["id"], TODAY - timedelta(days=back))

    [row] = (await tools.habits_list(c))["habits"]

    assert (row["best"], row["checkins"], row["streak"]) == (3, 3, 3)
    assert "total" not in row


async def test_stats_defaults_to_the_last_30_days_with_months_and_days(tools, habits_user):
    c = ctx(habits_user)
    days = [date(2026, 9, 10), date(2026, 9, 20), date(2026, 10, 1), date(2026, 10, 5), date(2026, 8, 1)]
    habit = await _seed(habits_user, "Chạy bộ", days)

    out = await tools.habits_stats(c, str(habit.id))

    assert (out["from_day"], out["to_day"]) == ("2026-09-06", "2026-10-05")
    assert (out["count"], out["days_in_range"], out["paused_days"], out["checkins"]) == (4, 30, 0, 5)
    assert out["months"] == [{"month": "2026-09", "count": 2}, {"month": "2026-10", "count": 2}]
    assert out["days"] == ["2026-09-10", "2026-09-20", "2026-10-01", "2026-10-05"]
    assert (out["id"], out["name"]) == (str(habit.id), "Chạy bộ")


async def test_stats_best_is_recomputed_over_every_check_in_and_the_pauses(tools, habits_user):
    c = ctx(habits_user)
    run = [date(2026, 3, d) for d in range(1, 10)]  # a 9-day run long before the range
    habit = await _seed(habits_user, "Read", [*run, date(2026, 10, 4), date(2026, 10, 5)])
    # A pause added after the last check-in is read fresh, not from the stored counters (which are still 0).
    out = await tools.habits_stats(c, str(habit.id), date(2026, 10, 1), date(2026, 10, 5))

    assert (out["best"], out["checkins"], out["count"]) == (9, 11, 2)
    assert ((await tools.habits_list(c))["habits"])[0]["best"] == 0  # the stored counter, never recomputed here


async def test_stats_counts_paused_days_and_zero_months_and_hides_days_on_a_long_range(tools, habits_user):
    c = ctx(habits_user)
    habit = await _seed(habits_user, "Swim", [date(2026, 1, 15)])
    await (
        models()
        .Habit.find_one(models().Habit.id == habit.id)
        .update({"$set": {"pauses": [{"start": datetime(2026, 1, 20), "end": datetime(2026, 1, 23)}]}})
    )

    out = await tools.habits_stats(c, str(habit.id), date(2026, 1, 1), date(2026, 4, 1))

    assert out["paused_days"] == 3 and out["days_in_range"] == 91
    assert [m["count"] for m in out["months"]] == [1, 0, 0, 0] and out["months"][0]["month"] == "2026-01"
    assert "days" in out
    long = await tools.habits_stats(c, str(habit.id), date(2026, 1, 1), date(2026, 5, 1))
    assert long["days_in_range"] == 121 and "days" not in long


async def test_stats_tracked_from_is_the_created_day_on_the_users_clock(tools, habits_user):
    c = ctx(habits_user)
    # 18:00 UTC on the 3rd is 01:00 on the 4th in Ho Chi Minh.
    habit = await _seed(habits_user, "Run", [], created_at=datetime(2026, 10, 3, 18, 0, tzinfo=UTC))

    out = await tools.habits_stats(c, str(habit.id))

    assert out["tracked_from"] == "2026-10-04" and out["count"] == 0 and out["best"] == 0


async def test_stats_errors_are_data(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, "Run")
    assert await tools.habits_stats(ctx(habits_user, None), habit["id"]) == {"error": "timezone_unknown"}
    assert (await tools.habits_stats(c, habit["id"], to_day=TODAY))["error"] == "invalid_range"
    assert (await tools.habits_stats(c, habit["id"], date(2026, 10, 6), date(2026, 10, 1)))["reason"] == (
        "from_day is after to_day"
    )
    miss = await tools.habits_stats(c, "0" * 24)
    assert miss["error"] == "not_found" and [x["id"] for x in miss["candidates"]] == [habit["id"]]


async def test_stats_description_meets_the_standard(tools):
    description = tools.habits_stats.__tool__.description
    assert description.isascii() and tools.habits_stats.__tool__.read_only
    for phrase in (
        "how many times this month",
        "longest streak",
        "September",
        "'Your data' (or habits.list)",
        "not_found",
    ):
        assert phrase in description
    assert "habits.stats" in tools.habits_list.__tool__.description


async def test_stats_counts_no_day_after_today_when_to_day_is_ahead(tools, habits_user):
    c = ctx(habits_user)
    today = TODAY
    habit = await _seed(habits_user, "Read", [today - timedelta(days=1)])
    await tools.habits_update(c, str(habit.id), paused=True)

    out = await tools.habits_stats(c, str(habit.id), today - timedelta(days=5), today + timedelta(days=10))

    assert (out["days_in_range"], out["paused_days"], out["to_day"]) == (6, 1, str(today + timedelta(days=10)))
