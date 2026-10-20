"use client";
import { useMemo, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { accentOf, appIconOf, appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { AppTile } from "@/platform/ui/AppTile";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, Separator } from "@/platform/ui/InsetGroup";
import { AgentAvatar, Mascot } from "@/platform/ui/Mascot";
import { fadeMotion, rowMotion } from "@/platform/ui/motion";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { PremiumPill } from "@/platform/ui/StatusPill";
import type { StoreAppOut } from "../store/storeApi";
import { dayOfYear, installableEntries, partOfDay, suggestions } from "./presentation";

const INSTALL_TILE = 40;
/** Where a row's text starts (16 padding + tile + 12 gap), so the separator above it starts there too. */
const INSTALL_TEXT_INDENT = 16 + INSTALL_TILE + 12;

/**
 * The empty conversation (ChatEmptyState.kt): mascot, a greeting by part of day, up to four suggestion
 * cards two to a row, and what Superin could do with an app not installed yet. `onPrompt` gets the
 * resolved text; the caller decides whether it fills or sends.
 *
 * @param installed null is "the catalogue has not answered", not "no apps": neither the cards nor the
 *   installable rows show then, since either would be a guess that flips when the catalogue answers.
 */
export function ChatEmptyState({ installed, bundled, apps, pendingInstalls, givenName, online, onPrompt, onInstall }: {
  installed: readonly AppEntry[] | null;
  bundled: Bundled;
  apps: readonly StoreAppOut[];
  pendingInstalls: ReadonlySet<string>;
  givenName: string | null;
  /** False while the browser is offline: Install rests, as StoreActionButton's does (spec decision 4). */
  online: boolean;
  onPrompt(text: string, sendNow: boolean): void;
  onInstall(appId: string): void;
}) {
  const { t } = useT();
  // Read once per visit, as Android's remember: the greeting and the cards never flip under the reader.
  const [part] = useState(() => partOfDay(new Date().getHours()));
  const [day] = useState(() => dayOfYear(Date.now(), Intl.DateTimeFormat().resolvedOptions().timeZone));
  const cards = useMemo(() => suggestions(installed ?? [], day), [installed, day]);
  const installable = useMemo(() => installableEntries(bundled, apps), [bundled, apps]);
  const greeting = givenName?.trim() ? t(`chat_greeting_${part}`, givenName) : t(`chat_greeting_${part}_plain`);
  // Only a real empty list gets the invitation to install one.
  const pose = installed?.length === 0 ? "present" : "listen";
  return (
    <div className="flex flex-1 flex-col justify-center py-4">
      <div className="flex flex-col items-center text-center">
        <span className="relative size-[120px]">
          <AnimatePresence initial={false}>
            <motion.span key={pose} {...fadeMotion} className="absolute inset-0">
              <Mascot pose={pose} size={120} />
            </motion.span>
          </AnimatePresence>
        </span>
        <h2 className="mt-4 text-headline-medium text-label">{greeting}</h2>
        <p className="mt-1 text-body-large text-label2">{t("chat_empty_prompt")}</p>
      </div>
      <AnimatePresence initial={false}>
        {installed !== null && cards.length > 0 && (
          // Two to a row, each row as tall as its taller card; a lone last card keeps half the width.
          <motion.div key="cards" {...fadeMotion} className="mt-6 grid grid-cols-2 gap-2">
            <AnimatePresence initial={false}>
              {cards.map((card) => {
                const text = t(card.textKey);
                return (
                  <motion.button
                    key={`${card.appId}:${card.textKey}`}
                    {...rowMotion}
                    type="button"
                    onClick={() => onPrompt(text, card.sendNow)}
                    className="flex min-h-[88px] flex-col items-start gap-2 rounded-lg bg-card p-3 text-start transition-colors duration-200 active:bg-hairline"
                  >
                    {card.appId === null ? (
                      <AgentAvatar thinking={false} size={28} label={null} />
                    ) : (
                      <AppTile
                        icon={appIconOf(card.appId, bundled, apps.find((a) => a.id === card.appId)?.icon)}
                        accent={accentOf(card.appId, bundled)}
                        size={28}
                      />
                    )}
                    <span className="line-clamp-3 text-body-medium text-label">{text}</span>
                  </motion.button>
                );
              })}
            </AnimatePresence>
          </motion.div>
        )}
        {installed !== null && installable.length > 0 && (
          // Full width, out of the transcript's margin: the header lines up with its group.
          <motion.section key="can-also" {...fadeMotion} className="-mx-4">
            <SectionHeader>{t("chat_can_also")}</SectionHeader>
            <InsetGroup>
              <AnimatePresence initial={false}>
                {installable.map((app, i) => (
                  <motion.div key={app.id} {...rowMotion}>
                    <InstallableRow
                      app={app}
                      bundled={bundled}
                      separator={i > 0}
                      installing={pendingInstalls.has(app.id)}
                      online={online}
                      onInstall={() => onInstall(app.id)}
                    />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.section>
        )}
      </AnimatePresence>
    </div>
  );
}

function InstallableRow({ app, bundled, separator, installing, online, onInstall }: {
  app: StoreAppOut;
  bundled: Bundled;
  separator: boolean;
  installing: boolean;
  online: boolean;
  onInstall(): void;
}) {
  const { t } = useT();
  return (
    <div className="relative flex items-center gap-3 px-4 py-2">
      {separator && <Separator indent={INSTALL_TEXT_INDENT} />}
      <AppTile icon={appIconOf(app.id, bundled, app.icon)} accent={accentOf(app.id, bundled)} size={INSTALL_TILE} />
      <div className="flex min-w-0 flex-1 flex-col">
        <div className="flex items-center gap-2">
          <span className="min-w-0 truncate text-title-small text-label">{appNameOf(app.id, bundled, app.name, t)}</span>
          {app.premium && <PremiumPill />}
        </div>
        <p className="line-clamp-2 text-body-small text-label2">{t(bundled[app.id].descriptionKey)}</p>
      </div>
      {/* No initial={false}: a spinner mounted under it never turns. */}
      <AnimatePresence mode="wait">
        {installing ? (
          <motion.span key="installing" {...fadeMotion} role="progressbar" aria-label={t("cd_installing")} className="grid size-10 shrink-0 place-items-center text-tint">
            <Icon name="superin_ic_progress_activity" size={24} className="animate-spin" />
          </motion.span>
        ) : (
          <motion.button
            key="install"
            {...fadeMotion}
            // Offline it rests at 38% (spec decision 4). Through motion's own target, over `fast`'s 200ms: the
            // fade's inline opacity would override a disabled: class.
            animate={{ opacity: online ? 1 : 0.38 }}
            type="button"
            disabled={!online}
            onClick={onInstall}
            className="min-h-10 shrink-0 rounded-full bg-tint-soft px-4 text-label-large text-tint transition-opacity duration-200 active:opacity-60"
          >
            {t("action_install")}
          </motion.button>
        )}
      </AnimatePresence>
    </div>
  );
}
