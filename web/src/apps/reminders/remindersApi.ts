import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type Reminder = components["schemas"]["ReminderOut"];
export type ReminderIn = components["schemas"]["ReminderIn"];
export type Repeat = components["schemas"]["Repeat"];

export interface RemindersApi {
  /** The whole list, unpaginated (<= 200 rows, the server's own cap), soonest first. */
  list(): Promise<Reminder[]>;
  create(input: ReminderIn): Promise<Reminder>;
  update(id: string, input: ReminderIn): Promise<Reminder>;
  /** Undo of a delete: back under `id`, so whatever names it (a chat card, a list row) stays right. */
  restore(id: string, input: ReminderIn): Promise<Reminder>;
  delete(id: string): Promise<void>;
}

/** RemindersApi.kt over the one `platform.http`. No status handling: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createRemindersApi(http: Http): RemindersApi {
  const one = (reminder_id: string) => ({ params: { path: { reminder_id } } });
  return {
    list: async () => (await must(http.api.GET("/v1/apps/reminders/reminders"))).items,
    create: (input) => must(http.api.POST("/v1/apps/reminders/reminders", { body: input })),
    update: (id, input) => must(http.api.PUT("/v1/apps/reminders/reminders/{reminder_id}", { ...one(id), body: input })),
    restore: (id, input) =>
      must(http.api.POST("/v1/apps/reminders/reminders/{reminder_id}/restore", { ...one(id), body: input })),
    delete: async (id) => {
      await http.api.DELETE("/v1/apps/reminders/reminders/{reminder_id}", one(id));
    },
  };
}
