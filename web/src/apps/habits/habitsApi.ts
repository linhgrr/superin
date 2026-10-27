import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type Habit = components["schemas"]["HabitSummary"];
export type HabitStats = components["schemas"]["HabitStats"];
export type HabitPatch = components["schemas"]["HabitPatch"];

/**
 * Every call that answers with a streak or dots sends the device's `today` ("YYYY-MM-DD"): REST carries no
 * zone, so the client says what day it is (spec §1.2).
 */
export interface HabitsApi {
  /** Every habit (<= 50 server-side), in creation order. */
  list(today: string): Promise<Habit[]>;
  create(name: string, today: string): Promise<Habit>;
  rename(id: string, name: string, today: string): Promise<Habit>;
  /**
   * Any of a rename, a pause (paused=true, resume_on the first day back or left out for open-ended) and a resume
   * (paused=false). Fields left out are not sent.
   */
  patch(id: string, body: HabitPatch, today: string): Promise<Habit>;
  /** The habit and its whole history; there is no undo (spec §3.5). */
  delete(id: string): Promise<void>;
  /** Streak, best, total and the check-in days of the last 84. */
  stats(id: string, today: string): Promise<HabitStats>;
  checkIn(id: string, day: string, today: string): Promise<Habit>;
  undoCheckIn(id: string, day: string, today: string): Promise<Habit>;
}

/** HabitsApi.kt over the one `platform.http`. No status handling: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createHabitsApi(http: Http): HabitsApi {
  const on = (today: string) => ({ query: { today } });
  const one = (habit_id: string, today: string) => ({ params: { path: { habit_id }, ...on(today) } });
  const day = (habit_id: string, d: string, today: string) => ({ params: { path: { habit_id, day: d }, ...on(today) } });
  const patch = (id: string, body: HabitPatch, today: string) =>
    must(http.api.PATCH("/v1/apps/habits/habits/{habit_id}", { ...one(id, today), body }));
  return {
    list: (today) => must(http.api.GET("/v1/apps/habits/habits", { params: on(today) })),
    create: (name, today) => must(http.api.POST("/v1/apps/habits/habits", { params: on(today), body: { name } })),
    rename: (id, name, today) => patch(id, { name }, today),
    patch,
    delete: async (id) => {
      await http.api.DELETE("/v1/apps/habits/habits/{habit_id}", { params: { path: { habit_id: id } } });
    },
    stats: (id, today) => must(http.api.GET("/v1/apps/habits/habits/{habit_id}/stats", one(id, today))),
    checkIn: (id, d, today) => must(http.api.PUT("/v1/apps/habits/habits/{habit_id}/checkins/{day}", day(id, d, today))),
    undoCheckIn: (id, d, today) =>
      must(http.api.DELETE("/v1/apps/habits/habits/{habit_id}/checkins/{day}", day(id, d, today))),
  };
}
