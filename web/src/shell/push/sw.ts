// The service worker, built into public/sw.js by `npm run sw` (sw.vite.config.mts); `npm run build` then writes this
// build's file list into out/sw.js (scripts/inject-sw.mjs). Serwist owns install, activate and fetch: it precaches the
// app shell, so a cold open offline still boots (Plan 5). The push listeners are Plan 4's: plain Push API, no
// Firebase (FCM delivers a web push as JSON {"data": {...}}). Everything here stays React-free (the `sw` script checks).
import { get } from "idb-keyval";
import { Serwist, type PrecacheEntry } from "serwist";
import { pickLocale, type Locale } from "@/platform/strings";
import { openRoute, PUSH_LOCALE_KEY, showPush, type ClientsLike } from "./swHandlers";

type Waitable = { waitUntil(p: Promise<unknown>): void };
type WorkerGlobal = {
  addEventListener(type: "push", fn: (e: Waitable & { data: { json(): unknown } | null }) => void): void;
  addEventListener(type: "notificationclick", fn: (e: Waitable & { notification: Notification }) => void): void;
  clients: ClientsLike;
  registration: ServiceWorkerRegistration;
  navigator: { language: string };
  /** scripts/inject-sw.mjs replaces `self.__SW_MANIFEST` with this build's file list; absent in `npm run dev`. */
  __SW_MANIFEST?: (PrecacheEntry | string)[];
};
// The DOM lib types `self` as a Window, and adding the webworker lib conflicts with dom, so the worker's globals are
// described here. Named `self`, because the injection point must read `self.__SW_MANIFEST` in the bundle.
declare const self: WorkerGlobal;

const manifest = self.__SW_MANIFEST;
new Serwist({
  precacheEntries: manifest,
  // A new worker waits until no window of the app is open (Ruling R5-7): an open page keeps the hashed chunks it was
  // built with, which the next deploy no longer serves. A deploy therefore lands on the second cold open.
  skipWaiting: false,
  // The first worker takes the page it was registered from at once, so the first visit is already offline-ready.
  clientsClaim: true,
  // Hash routing: every navigation is "/", which the precache answers through its index.html. Anything else falls
  // back to the shell. Only with a manifest: Serwist throws for a fallback it has not precached (`npm run dev`).
  // The page asks for `/favicon.ico?favicon.<hash>.ico`: that parameter is dropped to find the precached
  // `/favicon.ico` (Serwist's own two defaults kept).
  precacheOptions: manifest?.length
    ? { navigateFallback: "/index.html", ignoreURLParametersMatching: [/^utm_/, /^fbclid$/, /^favicon\./] }
    : undefined,
}).addEventListeners();

const locale = async (): Promise<Locale> => {
  const saved = await get(PUSH_LOCALE_KEY);
  return saved === "en" || saved === "vi" ? saved : pickLocale([self.navigator.language]);
};

self.addEventListener("push", (e) =>
  e.waitUntil(
    showPush(() => e.data?.json(), {
      locale,
      show: (title, options) => self.registration.showNotification(title, options),
    }),
  ),
);
self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  const route = (e.notification.data as { route?: unknown } | null)?.route;
  e.waitUntil(openRoute(typeof route === "string" ? route : null, self.clients));
});
