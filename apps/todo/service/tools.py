from zoneinfo import ZoneInfo

from server.sdk import AppContext, UtcMillis, as_utc, tool

from .models import TaskTitle, TodoTask, to_out
from .schedule import sync_due_schedule

_DUE = " due_at is the user's local date-time, as on their clock; results echo it as due_local."


def _out(ctx: AppContext, task: TodoTask) -> dict:
    # due_at goes back as UTC; the model confirms a deadline in the user's clock, so it
    # gets that clock too rather than converting -- Reminders' next_fire_local, for Todo.
    out = to_out(task).model_dump(mode="json")
    if ctx.timezone and task.due_at is not None:
        out["due_local"] = task.due_at.astimezone(ZoneInfo(ctx.timezone)).isoformat(timespec="minutes")
    return out


def _card(task: TodoTask, event: str) -> dict:
    # Plugin-owned keys, read only by Todo's own ChatCard (apps/todo/ui): the task, its
    # state and what just happened to it as a code -- the client words it (spec §8.1).
    params = {"taskId": str(task.id), "done": "true" if task.done else "false", "event": event}
    if task.due_at is not None:
        params["dueAt"] = str(int(as_utc(task.due_at).timestamp() * 1000))
    return {"app_id": "todo", "title": task.title, "params": params}


@tool("todo.add", "Add a new task to the user's to-do list." + _DUE)
async def todo_add(ctx: AppContext, title: TaskTitle, due_at: UtcMillis | None = None) -> dict:
    task = await ctx.repo(TodoTask).insert(title=title, due_at=due_at)
    await sync_due_schedule(ctx, task)
    out = _out(ctx, task)
    # `display` is stripped by the platform before the model sees this and
    # rendered as a card in chat; tapping it opens the Todo screen.
    #
    # No `subtitle`. It used to read "Đã thêm" -- backend prose, straight onto
    # the user's screen, readable in no locale but Vietnamese, and saying
    # nothing the card did not already say by existing. A subtitle must carry
    # data (a date, a count, the user's own text), never a sentence the
    # backend wrote.
    # `params` says which task, so the card opens on it rather than on the list.
    out["display"] = _card(task, "added")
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
    return [_out(ctx, t) for t in tasks]


@tool(
    "todo.update",
    "Update a task by id: change its title, mark it done/undone, or set its deadline." + _DUE,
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
    out = _out(ctx, task)
    # A card only when the call (un)did the task: a rename or a new deadline is not an
    # event worth a card (spec §8.1, refinement R3-8).
    if done is not None:
        out["display"] = _card(task, "completed" if task.done else "reopened")
    return out


TOOLS = [todo_add, todo_list, todo_update]
