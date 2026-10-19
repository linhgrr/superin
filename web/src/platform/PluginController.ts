"use client";
import { useEffect, useEffectEvent, useState, useSyncExternalStore } from "react";
import { toUserMessage } from "./errors";
import { errorShown, failing, type ScreenState } from "./screenState";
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

  /** Kotlin's launchGuarded: true when `block` finished, the scope is alive and `current()` holds; a throw
   *  becomes failing(toUserMessage(e, messages), reload) unless aborted or no longer current. */
  protected async guarded(
    block: (signal: AbortSignal) => Promise<void>,
    { reload = false, current = () => true }: { reload?: boolean; current?: () => boolean } = {},
  ): Promise<boolean> {
    const signal = this.scope.signal;
    try {
      await block(signal);
      return !signal.aborted && current();
    } catch (e) {
      if (!signal.aborted && current()) this.updateState((s) => failing(s, toUserMessage(e, this.messages), reload));
      return false;
    }
  }

  /** `guarded` as the screen's one load: it supersedes the load before it, and `block`'s signal also
   *  aborts when a later load starts, so a stale response is dropped at its next signal check. */
  protected async launchLoad(block: (signal: AbortSignal) => Promise<void>, { reload = false } = {}): Promise<boolean> {
    this.loadJob?.abort();
    const job = new AbortController();
    this.loadJob = job;
    // A child of the scope by hand: AbortSignal.any needs iOS 17.4, older than the PWA's floor.
    const scope = this.scope.signal;
    if (scope.aborted) job.abort();
    else scope.addEventListener("abort", () => job.abort(), { once: true, signal: job.signal });
    try {
      return await this.guarded(() => block(job.signal), {
        reload,
        current: () => !job.signal.aborted,
      });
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

/** One controller per mount (Android's destination-scoped `viewModel { }`), disposed on unmount. */
export function usePluginController<T extends { dispose(): void }>(make: () => T): T {
  const [c] = useState(make);
  useEffect(() => () => c.dispose(), [c]);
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
