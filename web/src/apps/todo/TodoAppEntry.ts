import type { AppEntry } from "@/platform/AppEntry";
import { TodoChatCard } from "./TodoChatCard";
import { TODO_ACCENT, todoNotification, todoToolLabel } from "./todoLogic";
import { TodoRoute } from "./TodoScreen";

/** TodoAppEntry.kt. */
export const todoEntry: AppEntry = {
  appId: "todo", titleKey: "todo_title", descriptionKey: "todo_store_description", icon: "todo_ic_app", accent: TODO_ACCENT,
  abilities: ["todo_ability_add", "todo_ability_review", "todo_ability_complete"],
  prompts: [{ textKey: "todo_prompt_add", sendNow: false }, { textKey: "todo_prompt_focus", sendNow: true }],
  dataUse: ["todo_data_tasks", "todo_data_push"],
  toolLabel: todoToolLabel, notification: todoNotification, ChatCard: TodoChatCard, Content: TodoRoute,
};
