import { expect, test } from "vitest";
import { appIdOfRoute, decodeParams, encodeParams, routeOf, validateEntries } from "./routes";

test("a token Kotlin produced decodes (AppRegistry.encodeParams of {task_id=abc})", () => {
  expect(decodeParams("dGFza19pZD1hYmM")).toEqual({ task_id: "abc" });
});

test("round trip keeps & = space and Vietnamese inside values", () => {
  const params = { q: "a&b=c d", title: "Mua sữa" };
  expect(decodeParams(encodeParams(params))).toEqual(params);
});

test("the token is base64url without padding", () => {
  expect(encodeParams({ a: "b?" })).toMatch(/^[A-Za-z0-9_-]+$/);
});

test("unreadable input is an empty map, never a throw", () => {
  expect(decodeParams(null)).toEqual({});
  expect(decodeParams("")).toEqual({});
  expect(decodeParams("%%%")).toEqual({});
  expect(decodeParams("bm90")).toEqual({ not: "" });
});

test("routes", () => {
  expect(routeOf("todo")).toBe("apps/todo");
  expect(routeOf("todo", {})).toBe("apps/todo");
  expect(routeOf("todo", { task_id: "abc" })).toBe("apps/todo?params=dGFza19pZD1hYmM");
  expect(appIdOfRoute("apps/todo?params=x")).toBe("todo");
  expect(appIdOfRoute("chat")).toBeNull();
});

test("appIdOfRoute matches AppRegistry.appIdOfRoute exactly", () => {
  expect(appIdOfRoute("apps/todo")).toBe("todo");
  expect(appIdOfRoute("apps/todo?params=x")).toBe("todo");
  expect(appIdOfRoute("apps/todo/x")).toBeNull();
  expect(appIdOfRoute("apps/")).toBeNull();
  expect(appIdOfRoute("apps/ ")).toBeNull();
  expect(appIdOfRoute("apps/%20")).toBe("%20");
});

test("duplicate app ids fail loudly instead of one silently winning", () => {
  expect(() => validateEntries([{ appId: "todo" }, { appId: "notes" }, { appId: "todo" }])).toThrow(/todo/);
});

test("distinct app ids validate and come back sorted", () => {
  expect(validateEntries([{ appId: "todo" }, { appId: "expenses" }, { appId: "notes" }]).map((e) => e.appId))
    .toEqual(["expenses", "notes", "todo"]);
});

test("a blank app id is rejected", () => {
  expect(() => validateEntries([{ appId: "  " }])).toThrow(/blank/);
});
