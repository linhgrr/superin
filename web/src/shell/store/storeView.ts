import type { Bundled } from "@/platform/AppEntry";
import { appNameOf } from "@/platform/appIdentity";
import { matchesQuery } from "./search";
import type { StoreAppOut } from "./storeApi";

export type StoreSegment = "all" | "installed";

/**
 * The first catalogue app this build bundles and the user has not installed (spec §3), or null.
 * Uninstalled only, so its action is always Install: the spec's Upgrade case cannot occur here.
 */
export const featuredApp = (apps: readonly StoreAppOut[], bundled: Bundled): StoreAppOut | null =>
  apps.find((a) => !a.installed && Object.hasOwn(bundled, a.id)) ?? null;

/**
 * The rows the Store lists: the segment first, then the query against the name and, for an app this
 * build bundles, its description (an unbundled one has no description to read).
 */
export function visibleStoreApps(
  apps: readonly StoreAppOut[],
  segment: StoreSegment,
  query: string,
  bundled: Bundled,
  t: (key: string) => string,
): StoreAppOut[] {
  const inSegment = segment === "installed" ? apps.filter((a) => a.installed) : apps;
  return inSegment.filter((a) => {
    const entry = Object.hasOwn(bundled, a.id) ? bundled[a.id] : undefined;
    return matchesQuery(query, appNameOf(a.id, bundled, a.name, t), entry && t(entry.descriptionKey));
  });
}

/** Nothing to list: a search with no match, or Installed before the first install. A string key, or null. */
export function storeEmptyText(segment: StoreSegment, query: string, visibleCount: number): string | null {
  if (visibleCount > 0) return null;
  if (query.trim() !== "") return "store_search_empty";
  return segment === "installed" ? "store_installed_empty" : null;
}
