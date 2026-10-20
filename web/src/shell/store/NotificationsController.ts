"use client";
import { useSyncExternalStore } from "react";
import { isOnline } from "@/platform/online";
import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";
import type { NotificationApi } from "./storeApi";

type Prefs = Readonly<Record<string, boolean>>;
const NONE: Prefs = {};
/** The switches as last read, kept for offline (Plan 5). */
const SNAPSHOT = "shell:notifications";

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
    const current = () => !signal.aborted && id === this.loadId;
    void (async () => {
      // Until the server answers, the switches saved last time. `loaded` stays false, so the next visit asks again;
      // a switch flipped meanwhile is newer than the copy.
      if (canSnapshot() && !this.loaded) {
        const saved = await readSnapshot<Prefs>(SNAPSHOT);
        if (!current()) return;
        if (saved !== undefined && !this.loaded && this.pending.size === 0) this.update(() => saved);
      }
      try {
        const out = await this.api.prefs();
        if (!current()) return;
        const prefs: Prefs = Object.fromEntries(out.prefs.map((p) => [p.app_id, p.enabled]));
        this.update(() => prefs);
        this.loaded = true;
        void writeSnapshot(SNAPSHOT, prefs);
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
      } else if (this.loaded) {
        // The offline copy follows; before the list has loaded, the switches shown are not all of them.
        void writeSnapshot(SNAPSHOT, this.prefs);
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
