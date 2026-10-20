import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type Entry = components["schemas"]["EntryOut"];

export interface JournalApi {
  /** One month ("YYYY-MM"), newest day first and newest written first within a day (<= 300 rows server-side). */
  month(month: string): Promise<components["schemas"]["EntryMonth"]>;
  create(input: components["schemas"]["EntryIn"]): Promise<Entry>;
  update(id: string, input: components["schemas"]["EntryUpdate"]): Promise<Entry>;
  /** The row as it was when deleted, edits included: the only body `restore` may be given. */
  delete(id: string): Promise<Entry>;
  /** Undo of a delete: back under `id` with its times, so a chat card that names it stays right. */
  restore(id: string, input: components["schemas"]["EntryRestore"]): Promise<Entry>;
}

/** JournalApi.kt over the one `platform.http`. No status handling: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createJournalApi(http: Http): JournalApi {
  const one = (entry_id: string) => ({ params: { path: { entry_id } } });
  return {
    month: (month) => must(http.api.GET("/v1/apps/journal/entries", { params: { query: { month } } })),
    create: (input) => must(http.api.POST("/v1/apps/journal/entries", { body: input })),
    update: (id, input) => must(http.api.PATCH("/v1/apps/journal/entries/{entry_id}", { ...one(id), body: input })),
    delete: (id) => must(http.api.DELETE("/v1/apps/journal/entries/{entry_id}", one(id))),
    restore: (id, input) => must(http.api.POST("/v1/apps/journal/entries/{entry_id}/restore", { ...one(id), body: input })),
  };
}
