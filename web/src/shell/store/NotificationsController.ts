"use client";
import { useSyncExternalStore } from "react";
import { isOnline } from "@/platform/online";
import type { NotificationApi } from "./storeApi";

type Prefs = Readonly<Record<string, boolean>>;
const NONE: Prefs = {};

/**
 * NotificationsViewModel.kt, framework-free: per-app proactive-notification prefs. Optimistic with a
 * per-app guard; a failed write puts the previous value back. Same scope shape as StoreController.
 */
export class NotificationsController {
  private prefs: Prefs = NONE;
  private listeners = new Set<() => void>();
  private scope = new AbortController();
  private pending = new Set<string>();
  private loaded = false;
  private loadId = 0;

  constructor(private api: NotificationApi, private askNotifications: () => void = () => {}) {}

  getState = (): Prefs => this.prefs;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };
  private update(fn: (p: Prefs) => Prefs): void {
    this.prefs = fn(this.prefs);
    this.listeners.forEach((l) => l());
  }

  refreshIfUnloaded(): void {
    if (!this.loaded) this.refresh();
  }

  /** Supersedes any load in flight: only the newest may write. */
  refresh(): void {
    const id = ++this.loadId;
    const signal = this.scope.signal;
    void (async () => {
      try {
        const out = await this.api.prefs();
        if (signal.aborted || id !== this.loadId) return;
        this.update(() => Object.fromEntries(out.prefs.map((p) => [p.app_id, p.enabled])));
        this.loaded = true;
      } catch {
        // The Apps tab keeps working without toggles when this optional list fails.
      }
    })();
  }

  setEnabled(appId: string, enabled: boolean): void {
    // Offline is read-only (spec decision 4): the switch stays where it was, nothing is asked or sent, and the shell's
    // offline note says why; this controller has no error line (NotificationsViewModel.kt has none either).
    if (!isOnline()) return;
    // MainActivity's onToggleNotifications: switching one on asks for the OS permission first, inside the tap.
    // The switch records the intent whatever the answer.
    if (enabled) this.askNotifications();
    if (this.pending.has(appId)) return;
    this.pending.add(appId);
    const previous = Object.hasOwn(this.prefs, appId) ? this.prefs[appId] : undefined;
    this.update((p) => ({ ...p, [appId]: enabled }));
    const signal = this.scope.signal;
    void (async () => {
      let failed = false;
      try {
        await this.api.setPref(appId, enabled);
      } catch {
        failed = true;
      }
      // Aborted only by signOut, which already cleared both the prefs and the guard.
      if (signal.aborted) return;
      if (failed) {
        this.update((p) => {
          const next = { ...p };
          if (previous === undefined) delete next[appId];
          else next[appId] = previous;
          return next;
        });
      }
      this.pending.delete(appId);
    })();
  }

  signOut(): void {
    this.scope.abort();
    this.scope = new AbortController();
    this.pending.clear();
    this.loaded = false;
    this.update(() => NONE);
  }
}

export const useNotificationPrefs = (c: NotificationsController): Prefs =>
  useSyncExternalStore(c.subscribe, c.getState, c.getState);
