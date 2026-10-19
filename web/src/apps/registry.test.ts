import { readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { expect, test } from "vitest";
import en from "@/generated/strings/en.json";
import vi from "@/generated/strings/vi.json";
import { PLUGINS } from "./registry";

const here = (p: string) => fileURLToPath(new URL(p, import.meta.url));
const has = (table: { strings: Record<string, string>; plurals: Record<string, unknown> }, key: string) =>
  key in table.strings || key in table.plurals;

/** The backend is the source of truth for which tools exist (tools.py), as the Kotlin test reads it. */
function toolNames(appId: string): string[] {
  const source = readFileSync(here(`../../../apps/${appId}/service/tools.py`), "utf8");
  const names = [...source.matchAll(/@tool\(\s*"([a-z0-9_]+\.[a-z0-9_]+)"/g)].map((m) => m[1]);
  expect(names.length, `${appId}: an @tool( in tools.py was not parsed`).toBe([...source.matchAll(/@tool\(/g)].length);
  return names;
}

// A folder counts once it has an entry, so a plugin's logic-only commit stays green until its UI task registers it.
test("every plugin folder is registered", () => {
  const folders = readdirSync(here("."), { withFileTypes: true })
    .filter((d) => d.isDirectory() && readdirSync(here(d.name)).some((f) => f.endsWith("AppEntry.ts")))
    .map((d) => d.name)
    .sort();
  expect(PLUGINS.map((e) => e.appId).sort()).toEqual(folders);
});

test("no two bundled plugins share a hue", () => {
  const accents = PLUGINS.map((e) => e.accent);
  expect(new Set(accents).size).toBe(accents.length);
});

test("every entry's resources are its own", () => {
  for (const e of PLUGINS) {
    const keys = [
      e.titleKey, e.descriptionKey, ...e.abilities, ...e.prompts.map((p) => p.textKey), ...e.dataUse,
      ...toolNames(e.appId).map((tool) => e.toolLabel?.(tool) ?? ""),
    ];
    for (const key of keys) {
      expect(key.startsWith(`${e.appId}_`), `${e.appId} points at '${key}'`).toBe(true);
      expect(has(en, key) && has(vi, key), `${key} missing from the generated strings`).toBe(true);
    }
    expect(e.icon.startsWith(`${e.appId}_ic_`), `${e.appId} icon ${e.icon}`).toBe(true);
  }
});

test("every entry says what it lets Superin do", () => {
  for (const e of PLUGINS) {
    expect(e.abilities.length, `${e.appId}: abilities`).toBeGreaterThanOrEqual(2);
    expect(e.prompts.length, `${e.appId}: prompts`).toBeGreaterThanOrEqual(2);
    expect(e.dataUse.length, `${e.appId}: data use`).toBeGreaterThanOrEqual(1);
  }
});

test("every tool a plugin's backend registers has a label", () => {
  for (const e of PLUGINS) {
    const tools = toolNames(e.appId);
    expect(tools.length, `${e.appId}: no @tool found`).toBeGreaterThan(0);
    for (const tool of tools) {
      expect(tool.startsWith(`${e.appId}.`)).toBe(true);
      expect(e.toolLabel?.(tool), `${e.appId}: no toolLabel for ${tool}`).toBeTruthy();
    }
  }
});
