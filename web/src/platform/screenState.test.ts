import { expect, test } from "vitest";
import { errorShown, failing, refreshing, type ScreenState } from "./screenState";

const msg = { key: "superin_error_network" };
const data: ScreenState<number[]> = { kind: "data", value: [1], error: msg, reloadFailed: true };

test("refreshing over data clears the error and flags the pull", () => {
  expect(refreshing(data)).toEqual({ kind: "data", value: [1], error: undefined, reloadFailed: false, refreshing: true });
});

test("refreshing leaves loading and error untouched", () => {
  const loading: ScreenState<number[]> = { kind: "loading" };
  const error: ScreenState<number[]> = { kind: "error", message: msg };
  expect(refreshing(loading)).toBe(loading);
  expect(refreshing(error)).toBe(error);
});

test("errorShown clears the error and the reload flag, keeping the rows", () => {
  expect(errorShown(data)).toEqual({ kind: "data", value: [1], error: undefined, reloadFailed: false });
  const loading: ScreenState<number[]> = { kind: "loading" };
  expect(errorShown(loading)).toBe(loading);
});

test("a failed reload over data keeps the rows and stops the pull", () => {
  const s = failing(refreshing(data), msg, true);
  expect(s).toMatchObject({ kind: "data", value: [1], error: msg, refreshing: false, reloadFailed: true });
});
