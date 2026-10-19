import type { AppEntry } from "@/platform/AppEntry";
import { NotesChatCard } from "./NotesChatCard";
import { NOTES_ACCENT, notesToolLabel } from "./notesLogic";
import { NotesRoute } from "./NotesScreen";

/** NotesAppEntry.kt. No push builder: Android's Notes has none. */
export const notesEntry: AppEntry = {
  appId: "notes", titleKey: "notes_title", descriptionKey: "notes_store_description", icon: "notes_ic_app", accent: NOTES_ACCENT,
  abilities: ["notes_ability_save", "notes_ability_find"],
  prompts: [{ textKey: "notes_prompt_save", sendNow: false }, { textKey: "notes_prompt_find", sendNow: false }],
  dataUse: ["notes_data_items"],
  toolLabel: notesToolLabel, ChatCard: NotesChatCard, Content: NotesRoute,
};
