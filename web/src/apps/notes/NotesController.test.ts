import { afterEach, expect, test, vi } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, noContent } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { createNotesApi } from "./notesApi";
import { NotesController, type NotesContent } from "./NotesController";

// NotesViewModelTest.kt

const NOTES = "/v1/apps/notes/notes";
const AT = "2026-10-05T09:00:00Z";
const note = (id: string, opts: { title?: string; tags?: string[]; at?: string; updatedAt?: string } = {}) => ({
  id, title: opts.title ?? `n${id}`, body: "", tags: opts.tags ?? [], created_at: opts.at ?? AT,
  updated_at: opts.updatedAt ?? opts.at ?? AT,
});
const page = (notes: unknown[], next: string | null = null) => json(200, { items: notes, next_cursor: next });
const notFound = () => new Response("", { status: 404 });

async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
  const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
  return { c: new NotesController(createNotesApi(http)), seen };
}
type Data = Extract<ScreenState<NotesContent>, { kind: "data" }>;
const data = (c: NotesController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const titles = (c: NotesController) => data(c).value.notes.map((n) => n.title);
const ids = (c: NotesController) => data(c).value.notes.map((n) => n.id);
afterEach(() => vi.useRealTimers());

test("a plain refresh sends neither q nor tag", async () => {
  const { c, seen } = await make(() => page([]));
  c.refresh();
  await flush();
  expect(seen).toHaveLength(1);
  expect([...new URL(seen[0].url).searchParams.keys()]).toEqual([]);
});

test("the search text reaches the request as q", async () => {
  const queries: (string | null)[] = [];
  const { c } = await make((_req, url) => {
    queries.push(url.searchParams.get("q"));
    return page([note("1")]);
  });
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("bánh mì");
  await vi.runAllTimersAsync();
  expect(queries).toEqual([null, "bánh mì"]);
  expect(data(c).value.query).toBe("bánh mì");
});

test("a burst of keystrokes costs one request", async () => {
  let calls = 0;
  const { c } = await make(() => (calls++, page([])));
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("b");
  await vi.advanceTimersByTimeAsync(100);
  c.search("bá");
  await vi.advanceTimersByTimeAsync(100);
  c.search("bánh");
  await vi.runAllTimersAsync();
  expect(calls).toBe(2);
});

test("the tag chip combines with the search box in one request", async () => {
  const sent: [string | null, string | null][] = [];
  const { c } = await make((_req, url) => {
    sent.push([url.searchParams.get("q"), url.searchParams.get("tag")]);
    return page([note("1", { tags: ["work"] })]);
  });
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("standup");
  await vi.runAllTimersAsync();
  c.selectTag("work");
  await vi.runAllTimersAsync();
  expect(sent.at(-1)).toEqual(["standup", "work"]);
  expect(data(c).value.tag).toBe("work");
});

test("a new note lands at the head of the list and keeps the pages already loaded", async () => {
  const { c } = await make((req, url) => {
    const cursor = url.searchParams.get("cursor");
    if (req.method === "GET" && cursor === null) return page([note("1", { title: "a" })], "c1");
    if (req.method === "GET" && cursor === "c1") return page([note("2", { title: "b" })]);
    if (req.method === "POST") return json(201, note("3", { title: "c" }));
    return notFound();
  });
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.create("c", "", []);
  await flush();
  expect(titles(c)).toEqual(["c", "a", "b"]);
});

test("an edit moves its note to the front, where the next refresh will put it", async () => {
  const { c } = await make((req, url) => {
    if (req.method === "GET") return page([note("1", { title: "a" }), note("2", { title: "b" })]);
    if (req.method === "PATCH" && url.pathname === `${NOTES}/2`) {
      return json(200, note("2", { title: "b edited", updatedAt: "2026-10-06T09:00:00Z" }));
    }
    return notFound();
  });
  c.refresh();
  await flush();
  c.update("2", "b edited", "", []);
  await flush();
  expect(titles(c)).toEqual(["b edited", "a"]);
  const [newest, older] = data(c).value.notes;
  expect(newest.updatedAtMillis).toBeGreaterThan(older.updatedAtMillis);
});

test("deleting a note on page two leaves page one and its sibling alone", async () => {
  let deleted = false;
  const { c } = await make((req, url) => {
    const cursor = url.searchParams.get("cursor");
    if (req.method === "GET" && cursor === null) return page([note("1", { title: "a" })], "c1");
    if (req.method === "GET" && cursor === "c1") return page([note("2", { title: "b" }), note("3", { title: "c" })]);
    if (req.method === "DELETE" && url.pathname === `${NOTES}/3`) {
      deleted = true;
      return noContent();
    }
    return notFound();
  });
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.delete("3");
  await flush();
  expect(deleted).toBe(true);
  expect(titles(c)).toEqual(["a", "b"]);
});

test("loadMore appends the next page and stops when the cursor runs out", async () => {
  let calls = 0;
  const { c } = await make((_req, url) => {
    calls++;
    const cursor = url.searchParams.get("cursor");
    if (cursor === null) return page([note("1")], "c1");
    if (cursor === "c1") return page([note("2")]);
    throw new Error(`unexpected cursor ${cursor}`);
  });
  c.refresh();
  await flush();
  expect(ids(c)).toEqual(["1"]);
  expect(data(c).value.hasMore).toBe(true);
  c.loadMore();
  await flush();
  expect(ids(c)).toEqual(["1", "2"]);
  expect(data(c).value.hasMore).toBe(false);
  c.loadMore();
  await flush();
  expect(calls).toBe(2);
});

test("a page response whose cursor chain a refresh replaced is dropped", async () => {
  const gate = Promise.withResolvers<void>();
  const { c } = await make(async (_req, url) => {
    const cursor = url.searchParams.get("cursor");
    if (cursor === null) return page([note("1")], "c2");
    if (cursor === "c2") return page([note("2")], "c3");
    if (cursor === "c3") {
      await gate.promise;
      return page([note("3")], "c4");
    }
    throw new Error(`unexpected cursor ${cursor}`);
  });
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  expect(ids(c)).toEqual(["1", "2"]);
  c.loadMore();
  await flush();
  c.refresh();
  await flush();
  gate.resolve();
  await flush();
  expect(ids(c)).toEqual(["1"]);
});

test("a failed edit over a loaded list surfaces Notes' own message without losing the list", async () => {
  const { c } = await make((req) => (req.method === "GET" ? page([note("1")]) : envelope("notes_note_not_found", 404)));
  c.refresh();
  await flush();
  c.update("1", "t", "", []);
  await flush();
  expect(data(c).value.notes.map((n) => n.id)).toEqual(["1"]);
  expect(data(c).error).toEqual({ key: "notes_note_not_found" });
  expect(data(c).reloadFailed).toBeFalsy();
});

test("a failed refresh over a loaded list is a reload failure, and errorShown clears it", async () => {
  let call = 0;
  const { c } = await make(() => (++call === 1 ? page([note("1", { title: "a" })]) : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  expect(data(c).reloadFailed).toBe(true);
  expect(titles(c)).toEqual(["a"]);
  c.errorShown();
  expect(data(c).error).toBeUndefined();
  expect(data(c).reloadFailed).toBe(false);
});

test("a failed load-more is an action failure, not a reload", async () => {
  let call = 0;
  const { c } = await make(() => (++call === 1 ? page([note("1", { title: "a" })], "c") : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  expect(data(c).error).toBeDefined();
  expect(data(c).reloadFailed).toBeFalsy();
});

test("a mutation that succeeds clears the message a failed one left", async () => {
  const { c } = await make((req) => {
    if (req.method === "GET") return page([note("1", { title: "a" })]);
    if (req.method === "PATCH") return envelope("notes_note_not_found", 404);
    if (req.method === "DELETE") return noContent();
    return notFound();
  });
  c.refresh();
  await flush();
  c.update("1", "a", "", []);
  await flush();
  expect(data(c).error).toEqual({ key: "notes_note_not_found" });
  c.delete("1");
  await flush();
  expect(data(c).error).toBeUndefined();
});

test("the tag row keeps every tag seen while a tag filter narrows the list", async () => {
  const { c } = await make((_req, url) =>
    url.searchParams.get("tag") === null
      ? page([note("1", { tags: ["work"] }), note("2", { tags: ["home"] })])
      : page([note("1", { tags: ["work"] })]));
  c.refresh();
  await flush();
  expect(data(c).value.tags).toEqual(["home", "work"]);
  c.selectTag("work");
  await flush();
  expect(data(c).value.tags).toEqual(["home", "work"]);
  expect(data(c).value.notes.map((n) => n.id)).toEqual(["1"]);
});

test("a timestamp the client cannot parse fails the load instead of the composition", async () => {
  const { c } = await make(() => page([note("1", { at: "yesterday" })]));
  c.refresh();
  await flush();
  expect(c.getState().kind).toBe("error");
});

test("refreshIfUnloaded loads once, then not again over a loaded list", async () => {
  let calls = 0;
  const { c } = await make(() => (calls++, page([])));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(calls).toBe(1);
});

test("refreshIfUnloaded loads again after a load that failed", async () => {
  let calls = 0;
  const { c } = await make(() => (++calls === 1 ? new Response("", { status: 503 }) : page([])));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(calls).toBe(2);
});

test("a stale search response cannot land after a newer one", async () => {
  const gate = Promise.withResolvers<void>();
  const { c } = await make(async (_req, url) => {
    if (url.searchParams.get("q") === "ba") {
      await gate.promise;
      return page([note("1", { title: "stale" })], "stale");
    }
    return page([note("2", { title: "fresh" })]);
  });
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("ba");
  await vi.runAllTimersAsync();
  c.search("banh");
  await vi.runAllTimersAsync();
  gate.resolve();
  await vi.runAllTimersAsync();
  expect(titles(c)).toEqual(["fresh"]);
  expect(data(c).value.hasMore).toBe(false);
});

test("a note created outside the tag filter does not join the list", async () => {
  const { c } = await make((req) =>
    req.method === "POST"
      ? json(201, note("2", { title: "home thing", tags: ["home"] }))
      : page([note("1", { title: "work thing", tags: ["work"] })]));
  c.refresh();
  await flush();
  c.selectTag("work");
  await flush();
  c.create("home thing", "", ["home"]);
  await flush();
  expect(data(c).value.notes.map((n) => n.title)).toEqual(["work thing"]);
});

test("an edit that drops the filtered tag takes the note out of the list", async () => {
  const { c } = await make((req) =>
    req.method === "PATCH"
      ? json(200, note("2", { title: "b", tags: [] }))
      : page([note("1", { title: "a", tags: ["work"] }), note("2", { title: "b", tags: ["work"] })]));
  c.refresh();
  await flush();
  c.selectTag("work");
  await flush();
  c.update("2", "b", "", []);
  await flush();
  expect(titles(c)).toEqual(["a"]);
});

test("a page append leaves a refresh in flight still looking like one", async () => {
  const gate = Promise.withResolvers<void>();
  let firstPageCalls = 0;
  const { c } = await make(async (_req, url) => {
    if (url.searchParams.get("cursor") === null) {
      if (++firstPageCalls > 1) await gate.promise;
      return page([note("1")], "c1");
    }
    return page([note("2")]);
  });
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  expect(data(c).refreshing).toBe(true);
  c.loadMore();
  await flush();
  expect(titles(c)).toEqual(["n1", "n2"]);
  expect(data(c).refreshing).toBe(true);
  gate.resolve();
  await flush();
});

test("a mutation is not clobbered by a load that was already in flight", async () => {
  const gate = Promise.withResolvers<void>();
  let gets = 0;
  let created = false;
  const { c } = await make(async (req) => {
    if (req.method === "POST") {
      created = true;
      return json(201, note("2", { title: "just written" }));
    }
    gets++;
    const items = created ? [note("2", { title: "just written" }), note("1", { title: "a" })] : [note("1", { title: "a" })];
    if (gets === 2) await gate.promise;
    return page(items);
  });
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  c.create("just written", "", []);
  await flush();
  gate.resolve();
  await flush();
  expect(titles(c)).toEqual(["just written", "a"]);
});

test("a load-more from a replaced chain is dropped even when the cursor value repeats", async () => {
  const gate = Promise.withResolvers<void>();
  const { c } = await make(async (_req, url) => {
    if (url.searchParams.get("cursor") === null) return page([note("1", { title: "a" })], "c1");
    if (url.searchParams.get("tag") === null) {
      await gate.promise;
      return page([note("2", { title: "unfiltered" })]);
    }
    throw new Error("the filtered chain never asks for a second page in this test");
  });
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.selectTag("work");
  await flush();
  gate.resolve();
  await flush();
  expect(titles(c)).toEqual(["a"]);
});

test("dispose cancels a pending search, so no request goes out after unmount", async () => {
  let calls = 0;
  const { c } = await make(() => (calls++, page([])));
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("late");
  c.dispose();
  await vi.runAllTimersAsync();
  expect(calls).toBe(1);
});

test("only the unfiltered list is saved, without its Load more", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => page([note("1")], "c1"));
  const c = new NotesController(createNotesApi(http), 0);
  c.refresh();
  await flush();
  expect(saved.get("notes")).toMatchObject({ value: { notes: [{ id: "1" }], hasMore: false, query: "", tag: null } });
  saved.clear();
  c.search("milk");
  await flush();
  c.selectTag("home");
  await flush();
  expect(saved.size).toBe(0);
});

test("a load that lands during the search debounce saves the unfiltered list without the typed search", async () => {
  const saved = memSnapshots();
  const gate = Promise.withResolvers<void>();
  const { http } = await fakeHttp(async () => {
    await gate.promise;
    return page([note("1")]);
  });
  const c = new NotesController(createNotesApi(http));
  c.refresh();
  await flush();
  c.search("milk");
  gate.resolve();
  await flush();
  expect(saved.get("notes")).toMatchObject({ value: { notes: [{ id: "1" }], query: "", tag: null } });
  c.dispose();
});
