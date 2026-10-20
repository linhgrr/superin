"use client";
import { useSyncExternalStore } from "react";
import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";
import type { BillingApi, EntitlementOut } from "./billingApi";

/** The plan as last read, kept for offline (Plan 5): a premium app stays open with no network. */
const SNAPSHOT = "shell:entitlement";

/**
 * BillingViewModel.kt's plan read (refreshEntitlement, signIn, signOut), framework-free. The state is
 * the caller's plan as the server last reported it, or null while that is unknown (not asked yet, or
 * the ask failed): screens read null as free.
 *
 * Starts signed out, where Kotlin starts active: Android's first composition with no session calls
 * signOut at once, and the web's wiring calls signIn at once with one (`onSessionStart`), so both
 * land in the same place.
 */
export class EntitlementController {
  private plan: EntitlementOut | null = null;
  private listeners = new Set<() => void>();
  private scope = new AbortController();
  private active = false;
  /** Kotlin's `entitlementJob?.cancel()`: only the newest read may write. */
  private readId = 0;

  constructor(private api: BillingApi) {}

  getState = (): EntitlementOut | null => this.plan;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };
  private set(plan: EntitlementOut | null): void {
    this.plan = plan;
    this.listeners.forEach((l) => l());
  }

  /**
   * One read at a time, the newest winning: a slow answer from before a purchase must not land after
   * it. Silent on failure: the plan is an extra on screens that work without it, and the next ask
   * reads it again. Public for the wiring, which re-reads the plan after each chat turn so the
   * message allowance it carries stays current.
   */
  refresh(): void {
    // A signed-out account reads no plan (see signOut).
    if (!this.active) return;
    const id = ++this.readId;
    const signal = this.scope.signal;
    const current = () => !signal.aborted && id === this.readId;
    void (async () => {
      // Until the server answers, the plan saved last time.
      if (canSnapshot() && this.plan === null) {
        const saved = await readSnapshot<EntitlementOut>(SNAPSHOT);
        if (!current()) return;
        if (saved !== undefined && this.plan === null) this.set(saved);
      }
      try {
        const plan = await this.api.entitlement();
        if (!current()) return;
        this.set(plan);
        void writeSnapshot(SNAPSHOT, plan);
      } catch {
        // Keep the last known plan; see the KDoc.
      }
    })();
  }

  signIn(): void {
    this.active = true;
    this.refresh();
  }

  /** Forgets the plan; a read still in flight never lands. */
  signOut(): void {
    this.active = false;
    this.scope.abort();
    this.scope = new AbortController();
    this.set(null);
  }
}

export const useEntitlement = (c: EntitlementController): EntitlementOut | null =>
  useSyncExternalStore(c.subscribe, c.getState, c.getState);
