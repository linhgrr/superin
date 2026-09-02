from beanie import PydanticObjectId
from bson.errors import InvalidId
from fastapi import APIRouter, Depends, HTTPException, Response

from server.sdk import AppContext, installed_context

from .models import TodoTask, TodoTaskCreate, TodoTaskOut, TodoTaskUpdate, to_out

router = APIRouter()
Ctx = Depends(installed_context("todo"))


async def _get_owned(task_id: str, ctx: AppContext) -> TodoTask:
    try:
        oid = PydanticObjectId(task_id)
    except InvalidId:
        raise HTTPException(status_code=404, detail={"code": "task_not_found"})
    task = await TodoTask.get(oid)
    if task is None or task.user_id != ctx.user_id:
        raise HTTPException(status_code=404, detail={"code": "task_not_found"})
    return task


@router.get("/tasks", response_model=list[TodoTaskOut])
async def list_tasks(ctx: AppContext = Ctx) -> list[TodoTaskOut]:
    tasks = await TodoTask.find(TodoTask.user_id == ctx.user_id).sort("-created_at").to_list()
    return [to_out(t) for t in tasks]


@router.post("/tasks", response_model=TodoTaskOut, status_code=201)
async def create_task(body: TodoTaskCreate, ctx: AppContext = Ctx) -> TodoTaskOut:
    task = TodoTask(user_id=ctx.user_id, title=body.title)
    await task.insert()
    return to_out(task)


@router.patch("/tasks/{task_id}", response_model=TodoTaskOut)
async def update_task(
    task_id: str, body: TodoTaskUpdate, ctx: AppContext = Ctx
) -> TodoTaskOut:
    task = await _get_owned(task_id, ctx)
    if body.title is not None:
        task.title = body.title
    if body.done is not None:
        task.done = body.done
    await task.save()
    return to_out(task)


@router.delete("/tasks/{task_id}", status_code=204)
async def delete_task(task_id: str, ctx: AppContext = Ctx) -> Response:
    task = await _get_owned(task_id, ctx)
    await task.delete()
    return Response(status_code=204)
