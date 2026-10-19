import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type TodoTask = components["schemas"]["TodoTaskOut"];
export type TodoPage = components["schemas"]["TodoTaskPage"];

export interface TodoApi {
  list(cursor?: string | null): Promise<TodoPage>;
  create(title: string): Promise<TodoTask>;
  setDone(id: string, done: boolean): Promise<TodoTask>;
  /** An explicit null clears the deadline; it reaches the server as `"due_at": null`, never omitted. */
  setDueAt(id: string, dueAt: string | null): Promise<TodoTask>;
  delete(id: string): Promise<void>;
}

/** TodoApi.kt over the one `platform.http`. No status handling here: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createTodoApi(http: Http): TodoApi {
  const task = (task_id: string) => ({ params: { path: { task_id } } });
  return {
    list: (cursor) =>
      must(http.api.GET("/v1/apps/todo/tasks", { params: { query: { limit: 20, cursor: cursor ?? undefined } } })),
    create: (title) => must(http.api.POST("/v1/apps/todo/tasks", { body: { title } })),
    setDone: (id, done) => must(http.api.PATCH("/v1/apps/todo/tasks/{task_id}", { ...task(id), body: { done } })),
    setDueAt: (id, dueAt) =>
      must(http.api.PATCH("/v1/apps/todo/tasks/{task_id}", { ...task(id), body: { due_at: dueAt } })),
    delete: async (id) => {
      await http.api.DELETE("/v1/apps/todo/tasks/{task_id}", task(id));
    },
  };
}
