from beanie import PydanticObjectId
from bson.errors import InvalidId

from server.sdk import AppContext, tool

from .models import TaskTitle, TodoTask, to_out


@tool("todo.add", "Thêm một task mới vào danh sách việc cần làm")
async def todo_add(ctx: AppContext, title: TaskTitle) -> dict:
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


@tool(
    "todo.complete",
    "Đánh dấu một task là đã hoàn thành theo id. task_id phải lấy từ kết quả "
    "của một lần gọi todo.list hoặc todo.add trước đó.",
)
async def todo_complete(ctx: AppContext, task_id: str) -> dict:
    try:
        oid = PydanticObjectId(task_id)
    except InvalidId:
        oid = None

    task = await TodoTask.get(oid) if oid is not None else None
    if task is None or task.user_id != ctx.user_id:
        # A task belonging to another user must be indistinguishable from a
        # task that does not exist at all — same as the REST layer's 404.
        raise LookupError(f"no such task: {task_id}")
    task.done = True
    await task.save()
    return to_out(task).model_dump(mode="json")


TOOLS = [todo_add, todo_list, todo_complete]
