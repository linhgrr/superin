import { expect, test } from "vitest";
import type { ScreenState } from "@/platform/screenState";
import { firstAppsDefaults, firstAppsHandOver, selectable } from "./firstApps";
import type { StoreAppOut } from "./storeApi";
import type { StoreContent } from "./storeLogic";

const app = (id: string, o: Partial<StoreAppOut> = {}): StoreAppOut =>
  ({ id, name: id, icon: "", premium: false, installed: false, entitled: false, notifications: false, ...o });
const loaded = (apps: StoreAppOut[]): ScreenState<StoreContent> => ({ kind: "data", value: { apps, pending: new Set() } });

test("todo and reminders are preselected, a premium notes is not", () => {
  const apps = [app("todo"), app("reminders"), app("notes", { premium: true })];
  expect(firstAppsDefaults(apps, new Set(["todo", "reminders", "notes"]))).toEqual(new Set(["todo", "reminders"]));
});

test("an app the build does not bundle is not preselected", () => {
  const apps = [app("todo"), app("reminders")];
  expect(firstAppsDefaults(apps, new Set(["todo"]))).toEqual(new Set(["todo"]));
});

test("a premium todo is excluded", () => {
  const apps = [app("todo", { premium: true }), app("reminders")];
  expect(firstAppsDefaults(apps, new Set(["todo", "reminders"]))).toEqual(new Set(["reminders"]));
});

test("a premium app is selectable only when entitled", () => {
  expect(selectable(app("notes", { premium: true, entitled: true }))).toBe(true);
  expect(selectable(app("notes", { premium: true }))).toBe(false);
});

test("an account with something installed goes straight on", () => {
  expect(firstAppsHandOver(loaded([app("todo", { installed: true, entitled: true })]), 1, false)).toBe(true);
});

test("a failed catalogue goes straight on", () => {
  expect(firstAppsHandOver({ kind: "error", message: { key: "superin_error_network" } }, 0, false)).toBe(true);
});

test("a catalogue listing nothing the build bundles goes straight on", () => {
  expect(firstAppsHandOver(loaded([app("chess")]), 0, false)).toBe(true);
});

// Start's own installs flip `installed` at once; the gate must not hand over a second time under them.
test("a loading catalogue waits, and a started pick never hands over", () => {
  expect(firstAppsHandOver({ kind: "loading" }, 0, false)).toBe(false);
  expect(firstAppsHandOver(loaded([app("todo")]), 1, false)).toBe(false);
  expect(firstAppsHandOver(loaded([app("todo", { installed: true, entitled: true })]), 1, true)).toBe(false);
});
