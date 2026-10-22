// AssetsViewModelTest.kt
import { expect, test } from "vitest";
import { addMonths } from "@/platform/dates";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { AssetsController } from "./AssetsController";
import { createExpensesApi, type AccountDeleted, type AccountOut, type AssetsOut, type LoanDeleted, type LoanOut } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";

const VCB_ID = "a".repeat(24);
const ASSETS = "/v1/apps/expenses/assets";
const ACCOUNTS = "/v1/apps/expenses/accounts";
const NAM_ID = "b".repeat(24);
const LOANS = "/v1/apps/expenses/loans";
// A loan as the server answers it: 500,000 lent to Nam, 200,000 repaid.
const LOAN: LoanOut = {
  id: NAM_ID, person: "Nam", direction: "lent", amount: "500000", currency: "VND", date: "2026-10-01", due: "2026-10-08",
  note: null, repayments: [{ amount: "200000", date: "2026-10-03" }], remaining: "300000", settled: false,
};
// What DELETE /loans/{id} answers.
const LOAN_DELETED: LoanDeleted = { id: NAM_ID, loan: LOAN, created_at: "2026-10-01T08:00:00Z" };
const clock = () => "2026-10-05";

const account = (currency: string): AccountOut => ({
  id: VCB_ID, name: "VCB", emoji: null, kind: "asset", type: "bank", currency, balance: "12000", balance_date: "2026-10-01",
});
// The twelve month-ends, 2025-11 to 2026-10; only October has a point.
const MONTHS = Array.from({ length: 12 }, (_, i) => ({ month: addMonths("2025-11", i), net: i === 11 ? "12000" : null }));
// The same loan once its last 300,000 was repaid.
const LOAN_SETTLED: LoanOut = { ...LOAN, remaining: "0", settled: true };
/** One currency's view, in the currency asked for (USD when none is), holding `loans`. */
const assets = (currency: string, loans: LoanOut[] = []): AssetsOut => ({
  currencies: ["USD", "VND"], currency, net: "12000", assets_total: "12000", debts_total: "0", change_vs_last_month: null,
  months: MONTHS, accounts: [account(currency)], loans, people: [],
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
async function server(write: unknown = account("USD"), held: LoanOut[] = [LOAN]) {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, assets(url.searchParams.get("currency") ?? "USD", held));
    // Restore, like every other write, answers the row.
    const loans = url.pathname.startsWith(LOANS);
    if (req.method === "DELETE") return json(200, loans ? LOAN_DELETED : DELETED);
    return json(200, loans ? LOAN : write);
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

test("creating a loan posts it whole, then shows its currency", async () => {
  const { c, log } = await server();
  c.open("USD");
  await flush();
  let created = false;
  c.createLoan(
    { person: "Nam", direction: "lent", amount: "500000", currency: "VND", date: "2026-10-05", due: null, note: null, repayments: [] },
    () => (created = true),
  );
  await flush();
  expect(log).toEqual([
    `GET ${ASSETS}?currency=USD&today=2026-10-05`,
    `POST ${LOANS} {"person":"Nam","direction":"lent","amount":"500000","currency":"VND","date":"2026-10-05","due":null,"note":null,"repayments":[]}`,
    `GET ${ASSETS}?currency=VND&today=2026-10-05`,
  ]);
  expect(created).toBe(true);
  expect(data(c).value.currency).toBe("VND");
});

test("saving a loan puts it whole, repayments included, and the view follows its currency", async () => {
  const { c, writes } = await server();
  c.open("USD");
  await flush();
  c.saveLoan(NAM_ID, {
    person: "Nam", direction: "lent", amount: "500000", currency: "VND", date: "2026-10-01", due: "2026-10-08", note: "rent",
    repayments: [{ amount: "200000", date: "2026-10-03" }],
  });
  await flush();
  expect(writes()).toEqual([
    `PUT ${LOANS}/${NAM_ID} {"person":"Nam","direction":"lent","amount":"500000","currency":"VND","date":"2026-10-01","due":"2026-10-08","note":"rent","repayments":[{"amount":"200000","date":"2026-10-03"}]}`,
  ]);
  expect(data(c).value.currency).toBe("VND");
});

test("repaying posts the amount and the day, then reloads", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  let done = false;
  c.repayLoan(NAM_ID, { amount: "300000", date: "2026-10-05" }, () => (done = true));
  await flush();
  expect(writes()).toEqual([`POST ${LOANS}/${NAM_ID}/repay {"amount":"300000","date":"2026-10-05"}`]);
  expect(done).toBe(true);
  expect(gets()).toHaveLength(2);
});

test("a second Repaid tap while the write or its reload is pending sends nothing", async () => {
  const writes: string[] = [];
  let gets = 0;
  // The reload after the write is held open, as a slow network would.
  let release!: () => void;
  const reloadGate = new Promise<void>((resolve) => (release = resolve));
  const { http } = await fakeHttp(async (req) => {
    if (req.method === "GET") {
      if (++gets > 1) await reloadGate;
      return json(200, assets("USD", [LOAN]));
    }
    writes.push(new URL(req.url).pathname);
    return json(200, LOAN);
  });
  const c = new AssetsController(createExpensesApi(http), clock);
  c.open("USD");
  await flush();
  const repay = { amount: "300000", date: "2026-10-05" };

  c.repayLoan(NAM_ID, repay);
  c.repayLoan(NAM_ID, repay);
  // The write has gone and the reload is in flight: the row still shows Repaid.
  await flush();
  c.repayLoan(NAM_ID, repay);
  release();
  await flush();

  expect(writes).toHaveLength(1);
});

test("a Repaid for a loan that is already settled sends nothing", async () => {
  const { c, gets, writes } = await server(undefined, [LOAN_SETTLED]);
  c.open("USD");
  await flush();
  let done = false;
  // A row still leaving the list holds the Repaid of its old remainder; the view has moved on.
  c.repayLoan(NAM_ID, { amount: "300000", date: "2026-10-05" }, () => (done = true));
  // A loan the view never held is no better.
  c.repayLoan("c".repeat(24), { amount: "300000", date: "2026-10-05" });
  // Nor is a remainder that is no longer the loan's.
  c.repayLoan(NAM_ID, { amount: "100000", date: "2026-10-05" });
  await flush();
  expect(writes()).toEqual([]);
  expect(done).toBe(false);
  expect(gets()).toHaveLength(1);
});

test("a Repaid compares the remainder as a number", async () => {
  const { c, writes } = await server();
  c.open("USD");
  await flush();
  c.repayLoan(NAM_ID, { amount: "300000.00", date: "2026-10-05" });
  await flush();
  expect(writes()).toHaveLength(1);
});

test("a repayment over what remains carries the plugin message and runs no callback", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, assets("USD", [LOAN])) : envelope("expenses_repay_over", 422));
  const c = new AssetsController(createExpensesApi(http), clock);
  c.open("USD");
  await flush();
  let done = false;
  // The view's remainder, which the server (the loan changed elsewhere) still refuses.
  c.repayLoan(NAM_ID, { amount: "300000", date: "2026-10-05" }, () => (done = true));
  await flush();
  expect(data(c).error).toEqual({ key: "expenses_repay_over" });
  expect(done).toBe(false);
});

test("deleting a loan hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  let got: LoanDeleted | null = null;
  c.deleteLoan(NAM_ID, (d) => (got = d));
  await flush();
  expect(got!.loan.repayments.map((r) => r.date)).toEqual(["2026-10-03"]);

  c.restoreLoan(got!);
  await flush();
  expect(writes()).toEqual([`DELETE ${LOANS}/${NAM_ID}`, `POST ${LOANS}/${NAM_ID}/restore ${JSON.stringify(LOAN_DELETED)}`]);
  expect(gets()).toHaveLength(3);
});

test("the three loan errors each carry their own message", () => {
  expect(EXPENSES_MESSAGES.expenses_repay_over).toEqual({ key: "expenses_repay_over" });
  expect(EXPENSES_MESSAGES.expenses_repay_before_loan).toEqual({ key: "expenses_repay_before_loan" });
  expect(EXPENSES_MESSAGES.expenses_repayments_full).toEqual({ key: "expenses_repayments_full" });
});
