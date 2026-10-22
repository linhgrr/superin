import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import { createExpensesApi } from "./expensesApi";
import { ExpenseCardController } from "./ExpenseCardController";

// ExpensesChatCardTest.kt

const RESTORED_E1 = {
  id: "e1", amount: "14", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", created_at: "2026-10-05T08:00:00Z",
};
// What DELETE answers: the row as the user last edited it (the card says 14), which is what Undo must restore.
const DELETED_E1 = { ...RESTORED_E1, amount: "20" };
const notFound = () => envelope("expenses_not_found", 404);

test("Undo POSTs restore with the row DELETE returned, not the card's snapshot", async () => {
  const calls: string[] = [];
  let posted: string | null = null;
  const { http } = await fakeHttp(async (req) => {
    calls.push(`${req.method} ${new URL(req.url).pathname}`);
    if (req.method === "DELETE") return json(200, DELETED_E1);
    posted = await req.text();
    return json(200, RESTORED_E1);
  });
  const c = new ExpenseCardController(createExpensesApi(http), "e1");

  c.delete();
  await flush();
  expect(c.getState()).toEqual({ deleted: true, pending: false, error: null });
  c.undo();
  await flush();

  expect(c.getState()).toEqual({ deleted: false, pending: false, error: null });
  expect(calls).toEqual(["DELETE /v1/apps/expenses/expenses/e1", "POST /v1/apps/expenses/expenses/e1/restore"]);
  expect(posted).toBe(`{"amount":"20","currency":"USD","title":"Lunch","category":"food","spent_on":"2026-10-05","fund":null}`);
});

test("a double tap on Delete or Undo sends one request", async () => {
  const calls: string[] = [];
  const { http } = await fakeHttp((req) => {
    calls.push(req.method);
    return json(200, req.method === "DELETE" ? DELETED_E1 : RESTORED_E1);
  });
  const c = new ExpenseCardController(createExpensesApi(http), "e1");

  c.delete();
  c.delete();
  await flush();
  c.undo();
  c.undo();
  await flush();

  expect(calls).toEqual(["DELETE", "POST"]);
});

test("a failed delete shows the plugin's message inline and keeps the actions", async () => {
  const { http } = await fakeHttp(notFound);
  const c = new ExpenseCardController(createExpensesApi(http), "e1");

  c.delete();
  await flush();

  expect(c.getState()).toEqual({ deleted: false, pending: false, error: { key: "expenses_not_found" } });
});

test("an Undo past the 30-day window says so inline and the card stays deleted", async () => {
  const { http } = await fakeHttp((req) => (req.method === "DELETE" ? json(200, DELETED_E1) : notFound()));
  const c = new ExpenseCardController(createExpensesApi(http), "e1");

  c.delete();
  await flush();
  c.undo();
  await flush();

  expect(c.getState()).toEqual({ deleted: true, pending: false, error: { key: "expenses_not_found" } });
});

test("offline, Delete sends nothing and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const c = new ExpenseCardController(createExpensesApi(http), "e1");
  setOnline(false);
  c.delete();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ deleted: false, pending: false, error: OFFLINE_WRITE });
});
