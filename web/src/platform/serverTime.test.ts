import { expect, test } from "vitest";
import { serverTimeOrNull } from "./serverTime";

test("serverTimeOrNull parses a stamp and is null for anything else", () => {
  expect(serverTimeOrNull("2026-10-19T10:00:00+00:00")).toBe(Date.UTC(2026, 9, 19, 10));
  expect(serverTimeOrNull(null)).toBeNull();
  expect(serverTimeOrNull(undefined)).toBeNull();
  expect(serverTimeOrNull("")).toBeNull();
  expect(serverTimeOrNull("not a date")).toBeNull();
});
