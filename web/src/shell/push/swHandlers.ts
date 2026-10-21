// Shared by the service worker (sw.ts) and the page (Shell, push.ts): React-free, no side effects.
import { makeTranslator, type Locale } from "@/platform/strings";
import { fallbackContent, pushContent, pushData, type Notifier, type PushContent } from "./pushContent";

/** The app language, mirrored into IndexedDB by Shell: a worker cannot read localStorage. */
export const PUSH_LOCALE_KEY = "superin.pushLocale";
/** What the worker posts to an open window on a notification tap: show `route`. */
export const OPEN_MESSAGE = "superin.open";
export type OpenMessage = { type: typeof OPEN_MESSAGE; route: string };

export type WindowLike = { focus(): Promise<unknown>; postMessage(message: OpenMessage): void };
export type ClientsLike = {
  matchAll(options: { type: "window"; includeUncontrolled: boolean }): Promise<readonly WindowLike[]>;
  openWindow(url: string): Promise<unknown>;
};

/**
 * One push in, exactly one notification out, whatever arrives: iOS revokes the push subscription of a site whose
 * pushes show nothing. An unreadable payload, an unreadable or hung language or a builder that throws ends in the
 * fallback (logged), where Android's runCatching would show nothing.
 */
export async function showPush(
  read: () => unknown,
  deps: {
    locale(): Promise<Locale>;
    show(title: string, options: NotificationOptions): Promise<void>;
    notifiers?: Readonly<Record<string, Notifier>>;
  },
): Promise<void> {
  let data: Record<string, string> = {};
  try {
    data = pushData(read());
  } catch (e) {
    console.error(e);
  }
  let locale: Locale = "en";
  try {
    // A hung IndexedDB open (WebKit has shipped them) must not swallow the push: give up on the language after 1s.
    locale = await Promise.race([
      deps.locale(),
      new Promise<never>((_, reject) => setTimeout(() => reject(new Error("push locale timed out")), 1000)),
    ]);
  } catch (e) {
    console.error(e);
  }
  const translator = makeTranslator(locale);
  let content: PushContent;
  try {
    content = pushContent(data, translator, deps.notifiers);
  } catch (e) {
    console.error(e);
    content = fallbackContent(translator.t);
  }
  await deps.show(content.title, { body: content.body ?? undefined, data: { route: content.route } });
}

/**
 * A notification tap (NotificationPresenter's content intent). An open window is focused and told where to go, so it
 * keeps its state and Back returns where the user was; with none, the app opens on the route, and the router's Back
 * falls to Chat there. A null route only brings the app forward, as Android's intent without a deep link does.
 * ponytail: trusts openWindow's URL; if iOS opens start_url instead, stash the route in IndexedDB and consume it at boot.
 */
export async function openRoute(route: string | null, clients: ClientsLike): Promise<void> {
  const [open] = await clients.matchAll({ type: "window", includeUncontrolled: true });
  if (open) {
    // Post first: focus() can reject outside the click's activation window, and the route must not be lost with it.
    if (route !== null) open.postMessage({ type: OPEN_MESSAGE, route });
    await open.focus();
    return;
  }
  await clients.openWindow(route === null ? "/" : `/#/${route}`);
}
