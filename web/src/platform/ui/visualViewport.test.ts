import { expect, test } from "vitest";
import { keyboardOpen } from "./visualViewport";

test("a keyboard is open only when the visual viewport is clearly shorter than the layout one", () => {
  expect(keyboardOpen({ height: 812, scale: 1 }, 812)).toBe(false);
  // Safari's toolbars and rounding move a few dozen px; a keyboard takes hundreds.
  expect(keyboardOpen({ height: 760, scale: 1 }, 812)).toBe(false);
  expect(keyboardOpen({ height: 480, scale: 1 }, 812)).toBe(true);
});

test("pinch zoom shrinks the visual viewport without being a keyboard", () => {
  expect(keyboardOpen({ height: 406, scale: 2 }, 812)).toBe(false);
  expect(keyboardOpen({ height: 240, scale: 2 }, 812)).toBe(true);
});
