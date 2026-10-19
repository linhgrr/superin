import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import { createTodoApi } from "./todoApi";
import { TodoCardController } from "./TodoCardController";

const done = () => json(200, { id: "t1", title: "Mua sua", done: true, due_at: null, created_at: "now" });

test("a second toggle while the patch is in flight is ignored", async () => {
  let requests = 0;
  const { http } = await fakeHttp(() => (requests++, done()));
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  c.toggle();
  c.toggle();
  await flush();
  expect(requests).toBe(1);
  expect(c.getState().done).toBe(true);
});

test("a toggle is optimistic and sends the patch", async () => {
  const { http, seen } = await fakeHttp(done);
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  c.toggle();
  expect(c.getState().done).toBe(true);
  await flush();
  expect(c.getState()).toEqual({ done: true, pending: false, error: null });
  expect(await seen[0].json()).toEqual({ done: true });
});

test("a failed toggle puts the box back and says why", async () => {
  const { http } = await fakeHttp(() => envelope("todo_task_not_found", 404));
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  c.toggle();
  await flush();
  expect(c.getState().done).toBe(false);
  expect(c.getState().error).toEqual({ key: "todo_task_not_found" });
});
