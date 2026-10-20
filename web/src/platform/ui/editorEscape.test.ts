import { expect, test } from "vitest";
import { editorEscape } from "./editorEscape";

test("while Discard changes? is up, Escape is its Keep editing and the caller never hears it", () => {
  let heard = 0;
  const caller = () => {
    heard++;
    return true;
  };
  expect(editorEscape(true, true, caller)).toBe("keepEditing");
  expect(heard).toBe(0);
});

test("otherwise the caller hears it first, and one that takes it keeps the sheet up without asking", () => {
  expect(editorEscape(false, true, () => true)).toBe("caller");
  expect(editorEscape(false, false, () => true)).toBe("caller");
});

test("one the caller leaves asks on a dirty sheet and closes a clean one", () => {
  expect(editorEscape(false, true, () => false)).toBe("askDiscard");
  expect(editorEscape(false, false, () => false)).toBe("close");
});
