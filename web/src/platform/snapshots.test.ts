import { afterEach, expect, onTestFinished, test, vi } from "vitest";
import { memSnapshots } from "./fakeHttp";
import {
  canSnapshot, clearSnapshots, deleteSnapshot, pruneSnapshots, readSnapshot, setSnapshotTable, SNAPSHOT_MAX_AGE_MS, snapshotEpoch,
  writeSnapshot,
} from "./snapshots";

afterEach(() => void vi.useRealTimers());

test("a snapshot reads back as it was written, and another key reads as none", async () => {
  memSnapshots();
  await writeSnapshot("todo", { tasks: [{ id: "1" }], hasMore: false });
  expect(await readSnapshot("todo")).toEqual({ tasks: [{ id: "1" }], hasMore: false });
  expect(await readSnapshot("notes")).toBeUndefined();
});

test("a snapshot 7 days old is never shown, and pruning deletes it", async () => {
  const saved = memSnapshots();
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-10-01T00:00:00Z"));
  await writeSnapshot("old", 1);
  vi.setSystemTime(new Date("2026-10-07T23:59:00Z"));
  await writeSnapshot("young", 2);
  expect(await readSnapshot("old")).toBe(1);
  vi.setSystemTime(new Date(Date.parse("2026-10-01T00:00:00Z") + SNAPSHOT_MAX_AGE_MS));
  expect(await readSnapshot("old")).toBeUndefined();
  expect(await readSnapshot("young")).toBe(2);
  await pruneSnapshots();
  expect([...saved.keys()]).toEqual(["young"]);
});

test("a clear forgets everything, and a write begun before it never lands", async () => {
  const saved = memSnapshots();
  await writeSnapshot("todo", 1);
  const before = snapshotEpoch();
  await clearSnapshots();
  expect(saved.size).toBe(0);
  await writeSnapshot("habits", 2, before);
  expect(saved.size).toBe(0);
  await writeSnapshot("habits", 3);
  expect(await readSnapshot("habits")).toBe(3);
});

test("an entry that is not a snapshot reads as none and is pruned", async () => {
  const saved = memSnapshots();
  saved.set("junk", "not a snapshot");
  expect(await readSnapshot("junk")).toBeUndefined();
  await pruneSnapshots();
  expect(saved.size).toBe(0);
});

test("a table that throws reads as empty and never rejects", async () => {
  const blocked = async (): Promise<never> => {
    throw new Error("IndexedDB blocked");
  };
  setSnapshotTable({ get: blocked, set: blocked, entries: blocked, delMany: blocked, clear: blocked });
  onTestFinished(() => setSnapshotTable(null));
  expect(await readSnapshot("todo")).toBeUndefined();
  await expect(writeSnapshot("todo", 1)).resolves.toBeUndefined();
  await expect(clearSnapshots()).resolves.toBeUndefined();
  await expect(pruneSnapshots()).resolves.toBeUndefined();
});

test("without IndexedDB and with no table installed there is nothing to snapshot", () => {
  expect(canSnapshot()).toBe(false);
});

test("a snapshot can be forgotten on its own", async () => {
  const saved = memSnapshots();
  await writeSnapshot("a", 1);
  await writeSnapshot("b", 2);
  await deleteSnapshot("a");
  expect([...saved.keys()]).toEqual(["b"]);
});

test("a snapshot of another version reads as none and is pruned", async () => {
  const saved = memSnapshots();
  await writeSnapshot("todo", 1);
  saved.set("old-shape", { ...(saved.get("todo") as object), v: 0 });
  expect(await readSnapshot("old-shape")).toBeUndefined();
  await pruneSnapshots();
  expect([...saved.keys()]).toEqual(["todo"]);
});

test("a read IndexedDB never answers gives up after 1.5 s, so the first load is not held in loading", async () => {
  vi.useFakeTimers();
  const hung = (): Promise<never> => new Promise(() => {});
  setSnapshotTable({ get: hung, set: hung, entries: hung, delMany: hung, clear: hung });
  onTestFinished(() => setSnapshotTable(null));
  let read: unknown = "pending";
  void readSnapshot("todo").then((v) => (read = v));
  await vi.advanceTimersByTimeAsync(1499);
  expect(read).toBe("pending");
  await vi.advanceTimersByTimeAsync(1);
  expect(read).toBeUndefined();
  // A read that answers leaves no timer behind.
  memSnapshots();
  await writeSnapshot("todo", 1);
  expect(await readSnapshot("todo")).toBe(1);
  expect(vi.getTimerCount()).toBe(0);
});
