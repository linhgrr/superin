import { expect, test } from "vitest";
import { ApiError } from "@/platform/errors";
import { ProfileController } from "./ProfileController";

const flush = () => new Promise((r) => setTimeout(r, 0));
const offline = () => Promise.reject(new TypeError("Failed to fetch"));

test("a delete in flight cannot be tapped again", async () => {
  let calls = 0;
  const c = new ProfileController(() => (calls++, new Promise<void>(() => {})));
  c.deleteAccount();
  c.deleteAccount();
  await flush();
  expect(calls).toBe(1);
  expect(c.getState()).toEqual({ deleting: true, deleteError: null });
});

test("a failed delete is reported", async () => {
  const c = new ProfileController(offline);
  c.deleteAccount();
  await flush();
  expect(c.getState()).toEqual({ deleting: false, deleteError: { key: "superin_error_network" } });
});

test("the delete error is cleared once its snackbar goes", async () => {
  const c = new ProfileController(() => Promise.reject(new ApiError("internal_error", 500)));
  c.deleteAccount();
  await flush();
  expect(c.getState().deleteError).toEqual({ key: "superin_error_server_down" });
  c.clearDeleteError();
  expect(c.getState()).toEqual({ deleting: false, deleteError: null });
});

test("a failed delete can be tried again", async () => {
  let attempts = 0;
  const c = new ProfileController(() => (attempts++, offline()));
  c.deleteAccount();
  await flush();
  c.clearDeleteError();
  c.deleteAccount();
  // A retry starts clean: in flight, the old error gone.
  expect(c.getState()).toEqual({ deleting: true, deleteError: null });
  await flush();
  expect(attempts).toBe(2);
  expect(c.getState().deleteError).toEqual({ key: "superin_error_network" });
});

test("a successful delete stays in flight for the session end to take over", async () => {
  const c = new ProfileController(async () => {});
  c.deleteAccount();
  await flush();
  expect(c.getState()).toEqual({ deleting: true, deleteError: null });
});

test("signing out resets", async () => {
  const gate = Promise.withResolvers<void>();
  const c = new ProfileController(() => gate.promise);
  let notified = 0;
  c.subscribe(() => notified++);
  c.deleteAccount();
  c.signOut();
  expect(c.getState()).toEqual({ deleting: false, deleteError: null });
  // A failure from before the sign-out never lands on the next account.
  gate.reject(new TypeError("Failed to fetch"));
  await flush();
  expect(c.getState()).toEqual({ deleting: false, deleteError: null });
  expect(notified).toBe(2);
});
