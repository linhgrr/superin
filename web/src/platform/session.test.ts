import { expect, test } from "vitest";
import { TokenStore, type Kv, type TokenPair } from "./session";

const pair = (n: number): TokenPair => ({ access_token: `a${n}`, refresh_token: `r${n}`, user_id: "u" }) as TokenPair;
const memKv = (): Kv & { map: Map<string, unknown> } => {
  const map = new Map<string, unknown>();
  return { map, get: async (k) => map.get(k), set: async (k, v) => void map.set(k, v), del: async (k) => void map.delete(k) };
};

test("a saved pair survives reopening", async () => {
  const kv = memKv();
  const a = await TokenStore.open(kv);
  a.save(pair(1));
  await a.flushed();
  const b = await TokenStore.open(kv);
  expect(b.load()).toEqual(pair(1));
  expect(b.isSignedIn()).toBe(true);
});

test("save starts a new session; a refresh (compareAndSet) keeps it", async () => {
  const s = await TokenStore.open(memKv());
  s.save(pair(1));
  const first = s.snapshot()!;
  expect(s.compareAndSet(first, pair(2))).toBe(true);
  expect(s.snapshot()!.sessionId).toBe(first.sessionId);
  s.clear();
  s.save(pair(3));
  expect(s.snapshot()!.sessionId).not.toBe(first.sessionId);
});

test("compareAndSet refuses a stale snapshot", async () => {
  const s = await TokenStore.open(memKv());
  s.save(pair(1));
  const old = s.snapshot()!;
  s.save(pair(9));
  expect(s.compareAndSet(old, pair(2))).toBe(false);
  expect(s.load()).toEqual(pair(9));
});

test("clearSession only clears the session it was given", async () => {
  const s = await TokenStore.open(memKv());
  s.save(pair(1));
  const old = s.snapshot()!;
  s.save(pair(2));
  expect(s.clearSession(old)).toBe(false);
  expect(s.clearSession(s.snapshot()!)).toBe(true);
  expect(s.isSignedIn()).toBe(false);
});

test("subscribers hear sign-in and sign-out", async () => {
  const s = await TokenStore.open(memKv());
  let calls = 0;
  s.subscribe(() => calls++);
  s.save(pair(1));
  s.clear();
  expect(calls).toBe(2);
});
