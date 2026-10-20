import { expect, test } from "vitest";
import { INT_MAX, intOrNull } from "./numbers";

test("intOrNull reads a signed integer as Kotlin's toIntOrNull, within Int's range", () => {
  expect(intOrNull("42", INT_MAX)).toBe(42);
  expect(intOrNull("+7", INT_MAX)).toBe(7);
  expect(intOrNull("-2147483648", INT_MAX)).toBe(-2_147_483_648);
  expect(intOrNull("2147483647", INT_MAX)).toBe(INT_MAX);
  expect(intOrNull("2147483648", INT_MAX)).toBeNull();
  expect(intOrNull("-2147483649", INT_MAX)).toBeNull();
  for (const bad of [undefined, "", "1.5", "1e3", " 1", "0x1", "abc", "-"]) expect(intOrNull(bad, INT_MAX)).toBeNull();
});

test("intOrNull without a max reads a Long as far as a double holds it exactly", () => {
  expect(intOrNull("1791000000000")).toBe(1_791_000_000_000);
  expect(intOrNull("9007199254740991")).toBe(Number.MAX_SAFE_INTEGER);
  expect(intOrNull("9007199254740993")).toBeNull();
  expect(intOrNull("-9007199254740993")).toBeNull();
});
