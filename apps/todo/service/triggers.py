from datetime import timedelta

from server.sdk import AppContext, TriggerEvent, utc_now

from .models import TodoTask


async def todo_due_soon(ctx: AppContext) -> list[TriggerEvent]:
    """Return unfinished tasks due within 24 hours, including overdue tasks."""
    horizon = utc_now() + timedelta(hours=24)
    tasks = (
        await ctx.repo(TodoTask)
        .find(
            TodoTask.done == False,  # noqa: E712
            TodoTask.due_at != None,  # noqa: E711
            TodoTask.due_at <= horizon,
        )
        .to_list()
    )
    # V1 deduplicates by task id, so rescheduling a task does not notify again.
    return [
        TriggerEvent(
            key=f"todo-due:{task.id}",
            type="todo_due",
            params={"todo_id": str(task.id), "title": task.title},
        )
        for task in tasks
    ]


TRIGGERS = [todo_due_soon]
