import type { Bundled } from "@/platform/AppEntry";
import type { StoreAppOut } from "./storeApi";

/** The app whose sheet is on screen, or null: gone from the catalogue or the build leaves no sheet (AppDetailSheetHost.kt). */
export const shownDetail = (detailsFor: string | null, apps: readonly StoreAppOut[], bundled: Bundled): string | null =>
  detailsFor !== null && apps.some((a) => a.id === detailsFor) && Object.hasOwn(bundled, detailsFor) ? detailsFor : null;

/**
 * The switch's effective state: a pref of on still reads off while the OS permission is denied,
 * matching the My apps status, so a single tap tries to enable (where `NotificationsController.setEnabled` asks for the permission).
 */
export const notificationSwitchOn = (pref: boolean | undefined, osAllowed: boolean): boolean => (pref ?? true) && osAllowed;
