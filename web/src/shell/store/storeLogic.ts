import type { ScreenState } from "@/platform/screenState";
import type { StoreAppOut } from "./storeApi";

/**
 * `pending`: app ids with an install/uninstall in flight, so the row's button can disable itself.
 * Inside the payload rather than beside it: the screen needs the list and the in-flight set to agree,
 * and one value is the only way to promise that (StoreViewModel.kt).
 */
export type StoreContent = { apps: StoreAppOut[]; pending: ReadonlySet<string> };

/**
 * Every app this user has installed, locked ones included. The *management* set, deliberately wider
 * than the entitled one: a lapsed premium install keeps its row, and an app that vanished from the one
 * tab that can uninstall it would be an app the user cannot get rid of.
 */
export const installedApps = (c: StoreContent): StoreAppOut[] => c.apps.filter((a) => a.installed);

/**
 * The installed apps the user may open right now, or null when that is not known yet. Loading and
 * Error are both null, never []: "the Store has not answered" and "installed nothing" are different
 * facts, and routeForCard's entitledAppIds relies on telling them apart.
 */
export const entitledApps = (state: ScreenState<StoreContent>): StoreAppOut[] | null =>
  state.kind === "data" ? installedApps(state.value).filter((a) => a.entitled === true) : null;

/**
 * The whole catalogue, or [] while the first load is in flight or has failed. Empty and not null,
 * deliberately the opposite of entitledApps: the Chat tab looks a card's app up by id for a name and
 * an icon, and "no answer yet" and "no such row" are the same answer to that question.
 */
export const catalogueApps = (state: ScreenState<StoreContent>): StoreAppOut[] =>
  state.kind === "data" ? state.value.apps : [];

const NONE: ReadonlySet<string> = new Set();

/** The ids with an install or uninstall in flight; empty off data. */
export const pendingOf = (state: ScreenState<StoreContent>): ReadonlySet<string> =>
  state.kind === "data" ? state.value.pending : NONE;

export type StoreAction = "install" | "open" | "upgrade";

/**
 * The one rule the Store card, the detail sheet and the chat suggestion card share for what an app's
 * primary button does (StoreAction.kt). null: this build does not bundle the app, so nothing to offer.
 */
export function storeAction(app: StoreAppOut, bundled: boolean): StoreAction | null {
  if (!bundled) return null;
  if (app.installed && app.entitled === true) return "open";
  if (app.installed) return "upgrade";
  return "install";
}

export type AppStatus = "active" | "notificationsOff" | "premiumEnded";

/**
 * The one honest status line per installed app (AppStatus.kt, spec §4.2). Lapsed entitlement outranks
 * a muted app: it is the one the user can fix, and it explains why nothing else works.
 * `notificationsEnabled` is this app's server pref, undefined when unknown or absent.
 */
export function appStatus(app: StoreAppOut, notificationsEnabled: boolean | undefined, osAllowed: boolean): AppStatus {
  if (app.installed && app.entitled !== true) return "premiumEnded";
  if (app.notifications === true && (notificationsEnabled === false || !osAllowed)) return "notificationsOff";
  return "active";
}
