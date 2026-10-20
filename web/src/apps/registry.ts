import type { AppEntry } from "@/platform/AppEntry";
import { expensesEntry } from "./expenses/ExpensesAppEntry";
import { habitsEntry } from "./habits/HabitsAppEntry";
import { journalEntry } from "./journal/JournalAppEntry";
import { notesEntry } from "./notes/NotesAppEntry";
import { remindersEntry } from "./reminders/RemindersAppEntry";
import { shoppingEntry } from "./shopping/ShoppingAppEntry";
import { todoEntry } from "./todo/TodoAppEntry";

/** Every plugin this build ships. Each plugin's UI task adds its entry here. */
export const PLUGINS: readonly AppEntry[] = [expensesEntry, habitsEntry, journalEntry, notesEntry, remindersEntry, shoppingEntry, todoEntry];
