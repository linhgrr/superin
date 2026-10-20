import { expect, test } from "vitest";
import { routeOf } from "@/platform/routes";
import { makeTranslator } from "@/platform/strings";
import { OPEN_MESSAGE, openRoute, showPush, type ClientsLike, type WindowLike } from "./swHandlers";

const en = makeTranslator("en");
const vi = makeTranslator("vi");
const FALLBACK = { title: en.t("push_notification_fallback_title"), options: { body: undefined, data: { route: null } } };

function notifications() {
  const shown: { title: string; options: NotificationOptions }[] = [];
  return { shown, show: async (title: string, options: NotificationOptions) => void shown.push({ title, options }) };
}

test("a push is worded in the app language and carries its route", async () => {
  const n = notifications();
  await showPush(() => ({ data: { app_id: "reminders", type: "reminder", text: "Đi tắm" } }), {
    locale: async () => "vi",
    show: n.show,
  });
  expect(n.shown).toEqual([
    { title: vi.t("reminders_push_title"), options: { body: vi.t("reminders_push_body", "Đi tắm"), data: { route: routeOf("reminders") } } },
  ]);
});

test("a payload that is not JSON still shows the fallback, exactly once", async () => {
  const n = notifications();
  await showPush(() => {
    throw new SyntaxError("Unexpected token");
  }, { locale: async () => "en", show: n.show });
  expect(n.shown).toEqual([FALLBACK]);
});

test("a push with no payload still shows the fallback", async () => {
  const n = notifications();
  await showPush(() => undefined, { locale: async () => "en", show: n.show });
  expect(n.shown).toEqual([FALLBACK]);
});

test("an unreadable language words the push in English rather than dropping it", async () => {
  const n = notifications();
  await showPush(() => ({ data: { type: "agent_message", title: "", body: "Hi" } }), {
    locale: async () => {
      throw new Error("IndexedDB blocked");
    },
    show: n.show,
  });
  expect(n.shown).toEqual([{ title: FALLBACK.title, options: { body: "Hi", data: { route: "chat" } } }]);
});

test("a plugin builder that throws still shows the fallback", async () => {
  const n = notifications();
  await showPush(() => ({ data: { app_id: "todo", type: "todo_due", todo_id: "1" } }), {
    locale: async () => "en",
    show: n.show,
    notifiers: {
      todo: () => {
        throw new Error("bug");
      },
    },
  });
  expect(n.shown).toEqual([FALLBACK]);
});

function clientsWith(windowCount: number) {
  const log: string[] = [];
  const windows: WindowLike[] = Array.from({ length: windowCount }, (_, i) => ({
    focus: async () => void log.push(`focus ${i}`),
    postMessage: (m) => void log.push(`post ${i} ${m.type} ${m.route}`),
  }));
  const clients: ClientsLike = {
    matchAll: async (o) => (log.push(`matchAll ${o.type} ${o.includeUncontrolled}`), windows),
    openWindow: async (url) => void log.push(`open ${url}`),
  };
  return { clients, log };
}

test("a tap with the app open focuses it and hands it the route", async () => {
  const { clients, log } = clientsWith(2);
  await openRoute("apps/todo?params=abc", clients);
  expect(log).toEqual(["matchAll window true", "focus 0", `post 0 ${OPEN_MESSAGE} apps/todo?params=abc`]);
});

test("a tap with the app closed opens it on the route", async () => {
  const { clients, log } = clientsWith(0);
  await openRoute("chat", clients);
  expect(log).toEqual(["matchAll window true", "open /#/chat"]);
});

test("a tap without a route only brings the app forward", async () => {
  const open = clientsWith(1);
  await openRoute(null, open.clients);
  expect(open.log).toEqual(["matchAll window true", "focus 0"]);
  const closed = clientsWith(0);
  await openRoute(null, closed.clients);
  expect(closed.log).toEqual(["matchAll window true", "open /"]);
});
