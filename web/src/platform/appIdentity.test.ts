import { expect, test } from "vitest";
import type { AppEntry, Bundled } from "./AppEntry";
import { accentOf, appIconOf, appNameOf } from "./appIdentity";

const todo = {
  appId: "todo", titleKey: "todo_title", descriptionKey: "todo_description", icon: "superin_ic_add_task",
  accent: "teal", abilities: [], prompts: [], dataUse: [], Content: () => null,
} as unknown as AppEntry;
const bundled: Bundled = { todo };
const t = (k: string) => `T(${k})`;

test("a bundled app draws its own glyph, whatever the catalogue emoji", () => {
  expect(appIconOf("todo", bundled, "📝")).toEqual({ kind: "glyph", name: "superin_ic_add_task" });
});

test("an app this build does not bundle draws the catalogue emoji, else the generic glyph", () => {
  expect(appIconOf("notes", bundled, "🗒️")).toEqual({ kind: "emoji", text: "🗒️" });
  expect(appIconOf("notes", bundled, "  ")).toEqual({ kind: "glyph", name: "superin_ic_extension" });
  expect(appIconOf("notes", bundled, null)).toEqual({ kind: "glyph", name: "superin_ic_extension" });
});

test("accent is the plugin's, else iris", () => {
  expect(accentOf("todo", bundled)).toBe("teal");
  expect(accentOf("notes", bundled)).toBe("iris");
});

test("a bundled app is named in the app language, others by the catalogue", () => {
  expect(appNameOf("todo", bundled, "Todo list", t)).toBe("T(todo_title)");
  expect(appNameOf("notes", bundled, "Notes", t)).toBe("Notes");
});
