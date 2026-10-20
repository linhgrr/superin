import { expect, test } from "vitest";
import { ApiError } from "./errors";
import { memSnapshots, setOnline } from "./fakeHttp";
import { OFFLINE_WRITE } from "./online";
import { cardControllerFor, clearCardControllers, PluginController } from "./PluginController";
import { clearSnapshots, writeSnapshot } from "./snapshots";

type Rows = { rows: string[] };
const msg = { plug_gone: { key: "plug_gone" } };

/** The smallest PluginController: refresh loads through `load`, which the test controls, by the one-load rule. */
class Probe extends PluginController<Rows> {
  constructor(public load: () => Promise<string[]>) { super(msg); }
  refresh(): void {
    this.updateState((s) => (s.kind === "data" ? { ...s, refreshing: true } : s));
    void this.launchLoad(async (signal) => {
      const rows = await this.load();
      if (signal.aborted) return;
      this.updateState(() => ({ kind: "data", value: { rows } }));
    }, { reload: true });
  }
  get inFlight(): boolean { return this.loadInFlight; }
}
const flush = () => new Promise((r) => setTimeout(r, 0));

test("loadInFlight holds from a load's start until it settles, and a dispose clears it", async () => {
  const first = Promise.withResolvers<string[]>();
  const c = new Probe(() => first.promise);
  expect(c.inFlight).toBe(false);
  c.refresh();
  expect(c.inFlight).toBe(true);
  first.resolve(["a"]);
  await flush();
  expect(c.inFlight).toBe(false);
  c.load = () => new Promise(() => {});
  c.refresh();
  c.dispose();
  expect(c.inFlight).toBe(false);
});

test("a load that lands after dispose writes nothing", async () => {
  const gate = Promise.withResolvers<string[]>();
  const c = new Probe(() => gate.promise);
  c.refresh();
  c.dispose();
  gate.resolve(["a"]);
  await flush();
  expect(c.getState()).toEqual({ kind: "loading" });
});

test("a disposed controller works again once its scope is renewed", async () => {
  const c = new Probe(async () => ["a"]);
  c.dispose();
  c.refreshIfUnloaded();
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["a"] } });
});

test("a failure is the screen over nothing and the content's error over data", async () => {
  let fail = true;
  const c = new Probe(async () => {
    if (fail) throw new ApiError("internal_error", 500);
    return ["a"];
  });
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_server_down" } });
  fail = false;
  c.refreshIfUnloaded();
  await flush();
  fail = true;
  c.refresh();
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["a"] }, reloadFailed: true, error: { key: "superin_error_server_down" } });
  c.errorShown();
  expect(c.getState()).toMatchObject({ kind: "data", error: undefined, reloadFailed: false });
});

test("a plugin's own code reads its own message", async () => {
  const c = new Probe(async () => { throw new ApiError("plug_gone", 404); });
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "plug_gone" } });
});

test("refreshIfUnloaded never reloads standing data", async () => {
  let calls = 0;
  const c = new Probe(async () => (calls++, ["a"]));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(calls).toBe(1);
});

test("the same card key hands back the same controller, another key another", () => {
  const a = cardControllerFor("todo-card:1", () => ({ n: 1 }));
  expect(cardControllerFor("todo-card:1", () => ({ n: 2 }))).toBe(a);
  expect(cardControllerFor("todo-card:2", () => ({ n: 3 }))).not.toBe(a);
});

test("a load that throws after dispose writes nothing", async () => {
  const gate = Promise.withResolvers<string[]>();
  const c = new Probe(() => gate.promise);
  c.refresh();
  c.dispose();
  gate.reject(new ApiError("internal_error", 500));
  await flush();
  expect(c.getState()).toEqual({ kind: "loading" });
});

test("a second load supersedes the first, so the older response landing last is ignored", async () => {
  const gates = [Promise.withResolvers<string[]>(), Promise.withResolvers<string[]>()];
  let n = 0;
  const c = new Probe(() => gates[n++].promise);
  c.refresh();
  c.refresh();
  gates[1].resolve(["new"]);
  await flush();
  gates[0].resolve(["old"]);
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["new"] } });
});

test("refreshIfUnloaded during loading is a no-op", async () => {
  let calls = 0;
  const gate = Promise.withResolvers<string[]>();
  const c = new Probe(() => (calls++, gate.promise));
  c.refreshIfUnloaded();
  c.refreshIfUnloaded();
  gate.resolve(["a"]);
  await flush();
  expect(calls).toBe(1);
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["a"] } });
});

test("clearCardControllers disposes every card controller and forgets it", () => {
  let disposed = 0;
  const a = cardControllerFor("todo-card:9", () => ({ dispose: () => void disposed++ }));
  cardControllerFor("plain-card:9", () => ({ n: 1 }));
  clearCardControllers();
  expect(disposed).toBe(1);
  expect(cardControllerFor("todo-card:9", () => ({ dispose() {} }))).not.toBe(a);
});

/** A Probe with one write, through guarded. */
class Writer extends Probe {
  ran = 0;
  write(): Promise<boolean> {
    return this.guarded(async () => void this.ran++);
  }
}

test("offline, a write runs nothing and says it needs a connection over the content", async () => {
  const c = new Writer(async () => ["a"]);
  c.refresh();
  await flush();
  setOnline(false);
  expect(await c.write()).toBe(false);
  expect(c.ran).toBe(0);
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["a"] }, error: OFFLINE_WRITE, refreshing: false, reloadFailed: false });
});

test("offline, a load that fails over content keeps it and says nothing", async () => {
  const c = new Probe(async () => ["a"]);
  c.refresh();
  await flush();
  setOnline(false);
  c.load = () => Promise.reject(new TypeError("Failed to fetch"));
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["a"] }, refreshing: false });
});

test("offline, a first load that fails is still the connection error, with nothing to keep", async () => {
  setOnline(false);
  const c = new Probe(() => Promise.reject(new TypeError("Failed to fetch")));
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_network" } });
});

/** A Probe saved under "probe", keeping only its first row (snapshotOf). */
class Kept extends Probe {
  protected override snapshotKey(): string | null {
    return "probe";
  }
  protected override snapshotOf(content: Rows): Rows {
    return { rows: content.rows.slice(0, 1) };
  }
}

test("a cold open paints the saved content, then the server's answer replaces it and is saved", async () => {
  const saved = memSnapshots();
  await writeSnapshot("probe", { rows: ["old"] });
  const gate = Promise.withResolvers<string[]>();
  const c = new Kept(() => gate.promise);
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["old"] } });
  gate.resolve(["new", "more"]);
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["new", "more"] } });
  expect(saved.get("probe")).toMatchObject({ value: { rows: ["new"] } });
});

test("offline, a cold open shows the saved content and no error", async () => {
  memSnapshots();
  await writeSnapshot("probe", { rows: ["old"] });
  setOnline(false);
  const c = new Kept(() => Promise.reject(new TypeError("Failed to fetch")));
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["old"] }, refreshing: false });
});

test("online, a failed load over the saved content says why and offers Retry", async () => {
  memSnapshots();
  await writeSnapshot("probe", { rows: ["old"] });
  const c = new Kept(() => Promise.reject(new ApiError("internal_error", 500)));
  c.refresh();
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["old"] }, error: { key: expect.any(String) }, reloadFailed: true });
});

test("a controller with no key reads and saves nothing", async () => {
  const saved = memSnapshots();
  const c = new Probe(async () => ["a"]);
  c.refresh();
  await flush();
  expect(saved.size).toBe(0);
});

test("a load that lands after the session ended saves nothing", async () => {
  const saved = memSnapshots();
  const gate = Promise.withResolvers<string[]>();
  const c = new Kept(() => gate.promise);
  c.refresh();
  await flush();
  await clearSnapshots();
  gate.resolve(["a"]);
  await flush();
  expect(saved.size).toBe(0);
});
