import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, noContent, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import type { ScreenState } from "@/platform/screenState";
import { createHabitsApi, type Habit } from "./habitsApi";
import { activeCount, doneToday, HabitsController, type HabitsContent } from "./HabitsController";

const habit = (id: string, o: Partial<Habit> = {}): Habit =>
  ({ id, name: `h${id}`, streak: 0, checked_today: false, week: Array(7).fill(false), paused: false, resume_on: null, week_paused: Array(7).fill(false), ...o });

test("the list is read for the injected today", async () => {
  const { http, seen } = await fakeHttp(() => json(200, [habit("1", { streak: 3, checked_today: true }), habit("2")]));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  expect(seen.map((r) => `${r.method} ${new URL(r.url).search}`)).toEqual(["GET ?today=2026-10-07"]);
  expect(content(c).today).toBe("2026-10-07");
  expect(ids(c)).toEqual(["1", "2"]);
  expect(doneToday(content(c))).toBe(1);
});

test("toggling a day checks it in or out on that day, then reloads", async () => {
  const { http, seen } = await fakeHttp((req) => json(200, req.method === "GET" ? [habit("1")] : habit("1", { checked_today: true })));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  c.toggle("1", "2026-10-06", true);
  await flush();
  c.toggle("1", "2026-10-06", false);
  await flush();
  const at = (r: Request) => new URL(r.url);
  expect(seen.map((r) => `${r.method} ${at(r).pathname}${at(r).search}`)).toEqual([
    "GET /v1/apps/habits/habits?today=2026-10-07",
    "PUT /v1/apps/habits/habits/1/checkins/2026-10-06?today=2026-10-07", "GET /v1/apps/habits/habits?today=2026-10-07",
    "DELETE /v1/apps/habits/habits/1/checkins/2026-10-06?today=2026-10-07", "GET /v1/apps/habits/habits?today=2026-10-07",
  ]);
});

// The rest of HabitsViewModelTest.kt, over its fake backend.

type Data = Extract<ScreenState<HabitsContent>, { kind: "data" }>;
const data = (c: HabitsController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const content = (c: HabitsController) => data(c).value;
const ids = (c: HabitsController) => content(c).habits.map((h) => h.id);

const HABITS = "/v1/apps/habits/habits";
const STATS = { streak: 3, best_streak: 5, total: 9, days: ["2026-10-04", "2026-10-05"] };

/**
 * A HabitSummary as the server writes it; `week` is seven 0/1 digits, oldest first. A `paused` habit is paused
 * from today, back on `resumeOn` (null: until resumed).
 */
const row = (id: string, streak = 0, week = "0000000", name = `Habit ${id}`, paused = false, resumeOn: string | null = null): Habit =>
  ({
    id, name, streak, checked_today: week.endsWith("1"), week: [...week].map((d) => d === "1"),
    paused, resume_on: resumeOn, week_paused: Array.from({ length: 7 }, (_, i) => paused && i === 6),
  });

/**
 * A fake Habits backend over the real Api. GET /habits answers `listed`, stats answer STATS, DELETE of a habit
 * answers 204, every other write answers `write`. A method in `failing` answers `failCode`. A request of
 * `hold`'s method waits for its gate. Every request is logged as "METHOD path?query body", the path relative
 * to /v1/apps/habits/habits.
 */
class Backend {
  today = "2026-10-05";
  listed: Habit[] = [row("h1")];
  write: Habit = row("h1");
  failing = new Set<string>();
  failCode = "habits_not_found";
  hold: { method: string; gate: Promise<void> } | null = null;
  log: string[] = [];

  async make(): Promise<HabitsController> {
    const { http } = await fakeHttp(async (req) => {
      const url = new URL(req.url);
      const path = url.pathname.slice(HABITS.length);
      this.log.push(`${req.method} ${path}${url.search} ${await req.text()}`.trim());
      // Built before any hold, so a held request answers what was true when it was sent.
      const answer =
        this.failing.has(req.method) ? envelope(this.failCode, 404)
        : req.method === "GET" && path === "" ? json(200, this.listed)
        : path.endsWith("/stats") ? json(200, STATS)
        : req.method === "DELETE" && !path.includes("/checkins/") ? noContent()
        : json(200, this.write);
      const hold = this.hold;
      if (hold !== null && hold.method === req.method) await hold.gate;
      return answer;
    });
    return new HabitsController(createHabitsApi(http), () => this.today);
  }
}

async function loaded(backend = new Backend()) {
  const c = await backend.make();
  c.refresh();
  await flush();
  return { backend, c };
}

const withListed = (...habits: Habit[]) => Object.assign(new Backend(), { listed: habits });

test("a write's answer is on screen before its reload lands", async () => {
  const { backend, c } = await loaded();
  const reload = Promise.withResolvers<void>();
  backend.hold = { method: "GET", gate: reload.promise };
  backend.write = row("h1", 4, "0111111");
  backend.listed = [row("h1", 4, "0111111")];

  c.toggle("h1", "2026-10-05", true);
  await flush();
  expect(content(c).habits[0].streak).toBe(4);
  expect(content(c).habits[0].checked_today).toBe(true);

  reload.resolve();
  await flush();
  expect(content(c).habits[0].streak).toBe(4);
});

test("a write in flight survives a refresh, and its own reload has the last word", async () => {
  const { backend, c } = await loaded();
  const put = Promise.withResolvers<void>();
  backend.hold = { method: "PUT", gate: put.promise };
  backend.write = row("h1", 1, "0000001");

  c.toggle("h1", "2026-10-05", true);
  await flush();
  c.refresh();
  await flush();
  backend.listed = [row("h1", 1, "0000001")];
  put.resolve();
  await flush();

  expect(backend.log.map((l) => l.split(" ")[0])).toEqual(["GET", "PUT", "GET", "GET"]);
  expect(content(c).habits[0].checked_today).toBe(true);
});

test("a second write on a habit while one is in flight is dropped, another habit's is not", async () => {
  const { backend, c } = await loaded(withListed(row("h1"), row("h2")));
  const put = Promise.withResolvers<void>();
  backend.hold = { method: "PUT", gate: put.promise };

  c.toggle("h1", "2026-10-05", true);
  await flush();
  c.toggle("h1", "2026-10-04", true);
  c.toggle("h2", "2026-10-05", true);
  await flush();
  put.resolve();
  await flush();

  const puts = () => backend.log.filter((l) => l.startsWith("PUT"));
  expect(puts().map((l) => l.split("?")[0])).toEqual(["PUT /h1/checkins/2026-10-05", "PUT /h2/checkins/2026-10-05"]);
  // Released once it lands: the next write on h1 goes through.
  backend.hold = null;
  c.toggle("h1", "2026-10-04", true);
  await flush();
  expect(puts()).toHaveLength(3);
});

test("create sends the name for today, adds the habit, and a double tap creates one", async () => {
  const { backend, c } = await loaded(withListed());
  backend.write = row("h9", 0, "0000000", "Read");
  backend.listed = [row("h9", 0, "0000000", "Read")];
  let done = 0;

  c.create("Read", () => done++);
  c.create("Read", () => done++);
  await flush();

  expect(backend.log.filter((l) => l.startsWith("POST"))).toEqual(['POST ?today=2026-10-05 {"name":"Read"}']);
  expect(ids(c)).toEqual(["h9"]);
  expect(done).toBe(1);
});

test("a failed write keeps the list, carries the plugin message and frees the habit for a retry", async () => {
  const { backend, c } = await loaded();
  backend.failing = new Set(["PATCH"]);
  let done = 0;

  c.rename("h1", "Read more", () => done++);
  await flush();

  expect(ids(c)).toEqual(["h1"]);
  expect(data(c).error).toEqual({ key: "habits_not_found" });
  expect(done).toBe(0);
  backend.failing = new Set();
  c.rename("h1", "Read more", () => done++);
  await flush();
  expect(done).toBe(1);
});

test("an error a write raised while a reload was in flight survives that reload", async () => {
  const { backend, c } = await loaded();
  const get = Promise.withResolvers<void>();
  backend.hold = { method: "GET", gate: get.promise };
  backend.failing = new Set(["PUT"]);

  c.refresh();
  await flush();
  c.toggle("h1", "2026-10-05", true);
  await flush();
  get.resolve();
  await flush();

  expect(data(c).error).toEqual({ key: "habits_not_found" });
  expect(ids(c)).toEqual(["h1"]);
});

test("a first load that fails is Error, and refreshIfUnloaded retries it", async () => {
  const backend = Object.assign(new Backend(), { failing: new Set(["GET"]) });
  const c = await backend.make();

  c.refreshIfUnloaded();
  await flush();
  expect(c.getState().kind).toBe("error");

  backend.failing = new Set();
  c.refreshIfUnloaded();
  await flush();
  expect(ids(c)).toEqual(["h1"]);
});

test("refreshIfUnloaded leaves a loaded list alone until the date changes", async () => {
  const backend = new Backend();
  const c = await backend.make();
  c.refreshIfUnloaded();
  await flush();

  c.refreshIfUnloaded();
  await flush();
  backend.today = "2026-10-06";
  c.refreshIfUnloaded();
  await flush();

  expect(backend.log).toEqual(["GET ?today=2026-10-05", "GET ?today=2026-10-06"]);
  expect(content(c).today).toBe("2026-10-06");
});

// Web-only: the override keeps the SDK's one-load rule (sdk-interfaces.md, "Added after Task 1 review").
test("refreshIfUnloaded starts nothing while a load is in flight", async () => {
  const backend = new Backend();
  const c = await backend.make();
  const get = Promise.withResolvers<void>();
  backend.hold = { method: "GET", gate: get.promise };

  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  get.resolve();
  await flush();

  expect(backend.log).toEqual(["GET ?today=2026-10-05"]);
  expect(ids(c)).toEqual(["h1"]);
});

test("opening a habit loads its stats for today, and closing it forgets them", async () => {
  const { backend, c } = await loaded();

  c.openHabit("h1");
  expect(content(c).detail).toEqual({ habitId: "h1", stats: null, error: null });
  await flush();

  expect(backend.log.at(-1)).toBe("GET /h1/stats?today=2026-10-05");
  expect(content(c).detail).toEqual({ habitId: "h1", stats: STATS, error: null });
  c.closeHabit();
  expect(content(c).detail).toBeNull();
});

test("stats that fail to load are the sheet's error, not the list's", async () => {
  const { backend, c } = await loaded();
  backend.failing = new Set(["GET"]);

  c.openHabit("h1");
  await flush();

  expect(content(c).detail).toEqual({ habitId: "h1", stats: null, error: { key: "habits_not_found" } });
  expect(data(c).error).toBeUndefined();
});

test("a reload keeps an open sheet while its habit is listed and drops it once the habit is gone", async () => {
  const { backend, c } = await loaded();
  c.openHabit("h1");
  await flush();

  c.refresh();
  await flush();
  expect(content(c).detail?.habitId).toBe("h1");

  backend.listed = [];
  c.refresh();
  await flush();
  expect(content(c).detail).toBeNull();
});

test("deleting a habit drops its row and its sheet", async () => {
  const { backend, c } = await loaded(withListed(row("h1"), row("h2")));
  c.openHabit("h1");
  await flush();
  backend.listed = [row("h2")];

  c.delete("h1");
  await flush();

  expect(backend.log).toContain("DELETE /h1");
  expect(ids(c)).toEqual(["h2"]);
  expect(content(c).detail).toBeNull();
});

test("pausing sends paused and the day back for today, and the row shows the answer", async () => {
  const { backend, c } = await loaded();
  backend.write = row("h1", 0, "0000000", "Habit h1", true, "2026-11-03");
  backend.listed = [row("h1", 0, "0000000", "Habit h1", true, "2026-11-03")];
  let done = 0;

  c.pause("h1", "2026-11-03", () => done++);
  await flush();

  expect(backend.log.filter((l) => l.startsWith("PATCH"))).toEqual(['PATCH /h1?today=2026-10-05 {"paused":true,"resume_on":"2026-11-03"}']);
  const shown = content(c).habits[0];
  expect([shown.paused, shown.resume_on]).toEqual([true, "2026-11-03"]);
  expect(done).toBe(1);
});

test("pausing with no day back sends paused alone, and resuming sends paused false", async () => {
  const { backend, c } = await loaded();

  c.pause("h1", null);
  await flush();
  c.resume("h1");
  await flush();

  expect(backend.log.filter((l) => l.startsWith("PATCH"))).toEqual([
    'PATCH /h1?today=2026-10-05 {"paused":true}', 'PATCH /h1?today=2026-10-05 {"paused":false}',
  ]);
  expect(content(c).habits[0].paused).toBe(false);
});

test("a resume the server refuses as not paused says so", async () => {
  const { backend, c } = await loaded();
  backend.failing = new Set(["PATCH"]);
  backend.failCode = "habits_not_paused";

  c.resume("h1");
  await flush();

  expect(data(c).error).toEqual({ key: "habits_not_paused" });
});

test("a pause whose day back the server refuses says to pick a day after today, and frees the habit", async () => {
  const { backend, c } = await loaded();
  backend.failing = new Set(["PATCH"]);
  backend.failCode = "habits_invalid_resume_on";
  let done = 0;

  c.pause("h1", "2026-10-05", () => done++);
  await flush();

  expect(data(c).error).toEqual({ key: "habits_invalid_resume_on" });
  expect(content(c).writing).toEqual([]);
  expect(done).toBe(0);
});

test("the done-today count leaves paused habits out of both numbers", async () => {
  const { c } = await loaded(withListed(row("h1", 0, "0000001"), row("h2"), row("h3", 0, "0000001", "Habit h3", true)));

  expect(doneToday(content(c))).toBe(1);
  expect(activeCount(content(c))).toBe(2);
});

// Web-only: the screen disables Pause and Resume from what is listed here (a dropped double tap is not enough).
test("a habit with a write in flight is listed as writing until the write lands", async () => {
  const { backend, c } = await loaded();
  const patch = Promise.withResolvers<void>();
  backend.hold = { method: "PATCH", gate: patch.promise };

  c.resume("h1");
  await flush();
  expect(content(c).writing).toEqual(["h1"]);
  c.resume("h1");
  patch.resolve();
  await flush();

  expect(content(c).writing).toEqual([]);
  expect(backend.log.filter((l) => l.startsWith("PATCH"))).toHaveLength(1);
});

test("a rename sends only the name, as older builds did", async () => {
  const { backend, c } = await loaded();

  c.rename("h1", "Read");
  await flush();

  expect(backend.log.filter((l) => l.startsWith("PATCH"))).toEqual(['PATCH /h1?today=2026-10-05 {"name":"Read"}']);
});

test("a reload that lands after a newer one is dropped", async () => {
  const backend = withListed(row("old"));
  const c = await backend.make();
  const first = Promise.withResolvers<void>();
  backend.hold = { method: "GET", gate: first.promise };

  c.refresh();
  await flush();
  backend.hold = null;
  backend.listed = [row("new")];
  c.refresh();
  await flush();
  first.resolve();
  await flush();

  expect(ids(c)).toEqual(["new"]);
});

test("offline, a check-in sends nothing, says it needs a connection, and the next one online still goes out", async () => {
  const { http, seen } = await fakeHttp((req) => json(200, req.method === "GET" ? [habit("1")] : habit("1", { checked_today: true })));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  setOnline(false);
  c.toggle("1", "2026-10-07", true);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET"]);
  expect(c.getState()).toMatchObject({ kind: "data", error: OFFLINE_WRITE });
  setOnline(true);
  c.toggle("1", "2026-10-07", true);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET", "PUT", "GET"]);
});

test("the list is saved under habits without the open sheet, and a cold open paints it", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp((req) => json(200, new URL(req.url).pathname.endsWith("/stats") ? STATS : [habit("1")]));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  c.openHabit("1");
  await flush();
  c.refresh();
  await flush();
  expect(saved.get("habits")).toMatchObject({ value: { habits: [{ id: "1" }], today: "2026-10-07", detail: null } });
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new HabitsController(createHabitsApi(silent), () => "2026-10-07");
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { habits: [{ id: "1" }], detail: null } });
});
