import { expect, test, vi } from "vitest";
import en from "@/generated/strings/en.json";
import viJson from "@/generated/strings/vi.json";
import { flush } from "@/platform/fakeHttp";
import { notificationsRowOf, onNotificationOpen, Push, pushOffered, pushStatus, type PushEnv, type PushStatus } from "./push";
import { OPEN_MESSAGE } from "./swHandlers";

const ENV: PushEnv = { configured: true, standalone: true, supported: true, permission: "default" };

test("push is offered only in the Home Screen app, once the Firebase values are set", () => {
  expect(pushStatus({ ...ENV, configured: false })).toBe("unavailable");
  expect(pushStatus({ ...ENV, configured: false, standalone: false })).toBe("unavailable");
  expect(pushStatus({ ...ENV, standalone: false })).toBe("needsInstall");
  expect(pushStatus({ ...ENV, standalone: false, supported: false })).toBe("needsInstall");
  expect(pushStatus({ ...ENV, supported: false })).toBe("unavailable"); // a Home Screen app on iOS < 16.4
  expect(pushStatus(ENV)).toBe("off");
  expect(pushStatus({ ...ENV, permission: "denied" })).toBe("blocked");
  expect(pushStatus({ ...ENV, permission: "granted" })).toBe("on");
});

function make(env: PushEnv) {
  const log: string[] = [];
  const dialog = Promise.withResolvers<NotificationPermission>();
  const push = new Push({
    registrar: { registerCurrentToken: () => void log.push("register") },
    env: () => env,
    request: () => (log.push("request"), dialog.promise),
    onAnswered: () => void log.push("answered"),
  });
  return { push, log, dialog };
}

test("the dialog opens inside the tap, and a grant registers this device and tells every reader", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  expect(log).toEqual(["request"]); // synchronously: iOS keeps the gesture only until the first await
  dialog.resolve("granted");
  await flush();
  expect(log).toEqual(["request", "register", "answered"]);
});

test("a denial registers nothing", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  dialog.resolve("denied");
  await flush();
  expect(log).toEqual(["request", "answered"]);
});

test("a second tap while the dialog is up asks nothing more", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  push.ask();
  dialog.resolve("granted");
  await flush();
  expect(log).toEqual(["request", "register", "answered"]);
});

test("a dialog that fails to open frees the next tap", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  dialog.reject(new TypeError("no gesture"));
  await flush();
  push.ask();
  expect(log).toEqual(["request", "answered", "request"]);
});

test("nothing is asked in a browser tab, when refused, when already on, or before push is set up", () => {
  for (const env of [
    { ...ENV, standalone: false },
    { ...ENV, permission: "denied" as const },
    { ...ENV, permission: "granted" as const },
    { ...ENV, configured: false },
  ]) {
    const { push, log } = make(env);
    push.ask();
    expect(log, JSON.stringify(env)).toEqual([]);
  }
});

test("a session start registers only when notifications are already on", () => {
  const on = make({ ...ENV, permission: "granted" });
  on.push.sessionStarted();
  expect(on.log).toEqual(["register"]);
  const off = make(ENV);
  off.push.sessionStarted();
  expect(off.log).toEqual([]);
});

// Ruling P4-4: where nothing can ask (no Firebase values, a browser tab) a notification switch would do nothing.
test("only a device that can ask shows the notification switches", () => {
  const all: PushStatus[] = ["unavailable", "needsInstall", "off", "blocked", "on"];
  expect(all.map(pushOffered)).toEqual([false, false, true, true, true]);
});

test("a request that throws inside the tap frees the next tap and never reaches the caller", async () => {
  const log: string[] = [];
  const push = new Push({
    registrar: { registerCurrentToken: () => void log.push("register") },
    env: () => ENV,
    request: () => {
      log.push("request");
      throw new TypeError("callback-form requestPermission");
    },
    onAnswered: () => void log.push("answered"),
  });
  expect(() => push.ask()).not.toThrow();
  await flush();
  push.ask();
  await flush();
  expect(log).toEqual(["request", "answered", "request", "answered"]);
});

test("a notification tapped while the app is open hands its route over, and nothing else does", () => {
  const container = Object.assign(new EventTarget(), { startMessages: vi.fn() });
  vi.stubGlobal("navigator", { serviceWorker: container });
  try {
    const routes: string[] = [];
    const off = onNotificationOpen((r) => routes.push(r));
    expect(container.startMessages).toHaveBeenCalledOnce();
    const post = (data: unknown) => container.dispatchEvent(new MessageEvent("message", { data }));
    post({ type: OPEN_MESSAGE, route: "plugin/todo" });
    post({ type: "other", route: "chat" });
    post({ type: OPEN_MESSAGE, route: 7 });
    post(null);
    expect(routes).toEqual(["plugin/todo"]);
    off();
    post({ type: OPEN_MESSAGE, route: "chat" });
    expect(routes).toEqual(["plugin/todo"]);
  } finally {
    vi.unstubAllGlobals();
  }
});

// ProfileScreenTest.kt's notifications row, as the status it reads (the Compose half is the report checklist).
test("with notifications off, the row asks for the permission", () => {
  expect(notificationsRowOf("off")).toEqual({ bodyKey: "settings_notifications_off_body", tap: true });
});

test("the notifications row is absent while they are on, or while push is not set up", () => {
  expect(notificationsRowOf("on")).toBeNull();
  expect(notificationsRowOf("unavailable")).toBeNull();
});

test("refused, the row says where Settings is and asks nothing", () => {
  expect(notificationsRowOf("blocked")).toEqual({ bodyKey: "settings_notifications_blocked_body", tap: false });
});

test("in a browser tab, the row explains Add to Home Screen and asks nothing", () => {
  expect(notificationsRowOf("needsInstall")).toEqual({ bodyKey: "settings_notifications_install_body", tap: false });
});

test("every row's words exist in both languages", () => {
  for (const s of ["off", "blocked", "needsInstall"] as const) {
    const key = notificationsRowOf(s)!.bodyKey;
    expect(key in en.strings && key in viJson.strings, key).toBe(true);
  }
});
