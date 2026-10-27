import { clear, createStore, delMany, entries, get, set, type UseStore } from "idb-keyval";

/**
 * The offline copy (spec §4, "persisted … with a 7-day max age"): the content each screen loaded last, under a key the
 * screen names, in IndexedDB database "superin-cache", store "snapshots" (its own database: the session's tokens and
 * the worker's language stay in idb-keyval's default one). A value goes in by structured clone, so it is plain data
 * only: no class instance, function, Set or AbortController. Best effort throughout: a cache that fails is an empty
 * cache, and no caller waits on a write.
 */
export const SNAPSHOT_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;

/** Bump it whenever a snapshotted content type changes shape: a copy of another version reads as none and is pruned,
 *  so a deploy never paints an old-shape copy that its screen cannot render. */
// 2: Expenses' month gained the user's categories.
// 3: Expenses' assets gained loans and people.
// 4: Expenses' month gained incomes and figures.
// 5: chat messages gained ask and answer.
const SNAPSHOT_VERSION = 5;

type Saved = { v: number; savedAt: number; value: unknown };

/** The five idb-keyval calls this file makes; tests install a Map-backed one (node has no IndexedDB). */
export type SnapshotTable = {
  get(key: string): Promise<unknown>;
  set(key: string, value: unknown): Promise<void>;
  entries(): Promise<[IDBValidKey, unknown][]>;
  delMany(keys: IDBValidKey[]): Promise<void>;
  clear(): Promise<void>;
};

let db: UseStore | undefined;
// Opened on first use, never at import: the page may never need it, and node has no indexedDB.
const store = (): UseStore => (db ??= createStore("superin-cache", "snapshots"));
const idbTable: SnapshotTable = {
  get: (k) => get(k, store()),
  set: (k, v) => set(k, v, store()),
  entries: () => entries(store()),
  delMany: (ks) => delMany(ks, store()),
  clear: () => clear(store()),
};
let table: SnapshotTable = idbTable;
/** Bumped by every clear: a write a load started before a sign-out must not land after it. */
let epoch = 0;

/** Tests only: a table of their own, or null for IndexedDB again. */
export function setSnapshotTable(t: SnapshotTable | null): void {
  table = t ?? idbTable;
}

/**
 * Whether there is anywhere to keep a snapshot: a test's table, or IndexedDB. Callers skip the read, and its await,
 * when there is not, so in node every test that installs no table runs exactly as it did before snapshots existed.
 */
export const canSnapshot = (): boolean => table !== idbTable || typeof indexedDB !== "undefined";

/** The epoch now: a load takes it when it starts and hands it to writeSnapshot when it lands. */
export const snapshotEpoch = (): number => epoch;

const fresh = (s: unknown): s is Saved =>
  typeof s === "object" && s !== null && (s as Saved).v === SNAPSHOT_VERSION && typeof (s as Saved).savedAt === "number" &&
  Date.now() - (s as Saved).savedAt < SNAPSHOT_MAX_AGE_MS;

/** How long a read waits: a load awaits it before its request, and a hung IndexedDB open (WebKit has shipped them)
 *  must not hold every first load in loading. */
const READ_GIVE_UP_MS = 1500;

/** What was saved under `key`, or undefined: nothing saved, saved 7 days ago or more, by another version, or IndexedDB
 *  failed or gave no answer within 1.5 s. */
export async function readSnapshot<T>(key: string): Promise<T | undefined> {
  if (!canSnapshot()) return undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    const saved = await Promise.race([
      table.get(key),
      new Promise<undefined>((resolve) => (timer = setTimeout(() => resolve(undefined), READ_GIVE_UP_MS))),
    ]);
    return fresh(saved) ? (saved.value as T) : undefined;
  } catch {
    return undefined;
  } finally {
    clearTimeout(timer);
  }
}

/** Saves `value` under `key`, stamped now. Dropped when a clear came after `since`. Never rejects. */
export async function writeSnapshot(key: string, value: unknown, since = epoch): Promise<void> {
  if (since !== epoch || !canSnapshot()) return;
  try {
    await table.set(key, { v: SNAPSHOT_VERSION, savedAt: Date.now(), value } satisfies Saved);
  } catch {}
}

/** Forgets one snapshot: what a delete of its subject calls. Never rejects. */
export async function deleteSnapshot(key: string): Promise<void> {
  if (!canSnapshot()) return;
  try {
    await table.delMany([key]);
  } catch {}
}

/** Forgets every snapshot: the shell calls it when the session ends, so the next account never sees this one's data. */
export async function clearSnapshots(): Promise<void> {
  epoch++;
  try {
    await table.clear();
  } catch {}
}

/** Deletes every snapshot past its age or of another version, and anything that is not one: once per boot, so nothing unshowable is kept. */
export async function pruneSnapshots(): Promise<void> {
  try {
    const stale = (await table.entries()).filter(([, s]) => !fresh(s)).map(([k]) => k);
    if (stale.length > 0) await table.delMany(stale);
  } catch {}
}
