import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type Expense = components["schemas"]["ExpenseOut"];
export type ExpenseIn = components["schemas"]["ExpenseIn"];
export type ExpenseUpdate = components["schemas"]["ExpenseUpdate"];
export type ExpenseMonth = components["schemas"]["ExpenseMonth"];
export type CurrencyTotal = components["schemas"]["CurrencyTotal"];
export type CategoryOut = components["schemas"]["CategoryOut"];
export type CategoryIn = components["schemas"]["CategoryIn"];
export type CategoryDeleted = components["schemas"]["CategoryDeleted"];

export interface ExpensesApi {
  /** One month ("YYYY-MM"), unpaginated (<= 500 rows server-side), with its totals and the previous month's, the
   *  user's categories in their order, and whether custom ones may be added. */
  month(month: string): Promise<ExpenseMonth>;
  create(input: ExpenseIn): Promise<Expense>;
  update(id: string, input: ExpenseUpdate): Promise<Expense>;
  /** The row as it was when deleted, edits included: the only body `restore` may be given. */
  delete(id: string): Promise<Expense>;
  /** Undo of a delete: back under `id`, so a chat card that names it stays right. */
  restore(id: string, input: ExpenseIn): Promise<Expense>;
  createCategory(input: CategoryIn): Promise<CategoryOut>;
  /** Both fields, always: null puts a default's name or emoji back. */
  updateCategory(key: string, input: CategoryIn): Promise<CategoryOut>;
  /** What came off, moved expense ids included: the only body `restoreCategory` may be given. */
  deleteCategory(key: string): Promise<CategoryDeleted>;
  restoreCategory(deleted: CategoryDeleted): Promise<CategoryOut>;
}

/** ExpensesApi.kt over the one `platform.http`. No status handling: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createExpensesApi(http: Http): ExpensesApi {
  const one = (expense_id: string) => ({ params: { path: { expense_id } } });
  return {
    month: (month) => must(http.api.GET("/v1/apps/expenses/expenses", { params: { query: { month } } })),
    create: (input) => must(http.api.POST("/v1/apps/expenses/expenses", { body: input })),
    update: (id, input) => must(http.api.PATCH("/v1/apps/expenses/expenses/{expense_id}", { ...one(id), body: input })),
    delete: (id) => must(http.api.DELETE("/v1/apps/expenses/expenses/{expense_id}", one(id))),
    restore: (id, input) => must(http.api.POST("/v1/apps/expenses/expenses/{expense_id}/restore", { ...one(id), body: input })),
    createCategory: (input) => must(http.api.POST("/v1/apps/expenses/categories", { body: input })),
    updateCategory: (key, input) => must(http.api.PUT("/v1/apps/expenses/categories/{key}", { params: { path: { key } }, body: input })),
    deleteCategory: (key) => must(http.api.DELETE("/v1/apps/expenses/categories/{key}", { params: { path: { key } } })),
    restoreCategory: (d) =>
      must(http.api.POST("/v1/apps/expenses/categories/{key}/restore", { params: { path: { key: d.category.key } }, body: d })),
  };
}
