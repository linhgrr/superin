import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type Expense = components["schemas"]["ExpenseOut"];
export type ExpenseIn = components["schemas"]["ExpenseIn"];
export type ExpenseUpdate = components["schemas"]["ExpenseUpdate"];
export type ExpenseMonth = components["schemas"]["ExpenseMonth"];
export type FundOption = components["schemas"]["FundOption"];
export type CurrencyTotal = components["schemas"]["CurrencyTotal"];
export type CategoryOut = components["schemas"]["CategoryOut"];
export type CategoryIn = components["schemas"]["CategoryIn"];
export type CategoryDeleted = components["schemas"]["CategoryDeleted"];
export type CurrencyBudget = components["schemas"]["CurrencyBudget"];
export type BudgetIn = components["schemas"]["BudgetIn"];
export type BudgetRow = components["schemas"]["BudgetRow"];
export type AssetsOut = components["schemas"]["AssetsOut"];
export type MonthNet = components["schemas"]["MonthNet"];
export type AccountOut = components["schemas"]["AccountOut"];
export type AccountIn = components["schemas"]["AccountIn"];
export type AccountEdit = components["schemas"]["AccountEdit"];
export type BalanceIn = components["schemas"]["BalanceIn"];
export type AccountDeleted = components["schemas"]["AccountDeleted"];
export type LoanOut = components["schemas"]["LoanOut"];
export type LoanIn = components["schemas"]["LoanIn"];
export type Repayment = components["schemas"]["Repayment"];
export type RepayIn = components["schemas"]["RepayIn"];
export type LoanDeleted = components["schemas"]["LoanDeleted"];
export type GoalOut = components["schemas"]["GoalOut"];
export type GoalIn = components["schemas"]["GoalIn"];
export type GoalsOut = components["schemas"]["GoalsOut"];
export type GoalDeleted = components["schemas"]["GoalDeleted"];
export type GoalPace = components["schemas"]["GoalPace"];
export type IncomeIn = components["schemas"]["IncomeIn"];
export type IncomeOut = components["schemas"]["IncomeOut"];
export type MonthFigures = components["schemas"]["MonthFigures"];
export type Contribution = components["schemas"]["Contribution"];
export type ExpenseSettingsOut = components["schemas"]["ExpenseSettingsOut"];
export type ExpenseSettingsChange = components["schemas"]["ExpenseSettingsChange"];

export interface ExpensesApi {
  /** One month ("YYYY-MM", the key of a month that starts on the user's day), unpaginated (<= 500 rows server-side),
   *  with its totals and the previous month's, the user's categories in their order, whether custom ones may be added,
   *  and every currency's budget. `month` null asks for the current one, which the server names (pay-period spec §5.1).
   *  `today` ("YYYY-MM-DD") is the device's day: it makes the current month's per-day and pace numbers. */
  month(month: string | null, today: string): Promise<ExpenseMonth>;
  /** The day the user's months start on (pay-period spec §1.2). */
  settings(): Promise<ExpenseSettingsOut>;
  /** A new start day, 1 to 31; the answer names what moved, the current month and any budget that now starts later.
   *  `today` ("YYYY-MM-DD") is the device's day, which makes that current month. */
  putSettings(startDay: number, today: string): Promise<ExpenseSettingsChange>;
  /** Every category's limit, for `month` onward. */
  putBudget(currency: string, month: string, input: BudgetIn): Promise<CurrencyBudget>;
  /** Off from `month` on; answers the limits that were in force, which Undo saves back. */
  deleteBudget(currency: string, month: string): Promise<BudgetIn>;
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
  /** One currency's Assets view: the net, its change, the 12 month-ends and the accounts. `currency` is the one asked
   *  for, null for the user's first; `today` ("YYYY-MM-DD") is the device's day, which ends the twelve months. */
  assets(currency: string | null, today: string): Promise<AssetsOut>;
  createAccount(input: AccountIn): Promise<AccountOut>;
  /** The details only: the currency is fixed, and the balance has its own write. */
  editAccount(id: string, input: AccountEdit): Promise<AccountOut>;
  setBalance(id: string, input: BalanceIn): Promise<AccountOut>;
  /** The account with its whole history: the only body `restoreAccount` may be given. */
  deleteAccount(id: string): Promise<AccountDeleted>;
  restoreAccount(deleted: AccountDeleted): Promise<AccountOut>;
  createLoan(input: LoanIn): Promise<LoanOut>;
  /** The whole loan, repayments included (spec §4.4): the server replaces it. */
  saveLoan(id: string, input: LoanIn): Promise<LoanOut>;
  /** One repayment more; the server refuses one over what remains (`expenses_repay_over`). */
  repayLoan(id: string, input: RepayIn): Promise<LoanOut>;
  /** The loan as it was: the only body `restoreLoan` may be given. */
  deleteLoan(id: string): Promise<LoanDeleted>;
  restoreLoan(deleted: LoanDeleted): Promise<LoanOut>;
  /** Every goal in the view's order (spec §2) and every asset account the sheet may link. `today` ("YYYY-MM-DD") is
   *  the device's day, which dates each pace and overdue count. */
  goals(today: string): Promise<GoalsOut>;
  createGoal(input: GoalIn): Promise<GoalOut>;
  /** The whole goal, contributions included (deviation 4): the server replaces it. */
  saveGoal(id: string, input: GoalIn): Promise<GoalOut>;
  /** The goal as it was: the only body `restoreGoal` may be given. */
  deleteGoal(id: string): Promise<GoalDeleted>;
  restoreGoal(deleted: GoalDeleted): Promise<GoalOut>;
  createIncome(input: IncomeIn): Promise<IncomeOut>;
  /** The whole income (spec §3): the server replaces it. */
  saveIncome(id: string, input: IncomeIn): Promise<IncomeOut>;
  /** The income as it was: what `restoreIncome` sends back. */
  deleteIncome(id: string): Promise<IncomeOut>;
  restoreIncome(id: string, input: IncomeIn): Promise<IncomeOut>;
}

/** ExpensesApi.kt over the one `platform.http`. No status handling: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createExpensesApi(http: Http): ExpensesApi {
  const one = (expense_id: string) => ({ params: { path: { expense_id } } });
  const acct = (account_id: string) => ({ params: { path: { account_id } } });
  const loan = (loan_id: string) => ({ params: { path: { loan_id } } });
  const goal = (goal_id: string) => ({ params: { path: { goal_id } } });
  const income = (income_id: string) => ({ params: { path: { income_id } } });
  return {
    month: (month, today) =>
      must(http.api.GET("/v1/apps/expenses/expenses", { params: { query: month === null ? { today } : { month, today } } })),
    settings: () => must(http.api.GET("/v1/apps/expenses/settings")),
    putSettings: (startDay, today) =>
      must(http.api.PUT("/v1/apps/expenses/settings", { params: { query: { today } }, body: { start_day: startDay } })),
    putBudget: (currency, month, input) =>
      must(http.api.PUT("/v1/apps/expenses/budgets/{currency}", { params: { path: { currency }, query: { month } }, body: input })),
    deleteBudget: (currency, month) =>
      must(http.api.DELETE("/v1/apps/expenses/budgets/{currency}", { params: { path: { currency }, query: { month } } })),
    create: (input) => must(http.api.POST("/v1/apps/expenses/expenses", { body: input })),
    update: (id, input) => must(http.api.PATCH("/v1/apps/expenses/expenses/{expense_id}", { ...one(id), body: input })),
    delete: (id) => must(http.api.DELETE("/v1/apps/expenses/expenses/{expense_id}", one(id))),
    restore: (id, input) => must(http.api.POST("/v1/apps/expenses/expenses/{expense_id}/restore", { ...one(id), body: input })),
    createCategory: (input) => must(http.api.POST("/v1/apps/expenses/categories", { body: input })),
    updateCategory: (key, input) => must(http.api.PUT("/v1/apps/expenses/categories/{key}", { params: { path: { key } }, body: input })),
    deleteCategory: (key) => must(http.api.DELETE("/v1/apps/expenses/categories/{key}", { params: { path: { key } } })),
    restoreCategory: (d) =>
      must(http.api.POST("/v1/apps/expenses/categories/{key}/restore", { params: { path: { key: d.category.key } }, body: d })),
    assets: (currency, today) =>
      must(http.api.GET("/v1/apps/expenses/assets", { params: { query: currency === null ? { today } : { currency, today } } })),
    createAccount: (input) => must(http.api.POST("/v1/apps/expenses/accounts", { body: input })),
    editAccount: (id, input) => must(http.api.PUT("/v1/apps/expenses/accounts/{account_id}", { ...acct(id), body: input })),
    setBalance: (id, input) =>
      must(http.api.PUT("/v1/apps/expenses/accounts/{account_id}/balance", { ...acct(id), body: input })),
    deleteAccount: (id) => must(http.api.DELETE("/v1/apps/expenses/accounts/{account_id}", acct(id))),
    restoreAccount: (d) =>
      must(http.api.POST("/v1/apps/expenses/accounts/{account_id}/restore", { ...acct(d.id), body: d })),
    createLoan: (input) => must(http.api.POST("/v1/apps/expenses/loans", { body: input })),
    saveLoan: (id, input) => must(http.api.PUT("/v1/apps/expenses/loans/{loan_id}", { ...loan(id), body: input })),
    repayLoan: (id, input) => must(http.api.POST("/v1/apps/expenses/loans/{loan_id}/repay", { ...loan(id), body: input })),
    deleteLoan: (id) => must(http.api.DELETE("/v1/apps/expenses/loans/{loan_id}", loan(id))),
    restoreLoan: (d) => must(http.api.POST("/v1/apps/expenses/loans/{loan_id}/restore", { ...loan(d.id), body: d })),
    goals: (today) => must(http.api.GET("/v1/apps/expenses/goals", { params: { query: { today } } })),
    createGoal: (input) => must(http.api.POST("/v1/apps/expenses/goals", { body: input })),
    saveGoal: (id, input) => must(http.api.PUT("/v1/apps/expenses/goals/{goal_id}", { ...goal(id), body: input })),
    deleteGoal: (id) => must(http.api.DELETE("/v1/apps/expenses/goals/{goal_id}", goal(id))),
    restoreGoal: (d) => must(http.api.POST("/v1/apps/expenses/goals/{goal_id}/restore", { ...goal(d.id), body: d })),
    createIncome: (input) => must(http.api.POST("/v1/apps/expenses/incomes", { body: input })),
    saveIncome: (id, input) => must(http.api.PUT("/v1/apps/expenses/incomes/{income_id}", { ...income(id), body: input })),
    deleteIncome: (id) => must(http.api.DELETE("/v1/apps/expenses/incomes/{income_id}", income(id))),
    restoreIncome: (id, input) =>
      must(http.api.POST("/v1/apps/expenses/incomes/{income_id}/restore", { ...income(id), body: input })),
  };
}
