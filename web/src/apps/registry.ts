import type { AppEntry } from "@/platform/AppEntry";
import { notesEntry } from "./notes/NotesAppEntry";
import { shoppingEntry } from "./shopping/ShoppingAppEntry";
import { todoEntry } from "./todo/TodoAppEntry";

/** Every plugin this build ships. Each plugin's UI task adds its entry here. */
export const PLUGINS: readonly AppEntry[] = [notesEntry, shoppingEntry, todoEntry];
