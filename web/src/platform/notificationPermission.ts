"use client";
import { useSyncExternalStore } from "react";

/** Whether the OS lets this page notify. Without the API (iOS outside a Home Screen app) it cannot. */
export const osNotificationsAllowed = (): boolean =>
  typeof Notification !== "undefined" && Notification.permission === "granted";

const onVisible = (fn: () => void) => {
  document.addEventListener("visibilitychange", fn);
  return () => document.removeEventListener("visibilitychange", fn);
};

/** Re-read on every return to the page, as Android re-reads on resume: the user flips it in Settings. */
export const useOsNotificationsAllowed = (): boolean =>
  useSyncExternalStore(onVisible, osNotificationsAllowed, () => false);
