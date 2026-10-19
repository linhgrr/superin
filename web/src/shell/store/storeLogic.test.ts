import { describe, expect, test } from "vitest";
import type { ScreenState } from "@/platform/screenState";
import type { StoreAppOut } from "./storeApi";
import { appStatus, entitledApps, installedApps, storeAction, type StoreContent } from "./storeLogic";

const content = (apps: StoreAppOut[]): StoreContent => ({ apps, pending: new Set() });

describe("StoreActionTest", () => {
  const app = (installed: boolean, entitled: boolean, premium = false): StoreAppOut =>
    ({ id: "todo", name: "Todo", icon: "✅", premium, installed, entitled, notifications: false });

  test("an app this build does not bundle offers nothing", () => {
    expect(storeAction(app(false, false), false)).toBeNull();
  });

  test("an uninstalled app offers install", () => {
    expect(storeAction(app(false, false), true)).toBe("install");
  });

  test("an installed entitled app offers open", () => {
    expect(storeAction(app(true, true), true)).toBe("open");
  });

  test("an installed app whose premium lapsed offers upgrade", () => {
    expect(storeAction(app(true, false, true), true)).toBe("upgrade");
  });
});

describe("AppStatusTest", () => {
  const app = (notifies = true, entitled = true): StoreAppOut =>
    ({ id: "todo", name: "Todo", icon: "", premium: false, installed: true, entitled, notifications: notifies });

  test("an entitled app whose notifications are on is active", () => {
    expect(appStatus(app(), true, true)).toBe("active");
  });

  test("a pref turned off mutes a notifying app", () => {
    expect(appStatus(app(), false, true)).toBe("notificationsOff");
  });

  test("the OS switch off mutes a notifying app", () => {
    expect(appStatus(app(), true, false)).toBe("notificationsOff");
  });

  test("an unknown pref with the OS on is active", () => {
    expect(appStatus(app(), undefined, true)).toBe("active");
  });

  test("an app that never notifies is active whatever the OS says", () => {
    expect(appStatus(app(false), false, false)).toBe("active");
  });

  test("a lapsed entitlement wins over muted notifications", () => {
    expect(appStatus(app(true, false), false, false)).toBe("premiumEnded");
  });
});

describe("InstalledAppsTest", () => {
  const app = (id: string, installed: boolean, entitled = installed): StoreAppOut =>
    ({ id, name: id, icon: "x", premium: false, installed, entitled, notifications: false });

  test("entitled apps are unknown while the store list is still loading", () => {
    // null, not []: "not answered yet" and "installed nothing" are different facts.
    expect(entitledApps({ kind: "loading" })).toBeNull();
  });

  test("entitled apps are unknown when the store request failed", () => {
    expect(entitledApps({ kind: "error", message: { key: "superin_error_server_down" } })).toBeNull();
  });

  test("entitled apps are the installed subset of a loaded catalog", () => {
    const data: ScreenState<StoreContent> = { kind: "data", value: content([app("todo", true), app("notes", false)]) };
    expect(entitledApps(data)).toEqual([app("todo", true)]);
  });

  test("an installed premium app stops being entitled once it expires", () => {
    const data: ScreenState<StoreContent> = { kind: "data", value: content([app("notes", true, false)]) };
    expect(entitledApps(data)).toEqual([]);
  });

  test("but it stays in the installed set, which is the one the Apps tab manages", () => {
    // The counterpart to the test above: an app the user cannot open still has a row they can delete.
    const locked = app("notes", true, false);
    const c = content([locked, app("wallet", false)]);
    expect(installedApps(c)).toEqual([locked]);
    expect(entitledApps({ kind: "data", value: c })).toEqual([]);
  });
});
