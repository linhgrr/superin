import sys

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import AppContext


async def test_a_full_page_of_tasks_at_the_title_cap_fits_the_dispatchers_cap(todo_client):
    # Consistency spec §4: every field at its cap on every row, serialized by dispatch itself. A row at the title cap
    # is about 680 characters, so 50 would pass 8,000: the page is cut at a whole row and total says how many.
    tools = sys.modules["superin_apps.todo.service.tools"]
    models = sys.modules["superin_apps.todo.service.models"]
    c = AppContext(user_id="dev-todo-size", app_id="todo", timezone="Asia/Ho_Chi_Minh")
    await models.TodoTask.insert_many(
        [models.TodoTask(user_id=c.user_id, title="ệ" * 495 + f"{n:05d}") for n in range(60)]
    )
    page = await dispatch(tools.todo_list.__tool__, c, {"limit": 50})
    assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
    assert 1 <= len(page.payload["tasks"]) < 50 and page.payload["total"] == 60
