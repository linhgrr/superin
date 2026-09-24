from server.sdk import AppContext, UtcMillis, tool

from .models import TaskTitle, TodoTask, to_out
from .schedule import sync_due_schedule


@tool("todo.add", "Add a new task to the user's to-do list.")
async def todo_add(ctx: AppContext, title: TaskTitle, due_at: UtcMillis | None = None) -> dict:
    task = await ctx.repo(TodoTask).insert(title=title, due_at=due_at)
    await sync_due_schedule(ctx, task)
    out = to_out(task).model_dump(mode="json")
    # `display` is stripped by the platform before the model sees this and
    # rendered as a card in chat; tapping it opens the Todo screen.
    #
    # No `subtitle`. It used to read "Đã thêm" -- backend prose, straight onto
    # the user's screen, readable in no locale but Vietnamese, and saying
    # nothing the card did not already say by existing. A subtitle must carry
    # data (a date, a count, the user's own text), never a sentence the
    # backend wrote.
    # `params` says which task, so the card opens on it rather than on the list.
    out["display"] = {"app_id": "todo", "title": task.title, "params": {"taskId": str(task.id)}}
    return out


@tool(
    "todo.list",
    "List the user's tasks. Returns only unfinished tasks unless include_done is true. limit is capped at 50.",
    read_only=True,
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
    "todo.update",
    "Update a task by id: change its title, mark it done/undone, or set its deadline.",
)
async def todo_update(
    ctx: AppContext,
    task_id: str,
    title: TaskTitle | None = None,
    done: bool | None = None,
    due_at: UtcMillis | None = None,
) -> dict:
    fields = {}
    if title is not None:
        fields["title"] = title
    if done is not None:
        fields["done"] = done
    # Tool v1 has no explicit-null sentinel: None means unchanged. Deadline
    # clearing remains available through REST and the UI.
    if due_at is not None:
        fields["due_at"] = due_at
    task = await ctx.repo(TodoTask).update(task_id, fields) if fields else await ctx.repo(TodoTask).get(task_id)
    if task is None:
        raise LookupError(f"no such task: {task_id}")
    await sync_due_schedule(ctx, task)
    return to_out(task).model_dump(mode="json")


TOOLS = [todo_add, todo_list, todo_update]
