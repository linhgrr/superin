"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { AppEntry } from "@/platform/AppEntry";
import { appIconOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { AppTile } from "@/platform/ui/AppTile";
import { fadeMotion } from "@/platform/ui/motion";
import { PremiumPill } from "@/platform/ui/StatusPill";
import { StoreActionButton } from "../store/StoreActionButton";
import type { StoreAppOut } from "../store/storeApi";
import type { SuggestionState } from "./presentation";

/** ActionCard's header tile. */
const HEADER_TILE = 26;

const BUTTON = "min-h-10 rounded-md text-label-large transition-opacity duration-200 active:opacity-60";
const FILLED = `${BUTTON} bg-tint px-5 text-grouped`;
const TONAL = `${BUTTON} bg-tint-soft px-5 text-tint`;
const TEXT = `${BUTTON} px-3 text-tint`;

/**
 * The app card under a turn (spec section 3.1; ChatSuggestionCard.kt), one of four SuggestionStates: "Install
 * Notes to do this?", "Notes is part of Premium", "Added Notes" (the agent installed it) and "Notes installed"
 * with the one thing left to do, ask again. The header (icon and name) stays still; the body, its words and its
 * buttons, cross-fades between states.
 *
 * A premium app's Install needs no case of its own: it runs the Store's install, which sends a lapsed plan to the
 * paywall. See Premium only navigates there; it never installs or buys, and this client sells nothing, so the
 * Upgrade state says where Premium is bought.
 *
 * @param state derived from the live catalogue row (suggestionState), so an undo redraws it as an Offer.
 * @param undoEnabled false while the turn that added the app is still running: its toolset keeps the unlocked tools.
 * @param onTryAgain null when there is no earlier user message to re-send; no button then.
 */
export function AppSuggestionCard({
  app, entry, state, installing, undoEnabled, onInstall, onNotNow, onUpgrade, onUndo, onOpen, onTryAgain,
}: {
  app: StoreAppOut;
  entry: AppEntry;
  state: SuggestionState;
  installing: boolean;
  undoEnabled: boolean;
  onInstall(): void;
  onNotNow(): void;
  onUpgrade(): void;
  onUndo(): void;
  onOpen(): void;
  onTryAgain: (() => void) | null;
}) {
  const { t } = useT();
  const name = t(entry.titleKey);
  const description = <p className="text-body-medium text-label2">{t(entry.descriptionKey)}</p>;
  const notNow = (
    <button type="button" onClick={onNotNow} className={TEXT}>
      {t("chat_suggest_not_now")}
    </button>
  );
  return (
    <div className="paper-card flex flex-col gap-3 rounded-lg bg-card p-4">
      <div className="flex items-center gap-2">
        <AppTile icon={appIconOf(app.id, { [app.id]: entry }, app.icon)} accent={entry.accent} size={HEADER_TILE} />
        <span className="min-w-0 flex-1 truncate text-label-medium font-semibold text-label2">{name}</span>
      </div>
      {/* One state becomes the next in place: the outgoing half steps out (popLayout) as the new one fades in. */}
      <AnimatePresence mode="popLayout" initial={false}>
        <motion.div key={state} {...fadeMotion} className="flex flex-col gap-2">
          {state === "offer" && (
            <>
              <Heading title={t("chat_suggest_question", name)} pill={app.premium && app.entitled !== true} />
              {description}
              <Actions>
                {notNow}
                {/* While only a spinner shows, the button keeps its width and its name, and ignores taps. */}
                <div className="grid min-w-[88px]">
                  <StoreActionButton action="install" busy={installing} onAction={onInstall} variant="tint" />
                </div>
              </Actions>
            </>
          )}
          {state === "upgrade" && (
            <>
              <Heading title={t("chat_suggest_upgrade_title", name)} pill />
              {description}
              <p className="text-body-small text-label2">{t("chat_suggest_web_buy_note")}</p>
              <Actions>
                {notNow}
                <button type="button" onClick={onUpgrade} className={FILLED}>
                  {t("chat_suggest_see_premium")}
                </button>
              </Actions>
            </>
          )}
          {state === "added" && (
            <>
              <Heading title={t("chat_install_added", name)} pill={false} />
              <Actions>
                <button
                  type="button"
                  onClick={onUndo}
                  disabled={!undoEnabled}
                  aria-disabled={!undoEnabled}
                  aria-description={undoEnabled ? undefined : t("chat_install_undo_wait")}
                  className={`${TEXT} disabled:opacity-38`}
                >
                  {t("chat_install_undo")}
                </button>
                <button type="button" onClick={onOpen} className={TONAL}>
                  {t("action_open")}
                </button>
              </Actions>
            </>
          )}
          {state === "ready" && (
            <>
              <Heading title={t("chat_suggest_installed", name)} pill={false} />
              {onTryAgain && (
                <Actions>
                  <button type="button" onClick={onTryAgain} className={TONAL}>
                    {t("chat_suggest_try_again")}
                  </button>
                </Actions>
              )}
            </>
          )}
        </motion.div>
      </AnimatePresence>
    </div>
  );
}

function Heading({ title, pill }: { title: string; pill: boolean }) {
  return (
    <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
      <p className="text-title-medium text-label">{title}</p>
      {pill && <PremiumPill />}
    </div>
  );
}

function Actions({ children }: { children: ReactNode }) {
  return <div className="flex items-center justify-end gap-2">{children}</div>;
}
