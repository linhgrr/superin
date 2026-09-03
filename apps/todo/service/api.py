from fastapi import APIRouter, Depends, Response

from server.sdk import AppContext, AppError, installed_context

from .models import TodoTask, TodoTaskCreate, TodoTaskOut, TodoTaskUpdate, to_out

router = APIRouter()
Ctx = Depends(installed_context("todo"))


@router.get("/tasks", response_model=list[TodoTaskOut])
async def list_tasks(ctx: AppContext = Ctx) -> list[TodoTaskOut]:
    tasks = await ctx.repo(TodoTask).find().sort("-created_at").to_list()
    return [to_out(t) for t in tasks]


@router.post("/tasks", response_model=TodoTaskOut, status_code=201)
async def create_task(body: TodoTaskCreate, ctx: AppContext = Ctx) -> TodoTaskOut:
    task = await ctx.repo(TodoTask).insert(title=body.title)
    return to_out(task)


async def _owned_or_404(task_id: str, ctx: AppContext) -> TodoTask:
    task = await ctx.repo(TodoTask).get(task_id)
    if task is None:
        raise AppError("task_not_found", status_code=404)
    return task


@router.patch("/tasks/{task_id}", response_model=TodoTaskOut)
async def update_task(
    task_id: str, body: TodoTaskUpdate, ctx: AppContext = Ctx
) -> TodoTaskOut:
    task = await _owned_or_404(task_id, ctx)
    if body.title is not None:
        task.title = body.title
    if body.done is not None:
        task.done = body.done
    await task.save()
    return to_out(task)


@router.delete("/tasks/{task_id}", status_code=204)
async def delete_task(task_id: str, ctx: AppContext = Ctx) -> Response:
    task = await _owned_or_404(task_id, ctx)
    await task.delete()
    return Response(status_code=204)
