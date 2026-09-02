async def test_todo_crud(todo_client):
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "Mua sữa"})
    assert created.status_code == 201
    task = created.json()
    assert task["title"] == "Mua sữa"
    assert task["done"] is False
    task_id = task["id"]

    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()
    assert [t["id"] for t in listed] == [task_id]

    updated = await todo_client.patch(
        f"/v1/apps/todo/tasks/{task_id}", json={"done": True}
    )
    assert updated.json()["done"] is True

    assert (
        await todo_client.delete(f"/v1/apps/todo/tasks/{task_id}")
    ).status_code == 204
    assert (await todo_client.get("/v1/apps/todo/tasks")).json() == []


async def test_todo_scoped_per_user(todo_client):
    await todo_client.post("/v1/apps/todo/tasks", json={"title": "của dev-todo"})
    headers = {"X-Device-Id": "dev-second"}
    await todo_client.post("/v1/store/apps/todo/install", headers=headers)
    other = await todo_client.get("/v1/apps/todo/tasks", headers=headers)
    assert other.json() == []


async def test_cannot_patch_or_delete_another_users_task(todo_client):
    # Privilege-escalation guard: dev-second must not be able to mutate or
    # remove a task it merely guessed the id of, even though the id is
    # well-formed and does exist for another user.
    created = await todo_client.post(
        "/v1/apps/todo/tasks", json={"title": "của dev-todo"}
    )
    task_id = created.json()["id"]

    headers = {"X-Device-Id": "dev-second"}
    await todo_client.post("/v1/store/apps/todo/install", headers=headers)

    patched = await todo_client.patch(
        f"/v1/apps/todo/tasks/{task_id}", json={"done": True}, headers=headers
    )
    assert patched.status_code == 404

    deleted = await todo_client.delete(
        f"/v1/apps/todo/tasks/{task_id}", headers=headers
    )
    assert deleted.status_code == 404

    # the task is untouched and still owned by dev-todo
    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()
    assert listed == [
        {
            "id": task_id,
            "title": "của dev-todo",
            "done": False,
            "created_at": listed[0]["created_at"],
        }
    ]


async def test_malformed_task_id_is_404(todo_client):
    resp = await todo_client.patch(
        "/v1/apps/todo/tasks/not-an-object-id", json={"done": True}
    )
    assert resp.status_code == 404


async def test_todo_requires_install(todo_client):
    headers = {"X-Device-Id": "dev-not-installed"}
    resp = await todo_client.get("/v1/apps/todo/tasks", headers=headers)
    assert resp.status_code == 403


async def test_todo_tools_registered(todo_client):
    tools = (await todo_client.get("/v1/debug/tools")).json()
    names = {t["name"] for t in tools}
    assert {"todo.add", "todo.list", "todo.complete"} <= names


async def test_patch_unknown_task_404(todo_client):
    resp = await todo_client.patch(
        "/v1/apps/todo/tasks/000000000000000000000000", json={"done": True}
    )
    assert resp.status_code == 404
