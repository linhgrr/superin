"use client";
import { useSyncExternalStore } from "react";

export const parseRoute = (hash: string): string => hash.replace(/^#\/?/, "") || "chat";

const subscribe = (fn: () => void) => {
  addEventListener("hashchange", fn);
  return () => removeEventListener("hashchange", fn);
};

export const useRoute = (): string => useSyncExternalStore(subscribe, () => parseRoute(location.hash), () => "chat");

/** Tabs replace (back leaves the app, as on Android); details push. */
export function navigate(route: string, opts: { replace?: boolean } = {}): void {
  const url = `#/${route}`;
  if (opts.replace) {
    history.replaceState(null, "", url);
    dispatchEvent(new HashChangeEvent("hashchange"));
  } else {
    location.hash = url;
  }
}

export const back = (): void => history.back();
