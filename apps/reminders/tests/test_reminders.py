import sys
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

from server import schedules
from server.models import ScheduledJob
from server.schedules import fire_due
from server.sdk import CONFIRM_HINT, HINTS, AppContext, not_found, utc_now
from server.tests.confirming import check_deletes_a_set, confirmed, in_chat, refusals
from server.tests.conftest import auth_headers

BASE = "/v1/apps/reminders/reminders"
TZ = "Asia/Ho_Chi_Minh"


def _tools():
    return sys.modules["superin_apps.reminders.service.tools"]


def _ctx(timezone: str | None = TZ) -> AppContext:
    return AppContext(user_id="r1", app_id="reminders", timezone=timezone)


def _daily_body(text="Đi tắm"):
    return {"text": text, "repeat": {"every": "day", "time": "07:00", "start": "2026-01-01", "tz": TZ}}


async def test_create_list_update_delete_a_repeating_reminder(reminders_client):
    created = await reminders_client.post(BASE, json=_daily_body())
    assert created.status_code == 201
    reminder = created.json()
    assert reminder["text"] == "Đi tắm"
    assert reminder["repeat"]["every"] == "day"
    assert reminder["at"] is None

    listed = (await reminders_client.get(BASE)).json()
    assert [item["id"] for item in listed["items"]] == [reminder["id"]]

    updated = await reminders_client.put(f"{BASE}/{reminder['id']}", json=_daily_body("Tắm nước ấm"))
    assert updated.status_code == 200
    assert updated.json()["text"] == "Tắm nước ấm"
    assert await ScheduledJob.find(ScheduledJob.app_id == "reminders").count() == 1

    assert (await reminders_client.delete(f"{BASE}/{reminder['id']}")).status_code == 204
    assert (await reminders_client.get(BASE)).json() == {"items": []}


async def test_a_one_shot_fires_at_its_time(reminders_client):
    at = (utc_now() + timedelta(hours=2)).isoformat()
    created = await reminders_client.post(BASE, json={"text": "Gọi mẹ", "at": at})
    assert created.status_code == 201
    assert created.json()["next_fire_at"] == created.json()["at"]


async def test_bad_bodies_are_validation_errors(reminders_client):
    past = (utc_now() - timedelta(minutes=1)).isoformat()
    for body in (
        {"text": "x", "at": past},
        {"text": "x"},
        {**_daily_body(), "at": (utc_now() + timedelta(hours=1)).isoformat()},
        {"text": "", "at": (utc_now() + timedelta(hours=1)).isoformat()},
        {"text": "x", "repeat": {"every": "day", "time": "07:00", "start": "1999-12-31", "tz": TZ}},
    ):
        response = await reminders_client.post(BASE, json=body)
        assert response.status_code == 422, body
        assert response.json()["error"]["code"] == "validation_error"


async def test_unknown_or_foreign_reminders_are_not_found(reminders_client, reminders_app):
    mine = (await reminders_client.post(BASE, json=_daily_body())).json()
    for method, path in (("put", f"{BASE}/nope"), ("delete", f"{BASE}/nope")):
        kwargs = {"json": _daily_body()} if method == "put" else {}
        response = await getattr(reminders_client, method)(path, **kwargs)
        assert response.status_code == 404
        assert response.json()["error"]["code"] == "reminders_not_found"

    other = {"Authorization": auth_headers("r2")["Authorization"]}
    await reminders_client.post("/v1/store/apps/reminders/install", headers=other)
    assert (await reminders_client.get(BASE, headers=other)).json() == {"items": []}
    assert (await reminders_client.delete(f"{BASE}/{mine['id']}", headers=other)).status_code == 404


async def test_the_tool_adds_a_daily_reminder_in_the_users_timezone(reminders_app):
    result = await _tools().reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    assert result["text"] == "Đi tắm"
    assert result["timezone"] == TZ
    assert result["next_fire_local"].endswith("07:00+07:00")
    assert (result["display"]["app_id"], result["display"]["title"]) == ("reminders", "Đi tắm")
    row = await ScheduledJob.find_one(ScheduledJob.key == result["id"])
    assert (row.type, row.params, row.deliver_late) == ("reminder", {"text": "Đi tắm"}, False)


async def test_the_tool_adds_a_one_shot(reminders_app):
    tomorrow = (datetime.now(ZoneInfo(TZ)) + timedelta(days=1)).date()

    result = await _tools().reminders_add(_ctx(), text="Nộp báo cáo", time="09:00", day=tomorrow)

    assert result["repeat"] is None
    assert result["next_fire_local"] == f"{tomorrow.isoformat()}T09:00+07:00"


async def test_the_tool_returns_errors_as_data(reminders_app, monkeypatch):
    tools = _tools()
    yesterday = date.today() - timedelta(days=1)
    assert await tools.reminders_add(_ctx(), text="x", time="09:00", day=yesterday) == {"error": "time_in_past"}
    assert (await tools.reminders_add(_ctx(), text="x", time="09:00"))["error"] == "invalid_schedule"
    bad_mix = await tools.reminders_add(_ctx(), text="x", time="09:00", every="day", weekdays=[1])
    assert bad_mix["error"] == "invalid_schedule"
    assert (await tools.reminders_add(_ctx(), text="x", time="9h", every="day"))["error"] == "invalid_schedule"
    assert await tools.reminders_add(_ctx(None), text="x", time="09:00", every="day") == {"error": "timezone_unknown"}
    monkeypatch.setattr(schedules, "SCHEDULE_MAX_PER_APP", 0)
    capped = await tools.reminders_add(_ctx(), text="x", time="09:00", every="day")
    assert capped == {"error": "schedule_limit_reached"}
    assert await ScheduledJob.find_all().count() == 0


async def test_the_tool_lists_and_deletes(reminders_app):
    tools = _tools()
    added = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    listed = (await tools.reminders_list(_ctx()))["reminders"]
    assert [item["id"] for item in listed] == [added["id"]]
    assert await confirmed(tools.reminders_delete, _ctx(), reminder_ids=[added["id"]]) == {
        "deleted": [{"id": added["id"], "name": "Đi tắm"}]
    }
    gone = await tools.reminders_delete(_ctx(), reminder_ids=[added["id"]])
    assert gone == not_found("reminder", []) | {"ids": [added["id"]]}


async def test_the_list_is_soonest_first_and_q_reaches_any_reminder(reminders_app):
    tools = _tools()
    # Alphabetical order is the reverse of the fire order here.
    for text, time in (("a late", "20:00"), ("b middle", "12:00"), ("c early", "06:00")):
        await tools.reminders_add(_ctx(), text=text, time=time, every="day")

    listed = await tools.reminders_list(_ctx())
    fires = [r["next_fire_at"] for r in listed["reminders"]]
    assert fires == sorted(fires) and listed["total"] == 3
    only = await tools.reminders_list(_ctx(), q="  MIDDLE ")
    assert [r["text"] for r in only["reminders"]] == ["b middle"] and only["total"] == 1
    none = await tools.reminders_list(_ctx(), q="zzz")
    assert none == {"reminders": [], "total": 0}


async def test_a_reminder_miss_lists_the_first_reminders_by_text_with_a_total(reminders_app):
    tools = _tools()
    for n in range(11):
        await tools.reminders_add(_ctx(), text=f"r {n}", time=f"{7 + n:02d}:00", every="day")
    out = await tools.reminders_delete(_ctx(), reminder_ids=["0" * 24])
    assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "reminder", 11, HINTS["reminder"])
    # The first 10 by text then id (plan ruling 4), the text under name, as the preload lists them.
    listed = sorted((await tools.reminders_list(_ctx()))["reminders"], key=lambda r: (r["text"], r["id"]))
    assert out["candidates"] == [{"id": r.pop("id"), "name": r.pop("text"), **r} for r in listed[:10]]
    assert len((await tools.reminders_list(_ctx()))["reminders"]) == 11
    assert "not_found lists the reminders" in tools.reminders_delete.__tool__.description


async def test_a_due_reminder_is_pushed_with_its_text(reminders_client, reminders_app):
    class FakePush:
        def __init__(self) -> None:
            self.calls: list = []

        async def send_data_to_user(self, user_id, data, *, high_priority=False):
            self.calls.append((user_id, data, high_priority))

    reminders_app.state.push = FakePush()
    at = (utc_now() + timedelta(minutes=1)).isoformat()
    await reminders_client.post(BASE, json={"text": "Uống thuốc", "at": at})

    await fire_due(reminders_app, now=utc_now() + timedelta(minutes=2))

    assert reminders_app.state.push.calls == [
        ("r1", {"text": "Uống thuốc", "type": "reminder", "app_id": "reminders"}, True)
    ]


async def test_the_tool_card_names_the_reminder_and_its_repeat(reminders_app):
    result = await _tools().reminders_add(_ctx(), text="Đi tắm", time="07:00", every="week", weekdays=[0, 2])

    params = result["display"]["params"]
    assert result["display"]["title"] == "Đi tắm"
    assert params["reminderId"] == result["id"]
    assert params["every"] == "week"
    assert params["interval"] == "1"
    assert params["time"] == "07:00"
    assert params["weekdays"] == "0,2"
    assert "monthDay" not in params
    next_fire = datetime.fromisoformat(result["next_fire_at"])
    assert int(params["nextFireAt"]) == int(next_fire.timestamp() * 1000)


async def test_a_one_shot_card_carries_only_its_id_and_moment(reminders_app):
    tomorrow = (datetime.now(ZoneInfo(TZ)) + timedelta(days=1)).date()

    result = await _tools().reminders_add(_ctx(), text="Nộp báo cáo", time="09:00", day=tomorrow)

    assert set(result["display"]["params"]) == {"reminderId", "nextFireAt", "event"}
    assert result["display"]["params"]["event"] == "added"


async def test_a_monthly_card_carries_its_day(reminders_app):
    result = await _tools().reminders_add(_ctx(), text="Đóng tiền nhà", time="08:00", every="month", month_day=5)

    params = result["display"]["params"]
    assert params["monthDay"] == "5"
    assert "weekdays" not in params


async def test_a_deleted_reminder_is_restored_under_its_own_id(reminders_client):
    reminder = (await reminders_client.post(BASE, json=_daily_body())).json()
    assert (await reminders_client.delete(f"{BASE}/{reminder['id']}")).status_code == 204

    restored = await reminders_client.post(f"{BASE}/{reminder['id']}/restore", json=_daily_body())
    assert restored.status_code == 200
    assert restored.json() == reminder
    assert (await reminders_client.get(BASE)).json()["items"] == [reminder]


async def test_restore_replaces_a_live_reminder_and_refuses_a_passed_moment(reminders_client):
    reminder = (await reminders_client.post(BASE, json=_daily_body())).json()

    again = await reminders_client.post(f"{BASE}/{reminder['id']}/restore", json=_daily_body("Tắm nước ấm"))
    assert again.status_code == 200
    assert [item["text"] for item in (await reminders_client.get(BASE)).json()["items"]] == ["Tắm nước ấm"]

    past = (utc_now() - timedelta(minutes=1)).isoformat()
    late = await reminders_client.post(f"{BASE}/{reminder['id']}/restore", json={"text": "x", "at": past})
    assert late.status_code == 422


async def test_restore_takes_only_a_reminder_id(reminders_client):
    response = await reminders_client.post(f"{BASE}/not-a-reminder-id/restore", json=_daily_body())
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "validation_error"


async def test_the_tool_asks_before_deleting_and_refuses_a_bad_token(reminders_app):
    tools = _tools()
    added = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")
    asked = await tools.reminders_delete(in_chat(_ctx(), "t1"), reminder_ids=[added["id"]])
    assert (asked["error"], asked["target"]) == (
        "confirm_needed",
        {"reminders": [{"id": added["id"], "name": "Đi tắm"}]},
    )
    assert asked["hint"] == CONFIRM_HINT
    refused = await refusals(tools.reminders_delete, _ctx(), reminder_ids=[added["id"]])
    assert [r["error"] for r in refused] == ["confirm_needed"] * 2
    assert [r["id"] for r in (await tools.reminders_list(_ctx()))["reminders"]] == [added["id"]]


async def test_reminders_add_says_the_default_time_and_when_a_task_fits_better(reminders_client):
    """Capture smarts spec §2 and §3: descriptions only, the model judges."""
    d = _tools().reminders_add.__tool__.description
    for phrase in (
        "use 09:00 and say in the reply",
        "ask with chat.ask only when you cannot tell",
        "use todo.add when it is installed",
        "judge by what the thing is",
    ):
        assert phrase in d, phrase
    assert d.isascii()


def _tomorrow() -> date:
    return (datetime.now(ZoneInfo(TZ)) + timedelta(days=1)).date()


async def test_update_moves_a_daily_reminder_to_20_00_and_keeps_its_id(reminders_app):
    tools = _tools()
    added = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    out = await tools.reminders_update(_ctx(), reminder_id=added["id"], time="20:00")

    assert out["id"] == added["id"] and out["text"] == "Đi tắm"
    assert out["repeat"]["every"] == "day" and out["repeat"]["time"] == "20:00"
    assert out["next_fire_local"].endswith("20:00+07:00")
    card = out["display"]
    assert card["title"] == "Đi tắm"
    assert card["params"]["reminderId"] == added["id"]
    assert card["params"]["event"] == "updated"
    assert card["params"]["time"] == "20:00"
    rows = await ScheduledJob.find_all().to_list()
    assert [r.key for r in rows] == [added["id"]]


async def test_update_makes_a_one_time_reminder_daily(reminders_app):
    tools = _tools()
    tomorrow = _tomorrow()
    added = await tools.reminders_add(_ctx(), text="Uống thuốc", time="09:00", day=tomorrow)

    out = await tools.reminders_update(_ctx(), reminder_id=added["id"], every="day")

    assert out["id"] == added["id"] and out["at"] is None
    # It keeps the one-time reminder's time and day as the repeat's time and first day.
    assert (out["repeat"]["every"], out["repeat"]["time"], out["repeat"]["start"]) == (
        "day",
        "09:00",
        tomorrow.isoformat(),
    )
    assert out["next_fire_local"] == f"{tomorrow.isoformat()}T09:00+07:00"


async def test_update_changes_only_the_text(reminders_app):
    tools = _tools()
    one_shot = await tools.reminders_add(_ctx(), text="Nộp báo cáo", time="09:00", day=_tomorrow())
    daily = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="week", weekdays=[0, 2])

    renamed = await tools.reminders_update(_ctx(), reminder_id=one_shot["id"], text="Nộp báo cáo quý")
    assert renamed["text"] == "Nộp báo cáo quý"
    assert (renamed["at"], renamed["next_fire_at"]) == (one_shot["at"], one_shot["next_fire_at"])
    again = await tools.reminders_update(_ctx(), reminder_id=daily["id"], text="Tắm nước ấm")
    assert again["text"] == "Tắm nước ấm" and again["repeat"] == daily["repeat"]
    row = await ScheduledJob.find_one(ScheduledJob.key == daily["id"])
    assert row.params == {"text": "Tắm nước ấm"}


async def test_update_of_a_one_time_time_keeps_its_date_and_refuses_a_gone_moment(reminders_app, monkeypatch):
    tools = _tools()
    tomorrow = _tomorrow()
    added = await tools.reminders_add(_ctx(), text="Gọi mẹ", time="09:00", day=tomorrow)

    moved = await tools.reminders_update(_ctx(), reminder_id=added["id"], time="21:00")
    assert moved["repeat"] is None
    assert moved["next_fire_local"] == f"{tomorrow.isoformat()}T21:00+07:00"

    later = datetime.combine(tomorrow, datetime.min.time(), tzinfo=ZoneInfo(TZ)) + timedelta(hours=12)
    monkeypatch.setattr(tools, "utc_now", lambda: later)
    assert await tools.reminders_update(_ctx(), reminder_id=added["id"], time="10:00") == {"error": "time_in_past"}
    [kept] = (await tools.reminders_list(_ctx()))["reminders"]
    assert kept["next_fire_local"] == f"{tomorrow.isoformat()}T21:00+07:00"


async def test_a_text_only_update_of_a_one_time_reminder_whose_moment_passed_is_time_in_past(
    reminders_app, monkeypatch
):
    tools = _tools()
    tomorrow = _tomorrow()
    added = await tools.reminders_add(_ctx(), text="Gọi mẹ", time="09:00", day=tomorrow)
    later = datetime.combine(tomorrow, datetime.min.time(), tzinfo=ZoneInfo(TZ)) + timedelta(hours=12)
    monkeypatch.setattr(tools, "utc_now", lambda: later)
    assert await tools.reminders_update(_ctx(), reminder_id=added["id"], text="Gọi bố") == {"error": "time_in_past"}


async def test_update_with_every_takes_the_repeat_from_the_call_only(reminders_app):
    """Fable gate 2a item 5: a new repeat never inherits the stored weekdays or month_day."""
    tools = _tools()
    weekly = await tools.reminders_add(_ctx(), text="Đi bơi", time="06:00", every="week", weekdays=[0, 2], interval=2)

    monthly = await tools.reminders_update(_ctx(), reminder_id=weekly["id"], every="month")

    repeat = monthly["repeat"]
    assert (repeat["every"], repeat["weekdays"], repeat["interval"], repeat["time"]) == ("month", None, 1, "06:00")
    assert repeat["month_day"] == date.fromisoformat(weekly["repeat"]["start"]).day
    assert monthly["id"] == weekly["id"]


async def test_update_of_a_repeat_date_moves_its_start(reminders_app):
    tools = _tools()
    daily = await tools.reminders_add(_ctx(), text="Chạy bộ", time="05:30", every="day")
    start = _tomorrow() + timedelta(days=4)

    out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], day=start)

    assert (out["repeat"]["every"], out["repeat"]["start"], out["repeat"]["time"]) == (
        "day",
        start.isoformat(),
        "05:30",
    )
    assert out["next_fire_local"] == f"{start.isoformat()}T05:30+07:00"


async def test_update_once_makes_a_repeat_one_time_at_its_next_occurrence(reminders_app):
    tools = _tools()
    weekly = await tools.reminders_add(_ctx(), text="Đi bơi", time="06:00", every="week", weekdays=[0, 2])

    out = await tools.reminders_update(_ctx(), reminder_id=weekly["id"], every="once")

    # By default the next occurrence's day at the stored time: the moment it would have fired anyway.
    assert (out["id"], out["repeat"], out["next_fire_at"]) == (weekly["id"], None, weekly["next_fire_at"])
    assert out["at"] == out["next_fire_at"]
    assert out["next_fire_local"] == weekly["next_fire_local"]
    assert out["display"]["params"]["event"] == "updated"
    assert set(out["display"]["params"]) == {"reminderId", "nextFireAt", "event"}
    assert [r.key for r in await ScheduledJob.find_all().to_list()] == [weekly["id"]]


async def test_update_once_takes_a_date_and_time_and_refuses_a_gone_moment(reminders_app):
    tools = _tools()
    tomorrow = _tomorrow()
    daily = await tools.reminders_add(_ctx(), text="Uống thuốc", time="07:00", every="day")

    out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="once", day=tomorrow, time="21:30")
    assert (out["id"], out["repeat"]) == (daily["id"], None)
    assert out["next_fire_local"] == f"{tomorrow.isoformat()}T21:30+07:00"

    again = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")
    yesterday = tomorrow - timedelta(days=2)
    gone = await tools.reminders_update(_ctx(), reminder_id=again["id"], every="once", day=yesterday)
    assert gone == {"error": "time_in_past"}
    assert (await ScheduledJob.find_one(ScheduledJob.key == again["id"])).repeat is not None


async def test_update_once_refuses_repeat_fields(reminders_app):
    tools = _tools()
    daily = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    for field, value in (("interval", 2), ("weekdays", [1]), ("month_day", 5)):
        out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="once", **{field: value})
        assert out == {"error": "invalid_schedule", "fields": [field]}, field
    [kept] = (await tools.reminders_list(_ctx()))["reminders"]
    assert kept["repeat"] == daily["repeat"]
    # reminders.add keeps its three repeats: a one-time add leaves every unset.
    assert "once" not in str(tools.reminders_add.__tool__.params_schema)
    d = tools.reminders_update.__tool__.description
    assert "every once" in d and d.isascii()


async def test_update_answers_errors_as_data(reminders_app):
    tools = _tools()
    one_shot = await tools.reminders_add(_ctx(), text="x", time="09:00", day=_tomorrow())
    daily = await tools.reminders_add(_ctx(), text="y", time="07:00", every="day")

    assert await tools.reminders_update(_ctx(), reminder_id=daily["id"]) == {"error": "nothing_to_change"}
    no_zone = await tools.reminders_update(_ctx(None), reminder_id=daily["id"], time="08:00")
    assert no_zone == {"error": "timezone_unknown"}
    repeat_field = await tools.reminders_update(_ctx(), reminder_id=one_shot["id"], weekdays=[1])
    assert repeat_field == {"error": "invalid_schedule", "fields": ["every"]}
    assert (await tools.reminders_update(_ctx(), reminder_id=daily["id"], weekdays=[1]))["error"] == "invalid_schedule"
    assert (await tools.reminders_update(_ctx(), reminder_id=daily["id"], time="9h"))["error"] == "invalid_schedule"
    assert (await tools.reminders_update(_ctx(), reminder_id=one_shot["id"], time="9h"))["error"] == "invalid_schedule"
    unchanged = {r["id"]: (r["text"], r["next_fire_at"]) for r in (await tools.reminders_list(_ctx()))["reminders"]}
    assert unchanged == {r["id"]: (r["text"], r["next_fire_at"]) for r in (one_shot, daily)}


async def test_an_update_miss_lists_the_reminders_and_writes_nothing(reminders_app):
    tools = _tools()
    added = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    out = await tools.reminders_update(_ctx(), reminder_id="0" * 32, text="z")

    assert out == not_found("reminder", [_tools()._candidate(_ctx(), s) for s in await _ctx().schedules()])
    assert [(r["id"], r["text"]) for r in (await tools.reminders_list(_ctx()))["reminders"]] == [
        (added["id"], "Đi tắm")
    ]


async def test_the_reminder_tools_point_to_update_for_a_change(reminders_app):
    tools = _tools()
    update = tools.reminders_update.__tool__.description
    for phrase in (
        "reminder_id is the id from 'Your data' (or reminders.list)",
        "time is HH:MM (24h) in the user's timezone",
        "(0=Mon..6=Sun) only with week",
        "(1-31, a shorter month uses its last day) only with month",
        "weekdays and month_day come only from this call",
        "keeps its stored time",
        "09:00",
        "ask with chat.ask only when you cannot tell",
        "name that time in the reply",
        "nothing_to_change",
        "time_in_past",
        "invalid_schedule",
        "timezone_unknown",
        "not_found lists the reminders as candidates",
    ):
        assert phrase in update, phrase
    for name in ("reminders_add", "reminders_list", "reminders_delete"):
        assert "reminders.update" in getattr(tools, name).__tool__.description, name
    for t in tools.TOOLS:
        assert t.__tool__.description.isascii(), t.__tool__.name
    assert tools.reminders_update in tools.TOOLS


# Plan 2b: repeats that end (until, clear_until, schedule_ended).


def _today() -> date:
    return datetime.now(ZoneInfo(TZ)).date()


async def test_the_tool_adds_a_repeat_with_an_end(reminders_app):
    tools = _tools()
    until = _today() + timedelta(days=4)

    result = await tools.reminders_add(_ctx(), text="Uống thuốc", time="20:00", every="day", until=until)

    assert result["repeat"]["until"] == until.isoformat()
    assert result["display"]["params"]["until"] == until.isoformat()
    [row] = (await tools.reminders_list(_ctx()))["reminders"]
    assert row["repeat"]["until"] == until.isoformat()


async def test_add_refuses_until_without_a_repeat_or_before_the_first_day(reminders_app):
    tools = _tools()
    tomorrow = _tomorrow()

    no_repeat = await tools.reminders_add(_ctx(), text="x", time="09:00", day=tomorrow, until=tomorrow)
    assert no_repeat == {"error": "invalid_schedule", "fields": ["until"]}
    early = await tools.reminders_add(
        _ctx(), text="x", time="09:00", every="day", day=tomorrow + timedelta(days=3), until=tomorrow
    )
    assert early == {"error": "invalid_schedule", "fields": ["until"]}
    assert await ScheduledJob.find_all().count() == 0


async def test_add_with_an_until_that_leaves_no_fire_is_schedule_ended(reminders_app):
    today = _today()
    out = await _tools().reminders_add(_ctx(), text="x", time="00:00", every="day", day=today, until=today)

    assert out == {"error": "schedule_ended"}
    assert await ScheduledJob.find_all().count() == 0


async def test_update_sets_and_clears_the_end_of_a_daily_repeat(reminders_app):
    tools = _tools()
    daily = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")
    until = _today() + timedelta(days=10)

    ended = await tools.reminders_update(_ctx(), reminder_id=daily["id"], until=until)
    assert ended["repeat"] == {**daily["repeat"], "until": until.isoformat()}
    assert ended["display"]["params"]["until"] == until.isoformat()

    cleared = await tools.reminders_update(_ctx(), reminder_id=daily["id"], clear_until=True)
    assert cleared["repeat"] == daily["repeat"] and cleared["repeat"]["until"] is None
    assert "until" not in cleared["display"]["params"]


async def test_a_text_only_update_keeps_the_stored_end(reminders_app):
    """Fable gate 2b item 4: only clear_until drops the end, never a merge that leaves until out."""
    tools = _tools()
    until = _today() + timedelta(days=4)
    daily = await tools.reminders_add(_ctx(), text="Uống thuốc", time="20:00", every="day", until=until)

    out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], text="Uống thuốc bổ")

    assert out["repeat"]["until"] == until.isoformat()


async def test_update_with_a_new_every_keeps_the_stored_end(reminders_app):
    """Plan 2b ruling 1: an end day belongs to no kind of repeat, so it survives a change of every."""
    tools = _tools()
    until = _today() + timedelta(days=20)
    daily = await tools.reminders_add(_ctx(), text="Đi bơi", time="06:00", every="day", until=until)

    weekly = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="week", weekdays=[0, 3])

    assert (weekly["repeat"]["every"], weekly["repeat"]["until"]) == ("week", until.isoformat())
    cleared = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="day", clear_until=True)
    assert cleared["repeat"]["until"] is None


async def test_a_new_every_whose_kept_end_leaves_no_fire_is_schedule_ended(reminders_app):
    tools = _tools()
    today = _today()
    # Fires today-3 .. today+1; a weekly repeat on today+2's weekday has no day in that span.
    daily = await tools.reminders_add(
        _ctx(), text="x", time="07:00", every="day", day=today - timedelta(days=3), until=today + timedelta(days=1)
    )
    weekday = (today + timedelta(days=2)).weekday()

    out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="week", weekdays=[weekday])

    assert out == {"error": "schedule_ended"}
    [kept] = (await tools.reminders_list(_ctx()))["reminders"]
    assert kept["repeat"] == daily["repeat"]


async def test_update_refuses_until_where_it_does_not_fit(reminders_app):
    tools = _tools()
    daily = await tools.reminders_add(_ctx(), text="x", time="07:00", every="day")
    one_shot = await tools.reminders_add(_ctx(), text="y", time="09:00", day=_tomorrow())
    until = _today() + timedelta(days=5)

    both = await tools.reminders_update(_ctx(), reminder_id=daily["id"], until=until, clear_until=True)
    assert both == {"error": "invalid_schedule", "fields": ["clear_until"]}
    once = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="once", until=until)
    assert once == {"error": "invalid_schedule", "fields": ["until"]}
    once_clear = await tools.reminders_update(_ctx(), reminder_id=daily["id"], every="once", clear_until=True)
    assert once_clear == {"error": "invalid_schedule", "fields": ["clear_until"]}
    one_time = await tools.reminders_update(_ctx(), reminder_id=one_shot["id"], until=until)
    assert one_time == {"error": "invalid_schedule", "fields": ["every"]}
    # Not "every": a one-time reminder has no end to clear, and must not be turned into a repeat to clear one.
    one_time_clear = await tools.reminders_update(_ctx(), reminder_id=one_shot["id"], clear_until=True)
    assert one_time_clear == {"error": "invalid_schedule", "fields": ["clear_until"]}
    unchanged = {r["id"]: (r["repeat"], r["next_fire_at"]) for r in (await tools.reminders_list(_ctx()))["reminders"]}
    assert unchanged == {r["id"]: (r["repeat"], r["next_fire_at"]) for r in (daily, one_shot)}


async def test_update_moving_the_first_day_past_the_stored_end_names_until(reminders_app):
    tools = _tools()
    until = _today() + timedelta(days=3)
    daily = await tools.reminders_add(_ctx(), text="x", time="07:00", every="day", until=until)

    out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], day=_today() + timedelta(days=5))

    assert out == {"error": "invalid_schedule", "fields": ["until"]}
    [kept] = (await tools.reminders_list(_ctx()))["reminders"]
    assert kept["repeat"] == daily["repeat"]


async def test_update_makes_a_one_time_reminder_a_repeat_with_an_end(reminders_app):
    tools = _tools()
    tomorrow = _tomorrow()
    until = tomorrow + timedelta(days=4)
    one_shot = await tools.reminders_add(_ctx(), text="Uống thuốc", time="20:00", day=tomorrow)

    out = await tools.reminders_update(_ctx(), reminder_id=one_shot["id"], every="day", until=until)

    assert (out["id"], out["at"]) == (one_shot["id"], None)
    assert (out["repeat"]["every"], out["repeat"]["start"], out["repeat"]["until"]) == (
        "day",
        tomorrow.isoformat(),
        until.isoformat(),
    )
    assert out["display"]["params"]["until"] == until.isoformat()


async def test_update_to_an_until_that_has_passed_is_schedule_ended(reminders_app):
    tools = _tools()
    today = _today()
    daily = await tools.reminders_add(_ctx(), text="x", time="07:00", every="day", day=today - timedelta(days=3))

    out = await tools.reminders_update(_ctx(), reminder_id=daily["id"], until=today - timedelta(days=1))

    assert out == {"error": "schedule_ended"}
    [kept] = (await tools.reminders_list(_ctx()))["reminders"]
    assert kept["repeat"]["until"] is None


async def test_the_rest_api_round_trips_until_and_refuses_an_ended_repeat(reminders_client):
    until = (_today() + timedelta(days=30)).isoformat()
    body = {"text": "x", "repeat": {**_daily_body()["repeat"], "until": until}}
    created = await reminders_client.post(BASE, json=body)
    assert created.status_code == 201
    assert created.json()["repeat"]["until"] == until
    [listed] = (await reminders_client.get(BASE)).json()["items"]
    assert listed == created.json()

    ended = {"text": "x", "repeat": {**_daily_body()["repeat"], "until": "2026-01-05"}}
    response = await reminders_client.put(f"{BASE}/{listed['id']}", json=ended)
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "schedule_ended"
    assert (await reminders_client.get(BASE)).json()["items"] == [listed]


async def test_the_descriptions_say_how_until_works(reminders_app):
    tools = _tools()
    add = tools.reminders_add.__tool__.description
    update = tools.reminders_update.__tool__.description
    for d in (add, update):
        assert "until (YYYY-MM-DD) is the last day it may fire, inclusive, only with a repeat" in d
        assert "the last day is 4 days after the first fire" in d
        assert "schedule_ended" in d
        assert d.isascii()
    assert "clear_until=true" in update
    assert "schedule_ended after a changed every" in update


async def test_reminders_delete_takes_a_set_behind_one_confirm(reminders_app):
    tools, c = _tools(), _ctx()

    async def make(n):
        return (await tools.reminders_add(c, text=f"r {n}", time="07:00", every="day"))["id"]

    async def live(ids):
        return {s.key for s in await c.schedules()} & set(ids)

    await check_deletes_a_set(tools.reminders_delete, c, "reminder_ids", make, live, "reminder")
    assert [s.params["text"] for s in await c.schedules()] == ["r 3"]
