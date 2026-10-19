"use client";
import { AnimatePresence, motion } from "motion/react";
import type { AppEntry } from "@/platform/AppEntry";
import { appIconOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { AppTile } from "@/platform/ui/AppTile";
import { fadeMotion } from "@/platform/ui/motion";
import { PremiumPill } from "@/platform/ui/StatusPill";
import { StoreActionButton } from "../store/StoreActionButton";
import type { StoreAppOut } from "../store/storeApi";
import { storeAction } from "../store/storeLogic";

/** ActionCard's header tile. */
const HEADER_TILE = 26;

/**
 * "Install Notes to do this?" under the turn where the agent proposed an app, and, once the app is in,
 * "Notes installed" with the one thing left to do: ask again (ChatSuggestionCard.kt).
 *
 * A premium app's Install needs no case of its own: it runs the Store's install, which sends a lapsed
 * plan to the paywall.
 *
 * @param onTryAgain null when there is no earlier user message to re-send; no button then.
 */
export function AppSuggestionCard({ app, entry, installing, onInstall, onNotNow, onTryAgain }: {
  app: StoreAppOut;
  entry: AppEntry;
  installing: boolean;
  onInstall(): void;
  onNotNow(): void;
  onTryAgain: (() => void) | null;
}) {
  const { t } = useT();
  const ready = storeAction(app, true) === "open";
  const name = t(entry.titleKey);
  return (
    <div className="flex flex-col gap-2 rounded-lg bg-card px-4 py-3">
      <div className="flex items-center gap-2">
        <AppTile icon={appIconOf(app.id, { [app.id]: entry }, app.icon)} accent={entry.accent} size={HEADER_TILE} />
        <span className="min-w-0 flex-1 truncate text-label-medium font-semibold text-label2">{name}</span>
      </div>
      {/* Asking becomes installed in place: the outgoing half steps out (popLayout) as the new one fades in. */}
      <AnimatePresence mode="popLayout" initial={false}>
        {ready ? (
          <motion.div key="ready" {...fadeMotion} className="flex flex-col gap-2">
            <p className="text-title-medium text-label">{t("chat_suggest_installed", name)}</p>
            {onTryAgain && (
              <div className="flex justify-end">
                <button
                  type="button"
                  onClick={onTryAgain}
                  className="min-h-10 rounded-full bg-tint-soft px-5 text-label-large text-tint transition-opacity duration-200 active:opacity-60"
                >
                  {t("chat_suggest_try_again")}
                </button>
              </div>
            )}
          </motion.div>
        ) : (
          <motion.div key="ask" {...fadeMotion} className="flex flex-col gap-2">
            <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
              <p className="text-title-medium text-label">{t("chat_suggest_question", name)}</p>
              {app.premium && app.entitled !== true && <PremiumPill />}
            </div>
            <p className="text-body-medium text-label2">{t(entry.descriptionKey)}</p>
            <div className="flex items-center justify-end gap-2">
              <button
                type="button"
                onClick={onNotNow}
                className="min-h-10 rounded-full px-3 text-label-large text-tint transition-opacity duration-200 active:opacity-60"
              >
                {t("chat_suggest_not_now")}
              </button>
              {/* While only a spinner shows, the button keeps its width and its name, and ignores taps. */}
              <div className="grid min-w-[88px]">
                <StoreActionButton action="install" busy={installing} onAction={onInstall} variant="tint" />
              </div>
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
