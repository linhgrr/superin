import { expect, test } from "vitest";
import { routeOf } from "@/platform/routes";
import { makeTranslator } from "@/platform/strings";
import { BUNDLED } from "../bundled";
import { NOTIFIERS, pushContent, pushData } from "./pushContent";

const en = makeTranslator("en");
const vi = makeTranslator("vi");
const FALLBACK = { title: en.t("push_notification_fallback_title"), body: null, route: null };

// PushNotificationTest.kt
test("remote message data passes through unchanged", () => {
  const data = { type: "todo_due", todo_id: "42", title: "Buy milk" };
  expect(pushData({ data, from: "497645582952", fcmMessageId: "m1" })).toEqual(data);
});

test("todo due presentation is localized and carries the plugin route", () => {
  const data = { app_id: "todo", type: "todo_due", todo_id: "42", title: "Buy milk" };
  const n = NOTIFIERS.todo(data)!;
  expect(pushContent(data, en.t)).toEqual({
    title: en.t(n.titleKey),
    body: en.t(n.bodyKey, "Buy milk"),
    route: routeOf("todo", { taskId: "42" }),
  });
});

test("unknown notification type uses fallback content without a deep link", () => {
  expect(pushContent({ type: "future_type", title: "Ignored" }, en.t)).toEqual(FALLBACK);
});

test("missing notification type uses fallback content without a deep link", () => {
  expect(pushContent({ title: "Ignored" }, en.t)).toEqual(FALLBACK);
});

test("agent message renders verbatim title and body and opens chat", () => {
  expect(pushContent({ type: "agent_message", title: "Reminder", body: "Buy milk is due soon" }, en.t)).toEqual({
    title: "Reminder",
    body: "Buy milk is due soon",
    route: "chat",
  });
});

test("agent message with a blank title uses the fallback title", () => {
  expect(pushContent({ type: "agent_message", title: "", body: "some body" }, en.t).title).toBe(FALLBACK.title);
  expect(pushContent({ type: "agent_message", title: "  ", body: "some body" }, en.t).title).toBe(FALLBACK.title); // ifBlank
});

test("agent message with a blank body shows no body", () => {
  expect(pushContent({ type: "agent_message", title: "Reminder", body: "" }, en.t).body).toBeNull();
  expect(pushContent({ type: "agent_message", title: "Reminder", body: " \n" }, en.t).body).toBeNull();
  expect(pushContent({ type: "agent_message", title: "Reminder" }, en.t).body).toBeNull();
});

// Web only.
test("the fallback title is the real string, not its key", () => {
  expect(FALLBACK.title).toBe("Superin");
});

test("a reminder reads the user's own words in the app language and opens Reminders", () => {
  expect(pushContent({ app_id: "reminders", type: "reminder", text: "Đi tắm" }, vi.t)).toEqual({
    title: vi.t("reminders_push_title"),
    body: vi.t("reminders_push_body", "Đi tắm"),
    route: routeOf("reminders"),
  });
});

test("an app this build does not bundle, a push its plugin refuses, or a prototype key falls back", () => {
  expect(pushContent({ app_id: "calendar", type: "event" }, en.t)).toEqual(FALLBACK);
  expect(pushContent({ app_id: "todo", type: "todo_due" }, en.t)).toEqual(FALLBACK); // no todo_id
  expect(pushContent({ app_id: "constructor", type: "x" }, en.t)).toEqual(FALLBACK);
});

test("a payload with no data map reads as empty, and non-string values are dropped", () => {
  expect(pushData(undefined)).toEqual({});
  expect(pushData("text")).toEqual({});
  expect(pushData({ notification: { title: "x" } })).toEqual({});
  expect(pushData({ data: { type: "todo_due", n: 3, o: { a: "b" } } })).toEqual({ type: "todo_due" });
});

// The worker cannot reach AppEntry (it carries React), so NOTIFIERS is a copy. It must stay the same functions.
test("every bundled plugin's push builder is the service worker's, and nothing more", () => {
  for (const e of BUNDLED) expect(NOTIFIERS[e.appId], e.appId).toBe(e.notification);
  for (const id of Object.keys(NOTIFIERS)) expect(BUNDLED.some((e) => e.appId === id), id).toBe(true);
});
