"use client";
import { useSyncExternalStore } from "react";
import type { UserMessage } from "./userMessage";

/** What a write refused offline shows, where its own failure would (spec decision 4: offline is read-only). */
export const OFFLINE_WRITE: UserMessage = { key: "superin_offline_write" };

/**
 * The browser's own word, `navigator.onLine`: false is certain (no network at all); true is not (a dead Wi-Fi still
 * says true). A wrong true costs nothing new: the request fails as before this plan, with "Connection error".
 * A navigator without the property (node, where the tests run) counts as online.
 */
export const isOnline = (): boolean => typeof navigator === "undefined" || navigator.onLine !== false;

/** Calls `fn` on every `online` and `offline` event of the page; returns what stops it. No polling. */
export function subscribeOnline(fn: () => void): () => void {
  addEventListener("online", fn);
  addEventListener("offline", fn);
  return () => {
    removeEventListener("online", fn);
    removeEventListener("offline", fn);
  };
}

/** Calls `fn` each time the page comes back online: what showed from the offline copy reads the server again. */
export const onReconnect = (fn: () => void): (() => void) =>
  subscribeOnline(() => {
    if (isOnline()) fn();
  });

/** isOnline() as React state. The server snapshot is online: a static export has no network to judge at build. */
export const useOnline = (): boolean => useSyncExternalStore(subscribeOnline, isOnline, () => true);
