"use client";
import { useSyncExternalStore } from "react";

/** Whether the OS lets this page notify. Without the API (iOS outside a Home Screen app) it cannot. */
export const osNotificationsAllowed = (): boolean =>
  typeof Notification !== "undefined" && Notification.permission === "granted";

const answered = new Set<() => void>();

/** The permission dialog was just answered: every reader re-reads now, not at the next return to the page. */
export function permissionChanged(): void {
  answered.forEach((fn) => fn());
}

/** Fires on every return to the page (the user flips it in Settings) and on every dialog answer. */
export function onPermissionChange(fn: () => void): () => void {
  answered.add(fn);
  document.addEventListener("visibilitychange", fn);
  return () => {
    answered.delete(fn);
    document.removeEventListener("visibilitychange", fn);
  };
}

/** Re-read on every return to the page and every answer, as Android re-reads on resume. */
export const useOsNotificationsAllowed = (): boolean =>
  useSyncExternalStore(onPermissionChange, osNotificationsAllowed, () => false);
