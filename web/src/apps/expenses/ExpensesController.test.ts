import { expect, test, vi } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import type { ScreenState } from "@/platform/screenState";
import {
  createExpensesApi, type BudgetIn, type CategoryDeleted, type CategoryOut, type CurrencyBudget, type CurrencyTotal,
  type Expense, type FundOption, type IncomeOut,
} from "./expensesApi";
import {
  canGoNext, currencies, ExpensesController, isCurrentMonth, selectedBudget, selectedTotal, type ExpensesContent,
} from "./ExpensesController";
import { draftToUpdate, type ExpenseDraft } from "./expensesLogic";

const CATS: CategoryOut[] = [
  { key: "food", name: null, emoji: null, is_default: true },
  { key: "c1a2b3c4", name: "Coffee", emoji: "☕", is_default: false },
  { key: "other", name: null, emoji: null, is_default: true },
];
const DELETED: CategoryDeleted = {
  id: "a".repeat(24), position: 1, category: CATS[1], moved_expense_ids: ["b".repeat(24)], moved_limits: [],
};

const month = (items: Expense[]) => json(200, {
  items,
  totals: [...new Set(items.map((e) => e.currency))].map((currency) => ({ currency, total: "10", by_category: [] })),
  previous_totals: [],
  categories: CATS,
  custom_categories: true,
  budgets: [],
});
const data = (c: ExpensesController): Extract<ScreenState<ExpensesContent>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const content = (c: ExpensesController) => data(c).value;
const clock = () => "2026-10-05";

test("an older server's month, which names none, is the injected clock's", async () => {
  const { http, seen } = await fakeHttp(() => month([]));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  expect(seen).toHaveLength(1);
  expect(new URL(seen[0].url).search).toBe("?today=2026-10-05");
  expect(content(c)).toMatchObject({ month: "2026-10", currentMonth: "2026-10", startDay: 1, fromDay: null, toDay: null });
  expect(canGoNext(content(c))).toBe(false);
});

// The rest of ExpensesViewModelTest.kt, over its fake backend.

const EXPENSES = "/v1/apps/expenses/expenses";

/** A row as the server writes it. */
const row = (id: string, amount: string, currency = "USD", day = "2026-10-05", category: Expense["category"] = "food"): Expense =>
  ({ id, amount, currency, title: `T${id}`, category, spent_on: day, created_at: "2026-10-05T00:00:00Z" });
const page = (items: Expense[], totals: CurrencyTotal[] = [], previous: CurrencyTotal[] = [], budgets: CurrencyBudget[] = []) =>
  ({ items, totals, previous_totals: previous, categories: CATS, custom_categories: true, budgets });
/** A budget with food limited to `limit` and `spent` spent; an inactive one carries only `suggested`. */
const budget = (currency: string, { active = false, limit = "3000000", spent = "0" } = {}): CurrencyBudget =>
  active
    ? {
      currency, active, from_month: "2026-10", total_limit: limit, total_spent: spent, remaining: limit,
      rows: [{ category: "food", limit, spent }],
    }
    : { currency, active, total_limit: "0", total_spent: spent, remaining: "0", rows: [], suggested: { food: spent } };
const total = (currency: string, amount: string): CurrencyTotal =>
  ({ currency, total: amount, by_category: [{ category: "food", total: amount }] });

/** What this server adds to a month: its key, its days with the month starting on the 15th, and the current key. */
const period = (key: string, current: string) => {
  const to = new Date(Date.UTC(Number(key.slice(0, 4)), Number(key.slice(5, 7)), 14)).toISOString().slice(0, 10);
  return { month: key, from_day: `${key}-15`, to_day: to, start_day: 15, current_month: current };
};

/**
 * Answers GET ?month=YYYY-MM from `months` (an unknown month is empty), every write with `write`, and logs every
 * request as "METHOD path?query body". A GET without a month answers `fake.current`'s, as the server answers the user's
 * current month.
 */
async function server(
  months: Record<string, ReturnType<typeof page>> = {}, write: unknown = row("x", "1"), today: () => string = clock,
) {
  const log: string[] = [];
  const fake = { current: "2026-10" };
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    return json(200, req.method === "GET" ? (months[url.searchParams.get("month") ?? fake.current] ?? page([])) : write);
  });
  const gets = () => log.filter((l) => l.startsWith("GET"));
  return { c: new ExpensesController(createExpensesApi(http), today), log, gets, fake };
}

test("the first load sends no month, and the server's month and current month seed the state", async () => {
  const { c, gets } = await server({ "2026-10": { ...page([]), ...period("2026-10", "2026-10") } });
  c.refresh();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?today=2026-10-05`]);
  expect(content(c)).toMatchObject({
    month: "2026-10", currentMonth: "2026-10", startDay: 15, fromDay: "2026-10-15", toDay: "2026-11-14",
  });
});

test("a pay month that started last calendar month is the current one", async () => {
  // October 5th with the month starting on the 15th: the current month is September's (Sep 15 - Oct 14).
  const { c, fake } = await server({ "2026-09": { ...page([]), ...period("2026-09", "2026-09") } });
  fake.current = "2026-09";
  c.refresh();
  await flush();
  expect(content(c).month).toBe("2026-09");
  expect(isCurrentMonth(content(c))).toBe(true);
  expect(canGoNext(content(c))).toBe(false);
});

test("nextMonth from the current month asks for nothing", async () => {
  const { c, gets } = await server({ "2026-10": { ...page([]), ...period("2026-10", "2026-10") } });
  c.refresh();
  await flush();
  c.nextMonth();
  await flush();
  expect(gets()).toHaveLength(1);
  expect(content(c).month).toBe("2026-10");
});

test("nextMonth asks for nothing while the shown month is the current one, even when it lags the calendar", async () => {
  // November 10th with the month starting on the 15th: the current month is 2026-10 (Oct 15 - Nov 14).
  const { c, gets } = await server({ "2026-10": { ...page([]), ...period("2026-10", "2026-10") } }, row("x", "1"), () => "2026-11-10");
  c.refresh();
  await flush();
  c.nextMonth();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?today=2026-11-10`]);
  expect(content(c).month).toBe("2026-10");
});

test("previousMonth steps the key back from the server's month", async () => {
  const { c, gets } = await server({
    "2026-10": { ...page([]), ...period("2026-10", "2026-10") },
    "2026-09": { ...page([]), ...period("2026-09", "2026-10") },
  });
  c.refresh();
  await flush();
  c.previousMonth();
  await flush();
  expect(gets().at(-1)).toBe(`GET ${EXPENSES}?month=2026-09&today=2026-10-05`);
  expect(content(c)).toMatchObject({ month: "2026-09", fromDay: "2026-09-15" });
  expect(canGoNext(content(c))).toBe(true);
});

test("showMonth asks for a month up to today's calendar one, and the answer clamps it to the current month", async () => {
  const { c, gets, fake } = await server({
    "2026-10": { ...page([]), ...period("2026-10", "2026-09") },
    "2026-09": { ...page([]), ...period("2026-09", "2026-09") },
  });
  fake.current = "2026-09";
  c.refresh();
  await flush();
  // A card dated October 5th names 2026-10, which has not begun for a month starting on the 15th. November is past
  // even today's calendar month, so it is never asked for.
  c.showMonth("2026-11");
  await flush();
  expect(gets()).toEqual([
    `GET ${EXPENSES}?today=2026-10-05`,
    `GET ${EXPENSES}?month=2026-10&today=2026-10-05`,
    `GET ${EXPENSES}?month=2026-09&today=2026-10-05`,
  ]);
  expect(content(c).month).toBe("2026-09");
});

test("a card's month that began after the screen loaded is shown, not clamped to the stale current month", async () => {
  // Loaded on October 14th, the last day of Sep 15 - Oct 14; the card comes on the 16th, in Oct 15 - Nov 14.
  let now = "2026-10-14";
  const { c, gets, fake } = await server({
    "2026-09": { ...page([]), ...period("2026-09", "2026-09") },
    "2026-10": { ...page([]), ...period("2026-10", "2026-10") },
  }, row("x", "1"), () => now);
  fake.current = "2026-09";
  c.refresh();
  await flush();
  now = "2026-10-16";
  c.showMonth("2026-10");
  await flush();
  expect(gets().at(-1)).toBe(`GET ${EXPENSES}?month=2026-10&today=2026-10-16`);
  expect(content(c)).toMatchObject({ month: "2026-10", currentMonth: "2026-10" });
});

test("a card's month asked before any load is loaded as given, then clamped to the server's current month", async () => {
  const log: string[] = [];
  const months: Record<string, unknown> = {
    "2026-10": { ...page([]), ...period("2026-10", "2026-09") },
    "2026-09": { ...page([]), ...period("2026-09", "2026-09") },
  };
  const { http } = await fakeHttp((req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search}`);
    return json(200, months[url.searchParams.get("month") ?? "2026-09"]);
  });
  const c = new ExpensesController(createExpensesApi(http), clock, "2026-10");
  c.refreshIfUnloaded();
  await flush();
  expect(log).toEqual([`GET ${EXPENSES}?month=2026-10&today=2026-10-05`, `GET ${EXPENSES}?month=2026-09&today=2026-10-05`]);
  expect(content(c).month).toBe("2026-09");
});

test("the selected currency defaults to the one with the most expenses", async () => {
  const { c } = await server({
    "2026-10": page([row("1", "50000", "VND"), row("2", "20000", "VND"), row("3", "5")], [total("USD", "5"), total("VND", "70000")],
      [], [budget("USD", { spent: "5" }), budget("VND", { spent: "70000" })]),
  });
  c.refresh();
  await flush();
  expect(content(c).selectedCurrency).toBe("VND");
  expect(currencies(content(c))).toEqual(["USD", "VND"]);
  expect(selectedTotal(content(c))?.total).toBe("70000");
});

test("a chosen currency survives a reload when the month still has it, and falls back when it does not", async () => {
  const both = page([row("1", "50000", "VND"), row("2", "20000", "VND"), row("3", "5")], [total("USD", "5"), total("VND", "70000")],
    [], [budget("USD", { spent: "5" }), budget("VND", { spent: "70000" })]);
  const vndOnly = page([row("4", "10", "VND", "2026-09-01")], [total("VND", "10")], [], [budget("VND", { spent: "10" })]);
  const { c } = await server({ "2026-10": both, "2026-09": vndOnly });
  c.refresh();
  await flush();

  c.selectCurrency("USD");
  c.refresh();
  await flush();
  expect(content(c).selectedCurrency).toBe("USD");

  c.previousMonth();
  await flush();
  expect(content(c).selectedCurrency).toBe("VND");
});

test("an empty month has no selected currency", async () => {
  const { c } = await server();
  c.refresh();
  await flush();
  expect(content(c).selectedCurrency).toBeNull();
  expect(selectedTotal(content(c))).toBeNull();
});

test("previousMonth then nextMonth navigates, and nextMonth never passes the current month", async () => {
  const { c, gets } = await server();
  c.refresh();
  await flush();

  c.previousMonth();
  await flush();
  c.nextMonth();
  await flush();
  c.nextMonth();
  await flush();

  expect(gets().map((g) => new URL(g.slice(4), "http://x").searchParams.get("month"))).toEqual([null, "2026-09", "2026-10"]);
});

test("showMonth clamps a future month to the current one", async () => {
  const { c, gets } = await server();
  c.refresh();
  await flush();
  c.showMonth("2027-01");
  await flush();
  expect(content(c).month).toBe("2026-10");
  expect(gets()).toEqual([`GET ${EXPENSES}?today=2026-10-05`]);
});

test("create posts and then reloads the month, so totals are the server's", async () => {
  const reloaded = page([row("1", "14.00")], [total("USD", "14.00")]);
  const { c, log } = await server({ "2026-10": reloaded }, row("1", "14.00"));
  let done = 0;

  c.create({ amount: "14.00", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", fund: null }, () => done++);
  await flush();

  const posts = log.filter((l) => l.startsWith("POST"));
  expect(posts).toHaveLength(1);
  expect(posts[0]).toContain(`"amount":"14.00"`);
  expect(log.at(-1)?.startsWith("GET")).toBe(true);
  expect(selectedTotal(content(c))?.total).toBe("14.00");
  expect(done).toBe(1);
});

test("delete then restore puts the same row back under its id", async () => {
  const bills = row("id1", "14.00", "USD", "2026-10-05", "bills");
  // What the server answers for DELETE: the row as last edited, which is not what `expense` holds.
  const edited = row("id1", "20.00", "USD", "2026-10-05", "bills");
  let deleted = false;
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(`${req.method} ${new URL(req.url).pathname} ${await req.text()}`.trim());
    if (req.method === "DELETE") deleted = true;
    if (req.method === "POST") deleted = false;
    if (req.method === "GET") return json(200, page(deleted ? [] : [bills]));
    return json(200, req.method === "DELETE" ? edited : bills);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  const [e] = content(c).items;

  let removed: Expense | null = null;
  c.delete(e, (r) => (removed = r));
  await flush();
  expect(content(c).items).toEqual([]);
  c.restore(removed!);
  await flush();

  expect(log.some((l) => l.startsWith(`DELETE ${EXPENSES}/id1`))).toBe(true);
  const restores = log.filter((l) => l.includes("/id1/restore"));
  expect(restores).toHaveLength(1);
  expect(restores[0].startsWith("POST")).toBe(true);
  for (const part of [`amount":"20.00`, `currency":"USD`, `title":"Tid1`, `category":"bills`, `spent_on":"2026-10-05`]) {
    expect(restores[0]).toContain(part);
  }
  expect(content(c).items.map((i) => i.id)).toEqual(["id1"]);
});

test("retry checks the expense's pay period, restores the deleted payload once and keeps the month on screen", async () => {
  const deleted = { ...row("id1", "45000", "VND"), fund: "g1", fund_name: "Trip" };
  const writes: string[] = [];
  const { http, seen } = await fakeHttp(async (req) => {
    if (req.method === "POST") {
      writes.push(await req.text());
      return writes.length === 1 ? envelope("internal_error", 500) : json(200, deleted);
    }
    const key = new URL(req.url).searchParams.get("month") ?? "2026-09";
    return json(200, { ...page([]), ...period(key, "2026-09") });
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  const offer = vi.fn();
  c.restore(deleted, offer);
  await flush();
  expect(offer).toHaveBeenCalledWith({ key: "superin_error_server_down" }, expect.any(Function));
  expect(data(c).error).toBeUndefined();
  expect(writes).toHaveLength(1);
  c.previousMonth();
  await flush();
  const retry = offer.mock.calls[0][1];
  retry();
  retry();
  await flush();
  expect(seen.slice(-4).map((r) => new URL(r.url).searchParams.get("month"))).toEqual(["2026-10", "2026-09", null, "2026-08"]);
  expect(seen.filter((r) => r.method === "POST").map((r) => new URL(r.url).pathname))
    .toEqual([EXPENSES + "/id1/restore", EXPENSES + "/id1/restore"]);
  expect(writes).toHaveLength(2);
  expect(writes[1]).toBe(writes[0]);
  expect(JSON.parse(writes[1])).toEqual({
    title: "Tid1", amount: "45000", currency: "VND", category: "food", spent_on: clock(), fund: "g1",
  });
  expect(content(c).month).toBe("2026-08");
});

test("a response lost after restore only needs a read, even if the restored row was edited elsewhere", async () => {
  const deleted = row("id1", "10");
  const edited = { ...deleted, amount: "20" };
  let saved = false;
  const { http, seen } = await fakeHttp((req) => {
    if (req.method === "GET") return month(saved ? [edited] : []);
    saved = true;
    throw new TypeError("Failed to fetch");
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  const offer = vi.fn();
  c.restore(deleted, offer);
  await flush();
  offer.mock.calls[0][1]();
  await flush();
  expect(seen.filter((r) => r.method === "POST")).toHaveLength(1);
  expect(content(c).items).toEqual([edited]);
});

test("a failed check and an offline retry offer another attempt without a blind write", async () => {
  const deleted = row("id1", "10");
  const { http, seen } = await fakeHttp(() => envelope("internal_error", 500));
  const c = new ExpensesController(createExpensesApi(http), clock);
  const offer = vi.fn();
  c.restore(deleted, offer);
  await flush();
  offer.mock.calls[0][1]();
  await flush();
  expect(offer).toHaveBeenCalledTimes(2);
  setOnline(false);
  offer.mock.calls[1][1]();
  expect(offer).toHaveBeenLastCalledWith(OFFLINE_WRITE, expect.any(Function));
  setOnline(true);
  c.dispose();
  offer.mock.calls[2][1]();
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["POST", "GET"]);
});

test("leaving during the retry check prevents a restore in the next session", async () => {
  const held = Promise.withResolvers<void>();
  const { http, seen } = await fakeHttp(async (req) => {
    if (req.method === "POST") return envelope("internal_error", 500);
    await held.promise;
    return month([]);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  const offer = vi.fn();
  c.restore(row("id1", "10"), offer);
  await flush();
  offer.mock.calls[0][1]();
  await flush();
  c.dispose();
  held.resolve();
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["POST", "GET"]);
  expect(offer).toHaveBeenCalledTimes(1);
});

test.each([true, false])("a spent restore marker succeeds only if the row is present (%s)", async (wonRace) => {
  const deleted = row("id1", "10");
  let writes = 0;
  const { http } = await fakeHttp((req) => {
    if (req.method === "GET") return month(writes === 2 && wonRace ? [deleted] : []);
    return ++writes === 1 ? envelope("internal_error", 500) : envelope("expenses_not_found", 404);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  const offer = vi.fn();
  c.restore(deleted, offer);
  await flush();
  offer.mock.calls[0][1]();
  await flush();
  expect(content(c).items).toEqual(wonRace ? [deleted] : []);
  expect(data(c).error).toEqual(wonRace ? undefined : { key: "expenses_not_found" });
  expect(offer).toHaveBeenCalledTimes(1);
});

test("the month carries the user's categories and whether new ones are allowed", async () => {
  const { http } = await fakeHttp(() => json(200, { ...page([]), custom_categories: false }));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  expect(content(c).categories.map((x) => x.key)).toEqual(["food", "c1a2b3c4", "other"]);
  expect(content(c).customCategories).toBe(false);
});

// Not in the Kotlin file: there the generated model refuses the page; here a missing field would reach lookOf.
test("a month from a server without categories reads as none, with adding off", async () => {
  const { http } = await fakeHttp(() => json(200, { items: [], totals: [], previous_totals: [] }));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  expect(content(c).categories).toEqual([]);
  expect(content(c).customCategories).toBe(false);
});

test("deleting a category hands back what DELETE returned, and restoring sends exactly that", async () => {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(`${req.method} ${new URL(req.url).pathname} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, page([]));
    return json(200, req.method === "DELETE" ? DELETED : CATS[1]);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let got: CategoryDeleted | null = null;
  c.deleteCategory("c1a2b3c4", (d) => (got = d));
  await flush();
  expect(got).toEqual(DELETED);
  c.restoreCategory(got!);
  await flush();
  const restore = log.find((l) => l.startsWith("POST /v1/apps/expenses/categories/c1a2b3c4/restore"));
  expect(JSON.parse(restore!.slice(restore!.indexOf("{")))).toEqual(DELETED);
  expect(log.filter((l) => l.startsWith("GET"))).toHaveLength(3);
});

test("creating a category hands the new row to onCreated, then the month reloads", async () => {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(`${req.method} ${new URL(req.url).pathname} ${await req.text()}`.trim());
    return req.method === "GET" ? json(200, page([])) : json(200, { key: "c9", name: "Pets", emoji: null, is_default: false });
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let made: CategoryOut | null = null;
  c.createCategory({ name: "Pets", emoji: null }, (row) => (made = row));
  await flush();
  expect(made!.key).toBe("c9");
  expect(log.filter((l) => l.startsWith("GET"))).toHaveLength(2);
});

test("editing sends both fields, nulls included, so a reset reaches the server", async () => {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(`${req.method} ${new URL(req.url).pathname} ${await req.text()}`.trim());
    return req.method === "GET" ? json(200, page([])) : json(200, { key: "food", name: null, emoji: null, is_default: true });
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.updateCategory("food", { name: null, emoji: null });
  await flush();
  expect(log).toContain('PUT /v1/apps/expenses/categories/food {"name":null,"emoji":null}');
});

// Not in the brief's list: the category writes share mutate()'s guard, so a failure stays inline and nothing reloads.
test("a refused category write carries the plugin's message and runs no callback", async () => {
  const { http, seen } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, page([])) : envelope("expenses_category_locked", 409));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let deleted = false;
  c.deleteCategory("other", () => (deleted = true));
  await flush();
  expect(deleted).toBe(false);
  expect(data(c).error).toEqual({ key: "expenses_category_locked" });
  expect(seen.filter((r) => r.method === "GET")).toHaveLength(1);
});

test("a failed month switch leaves the month matching what is on screen", async () => {
  const gets: string[] = [];
  const { http } = await fakeHttp((req) => {
    const m = new URL(req.url).searchParams.get("month") ?? "";
    gets.push(m);
    return m === "" ? json(200, page([row("1", "1")])) : envelope("internal_error", 500);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();

  c.previousMonth();
  await flush();
  expect(content(c).month).toBe("2026-10");
  c.previousMonth();
  await flush();

  expect(gets).toEqual(["", "2026-09", "2026-09"]);
});

test("a mutation is never cancelled by a month switch, and the newest month wins", async () => {
  const held = Promise.withResolvers<void>();
  let posts = 0;
  const { http } = await fakeHttp(async (req) => {
    if (req.method === "POST") {
      posts++;
      await held.promise;
      return json(200, row("1", "1"));
    }
    const m = new URL(req.url).searchParams.get("month");
    return json(200, page([row(`in-${m}`, "1", "USD", `${m}-01`)]));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let done = 0;

  c.create({ amount: "1", currency: "USD", title: "T", category: "food", spent_on: "2026-10-05", fund: null }, () => done++);
  await flush();
  c.showMonth("2026-09");
  await flush();
  held.resolve();
  await flush();

  expect(done).toBe(1);
  expect(posts).toBe(1);
  expect(content(c).month).toBe("2026-09");
  expect(content(c).items.map((i) => i.id)).toEqual(["in-2026-09"]);
});

test("a second write while one is in flight is ignored, so a double tap records one expense", async () => {
  const held = Promise.withResolvers<void>();
  let posts = 0;
  const { http } = await fakeHttp(async (req) => {
    if (req.method !== "POST") return json(200, page([]));
    posts++;
    await held.promise;
    return json(200, row("1", "14.00"));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  const lunch = { amount: "14.00", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", fund: null } as const;
  let done = 0;

  c.create(lunch, () => done++);
  await flush();
  c.create(lunch, () => done++);
  await flush();
  held.resolve();
  await flush();

  expect(posts).toBe(1);
  expect(done).toBe(1);
  // Released once it lands: the next write goes through.
  c.create(lunch, () => done++);
  await flush();
  expect(posts).toBe(2);
});

test("a failed mutation keeps the list and carries the plugin message", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, page([row("1", "14.00")])) : envelope("expenses_not_found", 404));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let done = false;

  c.update("1", { fund: null, title: "New" }, () => (done = true));
  await flush();

  const state = data(c);
  expect(state.value.items.map((i) => i.id)).toEqual(["1"]);
  expect(state.error).toEqual({ key: "expenses_not_found" });
  expect(done).toBe(false);
});

test("a first load that fails is Error, and refreshIfUnloaded retries it", async () => {
  let fail = true;
  const { http } = await fakeHttp(() => (fail ? envelope("internal_error", 500) : json(200, page([row("1", "1")]))));
  const c = new ExpensesController(createExpensesApi(http), clock);

  c.refresh();
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.refreshIfUnloaded();
  await flush();
  expect(content(c).items.map((i) => i.id)).toEqual(["1"]);
});

test("a month switch that lands after a newer one is dropped", async () => {
  const held = Promise.withResolvers<void>();
  const { http } = await fakeHttp(async (req) => {
    const m = new URL(req.url).searchParams.get("month");
    if (m === "2026-09") await held.promise;
    return json(200, page([row(`in-${m}`, "1", "USD", `${m}-01`)]));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();

  c.showMonth("2026-09");
  await flush();
  c.showMonth("2026-08");
  await flush();
  held.resolve();
  await flush();

  expect(content(c).month).toBe("2026-08");
  expect(content(c).items.map((i) => i.id)).toEqual(["in-2026-08"]);
});

// Not in the Kotlin file: there a superseded load is cancelled, so its failure never runs the month reset. Here
// the fetch runs on, so the reset itself must skip a load a newer one replaced.
test("a superseded month switch that fails does not pull the month back", async () => {
  const sep = Promise.withResolvers<void>();
  const aug = Promise.withResolvers<void>();
  const { http } = await fakeHttp(async (req) => {
    const m = new URL(req.url).searchParams.get("month");
    if (m === "2026-09") {
      await sep.promise;
      return envelope("internal_error", 500);
    }
    if (m === "2026-08") await aug.promise;
    return json(200, page([row(`in-${m}`, "1", "USD", `${m}-01`)]));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();

  c.showMonth("2026-09");
  await flush();
  c.showMonth("2026-08");
  await flush();
  // September fails while August is still out and October still on screen.
  sep.resolve();
  await flush();
  aug.resolve();
  await flush();
  c.previousMonth();
  await flush();

  expect(content(c).month).toBe("2026-07");
  expect(data(c).error).toBeUndefined();
});

// The constructor's month goes out unclamped (plan review ruling): only an answer's current month can clamp it.
test("initialMonth is the first month loaded, and a future one is clamped to the current one the answer names", async () => {
  const { http, seen } = await fakeHttp(() => month([]));
  const past = new ExpensesController(createExpensesApi(http), clock, "2026-08");
  past.refreshIfUnloaded();
  await flush();
  expect(content(past).month).toBe("2026-08");
  expect(canGoNext(content(past))).toBe(true);

  const future = new ExpensesController(createExpensesApi(http), clock, "2027-01");
  future.refreshIfUnloaded();
  await flush();
  expect(content(future).month).toBe("2026-10");
  expect(seen.map((r) => new URL(r.url).searchParams.get("month"))).toEqual(["2026-08", "2027-01", "2026-10"]);
});

test("offline, a save sends nothing, says it needs a connection, and the next save online still goes out", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  const input = { amount: "5", currency: "USD", title: "Tea", category: "food", spent_on: "2026-10-05", fund: null } as const;
  setOnline(false);
  c.create(input);
  await flush();
  expect(log.filter((l) => !l.startsWith("GET"))).toEqual([]);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
  setOnline(true);
  c.create(input);
  await flush();
  expect(log.filter((l) => l.startsWith("POST"))).toHaveLength(1);
});

// Plan review ruling: `expenses:current` while no month was asked for, `expenses:<key>` otherwise.
test("each month is saved under its own key, the current one asked for by none, and a cold open paints its own", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp((req) => {
    const m = new URL(req.url).searchParams.get("month");
    return month([row(m === null ? "now" : "1", "5")]);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.previousMonth();
  await flush();
  expect([...saved.keys()].sort()).toEqual(["expenses:2026-09", "expenses:current"]);
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new ExpensesController(createExpensesApi(silent), clock, "2026-09");
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { month: "2026-09", items: [{ id: "1" }] } });
  const coldCurrent = new ExpensesController(createExpensesApi(silent), clock);
  coldCurrent.refresh();
  await flush();
  expect(coldCurrent.getState()).toMatchObject({ kind: "data", value: { month: "2026-10", items: [{ id: "now" }] } });
});

test("the current month's copy follows every reload of it, so a cold offline open paints a write just made", async () => {
  const saved = memSnapshots();
  let added = false;
  const { http } = await fakeHttp((req) => {
    if (req.method === "POST") {
      added = true;
      return json(200, row("new", "5"));
    }
    return json(200, { ...page(added ? [row("old", "1"), row("new", "5")] : [row("old", "1")]), ...period("2026-10", "2026-10") });
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.create({ amount: "5", currency: "USD", title: "Tea", category: "food", spent_on: "2026-10-05", fund: null });
  await flush();
  c.refresh();
  await flush();
  // The current month, asked for by key after the first answer, is still the current one's copy.
  expect([...saved.keys()]).toEqual(["expenses:current"]);
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new ExpensesController(createExpensesApi(silent), clock);
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { month: "2026-10", items: [{ id: "old" }, { id: "new" }] } });
});

test("a card's month that is the current one also saves the current copy", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => json(200, { ...page([row("1", "5")]), ...period("2026-10", "2026-10") }));
  const c = new ExpensesController(createExpensesApi(http), clock, "2026-10");
  c.refresh();
  await flush();
  expect([...saved.keys()].sort()).toEqual(["expenses:2026-10", "expenses:current"]);
});

// Final review I1: a card's key is a snapshot of the start day then in force; its day says which month holds it now.

/** A month with its own days, for a start day other than the 15th `period` draws. */
const days = (key: string, from: string, to: string, current: string, start: number) =>
  ({ month: key, from_day: from, to_day: to, start_day: start, current_month: current });
const nov16 = () => "2026-11-16";

/** A controller opened by a card on `key` with its day `anchor`, over `months`, as `server` answers them. */
async function cardOver(months: Record<string, ReturnType<typeof page>>, key: string, anchor: string, today = nov16) {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search}`);
    return json(200, months[url.searchParams.get("month") ?? "2026-11"] ?? page([]));
  });
  return { c: new ExpensesController(createExpensesApi(http), today, key, anchor), gets: () => log.filter((l) => l.startsWith("GET")) };
}

test("a card's day before the answer's first day re-asks the month before, and lands there", async () => {
  // An older card (no periodFrom) for 10/11 names 2026-11; under day 15 that is 15/11 - 14/12.
  const { c, gets } = await cardOver({
    "2026-11": { ...page([]), ...period("2026-11", "2026-11") },
    "2026-10": { ...page([row("e1", "5", "USD", "2026-11-10")]), ...period("2026-10", "2026-11") },
  }, "2026-11", "2026-11-10");
  c.refreshIfUnloaded();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?month=2026-11&today=2026-11-16`, `GET ${EXPENSES}?month=2026-10&today=2026-11-16`]);
  // The screen's Edit opens the editor for an id in the loaded items (ExpensesRoute's pendingEdit).
  expect(content(c)).toMatchObject({ month: "2026-10", items: [{ id: "e1" }] });
});

test("a card's day after the answer's last day re-asks the month after, up to the current one", async () => {
  // Minted under day 15 (periodFrom 15/10), read under day 1: 2026-10 is 1/10 - 31/10, and 10/11 is November's.
  const { c, gets } = await cardOver({
    "2026-10": { ...page([]), ...days("2026-10", "2026-10-01", "2026-10-31", "2026-11", 1) },
    "2026-11": { ...page([]), ...days("2026-11", "2026-11-01", "2026-11-30", "2026-11", 1) },
  }, "2026-10", "2026-11-10");
  c.refreshIfUnloaded();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?month=2026-10&today=2026-11-16`, `GET ${EXPENSES}?month=2026-11&today=2026-11-16`]);
  expect(content(c).month).toBe("2026-11");
});

test("a card's day after the current month's last day re-asks nothing", async () => {
  const { c, gets } = await cardOver(
    { "2026-11": { ...page([]), ...days("2026-11", "2026-11-01", "2026-11-30", "2026-11", 1) } }, "2026-11", "2026-12-02",
  );
  c.refreshIfUnloaded();
  await flush();
  expect(gets()).toHaveLength(1);
  expect(content(c).month).toBe("2026-11");
});

test("a card's day inside the answer's days asks once", async () => {
  const { c, gets } = await cardOver({ "2026-10": { ...page([]), ...period("2026-10", "2026-11") } }, "2026-10", "2026-11-10");
  c.refreshIfUnloaded();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?month=2026-10&today=2026-11-16`]);
  expect(content(c).month).toBe("2026-10");
});

test("an older server's answer has no days, so a card's day is not checked and the month is asked once", async () => {
  const { c, gets } = await cardOver({ "2026-11": page([]) }, "2026-11", "2026-10-03");
  c.refreshIfUnloaded();
  await flush();
  expect(gets()).toHaveLength(1);
  expect(content(c).month).toBe("2026-11");
});

test("a card's key past the current month and a day outside the answer still makes two GETs at most", async () => {
  // Day 15 on 20/10: 2026-11 has not begun; its answer is 15/11 - 14/12, and 20/10 is before it.
  const { c, gets } = await cardOver({
    "2026-11": { ...page([]), ...period("2026-11", "2026-10") },
    "2026-10": { ...page([]), ...period("2026-10", "2026-10") },
  }, "2026-11", "2026-10-20", () => "2026-10-20");
  c.refreshIfUnloaded();
  await flush();
  expect(gets()).toHaveLength(2);
  expect(content(c).month).toBe("2026-10");
});

test("once a card's month landed, its day is not carried into the next step", async () => {
  const { c, gets } = await cardOver({
    "2026-11": { ...page([]), ...period("2026-11", "2026-11") },
    "2026-10": { ...page([]), ...period("2026-10", "2026-11") },
  }, "2026-11", "2026-11-10");
  c.refreshIfUnloaded();
  await flush();
  c.nextMonth();
  await flush();
  expect(gets()).toHaveLength(3);
  expect(content(c).month).toBe("2026-11");
});

test("a card's month that its day moved is saved under the key that landed, not the card's", async () => {
  const saved = memSnapshots();
  const { c } = await cardOver({
    "2026-11": { ...page([]), ...period("2026-11", "2026-11") },
    "2026-10": { ...page([row("e1", "5", "USD", "2026-11-10")]), ...period("2026-10", "2026-11") },
  }, "2026-11", "2026-11-10");
  c.refreshIfUnloaded();
  await flush();
  expect([...saved.keys()]).toEqual(["expenses:2026-10"]);
  expect(saved.get("expenses:2026-10")).toMatchObject({ value: { month: "2026-10", items: [{ id: "e1" }] } });
});

test("a card's month that its day moved onto the current one is saved as the current copy", async () => {
  const saved = memSnapshots();
  const { c } = await cardOver({
    "2026-10": { ...page([]), ...days("2026-10", "2026-10-01", "2026-10-31", "2026-11", 1) },
    "2026-11": { ...page([]), ...days("2026-11", "2026-11-01", "2026-11-30", "2026-11", 1) },
  }, "2026-10", "2026-11-10");
  c.refreshIfUnloaded();
  await flush();
  expect([...saved.keys()]).toEqual(["expenses:current"]);
});

test("the month read sends the device's day and carries the budgets", async () => {
  const { c, gets } = await server({ "2026-10": page([], [], [], [budget("VND", { active: true, spent: "500000" })]) });
  c.refresh();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?today=2026-10-05`]);
  expect(content(c).budgets.map((b) => b.currency)).toEqual(["VND"]);
  expect(content(c).selectedCurrency).toBe("VND");
  expect(selectedBudget(content(c))?.total_limit).toBe("3000000");
});

const CHANGE = {
  start_day: 15, previous_start_day: 1, current_month: "2026-09", from_day: "2026-09-15", to_day: "2026-10-14",
  budgets_from: [{ currency: "VND", from_day: "2026-10-15" }],
};

test("the start day is read, and a new one PUT with the device's day", async () => {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    return json(200, req.method === "GET" ? { start_day: 1 } : CHANGE);
  });
  const api = createExpensesApi(http);
  const read = await api.settings();
  const change = await api.putSettings(15, "2026-10-05");
  expect(read.start_day).toBe(1);
  expect(log).toEqual([
    "GET /v1/apps/expenses/settings",
    `PUT /v1/apps/expenses/settings?today=2026-10-05 {"start_day":15}`,
  ]);
  expect(change.current_month).toBe("2026-09");
  expect(change.budgets_from[0].from_day).toBe("2026-10-15");
});

test("setStartDay PUTs the day, hands back the change, and reloads the current month the server names", async () => {
  const { c, log, fake } = await server({ "2026-09": { ...page([]), ...period("2026-09", "2026-09") } }, { ...CHANGE, budgets_from: [] });
  c.refresh();
  await flush();
  let got: number | null = null;
  c.setStartDay(15, (change) => (got = change.previous_start_day));
  // October 5th with the month now starting on the 15th: the server's current month is September's.
  fake.current = "2026-09";
  await flush();
  // No month on the reload: 2026-10 names other days now, and the server picks the current one.
  expect(log).toEqual([
    `GET ${EXPENSES}?today=2026-10-05`,
    `PUT /v1/apps/expenses/settings?today=2026-10-05 {"start_day":15}`,
    `GET ${EXPENSES}?today=2026-10-05`,
  ]);
  expect(got).toBe(1);
  expect(content(c)).toMatchObject({ month: "2026-09", startDay: 15 });
});

test("a failed start-day PUT never calls onDone and carries the error", async () => {
  const { http } = await fakeHttp((req) => (req.method === "GET" ? json(200, page([])) : envelope("expenses_bad_day", 422)));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let done = false;
  let settled = 0;
  c.setStartDay(15, () => (done = true), () => settled++);
  await flush();
  expect(done).toBe(false);
  // The sheet hears the Save is over, so its Save comes back.
  expect(settled).toBe(1);
  expect(data(c).error).toEqual({ key: "expenses_bad_day" });
});

test("offline, a start day sends nothing, says it needs a connection, and settles at once", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  setOnline(false);
  let settled = 0;
  c.setStartDay(15, undefined, () => settled++);
  await flush();
  setOnline(true);
  expect(log.filter((l) => !l.startsWith("GET"))).toEqual([]);
  expect(settled).toBe(1);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
});

// The web has no startDaySaving flow: the sheet's busy Save is the window between setStartDay and onSettled.
test("startDaySaving covers the wait for an in-flight write and the PUT, and ends with the answer", async () => {
  const held = Promise.withResolvers<void>();
  const putHeld = Promise.withResolvers<void>();
  const { http } = await fakeHttp(async (req) => {
    if (req.method === "POST") {
      await held.promise;
      return json(200, row("1", "14.00"));
    }
    if (req.method === "PUT") {
      await putHeld.promise;
      return json(200, { ...CHANGE, current_month: "2026-10", budgets_from: [] });
    }
    return json(200, page([]));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let settled = 0;
  let done = 0;
  c.create({ amount: "14.00", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", fund: null });
  await flush();
  c.setStartDay(15, () => done++, () => settled++);
  await flush();
  // Waiting behind the expense already counts as saving: a second tap is the same Save, and nothing has settled.
  c.setStartDay(20, () => done++, () => settled++);
  expect(settled).toBe(0);
  held.resolve();
  await flush();
  // The PUT is out: still saving.
  expect(settled).toBe(0);
  putHeld.resolve();
  await flush();
  expect(done).toBe(1);
  expect(settled).toBe(1);
});

test("startDaySaving ends when the PUT fails", async () => {
  const { http } = await fakeHttp((req) => (req.method === "PUT" ? envelope("expenses_bad_day", 422) : json(200, page([]))));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let settled = 0;
  c.setStartDay(15, undefined, () => settled++);
  await flush();
  expect(settled).toBe(1);
  // Over, so a new Save is taken again.
  c.setStartDay(15, undefined, () => settled++);
  await flush();
  expect(settled).toBe(2);
});

test("a landed start day settles after onDone, once", async () => {
  const { c } = await server({}, { ...CHANGE, budgets_from: [] });
  c.refresh();
  await flush();
  const heard: string[] = [];
  c.setStartDay(15, () => heard.push("done"), () => heard.push("settled"));
  await flush();
  expect(heard).toEqual(["done", "settled"]);
});

test("a start day saved while another write is in flight waits for it, and a double tap PUTs once", async () => {
  const held = Promise.withResolvers<void>();
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(req.method);
    if (req.method === "POST") {
      await held.promise;
      return json(200, row("1", "14.00"));
    }
    return json(200, req.method === "PUT" ? { ...CHANGE, current_month: "2026-10", budgets_from: [] } : page([]));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let done = 0;
  c.create({ amount: "14.00", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", fund: null });
  await flush();
  c.setStartDay(15, () => done++);
  c.setStartDay(15, () => done++);
  await flush();
  // Not dropped: it waits behind the expense.
  expect(log).toEqual(["GET", "POST"]);
  held.resolve();
  await flush();
  expect(log.filter((m) => m === "PUT")).toHaveLength(1);
  expect(log.indexOf("PUT")).toBeGreaterThan(log.indexOf("POST"));
  expect(done).toBe(1);
  // Other writes still go one at a time behind it, and after it the next one goes out.
  c.create({ amount: "1", currency: "USD", title: "Tea", category: "food", spent_on: "2026-10-05", fund: null });
  await flush();
  expect(log.filter((m) => m === "POST")).toHaveLength(2);
});

test("saving a budget PUTs every limit for the viewed month, then the month reloads", async () => {
  const { c, log, gets } = await server({}, budget("VND", { active: true }));
  c.refresh();
  await flush();
  c.previousMonth();
  await flush();
  const getsBefore = gets().length;
  let saved = false;

  c.saveBudget("VND", { food: "3000000", other: "0" }, content(c).month, () => (saved = true));
  await flush();

  expect(log.filter((l) => l.startsWith("PUT"))).toEqual([
    `PUT /v1/apps/expenses/budgets/VND?month=2026-09 {"limits":{"food":"3000000","other":"0"}}`,
  ]);
  expect(saved).toBe(true);
  expect(gets()).toHaveLength(getsBefore + 1);
  expect(log.at(-1)).toBe(`GET ${EXPENSES}?month=2026-09&today=2026-10-05`);
});

test("turning a budget off hands back what DELETE returned, and saving that puts it back", async () => {
  const removedBody = { limits: { food: "3000000" } };
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, page([]));
    return json(200, req.method === "DELETE" ? removedBody : budget("VND", { active: true }));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();

  let removed: BudgetIn | null = null;
  const month = content(c).month;
  c.turnOffBudget("VND", month, (b) => (removed = b));
  await flush();
  expect(removed).toEqual(removedBody);
  c.saveBudget("VND", removed!.limits, month);
  await flush();

  expect(log.filter((l) => l.startsWith("DELETE") || l.startsWith("PUT"))).toEqual([
    "DELETE /v1/apps/expenses/budgets/VND?month=2026-10",
    `PUT /v1/apps/expenses/budgets/VND?month=2026-10 ${JSON.stringify(removedBody)}`,
  ]);
});

test("undo saves to the month the budget was turned off in", async () => {
  const removedBody = { limits: { food: "3000000" } };
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, page([]));
    return json(200, req.method === "DELETE" ? removedBody : budget("VND", { active: true }));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();

  let removed: BudgetIn | null = null;
  // One month for both: the one the user turned the budget off in.
  const turnedOffIn = content(c).month;
  c.turnOffBudget("VND", turnedOffIn, (b) => (removed = b));
  await flush();
  // The user steps back a month before tapping Undo; September's own budget must not change.
  c.previousMonth();
  await flush();
  expect(content(c).month).toBe("2026-09");
  c.saveBudget("VND", removed!.limits, turnedOffIn);
  await flush();

  expect(log.filter((l) => l.startsWith("DELETE") || l.startsWith("PUT"))).toEqual([
    "DELETE /v1/apps/expenses/budgets/VND?month=2026-10",
    `PUT /v1/apps/expenses/budgets/VND?month=2026-10 ${JSON.stringify(removedBody)}`,
  ]);
});

test("currencies come from the budgets, so a currency spent only last month still has a chip", async () => {
  const { c } = await server({
    "2026-10": page([row("1", "5")], [total("USD", "5")], [], [budget("USD", { spent: "5" }), budget("VND", { spent: "70000" })]),
  });
  c.refresh();
  await flush();
  expect(currencies(content(c))).toEqual(["USD", "VND"]);
  expect(content(c).selectedCurrency).toBe("USD");
});

test("the month carries the user's funds, none from an older server", async () => {
  const funds: FundOption[] = [{ id: "g1", name: "Tết", emoji: "🧧", currency: "VND" }];
  const withFunds = await fakeHttp(() => json(200, { ...page([]), funds }));
  const c = new ExpensesController(createExpensesApi(withFunds.http), clock);
  c.refresh();
  await flush();
  expect(content(c).funds).toEqual(funds);
  // A server from before plan 2 sends no `funds`.
  const older = await fakeHttp(() => json(200, page([])));
  const o = new ExpensesController(createExpensesApi(older.http), clock);
  o.refresh();
  await flush();
  expect(content(o).funds).toEqual([]);
});

test("a return to Spending reloads quietly, and nothing before the first load", async () => {
  let held: () => void = () => {};
  const gate = new Promise<void>((resolve) => { held = resolve; });
  let gets = 0;
  const { http } = await fakeHttp(async () => {
    gets++;
    // Only the reload open() starts is held, so it is genuinely in flight when the second open() comes.
    if (gets === 2) await gate;
    return json(200, page([]));
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  // Before the first load, which the screen starts, open() asks for nothing.
  c.open();
  await flush();
  expect(gets).toBe(0);
  c.refresh();
  await flush();
  c.open();
  await flush();
  // Quiet: the month stands, without the refresh indicator, while the reload is held in flight.
  expect(data(c).refreshing ?? false).toBe(false);
  expect(gets).toBe(2);
  // A second open while that load runs is dropped: it would otherwise abort it and ask again.
  c.open();
  await flush();
  expect(gets).toBe(2);
  held();
  await flush();
  expect(gets).toBe(2);
});

test("an edit always sends fund, null included", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  const lunch: ExpenseDraft = { amount: "14", currency: "USD", title: "Lunch", category: "food", day: "2026-10-05" };
  c.update("e1", draftToUpdate(lunch));
  await flush();
  c.update("e1", draftToUpdate({ ...lunch, fund: "g1" }));
  await flush();
  // An omitted fund is kept by the server (spec §1.2): only a sent null clears it.
  const patches = log.filter((l) => l.startsWith("PATCH"));
  expect(patches[0]).toContain(`"fund":null`);
  expect(patches[1]).toContain(`"fund":"g1"`);
});

test("a restore sends the deleted row's fund back", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  c.restore({ ...row("e9", "1500000", "VND"), fund: "g1", fund_name: "Tết" });
  await flush();
  const restore = log.find((l) => l.startsWith(`POST ${EXPENSES}/e9/restore`));
  expect(restore).toContain(`"fund":"g1"`);
  expect(restore).not.toContain("fund_name");
});

test("a fund that cannot pay for the expense carries its own message", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, page([row("1", "14.00")])) : envelope("expenses_bad_fund", 422));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.update("1", { fund: "g1" });
  await flush();
  expect(data(c).error).toEqual({ key: "expenses_bad_fund" });
});

const incomeJson = (id: string, amount: string): IncomeOut =>
  ({ id, amount, currency: "VND", title: "Salary", received_on: "2026-10-05" });
const INCOME_IN = { amount: "20000000", currency: "VND", title: "Salary", received_on: "2026-10-05" };
/** An income-only VND month as this server answers it. */
const incomeMonth = () => ({
  ...page([], [], [], [budget("VND")]),
  incomes: [incomeJson("i1", "20000000")],
  figures: [{ currency: "VND", income: "20000000", spent: "0", into_funds: "0", left: "20000000", fund_spent: "0" }],
});
const bodyOf = (line: string) => JSON.parse(line.slice(line.indexOf("{")));

test("the month carries incomes and figures, none from an older server", async () => {
  const { c } = await server({ "2026-10": incomeMonth() });
  c.refresh();
  await flush();
  expect(content(c).incomes.map((i) => i.id)).toEqual(["i1"]);
  expect(content(c).figures?.[0].left).toBe("20000000");
  // A server from before Phase 4 sends neither: no incomes, and figures stay null (no month card).
  const older = await server({ "2026-10": page([], [], [], [budget("VND")]) });
  older.c.refresh();
  await flush();
  expect(content(older.c).incomes).toEqual([]);
  expect(content(older.c).figures).toBeNull();
});

test("an income-only month selects its currency", async () => {
  const { c } = await server({ "2026-10": incomeMonth() });
  c.refresh();
  await flush();
  expect(content(c).selectedCurrency).toBe("VND");
  expect(currencies(content(c))).toEqual(["VND"]);
});

test("an income-only month selects its income's currency over a fund's", async () => {
  const { c } = await server({ "2026-10": { ...incomeMonth(), budgets: [budget("USD"), budget("VND")] } });
  c.refresh();
  await flush();
  expect(content(c).selectedCurrency).toBe("VND");
});

test("creating an income POSTs it, then the month reloads", async () => {
  const { c, log, gets } = await server({}, incomeJson("i1", "20000000"));
  c.refresh();
  await flush();
  let done = false;
  c.createIncome(INCOME_IN, () => (done = true));
  await flush();
  expect(done).toBe(true);
  expect(bodyOf(log.find((l) => l.startsWith("POST /v1/apps/expenses/incomes "))!)).toEqual(INCOME_IN);
  expect(gets()).toHaveLength(2);
});

test("saving an income PUTs the whole income, then the month reloads", async () => {
  const { c, log, gets } = await server({}, incomeJson("i1", "20000000"));
  c.refresh();
  await flush();
  c.saveIncome("i1", INCOME_IN);
  await flush();
  expect(bodyOf(log.find((l) => l.startsWith("PUT /v1/apps/expenses/incomes/i1 "))!)).toEqual(INCOME_IN);
  expect(gets()).toHaveLength(2);
});

test("deleting an income hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, log, gets } = await server({}, incomeJson("i1", "20000000"));
  c.refresh();
  await flush();
  let got: IncomeOut | null = null;
  c.deleteIncome("i1", (row) => (got = row));
  await flush();
  expect(got!.id).toBe("i1");
  c.restoreIncome(got!);
  await flush();
  expect(log.some((l) => l.startsWith("DELETE /v1/apps/expenses/incomes/i1"))).toBe(true);
  expect(bodyOf(log.find((l) => l.startsWith("POST /v1/apps/expenses/incomes/i1/restore"))!)).toEqual(INCOME_IN);
  expect(gets()).toHaveLength(3);
});
