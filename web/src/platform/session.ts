import { del, get, set } from "idb-keyval";
import type { components } from "@/generated/api";

export type TokenPair = components["schemas"]["TokenPair"];
export type TokenSnapshot = { readonly tokens: TokenPair; readonly sessionId: number };
export interface Kv {
  get(k: string): Promise<unknown>;
  set(k: string, v: unknown): Promise<void>;
  del(k: string): Promise<void>;
}

export const idbKv: Kv = { get: (k) => get(k), set: (k, v) => set(k, v), del: (k) => del(k) };

const KEY = "superin.tokens";

/**
 * The session authority (TokenStore.kt). Reads are synchronous from memory; writes go to IndexedDB
 * in order. `sessionId` grows on every sign-in and sign-out, never on a refresh, so a request can
 * tell whether the account that sent it is still the one signed in.
 */
export class TokenStore {
  private sessionId: number;
  private listeners = new Set<() => void>();
  private writes: Promise<void> = Promise.resolve();

  private constructor(private tokens: TokenPair | null, private kv: Kv) {
    this.sessionId = tokens ? 1 : 0;
  }

  static async open(kv: Kv): Promise<TokenStore> {
    const stored = (await kv.get(KEY)) as TokenPair | undefined;
    return new TokenStore(stored ?? null, kv);
  }

  load = (): TokenPair | null => this.tokens;
  isSignedIn = (): boolean => this.tokens !== null;
  snapshot = (): TokenSnapshot | null => (this.tokens ? { tokens: this.tokens, sessionId: this.sessionId } : null);

  subscribe(fn: () => void): () => void {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }

  save(t: TokenPair): void {
    this.replace(t, true);
  }

  clear(): void {
    this.replace(null, true);
  }

  compareAndSet(expected: TokenSnapshot, update: TokenPair | null): boolean {
    if (this.sessionId !== expected.sessionId || this.tokens !== expected.tokens) return false;
    this.replace(update, update === null);
    return true;
  }

  clearSession(expected: TokenSnapshot): boolean {
    if (this.sessionId !== expected.sessionId || this.tokens === null) return false;
    this.replace(null, true);
    return true;
  }

  flushed = (): Promise<void> => this.writes;

  private replace(tokens: TokenPair | null, startsNewSession: boolean): void {
    if (startsNewSession) this.sessionId++;
    this.tokens = tokens;
    this.writes = this.writes.then(() => (tokens ? this.kv.set(KEY, tokens) : this.kv.del(KEY))).catch(() => {});
    this.listeners.forEach((fn) => fn());
  }
}
