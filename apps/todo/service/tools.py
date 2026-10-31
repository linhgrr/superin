from zoneinfo import ZoneInfo

from server.sdk import (
    CONFIRM_RULE,
    MISS_RETRY,
    PARTIAL_RULE,
    SEARCH_MISS,
    AppContext,
    DeleteIds,
    SearchQuery,
    UtcMillis,
    as_utc,
    delete_set,
    fit,
    matches,
    not_found,
    shorten,
    tool,
)

from .models import TaskTitle, TodoTask, to_out
from .schedule import drop_due_schedule, sync_due_schedule

_DUE = (
    " due_at is the user's local date-time as ISO 8601 with no offset and no Z, such as 2026-10-26T09:00, as on"
    " their clock; a trailing Z or +hh:mm is read as that exact instant and shifts the deadline. Results echo it as"
    " due_local. When the user gave a day but no time, use 09:00 that day and say in the reply that it is set for"
    " 09:00 and they can ask for another time."
)
_MISS = (
    " The result not_found lists the newest tasks as candidates: pick the one the user meant and call again with its"
    " id, or ask them."
)
# A miss's candidates (tool contract v2 section 1.1, plan ruling 4): 10, not 20. A title may be 500 characters, so one
# row at every field's cap serializes to 679 characters and 20 would pass dispatch's 8,000-character cap.
MISS_ROWS = 10
# What a search reads before it filters (tool contract v2 §6): the newest tasks, then q in Python.
SEARCH_READ = 500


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


def _candidate(ctx: AppContext, task: TodoTask) -> dict:
    """A task as a miss lists it and a delete names it: todo.list's row, the title under name."""
    row = _out(ctx, task)
    return {"id": row.pop("id"), "name": row.pop("title"), **row}


def _named(task: TodoTask) -> dict:
    """A task as a delete names it and reports it: the title cut, so 20 rows fit dispatch's 8,000 characters."""
    return {"id": str(task.id), "name": shorten(task.title), "done": task.done}


async def _miss(ctx: AppContext, hint: str | None = None) -> dict:
    """A task id that is no task of the user's: the newest tasks, done or not (todo.update can reopen one), each as
    todo.list shows it with the title under name."""
    repo = ctx.repo(TodoTask)
    rows = await repo.find().sort("-created_at", "-_id").limit(MISS_ROWS).to_list()
    return not_found("task", [_candidate(ctx, t) for t in rows], total=await repo.count(), hint=hint)


@tool(
    "todo.add",
    "Add a new task to the user's to-do list. A task is something to get done and tick off (submit the report, pay"
    " Nam back, renew the passport); its due_at also sends a notification. A ping at a moment with nothing to tick"
    " off (take medicine, call mom, pick up the kids), or anything that repeats, is a reminder: use reminders.add"
    " when it is installed. The word 'remind' ('nhac') alone does not decide it; judge by what the thing is, and"
    " say in the reply where you put it." + _DUE,
)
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
    "List the user's tasks, newest first. Each row has its id, which todo.update and todo.delete need. Returns"
    " tasks (the rows, at most limit) and total (how many tasks match in all, not only the rows shown), only"
    " unfinished tasks unless include_done is true."
    " limit is capped at 50, and a page of very long titles holds fewer rows: total says how many there are."
    " due_before (the user's local date-time) returns only tasks with a deadline"
    " before it, soonest first, overdue included: use it for what is due today, this week or overdue."
    " q keeps only the tasks whose title contains it, ignoring case and Vietnamese marks ('bai tap' finds 'Nop bai"
    " tap'): use it to find the task the user named. It searches the newest 500 tasks (with include_done, done ones"
    " too), and total then counts the matches among those. When nothing matches q, not_found lists the newest tasks as"
    " candidates.",
    read_only=True,
)
async def todo_list(
    ctx: AppContext,
    include_done: bool = False,
    limit: int = 20,
    due_before: UtcMillis | None = None,
    q: SearchQuery | None = None,
) -> dict:
    # Bounded on purpose: an unbounded list goes straight into the model's
    # context on every turn that calls this.
    capped = max(1, min(limit, 50))
    query = ctx.repo(TodoTask).find()
    if not include_done:
        query = query.find(TodoTask.done == False)  # noqa: E712
    if due_before is None:
        query = query.sort("-created_at", "-_id")
    else:
        # ponytail: no due_at index, so this scans the user's own tasks; add
        # (user_id, due_at) if one user's list ever grows into the thousands.
        # $lt never matches a missing or null due_at (BSON type bracketing).
        query = query.find({"due_at": {"$lt": due_before}}).sort("due_at", "_id")
    if q is None:
        total = await query.count()
        rows = await query.limit(capped).to_list()
        return fit(lambda k: {"tasks": [_out(ctx, t) for t in rows[:k]], "total": total}, len(rows))
    found = [t for t in await query.limit(SEARCH_READ).to_list() if matches(q, t.title)]
    if not found:
        return await _miss(ctx, hint=SEARCH_MISS)
    shown = found[:capped]
    return fit(lambda k: {"tasks": [_out(ctx, t) for t in shown[:k]], "total": len(found)}, len(shown))


@tool(
    "todo.update",
    "Update a task by id (from todo.list): change its title, mark it done/undone, or set its deadline;"
    " clear_due=true removes the deadline. Returns the updated task." + _DUE + _MISS,
)
async def todo_update(
    ctx: AppContext,
    task_id: str,
    title: TaskTitle | None = None,
    done: bool | None = None,
    due_at: UtcMillis | None = None,
    clear_due: bool = False,
) -> dict:
    fields = {}
    if title is not None:
        fields["title"] = title
    if done is not None:
        fields["done"] = done
    # None means unchanged, so clearing is its own flag: a model cannot be relied on to
    # tell an explicit null from a left-out argument.
    if clear_due:
        fields["due_at"] = None
    elif due_at is not None:
        fields["due_at"] = due_at
    task = await ctx.repo(TodoTask).update(task_id, fields) if fields else await ctx.repo(TodoTask).get(task_id)
    if task is None:
        return await _miss(ctx)
    await sync_due_schedule(ctx, task)
    out = _out(ctx, task)
    # A card only when the call (un)did the task: a rename or a new deadline is not an
    # event worth a card (spec §8.1, refinement R3-8).
    if done is not None:
        out["display"] = _card(task, "completed" if task.done else "reopened")
    return out


@tool(
    "todo.delete",
    "Delete tasks by their ids (from todo.list), one to 20, only when the user asks. To finish a task, use"
    " todo.update with done instead. Returns deleted: id, name (the title, cut to 80 characters) and done of each"
    " task this call deleted."
    " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the tasks. When any id matches no"
    " task, nothing changed: the result is the not_found error with the missed ids under ids and the newest tasks as"
    " candidates:" + MISS_RETRY + PARTIAL_RULE,
)
async def todo_delete(ctx: AppContext, task_ids: DeleteIds, confirm: str | None = None) -> dict:
    repo = ctx.repo(TodoTask)

    async def remove(task: TodoTask) -> dict | None:
        if await repo.delete(str(task.id)) is None:  # gone since the read
            return None
        await drop_due_schedule(ctx, str(task.id))
        return _named(task)

    return await delete_set(
        ctx,
        tool="todo.delete",
        arg="task_ids",
        plural="tasks",
        ids=task_ids,
        confirm=confirm,
        get=repo.get,
        remove=remove,
        show=_named,
        miss=lambda: _miss(ctx),
    )


TOOLS = [todo_add, todo_list, todo_update, todo_delete]
