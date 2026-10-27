import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import { createHabitsApi } from "./habitsApi";
import { HabitCardController } from "./HabitCardController";
import { habitCardOf } from "./habitsLogic";

// HabitsChatCardTest.kt's ViewModel tests.
const NAME = "Drink 8 glasses of water";
const MONDAY = "2026-10-05";

const card = (week = "1111111") =>
  habitCardOf({ app_id: "habits", title: NAME, params: { habitId: "h1", day: MONDAY, streak: "12", week, event: "checked_in" } })!;
const summary = (streak: number, week: boolean[]) =>
  json(200, { id: "h1", name: NAME, streak, checked_today: week[6], week });
const line = (req: Request) => {
  const url = new URL(req.url);
  return `${req.method} ${url.pathname}${url.search}`;
};

test("Undo removes the check-in on the card's day, then the card offers Check in with the new streak", async () => {
  const requests: string[] = [];
  const { http } = await fakeHttp((req) => {
    requests.push(line(req));
    const on = req.method === "PUT";
    return summary(on ? 12 : 11, [true, true, true, true, true, true, on]);
  });
  const c = new HabitCardController(createHabitsApi(http), card(), () => MONDAY);

  c.toggle();
  await flush();

  expect(requests).toEqual(["DELETE /v1/apps/habits/habits/h1/checkins/2026-10-05?today=2026-10-05"]);
  expect(c.getState()).toEqual({ streak: 11, week: [...Array(6).fill(true), false], checked: false, pending: false, error: null });

  c.toggle();
  await flush();
  expect(requests.at(-1)).toBe("PUT /v1/apps/habits/habits/h1/checkins/2026-10-05?today=2026-10-05");
  expect(c.getState().checked).toBe(true);
});

// Fable gate 2c item 3: a check-in on a paused day counts, so a paused card keeps its Check in.
test("a paused card's Check in checks its own day in, and its paused days stay as the card drew them", async () => {
  const requests: string[] = [];
  const { http } = await fakeHttp((req) => {
    requests.push(line(req));
    return summary(1, [false, false, false, false, false, false, true]);
  });
  const paused = habitCardOf({
    app_id: "habits", title: NAME,
    params: { habitId: "h1", day: MONDAY, streak: "0", week: "0000000", week_paused: "0000001", event: "paused" },
  })!;
  const c = new HabitCardController(createHabitsApi(http), paused, () => MONDAY);

  c.toggle();
  await flush();

  expect(requests).toEqual(["PUT /v1/apps/habits/habits/h1/checkins/2026-10-05?today=2026-10-05"]);
  expect(c.getState()).toMatchObject({ streak: 1, checked: true, pending: false, error: null });
  expect(paused.weekPaused).toEqual([false, false, false, false, false, false, true]);
});

test("after an action an older card draws the server's week, shifted to end on the card's day", async () => {
  // The server's week ends Wednesday Oct 7: Oct 1 … Oct 7, with Monday Oct 5 now undone.
  const { http } = await fakeHttp(() => summary(0, [true, false, true, true, false, false, false]));
  // The card's week ends Monday Oct 5: Sep 29 … Oct 5, all checked when it was made.
  const c = new HabitCardController(createHabitsApi(http), card(), () => "2026-10-07");

  c.toggle();
  await flush();

  // Sep 29 and Sep 30 are older than the server's week, so they keep the card's dots.
  expect(c.getState().week).toEqual([true, true, true, false, true, true, false]);
});

test("a failed Undo keeps the check-in and says why", async () => {
  const { http } = await fakeHttp(() => envelope("habits_not_found", 404));
  const c = new HabitCardController(createHabitsApi(http), card(), () => MONDAY);

  c.toggle();
  await flush();

  expect(c.getState().checked).toBe(true);
  expect(c.getState().pending).toBe(false);
  expect(c.getState().error).toEqual({ key: "habits_not_found" });
});

test("a toggle tapped while the request is in flight sends nothing more and disables the action", async () => {
  const requests: string[] = [];
  const gate = Promise.withResolvers<void>();
  const { http } = await fakeHttp(async (req) => {
    requests.push(line(req));
    await gate.promise;
    return summary(12, Array(7).fill(true));
  });
  const c = new HabitCardController(createHabitsApi(http), card("1111110"), () => MONDAY);

  c.toggle();
  c.toggle();
  await flush();

  // The action's disabled state is `pending` (HabitsChatCard.kt `enabled = !ui.pending`).
  expect(c.getState().pending).toBe(true);
  gate.resolve();
  await flush();
  expect(requests).toHaveLength(1);
  expect(c.getState().checked).toBe(true);
});

test("offline, Undo sends nothing, keeps the week as it was, and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const week = [false, false, false, false, false, false, true];
  const c = new HabitCardController(
    createHabitsApi(http),
    { habitId: "h1", name: "Run", day: "2026-10-05", streak: 2, week, event: "checked_in", cardId: null, weekPaused: Array(7).fill(false) },
    () => "2026-10-05",
  );
  setOnline(false);
  c.toggle();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ streak: 2, week, checked: true, pending: false, error: OFFLINE_WRITE });
});
