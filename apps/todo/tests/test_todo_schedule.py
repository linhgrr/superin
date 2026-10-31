from datetime import UTC, datetime, timedelta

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


async def test_the_agent_tools_echo_the_deadline_in_local_time(todo_app):
    # The stored due_at is UTC; the model confirms a deadline to the user in their own
    # clock, so it gets that clock back rather than converting 04:32Z itself.
    import sys

    from server.sdk import AppContext

    tools = sys.modules["superin_apps.todo.service.tools"]
    ctx = AppContext(user_id="t1", app_id="todo", timezone="Asia/Bangkok")
    due = datetime(2030, 9, 25, 4, 32, tzinfo=UTC)

    added = await tools.todo_add(ctx, title="Gửi hợp đồng", due_at=due)
    assert added["due_local"] == "2030-09-25T11:32+07:00"
    updated = await tools.todo_update(ctx, task_id=added["id"], title="Gửi hợp đồng gấp")
    assert updated["due_local"] == "2030-09-25T11:32+07:00"
    assert ((await tools.todo_list(ctx))["tasks"])[0]["due_local"] == "2030-09-25T11:32+07:00"

    no_deadline = await tools.todo_add(ctx, title="Không hạn")
    assert "due_local" not in no_deadline


def _todo_modules():
    import sys

    return (
        sys.modules["superin_apps.todo.service.schedule"],
        sys.modules["superin_apps.todo.service.models"].TodoTask,
    )


async def test_a_delete_racing_the_schedule_write_leaves_no_push(todo_app):
    # A PATCH holds its task snapshot while a concurrent DELETE removes the task: the
    # PATCH's schedule write must not resurrect a push for a task that no longer exists.
    from server.sdk import AppContext

    schedule, TodoTask = _todo_modules()
    ctx = AppContext(user_id="t1", app_id="todo")
    task = await ctx.repo(TodoTask).insert(title="Gửi hợp đồng", due_at=utc_now() + timedelta(hours=2))
    await ctx.repo(TodoTask).delete(str(task.id))

    await schedule.sync_due_schedule(ctx, task)

    assert await _job(str(task.id)) is None


async def test_an_out_of_order_patch_schedules_the_stored_deadline(todo_app):
    # Two PATCHes interleave: the one holding the older deadline schedules last. The push
    # must follow the deadline as stored, not that stale snapshot.
    from server.sdk import AppContext

    schedule, TodoTask = _todo_modules()
    ctx = AppContext(user_id="t1", app_id="todo")
    stale = await ctx.repo(TodoTask).insert(title="Gửi hợp đồng", due_at=utc_now() + timedelta(hours=2))
    stored = await ctx.repo(TodoTask).update(str(stale.id), {"due_at": utc_now() + timedelta(hours=5)})

    await schedule.sync_due_schedule(ctx, stale)

    assert (await _job(str(stale.id))).next_fire_at == stored.due_at
