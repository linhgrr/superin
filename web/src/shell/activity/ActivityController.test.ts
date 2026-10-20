import { expect, test } from "vitest";
import { ApiError } from "@/platform/errors";
import { memSnapshots, setOnline } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import type { ActivityApi, ActivityPage } from "./activityApi";
import { ActivityController, latestActivity, type ActivityContent } from "./ActivityController";

const page = (id: string, next: string | null): ActivityPage => ({
  items: [{
    id, app_id: "todo", tool: "todo.add", card: { app_id: "todo", title: "Milk", params: {} },
    conversation_id: "c1", created_at: "2026-10-04T01:00:00Z",
  }],
  next_cursor: next,
});
const serverError = () => Promise.reject(new ApiError("internal_error", 500));

/** An ActivityApi answering through `handler`, recording each request's cursor. */
function vm(handler: (cursor: string | null) => Promise<ActivityPage>) {
  const cursors: (string | null)[] = [];
  const api: ActivityApi = { activity: (cursor) => (cursors.push(cursor ?? null), handler(cursor ?? null)) };
  return { c: new ActivityController(api), cursors };
}
const flush = () => new Promise((r) => setTimeout(r, 0));
type Data = Extract<ScreenState<ActivityContent>, { kind: "data" }>;
const data = (c: ActivityController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const ids = (c: ActivityController) => data(c).value.items.map((i) => i.id);

test("refresh loads the first page with its cursor", async () => {
  const { c } = vm(async () => page("a1", "n1"));
  c.refresh();
  await flush();
  expect(ids(c)).toEqual(["a1"]);
  expect(data(c).value.nextCursor).toBe("n1");
  expect(latestActivity(c.getState())?.id).toBe("a1");
});

test("refresh over standing rows keeps them in flight, then replaces them", async () => {
  const gate = Promise.withResolvers<void>();
  let n = 0;
  const { c } = vm(async () => {
    if (n++ > 0) await gate.promise;
    return page(n === 1 ? "a1" : "a2", null);
  });
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  expect(data(c).refreshing).toBe(true);
  expect(ids(c)).toEqual(["a1"]);
  gate.resolve();
  await flush();
  expect(data(c).refreshing).toBeFalsy();
  expect(ids(c)).toEqual(["a2"]);
});

test("a failed first refresh is Error, a failed refresh over rows keeps them", async () => {
  let fail = true;
  const { c } = vm(() => (fail ? serverError() : Promise.resolve(page("a1", null))));
  c.refresh();
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.refresh();
  await flush();
  fail = true;
  c.refresh();
  await flush();
  expect(data(c).error).toBeDefined();
  expect(ids(c)).toEqual(["a1"]);
});

test("a failed refresh is a reload failure, a failed loadMore is not, and errorShown clears either", async () => {
  let fail = false;
  const { c } = vm((cursor) => (fail ? serverError() : Promise.resolve(page("a1", cursor === null ? "n1" : null))));
  c.refresh();
  await flush();
  fail = true;

  c.loadMore();
  await flush();
  expect(data(c).error).toBeDefined();
  expect(data(c).reloadFailed).toBe(false);
  c.errorShown();
  expect(data(c).error).toBeUndefined();

  c.refresh();
  await flush();
  expect(data(c).error).toBeDefined();
  expect(data(c).reloadFailed).toBe(true);
  c.errorShown();
  expect(data(c).error).toBeUndefined();
  expect(data(c).reloadFailed).toBe(false);
  expect(ids(c)).toEqual(["a1"]);
});

test("loadMore sends the cursor, appends, and two calls do not duplicate", async () => {
  const gate = Promise.withResolvers<void>();
  const { c, cursors } = vm(async (cursor) => {
    if (cursor !== null) await gate.promise;
    const first = cursor === null;
    return page(first ? "a1" : "a2", first ? "n1" : null);
  });
  c.refresh();
  await flush();
  c.loadMore();
  c.loadMore();
  await flush();
  gate.resolve();
  await flush();
  expect(ids(c)).toEqual(["a1", "a2"]);
  expect(data(c).value.nextCursor).toBeNull();
  expect(cursors).toEqual([null, "n1"]);
});

test("a loadMore in flight when refresh lands is dropped", async () => {
  const gate = Promise.withResolvers<void>();
  let firstPages = 0;
  const { c } = vm(async (cursor) => {
    if (cursor !== null) {
      await gate.promise;
      return page("stale", "stale-cursor");
    }
    firstPages++;
    return page(`fresh${firstPages}`, `n${firstPages}`);
  });
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.refresh();
  await flush();
  gate.resolve();
  await flush();
  expect(ids(c)).toEqual(["fresh2"]);
  expect(data(c).value.nextCursor).toBe("n2");
});

test("loadMore with no cursor sends no request", async () => {
  const { c, cursors } = vm(async () => page("a1", null));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  expect(cursors).toHaveLength(1);
});

test("signOut returns to Loading and a late response is dropped", async () => {
  const gate = Promise.withResolvers<void>();
  const { c } = vm(async () => {
    await gate.promise;
    return page("a1", null);
  });
  c.refresh();
  await flush();
  c.signOut();
  gate.resolve();
  await flush();
  expect(c.getState().kind).toBe("loading");
});

test("a cold open paints the first page saved last time, and offline it stays, quietly", async () => {
  const saved = memSnapshots();
  const first = vm(async () => page("a1", null));
  first.c.refresh();
  await flush();
  expect(saved.get("shell:activity")).toMatchObject({ value: { items: [{ id: "a1" }], nextCursor: null } });
  setOnline(false);
  const cold = vm(() => Promise.reject(new TypeError("Failed to fetch")));
  cold.c.refresh();
  await flush();
  expect(ids(cold.c)).toEqual(["a1"]);
  expect(data(cold.c).error).toBeUndefined();
});
