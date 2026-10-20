import { expect, test } from "vitest";
import { errorShown, failing, loadFailed, refreshing, type ScreenState } from "./screenState";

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

test("a load that fails offline over content keeps it quietly and stops the pull", () => {
  const shown: ScreenState<number> = { kind: "data", value: 1, refreshing: true };
  expect(loadFailed(shown, msg, true)).toEqual({ kind: "data", value: 1, refreshing: false });
});

test("a load that fails online, or over nothing, is failing()", () => {
  const shown: ScreenState<number> = { kind: "data", value: 1 };
  expect(loadFailed(shown, msg, false)).toEqual(failing(shown, msg, true));
  expect(loadFailed(shown, msg, false, false)).toEqual(failing(shown, msg, false));
  expect(loadFailed({ kind: "loading" }, msg, true)).toEqual({ kind: "error", message: msg });
});
