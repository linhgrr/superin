import { describe, expect, test } from "vitest";
import { matchesQuery } from "./search";

describe("StoreSearchTest", () => {
  test("case and Vietnamese accents are ignored, d-bar included", () => {
    expect(matchesQuery("viec", "Việc cần làm")).toBe(true);
    expect(matchesQuery("VIỆC", "viec can lam")).toBe(true);
    expect(matchesQuery("di cho", "Đi chợ")).toBe(true);
  });

  test("any field may match, a null field never does, and a blank query matches everything", () => {
    expect(matchesQuery("spend", "Expenses", "Log spending in one line")).toBe(true);
    expect(matchesQuery("todo", "Expenses", null)).toBe(false);
    expect(matchesQuery("  ", "Expenses")).toBe(true);
  });
});
