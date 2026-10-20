"use client";
import { useSyncExternalStore } from "react";
import { onPermissionChange, permissionChanged } from "@/platform/notificationPermission";
import { pushConfigured } from "./fcm";
import type { PushRegistrar } from "./PushRegistrar";
import { OPEN_MESSAGE, type OpenMessage } from "./swHandlers";

/**
 * Where push stands on this device:
 * - `unavailable`: the Firebase values are not set (owner steps), or this Home Screen app has no Web Push (iOS < 16.4);
 * - `needsInstall`: a browser tab, where iOS gives no Web Push at all;
 * - `off`: never asked, so one tap asks;
 * - `blocked`: refused, which only Settings can undo;
 * - `on`: granted.
 */
export type PushStatus = "unavailable" | "needsInstall" | "off" | "blocked" | "on";
export type PushEnv = { configured: boolean; standalone: boolean; supported: boolean; permission: NotificationPermission };

export function pushStatus({ configured, standalone, supported, permission }: PushEnv): PushStatus {
  if (!configured) return "unavailable";
  if (!standalone) return "needsInstall";
  if (!supported) return "unavailable";
  return permission === "granted" ? "on" : permission === "denied" ? "blocked" : "off";
}

/** Ruling P4-4: a notification switch or status shows only where push can be asked for, never as a switch that does nothing. */
export const pushOffered = (status: PushStatus): boolean => status !== "unavailable" && status !== "needsInstall";

export function readPushEnv(): PushEnv {
  const supported = typeof Notification !== "undefined" && "serviceWorker" in navigator && "PushManager" in window;
  return {
    configured: pushConfigured(),
    // iOS reports a Home Screen app through navigator.standalone; the media query is the standard spelling.
    standalone:
      matchMedia("(display-mode: standalone)").matches || (navigator as Navigator & { standalone?: boolean }).standalone === true,
    supported,
    permission: supported ? Notification.permission : "default",
  };
}

/** The shell's push: the status every screen reads, the one permission ask, and registration at session start. */
export class Push {
  private asking = false;
  private readonly registrar: Pick<PushRegistrar, "registerCurrentToken">;
  private readonly env: () => PushEnv;
  private readonly request: () => Promise<NotificationPermission>;
  private readonly onAnswered: () => void;

  constructor({
    registrar,
    env = readPushEnv,
    request = () => Notification.requestPermission(),
    onAnswered = permissionChanged,
  }: {
    registrar: Pick<PushRegistrar, "registerCurrentToken">;
    env?: () => PushEnv;
    request?: () => Promise<NotificationPermission>;
    onAnswered?: () => void;
  }) {
    this.registrar = registrar;
    this.env = env;
    this.request = request;
    this.onAnswered = onAnswered;
  }

  status = (): PushStatus => pushStatus(this.env());

  /**
   * Asks for the permission (rememberNotificationPermissionAsk). Call it only from a tap handler, before any await:
   * iOS shows the dialog to a user gesture alone, and only in a Home Screen app. One dialog at a time; a grant
   * registers this device.
   */
  ask(): void {
    if (this.asking || this.status() !== "off") return;
    this.asking = true;
    // The executor runs synchronously, so the dialog still opens inside the tap; a throw or a non-promise (the
    // legacy callback form) becomes an answer here and never breaks the install or the switch that asked.
    void new Promise<NotificationPermission>((resolve) => resolve(this.request()))
      .then((answer) => {
        if (answer === "granted") this.registrar.registerCurrentToken();
      })
      .catch(() => {})
      .finally(() => {
        this.asking = false;
        this.onAnswered();
      });
  }

  /** A session began, or the app opened signed in: register again, since the token may have rotated. */
  sessionStarted(): void {
    if (this.status() === "on") this.registrar.registerCurrentToken();
  }
}

export const usePushStatus = (push: Push): PushStatus =>
  useSyncExternalStore(onPermissionChange, push.status, () => "unavailable");

/** A notification tapped while the app is open (swHandlers' openRoute): `fn` gets the route to show. */
export function onNotificationOpen(fn: (route: string) => void): () => void {
  if (!("serviceWorker" in navigator)) return () => {};
  const container = navigator.serviceWorker;
  const listener = (e: MessageEvent) => {
    const m = e.data as Partial<OpenMessage> | null;
    if (m?.type === OPEN_MESSAGE && typeof m.route === "string") fn(m.route);
  };
  container.addEventListener("message", listener);
  // A worker's messages queue until the page says it listens; addEventListener alone does not say so.
  container.startMessages();
  return () => container.removeEventListener("message", listener);
}

/**
 * Profile's notifications row for a status (ProfileScreen.kt's row, plus the web's other two ways to be off); null
 * hides it. The headline is always settings_notifications_off. Only `off` is tappable: the web cannot open Settings.
 */
export function notificationsRowOf(status: PushStatus): { bodyKey: string; tap: boolean } | null {
  switch (status) {
    case "off":
      return { bodyKey: "settings_notifications_off_body", tap: true };
    case "blocked":
      return { bodyKey: "settings_notifications_blocked_body", tap: false };
    case "needsInstall":
      return { bodyKey: "settings_notifications_install_body", tap: false };
    default:
      return null;
  }
}
