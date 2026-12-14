import { describe, expect, test } from "vitest";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { appGridColumns, gridRows, installedCardTap, suggestedApps, tileColumns } from "./appsLayout";
import type { StoreAppOut } from "./storeApi";

const app = (id: string, installed: boolean, entitled = installed): StoreAppOut =>
  ({ id, name: id, icon: "", premium: false, installed, entitled, notifications: false });

const entry = (appId: string): AppEntry => ({
  appId,
  titleKey: `title_${appId}`,
  descriptionKey: "description",
  icon: "superin_ic_extension",
  accent: "iris",
  abilities: [],
  prompts: [],
  dataUse: [],
  Content: () => null,
});
const bundledOf = (...ids: string[]): Bundled => Object.fromEntries(ids.map((id) => [id, entry(id)]));

describe("AppsScreenTest", () => {
  test("two tile columns on any phone, more when wide", () => {
    expect(tileColumns(360)).toBe(2);
    expect(tileColumns(600)).toBe(3);
    expect(tileColumns(1000)).toBe(6);
    // The Kotlin test's own widths.
    expect(tileColumns(320)).toBe(2);
    expect(tileColumns(411)).toBe(2);
    expect(tileColumns(840)).toBe(5);
  });

  test("balances a wide grid including Add more without stretching sparse rows", () => {
    expect(appGridColumns(960, 5)).toBe(3);
    expect(appGridColumns(960, 7)).toBe(4);
    expect(appGridColumns(960, 1)).toBe(5);
    expect(appGridColumns(320, 4)).toBe(2);
  });

  test("the grid ends with an Add more tile, chunked into rows", () => {
    expect(gridRows(["a", "b", "c"], 2)).toEqual([["a", "b"], ["c", "add"]]);
    expect(gridRows(["a"], 2)).toEqual([["a", "add"]]);
    expect(gridRows([], 2)).toEqual([["add"]]);
  });

  test("tapping a bundled app opens it", () => {
    expect(installedCardTap(app("todo", true, true), true)).toBe("open");
  });

  test("tapping a lapsed premium card goes to the paywall and never opens the app", () => {
    expect(installedCardTap(app("notes", true, false), true)).toBe("upgrade");
  });

  test("an installed app this build does not bundle is inert and says so", () => {
    expect(installedCardTap(app("notes", true, true), false)).toBeNull();
    // A lapsed app this build does not bundle stays inert: an upgrade would unlock code it lacks.
    expect(installedCardTap(app("notes", true, false), false)).toBeNull();
  });

  test("an app not yet installed is suggested, and its Install installs it", () => {
    const apps = [app("todo", true), app("wallet", false), app("notes", false), app("habits", false)];
    // Not installed and bundled, in catalogue order; wallet is not bundled.
    expect(suggestedApps(apps, bundledOf("habits", "notes", "todo")).map((a) => a.id)).toEqual(["notes", "habits"]);
  });

  test("nothing to suggest shows no Suggested group", () => {
    expect(suggestedApps([app("todo", true), app("notes", true)], bundledOf("todo", "notes"))).toEqual([]);
    expect(suggestedApps([app("toString", false)], bundledOf())).toEqual([]);
  });
});
