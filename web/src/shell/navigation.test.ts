import { expect, test } from "vitest";
import { encodeParams } from "@/platform/routes";
import { litTab, reopensInPlace, screenOf } from "./navigation";

test("tab routes, details and plugin routes are told apart; anything else is chat", () => {
  expect(screenOf("store")).toEqual({ kind: "tab", tab: "store" });
  expect(screenOf("activity")).toEqual({ kind: "detail", name: "activity" });
  expect(screenOf("billing")).toEqual({ kind: "detail", name: "billing" });
  expect(screenOf("apps/todo")).toEqual({ kind: "plugin", appId: "todo", params: {} });
  expect(screenOf("nowhere")).toEqual({ kind: "tab", tab: "chat" });
});

test("a plugin route carries its decoded params", () => {
  expect(screenOf("apps/todo?params=" + encodeParams({ id: "t1" }))).toEqual({
    kind: "plugin",
    appId: "todo",
    params: { id: "t1" },
  });
});

test("Activity keeps the My apps tab selected", () => {
  expect(litTab({ kind: "detail", name: "activity" }, "chat")).toBe("apps");
});

test("billing and a plugin keep the tab they were opened from", () => {
  expect(litTab({ kind: "detail", name: "billing" }, "profile")).toBe("profile");
  expect(litTab({ kind: "plugin", appId: "todo", params: {} }, "store")).toBe("store");
});

test("a tab lights itself", () => {
  expect(litTab({ kind: "tab", tab: "profile" }, "chat")).toBe("profile");
});

test("a notification for the plugin on screen reopens it; a tab, a detail or another route does not", () => {
  expect(reopensInPlace("apps/reminders", "apps/reminders")).toBe(true);
  expect(reopensInPlace("chat", "chat")).toBe(false);
  expect(reopensInPlace("activity", "activity")).toBe(false);
  expect(reopensInPlace("apps/todo", "apps/reminders")).toBe(false);
});
