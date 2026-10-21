import { expensesNotification } from "@/apps/expenses/expensesLogic";
import { remindersNotification } from "@/apps/reminders/remindersLogic";
import { todoNotification } from "@/apps/todo/todoLogic";
import type { AppNotification, NotificationArg } from "@/platform/AppEntry";
import { routeOf } from "@/platform/routes";
import type { Locale, Translator } from "@/platform/strings";

export type Notifier = (data: Readonly<Record<string, string>>, locale: Locale) => AppNotification | null;

/**
 * Each bundled plugin's push builder, by app id: what AppRegistry's entries hand NotificationPresenter, without the
 * React every AppEntry carries, so the service worker can bundle it. pushContent.test.ts pins it to BUNDLED.
 */
export const NOTIFIERS: Readonly<Record<string, Notifier>> = {
  expenses: expensesNotification, reminders: remindersNotification, todo: todoNotification,
};

/** What one push shows (NotificationPresenter.Content). A null route opens the app where it is. */
export type PushContent = { title: string; body: string | null; route: string | null };

/**
 * The data map of an FCM web push, which arrives as `{"data": {...}, "from": …, "fcmMessageId": …}`. Anything
 * else reads as empty, and a non-string value is dropped rather than shown.
 */
export function pushData(payload: unknown): Record<string, string> {
  const data = typeof payload === "object" && payload !== null ? (payload as { data?: unknown }).data : undefined;
  if (typeof data !== "object" || data === null) return {};
  return Object.fromEntries(Object.entries(data).filter((e): e is [string, string] => typeof e[1] === "string"));
}

export const fallbackContent = (t: Translator["t"]): PushContent => ({
  title: t("push_notification_fallback_title"),
  body: null,
  route: null,
});

/**
 * NotificationPresenter.resolve: a composed message verbatim, else the plugin's own builder, else the fallback. The
 * builder gets the translator's locale, and an argument that is one of the plugin's string keys reads in it.
 */
export function pushContent(
  data: Readonly<Record<string, string>>,
  translator: Translator,
  notifiers: Readonly<Record<string, Notifier>> = NOTIFIERS,
): PushContent {
  const { t, locale } = translator;
  if (data.type === "agent_message") {
    // Already localized by the agent and shown verbatim; the composed path always opens Chat. A blank body is
    // no body, as Android skips setContentText for it.
    return {
      title: data.title?.trim() ? data.title : fallbackContent(t).title,
      body: data.body?.trim() ? data.body : null,
      route: "chat",
    };
  }
  const appId = data.app_id;
  const n = appId !== undefined && Object.hasOwn(notifiers, appId) ? notifiers[appId](data, locale) : null;
  const arg = (a: NotificationArg) => (typeof a === "string" ? a : t(a.key));
  return appId !== undefined && n
    ? {
        title: t(n.titleKey, ...(n.titleArgs ?? []).map(arg)),
        body: t(n.bodyKey, ...n.bodyArgs.map(arg)),
        route: routeOf(appId, n.params),
      }
    : fallbackContent(t);
}
