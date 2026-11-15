"use client";
import { useEffect, useEffectEvent, useState, useSyncExternalStore } from "react";
import { toUserMessage } from "./errors";
import { isOnline, OFFLINE_WRITE, onReconnect } from "./online";
import { errorShown, failing, loadFailed, type ScreenState } from "./screenState";
import { canSnapshot, readSnapshot, snapshotEpoch, writeSnapshot } from "./snapshots";
import type { UserMessage } from "./userMessage";

/** A framework-free state holder: `getState` is stable between writes, so `useSyncExternalStore` can read it. */
export class Observable<T> {
  private listeners = new Set<() => void>();

  constructor(protected state: T) {}

  getState = (): T => this.state;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };

  /** Replaces the state and notifies every subscriber. */
  protected set(next: T): void {
    this.state = next;
    this.listeners.forEach((l) => l());
  }
}

export function useControllerState<T>(c: Observable<T>): T {
  return useSyncExternalStore(c.subscribe, c.getState, c.getState);
}

/**
 * A plugin screen's controller (Android's plugin ViewModel). `scope` is its viewModelScope: `dispose`
 * aborts it and renews it, so an unmount drops every write in flight and a remount works again.
 * `messages` maps the plugin's own error codes to its own strings; the platform never learns them.
 *
 * The one-load rule (Kotlin's `loadJob?.cancel(); loadJob = launchGuarded { … }`): `refresh` loads
 * through `launchLoad`, never a bare `guarded`. A new load aborts the one before it, so an older
 * response that lands last is dropped, and `refreshIfUnloaded` starts nothing while a load is in
 * flight. An explicit `refresh` always restarts it. Writes (create, toggle, delete) use `guarded`.
 */
export abstract class PluginController<C> extends Observable<ScreenState<C>> {
  private scope = new AbortController();
  /** The load in flight, or null: aborted by the next `launchLoad`. */
  private loadJob: AbortController | null = null;

  constructor(private readonly messages: Readonly<Record<string, UserMessage>> = {}) {
    super({ kind: "loading" });
  }

  /** The current scope's signal: aborted by the next `dispose`. */
  protected get signal(): AbortSignal {
    return this.scope.signal;
  }

  /** Kotlin's `loadJob?.isActive`: a `launchLoad` is still out. */
  protected get loadInFlight(): boolean {
    return this.loadJob !== null;
  }

  protected updateState(fn: (s: ScreenState<C>) => ScreenState<C>): void {
    this.set(fn(this.state));
  }

  /**
   * Offline is read-only (spec decision 4): offline this shows "Needs a connection" where a failed write shows its
   * error, and answers true, so the caller starts nothing. `guarded` asks it first. A write that takes a flag before
   * `guarded` (a `writing` bit or set) asks it before taking the flag: a refused block never runs, so it could never
   * release one.
   */
  protected refusedOffline(): boolean {
    if (isOnline()) return false;
    this.updateState((s) => failing(s, OFFLINE_WRITE));
    return true;
  }

  /** Kotlin's launchGuarded: true when `block` finished, the scope is alive and `current()` holds; a throw
   *  becomes failing(toUserMessage(e, messages), reload) unless aborted or no longer current. Offline it runs
   *  nothing (refusedOffline). */
  protected async guarded(
    block: (signal: AbortSignal) => Promise<void>,
    opts: { reload?: boolean; current?: () => boolean } = {},
  ): Promise<boolean> {
    if (this.refusedOffline()) return false;
    return this.attempt(block, opts, false);
  }

  /** `guarded`'s body, shared with `launchLoad`. `load` marks the screen's one load, never refused, whose failure
   *  offline over standing content says nothing (loadFailed). */
  private async attempt(
    block: (signal: AbortSignal) => Promise<void>,
    { reload = false, current = () => true }: { reload?: boolean; current?: () => boolean },
    load: boolean,
  ): Promise<boolean> {
    const signal = this.scope.signal;
    try {
      await block(signal);
      return !signal.aborted && current();
    } catch (e) {
      if (!signal.aborted && current()) {
        const message = toUserMessage(e, this.messages);
        this.updateState((s) => (load ? loadFailed(s, message, !isOnline(), reload) : failing(s, message, reload)));
      }
      return false;
    }
  }

  /**
   * The key this screen's content is saved under for offline (spec §4), or null to save nothing: a plugin opts in,
   * and a key per month or per filter keeps one content from standing in for another. Read once, as a load starts,
   * so the copy a load paints and the one it saves are the same.
   */
  protected snapshotKey(): string | null {
    return null;
  }

  /** What of the content is worth saving: an open sheet or a page cursor means nothing on the next open. */
  protected snapshotOf(content: C): C {
    return content;
  }

  /** `guarded` as the screen's one load: it supersedes the load before it, and `block`'s signal also
   *  aborts when a later load starts, so a stale response is dropped at its next signal check. Never refused
   *  offline: a load that fails offline over content keeps it, quietly. A first load paints the saved copy
   *  (snapshotKey) before it asks, and a load that lands saves what it shows: under that key, or under the one
   *  `landedKey` names once `block` is done, when the content it landed on is not the one that key names. */
  protected async launchLoad(
    block: (signal: AbortSignal) => Promise<void>,
    { reload = false, landedKey }: { reload?: boolean; landedKey?: (started: string) => string } = {},
  ): Promise<boolean> {
    this.loadJob?.abort();
    const job = new AbortController();
    this.loadJob = job;
    // A child of the scope by hand: AbortSignal.any needs iOS 17.4, older than the PWA's floor.
    const scope = this.scope.signal;
    if (scope.aborted) job.abort();
    else scope.addEventListener("abort", () => job.abort(), { once: true, signal: job.signal });
    const key = canSnapshot() ? this.snapshotKey() : null;
    const epoch = snapshotEpoch();
    try {
      // Before the request, never beside it: offline, iOS rejects a fetch before IndexedDB has even opened.
      if (key !== null && this.state.kind === "loading") {
        const saved = await readSnapshot<C>(key);
        if (job.signal.aborted) return false;
        if (saved !== undefined && this.state.kind === "loading") this.set({ kind: "data", value: saved });
      }
      const ok = await this.attempt(() => block(job.signal), { reload, current: () => !job.signal.aborted }, true);
      if (ok && key !== null && this.state.kind === "data") {
        void writeSnapshot(landedKey ? landedKey(key) : key, this.snapshotOf(this.state.value), epoch);
      }
      return ok;
    } finally {
      if (this.loadJob === job) this.loadJob = null;
    }
  }

  abstract refresh(): void;

  /** Loads unless content already stands or a load is in flight: a return to the screen never reloads from nothing. */
  refreshIfUnloaded(): void {
    if (this.state.kind !== "data" && !this.loadInFlight) this.refresh();
  }

  errorShown(): void {
    this.updateState(errorShown);
  }

  /** Aborts the scope, which also aborts the load in flight, then renews it. */
  dispose(): void {
    this.scope.abort();
    this.scope = new AbortController();
    this.loadJob = null;
  }
}

/** One controller per mount (Android's destination-scoped `viewModel { }`), disposed on unmount, and re-read when the
 *  page comes back online (Plan 5): what it shows may be the offline copy, which refreshIfUnloaded would keep. */
export function usePluginController<T extends { dispose(): void; refresh(): void }>(make: () => T): T {
  const [c] = useState(make);
  useEffect(() => () => c.dispose(), [c]);
  useEffect(() => onReconnect(() => c.refresh()), [c]);
  return c;
}

/** Runs `fn` on mount and on every return to the page (Android's LifecycleResumeEffect). */
export function useResume(fn: () => void): void {
  const run = useEffectEvent(fn);
  useEffect(() => {
    run();
    const onVisible = () => {
      if (document.visibilityState === "visible") run();
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, []);
}

// ponytail: unbounded per-session map; an LRU if a chat session ever holds thousands of cards
const cardControllers = new Map<string, unknown>();

/** One controller per key for the page session (viewModel(key = …) on the chat entry). */
export function cardControllerFor<T>(key: string, make: () => T): T {
  if (!cardControllers.has(key)) cardControllers.set(key, make());
  return cardControllers.get(key) as T;
}

/** A map lookup, not state: it follows a key change and a clear. */
export function useCardController<T>(key: string, make: () => T): T {
  return cardControllerFor(key, make);
}

/** Disposes and forgets every card controller (Android's ViewModelStore.clear); the shell calls it when the signed-in session ends. */
export function clearCardControllers(): void {
  cardControllers.forEach((c) => (c as { dispose?: () => void } | null)?.dispose?.());
  cardControllers.clear();
}
