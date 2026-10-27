import asyncio
from datetime import date, timedelta

import pytest

from server import schedules
from server.main import create_app
from server.models import NotificationPref, ScheduledJob, UserApp
from server.schedules import _fire, fire_due, start_schedule_dispatcher
from server.sdk import Repeat, utc_now
from server.tests.conftest import FIXTURE_APPS, make_settings
from server.tests.lifespan import LifespanManager


class FakePush:
    def __init__(self) -> None:
        self.calls: list[tuple[str, dict, bool]] = []

    async def send_data_to_user(self, user_id, data, *, high_priority=False):
        self.calls.append((user_id, data, high_priority))


@pytest.fixture
async def demo_app(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app):
        app.state.push = FakePush()
        yield app


async def _due(user="u1", app_id="demo", key="k", minutes_late=1, repeat=None, deliver_late=False, params=None):
    when = utc_now() - timedelta(minutes=minutes_late)
    return await ScheduledJob(
        user_id=user,
        app_id=app_id,
        key=key,
        type="demo_ping",
        params=params or {"label": "x"},
        at=None if repeat else when,
        repeat=repeat.model_dump(mode="json") if repeat else None,
        deliver_late=deliver_late,
        next_fire_at=when,
    ).insert()


def _daily() -> Repeat:
    return Repeat(every="day", time="07:00", start=date(2026, 1, 1), tz="UTC")


async def _install(user="u1", app_id="demo"):
    await UserApp(user_id=user, app_id=app_id).insert()


async def test_a_due_one_shot_fires_once_as_a_high_priority_templated_push_and_is_deleted(demo_app):
    await _install()
    await _due()

    await fire_due(demo_app)
    await fire_due(demo_app)

    assert demo_app.state.push.calls == [("u1", {"label": "x", "type": "demo_ping", "app_id": "demo"}, True)]
    assert await ScheduledJob.find_all().count() == 0


async def test_type_and_app_id_win_over_same_named_params(demo_app):
    await _install()
    await _due(params={"type": "spoof", "app_id": "other", "label": "x"})

    await fire_due(demo_app)

    assert demo_app.state.push.calls[0][1] == {"label": "x", "type": "demo_ping", "app_id": "demo"}


async def test_a_due_repeat_fires_and_advances(demo_app):
    await _install()
    job = await _due(repeat=_daily())

    await fire_due(demo_app)

    assert len(demo_app.state.push.calls) == 1
    advanced = await ScheduledJob.get(job.id)
    assert advanced is not None and advanced.next_fire_at > utc_now()


async def test_missed_occurrences_coalesce_into_one_late_delivery(demo_app):
    await _install()
    job = await _due(repeat=_daily(), minutes_late=3 * 24 * 60, deliver_late=True)

    await fire_due(demo_app)

    assert len(demo_app.state.push.calls) == 1
    assert (await ScheduledJob.get(job.id)).next_fire_at > utc_now()


async def test_a_fire_beyond_the_grace_window_is_skipped_but_consumed(demo_app):
    await _install()
    await _due(minutes_late=31)  # grace is 1800s

    await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 0


async def test_deliver_late_delivers_hours_late(demo_app):
    await _install()
    await _due(minutes_late=5 * 60, deliver_late=True)

    await fire_due(demo_app)

    assert len(demo_app.state.push.calls) == 1


@pytest.mark.parametrize("case", ["not_installed", "disabled", "unknown_app"])
async def test_undeliverable_fires_are_skipped_but_consumed(demo_app, case):
    if case != "not_installed":
        await _install()
    if case == "disabled":
        await NotificationPref(user_id="u1", app_id="demo", enabled=False).insert()
    await _due(app_id="ghost" if case == "unknown_app" else "demo")

    await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 0


async def test_an_app_without_the_notifications_flag_is_skipped_but_consumed(demo_app):
    # `minimal` (server/tests/fixtures/apps/minimal) is installed and has no `TRIGGERS`,
    # so the loader never forced it to declare `notifications = true`. A schedule fired
    # by it must still be gated -- ctx.schedule itself enforces nothing.
    await UserApp(user_id="u1", app_id="minimal").insert()
    await _due(app_id="minimal")

    await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 0


async def test_overlapping_dispatchers_deliver_at_most_once(demo_app):
    await _install()
    await _due()

    await asyncio.gather(fire_due(demo_app), fire_due(demo_app))

    assert len(demo_app.state.push.calls) == 1


async def test_an_edit_between_find_and_claim_makes_the_stale_claim_miss(demo_app):
    await _install()
    stale = await _due(params={"label": "old"})
    await ScheduledJob.get_motor_collection().update_one(
        {"_id": stale.id},
        {"$set": {"params": {"label": "new"}, "updated_at": utc_now() + timedelta(milliseconds=5)}},
    )

    assert await _fire(demo_app, stale, utc_now()) is False
    assert demo_app.state.push.calls == []

    await fire_due(demo_app)
    assert [data["label"] for _user, data, _prio in demo_app.state.push.calls] == ["new"]


def _finished_daily(minutes_late: int = 1) -> Repeat:
    # Its last occurrence is `minutes_late` before now and its until is that day, so the fire now due (as
    # _due(minutes_late=...) stores it) has nothing after it.
    last = utc_now() - timedelta(minutes=minutes_late)
    return Repeat(every="day", time=last.strftime("%H:%M"), start=date(2026, 1, 1), until=last.date(), tz="UTC")


async def test_a_repeat_past_its_until_fires_its_last_time_and_is_deleted(demo_app):
    await _install()
    await _due(repeat=_finished_daily())

    await fire_due(demo_app)
    await fire_due(demo_app)

    assert demo_app.state.push.calls == [("u1", {"label": "x", "type": "demo_ping", "app_id": "demo"}, True)]
    assert await ScheduledJob.find_all().count() == 0


async def test_a_finished_repeat_whose_last_fire_is_late_is_deleted_without_a_push(demo_app):
    # The same as a late one-time push: beyond the grace window (1800s) and no deliver_late.
    await _install()
    await _due(repeat=_finished_daily(minutes_late=31), minutes_late=31)

    await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 0


async def test_an_edit_that_extends_until_makes_the_stale_delete_claim_miss(demo_app):
    await _install()
    finished = _finished_daily()
    stale = await _due(repeat=finished)
    extended = finished.model_copy(update={"until": finished.until + timedelta(days=7)})
    await ScheduledJob.get_motor_collection().update_one(
        {"_id": stale.id},
        {"$set": {"repeat": extended.model_dump(mode="json"), "updated_at": utc_now() + timedelta(milliseconds=5)}},
    )

    assert await _fire(demo_app, stale, utc_now()) is False
    assert demo_app.state.push.calls == []
    survivor = await ScheduledJob.get(stale.id)
    assert survivor is not None and Repeat.model_validate(survivor.repeat).until == extended.until

    await fire_due(demo_app)
    assert len(demo_app.state.push.calls) == 1
    kept = await ScheduledJob.get(stale.id)
    assert kept is not None and kept.next_fire_at > utc_now()


async def test_a_batch_that_fails_entirely_does_not_spin(demo_app, monkeypatch):
    monkeypatch.setattr(schedules, "SCHEDULE_BATCH", 2)
    await _install()
    broken = {"every": "day", "interval": 1, "time": "07:00", "start": "2026-01-01", "tz": "Mars/Olympus"}
    broken_ids = []
    # Most overdue first, so "+next_fire_at" sorts the broken rows ahead of the good one.
    for key, minutes_late in (("a", 10), ("b", 9), ("c", 8)):
        job = await _due(key=key, repeat=_daily(), minutes_late=minutes_late)
        await ScheduledJob.get_motor_collection().update_one({"_id": job.id}, {"$set": {"repeat": broken}})
        broken_ids.append(job.id)
    good = await _due(key="d", repeat=_daily(), minutes_late=1)

    async with asyncio.timeout(5):
        await fire_due(demo_app)

    # Parked, not deleted or spun on: next_fire_at moved ~1h out, a loud repeated signal
    # rather than silent loss (spec §8).
    now = utc_now()
    for job_id in broken_ids:
        parked = await ScheduledJob.get(job_id)
        assert parked is not None
        assert now + timedelta(minutes=55) < parked.next_fire_at < now + timedelta(minutes=65)
    # The good row, sorted behind the poison ones, still fires in the same fire_due call.
    assert [data["label"] for _user, data, _prio in demo_app.state.push.calls] == ["x"]
    advanced_good = await ScheduledJob.get(good.id)
    assert advanced_good is not None and advanced_good.next_fire_at > now


def test_the_dispatcher_is_off_when_fcm_is_off():
    app = create_app(settings=make_settings(fcm_enabled=False), apps_dir=FIXTURE_APPS)

    assert start_schedule_dispatcher(app) is None
    assert app.state.schedule_task is None


async def test_lifespan_starts_and_stops_the_dispatcher(clean_db):
    app = create_app(settings=make_settings(fcm_enabled=True), apps_dir=FIXTURE_APPS)

    async with LifespanManager(app):
        task = app.state.schedule_task
        assert task is not None and task.done() is False

    assert task.done() is True
