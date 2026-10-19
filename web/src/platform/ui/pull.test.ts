import { expect, test } from "vitest";
import { PULL_THRESHOLD, pullOffset, pullTriggers } from "./pull";

test("a pull up or at rest moves nothing", () => {
  expect(pullOffset(0)).toBe(0);
  expect(pullOffset(-30)).toBe(0);
});

test("the pull is rubber-banded and capped", () => {
  expect(pullOffset(100)).toBe(50);
  expect(pullOffset(1000)).toBe(120);
});

test("only a pull past the threshold refreshes", () => {
  expect(pullTriggers(PULL_THRESHOLD * 2 - 2)).toBe(false);
  expect(pullTriggers(PULL_THRESHOLD * 2)).toBe(true);
});
