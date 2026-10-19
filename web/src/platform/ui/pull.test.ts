import { expect, test } from "vitest";
import { PULL_THRESHOLD, pullCommits, pullOffset, pullTriggers } from "./pull";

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

test("a move inside the slop decides nothing yet", () => {
  expect(pullCommits(0, 0)).toBe("undecided");
  expect(pullCommits(5, 7)).toBe("undecided");
  expect(pullCommits(-7, -7)).toBe("undecided");
});

test("a mostly downward move past the slop is a pull", () => {
  expect(pullCommits(0, 8)).toBe("pull");
  expect(pullCommits(-6, 12)).toBe("pull");
});

test("an upward or sideways move past the slop gives the gesture back", () => {
  expect(pullCommits(0, -8)).toBe("release");
  expect(pullCommits(12, 6)).toBe("release");
  expect(pullCommits(-10, 10)).toBe("release");
});

test("the slop is adjustable", () => {
  expect(pullCommits(0, 8, 16)).toBe("undecided");
  expect(pullCommits(0, 16, 16)).toBe("pull");
});
