import { expect, test } from "vitest";
import { createHttp } from "@/platform/http";
import { memSnapshots, setOnline } from "@/platform/fakeHttp";
import { TokenStore, type Kv, type TokenPair } from "@/platform/session";
import { NotificationsController } from "./NotificationsController";
import { createNotificationApi } from "./storeApi";

const PREFS_BODY = { prefs: [{ app_id: "todo", enabled: true }, { app_id: "calendar", enabled: false }] };

const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};
/** The real createNotificationApi over createHttp, answered by `handler`: the Kotlin tests drive the wire too. */
async function controller(handler: (req: Request) => Response | Promise<Response>, ask: () => void = () => {}) {
  const store = await TokenStore.open(memKv());
  store.save({ access_token: "a", refresh_token: "r", user_id: "u" } as TokenPair);
  const http = createHttp({ baseUrl: "https://api.test", store, fetchImpl: async (req) => handler(req) });
  return new NotificationsController(createNotificationApi(http), ask);
}
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
const noContent = () => new Response(null, { status: 204 });
const flush = () => new Promise((r) => setTimeout(r, 0));

test("refresh loads preferences from the real json response", async () => {
  const c = await controller((req) => {
    expect(req.method).toBe("GET");
    expect(new URL(req.url).pathname).toBe("/v1/notifications/prefs");
    return json(200, PREFS_BODY);
  });

  c.refresh();
  await flush();

  expect(c.getState()).toEqual({ todo: true, calendar: false });
});

test("setEnabled flips optimistically and sends the requested preference", async () => {
  const putGate = Promise.withResolvers<void>();
  let putRequest: Request | null = null;
  const c = await controller(async (req) => {
    if (req.method !== "PUT") return json(200, PREFS_BODY);
    putRequest = req.clone();
    await putGate.promise;
    return noContent();
  });
  c.refresh();
  await flush();
  const observed: Readonly<Record<string, boolean>>[] = [];
  c.subscribe(() => observed.push(c.getState()));

  c.setEnabled("todo", false);
  await flush();

  expect(observed.at(-1)?.todo).toBe(false);
  const put = putRequest as Request | null;
  expect(put?.method).toBe("PUT");
  expect(new URL(put!.url).pathname).toBe("/v1/notifications/prefs/todo");
  expect(await put!.json()).toEqual({ enabled: false });

  putGate.resolve();
  await flush();
});

test("a failed preference update reverts the optimistic value", async () => {
  const putGate = Promise.withResolvers<void>();
  const c = await controller(async (req) => {
    if (req.method !== "PUT") return json(200, PREFS_BODY);
    await putGate.promise;
    return json(500, { error: { code: "server_error" } });
  });
  c.refresh();
  await flush();

  c.setEnabled("todo", false);
  await flush();
  expect(c.getState().todo).toBe(false);

  putGate.resolve();
  await flush();

  expect(c.getState().todo).toBe(true);
});

test("a second toggle for the same app is ignored while its put is pending", async () => {
  const putGate = Promise.withResolvers<void>();
  let putCalls = 0;
  const c = await controller(async (req) => {
    if (req.method !== "PUT") return json(200, PREFS_BODY);
    putCalls++;
    await putGate.promise;
    return noContent();
  });
  c.refresh();
  await flush();

  c.setEnabled("todo", false);
  await flush();
  c.setEnabled("todo", true);
  await flush();

  expect(putCalls).toBe(1);
  expect(c.getState().todo).toBe(false);

  putGate.resolve();
  await flush();
  expect(c.getState().todo).toBe(false);
});

// MainActivity's onToggleNotifications: switching one on asks first; the switch records the intent either way.
test("switching notifications on asks for the permission first; switching off asks nothing", async () => {
  let asks = 0;
  const c = await controller(() => noContent(), () => asks++);
  c.setEnabled("todo", false);
  expect(asks).toBe(0);
  c.setEnabled("todo", true); // still pending: the write is guarded, the ask is not
  expect(asks).toBe(1);
  await flush();
});

test("offline, a switch does not move, asks nothing and sends nothing", async () => {
  const seen: string[] = [];
  let asked = 0;
  const c = await controller(
    (req) => (seen.push(req.method), req.method === "GET" ? json(200, PREFS_BODY) : noContent()),
    () => void asked++,
  );
  c.refresh();
  await flush();
  setOnline(false);
  c.setEnabled("calendar", true);
  await flush();
  expect(c.getState()).toEqual({ todo: true, calendar: false });
  expect(seen).toEqual(["GET"]);
  expect(asked).toBe(0);
});

test("until the server answers, the switches saved last time show, and the next visit asks again", async () => {
  const saved = memSnapshots();
  const first = await controller(() => json(200, PREFS_BODY));
  first.refresh();
  await flush();
  expect(saved.get("shell:notifications")).toMatchObject({ value: { todo: true, calendar: false } });
  let asks = 0;
  const cold = await controller(() => (asks++, Promise.reject(new TypeError("Failed to fetch"))));
  cold.refresh();
  await flush();
  expect(cold.getState()).toEqual({ todo: true, calendar: false });
  cold.refreshIfUnloaded();
  await flush();
  expect(asks).toBe(2);
});

test("a switch the server took is saved too", async () => {
  const saved = memSnapshots();
  const c = await controller((req) => (req.method !== "PUT" ? json(200, PREFS_BODY) : new Response(null, { status: 204 })));
  c.refresh();
  await flush();
  c.setEnabled("calendar", true);
  await flush();
  expect(saved.get("shell:notifications")).toMatchObject({ value: { todo: true, calendar: true } });
});
