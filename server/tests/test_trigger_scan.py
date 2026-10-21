"""Platform trigger-scan behaviour, pinned on the `demo` fixture app.

Ported from `apps/todo/tests/test_triggers.py`: these six tests exercise
`server/scheduler.py`, not any plugin's own logic, so they belong here rather
than under a specific plugin's tests. Todo's copy is removed in a later task,
together with its own trigger.
"""

import asyncio
import sys

import pytest

from server.main import create_app
from server.models import Device, NotificationPref, NotifiedEvent, RateCounter, UserApp
from server.scheduler import scan_once
from server.sdk import AppContext
from server.tests.conftest import FIXTURE_APPS, make_settings
from server.tests.lifespan import LifespanManager


@pytest.fixture
async def demo_app(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app):
        yield app


def _thing_model():
    return sys.modules["superin_apps.demo.service.models"].DemoThing


async def _install_with_flagged(user_id: str, *labels: str):
    DemoThing = _thing_model()
    await UserApp(user_id=user_id, app_id="demo").insert()
    return [await DemoThing(user_id=user_id, label=label, flagged=True).insert() for label in labels]


class FakePush:
    def __init__(self) -> None:
        self.calls: list[tuple[str, dict[str, str]]] = []

    async def send_data_to_user(self, user_id: str, data: dict[str, str], *, high_priority: bool = False) -> None:
        self.calls.append((user_id, data))


async def test_overlapping_scans_send_data_at_most_once(demo_app):
    await _install_with_flagged("u1", "Buy milk")
    push = FakePush()
    demo_app.state.push = push

    await asyncio.gather(scan_once(demo_app), scan_once(demo_app))
    await scan_once(demo_app)

    assert push.calls == [
        (
            "u1",
            {"type": "demo_flagged", "app_id": "demo", "label": "Buy milk"},
        )
    ]
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "u1").count() == 1


async def test_scan_once_honors_per_app_opt_out(demo_app):
    await _install_with_flagged("opted-out", "Do not notify")
    await NotificationPref(user_id="opted-out", app_id="demo", enabled=False).insert()
    push = FakePush()
    demo_app.state.push = push

    await scan_once(demo_app)

    assert push.calls == []
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "opted-out").count() == 0
    assert await RateCounter.find(RateCounter.user_id == "opted-out").count() == 0


async def test_scan_once_stops_user_at_daily_quota_without_marking_deferred_event(demo_app):
    await _install_with_flagged("quota-user", "One", "Two", "Three")
    demo_app.state.settings.quota_notifications_daily = 2
    push = FakePush()
    demo_app.state.push = push

    await scan_once(demo_app)
    await scan_once(demo_app)

    assert len(push.calls) == 2
    assert {user_id for user_id, _data in push.calls} == {"quota-user"}
    assert all(data["type"] == "demo_flagged" for _user_id, data in push.calls)
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "quota-user").count() == 2
    counter = await RateCounter.find_one(RateCounter.user_id == "quota-user", RateCounter.bucket == "notify")
    assert counter is not None
    assert counter.used == 2


async def test_raising_trigger_does_not_stop_later_triggers_or_users(demo_app):
    await _install_with_flagged("u1", "First")
    await _install_with_flagged("u2", "Second")

    async def broken(_ctx):
        raise RuntimeError("broken trigger")

    demo_app.state.registry.apps["demo"].triggers.insert(0, broken)
    push = FakePush()
    demo_app.state.push = push

    await scan_once(demo_app)

    assert {user_id for user_id, _data in push.calls} == {"u1", "u2"}
    assert {data["label"] for _user_id, data in push.calls} == {"First", "Second"}


async def test_event_is_claimed_before_best_effort_send(demo_app):
    thing = (await _install_with_flagged("u1", "At most once"))[0]

    class RaisingPush:
        def __init__(self) -> None:
            self.calls = 0

        async def send_data_to_user(self, _user_id, _data, *, high_priority: bool = False):
            self.calls += 1
            raise RuntimeError("transport failed")

    push = RaisingPush()
    demo_app.state.push = push

    await scan_once(demo_app)
    await scan_once(demo_app)

    assert push.calls == 1
    assert (
        await NotifiedEvent.find_one(
            NotifiedEvent.user_id == "u1",
            NotifiedEvent.event_key == f"demo:demo:{thing.id}",
        )
        is not None
    )


async def test_scanner_binds_app_id_onto_each_trigger_call(demo_app):
    """`_scan_user` calls each trigger with `replace(ctx, app_id=app_id)`, so a trigger
    always sees its own app's identity even though `_compose_and_send` keeps one shared
    ctx across apps. A recording trigger inserted straight into the registry proves the
    scanner, not the fixture's own trigger, does the binding."""
    seen: list[str | None] = []

    async def recording(ctx: AppContext) -> list:
        seen.append(ctx.app_id)
        return []

    demo_app.state.registry.apps["demo"].triggers.append(recording)
    await UserApp(user_id="u1", app_id="demo").insert()

    await scan_once(demo_app)

    assert seen == ["demo"]


async def test_the_scan_gives_triggers_the_users_device_timezone(demo_app):
    seen: list[str | None] = []

    async def recording(ctx: AppContext) -> list:
        seen.append(ctx.timezone)
        return []

    demo_app.state.registry.apps["demo"].triggers.append(recording)
    await UserApp(user_id="u1", app_id="demo").insert()
    await Device(user_id="u1", fcm_token="t", locale="vi", timezone="Asia/Ho_Chi_Minh").insert()
    await UserApp(user_id="u2", app_id="demo").insert()  # no device: no zone
    await scan_once(demo_app)
    assert sorted(seen, key=str) == ["Asia/Ho_Chi_Minh", None]


async def test_the_scan_reads_no_device_when_no_app_is_left_to_scan(demo_app, monkeypatch):
    import server.scheduler as scheduler

    looked_up: list[str] = []
    real = scheduler._user_locale_tz

    async def counting(user_id: str):
        looked_up.append(user_id)
        return await real(user_id)

    monkeypatch.setattr(scheduler, "_user_locale_tz", counting)
    await _install_with_flagged("opted-out", "Quiet")
    await NotificationPref(user_id="opted-out", app_id="demo", enabled=False).insert()
    await _install_with_flagged("u1", "Loud")
    demo_app.state.push = FakePush()
    await scan_once(demo_app)
    assert looked_up == ["u1"]  # once, for the user with an app to scan
