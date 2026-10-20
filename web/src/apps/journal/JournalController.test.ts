import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import type { ScreenState } from "@/platform/screenState";
import { createJournalApi, type Entry } from "./journalApi";
import { canGoNext, JournalController, type JournalContent } from "./JournalController";

type Data = Extract<ScreenState<JournalContent>, { kind: "data" }>;
const data = (c: JournalController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const content = (c: JournalController) => data(c).value;
const clock = () => "2026-10-05";
async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
  const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
  return { c: new JournalController(createJournalApi(http), clock), seen };
}

const entry = (day: string, mood: Entry["mood"], created_at = `${day}T09:00:00Z`): Entry =>
  ({ id: `${day}-${mood}`, text: "x", mood, day, created_at, updated_at: created_at });
const month = (entries: Entry[]) => json(200, { items: entries });
/** JournalViewModelTest.kt's row: an entry under `id`, "T<id>" unless given. */
const row = (id: string, day = "2026-10-05", mood: Entry["mood"] = "good", text = `T${id}`): Entry =>
  ({ ...entry(day, mood), id, text });

const ENTRIES = "/v1/apps/journal/entries";
const RUN = { text: "Ran 5k", mood: "great", day: "2026-10-05" } as const;

/** Answers GET ?month=YYYY-MM from `months` (an unknown month is empty), every write with `write`, and logs every
 *  request as "METHOD path?query body". */
async function server(months: Record<string, Entry[]> = {}, write: Entry = row("x")) {
  const log: string[] = [];
  const { c } = await make(async (req, url) => {
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    return req.method === "GET" ? month(months[url.searchParams.get("month") ?? ""] ?? []) : json(200, write);
  });
  const gets = () => log.filter((l) => l.startsWith("GET"));
  return { c, log, gets };
}

test("first load reads the current month from the injected clock", async () => {
  const { c, gets } = await server({ "2026-10": [row("1")] });

  c.refresh();
  await flush();

  expect(gets()).toHaveLength(1);
  expect(gets()[0]).toContain("month=2026-10");
  expect(content(c).month).toBe("2026-10");
  expect(content(c).entries.map((e) => e.id)).toEqual(["1"]);
  expect(canGoNext(content(c))).toBe(false);
});

test("previousMonth then nextMonth navigates, and nextMonth never passes the current month", async () => {
  const { c, gets } = await server();
  c.refresh();
  await flush();

  c.previousMonth();
  await flush();
  expect(canGoNext(content(c))).toBe(true);
  c.nextMonth();
  await flush();
  c.nextMonth();
  await flush();

  expect(gets().map((g) => g.split("month=")[1].slice(0, 7))).toEqual(["2026-10", "2026-09", "2026-10"]);
});

test("showMonth clamps a future month to the current one", async () => {
  const { c, gets } = await server();

  c.showMonth("2027-01");
  await flush();

  expect(content(c).month).toBe("2026-10");
  expect(gets()).toHaveLength(1);
  expect(gets()[0]).toContain("month=2026-10");
});

test("showMonth of the month on screen does not reload it", async () => {
  const { c, gets } = await server();
  c.refresh();
  await flush();

  c.showMonth("2026-10");
  await flush();

  expect(gets()).toHaveLength(1);
});

test("create posts the entry and then reloads the month", async () => {
  const ran = row("1", "2026-10-05", "great", "Ran 5k");
  const { c, log } = await server({ "2026-10": [ran] }, ran);
  let done = 0;

  c.create(RUN, () => done++);
  await flush();

  const posts = log.filter((l) => l.startsWith("POST"));
  expect(posts).toEqual([`POST ${ENTRIES} {"text":"Ran 5k","mood":"great","day":"2026-10-05"}`]);
  expect(log.at(-1)?.startsWith("GET")).toBe(true);
  expect(content(c).entries.map((e) => e.text)).toEqual(["Ran 5k"]);
  expect(done).toBe(1);
});

test("update patches the entry and then reloads the month", async () => {
  const great = row("1", "2026-10-05", "great");
  const { c, log } = await server({ "2026-10": [great] }, great);
  let done = 0;

  c.update("1", { mood: "great" }, () => done++);
  await flush();

  const patches = log.filter((l) => l.startsWith("PATCH"));
  expect(patches).toHaveLength(1);
  expect(patches[0].startsWith(`PATCH ${ENTRIES}/1 `)).toBe(true);
  expect(patches[0]).toContain(`"mood":"great"`);
  expect(log.at(-1)?.startsWith("GET")).toBe(true);
  expect(content(c).entries.map((e) => e.mood)).toEqual(["great"]);
  expect(done).toBe(1);
});

test("delete then restore puts back the row DELETE returned, its times included, under its id", async () => {
  const stored = row("id1", "2026-10-04");
  // What the server answers for DELETE: the row as last edited, which is not what `entry` holds.
  const edited: Entry = { id: "id1", text: "Edited", mood: "great", day: "2026-10-04",
    created_at: "2026-10-04T21:00:00Z", updated_at: "2026-10-05T08:00:00Z" };
  let deleted = false;
  const log: string[] = [];
  const { c } = await make(async (req, url) => {
    log.push(`${req.method} ${url.pathname} ${await req.text()}`.trim());
    if (req.method === "DELETE") deleted = true;
    if (req.method === "POST") deleted = false;
    if (req.method === "GET") return month(deleted ? [] : [stored]);
    return json(200, req.method === "DELETE" ? edited : stored);
  });
  c.refresh();
  await flush();
  const [e] = content(c).entries;

  let removed: Entry | null = null;
  c.delete(e, (r) => (removed = r));
  await flush();
  expect(content(c).entries).toEqual([]);
  expect(removed).not.toBeNull();
  c.restore(removed!);
  await flush();

  expect(log.some((l) => l.startsWith(`DELETE ${ENTRIES}/id1`))).toBe(true);
  expect(log.filter((l) => l.includes("/id1/restore"))).toEqual([
    `POST ${ENTRIES}/id1/restore {"text":"Edited","mood":"great","day":"2026-10-04",`
      + `"created_at":"2026-10-04T21:00:00Z","updated_at":"2026-10-05T08:00:00Z"}`,
  ]);
  expect(content(c).entries.map((i) => i.id)).toEqual(["id1"]);
});

test("a failed month switch leaves the month matching what is on screen", async () => {
  const gets: string[] = [];
  const { c } = await make((_req, url) => {
    const m = url.searchParams.get("month") ?? "";
    gets.push(m);
    return m === "2026-10" ? month([row("1")]) : envelope("internal_error", 500);
  });
  c.refresh();
  await flush();

  c.previousMonth();
  await flush();
  expect(content(c).month).toBe("2026-10");
  // Still one step back from October, not two: the month stayed with what is shown.
  c.previousMonth();
  await flush();

  expect(gets).toEqual(["2026-10", "2026-09", "2026-09"]);
});

test("a mutation is never cancelled by a month switch, and the newest month wins", async () => {
  const held = Promise.withResolvers<void>();
  let posts = 0;
  const { c } = await make(async (req, url) => {
    if (req.method === "POST") {
      posts++;
      await held.promise;
      return json(200, row("1"));
    }
    const m = url.searchParams.get("month");
    return month([row(`in-${m}`, `${m}-01`)]);
  });
  c.refresh();
  await flush();
  let done = 0;

  c.create(RUN, () => done++);
  await flush();
  c.showMonth("2026-09");
  await flush();
  held.resolve();
  await flush();

  expect(done).toBe(1);
  expect(posts).toBe(1);
  expect(content(c).month).toBe("2026-09");
  expect(content(c).entries.map((e) => e.id)).toEqual(["in-2026-09"]);
});

test("a second write while one is in flight is ignored, so a double tap saves one entry", async () => {
  const held = Promise.withResolvers<void>();
  let posts = 0;
  const { c } = await make(async (req) => {
    if (req.method !== "POST") return month([]);
    posts++;
    await held.promise;
    return json(200, row("1"));
  });
  c.refresh();
  await flush();
  let done = 0;

  c.create(RUN, () => done++);
  await flush();
  c.create(RUN, () => done++);
  await flush();
  held.resolve();
  await flush();

  expect(posts).toBe(1);
  expect(done).toBe(1);
  // Released once it lands: the next write goes through.
  c.create(RUN, () => done++);
  await flush();
  expect(posts).toBe(2);
});

test("a failed write releases the guard, so the next write goes through", async () => {
  let posts = 0;
  const { c } = await make((req) => {
    if (req.method !== "POST") return month([]);
    return ++posts === 1 ? envelope("internal_error", 500) : json(200, row("1"));
  });
  c.refresh();
  await flush();
  let done = 0;

  c.create(RUN, () => done++);
  await flush();
  expect(done).toBe(0);
  c.create(RUN, () => done++);
  await flush();

  expect(posts).toBe(2);
  expect(done).toBe(1);
});

test("a failed mutation keeps the list and carries the plugin message", async () => {
  const { c } = await make((req) => (req.method === "GET" ? month([row("1")]) : envelope("journal_not_found", 404)));
  c.refresh();
  await flush();
  let done = false;

  c.update("1", { text: "New" }, () => (done = true));
  await flush();

  const state = data(c);
  expect(state.value.entries.map((e) => e.id)).toEqual(["1"]);
  expect(state.error).toEqual({ key: "journal_not_found" });
  expect(done).toBe(false);
});

test("an error a write raised survives a month load that lands after it", async () => {
  const held = Promise.withResolvers<void>();
  const { c } = await make(async (req, url) => {
    if (req.method === "PATCH") return envelope("journal_not_found", 404);
    if (url.searchParams.get("month") === "2026-09") {
      await held.promise;
      return month([row("s1", "2026-09-30")]);
    }
    return month([row("1")]);
  });
  c.refresh();
  await flush();

  c.previousMonth();
  await flush();
  c.update("1", { mood: "great" });
  await flush();
  held.resolve();
  await flush();

  const state = data(c);
  expect(state.value.month).toBe("2026-09");
  expect(state.error).toEqual({ key: "journal_not_found" });
});

test("a first load that fails is Error, and refreshIfUnloaded retries it", async () => {
  let fail = true;
  const { c } = await make(() => (fail ? envelope("internal_error", 500) : month([row("1")])));

  c.refresh();
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.refreshIfUnloaded();
  await flush();
  expect(content(c).entries.map((e) => e.id)).toEqual(["1"]);
});

test("a month switch that lands after a newer one is dropped", async () => {
  const held = Promise.withResolvers<void>();
  const { c } = await make(async (_req, url) => {
    const m = url.searchParams.get("month");
    if (m === "2026-09") await held.promise;
    return month([row(`in-${m}`, `${m}-01`)]);
  });
  c.refresh();
  await flush();

  c.showMonth("2026-09");
  await flush();
  c.showMonth("2026-08");
  await flush();
  held.resolve();
  await flush();

  expect(content(c).month).toBe("2026-08");
  expect(content(c).entries.map((e) => e.id)).toEqual(["in-2026-08"]);
});

test("a write's reload cancels an older GET of the same month, so pre-write data never lands last", async () => {
  const held = Promise.withResolvers<void>();
  let gets = 0;
  const { c } = await make(async (req) => {
    if (req.method !== "GET") return json(200, row("new"));
    if (++gets > 1) return month([row("new")]);
    await held.promise;
    return month([row("old")]);
  });
  c.refresh();
  await flush();

  c.create(RUN);
  await flush();
  expect(content(c).entries.map((e) => e.id)).toEqual(["new"]);
  held.resolve();
  await flush();

  expect(content(c).entries.map((e) => e.id)).toEqual(["new"]);
});

// Not in the Kotlin file: there a superseded load is cancelled, so its failure never runs the month reset. Here
// the fetch runs on, so the reset itself must skip a load a newer one replaced (ExpensesController.test.ts).
test("a superseded month switch that fails does not pull the month back", async () => {
  const sep = Promise.withResolvers<void>();
  const aug = Promise.withResolvers<void>();
  const { c } = await make(async (_req, url) => {
    const m = url.searchParams.get("month");
    if (m === "2026-09") {
      await sep.promise;
      return envelope("internal_error", 500);
    }
    if (m === "2026-08") await aug.promise;
    return month([row(`in-${m}`, `${m}-01`)]);
  });
  c.refresh();
  await flush();

  c.showMonth("2026-09");
  await flush();
  c.showMonth("2026-08");
  await flush();
  sep.resolve();
  await flush();
  aug.resolve();
  await flush();
  c.previousMonth();
  await flush();

  expect(content(c).month).toBe("2026-07");
  expect(data(c).error).toBeUndefined();
});

test("initialMonth is the first month loaded, and a future one is clamped to the current one", async () => {
  const { http, seen } = await fakeHttp(() => month([]));
  const past = new JournalController(createJournalApi(http), clock, "2026-08");
  past.refreshIfUnloaded();
  await flush();
  expect(content(past).month).toBe("2026-08");
  expect(canGoNext(content(past))).toBe(true);

  const future = new JournalController(createJournalApi(http), clock, "2027-01");
  future.refreshIfUnloaded();
  await flush();
  expect(content(future).month).toBe("2026-10");
  expect(seen.map((r) => new URL(r.url).searchParams.get("month"))).toEqual(["2026-08", "2026-10"]);
});

test("offline, a save sends nothing, says it needs a connection, and the next save online still goes out", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  setOnline(false);
  c.create(RUN);
  await flush();
  expect(log.filter((l) => !l.startsWith("GET"))).toEqual([]);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
  setOnline(true);
  c.create(RUN);
  await flush();
  expect(log.filter((l) => l.startsWith("POST"))).toHaveLength(1);
});

test("each month is saved under its own key, and a cold open on that month paints it", async () => {
  const saved = memSnapshots();
  const { c } = await server({ "2026-10": [row("1")] });
  c.refresh();
  await flush();
  expect([...saved.keys()]).toEqual(["journal:2026-10"]);
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new JournalController(createJournalApi(silent), clock);
  cold.refresh();
  await flush();
  expect(content(cold).entries.map((e) => e.id)).toEqual(["1"]);
});
