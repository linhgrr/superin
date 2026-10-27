from datetime import date, timedelta

import pytest

from server import schedules
from server.errors import AppError
from server.models import AccountDeletion, ScheduledJob
from server.sdk import AppContext, Repeat, utc_now


def _ctx(user: str = "u1", app: str = "demo") -> AppContext:
    return AppContext(user_id=user, app_id=app)


def _daily() -> Repeat:
    return Repeat(every="day", time="07:00", start=date(2026, 1, 1), tz="UTC")


async def test_a_one_shot_is_stored_and_an_upsert_replaces_it_in_place(core_db):
    at = utc_now() + timedelta(hours=1)
    first = await _ctx().schedule("k", type="demo_ping", params={"a": "1"}, at=at)
    later = at + timedelta(hours=1)
    second = await _ctx().schedule("k", type="demo_ping", params={"a": "2"}, at=later, deliver_late=True)

    assert first.next_fire_at == at
    assert (second.next_fire_at, second.params, second.deliver_late) == (later, {"a": "2"}, True)
    rows = await ScheduledJob.find_all().to_list()
    assert len(rows) == 1
    assert (rows[0].params, rows[0].next_fire_at, rows[0].deliver_late) == ({"a": "2"}, later, True)


async def test_a_repeat_is_scheduled_at_its_next_occurrence(core_db):
    schedule = await _ctx().schedule("daily", type="t", params={}, repeat=_daily())

    assert utc_now() < schedule.next_fire_at <= utc_now() + timedelta(days=1)
    assert schedule.repeat == _daily()
    assert schedule.at is None


async def test_schedules_are_scoped_to_one_user_and_one_app(core_db):
    at = utc_now() + timedelta(hours=1)
    await _ctx("u1", "demo").schedule("k", type="t", params={}, at=at)
    await _ctx("u2", "demo").schedule("k", type="t", params={}, at=at)
    await _ctx("u1", "other").schedule("k", type="t", params={}, at=at)

    assert [s.key for s in await _ctx("u1", "demo").schedules()] == ["k"]
    assert await _ctx("u1", "demo").unschedule("k") is True
    assert await _ctx("u1", "demo").unschedule("k") is False
    assert await ScheduledJob.find_all().count() == 2


async def test_schedules_come_back_soonest_first(core_db):
    now = utc_now()
    await _ctx().schedule("late", type="t", params={}, at=now + timedelta(hours=3))
    await _ctx().schedule("soon", type="t", params={}, at=now + timedelta(hours=1))

    assert [s.key for s in await _ctx().schedules()] == ["soon", "late"]


@pytest.mark.parametrize("case", ["neither", "both", "past", "long_key", "too_many_params"])
async def test_bad_arguments_are_a_validation_error(core_db, case):
    future = utc_now() + timedelta(hours=1)
    kwargs = {
        "neither": {"key": "k", "params": {}},
        "both": {"key": "k", "params": {}, "at": future, "repeat": _daily()},
        "past": {"key": "k", "params": {}, "at": utc_now() - timedelta(seconds=1)},
        "long_key": {"key": "k" * 101, "params": {}, "at": future},
        "too_many_params": {"key": "k", "params": {str(i): "v" for i in range(21)}, "at": future},
    }[case]
    with pytest.raises(AppError) as raised:
        await _ctx().schedule(type="t", **kwargs)

    assert (raised.value.code, raised.value.status_code) == ("validation_error", 422)
    assert await ScheduledJob.find_all().count() == 0


async def test_the_cap_limits_inserts_but_not_upserts(core_db, monkeypatch):
    monkeypatch.setattr(schedules, "SCHEDULE_MAX_PER_APP", 2)
    at = utc_now() + timedelta(hours=1)
    await _ctx().schedule("a", type="t", params={}, at=at)
    await _ctx().schedule("b", type="t", params={}, at=at)

    with pytest.raises(AppError) as raised:
        await _ctx().schedule("c", type="t", params={}, at=at)
    assert (raised.value.code, raised.value.status_code) == ("schedule_limit_reached", 409)

    await _ctx().schedule("a", type="t", params={"edited": "1"}, at=at)  # an upsert still works
    await _ctx("u1", "other").schedule("c", type="t", params={}, at=at)  # the cap is per app
    assert await ScheduledJob.find_all().count() == 3


async def test_a_repeat_whose_until_has_passed_is_schedule_ended(core_db):
    ended = Repeat(every="day", time="07:00", start=date(2026, 1, 1), until=date(2026, 1, 5), tz="UTC")

    with pytest.raises(AppError) as raised:
        await _ctx().schedule("k", type="t", params={}, repeat=ended)

    assert (raised.value.code, raised.value.status_code) == ("schedule_ended", 422)
    assert await ScheduledJob.find_all().count() == 0


async def test_a_context_without_an_app_cannot_schedule():
    ctx = AppContext(user_id="u1")
    with pytest.raises(RuntimeError):
        await ctx.schedule("k", type="t", params={}, at=utc_now() + timedelta(hours=1))
    with pytest.raises(RuntimeError):
        await ctx.unschedule("k")
    with pytest.raises(RuntimeError):
        await ctx.schedules()


async def test_a_pending_account_deletion_blocks_new_schedules(core_db):
    await AccountDeletion(user_id="u1", expires_at=utc_now() + timedelta(hours=1)).insert()

    with pytest.raises(AppError) as raised:
        await _ctx().schedule("k", type="t", params={}, at=utc_now() + timedelta(hours=1))

    assert raised.value.code == "invalid_token"
    assert await ScheduledJob.find_all().count() == 0
