import { describe, expect, test } from "vitest";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import type { StoreAppOut } from "./storeApi";
import { storeAction } from "./storeLogic";
import { featuredApp, storeEmptyText, visibleStoreApps } from "./storeView";

const app = (id: string, installed: boolean, name = id): StoreAppOut =>
  ({ id, name, icon: "", premium: false, installed, entitled: installed, notifications: false });

/** TestAppEntry.kt: a title per app, one description shared by every entry. */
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

const STRINGS: Record<string, string> = { title_todo: "Todo", title_notes: "Notes", description: "Ask for anything" };
const t = (key: string) => STRINGS[key] ?? key;

const bundledOf = (...ids: string[]): Bundled => Object.fromEntries(ids.map((id) => [id, entry(id)]));
const bundled = bundledOf("todo", "notes");
/** StoreScreenTest's viewModel(): two apps, neither installed. */
const neither = [app("todo", false, "Todo"), app("notes", false, "Notes")];
/** StoreScreenTest's mixedViewModel(): todo installed, notes not. */
const mixed = [app("todo", true, "Todo"), app("notes", false, "Notes")];
const ids = (apps: StoreAppOut[]) => apps.map((a) => a.id);

describe("FeaturedCardTest", () => {
  test("the first catalogue app this build bundles and the user has not installed is featured", () => {
    const apps = [
      app("todo", true),
      app("wallet", false), // not bundled
      app("notes", false),
      app("habits", false),
    ];
    expect(featuredApp(apps, bundledOf("todo", "notes", "habits"))?.id).toBe("notes");
  });

  test("nothing left to install features nothing", () => {
    expect(featuredApp([app("todo", true), app("wallet", false)], bundledOf("todo"))).toBeNull();
  });
});

describe("StoreScreenTest", () => {
  test("Featured skips an installed app", () => {
    expect(featuredApp(mixed, bundled)?.id).toBe("notes");
  });

  test("the segmented control filters to installed apps, and each segment is a Tab", () => {
    expect(ids(visibleStoreApps(mixed, "all", "", bundled, t))).toEqual(["todo", "notes"]);
    expect(ids(visibleStoreApps(mixed, "installed", "", bundled, t))).toEqual(["todo"]);
  });

  test("typing filters by name ignoring case, and the count is announced", () => {
    expect(ids(visibleStoreApps(neither, "all", "NOTES", bundled, t))).toEqual(["notes"]);
  });

  test("a word from the description matches too", () => {
    expect(visibleStoreApps(neither, "all", "ask", bundled, t)).toHaveLength(2);
    // Only a bundled app has a description to search: the catalogue's name is all an unbundled one offers.
    expect(ids(visibleStoreApps(neither, "all", "ask", bundledOf("todo"), t))).toEqual(["todo"]);
  });

  test("no match says so, inside the current segment", () => {
    const visible = visibleStoreApps(mixed, "installed", "notes", bundled, t);
    expect(visible).toHaveLength(0);
    expect(storeEmptyText("installed", "notes", visible.length)).toBe("store_search_empty");
    expect(storeEmptyText("all", "notes", 1)).toBeNull();
  });

  test("Installed with nothing installed says so, politely", () => {
    const visible = visibleStoreApps(neither, "installed", "", bundled, t);
    expect(storeEmptyText("installed", "", visible.length)).toBe("store_installed_empty");
    expect(storeEmptyText("installed", "  ", 0)).toBe("store_installed_empty");
    expect(storeEmptyText("all", "", 0)).toBeNull();
  });

  test("an app this build does not bundle cannot be installed", () => {
    const notes = neither[1];
    expect(storeAction(notes, Object.hasOwn(bundledOf("todo"), notes.id))).toBeNull();
    expect(storeAction(notes, Object.hasOwn(bundled, notes.id))).toBe("install");
  });
});
