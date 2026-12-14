"use client";
import { useCallback, useEffect, useEffectEvent, useId, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { Bundled } from "@/platform/AppEntry";
import { accentOf, appIconOf, appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { useOsNotificationsAllowed } from "@/platform/notificationPermission";
import type { ScreenState } from "@/platform/screenState";
import { AppTile } from "@/platform/ui/AppTile";
import { CircleButton } from "@/platform/ui/CircleButton";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { appPose, Mascot } from "@/platform/ui/Mascot";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, itemMotion, rowMotion } from "@/platform/ui/motion";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { Sheet, SheetClose } from "@/platform/ui/Sheet";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { StatusPill } from "@/platform/ui/StatusPill";
import { SwitchRow } from "@/platform/ui/Switch";
import { latestActivity, useActivityState, type ActivityController } from "../activity/ActivityController";
import type { ActivityOut } from "../activity/activityApi";
import { BUNDLED_BY_ID } from "../bundled";
import { doneStepText } from "../chat/presentation";
import { pushOffered, usePushStatus, type Push } from "../push/push";
import { AppDetailSheetHost, useDetailSheet } from "./AppDetailSheet";
import { gridRows, installedCardTap, suggestedApps, appGridColumns } from "./appsLayout";
import { notificationSwitchOn, offeredPrefs } from "./detail";
import { useNotificationPrefs, type NotificationsController } from "./NotificationsController";
import type { StoreAppOut } from "./storeApi";
import { useStoreState, type StoreController } from "./StoreController";
import { StoreAppRow } from "./StoreAppRow";
import { appStatus, installedApps, type AppStatus, type StoreContent } from "./storeLogic";
import { UninstallConfirm } from "./UninstallConfirm";

/**
 * The My apps tab's integration half (AppsScreen.kt AppsRoute). Over the same StoreController as the
 * Store tab: two views of one catalogue, so an install in one shows in the other without asking. It
 * hosts the detail sheet as StoreRoute does.
 */
export function AppsRoute({
  store,
  notifications,
  push,
  activity,
  onOpenApp,
  onOpenActivity,
  onBrowseStore,
  onPrompt,
  onSheetShown,
  onOpenBilling,
  bundled = BUNDLED_BY_ID,
}: {
  store: StoreController;
  notifications: NotificationsController;
  push: Push;
  activity: ActivityController;
  onOpenApp: (appId: string) => void;
  onOpenActivity: () => void;
  onBrowseStore: () => void;
  onPrompt: (text: string, sendNow: boolean) => void;
  onSheetShown: (appId: string | null) => void;
  onOpenBilling: () => void;
  /** The plugins this build ships; previews pass their own. */
  bundled?: Bundled;
}) {
  const state = useStoreState(store);
  // Ruling P4-4: where push cannot be asked for, no app has a switch, and none reads "Notifications off".
  const offered = pushOffered(usePushStatus(push));
  const prefs = offeredPrefs(useNotificationPrefs(notifications), offered);
  const latest = latestActivity(useActivityState(activity));
  // The user flips it in Settings, so it is re-read on every return to the page.
  const osAllowed = useOsNotificationsAllowed();
  useEffect(() => {
    notifications.refreshIfUnloaded();
  }, [notifications]);
  // Fresh on every entry (R5-5). Only data with a row shows the strip, so a failed or empty feed
  // leaves the tab exactly as it was (R5-6).
  useEffect(() => {
    activity.refresh();
  }, [activity]);
  const detail = useDetailSheet({ store, notifications, push, bundled, onOpenApp, onPrompt, onSheetShown, onOpenBilling });
  // Only the open sheet's tile pops here. A Suggested row has already left by the time the install is
  // announced (the catalogue is written first), so a key taken with no sheet up would never be cleared,
  // and would pop that app's sheet, or its row back after a Remove, long after the install.
  const [popping, setPopping] = useState<string | null>(null);
  const onInstalled = useEffectEvent((id: string) => {
    if (detail.sheetOpen) setPopping(id);
  });
  useEffect(() => store.onInstalled(onInstalled), [store]);
  return (
    <>
      <AppsScreen
        state={state}
        bundled={bundled}
        sheetOpen={detail.sheetOpen}
        prefs={prefs}
        osNotificationsAllowed={osAllowed || !offered}
        latestActivity={latest}
        onRefresh={() => {
          store.refresh();
          activity.refresh();
        }}
        // Also a locked card's tap, on an app already installed: the server re-checks entitlement on
        // every install, so this asks it the one question the tap means. premium_required opens the
        // paywall; an entitled answer (subscribed elsewhere since) simply unlocks the card.
        onInstall={(id) => store.install(id)}
        onUninstall={(id) => store.uninstall(id)}
        onErrorShown={() => store.errorShown()}
        onToggleNotifications={(id, enabled) => notifications.setEnabled(id, enabled)}
        onOpenApp={onOpenApp}
        onBrowseStore={onBrowseStore}
        onDetails={detail.open}
        onOpenActivity={onOpenActivity}
      />
      <AppDetailSheetHost {...detail.hostProps} popping={popping} onPopped={() => setPopping(null)} />
    </>
  );
}

/**
 * @param bundled app id to that plugin's AppEntry. An installed app absent from it has no destination
 *   in this build, so its card cannot open and says to update instead.
 * @param prefs the server's per-app proactive switches; an app absent from it has no switch.
 * @param osNotificationsAllowed the OS-level switch, for the status line and the menu's switch.
 * @param onInstall Suggested's Install, and a locked card's tap. This tab lists every installed app,
 *   not the launchable subset, so a lapsed premium install stays here to be removed; its tap offers
 *   the way out of being locked instead.
 */
export function AppsScreen({
  state,
  bundled,
  sheetOpen,
  prefs,
  osNotificationsAllowed,
  latestActivity,
  onRefresh,
  onInstall,
  onUninstall,
  onErrorShown,
  onToggleNotifications,
  onOpenApp,
  onBrowseStore,
  onDetails,
  onOpenActivity,
}: {
  state: ScreenState<StoreContent>;
  bundled: Bundled;
  /** The detail sheet is up and shows the error inline, so the snackbar would only run out unseen under it. */
  sheetOpen: boolean;
  prefs: Readonly<Record<string, boolean>>;
  osNotificationsAllowed: boolean;
  latestActivity: ActivityOut | null;
  onRefresh: () => void;
  onInstall: (appId: string) => void;
  onUninstall: (appId: string) => void;
  onErrorShown: () => void;
  onToggleNotifications: (appId: string, enabled: boolean) => void;
  onOpenApp: (appId: string) => void;
  onBrowseStore: () => void;
  onDetails: (appId: string) => void;
  onOpenActivity: () => void;
}) {
  const { t } = useT();
  // The Screen's own state: which card's menu is up, and which app the Remove confirm asks about.
  const [menuFor, setMenuFor] = useState<string | null>(null);
  const [confirmFor, setConfirmFor] = useState<string | null>(null);
  const data = state.kind === "data" ? state : null;
  const apps = data?.value.apps ?? [];
  const menuApp = apps.find((a) => a.id === menuFor && a.installed);
  const confirmApp = apps.find((a) => a.id === confirmFor && a.installed);
  const nameOf = (app: StoreAppOut) => appNameOf(app.id, bundled, app.name, t);

  // A failed uninstall is a plain message over the grid it failed on.
  useErrorSnackbar({
    error: sheetOpen ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: onRefresh,
    onErrorShown,
  });

  return (
    <div className="flex flex-1 flex-col">
      {/* The floating "+", level with the large title, opens the Store. Outside ScreenContent so it
          does not blink through a load or an error. */}
      <div className="tab-action pointer-events-none sticky top-[max(16px,env(safe-area-inset-top))] z-20 flex h-0 justify-end px-4">
        <CircleButton label={t("apps_action_browse_store")} onClick={onBrowseStore}>
          <Icon name="superin_ic_add" />
        </CircleButton>
      </div>
      <ScreenContent state={state} onRetry={onRefresh} title={t("apps_title")} inlineError={false}>
        {(content) => (
          <AppsData
            content={content}
            refreshing={data?.refreshing === true}
            bundled={bundled}
            prefs={prefs}
            osNotificationsAllowed={osNotificationsAllowed}
            latestActivity={latestActivity}
            onRefresh={onRefresh}
            onInstall={onInstall}
            onOpenApp={onOpenApp}
            onBrowseStore={onBrowseStore}
            onDetails={onDetails}
            onOpenActivity={onOpenActivity}
            onOptions={setMenuFor}
          />
        )}
      </ScreenContent>
      {menuApp && (
        <AppMenuSheet
          // Keyed: another app's menu starts afresh, not mid-leave.
          key={menuApp.id}
          name={nameOf(menuApp)}
          canShowDetails={Object.hasOwn(bundled, menuApp.id)}
          notificationsEnabled={Object.hasOwn(prefs, menuApp.id) ? prefs[menuApp.id] : undefined}
          osNotificationsAllowed={osNotificationsAllowed}
          onDetails={() => onDetails(menuApp.id)}
          onToggleNotifications={(enabled) => onToggleNotifications(menuApp.id, enabled)}
          onUninstall={() => setConfirmFor(menuApp.id)}
          onDismiss={() => setMenuFor(null)}
        />
      )}
      {/* Asks first: one mis-tap in a menu should not remove an app. */}
      <UninstallConfirm
        open={confirmApp !== undefined}
        appName={confirmApp ? nameOf(confirmApp) : ""}
        onConfirm={() => {
          setConfirmFor(null);
          if (confirmApp) onUninstall(confirmApp.id);
        }}
        onCancel={() => setConfirmFor(null)}
      />
    </div>
  );
}

function AppsData({
  content,
  refreshing,
  bundled,
  prefs,
  osNotificationsAllowed,
  latestActivity,
  onRefresh,
  onInstall,
  onOpenApp,
  onBrowseStore,
  onDetails,
  onOpenActivity,
  onOptions,
}: {
  content: StoreContent;
  refreshing: boolean;
  bundled: Bundled;
  prefs: Readonly<Record<string, boolean>>;
  osNotificationsAllowed: boolean;
  latestActivity: ActivityOut | null;
  onRefresh: () => void;
  onInstall: (appId: string) => void;
  onOpenApp: (appId: string) => void;
  onBrowseStore: () => void;
  onDetails: (appId: string) => void;
  onOpenActivity: () => void;
  onOptions: (appId: string) => void;
}) {
  const { t } = useT();
  // Every installed app, locked ones included: this tab owns Remove, and an app that vanished from it
  // the day a subscription lapsed would be an app nothing can remove.
  const installed = installedApps(content);
  const suggested = suggestedApps(content.apps, bundled);
  // BoxWithConstraints: the columns follow the list's own width.
  const [width, setWidth] = useState(0);
  const measure = useCallback((el: HTMLDivElement | null) => {
    if (!el) return;
    const observer = new ResizeObserver(([e]) => setWidth(e.contentRect.width));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  const columns = appGridColumns(width, installed.length);
  const empty = installed.length === 0;
  return (
    // flex-1: an empty tab is exactly where a user pulls to check whether an install landed, so the
    // whole height takes the pull, not only the empty state's own box.
    <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
      <div ref={measure} className="relative flex flex-col">
        <AnimatePresence initial={false} mode="popLayout">
          <motion.div key="title" {...itemMotion}>
            <LargeTitle>{t("apps_title")}</LargeTitle>
          </motion.div>
          {empty && (
            <motion.div key="empty" {...itemMotion}>
              <IllustratedState
                pose="present"
                title={t("apps_empty_title")}
                body={t("apps_empty_body")}
                action={{ label: t("apps_action_browse_store"), onClick: onBrowseStore }}
              />
            </motion.div>
          )}
          {!empty && latestActivity && (
            <motion.div key="activity" {...itemMotion} className="mb-3">
              <RecentActivityRow latest={latestActivity} bundled={bundled} apps={content.apps} onClick={onOpenActivity} />
            </motion.div>
          )}
          {!empty &&
            gridRows(installed, columns).map((row) => (
              <motion.div
                key={row[0] === "add" ? "add-row" : `row-${row[0].id}`}
                {...itemMotion}
                // Equal tracks keep installed tiles aligned. A lone Add more becomes a full-width action.
                className="mx-4 mb-3 grid gap-3"
                style={{ gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))` }}
              >
                <AnimatePresence initial={false} mode="popLayout">
                  {row.map((cell) => (
                    <motion.div key={cell === "add" ? "add" : cell.id} {...itemMotion} className="flex flex-col only:col-span-full">
                      {cell === "add" ? (
                        <AddMoreTile compact={row.length === 1} onClick={onBrowseStore} />
                      ) : (
                        <InstalledAppCard
                          app={cell}
                          bundled={bundled}
                          status={appStatus(cell, Object.hasOwn(prefs, cell.id) ? prefs[cell.id] : undefined, osNotificationsAllowed)}
                          busy={content.pending.has(cell.id)}
                          onOpen={() => onOpenApp(cell.id)}
                          onUpgrade={() => onInstall(cell.id)}
                          onOptions={() => onOptions(cell.id)}
                        />
                      )}
                    </motion.div>
                  ))}
                </AnimatePresence>
              </motion.div>
            ))}
          {!empty && suggested.length > 0 && (
            <motion.div key="suggested-title" {...itemMotion}>
              <SectionHeader>{t("apps_suggested")}</SectionHeader>
            </motion.div>
          )}
          {!empty && suggested.length > 0 && (
            <motion.div key="suggested" {...itemMotion}>
              <InsetGroup className="relative">
                <AnimatePresence initial={false} mode="popLayout">
                  {suggested.map((app, i) => (
                    <motion.div key={app.id} {...rowMotion}>
                      <StoreAppRow
                        app={app}
                        bundled={bundled}
                        separator={i > 0}
                        busy={content.pending.has(app.id)}
                        onOpenDetails={() => onDetails(app.id)}
                        onAction={() => onInstall(app.id)}
                      />
                    </motion.div>
                  ))}
                </AnimatePresence>
              </InsetGroup>
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    </PullToRefresh>
  );
}

/**
 * The Recent activity row above the tiles: the newest event (its card's title, or what was done when
 * it left no card) and a chevron. The whole row is one button and opens Activity.
 */
function RecentActivityRow({ latest, bundled, apps, onClick }: {
  latest: ActivityOut;
  bundled: Bundled;
  apps: readonly StoreAppOut[];
  onClick: () => void;
}) {
  const { t } = useT();
  const emoji = apps.find((a) => a.id === latest.app_id)?.icon;
  return (
    <InsetGroup>
      <button
        type="button"
        onClick={onClick}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-3 text-start transition-colors duration-200 active:bg-hairline"
      >
        <AppTile icon={appIconOf(latest.app_id, bundled, emoji)} accent={accentOf(latest.app_id, bundled)} size={32} />
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="text-label-medium text-label2">{t("apps_recent_activity")}</span>
          {/* wait: a newer event's text replaces the old one without the two overlapping. */}
          <AnimatePresence mode="wait" initial={false}>
            <motion.span
              key={latest.id}
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={fast}
              className="truncate text-title-medium text-label"
            >
              {latest.card?.title ?? doneStepText(latest.tool, bundled, apps, t)}
            </motion.span>
          </AnimatePresence>
        </span>
        <Icon name="superin_ic_chevron_right" className="shrink-0 text-label2" />
      </button>
    </InsetGroup>
  );
}

/** The grid's last cell, a dashed outline: the Store keeps growing, so there is always more to add. */
function AddMoreTile({ compact, onClick }: { compact: boolean; onClick: () => void }) {
  const { t } = useT();
  return (
    <button
      type="button"
      onClick={onClick}
      className={`flex flex-1 items-center justify-center gap-2 border border-dashed border-outline text-tint transition-colors hover:bg-tint-soft active:bg-hairline ${
        compact ? "min-h-12 rounded-md" : "min-h-37 flex-col rounded-lg p-4"
      }`}
    >
      <span aria-hidden className={compact ? "flex" : "grid size-10 place-items-center rounded-md bg-tint-soft"}>
        <Icon name="superin_ic_add" />
      </span>
      <span className="text-label-large tracking-normal">{t("apps_add_more")}</span>
    </button>
  );
}

/**
 * One installed app. The tap follows installedCardTap: open, upgrade, or nothing when this build has no
 * code for the app. Dropped rather than disabled then, since a disabled card reads as "try again
 * later", and the card says to update instead. Remove stays in the menu either way: the card exists so
 * that a lapsed subscription leaves something the user can still act on.
 */
function InstalledAppCard({ app, bundled, status, busy, onOpen, onUpgrade, onOptions }: {
  app: StoreAppOut;
  bundled: Bundled;
  status: AppStatus;
  busy: boolean;
  onOpen: () => void;
  onUpgrade: () => void;
  onOptions: () => void;
}) {
  const { t } = useT();
  const nameId = useId();
  const isBundled = Object.hasOwn(bundled, app.id);
  const pose = appPose(app.id);
  const tap = installedCardTap(app, isBundled);
  const name = appNameOf(app.id, bundled, app.name, t);
  return (
    <div
      className={`app-tile paper-card relative flex min-h-37 flex-1 flex-col gap-1 rounded-lg bg-card p-3 transition-opacity sm:p-4 duration-200 ${busy ? "opacity-60" : ""}`}
    >
      {/* Under the "…" circle, over the rest: the card's tap opens the app or the paywall, and says which.
          Disabled while busy, so it offers no click either. */}
      {tap && (
        <button
          type="button"
          aria-label={t(tap === "open" ? "action_open" : "action_upgrade")}
          aria-describedby={nameId}
          disabled={busy}
          onClick={tap === "open" ? onOpen : onUpgrade}
          className="absolute inset-0 rounded-lg transition-colors duration-200 active:bg-hairline"
        />
      )}
      <div className="flex items-start justify-between">
        {pose ? (
          <span className="pointer-events-none flex"><Mascot pose={pose} size={68} /></span>
        ) : (
          <AppTile icon={appIconOf(app.id, bundled, app.icon)} accent={accentOf(app.id, bundled)} size={48} />
        )}
        {/* The 32px menu in a 44px target: it opens the menu, never the app. */}
        <button
          type="button"
          aria-label={t("cd_app_options", name)}
          onClick={onOptions}
          className="app-menu relative z-10 grid size-11 place-items-center rounded-md transition-opacity duration-200 active:opacity-60"
        >
          <span className="grid size-8 place-items-center rounded-xs hover:bg-gray-fill text-label2">
            <Icon name="superin_ic_more_horiz" size={18} />
          </span>
        </button>
      </div>
      <span id={nameId} className="line-clamp-2 pt-1 text-title-medium text-label">{name}</span>
      {isBundled ? <AppStatusLine status={status} /> : <span className="text-body-small text-label2">{t("store_needs_update")}</span>}
    </div>
  );
}

/**
 * The card's one honest status: a green dot and Active, a muted bell and Notifications off, or the
 * attention pill when Premium ended, the one the user can fix. The word carries the meaning.
 */
function AppStatusLine({ status }: { status: AppStatus }) {
  const { t } = useT();
  return (
    <AnimatePresence mode="wait" initial={false}>
      <motion.div key={status} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast} className="flex min-w-0">
        {status === "premiumEnded" ? (
          <StatusPill text={t("apps_status_premium_ended")} tone="attention" />
        ) : (
          <span className="flex min-w-0 items-center gap-1">
            {status === "active" ? (
              <span aria-hidden className="size-2 shrink-0 rounded-full bg-active-dot" />
            ) : (
              <Icon name="superin_ic_notifications_off" size={14} className="shrink-0 text-label2" />
            )}
            <span className="truncate whitespace-nowrap text-label-medium text-label2">
              {t(status === "active" ? "apps_status_active" : "apps_status_notifications_off")}
            </span>
          </span>
        )}
      </motion.div>
    </AnimatePresence>
  );
}

/**
 * A card's options (the Android dropdown, as an iOS action sheet). Details and Remove leave through the
 * sheet's own slide-out and only then act, so the detail sheet or the confirm opens over a sheet that
 * has gone. The notification row toggles in place and the sheet stays.
 *
 * @param canShowDetails the detail sheet describes what a bundled app gives Superin; there is nothing
 *   to describe for one this build has no code for.
 * @param notificationsEnabled this app's server pref, undefined when it has no switch.
 */
export function AppMenuSheet({
  name,
  canShowDetails,
  notificationsEnabled,
  osNotificationsAllowed,
  onDetails,
  onToggleNotifications,
  onUninstall,
  onDismiss,
}: {
  name: string;
  canShowDetails: boolean;
  notificationsEnabled: boolean | undefined;
  osNotificationsAllowed: boolean;
  onDetails(): void;
  onToggleNotifications(enabled: boolean): void;
  /** Asks to remove: the caller confirms first. */
  onUninstall(): void;
  onDismiss(): void;
}) {
  const { t } = useT();
  const [open, setOpen] = useState(true);
  const close = useRef<HTMLButtonElement>(null);
  // The effect taking the sheet away, run once it has slid out; set means leaving, so a second tap
  // while it slides does nothing.
  const leaving = useRef<(() => void) | null>(null);
  const slideAway = (effect: () => void) => {
    if (leaving.current) return;
    leaving.current = effect;
    close.current?.click();
  };
  // The effective state, as the card's status reads it: a pref of on still reads off while the OS
  // permission is denied, so one tap tries to enable.
  const on = notificationSwitchOn(notificationsEnabled, osNotificationsAllowed);
  return (
    <Sheet
      open={open}
      onOpenChange={setOpen}
      onClosed={() => {
        onDismiss();
        leaving.current?.();
      }}
      title={name}
    >
      <SheetClose ref={close} hidden />
      <div className="mb-2 overflow-hidden rounded-lg bg-card">
        {canShowDetails && <InsetRow title={t("apps_action_details")} onClick={() => slideAway(onDetails)} />}
        {notificationsEnabled !== undefined && (
          <div className="relative">
            {canShowDetails && <Separator />}
            <SwitchRow label={t("apps_proactive_notifications")} checked={on} onChange={onToggleNotifications} />
          </div>
        )}
        <InsetRow
          separator={canShowDetails || notificationsEnabled !== undefined}
          leading={<Icon name="superin_ic_delete" className="shrink-0 text-red" />}
          title={t("action_uninstall")}
          tone="red"
          onClick={() => slideAway(onUninstall)}
        />
      </div>
    </Sheet>
  );
}
