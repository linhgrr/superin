"use client";
import { useSyncExternalStore } from "react";
import { toUserMessage } from "@/platform/errors";
import { errorShown, failing, refreshing, type ScreenState } from "@/platform/screenState";
import type { ActivityApi, ActivityOut } from "./activityApi";

export type ActivityContent = { items: ActivityOut[]; nextCursor: string | null };

/** The newest event, which My apps shows as its Recent activity row; null until the feed has one. */
export const latestActivity = (state: ScreenState<ActivityContent>): ActivityOut | null =>
  state.kind === "data" ? (state.value.items[0] ?? null) : null;

/** Kotlin's `Job`: a request is current only while the field still holds its own token. */
type Job = object;

/**
 * ActivityViewModel.kt, framework-free. Shell-scoped, like StoreController: My apps' strip and the
 * Activity screen are two views of one log, and the strip must not reload from nothing every time
 * the tab is recreated. `scope` is signOut's (Kotlin's `cancelChildren`); `refreshJob` and
 * `loadMoreJob` are Kotlin's jobs, "cancelled" by being replaced or cleared.
 */
export class ActivityController {
  private state: ScreenState<ActivityContent> = { kind: "loading" };
  private listeners = new Set<() => void>();
  private scope = new AbortController();
  private refreshJob: Job | null = null;
  private loadMoreJob: Job | null = null;

  constructor(private api: ActivityApi) {}

  getState = (): ScreenState<ActivityContent> => this.state;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };
  private update(fn: (s: ScreenState<ActivityContent>) => ScreenState<ActivityContent>): void {
    this.state = fn(this.state);
    this.listeners.forEach((l) => l());
  }

  /** The first page. Over standing rows it refreshes in place, so the strip never blinks. */
  refresh(): void {
    const job: Job = {};
    this.refreshJob = job;
    // A page fetched for the old cursor must not land on the fresh list.
    this.loadMoreJob = null;
    this.update(refreshing);
    const signal = this.scope.signal;
    void (async () => {
      let next: (s: ScreenState<ActivityContent>) => ScreenState<ActivityContent>;
      try {
        const page = await this.api.activity();
        next = () => ({ kind: "data", value: { items: page.items, nextCursor: page.next_cursor ?? null } });
      } catch (e) {
        const message = toUserMessage(e);
        next = (s) => failing(s, message, true);
      }
      if (signal.aborted || this.refreshJob !== job) return;
      this.update(next);
    })();
  }

  /** The next page, de-duplicated by id as ChatController.loadMoreHistory does it. */
  loadMore(): void {
    if (this.loadMoreJob !== null) return;
    const cursor = this.state.kind === "data" ? this.state.value.nextCursor : null;
    if (cursor === null) return;
    const job: Job = {};
    this.loadMoreJob = job;
    const signal = this.scope.signal;
    void (async () => {
      let next: (s: ScreenState<ActivityContent>) => ScreenState<ActivityContent>;
      try {
        const page = await this.api.activity(cursor);
        next = (s) => {
          if (s.kind !== "data") return s;
          const known = new Set(s.value.items.map((i) => i.id));
          const items = [...s.value.items, ...page.items.filter((i) => !known.has(i.id))];
          return { ...s, value: { items, nextCursor: page.next_cursor ?? null } };
        };
      } catch (e) {
        const message = toUserMessage(e);
        next = (s) => failing(s, message);
      }
      if (signal.aborted || this.loadMoreJob !== job) return;
      this.loadMoreJob = null;
      this.update(next);
    })();
  }

  /** The snackbar showing the error has gone; forget it so it is not shown again. */
  errorShown(): void {
    this.update(errorShown);
  }

  signOut(): void {
    this.scope.abort();
    this.scope = new AbortController();
    this.refreshJob = null;
    this.loadMoreJob = null;
    this.update(() => ({ kind: "loading" }));
  }
}

export const useActivityState = (c: ActivityController): ScreenState<ActivityContent> =>
  useSyncExternalStore(c.subscribe, c.getState, c.getState);
