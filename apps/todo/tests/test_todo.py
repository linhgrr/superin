import asyncio
import sys
from datetime import UTC, datetime, timedelta

import pytest

from server.models import ScheduledJob
from server.sdk import CONFIRM_HINT, HINTS, SEARCH_MISS, AppContext, not_found, utc_now
from server.tests.confirming import check_deletes_a_set, confirmed, in_chat, refusals
from server.tests.conftest import auth_headers


async def test_todo_crud(todo_client):
    due_at = "2026-09-13T09:30:00Z"
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "Mua sữa", "due_at": due_at})
    assert created.status_code == 201
    task = created.json()
    assert task["title"] == "Mua sữa"
    assert task["done"] is False
    assert task["due_at"] == due_at
    task_id = task["id"]

    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()
    assert [t["id"] for t in listed["items"]] == [task_id]

    updated = await todo_client.patch(f"/v1/apps/todo/tasks/{task_id}", json={"done": True})
    assert updated.json()["done"] is True
    assert updated.json()["due_at"] == due_at

    assert (await todo_client.delete(f"/v1/apps/todo/tasks/{task_id}")).status_code == 204


async def test_concurrent_partial_updates_preserve_disjoint_fields(todo_client):
    created = (await todo_client.post("/v1/apps/todo/tasks", json={"title": "Old"})).json()

    title, done = await asyncio.gather(
        todo_client.patch(f"/v1/apps/todo/tasks/{created['id']}", json={"title": "New"}),
        todo_client.patch(f"/v1/apps/todo/tasks/{created['id']}", json={"done": True}),
    )

    assert title.status_code == done.status_code == 200
    stored = (await todo_client.get("/v1/apps/todo/tasks")).json()["items"][0]
    assert stored["title"] == "New"
    assert stored["done"] is True


async def test_patch_racing_delete_never_resurrects_a_task(todo_client):
    created = (await todo_client.post("/v1/apps/todo/tasks", json={"title": "Gone"})).json()
    path = f"/v1/apps/todo/tasks/{created['id']}"

    await asyncio.gather(todo_client.patch(path, json={"done": True}), todo_client.delete(path))

    assert (await todo_client.patch(path, json={"title": "Back"})).status_code == 404
    assert (await todo_client.get("/v1/apps/todo/tasks")).json() == {
        "items": [],
        "next_cursor": None,
    }


async def test_todo_scoped_per_user(todo_client):
    await todo_client.post("/v1/apps/todo/tasks", json={"title": "của dev-todo"})
    headers = auth_headers(user_id="dev-second")
    await todo_client.post("/v1/store/apps/todo/install", headers=headers)
    other = await todo_client.get("/v1/apps/todo/tasks", headers=headers)
    assert other.json() == {"items": [], "next_cursor": None}


async def test_cannot_patch_or_delete_another_users_task(todo_client):
    # Privilege-escalation guard: dev-second must not be able to mutate or
    # remove a task it merely guessed the id of, even though the id is
    # well-formed and does exist for another user.
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "của dev-todo"})
    task_id = created.json()["id"]

    headers = auth_headers(user_id="dev-second")
    await todo_client.post("/v1/store/apps/todo/install", headers=headers)

    patched = await todo_client.patch(f"/v1/apps/todo/tasks/{task_id}", json={"done": True}, headers=headers)
    assert patched.status_code == 404

    deleted = await todo_client.delete(f"/v1/apps/todo/tasks/{task_id}", headers=headers)
    assert deleted.status_code == 404

    # the task is untouched and still owned by dev-todo
    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()
    assert listed["items"] == [
        {
            "id": task_id,
            "title": "của dev-todo",
            "done": False,
            "due_at": None,
            "created_at": listed["items"][0]["created_at"],
        }
    ]


@pytest.mark.parametrize("method", ["patch", "delete"])
async def test_malformed_task_id_is_404(todo_client, method):
    kwargs = {"json": {"done": True}} if method == "patch" else {}
    resp = await getattr(todo_client, method)("/v1/apps/todo/tasks/not-an-object-id", **kwargs)
    assert resp.status_code == 404


async def test_todo_requires_install(todo_client):
    headers = auth_headers(user_id="dev-not-installed")
    resp = await todo_client.get("/v1/apps/todo/tasks", headers=headers)
    assert resp.status_code == 403


async def test_todo_tools_registered(todo_client):
    tools = (await todo_client.get("/v1/debug/tools")).json()
    names = {t["name"] for t in tools}
    assert {"todo.add", "todo.list", "todo.update", "todo.delete"} <= names
    assert "todo.complete" not in names


async def test_patch_unknown_task_404(todo_client):
    resp = await todo_client.patch("/v1/apps/todo/tasks/000000000000000000000000", json={"done": True})
    assert resp.status_code == 404


async def test_create_task_rejects_empty_title(todo_client):
    resp = await todo_client.post("/v1/apps/todo/tasks", json={"title": ""})
    assert resp.status_code == 422


async def test_todo_add_tool_schema_shares_rest_title_constraint(todo_client):
    # todo.add and POST /tasks write the same collection; the tool's exposed
    # parameter schema must enforce the same title bounds as TodoTaskCreate
    # so an empty or oversized title can't get in through the AI path but
    # not through REST.
    tools = (await todo_client.get("/v1/debug/tools")).json()
    add = next(t for t in tools if t["name"] == "todo.add")
    title_schema = add["parameters"]["properties"]["title"]
    assert title_schema["minLength"] == 1
    assert title_schema["maxLength"] == 500


async def test_todo_add_tool_accepts_due_at(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    due_at = datetime(2026, 9, 13, 9, 30, tzinfo=UTC)

    added = await tools_mod.todo_add(AppContext(user_id="dev-todo"), "Từ trò chuyện", due_at)

    assert added["title"] == "Từ trò chuyện"
    assert added["done"] is False
    assert added["due_at"] == "2026-09-13T09:30:00Z"
    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()["items"]
    assert listed[0]["id"] == added["id"]
    assert listed[0]["due_at"] == "2026-09-13T09:30:00Z"


async def test_todo_update_tool_reports_not_found_for_unknown_task(todo_client):
    # A code the model can act on (list again, ask), like every other plugin's tools -- a
    # raise reached the model as a bare tool_failed, indistinguishable from a crash.
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    result = await tools_mod.todo_update(AppContext(user_id="anyone"), "000000000000000000000000", done=True)
    assert result == not_found("task", [])


async def test_todo_update_tool_reports_not_found_for_malformed_id(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    result = await tools_mod.todo_update(AppContext(user_id="anyone"), "not-an-object-id", done=True)
    assert result == not_found("task", [])


async def test_a_task_miss_lists_the_newest_tasks_done_or_not_with_a_total(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo-miss", app_id="todo")
    ids = [(await tools_mod.todo_add(c, f"task {n}"))["id"] for n in range(12)]
    # Done tasks are candidates too: todo.update can reopen one.
    await tools_mod.todo_update(c, ids[11], done=True)
    for wrong in ("0" * 24, "not-an-object-id"):
        out = await tools_mod.todo_update(c, wrong, done=True)
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "task", 12, HINTS["task"])
        assert [r["name"] for r in out["candidates"]] == [f"task {n}" for n in range(11, 1, -1)]
    gone = await tools_mod.todo_delete(c, ["0" * 24])
    newest = {"id": ids[11], "name": "task 11", "done": True, "due_at": None, "created_at": 0}
    assert gone["candidates"][0] | {"created_at": 0} == newest
    assert "not_found lists the newest tasks" in tools_mod.todo_update.__tool__.description
    deleting = tools_mod.todo_delete.__tool__.description
    assert "the newest tasks as candidates" in deleting
    assert "call again with every id, the missed ones replaced by the right candidates' ids" in deleting


async def test_rest_update_explicit_null_clears_due_at_without_changing_other_fields(todo_client):
    due_at = "2026-09-13T09:30:00Z"
    created = await todo_client.post(
        "/v1/apps/todo/tasks",
        json={"title": "Giữ nguyên", "due_at": due_at},
    )
    task_id = created.json()["id"]

    updated = await todo_client.patch(f"/v1/apps/todo/tasks/{task_id}", json={"due_at": None})

    assert updated.status_code == 200
    assert updated.json()["title"] == "Giữ nguyên"
    assert updated.json()["done"] is False
    assert updated.json()["due_at"] is None
    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()["items"]
    assert listed[0]["due_at"] is None


async def test_todo_update_changes_every_provided_field_and_list_includes_due_at(todo_client):
    created = await todo_client.post(
        "/v1/apps/todo/tasks",
        json={"title": "Cũ", "due_at": "2026-09-13T09:30:00Z"},
    )
    task_id = created.json()["id"]
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    new_due_at = datetime(2026, 9, 14, 10, 45, tzinfo=UTC)

    updated = await tools_mod.todo_update(
        AppContext(user_id="dev-todo"),
        task_id,
        title="Mới",
        done=True,
        due_at=new_due_at,
    )

    assert updated["title"] == "Mới"
    assert updated["done"] is True
    assert updated["due_at"] == "2026-09-14T10:45:00Z"
    listed = (await tools_mod.todo_list(AppContext(user_id="dev-todo"), include_done=True))["tasks"]
    assert listed[0]["id"] == task_id
    assert listed[0]["title"] == "Mới"
    assert listed[0]["done"] is True
    assert listed[0]["due_at"] == "2026-09-14T10:45:00Z"


async def test_todo_update_none_deadline_leaves_existing_deadline_unchanged(todo_client):
    due_at = "2026-09-13T09:30:00Z"
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "Cũ", "due_at": due_at})
    task_id = created.json()["id"]
    tools_mod = sys.modules["superin_apps.todo.service.tools"]

    updated = await tools_mod.todo_update(
        AppContext(user_id="dev-todo"),
        task_id,
        title="Mới",
        due_at=None,
    )

    assert updated["title"] == "Mới"
    assert updated["due_at"] == due_at


async def test_created_at_identical_string_between_create_and_read(todo_client):
    # Regression: BSON's datetime type is naive and millisecond-precision, so
    # a document read back out of Mongo used to serialize created_at without
    # a UTC offset and truncated, while the just-created in-memory object
    # (returned by POST) was tz-aware with microsecond precision. A client
    # that caches the POST response and later refetches must see the exact
    # same string, not one that appears to have "changed". Deliberately does
    # NOT copy created_at from the POST response into the comparison.
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "test"})
    created_at_from_post = created.json()["created_at"]

    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()
    created_at_from_get = listed["items"][0]["created_at"]

    assert created_at_from_get == created_at_from_post
    assert created_at_from_post.endswith("+00:00") or created_at_from_post.endswith("Z")


async def test_todo_update_tool_reports_another_users_task_as_not_found(todo_client):
    # A foreign task must fail the same way a missing task does -- it must
    # not be distinguishable as "exists but isn't yours".
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "riêng tư"})
    task_id = created.json()["id"]

    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    result = await tools_mod.todo_update(AppContext(user_id="someone-else"), task_id, done=True)
    assert result == not_found("task", [])


async def test_task_list_is_paginated_and_walks_without_gaps(todo_client):
    created = []
    for i in range(5):
        resp = await todo_client.post("/v1/apps/todo/tasks", json={"title": f"t{i}"})
        created.append(resp.json()["id"])

    seen = []
    cursor = None
    pages = 0
    while True:
        params = {"limit": 2}
        if cursor:
            params["cursor"] = cursor
        page = (await todo_client.get("/v1/apps/todo/tasks", params=params)).json()
        seen.extend(item["id"] for item in page["items"])
        pages += 1
        cursor = page["next_cursor"]
        if cursor is None:
            break
        assert pages < 10, "cursor never terminated"

    # Newest first, every task exactly once, no duplicates across pages.
    assert seen == list(reversed(created))
    assert len(set(seen)) == 5
    assert pages == 3  # 2 + 2 + 1


async def test_task_list_survives_identical_created_at(todo_client):
    # The existing pagination test creates tasks in a loop, so each gets a
    # distinct millisecond created_at -- it never exercises the _id
    # tiebreaker in the keyset query (apps/todo/service/api.py). Same-
    # millisecond inserts do happen in production, and without the
    # tiebreaker, rows with a tied created_at silently vanish across pages.
    # Force the tie directly in Mongo, since the app always assigns created_at
    # via a default_factory at insert time.
    from server.sdk import utc_now

    models_mod = sys.modules["superin_apps.todo.service.models"]
    TodoTask = models_mod.TodoTask

    created_ids = []
    for i in range(5):
        resp = await todo_client.post("/v1/apps/todo/tasks", json={"title": f"tie{i}"})
        created_ids.append(resp.json()["id"])

    fixed = utc_now()
    async for task in TodoTask.find_all():
        task.created_at = fixed
        await task.save()

    seen = []
    cursor = None
    pages = 0
    while True:
        params = {"limit": 2}
        if cursor:
            params["cursor"] = cursor
        page = (await todo_client.get("/v1/apps/todo/tasks", params=params)).json()
        seen.extend(item["id"] for item in page["items"])
        pages += 1
        cursor = page["next_cursor"]
        if cursor is None:
            break
        assert pages < 10, "cursor never terminated"

    assert sorted(seen) == sorted(created_ids)
    assert len(set(seen)) == 5


async def test_last_page_reports_no_next_cursor(todo_client):
    await todo_client.post("/v1/apps/todo/tasks", json={"title": "only"})
    page = (await todo_client.get("/v1/apps/todo/tasks", params={"limit": 10})).json()
    assert len(page["items"]) == 1
    assert page["next_cursor"] is None


async def test_limit_is_clamped(todo_client):
    resp = await todo_client.get("/v1/apps/todo/tasks", params={"limit": 10_000})
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"


async def test_todo_add_card_carries_the_task_and_what_happened(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    due_at = datetime(2026, 9, 13, 9, 30, tzinfo=UTC)

    added = await tools_mod.todo_add(AppContext(user_id="dev-todo"), "Mua sữa", due_at)

    assert added["display"] == {
        "app_id": "todo",
        "title": "Mua sữa",
        "params": {"taskId": added["id"], "done": "false", "event": "added", "dueAt": "1789291800000"},
    }


async def test_todo_add_card_has_no_due_key_without_a_deadline(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]

    added = await tools_mod.todo_add(AppContext(user_id="dev-todo"), "Mua sữa")

    assert "dueAt" not in added["display"]["params"]


async def test_todo_update_emits_a_card_only_when_done_changes(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    ctx = AppContext(user_id="dev-todo")
    added = await tools_mod.todo_add(ctx, "Mua sữa")

    completed = await tools_mod.todo_update(ctx, added["id"], done=True)
    reopened = await tools_mod.todo_update(ctx, added["id"], done=False)
    renamed = await tools_mod.todo_update(ctx, added["id"], title="Mua bánh")

    assert completed["display"]["params"] == {"taskId": added["id"], "done": "true", "event": "completed"}
    assert reopened["display"]["params"]["event"] == "reopened"
    assert reopened["display"]["params"]["done"] == "false"
    assert "display" not in renamed


async def _due_job(task_id: str):
    return await ScheduledJob.find_one(ScheduledJob.app_id == "todo", ScheduledJob.key == f"due:{task_id}")


async def _task_due_in(client, title: str, hours: int) -> dict:
    due = (utc_now() + timedelta(hours=hours)).isoformat()
    return (await client.post("/v1/apps/todo/tasks", json={"title": title, "due_at": due})).json()


async def test_todo_update_clear_due_removes_the_deadline_and_its_push(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    task = await _task_due_in(todo_client, "Nộp báo cáo", 2)
    assert await _due_job(task["id"]) is not None

    updated = await tools_mod.todo_update(AppContext(user_id="dev-todo", app_id="todo"), task["id"], clear_due=True)

    assert updated["due_at"] is None
    assert await _due_job(task["id"]) is None


async def test_todo_delete_tool_removes_the_task_and_its_push(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    task = await _task_due_in(todo_client, "Bỏ", 2)

    assert await confirmed(tools_mod.todo_delete, AppContext(user_id="dev-todo", app_id="todo"), [task["id"]]) == {
        "deleted": [{"id": task["id"], "name": "Bỏ", "done": False}]
    }

    assert (await todo_client.get("/v1/apps/todo/tasks")).json()["items"] == []
    assert await _due_job(task["id"]) is None


async def test_todo_delete_tool_reports_another_users_task_as_not_found(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    task = (await todo_client.post("/v1/apps/todo/tasks", json={"title": "riêng tư"})).json()

    gone = await tools_mod.todo_delete(AppContext(user_id="someone-else"), [task["id"]])
    assert gone == not_found("task", []) | {"ids": [task["id"]]}
    assert len((await todo_client.get("/v1/apps/todo/tasks")).json()["items"]) == 1


async def test_todo_list_due_before_returns_only_earlier_deadlines_soonest_first(todo_client):
    # "What is due today?" -- created-order with a cap of 20 could leave the answer off the page.
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    for title, hours in [("later", 30), ("soon", 2), ("overdue", -3), ("tomorrow", 20)]:
        await _task_due_in(todo_client, title, hours)
    await todo_client.post("/v1/apps/todo/tasks", json={"title": "no deadline"})
    done = await _task_due_in(todo_client, "done", 1)
    await todo_client.patch(f"/v1/apps/todo/tasks/{done['id']}", json={"done": True})

    listed = (await tools_mod.todo_list(AppContext(user_id="dev-todo"), due_before=utc_now() + timedelta(hours=24)))[
        "tasks"
    ]

    assert [t["title"] for t in listed] == ["overdue", "soon", "tomorrow"]


async def test_todo_delete_asks_first_with_the_task_and_refuses_a_bad_token(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo", app_id="todo")
    task = await _task_due_in(todo_client, "Bỏ", 2)
    asked = await tools_mod.todo_delete(in_chat(c, "t1"), [task["id"]])
    assert (asked["error"], asked["target"]) == (
        "confirm_needed",
        {"tasks": [{"id": task["id"], "name": "Bỏ", "done": False}]},
    )
    assert asked["hint"] == CONFIRM_HINT
    assert [r["error"] for r in await refusals(tools_mod.todo_delete, c, [task["id"]])] == ["confirm_needed"] * 2
    assert len((await todo_client.get("/v1/apps/todo/tasks")).json()["items"]) == 1
    assert await _due_job(task["id"]) is not None


async def test_a_yes_to_a_task_deleted_since_the_ask_is_the_miss(todo_client):
    # Final fix round: the target went between the ask and the yes, so the yes has nothing to delete.
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo", app_id="todo")
    task = await _task_due_in(todo_client, "Bỏ", 2)
    token = (await tools_mod.todo_delete(in_chat(c, "t1"), [task["id"]]))["confirm"]
    await todo_client.delete(f"/v1/apps/todo/tasks/{task['id']}")
    out = await tools_mod.todo_delete(in_chat(c, "t2", previous="t1"), [task["id"]], confirm=token)
    assert out["error"] == "not_found" and "candidates" in out


async def test_a_token_issued_for_one_task_never_deletes_another(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo", app_id="todo")
    first = await _task_due_in(todo_client, "Một", 2)
    second = await _task_due_in(todo_client, "Hai", 2)
    token = (await tools_mod.todo_delete(in_chat(c, "t1"), [first["id"]]))["confirm"]
    out = await tools_mod.todo_delete(in_chat(c, "t2", previous="t1"), [second["id"]], confirm=token)
    assert out["error"] == "confirm_needed" and out["confirm"] != token
    assert [t["id"] for t in out["target"]["tasks"]] == [second["id"]]
    assert len((await todo_client.get("/v1/apps/todo/tasks")).json()["items"]) == 2


async def test_q_finds_tasks_by_title_ignoring_case_and_marks_with_a_total(todo_client):
    """Tool contract v2 §6: q filters the newest tasks' titles, folded, and says how many matched."""
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo-q", app_id="todo")
    essay = await tools_mod.todo_add(c, "Nộp bài tập kinh tế")
    await tools_mod.todo_add(c, "Mua sữa")
    lab = await tools_mod.todo_add(c, "Làm BÀI TẬP lab")

    found = await tools_mod.todo_list(c, q="bai tap", limit=1)

    assert [t["id"] for t in found["tasks"]] == [lab["id"]] and found["total"] == 2
    assert [t["id"] for t in (await tools_mod.todo_list(c, q="bai tap"))["tasks"]] == [
        lab["id"],
        essay["id"],
    ]


async def test_q_reaches_done_tasks_only_with_include_done(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo-q", app_id="todo")
    task = await tools_mod.todo_add(c, "Gọi mẹ")
    await tools_mod.todo_update(c, task["id"], done=True)

    assert (await tools_mod.todo_list(c, q="goi me"))["error"] == "not_found"
    assert (await tools_mod.todo_list(c, q="goi me", include_done=True))["total"] == 1


async def test_a_q_that_matches_nothing_lists_the_newest_tasks_with_the_search_hint(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo-q", app_id="todo")
    await tools_mod.todo_add(c, "Mua sữa")

    missed = await tools_mod.todo_list(c, q="giặt đồ")

    assert (missed["error"], missed["hint"]) == ("not_found", SEARCH_MISS)
    assert [row["name"] for row in missed["candidates"]] == ["Mua sữa"]


async def test_todo_add_says_when_a_reminder_fits_better_and_the_default_time(todo_client):
    """Capture smarts spec §2 and §3: descriptions only, the model judges."""
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    add = tools_mod.todo_add.__tool__.description
    for phrase in (
        "its due_at also sends a notification",
        "use reminders.add when it is installed",
        "judge by what the thing is",
        "use 09:00 that day and say in the reply",
    ):
        assert phrase in add, phrase
    assert "use 09:00 that day and say in the reply" in tools_mod.todo_update.__tool__.description
    assert add.isascii()


async def test_todo_delete_takes_a_set_behind_one_confirm_and_drops_each_push(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo", app_id="todo")

    async def make(n):
        return (await tools_mod.todo_add(c, f"task {n}", utc_now() + timedelta(hours=3)))["id"]

    async def live(ids):
        return {i for i in ids if await c.repo(tools_mod.TodoTask).get(i) is not None}

    await check_deletes_a_set(tools_mod.todo_delete, c, "task_ids", make, live, "task")
