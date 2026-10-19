import { expect, onTestFinished, test, vi } from "vitest";
import { loadLanguage, localesFor, saveLanguage } from "./language";

function stubStorage() {
  const kept = new Map<string, string>();
  vi.stubGlobal("localStorage", {
    getItem: (k: string) => kept.get(k) ?? null,
    setItem: (k: string, v: string) => void kept.set(k, v),
    removeItem: (k: string) => void kept.delete(k),
  });
  onTestFinished(() => void vi.unstubAllGlobals());
  return kept;
}

test("the system language is followed until one is chosen", () => {
  expect(localesFor("", ["vi-VN"])).toEqual(["vi-VN"]);
  expect(localesFor("en", ["vi-VN"])).toEqual(["en"]);
});

test("a chosen language is kept, and an unknown stored value follows the system", () => {
  const kept = stubStorage();
  expect(loadLanguage()).toBe("");
  saveLanguage("vi");
  expect(loadLanguage()).toBe("vi");
  kept.set("superin.language", "fr");
  expect(loadLanguage()).toBe("");
});

test("storage that throws reads as the system language", () => {
  vi.stubGlobal("localStorage", {
    getItem: () => {
      throw new Error("blocked");
    },
    setItem: () => {
      throw new Error("blocked");
    },
  });
  onTestFinished(() => void vi.unstubAllGlobals());
  expect(() => saveLanguage("en")).not.toThrow();
  expect(loadLanguage()).toBe("");
});
