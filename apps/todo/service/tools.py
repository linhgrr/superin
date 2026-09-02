from beanie import PydanticObjectId

from server.sdk import AppContext, tool

from .models import TodoTask, to_out


@tool("todo.add", "Thêm một task mới vào danh sách việc cần làm")
async def todo_add(ctx: AppContext, title: str) -> dict:
    task = TodoTask(user_id=ctx.user_id, title=title)
    await task.insert()
    return to_out(task).model_dump(mode="json")


@tool("todo.list", "Liệt kê các task; mặc định chỉ task chưa xong")
async def todo_list(ctx: AppContext, include_done: bool = False) -> list[dict]:
    query = TodoTask.find(TodoTask.user_id == ctx.user_id)
    if not include_done:
        query = query.find(TodoTask.done == False)  # noqa: E712
    tasks = await query.sort("-created_at").to_list()
    return [to_out(t).model_dump(mode="json") for t in tasks]


@tool("todo.complete", "Đánh dấu một task là đã hoàn thành theo id")
async def todo_complete(ctx: AppContext, task_id: str) -> dict:
    try:
        oid = PydanticObjectId(task_id)
    except Exception:
        return {"error": "task_not_found", "task_id": task_id}

    task = await TodoTask.get(oid)
    if task is None or task.user_id != ctx.user_id:
        return {"error": "task_not_found", "task_id": task_id}
    task.done = True
    await task.save()
    return to_out(task).model_dump(mode="json")


TOOLS = [todo_add, todo_list, todo_complete]
