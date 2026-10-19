"use client";
import { useSyncExternalStore } from "react";
import { toUserMessage } from "@/platform/errors";
import type { UserMessage } from "@/platform/userMessage";

export type ProfileState = { deleting: boolean; deleteError: UserMessage | null };
const INITIAL: ProfileState = { deleting: false, deleteError: null };

/**
 * ProfileViewModel.kt's account deletion, framework-free. Shell-scoped, so leaving the tab cannot
 * drop a request in flight. The identity stays a prop read from `loadIdentity`.
 */
export class ProfileController {
  private state: ProfileState = INITIAL;
  private listeners = new Set<() => void>();
  /** signOut's `cancelChildren`: a request from before it never lands. */
  private scope = new AbortController();

  constructor(private request: () => Promise<void>) {}

  getState = (): ProfileState => this.state;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };
  private set(next: ProfileState): void {
    this.state = next;
    this.listeners.forEach((l) => l());
  }

  /**
   * One request at a time. On success `deleting` stays true: the DELETE ends the session, and the
   * session-end edge resets this controller.
   */
  deleteAccount(): void {
    if (this.state.deleting) return;
    this.set({ deleting: true, deleteError: null });
    const signal = this.scope.signal;
    void (async () => {
      try {
        await this.request();
      } catch (e) {
        if (!signal.aborted) this.set({ deleting: false, deleteError: toUserMessage(e) });
      }
    })();
  }

  clearDeleteError(): void {
    this.set({ ...this.state, deleteError: null });
  }

  signOut(): void {
    this.scope.abort();
    this.scope = new AbortController();
    this.set(INITIAL);
  }
}

export const useProfileState = (c: ProfileController): ProfileState =>
  useSyncExternalStore(c.subscribe, c.getState, c.getState);
