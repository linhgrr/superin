import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type Note = components["schemas"]["NoteOut"];

export interface NotesApi {
  /** One page, newest first. `q` and `tag` combine on the server rather than one winning. */
  list(q: { cursor?: string | null; q?: string | null; tag?: string | null }): Promise<components["schemas"]["NotePage"]>;
  create(title: string, body: string, tags: string[]): Promise<Note>;
  /** Every field, not only the touched ones: NoteUpdate reads a null as "leave alone", so clearing a body needs "". */
  update(id: string, title: string, body: string, tags: string[]): Promise<Note>;
  delete(id: string): Promise<void>;
}

// `q` is min_length=1 on the server, so an empty one is a 422, and a blank tag matches nothing.
const present = (v: string | null | undefined) => (v?.trim() ? v : undefined);

/** NotesApi.kt over the one `platform.http`. No `limit`: the server's default decides the page size. No status
 *  handling: `Http` throws an `ApiError` on any non-2xx, which the controller maps through `toUserMessage`. */
export function createNotesApi(http: Http): NotesApi {
  const one = (note_id: string) => ({ params: { path: { note_id } } });
  return {
    list: ({ cursor, q, tag }) =>
      must(http.api.GET("/v1/apps/notes/notes", {
        params: { query: { cursor: cursor ?? undefined, q: present(q), tag: present(tag) } },
      })),
    create: (title, body, tags) => must(http.api.POST("/v1/apps/notes/notes", { body: { title, body, tags } })),
    update: (id, title, body, tags) =>
      must(http.api.PATCH("/v1/apps/notes/notes/{note_id}", { ...one(id), body: { title, body, tags } })),
    delete: async (id) => {
      await http.api.DELETE("/v1/apps/notes/notes/{note_id}", one(id));
    },
  };
}
