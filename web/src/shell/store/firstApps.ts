import type { ScreenState } from "@/platform/screenState";
import type { StoreAppOut } from "./storeApi";
import { installedApps, type StoreContent } from "./storeLogic";

const STARTER_APPS: ReadonlySet<string> = new Set(["todo", "reminders"]);

/** A premium app the user is not entitled to can be seen but not picked. */
export const selectable = (app: StoreAppOut): boolean => !app.premium || app.entitled === true;

/** The free bundled apps among the starter pair, which the offer opens with already ticked (FirstAppsScreen.kt). */
export const firstAppsDefaults = (apps: readonly StoreAppOut[], bundledIds: ReadonlySet<string>): Set<string> =>
  new Set(apps.filter((a) => bundledIds.has(a.id) && STARTER_APPS.has(a.id) && selectable(a)).map((a) => a.id));

/**
 * Only an account with nothing installed is offered a first pick (spec §6); anything else -- a returning
 * account, a failed catalogue, a build bundling nothing the server lists -- goes on. Never once started:
 * Start's own installs flip `installed` at once.
 */
export const firstAppsHandOver = (state: ScreenState<StoreContent>, offerCount: number, started: boolean): boolean =>
  !started &&
  (state.kind === "error" || (state.kind === "data" && (installedApps(state.value).length > 0 || offerCount === 0)));
