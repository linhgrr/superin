import { expect, test } from "vitest";
import { fakeHttp, flush, json, noContent, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import { ReminderCardController } from "./ReminderCardController";
import { createRemindersApi } from "./remindersApi";

// RemindersChatCardTest.kt

const WEEKLY_R1 = {
  id: "r1", text: "Đi tắm", at: null,
  repeat: { every: "week", time: "07:00", start: "2026-09-01", tz: "Asia/Ho_Chi_Minh", interval: 2, weekdays: [0, 2] },
  next_fire_at: "2026-09-25T00:00:00Z",
};
const items = (...rows: unknown[]) => json(200, { items: rows });
const serverError = () => new Response("", { status: 500 });

async function make(handler: (req: Request) => Response | Promise<Response>) {
  const { http } = await fakeHttp(handler);
  return new ReminderCardController(createRemindersApi(http), "r1");
}

test("delete keeps the reminder so Undo can put it back exactly, under its own id", async () => {
  const calls: string[] = [];
  let posted: string | null = null;
  const c = await make(async (req) => {
    calls.push(`${req.method} ${new URL(req.url).pathname}`);
    if (req.method === "GET") return items(WEEKLY_R1);
    if (req.method === "DELETE") return noContent();
    posted = await req.text();
    return json(200, WEEKLY_R1);
  });

  c.delete();
  await flush();
  expect(c.getState().deleted && c.getState().canUndo).toBe(true);
  c.undo();
  await flush();

  expect(c.getState()).toEqual({ id: "r1", deleted: false, canUndo: false, pending: false, error: null });
  expect(calls).toEqual([
    "GET /v1/apps/reminders/reminders",
    "DELETE /v1/apps/reminders/reminders/r1",
    "POST /v1/apps/reminders/reminders/r1/restore",
  ]);
  const body = posted!;
  expect(body).toContain(`"start":"2026-09-01"`);
  expect(body).toContain(`"tz":"Asia/Ho_Chi_Minh"`);
  expect(body).toContain(`"every":"week"`);
  expect(body).toContain(`"interval":2`);
});

test("Undo puts a repeat back with its end day", async () => {
  const ending = { ...WEEKLY_R1, repeat: { ...WEEKLY_R1.repeat, until: "2026-10-31" } };
  let posted: string | null = null;
  const c = await make(async (req) => {
    if (req.method === "GET") return items(ending);
    if (req.method === "DELETE") return noContent();
    posted = await req.text();
    return json(200, ending);
  });
  c.delete();
  await flush();
  c.undo();
  await flush();
  expect(JSON.parse(posted!).repeat.until).toBe("2026-10-31");
});

test("deleting a reminder that is already gone says so without an Undo", async () => {
  const c = await make(() => items());
  c.delete();
  await flush();
  expect(c.getState().deleted).toBe(true);
  expect(c.getState().canUndo).toBe(false);
});

test("a failed delete leaves the card live with an error", async () => {
  const c = await make((req) => (req.method === "GET" ? items(WEEKLY_R1) : serverError()));
  c.delete();
  await flush();
  expect(c.getState().deleted).toBe(false);
  expect(c.getState().pending).toBe(false);
  expect(c.getState().error).not.toBeNull();
});

test("a failed undo stays deleted and can be tried again", async () => {
  const c = await make((req) => (req.method === "GET" ? items(WEEKLY_R1) : req.method === "DELETE" ? noContent() : serverError()));
  c.delete();
  await flush();
  c.undo();
  await flush();
  expect(c.getState().deleted).toBe(true);
  expect(c.getState().canUndo).toBe(true);
  expect(c.getState().error).not.toBeNull();
});

// The Compose test checks the deleted card's actions; the controller's half is that Undo is offered and works.
test("a deleted card offers Undo and nothing else", async () => {
  const methods: string[] = [];
  const c = await make((req) => {
    methods.push(req.method);
    return req.method === "GET" ? items(WEEKLY_R1) : req.method === "DELETE" ? noContent() : json(200, WEEKLY_R1);
  });
  c.delete();
  await flush();
  expect(c.getState()).toMatchObject({ deleted: true, canUndo: true });
  c.undo();
  await flush();
  expect(methods).toEqual(["GET", "DELETE", "POST"]);
});

test("a second tap while a request is in flight is ignored", async () => {
  const methods: string[] = [];
  const c = await make((req) => {
    methods.push(req.method);
    return req.method === "GET" ? items(WEEKLY_R1) : req.method === "DELETE" ? noContent() : json(200, WEEKLY_R1);
  });
  c.delete();
  c.delete();
  await flush();
  c.undo();
  c.undo();
  await flush();
  expect(methods).toEqual(["GET", "DELETE", "POST"]);
});

test("offline, Delete reads and sends nothing and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, { items: [] }));
  const c = new ReminderCardController(createRemindersApi(http), "r1");
  setOnline(false);
  c.delete();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ id: "r1", deleted: false, canUndo: false, pending: false, error: OFFLINE_WRITE });
});
