import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, noContent } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { createRemindersApi, type Reminder } from "./remindersApi";
import { RemindersController, type RemindersContent } from "./RemindersController";

// RemindersViewModelTest.kt

type Data = Extract<ScreenState<RemindersContent>, { kind: "data" }>;
const data = (c: RemindersController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
  const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
  return { c: new RemindersController(createRemindersApi(http)), seen };
}

const PATH = "/v1/apps/reminders/reminders";
const reminder = (id: string, nextFireAt: string): Reminder =>
  ({ id, text: `Shower ${id}`, at: nextFireAt, repeat: null, next_fire_at: nextFireAt });
const list = (...items: Reminder[]) => json(200, { items });
const notFound = () => new Response("", { status: 404 });
const ids = (c: RemindersController) => data(c).value.items.map((r) => r.id);

test("refresh loads the reminder list from a real json response", async () => {
  const { c, seen } = await make(() => list(reminder("1", "2026-09-25T00:00:00Z")));
  c.refresh();
  await flush();
  expect(seen[0].method).toBe("GET");
  expect(new URL(seen[0].url).pathname).toBe(PATH);
  expect(ids(c)).toEqual(["1"]);
});

test("refreshIfUnloaded loads once, then not again over a loaded list", async () => {
  let listCalls = 0;
  const { c } = await make(() => (listCalls++, list()));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(listCalls).toBe(1);
});

test("create appends the new reminder and keeps the list sorted by next fire time", async () => {
  const { c } = await make((req) => {
    if (req.method === "GET") return list(reminder("1", "2026-09-26T00:00:00Z"));
    // Fires before "1": a naive append at the end would misorder this.
    if (req.method === "POST") return json(201, reminder("2", "2026-09-25T00:00:00Z"));
    return notFound();
  });
  c.refresh();
  await flush();
  let onSuccessCalled = false;
  c.create({ text: "Shower 2", at: "2026-09-25T00:00:00Z" }, () => (onSuccessCalled = true));
  await flush();
  expect(ids(c)).toEqual(["2", "1"]);
  expect(onSuccessCalled).toBe(true);
});

test("create does not invoke onSuccess when the request fails", async () => {
  const { c } = await make(() => envelope("internal_error", 500));
  let onSuccessCalled = false;
  c.create({ text: "Shower" }, () => (onSuccessCalled = true));
  await flush();
  expect(onSuccessCalled).toBe(false);
});

test("update replaces the reminder in place and re-sorts on its new fire time", async () => {
  const { c } = await make((req, url) => {
    if (req.method === "GET") return list(reminder("1", "2026-09-25T00:00:00Z"), reminder("2", "2026-09-26T00:00:00Z"));
    // "2" now fires before "1".
    if (req.method === "PUT" && url.pathname === `${PATH}/2`) return json(200, reminder("2", "2026-09-24T00:00:00Z"));
    return notFound();
  });
  c.refresh();
  await flush();
  let onSuccessCalled = false;
  c.update("2", { text: "Shower 2 later", at: "2026-09-24T00:00:00Z" }, () => (onSuccessCalled = true));
  await flush();
  expect(ids(c)).toEqual(["2", "1"]);
  expect(onSuccessCalled).toBe(true);
});

test("restore puts a deleted reminder back under its own id, in fire-time order", async () => {
  const { c } = await make((req, url) => {
    if (req.method === "GET") return list(reminder("1", "2026-09-26T00:00:00Z"));
    if (req.method === "POST" && url.pathname === `${PATH}/2/restore`) return json(200, reminder("2", "2026-09-25T00:00:00Z"));
    return notFound();
  });
  c.refresh();
  await flush();
  c.restore("2", { text: "Shower 2", at: "2026-09-25T00:00:00Z" });
  await flush();
  expect(ids(c)).toEqual(["2", "1"]);
});

test("delete removes the reminder from the list", async () => {
  let deleted = false;
  const { c } = await make((req, url) => {
    if (req.method === "GET") return list(reminder("1", "2026-09-25T00:00:00Z"), reminder("2", "2026-09-26T00:00:00Z"));
    if (req.method === "DELETE" && url.pathname === `${PATH}/2`) return (deleted = true), noContent();
    return notFound();
  });
  c.refresh();
  await flush();
  let onSuccessCalled = false;
  c.delete("2", () => (onSuccessCalled = true));
  await flush();
  expect(deleted).toBe(true);
  expect(ids(c)).toEqual(["1"]);
  // What the screen's Undo snackbar waits on: shown only for a delete that landed.
  expect(onSuccessCalled).toBe(true);
});

test("a stale refresh cannot overwrite a delete that finishes first", async () => {
  const releaseRefresh = Promise.withResolvers<void>();
  let listCalls = 0;
  let deleted = false;
  const { c } = await make(async (req, url) => {
    if (req.method === "GET") {
      if (++listCalls === 2) await releaseRefresh.promise;
      return list(reminder("1", "2026-09-25T00:00:00Z"), reminder("2", "2026-09-26T00:00:00Z"));
    }
    if (req.method === "DELETE" && url.pathname === `${PATH}/2`) return (deleted = true), noContent();
    return notFound();
  });
  c.refresh();
  await flush();
  // The second refresh's GET is held open while a delete lands and completes first: the stale GET must not
  // resurrect the row it removed.
  c.refresh();
  await flush();
  c.delete("2");
  await flush();
  releaseRefresh.resolve();
  await flush();
  expect(deleted).toBe(true);
  expect(ids(c)).toEqual(["1"]);
});

test("a 404 reminders_not_found on delete surfaces Reminders' own message without losing the list", async () => {
  const { c } = await make((req) => {
    if (req.method === "GET") return list(reminder("1", "2026-09-25T00:00:00Z"));
    if (req.method === "DELETE") return envelope("reminders_not_found", 404);
    return notFound();
  });
  c.refresh();
  await flush();
  let onSuccessCalled = false;
  c.delete("1", () => (onSuccessCalled = true));
  await flush();
  // No Undo for a delete that never happened.
  expect(onSuccessCalled).toBe(false);
  // List intact, error attached: not blanked to the error screen.
  expect(ids(c)).toEqual(["1"]);
  expect(data(c).error).toEqual({ key: "reminders_not_found" });
  // An action's failure is not a reload: the snackbar must not offer Retry.
  expect(data(c).reloadFailed).toBe(false);

  c.errorShown();
  expect(data(c).error).toBeUndefined();
  expect(ids(c)).toEqual(["1"]);
});

test("a failed refresh over a loaded list is a reload failure", async () => {
  let call = 0;
  const { c } = await make(() => (++call === 1 ? list(reminder("1", "2026-09-25T00:00:00Z")) : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  expect(data(c).reloadFailed).toBe(true);
  expect(ids(c)).toEqual(["1"]);
});

test("the list is saved under reminders, and a cold open paints it before the server answers", async () => {
  const saved = memSnapshots();
  const first = await make(() => list(reminder("r1", "2026-10-06T09:00:00Z")));
  first.c.refresh();
  await flush();
  expect(saved.get("reminders")).toMatchObject({ value: { items: [{ id: "r1" }] } });
  const cold = await make(() => new Promise<Response>(() => {}));
  cold.c.refresh();
  await flush();
  expect(ids(cold.c)).toEqual(["r1"]);
});
