import type { AppEntry, Bundled } from "@/platform/AppEntry";

// Lives in the shell: this list will import @/apps/*, and platform/ must never import a plugin.
export const BUNDLED: readonly AppEntry[] = [];

/** BUNDLED by app id: the shape stepLabel and a card's lookup take. */
export const BUNDLED_BY_ID: Bundled = Object.fromEntries(BUNDLED.map((e) => [e.appId, e]));
