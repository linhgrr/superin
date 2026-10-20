import { expect, test } from "vitest";
import { createHttp } from "@/platform/http";
import { TokenStore, type Kv, type TokenPair } from "@/platform/session";
import { AuthService } from "./authService";

const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};
const pair = { access_token: "a", refresh_token: "r", user_id: "u" } as TokenPair;

async function setup(handler: (req: Request) => Response) {
  const store = await TokenStore.open(memKv());
  const calls: string[] = [];
  const http = createHttp({
    baseUrl: "https://api.test",
    store,
    fetchImpl: async (req) => {
      calls.push(`${req.method} ${new URL(req.url).pathname}`);
      return handler(req);
    },
  });
  const order: string[] = [];
  const auth = new AuthService(http, store, { beforeLogout: async () => void order.push("beforeLogout") });
  return { store, calls, auth, order };
}

test("sign-in posts the id token and stores the pair", async () => {
  const { auth, store, calls } = await setup(() => Response.json(pair));
  await auth.signInWithGoogle("idt");
  expect(calls).toEqual(["POST /v1/auth/google"]);
  expect(store.load()).toEqual(pair);
});

test("logout runs beforeLogout, revokes the refresh token, and clears even when the server fails", async () => {
  const { auth, store, calls, order } = await setup((req) =>
    req.url.endsWith("/google") ? Response.json(pair) : new Response("", { status: 503 }),
  );
  await auth.signInWithGoogle("idt");
  await auth.logout();
  expect(order).toEqual(["beforeLogout"]);
  expect(calls).toContain("POST /v1/auth/logout");
  expect(store.isSignedIn()).toBe(false);
});

// AuthServiceTest.kt: the unregister needs the bearer, so it runs while the session is still there.
test("logout invokes device unregistration before clearing the session", async () => {
  const store = await TokenStore.open(memKv());
  store.save(pair);
  const events: string[] = [];
  const http = createHttp({
    baseUrl: "https://api.test",
    store,
    fetchImpl: async () => {
      events.push("server logout");
      return new Response(null, { status: 204 });
    },
  });
  await new AuthService(http, store, {
    beforeLogout: async () => {
      expect(store.isSignedIn()).toBe(true);
      events.push("device unregister");
    },
  }).logout();
  expect(events).toEqual(["device unregister", "server logout"]);
  expect(store.isSignedIn()).toBe(false);
});
