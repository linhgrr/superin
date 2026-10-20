import type { AppEntry } from "@/platform/AppEntry";
import { JournalChatCard } from "./JournalChatCard";
import { JOURNAL_ACCENT, journalToolLabel } from "./journalLogic";
import { JournalRoute } from "./JournalScreen";

/** JournalAppEntry.kt. No push builder: Android's Journal has none. */
export const journalEntry: AppEntry = {
  appId: "journal", titleKey: "journal_title", descriptionKey: "journal_store_description", icon: "journal_ic_app", accent: JOURNAL_ACCENT,
  abilities: ["journal_ability_write", "journal_ability_trend", "journal_ability_edit"],
  prompts: [{ textKey: "journal_prompt_write", sendNow: false }, { textKey: "journal_prompt_month", sendNow: true }],
  dataUse: ["journal_data_entries"],
  toolLabel: journalToolLabel, ChatCard: JournalChatCard, Content: JournalRoute,
};
