import { expect, test, vi } from "vitest";
import { flush } from "@/platform/fakeHttp";
import type { DeviceApi } from "./deviceApi";
import { PushRegistrar } from "./PushRegistrar";

class FakeDeviceApi implements DeviceApi {
  registered: string[] = [];
  unregistered: string[] = [];
  unregisterAttempts: string[] = [];
  constructor(private fail = false) {}
  async register(token: string) {
    if (this.fail) throw new Error("register failed");
    this.registered.push(token);
  }
  async unregister(token: string) {
    this.unregisterAttempts.push(token);
    if (this.fail) throw new Error("unregister failed");
    this.unregistered.push(token);
  }
}

// PushRegistrarTest.kt
test("registerCurrentToken registers the fetched token", async () => {
  const api = new FakeDeviceApi();
  new PushRegistrar(api, async () => "current-token").registerCurrentToken();
  await flush();
  expect(api.registered).toEqual(["current-token"]);
});

test("registerCurrentToken ignores a missing token", async () => {
  const api = new FakeDeviceApi();
  new PushRegistrar(api, async () => null).registerCurrentToken();
  await flush();
  expect(api.registered).toEqual([]);
});

// vitest fails the run on an unhandled rejection, so reaching the end is the assertion.
test("transport failures do not escape the app scope", async () => {
  const api = new FakeDeviceApi(true);
  const registrar = new PushRegistrar(api, async () => "token");
  registrar.registerCurrentToken();
  await registrar.unregisterCurrentToken();
  await flush();
  expect(api.unregisterAttempts).toEqual(["token"]);
});

test("logout unregistration waits for the current token and swallows failure", async () => {
  const api = new FakeDeviceApi(true);
  await new PushRegistrar(api, async () => "current-token").unregisterCurrentToken();
  expect(api.unregisterAttempts).toEqual(["current-token"]);
  expect(api.unregistered).toEqual([]);
});

// Web only.
test("a token source that throws (no service worker, Firebase refused) escapes neither path", async () => {
  const api = new FakeDeviceApi();
  const registrar = new PushRegistrar(api, async () => {
    throw new Error("messaging/permission-blocked");
  });
  registrar.registerCurrentToken();
  await registrar.unregisterCurrentToken();
  await flush();
  expect(api.registered).toEqual([]);
});

test("logout unregistration gives up after five seconds, so sign-out never hangs", async () => {
  vi.useFakeTimers();
  try {
    const api = new FakeDeviceApi();
    let done = false;
    void new PushRegistrar(api, () => new Promise<string | null>(() => {})).unregisterCurrentToken().then(() => (done = true));
    await vi.advanceTimersByTimeAsync(4_999);
    expect(done).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect(done).toBe(true);
    expect(api.unregisterAttempts).toEqual([]);
  } finally {
    vi.useRealTimers();
  }
});

// Web only: the token that lands after the give-up belongs to a session that has already ended.
test("a token that arrives after the give-up is not unregistered", async () => {
  vi.useFakeTimers();
  try {
    const api = new FakeDeviceApi();
    let deliver: (t: string) => void = () => {};
    void new PushRegistrar(api, () => new Promise<string | null>((r) => (deliver = r))).unregisterCurrentToken();
    await vi.advanceTimersByTimeAsync(5_000);
    deliver("late-token");
    await vi.advanceTimersByTimeAsync(0);
    expect(api.unregisterAttempts).toEqual([]);
  } finally {
    vi.useRealTimers();
  }
});

// Web only: a launch or a grant registers fire-and-forget, and a logout seconds later must not be overtaken by it.
test("a register still in flight at logout lands before the unregister", async () => {
  const log: string[] = [];
  const api: DeviceApi = {
    register: async (t) => void log.push(`register ${t}`),
    unregister: async (t) => void log.push(`unregister ${t}`),
  };
  const first = Promise.withResolvers<string | null>();
  let calls = 0;
  const registrar = new PushRegistrar(api, () => (calls++ === 0 ? first.promise : Promise.resolve("token")));
  registrar.registerCurrentToken();
  const logout = registrar.unregisterCurrentToken();
  await flush();
  expect(log).toEqual([]);
  first.resolve("token");
  await logout;
  expect(log).toEqual(["register token", "unregister token"]);
});

// Web only: a register that never settles (a worker that never activates) gives up on its own clock, so a later
// logout does not wait out a second five seconds behind it.
test("a register that never settles does not hold up a logout started after its own give-up", async () => {
  vi.useFakeTimers();
  try {
    const api = new FakeDeviceApi();
    let calls = 0;
    const registrar = new PushRegistrar(api, () =>
      calls++ === 0 ? new Promise<string | null>(() => {}) : Promise.resolve("token"),
    );
    registrar.registerCurrentToken();
    await vi.advanceTimersByTimeAsync(6_000);
    let done = false;
    void registrar.unregisterCurrentToken().then(() => (done = true));
    await vi.advanceTimersByTimeAsync(10);
    expect(done).toBe(true);
    expect(api.unregistered).toEqual(["token"]);
  } finally {
    vi.useRealTimers();
  }
});
