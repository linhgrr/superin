"""Todo's due-time push: one platform schedule per task, keyed `due:{task_id}`.

Best-effort on purpose. A task is the user's data and the push is a courtesy about it:
a schedule write that fails (the platform cap, a Mongo blip) is logged and never fails
the task write it follows.
"""

import logging

from server.sdk import AppContext, AppError, utc_now

from .models import TodoTask

logger = logging.getLogger(__name__)

DUE_TYPE = "todo_due"  # rendered by TodoAppEntry.notification (apps/todo/ui)


def _key(task_id: str) -> str:
    return f"due:{task_id}"


async def sync_due_schedule(ctx: AppContext, task: TodoTask) -> None:
    try:
        if task.done or task.due_at is None or task.due_at <= utc_now():
            await ctx.unschedule(_key(str(task.id)))
        else:
            await ctx.schedule(
                _key(str(task.id)),
                type=DUE_TYPE,
                params={"todo_id": str(task.id), "title": task.title},
                at=task.due_at,
                # A deadline is still true after an outage; announce it late rather than never.
                deliver_late=True,
            )
    except AppError as exc:
        # A coded failure (the cap, the account fence): the code alone says what happened,
        # so no traceback is worth the noise.
        logger.warning("todo_due_schedule_failed task_id=%s code=%s", task.id, exc.code)
    except Exception:
        logger.exception("todo_due_schedule_failed task_id=%s", task.id)


async def drop_due_schedule(ctx: AppContext, task_id: str) -> None:
    try:
        await ctx.unschedule(_key(task_id))
    except AppError as exc:
        logger.warning("todo_due_unschedule_failed task_id=%s code=%s", task_id, exc.code)
    except Exception:
        logger.exception("todo_due_unschedule_failed task_id=%s", task_id)
