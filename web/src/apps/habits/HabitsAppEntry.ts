import type { AppEntry } from "@/platform/AppEntry";
import { HabitsChatCard } from "./HabitsChatCard";
import { HABITS_ACCENT, habitsToolLabel } from "./habitsLogic";
import { HabitsRoute } from "./HabitsScreen";

/** HabitsAppEntry.kt. No push builder: Android's Habits has none. */
export const habitsEntry: AppEntry = {
  appId: "habits", titleKey: "habits_title", descriptionKey: "habits_store_description", icon: "habits_ic_app", accent: HABITS_ACCENT,
  abilities: ["habits_ability_check_in", "habits_ability_streaks", "habits_ability_create"],
  prompts: [{ textKey: "habits_prompt_check_in", sendNow: true }, { textKey: "habits_prompt_start", sendNow: false }],
  dataUse: ["habits_data_habits"],
  toolLabel: habitsToolLabel, ChatCard: HabitsChatCard, Content: HabitsRoute,
};
