import asyncio
import sys
from datetime import timedelta

from server.models import NotificationPref, NotifiedEvent, RateCounter, UserApp
from server.scheduler import scan_once
from server.sdk import AppContext, TriggerEvent, utc_now


class FakePush:
    def __init__(self) -> None:
        self.calls: list[tuple[str, dict[str, str]]] = []

    async def send_data_to_user(self, user_id: str, data: dict[str, str]) -> None:
        self.calls.append((user_id, data))


def _todo_model():
    return sys.modules["superin_apps.todo.service.models"].TodoTask


async def _install_with_due_tasks(user_id: str, *titles: str):
    TodoTask = _todo_model()
    await UserApp(user_id=user_id, app_id="todo").insert()
    return [
        await TodoTask(
            user_id=user_id,
            title=title,
            due_at=utc_now() + timedelta(hours=1),
        ).insert()
        for title in titles
    ]


async def test_todo_due_soon_filters_and_structures_events(todo_app):
    TodoTask = _todo_model()
    trigger = sys.modules["superin_apps.todo.service.triggers"].todo_due_soon
    now = utc_now()
    overdue = await TodoTask(user_id="u1", title="Overdue", due_at=now - timedelta(hours=1)).insert()
    soon = await TodoTask(user_id="u1", title="Soon", due_at=now + timedelta(hours=1)).insert()
    await TodoTask(user_id="u1", title="Done", done=True, due_at=now + timedelta(hours=1)).insert()
    await TodoTask(user_id="u1", title="Far", due_at=now + timedelta(days=2)).insert()
    await TodoTask(user_id="u1", title="No deadline").insert()
    await TodoTask(user_id="u2", title="Someone else's", due_at=now + timedelta(hours=1)).insert()

    events = await trigger(AppContext(user_id="u1"))

    assert {event.key: event for event in events} == {
        f"todo-due:{overdue.id}": TriggerEvent(
            key=f"todo-due:{overdue.id}",
            type="todo_due",
            params={"todo_id": str(overdue.id), "title": "Overdue"},
        ),
        f"todo-due:{soon.id}": TriggerEvent(
            key=f"todo-due:{soon.id}",
            type="todo_due",
            params={"todo_id": str(soon.id), "title": "Soon"},
        ),
    }


async def test_overlapping_scans_send_data_at_most_once(todo_app):
    task = (await _install_with_due_tasks("u1", "Buy milk"))[0]
    push = FakePush()
    todo_app.state.push = push

    await asyncio.gather(scan_once(todo_app), scan_once(todo_app))
    await scan_once(todo_app)

    assert push.calls == [
        (
            "u1",
            {"type": "todo_due", "app_id": "todo", "todo_id": str(task.id), "title": "Buy milk"},
        )
    ]
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "u1").count() == 1


async def test_scan_once_honors_per_app_opt_out(todo_app):
    await _install_with_due_tasks("opted-out", "Do not notify")
    await NotificationPref(user_id="opted-out", app_id="todo", enabled=False).insert()
    push = FakePush()
    todo_app.state.push = push

    await scan_once(todo_app)

    assert push.calls == []
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "opted-out").count() == 0
    assert await RateCounter.find(RateCounter.user_id == "opted-out").count() == 0


async def test_scan_once_stops_user_at_daily_quota_without_marking_deferred_event(todo_app):
    await _install_with_due_tasks("quota-user", "One", "Two", "Three")
    todo_app.state.settings.quota_notifications_daily = 2
    push = FakePush()
    todo_app.state.push = push

    await scan_once(todo_app)
    await scan_once(todo_app)

    assert len(push.calls) == 2
    assert {user_id for user_id, _data in push.calls} == {"quota-user"}
    assert all(data["type"] == "todo_due" for _user_id, data in push.calls)
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "quota-user").count() == 2
    counter = await RateCounter.find_one(RateCounter.user_id == "quota-user", RateCounter.bucket == "notify")
    assert counter is not None
    assert counter.used == 2


async def test_raising_trigger_does_not_stop_later_triggers_or_users(todo_app):
    await _install_with_due_tasks("u1", "First")
    await _install_with_due_tasks("u2", "Second")

    async def broken(_ctx):
        raise RuntimeError("broken trigger")

    todo_app.state.registry.apps["todo"].triggers.insert(0, broken)
    push = FakePush()
    todo_app.state.push = push

    await scan_once(todo_app)

    assert {user_id for user_id, _data in push.calls} == {"u1", "u2"}
    assert {data["title"] for _user_id, data in push.calls} == {"First", "Second"}


async def test_event_is_claimed_before_best_effort_send(todo_app):
    task = (await _install_with_due_tasks("u1", "At most once"))[0]

    class RaisingPush:
        def __init__(self) -> None:
            self.calls = 0

        async def send_data_to_user(self, _user_id, _data):
            self.calls += 1
            raise RuntimeError("transport failed")

    push = RaisingPush()
    todo_app.state.push = push

    await scan_once(todo_app)
    await scan_once(todo_app)

    assert push.calls == 1
    assert (
        await NotifiedEvent.find_one(
            NotifiedEvent.user_id == "u1",
            NotifiedEvent.event_key == f"todo:todo-due:{task.id}",
        )
        is not None
    )
