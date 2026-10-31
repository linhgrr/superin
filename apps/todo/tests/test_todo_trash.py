"""A deleted task comes back from the trash (trash spec §2.1): the row as it was, its due push scheduled again."""

import sys
from datetime import timedelta

from beanie import PydanticObjectId

from server.agent.trash_tools import trash_tools
from server.models import ScheduledJob
from server.sdk import AppContext, TrashItem, utc_now
from server.tests.confirming import confirmed

ZONE = "Asia/Ho_Chi_Minh"
USER = "dev-todo"


def ctx() -> AppContext:
    return AppContext(user_id=USER, app_id="todo", timezone=ZONE)


async def restore(*ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"todo": "Todo"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id=USER, app_id="trash", timezone=ZONE), list(ids))


async def stored(doc_id: str) -> dict | None:
    task = sys.modules["superin_apps.todo.service.models"].TodoTask
    return await task.get_motor_collection().find_one({"_id": PydanticObjectId(doc_id)})


async def due_job(task_id: str):
    return await ScheduledJob.find_one(ScheduledJob.app_id == "todo", ScheduledJob.key == f"due:{task_id}")


async def test_task_comes_back_with_its_due_push(todo_client):
    tools = sys.modules["superin_apps.todo.service.tools"]
    made = await tools.todo_add(ctx(), "Nộp báo cáo", utc_now() + timedelta(hours=3))
    before = await stored(made["id"])
    assert await due_job(made["id"]) is not None
    out = await confirmed(tools.todo_delete, ctx(), [made["id"]])
    assert [row["id"] for row in out["deleted"]] == [made["id"]]
    assert await stored(made["id"]) is None and await due_job(made["id"]) is None

    out = await restore(made["id"])
    assert out["restored"][0]["id"] == made["id"] and out["restored"][0]["name"] == "Nộp báo cáo"
    assert await stored(made["id"]) == before
    assert await due_job(made["id"]) is not None
    assert await TrashItem.find_one(TrashItem.item_id == made["id"]) is None


async def test_task_without_a_due_time_deleted_over_rest_comes_back_with_no_push(todo_client):
    made = (await todo_client.post("/v1/apps/todo/tasks", json={"title": "Mua sữa"})).json()
    before = await stored(made["id"])
    assert (await todo_client.delete(f"/v1/apps/todo/tasks/{made['id']}")).status_code == 204
    assert (await restore(made["id"]))["restored"][0]["id"] == made["id"]
    assert await stored(made["id"]) == before
    assert await due_job(made["id"]) is None
