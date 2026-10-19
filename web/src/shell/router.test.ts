import { expect, test } from "vitest";
import { parseRoute } from "./router";

test("hash routes", () => {
  expect(parseRoute("")).toBe("chat");
  expect(parseRoute("#/")).toBe("chat");
  expect(parseRoute("#/profile")).toBe("profile");
  expect(parseRoute("#/apps/todo?params=abc")).toBe("apps/todo?params=abc");
});
