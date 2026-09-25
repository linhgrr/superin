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


async def _apply(ctx: AppContext, task: TodoTask) -> None:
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


async def sync_due_schedule(ctx: AppContext, task: TodoTask) -> None:
    try:
        # Reconciled against a re-read: `task` is this request's snapshot, and a concurrent
        # PATCH or DELETE can land between its write and this schedule. Scheduling the
        # snapshot as-is left a deleted task a live push (and an out-of-order PATCH, a stale
        # one). A delete that lands after the re-read runs its own unschedule after ours.
        # ponytail: 3 rounds, then accept -- only a task rewritten that fast, that often, stays racy.
        for _ in range(3):
            await _apply(ctx, task)
            fresh = await ctx.repo(TodoTask).get(str(task.id))
            if fresh is None:
                await ctx.unschedule(_key(str(task.id)))
                return
            # Every field _apply reads: one that joins the push's params joins this tuple too.
            if (fresh.title, fresh.done, fresh.due_at) == (task.title, task.done, task.due_at):
                return
            task = fresh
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
