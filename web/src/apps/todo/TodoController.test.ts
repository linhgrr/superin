import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, noContent, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import type { ScreenState } from "@/platform/screenState";
import { createTodoApi, type TodoTask } from "./todoApi";
import { TodoController, type TodoContent } from "./TodoController";

// TodoViewModelTest.kt

const task = (id: string, title: string, done = false, due_at: string | null = null): TodoTask =>
  ({ id, title, done, due_at, created_at: "now" });
const page = (items: TodoTask[], next_cursor: string | null = null) => json(200, { items, next_cursor });
const notFound = () => new Response("", { status: 404 });

async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
  const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
  return { c: new TodoController(createTodoApi(http)), seen };
}
type Data = Extract<ScreenState<TodoContent>, { kind: "data" }>;
const data = (c: TodoController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const titles = (c: TodoController) => data(c).value.tasks.map((t) => t.title);
/** Page one is "a" with cursor c1, page two is `second`; anything else goes to `rest`. */
const twoPages = (second: TodoTask[], rest: (req: Request, url: URL) => Response | Promise<Response> = notFound) =>
  (req: Request, url: URL) => {
    const cursor = url.searchParams.get("cursor");
    if (req.method === "GET" && cursor === null) return page([task("1", "a")], "c1");
    if (req.method === "GET" && cursor === "c1") return page(second);
    return rest(req, url);
  };

test("refreshIfUnloaded loads once, then not again over a loaded list", async () => {
  let listCalls = 0;
  const { c } = await make(() => (listCalls++, page([])));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(listCalls).toBe(1);
});

test("refreshIfUnloaded loads again after a load that failed", async () => {
  let listCalls = 0;
  const { c } = await make(() => (++listCalls === 1 ? new Response("", { status: 503 }) : page([])));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(listCalls).toBe(2);
});

test("refresh loads the task list from a real json response", async () => {
  const { c, seen } = await make(() => page([task("1", "Mua sua")]));
  c.refresh();
  await flush();
  expect(seen[0].method).toBe("GET");
  expect(new URL(seen[0].url).pathname).toBe("/v1/apps/todo/tasks");
  expect(titles(c)).toEqual(["Mua sua"]);
  expect(data(c).error).toBeUndefined();
});

test("adding a task keeps the pages already loaded", async () => {
  const { c } = await make(twoPages([task("2", "b")], (req) => (req.method === "POST" ? json(201, task("3", "c")) : notFound())));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.add("c");
  await flush();
  expect(titles(c)).toEqual(expect.arrayContaining(["a", "b"]));
});

test("a stale refresh cannot overwrite a mutation that finishes first", async () => {
  const releaseRefresh = Promise.withResolvers<void>();
  let listCalls = 0;
  const { c } = await make(async (req) => {
    if (req.method === "GET") {
      if (++listCalls === 2) await releaseRefresh.promise;
      return page([task("1", "old")]);
    }
    return req.method === "POST" ? json(201, task("2", "new")) : notFound();
  });
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  c.add("new");
  await flush();
  releaseRefresh.resolve();
  await flush();
  expect(titles(c)).toEqual(["new", "old"]);
});

test("a new task appears at the head of the list, matching the server's newest-first order", async () => {
  const { c } = await make((req, url) => {
    if (req.method === "GET" && url.pathname === "/v1/apps/todo/tasks") return page([task("1", "Mua sua")]);
    if (req.method === "POST" && url.pathname === "/v1/apps/todo/tasks") return json(201, task("2", "Mua banh"));
    return notFound();
  });
  c.refresh();
  await flush();
  c.add("Mua banh");
  await flush();
  expect(titles(c)).toEqual(["Mua banh", "Mua sua"]);
});

test("toggling a task on page two updates it in place", async () => {
  const { c } = await make(twoPages([task("2", "b")], (req, url) =>
    req.method === "PATCH" && url.pathname === "/v1/apps/todo/tasks/2" ? json(200, task("2", "b", true)) : notFound()));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.toggle(task("2", "b"));
  await flush();
  expect(data(c).value.tasks.map((t) => [t.title, t.done])).toEqual([["a", false], ["b", true]]);
});

test("removing a task on page two makes it disappear", async () => {
  const { c } = await make(twoPages([task("2", "b"), task("3", "c")], (req, url) =>
    req.method === "DELETE" && url.pathname === "/v1/apps/todo/tasks/3" ? noContent() : notFound()));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.remove(task("3", "c"));
  await flush();
  expect(titles(c)).toEqual(["a", "b"]);
});

test("add invokes onSuccess only after create succeeds", async () => {
  const { c } = await make((req, url) => {
    if (req.method === "GET" && url.pathname === "/v1/apps/todo/tasks") return page([]);
    if (req.method === "POST" && url.pathname === "/v1/apps/todo/tasks") return json(201, task("1", "Mua sua"));
    return notFound();
  });
  c.refresh();
  await flush();
  let onSuccessCalled = false;
  c.add("Mua sua", () => { onSuccessCalled = true; });
  await flush();
  expect(onSuccessCalled).toBe(true);
});

test("add does not invoke onSuccess when create fails", async () => {
  const { c } = await make(() => envelope("internal_error", 500));
  let onSuccessCalled = false;
  c.add("Mua sua", () => { onSuccessCalled = true; });
  await flush();
  expect(onSuccessCalled).toBe(false);
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_server_down" } });
});

test("toggle marks a task done in place", async () => {
  const { c } = await make((req, url) => {
    if (req.method === "GET" && url.pathname === "/v1/apps/todo/tasks") return page([task("1", "Mua sua")]);
    if (req.method === "PATCH" && url.pathname === "/v1/apps/todo/tasks/1") return json(200, task("1", "Mua sua", true));
    return notFound();
  });
  c.refresh();
  await flush();
  c.toggle(task("1", "Mua sua"));
  await flush();
  expect(data(c).value.tasks.map((t) => t.done)).toEqual([true]);
});

test("setting and clearing a deadline send due_at and update the task in place", async () => {
  const dueAt = "2026-09-14T10:45:00Z";
  const patchBodies: Record<string, unknown>[] = [];
  const { c } = await make(async (req) => {
    if (req.method === "GET") return page([task("1", "Mua sua")]);
    const body = (await req.json()) as Record<string, unknown>;
    patchBodies.push(body);
    return json(200, task("1", "Mua sua", false, body.due_at === null ? null : dueAt));
  });
  c.refresh();
  await flush();
  c.setDueAt(data(c).value.tasks[0], dueAt);
  await flush();
  expect(data(c).value.tasks[0].due_at).toBe(dueAt);
  c.setDueAt(data(c).value.tasks[0], null);
  await flush();
  expect(data(c).value.tasks[0].due_at).toBeNull();
  expect(patchBodies[0].due_at).toBe(dueAt);
  expect(patchBodies[1]).toHaveProperty("due_at", null);
});

test("a failed toggle over a loaded list surfaces the error without losing the list", async () => {
  const { c } = await make((req) => (req.method === "GET" ? page([task("1", "Mua sua")]) : envelope("todo_task_not_found", 404)));
  c.refresh();
  await flush();
  c.toggle(task("1", "Mua sua"));
  await flush();
  expect(titles(c)).toEqual(["Mua sua"]);
  expect(data(c).error).toEqual({ key: "todo_task_not_found" });
  expect(data(c).reloadFailed).toBeFalsy();
  c.errorShown();
  expect(data(c).error).toBeUndefined();
  expect(titles(c)).toEqual(["Mua sua"]);
});

test("a failed refresh over a loaded list is a reload failure", async () => {
  let call = 0;
  const { c } = await make(() => (++call === 1 ? page([task("1", "Mua sua")]) : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  expect(data(c).reloadFailed).toBe(true);
  expect(data(c).error).toBeDefined();
});

test("a failed add over a loaded list is an action failure, not a reload failure", async () => {
  const { c } = await make((req) => (req.method === "GET" ? page([task("1", "Mua sua")]) : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.add("Mua banh");
  await flush();
  expect(data(c).error).toBeDefined();
  expect(data(c).reloadFailed).toBeFalsy();
});

test("a failed loadMore over a loaded list is an action failure, not a reload failure", async () => {
  let call = 0;
  const { c } = await make(() => (++call === 1 ? page([task("1", "Mua sua")], "c1") : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  expect(data(c).error).toBeDefined();
  expect(data(c).reloadFailed).toBeFalsy();
});

test("remove deletes a task from the list", async () => {
  let deleted = false;
  const { c } = await make((req, url) => {
    if (req.method === "GET" && url.pathname === "/v1/apps/todo/tasks") return page([task("1", "Mua sua")]);
    if (req.method === "DELETE" && url.pathname === "/v1/apps/todo/tasks/1") {
      deleted = true;
      return noContent();
    }
    return notFound();
  });
  c.refresh();
  await flush();
  c.remove(task("1", "Mua sua"));
  await flush();
  expect(deleted).toBe(true);
  expect(data(c).value.tasks).toHaveLength(0);
});

test("refresh surfaces a 403 app_not_installed as an error", async () => {
  const { c } = await make(() => json(403, { error: { code: "app_not_installed", params: { app_id: "todo" } } }));
  c.refresh();
  await flush();
  // The first-ever load, so there is nothing to keep: Error, not an empty Data.
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_app_not_installed" } });
});

test("toggle surfaces a 404 todo_task_not_found through Todo's own message", async () => {
  const { c } = await make((req, url) =>
    req.method === "PATCH" && url.pathname === "/v1/apps/todo/tasks/missing" ? envelope("todo_task_not_found", 404) : notFound());
  c.toggle(task("missing", "Ghost"));
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "todo_task_not_found" } });
});

test("loadMore appends the next page and stops when the cursor runs out", async () => {
  let call = 0;
  const { c } = await make((_req, url) => {
    call++;
    const cursor = url.searchParams.get("cursor");
    if (cursor === null) return page([{ ...task("1", "a"), created_at: "2026-09-02T10:00:02+00:00" }], "c1");
    if (cursor === "c1") return page([{ ...task("2", "b"), created_at: "2026-09-02T10:00:01+00:00" }]);
    throw new Error(`unexpected cursor ${cursor}`);
  });
  c.refresh();
  await flush();
  expect(data(c).value.tasks.map((t) => t.id)).toEqual(["1"]);
  expect(data(c).value.hasMore).toBe(true);

  c.loadMore();
  await flush();
  // Appended, not replaced: the bug a first-page-only client would have.
  expect(data(c).value.tasks.map((t) => t.id)).toEqual(["1", "2"]);
  expect(data(c).value.hasMore).toBe(false);

  // With no cursor left, loadMore is a no-op rather than a repeat request.
  c.loadMore();
  await flush();
  expect(call).toBe(2);
});

test("a page response whose cursor chain a refresh replaced is dropped", async () => {
  const loadMoreGate = Promise.withResolvers<void>();
  const { c } = await make(async (_req, url) => {
    const cursor = url.searchParams.get("cursor");
    if (cursor === null) return page([task("1", "a")], "c2");
    if (cursor === "c2") return page([task("2", "b")], "c3");
    if (cursor === "c3") {
      // Held back so the refresh issued right after lands first and resets the cursor chain.
      await loadMoreGate.promise;
      return page([task("3", "c")], "c4");
    }
    throw new Error(`unexpected cursor ${cursor}`);
  });
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  // Setup checkpoint, before the race: both pages loaded and the cursor sits at c3.
  expect(data(c).value.tasks.map((t) => t.id)).toEqual(["1", "2"]);
  expect(data(c).value.hasMore).toBe(true);

  c.loadMore();
  await flush();
  c.refresh();
  await flush();
  loadMoreGate.resolve();
  await flush();

  expect(data(c).value.tasks.map((t) => t.id)).toEqual(["1"]);
  expect(data(c).value.hasMore).toBe(true);
});

test("offline, Return in the field adds nothing, keeps the draft, and says it needs a connection", async () => {
  const { c, seen } = await make(() => page([task("1", "a")]));
  c.refresh();
  await flush();
  setOnline(false);
  let cleared = false;
  c.add("b", () => void (cleared = true));
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET"]);
  expect(cleared).toBe(false);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
});

test("the list is saved under todo without its Load more, and a cold open paints it before the server answers", async () => {
  const saved = memSnapshots();
  const first = await make(() => page([task("1", "a")], "c1"));
  first.c.refresh();
  await flush();
  expect(saved.get("todo")).toMatchObject({ value: { tasks: [{ id: "1", title: "a" }], hasMore: false } });
  const cold = await make(() => new Promise<Response>(() => {}));
  cold.c.refresh();
  await flush();
  expect(cold.c.getState()).toEqual({ kind: "data", value: { tasks: [task("1", "a")], hasMore: false } });
});
