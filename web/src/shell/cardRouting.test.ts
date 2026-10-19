import { describe, expect, it } from "vitest";
import { decodeParams, routeOf } from "@/platform/routes";
import { routeForApp, routeForCard } from "./cardRouting";

// ChatCardRoutingTest.kt, one test each.
const todo = { app_id: "todo", title: "t" };

describe("routeForCard", () => {
  it("a card is tappable when the entitled set contains its app", () => {
    expect(routeForCard(todo, new Set(["todo"]), new Set(["todo"]))).toBe("apps/todo");
  });

  it("a card is not tappable once uninstalled, even though its app is still bundled", () => {
    expect(routeForCard(todo, new Set(), new Set(["todo"]))).toBeNull();
  });

  it("an unknown entitled set falls back to the bundled set", () => {
    expect(routeForCard(todo, null, new Set(["todo"]))).toBe("apps/todo");
  });

  it("an unknown entitled set still rejects an app that isn't bundled either", () => {
    expect(routeForCard({ app_id: "ghost", title: "t" }, null, new Set(["todo"]))).toBeNull();
  });

  it("an entitled app this build never bundled is still not tappable", () => {
    expect(routeForCard({ app_id: "newapp", title: "t" }, new Set(["newapp"]), new Set(["todo"]))).toBeNull();
  });

  it("a card carries its params into the route", () => {
    const route = routeForCard({ ...todo, params: { taskId: "abc" } }, new Set(["todo"]), new Set(["todo"]));
    expect(decodeParams(route!.slice(route!.indexOf("=") + 1))).toEqual({ taskId: "abc" });
  });

  it("a card with no params routes exactly as it did before params existed", () => {
    expect(routeForCard(todo, new Set(["todo"]), new Set(["todo"]))).toBe(routeOf("todo"));
  });

  it("params never make an unbundled or unentitled card tappable", () => {
    const card = { ...todo, params: { taskId: "abc" } };
    expect(routeForCard(card, new Set(), new Set(["todo"]))).toBeNull();
    expect(routeForCard(card, new Set(["todo"]), new Set())).toBeNull();
  });

  it("the route matches what the registry would produce", () => {
    expect(routeForCard(todo, new Set(["todo"]), new Set(["todo"]))).toBe(routeOf("todo"));
  });
});

describe("routeForApp", () => {
  it("an installed app this build bundles routes to its destination", () => {
    expect(routeForApp("todo", new Set(["todo"]))).toBe(routeOf("todo"));
  });

  it("an installed app this build never bundled has no destination", () => {
    expect(routeForApp("newapp", new Set(["todo"]))).toBeNull();
  });
});
