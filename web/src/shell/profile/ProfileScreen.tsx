"use client";
import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import type { Appearance } from "@/platform/theme";
import { ChoiceDialog, ConfirmDialog } from "@/platform/ui/Dialog";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, medium, rowMotion } from "@/platform/ui/motion";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { useSnackbar } from "@/platform/ui/Snackbar";
import { resolve } from "@/platform/userMessage";
import type { UserIdentity } from "../auth/identity";
import type { EntitlementOut } from "../billing/billingApi";
import { useEntitlement, type EntitlementController } from "../billing/EntitlementController";
import { activeUntilText, allowanceFraction, countText, legalUrl, MANAGE_SUBSCRIPTION_URL, resetLine } from "../billing/plan";
import { notificationsRowOf, usePushStatus, type Push, type PushStatus } from "../push/push";
import type { Language } from "./language";
import { useProfileState, type ProfileController, type ProfileState } from "./ProfileController";

const LANGUAGES: { value: Language; labelKey: string }[] = [
  { value: "", labelKey: "settings_language_system" },
  { value: "en", labelKey: "settings_language_en" },
  { value: "vi", labelKey: "settings_language_vi" },
];
const APPEARANCES: { value: Appearance; labelKey: string }[] = [
  { value: "system", labelKey: "settings_appearance_system" },
  { value: "light", labelKey: "settings_appearance_light" },
  { value: "dark", labelKey: "settings_appearance_dark" },
];

/**
 * Profile's integration half: the delete request and the plan from their shell-scoped controllers.
 * The language and appearance live in the root, which re-renders in place.
 */
export function ProfileRoute({
  profile,
  entitlement,
  identity,
  appearance,
  onAppearance,
  language,
  onLanguage,
  onSignOut,
  onUpgrade,
  push,
}: {
  profile: ProfileController;
  entitlement: EntitlementController;
  identity: UserIdentity | null;
  appearance: Appearance;
  onAppearance: (a: Appearance) => void;
  language: Language;
  onLanguage: (l: Language) => void;
  onSignOut: () => void;
  onUpgrade: () => void;
  push: Push;
}) {
  const state = useProfileState(profile);
  const plan = useEntitlement(entitlement);
  const notifications = usePushStatus(push);
  return (
    <ProfileScreen
      state={state}
      identity={identity}
      entitlement={plan}
      appearance={appearance}
      onAppearance={onAppearance}
      language={language}
      onLanguage={onLanguage}
      onSignOut={onSignOut}
      onDeleteAccount={() => {
        profile.clearDeleteError();
        profile.deleteAccount();
      }}
      onClearDeleteError={() => profile.clearDeleteError()}
      onUpgrade={onUpgrade}
      version={`${process.env.NEXT_PUBLIC_APP_VERSION!} (${process.env.NEXT_PUBLIC_BUILD!})`}
      notifications={notifications}
      // Synchronous inside the row's tap: iOS shows the dialog only to a user gesture.
      onEnableNotifications={() => push.ask()}
    />
  );
}

/** ProfileScreen.kt in the flat-frosted frame: who, the plan, settings, legal, the red group, the version. */
export function ProfileScreen({
  state,
  identity,
  entitlement,
  appearance,
  onAppearance,
  language,
  onLanguage,
  onSignOut,
  onDeleteAccount,
  onClearDeleteError,
  onUpgrade,
  version,
  notifications,
  onEnableNotifications,
}: {
  state: ProfileState;
  identity: UserIdentity | null;
  /** The plan last read; null (unknown) renders as free, with no usage. */
  entitlement: EntitlementOut | null;
  appearance: Appearance;
  onAppearance: (a: Appearance) => void;
  language: Language;
  onLanguage: (l: Language) => void;
  onSignOut: () => void;
  /** Clears the last error, then deletes. */
  onDeleteAccount: () => void;
  onClearDeleteError: () => void;
  onUpgrade: () => void;
  version: string;
  /** Where push stands on this device; drives the notifications row. */
  notifications: PushStatus;
  /** Asks for the permission; called inside the row's tap. */
  onEnableNotifications: () => void;
}) {
  const translator = useT();
  const { t } = translator;
  const snackbar = useSnackbar();
  const [confirming, setConfirming] = useState(false);
  const [choosingLanguage, setChoosingLanguage] = useState(false);
  const [choosingAppearance, setChoosingAppearance] = useState(false);

  // A failure closes the dialog (left up, it would hide the message behind a modal nothing
  // dismisses), adjusted while rendering, and is said once, as a snackbar that clears it as it goes.
  const error = state.deleteError;
  const [seenError, setSeenError] = useState(error);
  if (error !== seenError) {
    setSeenError(error);
    if (error) setConfirming(false);
  }
  const reportError = useEffectEvent((e: NonNullable<ProfileState["deleteError"]>) =>
    snackbar.show({ text: resolve(translator, e), onDismiss: onClearDeleteError }),
  );
  useEffect(() => {
    if (error) reportError(error);
  }, [error]);

  const valueOf = <T,>(options: { value: T; labelKey: string }[], v: T) =>
    t(options.find((o) => o.value === v)?.labelKey ?? options[0].labelKey);
  const row = notificationsRowOf(notifications);

  return (
    <div className="flex flex-col">
      <LargeTitle>{t("profile_title")}</LargeTitle>
      <IdentityGroup identity={identity} />

      {/* Directly under identity, because the plan is what people open this tab for. */}
      <SectionHeader>{t("profile_plan_title")}</SectionHeader>
      <PlanGroup entitlement={entitlement} onUpgrade={onUpgrade} />

      <SectionHeader>{t("profile_section_settings")}</SectionHeader>
      <InsetGroup>
        <InsetRow
          title={t("settings_appearance")}
          trailing={<Value text={valueOf(APPEARANCES, appearance)} />}
          chevron
          onClick={() => setChoosingAppearance(true)}
        />
        <InsetRow
          title={t("settings_language")}
          trailing={<Value text={valueOf(LANGUAGES, language)} />}
          chevron
          separator
          onClick={() => setChoosingLanguage(true)}
        />
        {/* Pushes silently never arrive while notifications are off, so the way back is a row of its own, its
            headline in red: the group's last row, easing in and out (ProfileScreen.kt). */}
        <AnimatePresence initial={false}>
          {row && (
            <motion.div key="notifications" {...rowMotion} className="relative">
              {/* Off → blocked changes the line and drops the chevron, and the button becomes a plain row (so
                  nothing inside it survives the swap): the whole row cross-fades, keyed by its line. */}
              <AnimatePresence mode="popLayout" initial={false}>
                <FadeSwap key={row.bodyKey}>
                  <InsetRow
                    title={t("settings_notifications_off")}
                    subtitle={t(row.bodyKey)}
                    tone="red"
                    chevron={row.tap}
                    separator
                    onClick={row.tap ? onEnableNotifications : undefined}
                  />
                </FadeSwap>
              </AnimatePresence>
            </motion.div>
          )}
        </AnimatePresence>
      </InsetGroup>

      <SectionHeader>{t("profile_section_privacy")}</SectionHeader>
      <InsetGroup>
        <InsetRow title={t("settings_privacy")} chevron href={legalUrl("privacy", t)} />
        <InsetRow title={t("settings_terms")} chevron separator href={legalUrl("terms", t)} />
      </InsetGroup>

      {/* The red group: sign out, then the one irreversible line, which a dialog confirms. */}
      <InsetGroup className="mt-6">
        <InsetRow title={t("settings_sign_out")} tone="red" onClick={onSignOut} />
        <InsetRow title={t("settings_delete_account")} tone="red" separator onClick={() => setConfirming(true)} />
      </InsetGroup>

      <p className="mt-4 text-center text-body-small text-label2">{t("profile_version", version)}</p>

      {/* Up while the request is out, however it was opened: nothing dismisses it until the answer. */}
      <ConfirmDialog
        open={confirming || state.deleting}
        title={t("settings_delete_account")}
        body={t("settings_delete_account_warning")}
        confirmLabel={t("settings_delete_account_confirm")}
        cancelLabel={t("action_cancel")}
        destructive
        busy={state.deleting}
        onConfirm={onDeleteAccount}
        onCancel={() => setConfirming(false)}
      />
      {/* Closed first, then only a changed pick is applied. */}
      <ChoiceDialog
        open={choosingAppearance}
        title={t("settings_appearance")}
        options={APPEARANCES.map((o) => ({ value: o.value, label: t(o.labelKey) }))}
        selected={appearance}
        cancelLabel={t("action_cancel")}
        onSelect={(v) => {
          setChoosingAppearance(false);
          if (v !== appearance) onAppearance(v);
        }}
        onCancel={() => setChoosingAppearance(false)}
      />
      <ChoiceDialog
        open={choosingLanguage}
        title={t("settings_language")}
        options={LANGUAGES.map((o) => ({ value: o.value, label: t(o.labelKey) }))}
        selected={language}
        cancelLabel={t("action_cancel")}
        onSelect={(v) => {
          setChoosingLanguage(false);
          if (v !== language) onLanguage(v);
        }}
        onCancel={() => setChoosingLanguage(false)}
      />
    </div>
  );
}

/** A setting's current value at the row's trailing end; a new value fades in. */
function Value({ text }: { text: string }) {
  return (
    <motion.span key={text} initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={fast} className="text-body-large text-label2">
      {text}
    </motion.span>
  );
}

/**
 * Avatar initials: the first letter of up to the first two words of the name, uppercased; the
 * email's first letter when the name is blank.
 */
function initialsOf(name: string | null, email: string | null): string {
  const words = name?.split(" ").filter((w) => w.trim()) ?? [];
  return words.length ? words.slice(0, 2).map((w) => w[0].toUpperCase()).join("") : (email?.[0]?.toUpperCase() ?? "");
}

/** The account: initials on tint-soft, the name and the email. */
function IdentityGroup({ identity }: { identity: UserIdentity | null }) {
  const { t } = useT();
  const name = identity?.displayName?.trim() ? identity.displayName : null;
  const mail = identity?.email?.trim() ? identity.email : null;
  return (
    <InsetGroup>
      <div className="flex items-center gap-3 p-4">
        {name || mail ? (
          <>
            {/* Decorative next to the visible name: the initials would be read before it. */}
            <span aria-hidden className="grid size-12 shrink-0 place-items-center rounded-full bg-tint-soft text-title-medium text-tint">
              {initialsOf(name, mail)}
            </span>
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate text-title-medium text-label">{name ?? mail}</span>
              {/* Only when it adds something the name line does not already say. */}
              {mail && mail !== name && <span className="truncate text-body-medium text-label2">{mail}</span>}
            </span>
          </>
        ) : (
          <>
            <Icon name="superin_ic_account_circle" size={48} className="shrink-0 text-tint" />
            <span className="flex-1 text-title-medium text-label">{t("profile_signed_in")}</span>
          </>
        )}
      </div>
    </InsetGroup>
  );
}

/**
 * "Your plan": the plan and, once it is known, the allowance with its bar and reset line, then the
 * one action that goes with the plan, in tint. Manage is the row Play policy requires a subscriber
 * can find; everyone else gets the upgrade. Both cross-fade when the plan arrives.
 */
function PlanGroup({
  entitlement, onUpgrade,
}: {
  entitlement: EntitlementOut | null;
  onUpgrade: () => void;
}) {
  const { t, locale } = useT();
  const premium = entitlement?.premium_active === true;
  const until = premium ? activeUntilText(entitlement.premium_until, t, locale) : null;
  const plan = t(premium ? "store_badge_premium" : "profile_plan_free");
  const line = until ? t("profile_plan_detail", plan, until) : plan;
  return (
    <InsetGroup>
      <div className="p-4">
        {/* One cell, so the outgoing line fades under the incoming one; only the current one is spoken. */}
        <span className="sr-only">{line}</span>
        <GlideHeight>
          <AnimatePresence initial={false}>
            <motion.span
              key={line}
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={fast}
              className="col-start-1 row-start-1 text-body-large text-label"
            >
              {line}
            </motion.span>
          </AnimatePresence>
        </GlideHeight>
        <AnimatePresence initial={false}>
          {entitlement && (
            <motion.div
              key="allowance"
              initial={{ opacity: 0, height: 0 }}
              animate={{ opacity: 1, height: "auto" }}
              exit={{ opacity: 0, height: 0 }}
              transition={fast}
              className="overflow-hidden"
            >
              <AllowanceLines entitlement={entitlement} />
            </motion.div>
          )}
        </AnimatePresence>
      </div>
      <div className="grid">
        <AnimatePresence initial={false}>
          <motion.div
            key={premium ? "manage" : "upgrade"}
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={fast}
            className="col-start-1 row-start-1"
          >
            <InsetRow
              title={t(premium ? "billing_manage" : "profile_upgrade")}
              tone="tint"
              chevron
              separator
              href={premium ? MANAGE_SUBSCRIPTION_URL : undefined}
              onClick={premium ? undefined : onUpgrade}
            />
          </motion.div>
        </AnimatePresence>
      </div>
    </InsetGroup>
  );
}

/**
 * A one-cell grid whose height glides to its content's: the plan line going from one line to two
 * (or back) moves everything below it, card edge included, instead of snapping. The cell itself
 * resizes at once; this clipped wrapper follows it.
 */
function GlideHeight({ children }: { children: ReactNode }) {
  const cell = useRef<HTMLDivElement>(null);
  const [height, setHeight] = useState<number | "auto">("auto");
  useLayoutEffect(() => {
    const el = cell.current!;
    const observer = new ResizeObserver(() => setHeight(el.offsetHeight));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  return (
    <motion.div aria-hidden initial={false} animate={{ height }} transition={fast} className="overflow-hidden">
      <div ref={cell} className="grid">
        {children}
      </div>
    </motion.div>
  );
}

/**
 * "AI messages: 11 of 2,000 used", its bar, and when it resets. `used` can pass `limit` just after a
 * downgrade: the line says so as it is, and the bar stops at full. The bar repeats the line, so it is
 * not spoken.
 */
function AllowanceLines({ entitlement }: { entitlement: EntitlementOut }) {
  const { t, locale } = useT();
  const used = entitlement.messages_used;
  const limit = entitlement.messages_limit;
  const reset = resetLine(entitlement.messages_reset_at, t, locale);
  return (
    <>
      <p className="mt-2 text-body-medium text-label">
        {t("profile_messages_used", countText(used, locale), countText(limit, locale))}
      </p>
      <div aria-hidden className="mt-1 h-1 overflow-hidden rounded-full bg-gray-fill">
        {/* A transform, so reduced motion snaps it. */}
        <motion.div
          className="h-full w-full rounded-full bg-tint"
          initial={false}
          animate={{ scaleX: allowanceFraction(used, limit) }}
          style={{ originX: 0 }}
          transition={medium}
        />
      </div>
      {reset && <p className="mt-1 text-body-small text-label2">{reset}</p>}
    </>
  );
}
