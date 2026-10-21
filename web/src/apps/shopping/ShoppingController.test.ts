import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import type { ScreenState } from "@/platform/screenState";
import { createShoppingApi, type ShoppingItem, type ShoppingPatch } from "./shoppingApi";
import { bought, ShoppingController, toBuy, type ShoppingContent } from "./ShoppingController";
import { ADD_BATCH } from "./shoppingLogic";

// ShoppingViewModelTest.kt

const ITEMS = "/v1/apps/shopping/items";
const ADDED = { added: ["n1"], already_listed: [], restored: [] };

const item = (id: string, name = `Item ${id}`, o: Partial<ShoppingItem> = {}): ShoppingItem =>
  ({ id, name, quantity: null, aisle: "other", checked: false, created_at: "2026-10-05T09:00:00Z", ...o });

/** One request as the fake backend saw it; `path` is relative to /v1/apps/shopping/items. */
type Call = { method: string; path: string; body: string };
const said = (x: Call) => `${x.method} ${x.path}`.trim();

/**
 * A fake Shopping backend over the real Api. GET answers `listed`, POST /items answers ADDED, clear-checked
 * answers two removed, every other write answers `write`. A method in `failing` answers `failure()`. A
 * request of `hold`'s method waits for its gate, answering what was true when it was sent.
 */
async function make(listed: ShoppingItem[] = [item("i1")]) {
  const b = {
    listed,
    write: item("i1"),
    failing: new Set<string>(),
    failure: (): Response => envelope("shopping_not_found", 404),
    hold: null as { method: string; gate: Promise<void> } | null,
    calls: [] as Call[],
  };
  const { http } = await fakeHttp(async (req) => {
    const path = new URL(req.url).pathname.slice(ITEMS.length);
    b.calls.push({ method: req.method, path, body: await req.text() });
    const answer = b.failing.has(req.method) ? b.failure()
      : req.method === "GET" ? json(200, { items: b.listed })
      : path === "" ? json(201, ADDED)
      : path === "/clear-checked" ? json(200, { removed: 2 })
      : json(200, b.write);
    const hold = b.hold;
    if (hold?.method === req.method) await hold.gate;
    return answer;
  });
  return { b, c: new ShoppingController(createShoppingApi(http)), calls: b.calls };
}

/** A controller whose first load has landed. */
async function backend(listed?: ShoppingItem[]) {
  const made = await make(listed);
  made.c.refresh();
  await flush();
  return made;
}

const data = (c: ShoppingController): Extract<ScreenState<ShoppingContent>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const ids = (c: ShoppingController) => data(c).value.items.map((r) => r.id);

test("the list loads, what is left to buy grouped by aisle in shelf order and bought items apart", async () => {
  const { c } = await backend([
    item("i1", "Soap", { aisle: "household" }),
    item("i2", "Apples", { aisle: "produce" }),
    item("i3", "Milk", { aisle: "dairy_eggs", quantity: "2 l" }),
    item("i4", "Pears", { aisle: "produce" }),
    item("i5", "Bread", { aisle: "bakery", checked: true }),
  ]);
  const content = data(c).value;
  expect(toBuy(content).map((g) => [g.aisle, g.rows.map((r) => r.id)])).toEqual([
    ["produce", ["i2", "i4"]], ["dairy_eggs", ["i3"]], ["household", ["i1"]],
  ]);
  expect(bought(content).map((r) => r.id)).toEqual(["i5"]);
  expect(content.items.find((r) => r.id === "i3")?.quantity).toBe("2 l");
});

test("add sends the pieces to aisle other in one request, then reloads, and a double tap adds once", async () => {
  const { c, calls } = await backend();
  let done = 0;
  c.add("eggs, milk", () => done++);
  c.add("eggs, milk", () => done++);
  await flush();
  expect(calls.map((x) => x.method)).toEqual(["GET", "POST", "GET"]);
  expect(JSON.parse(calls[1].body)).toEqual({ items: [{ name: "eggs", aisle: "other" }, { name: "milk", aisle: "other" }] });
  expect(done).toBe(1);
});

test("more than 30 pieces go in batches of 30, and blank text sends nothing", async () => {
  const { c, calls } = await backend();
  c.add(" , \n ");
  await flush();
  c.add(Array.from({ length: 31 }, (_, i) => `thing ${i + 1}`).join(","));
  await flush();
  const posts = calls.filter((x) => x.method === "POST");
  expect(posts.map((p) => JSON.parse(p.body).items.length)).toEqual([ADD_BATCH, 1]);
});

test("ticking an item sends only checked and shows the answer before the reload lands", async () => {
  const { b, c, calls } = await backend();
  const reload = Promise.withResolvers<void>();
  b.hold = { method: "GET", gate: reload.promise };
  b.write = item("i1", undefined, { checked: true });

  c.setChecked("i1", true);
  await flush();

  expect(calls[1]).toEqual({ method: "PATCH", path: "/i1", body: '{"checked":true}' });
  expect(data(c).value.items).toHaveLength(1);
  expect(data(c).value.items[0].checked).toBe(true);
  reload.resolve();
  await flush();
});

test("a second write on an item while one is in flight is dropped, another item's is not", async () => {
  const { b, c, calls } = await backend([item("i1"), item("i2")]);
  const patch = Promise.withResolvers<void>();
  b.hold = { method: "PATCH", gate: patch.promise };

  c.setChecked("i1", true);
  await flush();
  c.setChecked("i1", false);
  expect(c.delete(data(c).value.items[0])).toBe(false);
  c.setChecked("i2", true);
  await flush();
  patch.resolve();
  await flush();

  expect(calls.filter((x) => x.method !== "GET").map(said)).toEqual(["PATCH /i1", "PATCH /i2"]);
  // The dropped delete did not take the row off either.
  expect(ids(c)).toEqual(["i1", "i2"]);
  // Released once it lands: the next write on i1 goes through.
  b.hold = null;
  c.setChecked("i1", false);
  await flush();
  expect(calls.filter((x) => x.method === "PATCH")).toHaveLength(3);
});

test("a write in flight survives a refresh, and its own reload has the last word", async () => {
  const { b, c, calls } = await backend();
  const patch = Promise.withResolvers<void>();
  b.hold = { method: "PATCH", gate: patch.promise };
  b.write = item("i1", undefined, { checked: true });

  c.setChecked("i1", true);
  await flush();
  c.refresh();
  await flush();
  b.listed = [item("i1", undefined, { checked: true })];
  patch.resolve();
  await flush();

  expect(calls.map(said)).toEqual(["GET", "PATCH /i1", "GET", "GET"]);
  expect(data(c).value.items).toHaveLength(1);
  expect(data(c).value.items[0].checked).toBe(true);
});

test("a failed update keeps the list, carries the plugin message and frees the item for a retry", async () => {
  const { b, c, calls } = await backend();
  b.failing = new Set(["PATCH"]);
  const patch: ShoppingPatch = { name: "Oat milk", quantity: "", aisle: "drinks" };
  let done = 0;

  c.update("i1", patch, () => done++);
  await flush();

  expect(JSON.parse(calls[1].body)).toEqual({ name: "Oat milk", quantity: "", aisle: "drinks" });
  expect(data(c).error).toEqual({ key: "shopping_not_found" });
  expect(ids(c)).toEqual(["i1"]);
  expect(done).toBe(0);
  b.failing = new Set();
  c.update("i1", patch, () => done++);
  await flush();
  expect(done).toBe(1);
});

test("delete takes the row off at once and hands back the row DELETE returned", async () => {
  const { b, c, calls } = await backend([item("i1", "Milk"), item("i2")]);
  // Edited elsewhere since this list was read: DELETE answers the row as it was deleted.
  b.write = item("i1", "Milk", { quantity: "2 l" });
  b.listed = [item("i2")];
  let removed: ShoppingItem | null = null;

  expect(c.delete(data(c).value.items[0], (row) => (removed = row))).toBe(true);
  expect(ids(c)).toEqual(["i2"]);
  await flush();

  expect(calls[1]).toEqual({ method: "DELETE", path: "/i1", body: "" });
  expect(removed!.quantity).toBe("2 l");
  expect(ids(c)).toEqual(["i2"]);
});

test("a failed delete puts the row back and says why", async () => {
  const { b, c } = await backend();
  b.failing = new Set(["DELETE"]);
  let removed: ShoppingItem | null = null;

  c.delete(data(c).value.items[0], (row) => (removed = row));
  expect(ids(c)).toEqual([]);
  await flush();

  expect(ids(c)).toEqual(["i1"]);
  expect(data(c).error).toEqual({ key: "shopping_not_found" });
  expect(removed).toBeNull();
});

test("restore posts exactly the row DELETE returned to that row's restore path", async () => {
  const row = item("i1", "Milk", { aisle: "dairy_eggs", checked: true });
  const { b, c, calls } = await make([row]);
  b.write = row;
  c.refresh();
  await flush();
  let removed: ShoppingItem | null = null;
  c.delete(data(c).value.items[0], (r) => (removed = r));
  await flush();

  c.restore(removed!);
  await flush();

  const posts = calls.filter((x) => x.method === "POST");
  expect(posts).toHaveLength(1);
  expect(posts[0].path).toBe("/i1/restore");
  // Every field, quantity's null included: the server's restore body is the whole row.
  expect(JSON.parse(posts[0].body)).toEqual(row);
  expect(ids(c)).toEqual(["i1"]);
});

test("clearChecked drops the bought items, and a double tap clears once", async () => {
  const { b, c, calls } = await backend([item("i1"), item("i2", undefined, { checked: true })]);
  b.listed = [item("i1")];

  c.clearChecked();
  c.clearChecked();
  await flush();

  expect(calls.map(said)).toEqual(["GET", "POST /clear-checked", "GET"]);
  expect(ids(c)).toEqual(["i1"]);
});

test("an add to a full list carries the plugin message and does not call onSuccess", async () => {
  const { b, c } = await make();
  b.failing = new Set(["POST"]);
  b.failure = () => envelope("shopping_list_full", 409);
  c.refresh();
  await flush();
  let done = 0;

  c.add("eggs", () => done++);
  await flush();

  expect(data(c).error).toEqual({ key: "shopping_list_full" });
  expect(done).toBe(0);
});

test("a first load that fails is Error, and refreshIfUnloaded retries it", async () => {
  const { b, c } = await make();
  b.failing = new Set(["GET"]);

  c.refreshIfUnloaded();
  await flush();
  expect(c.getState().kind).toBe("error");

  b.failing = new Set();
  c.refreshIfUnloaded();
  await flush();
  expect(ids(c)).toEqual(["i1"]);
});

test("a failed reload over a standing list keeps the list, offers Retry, and is not redone on return", async () => {
  const { b, c, calls } = await backend();
  b.failing = new Set(["GET"]);

  c.refresh();
  await flush();
  c.refreshIfUnloaded();
  await flush();

  expect(ids(c)).toEqual(["i1"]);
  expect(data(c).error).toEqual({ key: "shopping_not_found" });
  expect(data(c).reloadFailed).toBe(true);
  expect(calls).toHaveLength(2);
});

test("a reload that lands after a newer one is dropped", async () => {
  const { b, c } = await make([item("old")]);
  const first = Promise.withResolvers<void>();
  b.hold = { method: "GET", gate: first.promise };

  c.refresh();
  await flush();
  b.hold = null;
  b.listed = [item("new")];
  c.refresh();
  await flush();
  first.resolve();
  await flush();

  expect(ids(c)).toEqual(["new"]);
});

test("an error a write raised while a reload was in flight survives that reload", async () => {
  const { b, c } = await backend();
  const get = Promise.withResolvers<void>();
  b.hold = { method: "GET", gate: get.promise };
  b.failing = new Set(["PATCH"]);

  c.refresh();
  await flush();
  c.setChecked("i1", true);
  await flush();
  get.resolve();
  await flush();

  expect(data(c).error).toEqual({ key: "shopping_not_found" });
  expect(ids(c)).toEqual(["i1"]);
});

test("a write's reload cancels an older GET still in flight, so the stale list never lands last", async () => {
  const { b, c } = await make([item("stale")]);
  const g1 = Promise.withResolvers<void>();
  b.hold = { method: "GET", gate: g1.promise };

  c.refresh();
  await flush();
  // g1 read STALE before it was held. The write's reload reads FRESH.
  b.hold = null;
  b.listed = [item("fresh")];
  c.setChecked("i1", true);
  await flush();
  expect(ids(c)).toEqual(["fresh"]);
  g1.resolve();
  await flush();

  expect(ids(c)).toEqual(["fresh"]);
});

test("offline, a tick and a swipe send nothing and keep the row; online the tick still goes out", async () => {
  const listed = [item("i1")];
  const { http, seen } = await fakeHttp((req) =>
    json(200, req.method === "GET" ? { items: listed } : item("i1", "Item i1", { checked: true })));
  const c = new ShoppingController(createShoppingApi(http));
  c.refresh();
  await flush();
  setOnline(false);
  c.setChecked("i1", true);
  expect(c.delete(listed[0])).toBe(false);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET"]);
  expect(c.getState()).toMatchObject({ kind: "data", value: { items: listed }, error: OFFLINE_WRITE });
  setOnline(true);
  c.setChecked("i1", true);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET", "PATCH", "GET"]);
});

test("offline, Return in the field adds nothing, keeps the draft, and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, { items: [item("i1")] }));
  const c = new ShoppingController(createShoppingApi(http));
  c.refresh();
  await flush();
  setOnline(false);
  let cleared = false;
  c.add("Milk, Eggs", () => void (cleared = true));
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET"]);
  expect(cleared).toBe(false);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
});

test("the list is saved under shopping, and a cold open paints it before the server answers", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => json(200, { items: [item("i1")] }));
  const c = new ShoppingController(createShoppingApi(http));
  c.refresh();
  await flush();
  expect(saved.get("shopping")).toMatchObject({ value: { items: [{ id: "i1" }] } });
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new ShoppingController(createShoppingApi(silent));
  cold.refresh();
  await flush();
  expect(ids(cold)).toEqual(["i1"]);
});
