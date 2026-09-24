from datetime import datetime, timedelta

from server import schedules
from server.models import ScheduledJob
from server.sdk import utc_now

TASKS = "/v1/apps/todo/tasks"


async def _job(task_id: str):
    return await ScheduledJob.find_one(ScheduledJob.app_id == "todo", ScheduledJob.key == f"due:{task_id}")


def _future(hours: int = 2) -> str:
    return (utc_now() + timedelta(hours=hours)).isoformat()


async def test_a_task_with_a_future_deadline_is_scheduled_at_it(todo_client):
    due = _future()
    task = (await todo_client.post(TASKS, json={"title": "Nộp báo cáo", "due_at": due})).json()

    job = await _job(task["id"])
    assert job is not None
    assert (job.type, job.params, job.deliver_late) == (
        "todo_due",
        {"todo_id": task["id"], "title": "Nộp báo cáo"},
        True,
    )
    assert job.next_fire_at == datetime.fromisoformat(task["due_at"])


async def test_edits_keep_the_schedule_in_sync(todo_client):
    task = (await todo_client.post(TASKS, json={"title": "A", "due_at": _future()})).json()
    path = f"{TASKS}/{task['id']}"

    await todo_client.patch(path, json={"title": "B"})
    assert (await _job(task["id"])).params["title"] == "B"

    await todo_client.patch(path, json={"done": True})
    assert await _job(task["id"]) is None

    await todo_client.patch(path, json={"done": False})
    assert await _job(task["id"]) is not None

    # The job exists here, so this exercises sync_due_schedule's past -> unschedule
    # branch, rather than a no-op patch over an already-absent row.
    await todo_client.patch(path, json={"due_at": (utc_now() - timedelta(hours=1)).isoformat()})
    assert await _job(task["id"]) is None

    await todo_client.patch(path, json={"due_at": _future(3)})
    assert await _job(task["id"]) is not None

    await todo_client.patch(path, json={"due_at": None})
    assert await _job(task["id"]) is None

    await todo_client.patch(path, json={"due_at": _future(5)})
    assert await _job(task["id"]) is not None
    assert (await todo_client.delete(path)).status_code == 204
    assert await _job(task["id"]) is None


async def test_a_task_without_a_deadline_is_not_scheduled(todo_client):
    task = (await todo_client.post(TASKS, json={"title": "No deadline"})).json()
    assert await _job(task["id"]) is None


async def test_the_agent_tools_schedule_too(todo_app):
    import sys

    from server.sdk import AppContext

    tools = sys.modules["superin_apps.todo.service.tools"]
    ctx = AppContext(user_id="t1", app_id="todo")
    added = await tools.todo_add(ctx, title="Gọi điện", due_at=utc_now() + timedelta(hours=3))
    assert await _job(added["id"]) is not None

    await tools.todo_update(ctx, task_id=added["id"], done=True)
    assert await _job(added["id"]) is None


async def test_a_schedule_failure_never_fails_the_task_write(todo_client, monkeypatch):
    monkeypatch.setattr(schedules, "SCHEDULE_MAX_PER_APP", 0)

    response = await todo_client.post(TASKS, json={"title": "Still saved", "due_at": _future()})

    assert response.status_code == 201
    assert await _job(response.json()["id"]) is None
