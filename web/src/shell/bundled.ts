import { PLUGINS } from "@/apps/registry";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { validateEntries } from "@/platform/routes";

// Lives in the shell: this list imports @/apps, and platform/ must never import a plugin.
export const BUNDLED: readonly AppEntry[] = validateEntries(PLUGINS);

/** BUNDLED by app id: the shape stepLabel and a card's lookup take. */
export const BUNDLED_BY_ID: Bundled = Object.fromEntries(BUNDLED.map((e) => [e.appId, e]));
