import { expect, test } from "vitest";
import { shouldPlay } from "./InstallMoment";

test("shouldPlay needs a key and animators on", () => {
  expect(shouldPlay(true, "todo")).toBe(true);
  expect(shouldPlay(true, null)).toBe(false);
  expect(shouldPlay(false, "todo")).toBe(false);
});
