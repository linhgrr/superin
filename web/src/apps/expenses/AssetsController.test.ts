// AssetsViewModelTest.kt
import { expect, test } from "vitest";
import { addMonths } from "@/platform/dates";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { AssetsController } from "./AssetsController";
import { createExpensesApi, type AccountDeleted, type AccountOut, type AssetsOut } from "./expensesApi";

const VCB_ID = "a".repeat(24);
const ASSETS = "/v1/apps/expenses/assets";
const ACCOUNTS = "/v1/apps/expenses/accounts";
const clock = () => "2026-10-05";

const account = (currency: string): AccountOut => ({
  id: VCB_ID, name: "VCB", emoji: null, kind: "asset", type: "bank", currency, balance: "12000", balance_date: "2026-10-01",
});
// The twelve month-ends, 2025-11 to 2026-10; only October has a point.
const MONTHS = Array.from({ length: 12 }, (_, i) => ({ month: addMonths("2025-11", i), net: i === 11 ? "12000" : null }));
/** One currency's view, in the currency asked for (USD when none is). */
const assets = (currency: string): AssetsOut => ({
  currencies: ["USD", "VND"], currency, net: "12000", assets_total: "12000", debts_total: "0", change_vs_last_month: null,
  months: MONTHS, accounts: [account(currency)],
});
// What DELETE answers: the account and its whole history, oldest first.
const DELETED: AccountDeleted = {
  id: VCB_ID, account: account("USD"), created_at: "2026-09-01T08:00:00Z",
  snapshots: [{ date: "2026-09-01", balance: "10000" }, { date: "2026-10-01", balance: "12000" }],
};

const data = (c: AssetsController): Extract<ScreenState<AssetsOut>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};

/** Answers every GET in the currency it asks for, DELETE with DELETED and every other write with `write`; logs each
 *  request as "METHOD path?query body". */
async function server(write: unknown = account("USD")) {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, assets(url.searchParams.get("currency") ?? "USD"));
    // Restore, like every other write, answers the account.
    return json(200, req.method === "DELETE" ? DELETED : write);
  });
  return {
    c: new AssetsController(createExpensesApi(http), clock),
    log,
    gets: () => log.filter((l) => l.startsWith("GET")),
    writes: () => log.filter((l) => !l.startsWith("GET")),
  };
}

test("the first open asks for the Spending view's currency and sends the device's day", async () => {
  const { c, log } = await server();
  c.open("VND");
  await flush();
  c.open("USD");
  await flush();
  expect(log).toEqual([`GET ${ASSETS}?currency=VND&today=2026-10-05`]);
  expect(data(c).value.currency).toBe("VND");
  expect(data(c).value.months).toHaveLength(12);
});

test("a chosen currency is asked for on every reload", async () => {
  const { c, log } = await server();
  c.open(null);
  await flush();
  c.selectCurrency("VND");
  await flush();
  c.refresh();
  await flush();
  expect(log).toEqual([
    `GET ${ASSETS}?today=2026-10-05`,
    `GET ${ASSETS}?currency=VND&today=2026-10-05`,
    `GET ${ASSETS}?currency=VND&today=2026-10-05`,
  ]);
  expect(data(c).value.currency).toBe("VND");
});

test("creating an account posts it, then shows its currency", async () => {
  const { c, log } = await server(account("EUR"));
  c.open("USD");
  await flush();
  let created = false;
  c.createAccount(
    { name: "Cash", emoji: null, kind: "asset", type: "cash", currency: "EUR", balance: "20", as_of: "2026-10-05" },
    () => (created = true),
  );
  await flush();
  expect(log).toEqual([
    `GET ${ASSETS}?currency=USD&today=2026-10-05`,
    `POST ${ACCOUNTS} {"name":"Cash","emoji":null,"kind":"asset","type":"cash","currency":"EUR","balance":"20","as_of":"2026-10-05"}`,
    `GET ${ASSETS}?currency=EUR&today=2026-10-05`,
  ]);
  expect(created).toBe(true);
  expect(data(c).value.currency).toBe("EUR");
});

test("saving sends only what changed, be it the details, the balance, or both", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  const edit = { name: "VCB Gold", emoji: null, kind: "asset", type: "bank" };
  const balance = { balance: "13000", as_of: "2026-10-05" };
  const details = `PUT ${ACCOUNTS}/${VCB_ID} {"name":"VCB Gold","emoji":null,"kind":"asset","type":"bank"}`;
  const newBalance = `PUT ${ACCOUNTS}/${VCB_ID}/balance {"balance":"13000","as_of":"2026-10-05"}`;

  c.saveAccount(VCB_ID, edit, null);
  await flush();
  expect(writes()).toEqual([details]);

  c.saveAccount(VCB_ID, null, balance);
  await flush();
  expect(writes()).toEqual([details, newBalance]);

  c.saveAccount(VCB_ID, edit, balance);
  await flush();
  expect(writes()).toEqual([details, newBalance, details, newBalance]);
  // The first load, then one reload per save.
  expect(gets()).toHaveLength(4);
});

test("a save with nothing changed sends nothing and still succeeds", async () => {
  const { c, log } = await server();
  c.open("USD");
  await flush();
  let done = false;
  c.saveAccount(VCB_ID, null, null, { onSuccess: () => (done = true) });
  await flush();
  expect(done).toBe(true);
  expect(log).toEqual([`GET ${ASSETS}?currency=USD&today=2026-10-05`]);
});

test("deleting hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  let got: AccountDeleted | null = null;
  c.deleteAccount(VCB_ID, (d) => (got = d));
  await flush();
  expect(got!.snapshots.map((s) => s.date)).toEqual(["2026-09-01", "2026-10-01"]);

  c.restoreAccount(got!);
  await flush();
  expect(writes()).toEqual([`DELETE ${ACCOUNTS}/${VCB_ID}`, `POST ${ACCOUNTS}/${VCB_ID}/restore ${JSON.stringify(DELETED)}`]);
  expect(gets()).toHaveLength(3);
});

test("a failed save keeps the view and carries the plugin message, and runs no callback", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, assets("USD")) : envelope("expenses_future_date", 422));
  const c = new AssetsController(createExpensesApi(http), clock);
  c.open("USD");
  await flush();
  let done = false;

  c.saveAccount(VCB_ID, null, { balance: "1", as_of: "2026-10-09" }, { onSuccess: () => (done = true) });
  await flush();

  const state = data(c);
  expect(state.value.accounts.map((a) => a.id)).toEqual([VCB_ID]);
  expect(state.error).toEqual({ key: "expenses_future_date" });
  expect(done).toBe(false);
});

test("a save whose balance fails after its details went through reports them and reloads the row", async () => {
  const writes: string[] = [];
  let gets = 0;
  const { http } = await fakeHttp((req) => {
    if (req.method === "GET") {
      gets++;
      // Once the details PUT went through, the server holds the new name.
      const page = assets("USD");
      return json(200, writes.includes("details") ? { ...page, accounts: [{ ...account("USD"), name: "VCB Gold" }] } : page);
    }
    if (new URL(req.url).pathname.endsWith("/balance")) {
      writes.push("balance");
      return envelope("expenses_future_date", 422);
    }
    writes.push("details");
    return json(200, account("USD"));
  });
  const c = new AssetsController(createExpensesApi(http), clock);
  c.open("USD");
  await flush();
  const events: string[] = [];

  c.saveAccount(VCB_ID, { name: "VCB Gold", emoji: null, kind: "asset", type: "bank" }, { balance: "1", as_of: "2026-10-09" }, {
    onDetailsSaved: () => events.push("details saved"),
    onSuccess: () => events.push("done"),
  });
  await flush();

  expect(writes).toEqual(["details", "balance"]);
  expect(events).toEqual(["details saved"]);
  // The row shows the stored details, and the failure stands for the sheet to show.
  expect(gets).toBe(2);
  expect(data(c).value.accounts.map((a) => a.name)).toEqual(["VCB Gold"]);
  expect(data(c).error).toEqual({ key: "expenses_future_date" });
});

test("a first load that fails is Error, and open retries it", async () => {
  let fail = true;
  const { http } = await fakeHttp(() => (fail ? envelope("internal_error", 500) : json(200, assets("USD"))));
  const c = new AssetsController(createExpensesApi(http), clock);

  c.open(null);
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.open(null);
  await flush();
  expect(data(c).value.currency).toBe("USD");
});
