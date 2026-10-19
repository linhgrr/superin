import { describe, expect, test } from "vitest";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import type { StoreAppOut } from "./storeApi";
import { notificationSwitchOn, shownDetail } from "./detail";

const app = (id: string): StoreAppOut =>
  ({ id, name: id, icon: "", premium: false, installed: false, entitled: false, notifications: true });

const entry = (appId: string): AppEntry => ({
  appId,
  titleKey: appId,
  descriptionKey: appId,
  icon: "superin_ic_extension",
  accent: "iris",
  abilities: [],
  prompts: [],
  dataUse: [],
  Content: () => null,
});

describe("shownDetail", () => {
  const apps = [app("todo"), app("wallet")];
  const bundled: Bundled = { todo: entry("todo"), notes: entry("notes") };

  test("no sheet asked for, or one gone from the catalogue or the build, shows nothing", () => {
    expect(shownDetail(null, apps, bundled)).toBeNull();
    expect(shownDetail("ghost", apps, bundled)).toBeNull();
    expect(shownDetail("notes", apps, bundled)).toBeNull(); // bundled, not in the catalogue
    expect(shownDetail("wallet", apps, bundled)).toBeNull(); // in the catalogue, not bundled
    expect(shownDetail("toString", apps, bundled)).toBeNull(); // a prototype key is not a bundled app
  });

  test("an app in the catalogue that this build bundles is shown", () => {
    expect(shownDetail("todo", apps, bundled)).toBe("todo");
  });
});

describe("AppDetailSheetTest", () => {
  test("notifications on but OS permission denied reads off, and one tap asks to enable", () => {
    const on = notificationSwitchOn(true, false);
    expect(on).toBe(false);
    expect(!on).toBe(true); // what the tap hands onToggleNotifications
  });

  test("an unknown pref with the OS on reads on", () => {
    expect(notificationSwitchOn(undefined, true)).toBe(true);
  });

  test("an off pref reads off", () => {
    expect(notificationSwitchOn(false, true)).toBe(false);
    expect(notificationSwitchOn(true, true)).toBe(true);
  });
});
