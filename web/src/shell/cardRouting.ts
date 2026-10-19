import { routeOf } from "@/platform/routes";
import type { ChatCard } from "./chat/chatLogic";

/**
 * The route a card opens, or null when it must not be tappable (CardRouting.kt).
 *
 * 1. Bundled is structural, checked unconditionally: a build has a destination only for what it bundles.
 * 2. Entitlement is the product rule, applied only once bundled holds and only when known; null
 *    `entitledAppIds` (catalogue not loaded) falls back to bundled.
 */
export function routeForCard(
  card: ChatCard,
  entitledAppIds: ReadonlySet<string> | null,
  bundledAppIds: ReadonlySet<string>,
): string | null {
  if (routeForApp(card.app_id, bundledAppIds) === null) return null;
  if (entitledAppIds !== null && !entitledAppIds.has(card.app_id)) return null;
  return routeOf(card.app_id, card.params ?? {});
}

/** An installed app's destination, or null when this build does not ship it. No entitlement, deliberately. */
export const routeForApp = (appId: string, bundledAppIds: ReadonlySet<string>): string | null =>
  bundledAppIds.has(appId) ? routeOf(appId) : null;
