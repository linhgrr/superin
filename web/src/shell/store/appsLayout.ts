import type { Bundled } from "@/platform/AppEntry";
import type { StoreAppOut } from "./storeApi";

const TILE_MIN = 148;
const GAP = 12;
const MARGIN = 16;

/** As many 148px tiles as fit across, never fewer than two: two on every phone (spec §3). */
export const tileColumns = (widthPx: number): number =>
  Math.max(2, Math.floor((widthPx - MARGIN * 2 + GAP) / (TILE_MIN + GAP)));

/** Balance the last row with its neighbours, including the Add more tile. */
export function appGridColumns(widthPx: number, installedCount: number): number {
  const capacity = tileColumns(widthPx);
  const cells = installedCount + 1;
  if (cells <= capacity) return capacity;
  return Math.max(2, Math.ceil(cells / Math.ceil(cells / capacity)));
}

/** The grid's rows: every item, then the Add more tile as the last cell, `columns` to a row. */
export function gridRows<T>(items: readonly T[], columns: number): (T | "add")[][] {
  const cells: (T | "add")[] = [...items, "add"];
  const rows: (T | "add")[][] = [];
  for (let i = 0; i < cells.length; i += columns) rows.push(cells.slice(i, i + columns));
  return rows;
}

/**
 * What an installed card's tap does. null: no destination in this build, so the card is inert and
 * says to update. Otherwise entitlement decides, and the server is its authority: "upgrade" asks it
 * again through Install, whose premium_required opens the paywall.
 */
export const installedCardTap = (app: StoreAppOut, bundled: boolean): "open" | "upgrade" | null =>
  !bundled ? null : app.entitled === true ? "open" : "upgrade";

/** Apps not yet installed that this build can run, in catalogue order (spec §3's Suggested). */
export const suggestedApps = (apps: readonly StoreAppOut[], bundled: Bundled): StoreAppOut[] =>
  apps.filter((a) => !a.installed && Object.hasOwn(bundled, a.id));
