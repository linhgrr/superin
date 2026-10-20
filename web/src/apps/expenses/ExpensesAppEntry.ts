import type { AppEntry } from "@/platform/AppEntry";
import { ExpensesChatCard } from "./ExpensesChatCard";
import { EXPENSES_ACCENT, expensesToolLabel } from "./expensesLogic";
import { ExpensesRoute } from "./ExpensesScreen";

/** ExpensesAppEntry.kt. No push builder: Android's Expenses has none. */
export const expensesEntry: AppEntry = {
  appId: "expenses", titleKey: "expenses_title", descriptionKey: "expenses_store_description", icon: "expenses_ic_app", accent: EXPENSES_ACCENT,
  abilities: ["expenses_ability_log", "expenses_ability_month", "expenses_ability_edit"],
  prompts: [{ textKey: "expenses_prompt_log", sendNow: false }, { textKey: "expenses_prompt_food", sendNow: true }],
  dataUse: ["expenses_data_expenses"],
  toolLabel: expensesToolLabel, ChatCard: ExpensesChatCard, Content: ExpensesRoute,
};
