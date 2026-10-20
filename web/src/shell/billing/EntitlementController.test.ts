import { expect, test } from "vitest";
import { ApiError } from "@/platform/errors";
import { memSnapshots } from "@/platform/fakeHttp";
import type { BillingApi, EntitlementOut } from "./billingApi";
import { EntitlementController } from "./EntitlementController";

const plan = (premium: boolean, until: string | null = null): EntitlementOut => ({
  premium_active: premium, premium_until: until,
  messages_used: 0, messages_limit: 100, messages_reset_at: "2026-10-04T00:00:00Z",
});
const PREMIUM_PLAN = plan(true, "2026-10-18T16:13:44.408000+00:00");

function make(answer: () => Promise<EntitlementOut>) {
  let reads = 0;
  const api: BillingApi = { entitlement: () => (reads++, answer()) };
  return { c: new EntitlementController(api), reads: () => reads };
}
const flush = () => new Promise((r) => setTimeout(r, 0));

test("a signed-out account never re-reads the plan", async () => {
  // The Shell re-reads the plan when a chat turn settles, and a turn can settle on the
  // very frame a failed token refresh signs the user out.
  const { c, reads } = make(async () => PREMIUM_PLAN);
  c.signOut();

  c.refresh();
  await flush();

  expect(reads()).toBe(0);
  expect(c.getState()).toBeNull();
});

test("signing in loads the plan the server reports", async () => {
  const { c } = make(async () => PREMIUM_PLAN);

  c.signIn();
  await flush();

  expect(c.getState()?.premium_active).toBe(true);
  expect(c.getState()?.premium_until).toBe("2026-10-18T16:13:44.408000+00:00");
});

test("signing out forgets the plan", async () => {
  const { c } = make(async () => PREMIUM_PLAN);
  c.signIn();
  await flush();

  c.signOut();

  expect(c.getState()).toBeNull();
});

test("a plan read still in flight at sign-out never lands", async () => {
  const slowRead = Promise.withResolvers<void>();
  const { c } = make(async () => (await slowRead.promise, PREMIUM_PLAN));

  c.signIn();
  c.signOut();
  slowRead.resolve();
  await flush();

  expect(c.getState()).toBeNull();
});

test("a failed plan read keeps the last known plan and shows no error", async () => {
  let n = 0;
  const { c, reads } = make(async () => {
    if (++n === 1) return PREMIUM_PLAN;
    throw new ApiError("internal_error", 500);
  });
  c.signIn();
  await flush();

  c.refresh();
  await flush();

  expect(reads()).toBe(2);
  expect(c.getState()?.premium_active).toBe(true);
});

test("a newer plan read wins over an older one still in flight", async () => {
  const older = Promise.withResolvers<EntitlementOut>();
  const newer = Promise.withResolvers<EntitlementOut>();
  const answers = [older.promise, newer.promise];
  const { c } = make(() => answers.shift()!);

  c.signIn();
  c.refresh();
  newer.resolve(plan(true));
  await flush();
  older.resolve(plan(false));
  await flush();

  expect(c.getState()?.premium_active).toBe(true);
});

test("until the server answers, the plan saved last time stands; a failed read keeps it", async () => {
  const saved = memSnapshots();
  const first = make(async () => PREMIUM_PLAN);
  first.c.signIn();
  await flush();
  expect(saved.get("shell:entitlement")).toMatchObject({ value: PREMIUM_PLAN });
  const cold = make(() => Promise.reject(new TypeError("Failed to fetch")));
  cold.c.signIn();
  await flush();
  expect(cold.c.getState()).toEqual(PREMIUM_PLAN);
});
