import { expect, test } from "vitest";
import { flush } from "@/platform/fakeHttp";
import { Push, pushStatus, type PushEnv } from "./push";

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
