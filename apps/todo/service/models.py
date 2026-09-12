from typing import Annotated

from beanie import Document
from pydantic import BaseModel, Field
from pymongo import IndexModel

from server.sdk import Page, UtcMillis, utc_now

# Single source of truth for what a valid task title looks like. Both the
# REST create path (TodoTaskCreate) and the todo.add AI tool accept a title,
# and both write the same todo.tasks collection — sharing this type keeps
# them from silently drifting apart on validation.
TaskTitle = Annotated[str, Field(min_length=1, max_length=500)]


class TodoTask(Document):
    user_id: str
    title: str
    done: bool = False
    due_at: UtcMillis | None = None
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "todo.tasks"
        # list_tasks (apps/todo/service/api.py) filters on user_id and sorts
        # by -created_at, -_id; without this, every list is a collection scan
        # plus an in-memory sort that additionally *errors* once the sort set
        # exceeds MongoDB's 32MB in-memory limit. Follows the same
        # compound-index pattern as UserApp in server/models.py. The _id
        # component keeps the keyset tiebreaker (server/pagination.py)
        # index-covered.
        indexes = [IndexModel([("user_id", 1), ("created_at", -1), ("_id", -1)])]


class TodoTaskOut(BaseModel):
    id: str
    title: str
    done: bool
    due_at: UtcMillis | None
    created_at: UtcMillis


class TodoTaskCreate(BaseModel):
    title: TaskTitle
    due_at: UtcMillis | None = None


class TodoTaskUpdate(BaseModel):
    title: TaskTitle | None = None
    done: bool | None = None
    due_at: UtcMillis | None = None


def to_out(task: TodoTask) -> TodoTaskOut:
    return TodoTaskOut(
        id=str(task.id),
        title=task.title,
        done=task.done,
        due_at=task.due_at,
        created_at=task.created_at,
    )


class TodoTaskPage(Page[TodoTaskOut]):
    pass


DOCUMENTS = [TodoTask]
