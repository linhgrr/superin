import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, memSnapshots, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import type { ScreenState } from "@/platform/screenState";
import {
  createExpensesApi, type BudgetIn, type CategoryDeleted, type CategoryOut, type CurrencyBudget, type CurrencyTotal,
  type Expense, type FundOption, type IncomeOut,
} from "./expensesApi";
import {
  canGoNext, currencies, ExpensesController, selectedBudget, selectedTotal, type ExpensesContent,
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

test("first load reads the current month from the injected clock", async () => {
  const { http, seen } = await fakeHttp(() => month([]));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  expect(seen).toHaveLength(1);
  expect(new URL(seen[0].url).searchParams.get("month")).toBe("2026-10");
  expect(data(c).value.month).toBe("2026-10");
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

/**
 * Answers GET ?month=YYYY-MM from `months` (an unknown month is empty), every write with `write`, and logs every
 * request as "METHOD path?query body".
 */
async function server(months: Record<string, ReturnType<typeof page>> = {}, write: unknown = row("x", "1")) {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    return json(200, req.method === "GET" ? (months[url.searchParams.get("month") ?? ""] ?? page([])) : write);
  });
  const gets = () => log.filter((l) => l.startsWith("GET"));
  return { c: new ExpensesController(createExpensesApi(http), clock), log, gets };
}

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
    return m === "2026-10" ? json(200, page([row("1", "1")])) : envelope("internal_error", 500);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();

  c.previousMonth();
  await flush();
  expect(content(c).month).toBe("2026-10");
  c.previousMonth();
  await flush();

  expect(gets).toEqual(["2026-10", "2026-09", "2026-09"]);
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

test("initialMonth is the first month loaded, and a future one is clamped to the current one", async () => {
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
  expect(seen.map((r) => new URL(r.url).searchParams.get("month"))).toEqual(["2026-08", "2026-10"]);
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

test("each month is saved under its own key, and a cold open on that month paints it", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => month([row("1", "5")]));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.previousMonth();
  await flush();
  expect([...saved.keys()].sort()).toEqual(["expenses:2026-09", "expenses:2026-10"]);
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new ExpensesController(createExpensesApi(silent), clock, "2026-09");
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { month: "2026-09", items: [{ id: "1" }] } });
});

test("the month read sends the device's day and carries the budgets", async () => {
  const { c, gets } = await server({ "2026-10": page([], [], [], [budget("VND", { active: true, spent: "500000" })]) });
  c.refresh();
  await flush();
  expect(gets()).toEqual([`GET ${EXPENSES}?month=2026-10&today=2026-10-05`]);
  expect(content(c).budgets.map((b) => b.currency)).toEqual(["VND"]);
  expect(content(c).selectedCurrency).toBe("VND");
  expect(selectedBudget(content(c))?.total_limit).toBe("3000000");
});

test("saving a budget PUTs every limit for the viewed month, then the month reloads", async () => {
  const { c, log, gets } = await server({}, budget("VND", { active: true }));
  c.refresh();
  await flush();
  c.previousMonth();
  await flush();
  const getsBefore = gets().length;
  let saved = false;

  c.saveBudget("VND", { food: "3000000", other: "0" }, undefined, () => (saved = true));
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
