from server.sdk import AppContext, tool

from .models import TaskTitle, TodoTask, to_out


@tool("todo.add", "Thêm một task mới vào danh sách việc cần làm")
async def todo_add(ctx: AppContext, title: TaskTitle) -> dict:
    task = await ctx.repo(TodoTask).insert(title=title)
    out = to_out(task).model_dump(mode="json")
    # `display` is stripped by the platform before the model sees this and
    # rendered as a card in chat; tapping it opens the Todo screen.
    out["display"] = {"app_id": "todo", "title": task.title, "subtitle": "Đã thêm"}
    return out


@tool(
    "todo.list",
    "Liệt kê các task; mặc định chỉ task chưa xong. limit tối đa 50.",
)
async def todo_list(ctx: AppContext, include_done: bool = False, limit: int = 20) -> list[dict]:
    # Bounded on purpose: an unbounded list goes straight into the model's
    # context on every turn that calls this.
    capped = max(1, min(limit, 50))
    query = ctx.repo(TodoTask).find()
    if not include_done:
        query = query.find(TodoTask.done == False)  # noqa: E712
    tasks = await query.sort("-created_at", "-_id").limit(capped).to_list()
    return [to_out(t).model_dump(mode="json") for t in tasks]


@tool(
    "todo.complete",
    "Đánh dấu một task là đã hoàn thành theo id. task_id phải lấy từ kết quả "
    "của một lần gọi todo.list hoặc todo.add trước đó.",
)
async def todo_complete(ctx: AppContext, task_id: str) -> dict:
    task = await ctx.repo(TodoTask).get(task_id)
    if task is None:
        # A task belonging to another user must be indistinguishable from a
        # task that does not exist at all — same as the REST layer's 404.
        raise LookupError(f"no such task: {task_id}")
    task.done = True
    await task.save()
    return to_out(task).model_dump(mode="json")


TOOLS = [todo_add, todo_list, todo_complete]
