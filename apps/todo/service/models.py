from datetime import datetime, timezone

from beanie import Document
from pydantic import BaseModel, Field


class TodoTask(Document):
    user_id: str
    title: str
    done: bool = False
    created_at: datetime = Field(default_factory=lambda: datetime.now(timezone.utc))

    class Settings:
        name = "todo.tasks"


class TodoTaskOut(BaseModel):
    id: str
    title: str
    done: bool
    created_at: datetime


class TodoTaskCreate(BaseModel):
    title: str = Field(min_length=1, max_length=500)


class TodoTaskUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=500)
    done: bool | None = None


def to_out(task: TodoTask) -> TodoTaskOut:
    return TodoTaskOut(
        id=str(task.id), title=task.title, done=task.done, created_at=task.created_at
    )


DOCUMENTS = [TodoTask]
