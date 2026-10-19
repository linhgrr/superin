import { expect, test } from "vitest";
import { ApiError } from "./errors";
import { createHttp } from "./http";
import { TokenStore, type Kv, type TokenPair } from "./session";

const pair = (n: number) => ({ access_token: `a${n}`, refresh_token: `r${n}`, user_id: "u" }) as TokenPair;
const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
const envelope = (code: string) => ({ error: { code, params: {}, request_id: "r" } });

async function setup(handler: (req: Request) => Response | Promise<Response>) {
  const store = await TokenStore.open(memKv());
  store.save(pair(1));
  const seen: Request[] = [];
  const http = createHttp({
    baseUrl: "https://api.test",
    store,
    fetchImpl: async (req: Request) => {
      seen.push(req.clone());
      return handler(req);
    },
  });
  return { store, http, seen };
}

test("attaches the bearer up front", async () => {
  const { http, seen } = await setup(() => json(200, {}));
  await http.fetch("/v1/store/apps");
  expect(seen[0].headers.get("authorization")).toBe("Bearer a1");
});

test("a 401 refreshes once, stores the new pair, and retries with it", async () => {
  const { http, store, seen } = await setup((req) => {
    if (req.url.endsWith("/v1/auth/refresh")) return json(200, pair(2));
    return req.headers.get("authorization") === "Bearer a2" ? json(200, { ok: true }) : json(401, envelope("invalid_token"));
  });
  const res = await http.fetch("/v1/store/apps");
  expect(res.status).toBe(200);
  expect(store.load()).toEqual(pair(2));
  expect(seen.filter((r) => r.url.endsWith("/v1/auth/refresh"))).toHaveLength(1);
});

test("two concurrent 401s share one refresh", async () => {
  const { http, seen } = await setup((req) => {
    if (req.url.endsWith("/v1/auth/refresh")) return json(200, pair(2));
    return req.headers.get("authorization") === "Bearer a2" ? json(200, {}) : json(401, envelope("invalid_token"));
  });
  await Promise.all([http.fetch("/v1/a"), http.fetch("/v1/b")]);
  expect(seen.filter((r) => r.url.endsWith("/v1/auth/refresh"))).toHaveLength(1);
});

test("only a 401 from refresh signs out; a 503 keeps the session", async () => {
  const down = await setup((req) => (req.url.endsWith("/refresh") ? json(503, envelope("service_unavailable")) : json(401, envelope("invalid_token"))));
  await expect(down.http.fetch("/v1/x")).rejects.toBeInstanceOf(ApiError);
  expect(down.store.isSignedIn()).toBe(true);

  const dead = await setup((req) => (req.url.endsWith("/refresh") ? json(401, envelope("token_reuse_detected")) : json(401, envelope("invalid_token"))));
  await expect(dead.http.fetch("/v1/x")).rejects.toBeInstanceOf(ApiError);
  expect(dead.store.isSignedIn()).toBe(false);
});

test("a retry for an account that signed out meanwhile is refused, and the new session is untouched", async () => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  const { http, store } = await setup(async (req) => {
    if (req.url.endsWith("/refresh")) return json(200, pair(2));
    if (req.headers.get("authorization") === "Bearer a1") {
      await gate;
      return json(401, envelope("invalid_token"));
    }
    return json(200, {});
  });
  const pending = http.fetch("/v1/apps/todo/tasks", { method: "POST", body: "{}" });
  store.save(pair(7)); // another account signs in while the request is in flight
  release();
  await expect(pending).rejects.toMatchObject({ code: "invalid_token", status: 401 });
  expect(store.load()).toEqual(pair(7));
});

test("errors decode the envelope; garbage becomes unknown_error", async () => {
  const a = await setup(() => json(409, envelope("conflict")));
  await expect(a.http.fetch("/v1/x")).rejects.toMatchObject({ code: "conflict", status: 409 });
  const b = await setup(() => new Response("<html>", { status: 502 }));
  await expect(b.http.fetch("/v1/x")).rejects.toMatchObject({ code: "unknown_error", status: 502 });
});

test("entitlement refusals signal only for plugin routes", async () => {
  const { http } = await setup(() => json(403, envelope("premium_required")));
  let signals = 0;
  http.onEntitlementRejected(() => signals++);
  await expect(http.fetch("/v1/store/apps/x/install", { method: "POST" })).rejects.toBeInstanceOf(ApiError);
  expect(signals).toBe(0);
  await expect(http.fetch("/v1/apps/todo/tasks")).rejects.toBeInstanceOf(ApiError);
  expect(signals).toBe(1);
});
