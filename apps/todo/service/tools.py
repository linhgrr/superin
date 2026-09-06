from server.sdk import AppContext, tool

from .models import TaskTitle, TodoTask, to_out


@tool("todo.add", "Add a new task to the user's to-do list.")
async def todo_add(ctx: AppContext, title: TaskTitle) -> dict:
    task = await ctx.repo(TodoTask).insert(title=title)
    out = to_out(task).model_dump(mode="json")
    # `display` is stripped by the platform before the model sees this and
    # rendered as a card in chat; tapping it opens the Todo screen.
    #
    # No `subtitle`. It used to read "Đã thêm" -- prose, from the backend, straight
    # onto the user's screen, which spec §4b rule 1 forbids and which no locale but
    # Vietnamese could read. It also said nothing the card did not already say by
    # existing. A subtitle must carry data (a date, a count, the user's own text),
    # never a sentence the backend wrote.
    # `params` says which task, so the card opens on it rather than on the list.
    out["display"] = {"app_id": "todo", "title": task.title, "params": {"taskId": str(task.id)}}
    return out


@tool(
    "todo.list",
    "List the user's tasks. Returns only unfinished tasks unless include_done is "
    "true. limit is capped at 50.",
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
    "Mark a task as done, by id. task_id must come from the result of an earlier "
    "todo.list or todo.add call.",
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
