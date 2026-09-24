from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, Query, Response

from server.sdk import (
    DEFAULT_LIMIT,
    MAX_LIMIT,
    AppContext,
    AppError,
    decode_cursor,
    encode_cursor,
    get_app_context,
)

from .models import TodoTask, TodoTaskCreate, TodoTaskOut, TodoTaskPage, TodoTaskUpdate, to_out
from .schedule import drop_due_schedule, sync_due_schedule

router = APIRouter()
# Identity only. The platform gates every route of this router on install +
# entitlement at mount time (server/main.py); a plugin cannot skip that check
# and has nothing to add to it.
Ctx = Depends(get_app_context)


@router.get("/tasks", response_model=TodoTaskPage)
async def list_tasks(
    ctx: AppContext = Ctx,
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> TodoTaskPage:
    repo = ctx.repo(TodoTask)
    clauses = []
    if cursor:
        at, doc_id = decode_cursor(cursor)
        # Strictly "older than the last row seen", with _id breaking ties on
        # identical timestamps so no row is returned twice or skipped.
        clauses.append(
            {
                "$or": [
                    {"created_at": {"$lt": at}},
                    {"created_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
                ]
            }
        )
    # Fetch one extra to learn whether another page exists without a count().
    rows = await repo.find(*clauses).sort("-created_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = encode_cursor(rows[-1].created_at, str(rows[-1].id)) if has_more and rows else None
    return TodoTaskPage(items=[to_out(t) for t in rows], next_cursor=next_cursor)


@router.post("/tasks", response_model=TodoTaskOut, status_code=201)
async def create_task(body: TodoTaskCreate, ctx: AppContext = Ctx) -> TodoTaskOut:
    task = await ctx.repo(TodoTask).insert(title=body.title, due_at=body.due_at)
    await sync_due_schedule(ctx, task)
    return to_out(task)


@router.patch("/tasks/{task_id}", response_model=TodoTaskOut)
async def update_task(task_id: str, body: TodoTaskUpdate, ctx: AppContext = Ctx) -> TodoTaskOut:
    fields = {}
    if "title" in body.model_fields_set and body.title is not None:
        fields["title"] = body.title
    if "done" in body.model_fields_set and body.done is not None:
        fields["done"] = body.done
    if "due_at" in body.model_fields_set:
        fields["due_at"] = body.due_at
    task = await ctx.repo(TodoTask).update(task_id, fields) if fields else await ctx.repo(TodoTask).get(task_id)
    if task is None:
        raise AppError("todo_task_not_found", status_code=404)
    await sync_due_schedule(ctx, task)
    return to_out(task)


@router.delete("/tasks/{task_id}", status_code=204)
async def delete_task(task_id: str, ctx: AppContext = Ctx) -> Response:
    if not await ctx.repo(TodoTask).delete(task_id):
        raise AppError("todo_task_not_found", status_code=404)
    await drop_due_schedule(ctx, task_id)
    return Response(status_code=204)
