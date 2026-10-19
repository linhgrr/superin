import { describe, expect, test } from "vitest";
import { format, makeTranslator, pickLocale } from "./i18n";

describe("format", () => {
  test("positional and sequential specifiers", () => {
    expect(format("%1$s has %2$d tasks", ["Linh", 3])).toBe("Linh has 3 tasks");
    expect(format("%2$s before %1$s", ["a", "b"])).toBe("b before a");
    expect(format("%s and %d", ["x", 5])).toBe("x and 5");
    expect(format("100%% sure", [])).toBe("100% sure");
  });
  test("a missing argument leaves the specifier visible rather than 'undefined'", () => {
    expect(format("%1$s", [])).toBe("%1$s");
  });
});

describe("pickLocale", () => {
  test("Vietnamese only when the first preference is Vietnamese", () => {
    expect(pickLocale(["vi-VN", "en"])).toBe("vi");
    expect(pickLocale(["en-US", "vi"])).toBe("en");
    expect(pickLocale([])).toBe("en");
  });
});

describe("translator", () => {
  test("vi falls back to en for a key it lacks, and an unknown key shows itself", () => {
    const vi = makeTranslator("vi");
    expect(vi.t("superin_error_network")).not.toBe("superin_error_network");
    expect(vi.t("no_such_key_xyz")).toBe("no_such_key_xyz");
  });
  test("plural picks the CLDR category and formats", () => {
    const en = makeTranslator("en");
    expect(en.plural("store_search_results", 1, 1)).toMatch(/1/);
    expect(en.plural("store_search_results", 2, 2)).toMatch(/2/);
  });
});
