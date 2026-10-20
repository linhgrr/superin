import type { AppEntry } from "@/platform/AppEntry";
import { RemindersChatCard } from "./RemindersChatCard";
import { REMINDERS_ACCENT, remindersNotification, remindersToolLabel } from "./remindersLogic";
import { RemindersRoute } from "./RemindersScreen";

/** RemindersAppEntry.kt, with its push builder: a reminder's own words as the notification. */
export const remindersEntry: AppEntry = {
  appId: "reminders", titleKey: "reminders_title", descriptionKey: "reminders_store_description", icon: "reminders_ic_app",
  accent: REMINDERS_ACCENT,
  abilities: ["reminders_ability_once", "reminders_ability_repeat", "reminders_ability_manage"],
  prompts: [
    { textKey: "reminders_prompt_once", sendNow: false },
    { textKey: "reminders_prompt_repeat", sendNow: false },
    { textKey: "reminders_prompt_list", sendNow: true },
  ],
  dataUse: ["reminders_data_items", "reminders_data_push"],
  toolLabel: remindersToolLabel, notification: remindersNotification, ChatCard: RemindersChatCard, Content: RemindersRoute,
};
