import { afterEach, expect, test, vi } from "vitest";

const KEYS = [
  "NEXT_PUBLIC_FIREBASE_API_KEY",
  "NEXT_PUBLIC_FIREBASE_PROJECT_ID",
  "NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID",
  "NEXT_PUBLIC_FIREBASE_APP_ID",
  "NEXT_PUBLIC_FIREBASE_VAPID_KEY",
];
afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  vi.resetModules();
});

/** fcm.ts reads its env once, at load, as Next inlines it at build. */
async function fcmWith(env: Record<string, string>) {
  for (const k of KEYS) vi.stubEnv(k, env[k] ?? "");
  vi.resetModules();
  return import("./fcm");
}

test("push stays out of sight until every Firebase value is set", async () => {
  const all = Object.fromEntries(KEYS.map((k) => [k, "x"]));
  expect((await fcmWith(all)).pushConfigured()).toBe(true);
  for (const k of KEYS) expect((await fcmWith({ ...all, [k]: " " })).pushConfigured(), k).toBe(false);
  expect((await fcmWith({})).pushConfigured()).toBe(false);
});

test("with nothing configured there is no token, and nothing is asked of the browser", async () => {
  const register = vi.fn(async () => ({}));
  vi.stubGlobal("Notification", { permission: "granted" });
  vi.stubGlobal("navigator", { serviceWorker: { register, ready: Promise.resolve({}) } });
  expect(await (await fcmWith({})).fcmToken()).toBeNull();
  expect(register).not.toHaveBeenCalled();
});

test("the worker registers at boot in production only", async () => {
  const register = vi.fn(async () => ({}));
  vi.stubGlobal("navigator", { serviceWorker: { register } });
  const { registerServiceWorker } = await fcmWith({});
  registerServiceWorker(false);
  expect(register).not.toHaveBeenCalled();
  registerServiceWorker(true);
  expect(register).toHaveBeenCalledWith("/sw.js");
});

test("a browser without service workers registers nothing and does not throw", async () => {
  vi.stubGlobal("navigator", {});
  const { registerServiceWorker } = await fcmWith({});
  expect(() => registerServiceWorker(true)).not.toThrow();
});
