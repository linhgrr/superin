import { PARAMS_ARG, appIdOfRoute, decodeParams } from "@/platform/routes";
import { TABS, type TabRoute } from "./CapsuleTabBar";

/** What a hash route shows: a tab root, a pushed shell detail, or a bundled plugin. */
export type Screen =
  | { kind: "tab"; tab: TabRoute }
  | { kind: "detail"; name: "activity" | "billing" }
  | { kind: "plugin"; appId: string; params: Record<string, string> };

/** The tab a pushed detail belongs to (MainActivity's DETAIL_TABS); null keeps the tab it was opened from. */
export const DETAIL_TABS: Readonly<Record<"activity" | "billing", TabRoute | null>> = { activity: "apps", billing: null };

const isDetail = (path: string): path is "activity" | "billing" => Object.hasOwn(DETAIL_TABS, path);

/** An unknown route renders the Chat tab. */
export function screenOf(route: string): Screen {
  const [path, query] = route.split("?");
  const tab = TABS.find((t) => t.route === path)?.route;
  if (tab) return { kind: "tab", tab };
  if (isDetail(path)) return { kind: "detail", name: path };
  const appId = appIdOfRoute(route);
  if (appId) return { kind: "plugin", appId, params: decodeParams(new URLSearchParams(query).get(PARAMS_ARG)) };
  return { kind: "tab", tab: "chat" };
}

/**
 * The lit tab, as MainActivity's back-stack rule: a tab lights itself, a detail its DETAIL_TABS entry,
 * and anything else the tab it was opened from — so Activity keeps My apps lit.
 */
export function litTab(screen: Screen, lastTab: TabRoute): TabRoute {
  if (screen.kind === "tab") return screen.tab;
  if (screen.kind === "detail") return DETAIL_TABS[screen.name] ?? lastTab;
  return lastTab;
}

/**
 * A notification for the plugin already on screen (Plan 4 final review #6): it opens afresh, so its data is read
 * again. `navigate` de-duplicates the same route, so the Shell remounts it instead. A tab never reopens: Chat's draft
 * lives in its screen. A push names only Chat or a plugin.
 */
export const reopensInPlace = (route: string, current: string): boolean =>
  route === current && screenOf(route).kind === "plugin";
