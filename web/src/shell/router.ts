"use client";
import { useSyncExternalStore } from "react";

export const parseRoute = (hash: string): string => hash.replace(/^#\/?/, "") || "chat";

const subscribe = (fn: () => void) => {
  addEventListener("hashchange", fn);
  return () => removeEventListener("hashchange", fn);
};

export const useRoute = (): string => useSyncExternalStore(subscribe, () => parseRoute(location.hash), () => "chat");

/**
 * Tabs replace (back leaves the app, as on Android); details push, marked `pushed` so `back` knows an
 * entry of this app lies behind them. A replace keeps the mark: what was behind the entry still is.
 * Only the mark is passed, never Next's own `__NA` state, which would skip Next's URL sync.
 */
export function navigate(route: string, opts: { replace?: boolean } = {}): void {
  const url = `#/${route}`;
  if (!opts.replace && location.hash === url) return; // as `location.hash = url` was: no second entry of the same route
  if (opts.replace) history.replaceState(history.state?.pushed ? { pushed: true } : null, "", url);
  else history.pushState({ pushed: true }, "", url);
  dispatchEvent(new HashChangeEvent("hashchange"));
}

/**
 * Pops a pushed route. A route the page was entered on (a deep link, a notification) has nothing
 * behind it, and in an iOS standalone PWA history.back() is then a no-op: it lands on Chat instead.
 * The mark lives in history.state, so a reload keeps it.
 */
export const back = (): void => (history.state?.pushed ? history.back() : navigate("chat", { replace: true }));
