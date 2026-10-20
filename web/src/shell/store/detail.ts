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

const NO_PREFS: Readonly<Record<string, boolean>> = {};

/**
 * The prefs the notification switches show: none where push cannot be asked for (Ruling P4-4: no Firebase values,
 * or a browser tab), since an app absent from the prefs has no switch. A switch there would do nothing.
 */
export const offeredPrefs = (prefs: Readonly<Record<string, boolean>>, offered: boolean): Readonly<Record<string, boolean>> =>
  offered ? prefs : NO_PREFS;
