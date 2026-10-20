"use client";
import { useEffect, useEffectEvent, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { Bundled } from "@/platform/AppEntry";
import { accentOf, appIconOf, appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { AppTile } from "@/platform/ui/AppTile";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { Mascot } from "@/platform/ui/Mascot";
import { fadeMotion, fast, rowMotion } from "@/platform/ui/motion";
import { PremiumPill } from "@/platform/ui/StatusPill";
import { BUNDLED_BY_ID } from "../bundled";
import { firstAppsDefaults, firstAppsHandOver, selectable } from "./firstApps";
import type { StoreAppOut } from "./storeApi";
import { useStoreState, type StoreController } from "./StoreController";

/**
 * The first pick after a fresh sign-in (FirstAppsScreen.kt FirstAppsGate): the catalogue rows this build
 * bundles, with the starter pair ticked until the user touches a row. A spinner stands in while there is
 * nothing to offer yet and while the gate is handing over, so the offer never flashes on its way out.
 * The notification ask after Start is Plan 4.
 *
 * @param bundled the plugins this build ships; previews pass their own.
 */
export function FirstAppsGate({
  store,
  onDone,
  bundled = BUNDLED_BY_ID,
}: {
  store: StoreController;
  onDone: () => void;
  bundled?: Bundled;
}) {
  const { t } = useT();
  const state = useStoreState(store);
  useEffect(() => {
    store.refreshIfUnloaded();
  }, [store]);
  const content = state.kind === "data" ? state.value : null;
  const offer = content?.apps.filter((a) => Object.hasOwn(bundled, a.id)) ?? [];
  // null until the user toggles, so the defaults follow the first offer that arrives.
  const [picked, setPicked] = useState<ReadonlySet<string> | null>(null);
  const defaults = firstAppsDefaults(offer, new Set(Object.keys(bundled)));
  const selected = picked ?? defaults;
  const [started, setStarted] = useState(false);
  const handOver = firstAppsHandOver(state, offer.length, started);
  const done = useEffectEvent(onDone);
  useEffect(() => {
    if (handOver) done();
  }, [handOver]);
  const waiting = content === null || handOver;
  // No initial={false}: the spinner is what mounts first, and it must fade in like everything else.
  return (
    <AnimatePresence mode="wait">
      <motion.div key={waiting ? "waiting" : "offer"} {...fadeMotion} className="h-full">
        {waiting ? (
          <div className="flex h-full flex-col items-center justify-center gap-4 text-tint">
            <span role="progressbar" aria-label={t("superin_cd_loading")}>
              <Icon name="superin_ic_progress_activity" size={40} className="animate-spin" />
            </span>
            {/* A catalogue that never answers (no request timeout) must not leave the user stuck here.
                Not while handing over: the gate is already leaving. */}
            {!handOver && (
              <button type="button" onClick={onDone} className="min-h-12 px-4 text-label-large text-tint">
                {t("first_apps_skip")}
              </button>
            )}
          </div>
        ) : (
          <FirstAppsScreen
            apps={offer}
            bundled={bundled}
            selected={selected}
            onToggle={(id) =>
              setPicked((prev) => {
                const next = new Set(prev ?? defaults);
                if (!next.delete(id)) next.add(id);
                return next;
              })
            }
            onStart={() => {
              // A second tap while the gate fades out installs nothing twice.
              if (started) return;
              setStarted(true);
              selected.forEach((id) => store.install(id));
              onDone();
            }}
            onSkip={onDone}
          />
        )}
      </motion.div>
    </AnimatePresence>
  );
}

const TILE = 48;
/** Where a row's text starts (16 padding + tile + 12 gap), so the separator above it starts there too. */
const TEXT_INDENT = 16 + TILE + 12;

/**
 * The first pick (spec §4 first-apps): the offer as one inset group of check rows under a headline,
 * with Start over Skip, both full width, at the foot. A centred column of at most 600px inside the safe area.
 */
export function FirstAppsScreen({
  apps,
  bundled,
  selected,
  onToggle,
  onStart,
  onSkip,
}: {
  apps: readonly StoreAppOut[];
  bundled: Bundled;
  selected: ReadonlySet<string>;
  onToggle: (appId: string) => void;
  onStart: () => void;
  onSkip: () => void;
}) {
  const { t } = useT();
  return (
    <div className="mx-auto flex h-full w-full max-w-[600px] flex-col pt-[env(safe-area-inset-top)] pb-[max(8px,env(safe-area-inset-bottom))]">
      <div className="min-h-0 flex-1 overflow-y-auto pb-4">
        <div className="flex flex-col items-center gap-2 p-4 text-center">
          <Mascot pose="present" size={96} />
          <h1 className="text-headline-large text-label">{t("first_apps_title")}</h1>
          <p className="text-body-medium text-label2">{t("first_apps_body")}</p>
        </div>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {apps.map((app, i) => (
              <motion.div key={app.id} {...rowMotion}>
                <FirstAppRow app={app} bundled={bundled} checked={selected.has(app.id)} separator={i > 0} onToggle={onToggle} />
              </motion.div>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </div>
      <div className="flex flex-col px-4 pt-2">
        <button
          type="button"
          onClick={onStart}
          disabled={selected.size === 0}
          className="h-12 w-full rounded-full bg-tint text-label-large text-grouped transition-opacity duration-200 disabled:opacity-38"
        >
          {t("first_apps_start")}
        </button>
        <button type="button" onClick={onSkip} className="min-h-12 w-full text-label-large text-tint">
          {t("first_apps_skip")}
        </button>
      </div>
    </div>
  );
}

/** One app: tile, name and description, and a tint check that eases in when the row is ticked. */
function FirstAppRow({
  app,
  bundled,
  checked,
  separator,
  onToggle,
}: {
  app: StoreAppOut;
  bundled: Bundled;
  checked: boolean;
  separator: boolean;
  onToggle: (appId: string) => void;
}) {
  const { t } = useT();
  const enabled = selectable(app);
  const entry = Object.hasOwn(bundled, app.id) ? bundled[app.id] : undefined;
  // A locked row dims its tile and text, but not the Premium pill that says why it is locked.
  const dim = `transition-opacity duration-200 ${enabled ? "" : "opacity-38"}`;
  return (
    <button
      type="button"
      role="checkbox"
      aria-checked={checked}
      disabled={!enabled}
      onClick={() => onToggle(app.id)}
      className="relative flex min-h-18 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
    >
      {separator && <span aria-hidden className="pointer-events-none absolute end-0 top-0 h-px bg-hairline" style={{ insetInlineStart: TEXT_INDENT }} />}
      <span className={dim}>
        <AppTile icon={appIconOf(app.id, bundled, app.icon)} accent={accentOf(app.id, bundled)} size={TILE} />
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <span className={`max-w-full truncate text-title-medium text-label ${dim}`}>{appNameOf(app.id, bundled, app.name, t)}</span>
          {app.premium && <PremiumPill />}
        </span>
        {entry && <span className={`line-clamp-2 text-body-small text-label2 ${dim}`}>{t(entry.descriptionKey)}</span>}
      </span>
      {/* A fixed slot, so the row does not reflow as the check comes and goes. */}
      <span className="grid size-6 shrink-0 place-items-center text-tint">
        <AnimatePresence initial={false}>
          {checked && (
            <motion.span key="check" className="grid" initial={{ opacity: 0, scale: 0 }} animate={{ opacity: 1, scale: 1 }} exit={{ opacity: 0, scale: 0 }} transition={fast}>
              <Icon name="superin_ic_check" size={24} />
            </motion.span>
          )}
        </AnimatePresence>
      </span>
    </button>
  );
}
