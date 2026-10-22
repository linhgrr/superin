// FundsViewModelTest.kt
import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { FundsController } from "./FundsController";
import { createExpensesApi, type GoalDeleted, type GoalIn, type GoalOut, type GoalsOut } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";

const TET_ID = "c".repeat(24);
const GOALS = "/v1/apps/expenses/goals";
// A fund as the server answers it: 1,000,000 of 10,000,000 put in for Tết, due 6 February.
const GOAL: GoalOut = {
  id: TET_ID, name: "Tết", emoji: "🧧", currency: "VND", target: "10000000", due: "2027-02-06", account_id: null,
  account_name: null, contributions: [{ amount: "1000000", date: "2026-10-03", note: null }], progress: "1000000",
  ratio: "0.1000", reached: false, pace: { per_month: "1800000", months_left: 5 }, overdue_months: null, spent: "0",
};
// What GET /goals answers.
const PAGE: GoalsOut = { goals: [GOAL], accounts: [] };
// What DELETE /goals/{id} answers.
const GOAL_DELETED: GoalDeleted = { id: TET_ID, goal: GOAL, created_at: "2026-10-01T08:00:00Z" };
// The fund as the sheet saves it: two contributions, the second a withdrawal.
const TET_IN: GoalIn = {
  name: "Tết", emoji: "🧧", currency: "VND", target: "10000000", due: "2027-02-06", account_id: null,
  contributions: [{ amount: "1000000", date: "2026-10-03", note: null }, { amount: "-200000", date: "2026-10-05", note: null }],
};
const clock = () => "2026-10-05";

const data = (c: FundsController): Extract<ScreenState<GoalsOut>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};

/** Answers every GET with PAGE, DELETE with GOAL_DELETED and every other write with GOAL; logs each request as
 *  "METHOD path?query body". */
async function server() {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, PAGE);
    return json(200, req.method === "DELETE" ? GOAL_DELETED : GOAL);
  });
  return {
    c: new FundsController(createExpensesApi(http), clock),
    log,
    gets: () => log.filter((l) => l.startsWith("GET")),
    writes: () => log.filter((l) => !l.startsWith("GET")),
  };
}

test("the first open loads the funds with the device's day", async () => {
  const { c, log } = await server();
  c.open();
  await flush();
  expect(log).toEqual([`GET ${GOALS}?today=2026-10-05`]);
  const goal = data(c).value.goals[0];
  expect([goal.name, goal.progress, goal.pace?.per_month, goal.pace?.months_left]).toEqual(["Tết", "1000000", "1800000", 5]);
});

test("a return to Funds reloads quietly over the list, once while a load is in flight", async () => {
  const { c, gets } = await server();
  c.open();
  await flush();
  c.open();
  // Quiet: the list stands, without the refresh indicator.
  expect(data(c).refreshing ?? false).toBe(false);
  c.open();
  await flush();
  expect(gets()).toHaveLength(2);
  expect(data(c).value.goals.map((g) => g.id)).toEqual([TET_ID]);
});

test("creating a fund posts it whole, then reloads", async () => {
  const { c, gets, writes } = await server();
  c.open();
  await flush();
  let created = false;
  c.createGoal(TET_IN, () => (created = true));
  await flush();
  expect(writes()).toEqual([`POST ${GOALS} ${JSON.stringify(TET_IN)}`]);
  expect(gets()).toHaveLength(2);
  expect(created).toBe(true);
});

test("saving a fund puts it whole, contributions included, then reloads", async () => {
  const { c, gets, writes } = await server();
  c.open();
  await flush();
  let saved = false;
  c.saveGoal(TET_ID, TET_IN, () => (saved = true));
  await flush();
  expect(writes()).toEqual([`PUT ${GOALS}/${TET_ID} ${JSON.stringify(TET_IN)}`]);
  expect(gets()).toHaveLength(2);
  expect(saved).toBe(true);
});

test("a second Save while the first is pending sends nothing", async () => {
  const { c, writes } = await server();
  c.open();
  await flush();
  c.saveGoal(TET_ID, TET_IN);
  c.saveGoal(TET_ID, TET_IN);
  await flush();
  expect(writes()).toHaveLength(1);
});

test("deleting a fund hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, gets, writes } = await server();
  c.open();
  await flush();
  let got: GoalDeleted | null = null;
  c.deleteGoal(TET_ID, (d) => (got = d));
  await flush();
  expect(got!.goal.contributions.map((x) => x.date)).toEqual(["2026-10-03"]);

  c.restoreGoal(got!);
  await flush();
  expect(writes()).toEqual([`DELETE ${GOALS}/${TET_ID}`, `POST ${GOALS}/${TET_ID}/restore ${JSON.stringify(GOAL_DELETED)}`]);
  expect(gets()).toHaveLength(3);
});

test("a failed save keeps the list and carries the plugin message, and runs no callback", async () => {
  const { http } = await fakeHttp((req) => (req.method === "GET" ? json(200, PAGE) : envelope("expenses_goal_overdrawn", 422)));
  const c = new FundsController(createExpensesApi(http), clock);
  c.open();
  await flush();
  let done = false;
  c.saveGoal(TET_ID, TET_IN, () => (done = true));
  await flush();
  expect(data(c).error).toEqual({ key: "expenses_goal_overdrawn" });
  expect(data(c).value.goals.map((g) => g.id)).toEqual([TET_ID]);
  expect(done).toBe(false);
});

test("a first load that fails is Error, and open retries it", async () => {
  let fail = true;
  const { http } = await fakeHttp(() => (fail ? envelope("internal_error", 500) : json(200, PAGE)));
  const c = new FundsController(createExpensesApi(http), clock);

  c.open();
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.open();
  await flush();
  expect(data(c).value.goals).toHaveLength(1);
});

test("the six fund errors each carry their own message", () => {
  for (const code of [
    "expenses_goal_limit", "expenses_contributions_full", "expenses_goal_overdrawn", "expenses_goal_account",
    "expenses_goal_linked", "expenses_goal_currency",
  ]) {
    expect(EXPENSES_MESSAGES[code]).toEqual({ key: code });
  }
});
