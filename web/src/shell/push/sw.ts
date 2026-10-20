// The service worker, built into public/sw.js by `npm run sw` (sw.vite.config.mts). Plain Push API, no Firebase:
// FCM delivers a web push as JSON {"data": {...}}. Everything here must stay React-free (plan 4 Global Constraints).
import { get } from "idb-keyval";
import { pickLocale, type Locale } from "@/platform/strings";
import { openRoute, PUSH_LOCALE_KEY, showPush, type ClientsLike } from "./swHandlers";

type Waitable = { waitUntil(p: Promise<unknown>): void };
type WorkerGlobal = {
  addEventListener(type: "install", fn: () => void): void;
  addEventListener(type: "activate", fn: (e: Waitable) => void): void;
  addEventListener(type: "push", fn: (e: Waitable & { data: { json(): unknown } | null }) => void): void;
  addEventListener(type: "notificationclick", fn: (e: Waitable & { notification: Notification }) => void): void;
  skipWaiting(): Promise<void>;
  clients: ClientsLike & { claim(): Promise<void> };
  registration: ServiceWorkerRegistration;
  navigator: { language: string };
};
const sw = globalThis as unknown as WorkerGlobal;

const locale = async (): Promise<Locale> => {
  const saved = await get(PUSH_LOCALE_KEY);
  return saved === "en" || saved === "vi" ? saved : pickLocale([sw.navigator.language]);
};

// A new worker takes over at once: it carries no caches yet (Plan 5), so there is nothing to keep consistent.
sw.addEventListener("install", () => void sw.skipWaiting());
sw.addEventListener("activate", (e) => e.waitUntil(sw.clients.claim()));
sw.addEventListener("push", (e) =>
  e.waitUntil(
    showPush(() => e.data?.json(), {
      locale,
      show: (title, options) => sw.registration.showNotification(title, options),
    }),
  ),
);
sw.addEventListener("notificationclick", (e) => {
  e.notification.close();
  const route = (e.notification.data as { route?: unknown } | null)?.route;
  e.waitUntil(openRoute(typeof route === "string" ? route : null, sw.clients));
});
