"use client";
import { useEffect, useRef, useState, type ComponentProps } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { appIconOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { useOsNotificationsAllowed } from "@/platform/notificationPermission";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { fast } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { Sheet, SheetClose } from "@/platform/ui/Sheet";
import { PremiumPill } from "@/platform/ui/StatusPill";
import { SwitchRow } from "@/platform/ui/Switch";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { pushOffered, usePushStatus, type Push } from "../push/push";
import { notificationSwitchOn, offeredPrefs, shownDetail } from "./detail";
import { PoppingAppTile } from "./InstallMoment";
import { useNotificationPrefs, type NotificationsController } from "./NotificationsController";
import { StoreActionButton } from "./StoreActionButton";
import type { StoreAppOut } from "./storeApi";
import { useStoreState, type StoreController } from "./StoreController";
import { storeAction, type StoreAction } from "./storeLogic";
import { UninstallConfirm } from "./UninstallConfirm";

const NONE: ReadonlySet<string> = new Set();

/**
 * The detail sheet's Route-level owner, shared by the Store and My apps tabs: which app it is open for,
 * and the controller reads and calls behind it. The Route renders `<AppDetailSheetHost {...hostProps} />`,
 * opens it with `open(appId)`, and hands `sheetOpen` to its Screen, whose snackbar steps aside for it.
 *
 * @param onOpenBilling an Install refused with premium_required while the sheet is up: the sheet slides
 *   away first and this runs once it is gone, so billing never unmounts it mid-air. With no sheet up the
 *   Shell opens billing itself.
 */
export function useDetailSheet({ store, notifications, push, bundled, onOpenApp, onPrompt, onSheetShown, onOpenBilling }: {
  store: StoreController;
  notifications: NotificationsController;
  push: Push;
  bundled: Bundled;
  onOpenApp(appId: string): void;
  onPrompt(text: string, sendNow: boolean): void;
  onSheetShown(appId: string | null): void;
  onOpenBilling(): void;
}): { sheetOpen: boolean; open(appId: string): void; hostProps: ComponentProps<typeof AppDetailSheetHost> } {
  const state = useStoreState(store);
  const prefs = offeredPrefs(useNotificationPrefs(notifications), pushOffered(usePushStatus(push)));
  const [detailsFor, setDetailsFor] = useState<string | null>(null);
  const data = state.kind === "data" ? state : null;
  const apps = data?.value.apps ?? [];
  const sheetOpen = shownDetail(detailsFor, apps, bundled) !== null;
  const reloadFailed = data?.reloadFailed === true;
  const [leaveWith, setLeaveWith] = useState<(() => void) | null>(null);
  // A sheet gone without its own close (the app left the catalogue) never reaches onDismiss: the next
  // sheet must not inherit the hand-off and leave at once.
  if (!sheetOpen && leaveWith !== null) setLeaveWith(null);
  useEffect(() => (sheetOpen ? store.onOpenBilling(() => setLeaveWith(() => onOpenBilling)) : undefined), [sheetOpen, store, onOpenBilling]);
  return {
    sheetOpen,
    open: setDetailsFor,
    hostProps: {
      detailsFor,
      apps,
      pending: data?.value.pending ?? NONE,
      bundled,
      prefs,
      onOpenApp,
      onInstall: (id) => store.install(id),
      onUninstall: (id) => store.uninstall(id),
      onToggleNotifications: (id, enabled) => notifications.setEnabled(id, enabled),
      onPrompt,
      onSheetShown,
      // A failed reload is not a failed tap: it keeps the screen's snackbar, Retry and all.
      error: sheetOpen && !reloadFailed ? data?.error : undefined,
      reloadFailed,
      onErrorShown: () => store.errorShown(),
      leaveWith,
      onDismiss: () => {
        setDetailsFor(null);
        setLeaveWith(null);
      },
    },
  };
}

/**
 * The detail sheet and its wiring (AppDetailSheetHost.kt), shared by the Store and My apps tabs so
 * the two cannot drift: what Open, Install, a prompt, the notification switch and Remove do is
 * decided here, once.
 *
 * @param detailsFor the app whose sheet is open, or null for none. Held by useDetailSheet.
 * @param reloadFailed `error` is a failed reload, which the sheet never shows and a close must not clear.
 * @param onSheetShown the app whose sheet is on screen, or null when none is: the Shell skips the
 *   install banner for that app, as the sheet's own *Try saying* chips already do its job.
 * @param popping the app just installed, whose hero tile pops while its sheet is open.
 */
export function AppDetailSheetHost({
  detailsFor,
  apps,
  pending,
  bundled,
  prefs,
  onOpenApp,
  onInstall,
  onUninstall,
  onToggleNotifications,
  onPrompt,
  onSheetShown,
  error,
  reloadFailed,
  onErrorShown,
  leaveWith,
  popping = null,
  onPopped = () => {},
  onDismiss,
}: {
  detailsFor: string | null;
  apps: readonly StoreAppOut[];
  pending: ReadonlySet<string>;
  bundled: Bundled;
  prefs: Readonly<Record<string, boolean>>;
  onOpenApp(appId: string): void;
  onInstall(appId: string): void;
  onUninstall(appId: string): void;
  onToggleNotifications(appId: string, enabled: boolean): void;
  onPrompt(text: string, sendNow: boolean): void;
  onSheetShown(appId: string | null): void;
  error: UserMessage | undefined;
  reloadFailed: boolean;
  onErrorShown(): void;
  leaveWith: (() => void) | null;
  popping?: string | null;
  onPopped?: () => void;
  onDismiss(): void;
}) {
  // The user flips it in Settings, so it is re-read on every return: the same source the My apps
  // status reads, so the sheet's switch cannot disagree with it.
  const osAllowed = useOsNotificationsAllowed();
  // Gone from the catalogue (or the build) while open leaves nothing to describe: no sheet.
  const shown = shownDetail(detailsFor, apps, bundled);
  useEffect(() => {
    onSheetShown(shown);
    return () => onSheetShown(null);
  }, [shown, onSheetShown]);
  const app = apps.find((a) => a.id === shown);
  if (shown === null || app === undefined) return null;
  return (
    <AppDetailSheet
      // Keyed: another app's sheet starts afresh, not mid-leave or mid-confirm.
      key={shown}
      app={app}
      entry={bundled[shown]}
      bundled={bundled}
      busy={pending.has(shown)}
      error={error}
      notificationsEnabled={Object.hasOwn(prefs, shown) ? prefs[shown] : undefined}
      osNotificationsAllowed={osAllowed}
      onAction={(action) => (action === "open" ? onOpenApp(shown) : onInstall(shown))}
      onPrompt={onPrompt}
      onToggleNotifications={(enabled) => onToggleNotifications(shown, enabled)}
      onUninstall={() => onUninstall(shown)}
      leaveWith={leaveWith}
      popKey={popping === shown ? popping : null}
      onPopped={onPopped}
      // Closing clears the failure the sheet showed inline, so it does not pop up as a snackbar
      // afterwards. A failed reload was never shown there, so it survives the close and gets the
      // screen's snackbar with Retry. Pending: a request still out owns its outcome.
      onDismiss={() => {
        if (!pending.has(shown) && !reloadFailed) onErrorShown();
        onDismiss();
      }}
    />
  );
}

/** Where an ability's text starts (row padding, the check, InsetRow's gap), so its separator starts there too. */
const CHECK = 20;
const CHECK_TEXT_INDENT = 16 + CHECK + 8;

/** Grows in and shrinks out, so the sections under it slide rather than jump. */
const REVEAL = {
  initial: { opacity: 0, height: 0 },
  animate: { opacity: 1, height: "auto" },
  exit: { opacity: 0, height: 0 },
  transition: fast,
  className: "overflow-hidden",
} as const;

/**
 * What an app lets Superin do, with the one action to take (AppDetailSheet.kt). The caller supplies
 * the effects.
 *
 * Open, a prompt and a confirmed Remove each leave the sheet: it slides away through its own close,
 * and only then do `onDismiss` and the effect run. Install and Upgrade stay, so the spinner and any
 * failure are seen where the tap was.
 *
 * @param notificationsEnabled this app's server pref, undefined when it has no switch.
 * @param error a failed tap, shown inline: the screen's snackbar would draw under the sheet's scrim.
 * @param leaveWith set: slide away, then run it from onClosed. Clearing the sheet from outside would
 *   skip onClosed, which vaul fires only for a close the sheet itself made.
 * @param popKey the app just installed, when it is this one: the hero tile pops.
 */
export function AppDetailSheet({
  app,
  entry,
  bundled,
  busy,
  notificationsEnabled,
  osNotificationsAllowed,
  error,
  onAction,
  onPrompt,
  onToggleNotifications,
  onUninstall,
  leaveWith,
  popKey,
  onPopped,
  onDismiss,
}: {
  app: StoreAppOut;
  entry: AppEntry;
  bundled: Bundled;
  busy: boolean;
  notificationsEnabled: boolean | undefined;
  osNotificationsAllowed: boolean;
  error?: UserMessage;
  onAction(action: StoreAction): void;
  onPrompt(text: string, sendNow: boolean): void;
  onToggleNotifications(enabled: boolean): void;
  onUninstall(): void;
  leaveWith: (() => void) | null;
  popKey: string | null;
  onPopped(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const [open, setOpen] = useState(true);
  const [confirmUninstall, setConfirmUninstall] = useState(false);
  const close = useRef<HTMLButtonElement>(null);
  // The effect that is taking the sheet away, run once it has slid out. Set means leaving: the sheet
  // stays tappable while it slides, and a second tap must not send a prompt or navigate twice.
  const leaving = useRef<(() => void) | null>(null);
  // vaul's close timer can outlive the sheet (a sign-out unmounts it mid-slide): the effect must not run then.
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const slideAway = (effect: () => void) => {
    if (leaving.current) return;
    leaving.current = effect;
    // Through the sheet's own close, the one that slides it out and then calls onClosed.
    close.current?.click();
  };
  useEffect(() => {
    if (leaveWith) slideAway(leaveWith);
  }, [leaveWith]);
  const name = t(entry.titleKey);
  // This sheet only opens for an app the build bundles, so the rule never returns null here.
  const action = storeAction(app, true);
  const on = notificationSwitchOn(notificationsEnabled, osNotificationsAllowed);
  return (
    <Sheet
      open={open}
      onOpenChange={setOpen}
      onClosed={() => {
        onDismiss();
        if (mounted.current) leaving.current?.();
      }}
      title={name}
      bare
      // Radix dismisses the sheet on a document-level Escape, before the nested confirm sees it: while
      // the confirm is up, that Escape is the confirm's, so it closes only the confirm. Its own cancel
      // may not follow once the keydown is cancelled, hence closing it here too.
      onEscapeKeyDown={(e) => {
        if (!confirmUninstall) return;
        e.preventDefault();
        setConfirmUninstall(false);
      }}
    >
      <SheetClose ref={close} hidden />
      <div className="flex flex-col">
        {/* A 72px squircle, the name in Title 2, and the capsule action. */}
        <div className="flex items-start gap-4 px-4">
          <PoppingAppTile
            icon={appIconOf(app.id, bundled, app.icon)}
            accent={entry.accent}
            size={72}
            popKey={popKey}
            onPopped={onPopped}
          />
          <div className="flex min-w-0 flex-1 flex-col items-start gap-1">
            <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
              <span className="text-headline-medium text-label">{name}</span>
              {app.premium && <PremiumPill />}
            </div>
            <p className="text-body-medium text-label2">{t(entry.descriptionKey)}</p>
            <div className="pt-1">
              <AnimatePresence mode="wait" initial={false}>
                {action && (
                  <motion.div key={action} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast}>
                    <StoreActionButton
                      action={action}
                      busy={busy}
                      variant="tint"
                      onAction={(a) => (a === "open" ? slideAway(() => onAction(a)) : onAction(a))}
                    />
                  </motion.div>
                )}
              </AnimatePresence>
            </div>
          </div>
        </div>

        {/* No Retry: the button above is still there. */}
        <AnimatePresence initial={false}>
          {error && (
            <motion.div key="error" {...REVEAL}>
              <div className="px-4">
                <InlineError text={resolve(translator, error)} />
              </div>
            </motion.div>
          )}
        </AnimatePresence>

        <SectionHeader>{t("store_detail_abilities")}</SectionHeader>
        <InsetGroup>
          {entry.abilities.map((ability, i) => (
            <InsetRow
              key={ability}
              separator={i > 0}
              indent={CHECK_TEXT_INDENT}
              leading={<Icon name="superin_ic_check" size={CHECK} className="shrink-0 text-tint" />}
              title={t(ability)}
            />
          ))}
        </InsetGroup>

        <SectionHeader>{t("store_detail_prompts")}</SectionHeader>
        <InsetGroup>
          <div className="flex flex-wrap gap-2 p-3">
            {entry.prompts.map((prompt) => {
              const text = t(prompt.textKey);
              return (
                <button
                  key={prompt.textKey}
                  type="button"
                  onClick={() => slideAway(() => onPrompt(text, prompt.sendNow))}
                  className="min-h-10 rounded-full bg-tint-soft px-4 py-2 text-start text-label-large text-tint transition-opacity duration-200 active:opacity-60"
                >
                  {t("store_prompt_quoted", text)}
                </button>
              );
            })}
          </div>
        </InsetGroup>

        <SectionHeader>{t("store_detail_data")}</SectionHeader>
        <InsetGroup>
          {entry.dataUse.map((line, i) => (
            <div key={line} className="relative px-4 py-3 text-body-medium text-label2">
              {i > 0 && <Separator />}
              {t(line)}
            </div>
          ))}
        </InsetGroup>

        <AnimatePresence initial={false}>
          {app.installed && notificationsEnabled !== undefined && (
            <motion.div key="notifications" {...REVEAL}>
              <InsetGroup className="mt-6">
                {/* Turning it on routes through onToggleNotifications → NotificationsController.setEnabled, which asks for the OS permission inside the tap. */}
                <SwitchRow label={t("apps_proactive_notifications")} checked={on} onChange={onToggleNotifications} />
              </InsetGroup>
            </motion.div>
          )}
          {app.installed && (
            <motion.div key="remove" {...REVEAL}>
              <InsetGroup className="mt-6">
                <InsetRow title={t("action_uninstall")} tone="red" onClick={() => setConfirmUninstall(true)} />
              </InsetGroup>
            </motion.div>
          )}
        </AnimatePresence>
        <div className="h-6 shrink-0" />
      </div>

      <UninstallConfirm
        open={confirmUninstall}
        appName={name}
        onConfirm={() => {
          setConfirmUninstall(false);
          slideAway(onUninstall);
        }}
        onCancel={() => setConfirmUninstall(false)}
      />
    </Sheet>
  );
}
