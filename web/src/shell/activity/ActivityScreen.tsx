"use client";
import { useEffect, useEffectEvent, useMemo, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { Bundled } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { serverTimeMillis } from "@/platform/serverTime";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { rowMotion } from "@/platform/ui/motion";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { useSnackbar } from "@/platform/ui/Snackbar";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { BUNDLED_BY_ID } from "../bundled";
import { dayNumber } from "../chat/presentation";
import { useStoreState, type StoreController } from "../store/StoreController";
import type { StoreAppOut } from "../store/storeApi";
import type { ActivityOut } from "./activityApi";
import { useActivityState, type ActivityContent, type ActivityController } from "./ActivityController";
import { activityDays, activityTarget, type ActivityTarget } from "./activityPresentation";
import { ActivityRow } from "./ActivityRow";

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

/** The controller is the shell's, like the Store's; every visit refreshes, so a return shows what happened since. */
export function ActivityRoute({
  activity,
  storeApps,
  onOpen,
  bundled = BUNDLED_BY_ID,
}: {
  activity: ActivityController;
  storeApps: StoreController;
  onOpen: (target: ActivityTarget) => void;
  bundled?: Bundled;
}) {
  const state = useActivityState(activity);
  const store = useStoreState(storeApps);
  useEffect(() => {
    activity.refresh();
  }, [activity]);
  // Once per visit: a screen left open across midnight keeps yesterday's labels until re-entry. Accepted.
  const [{ timeZone, now }] = useState(() => ({
    timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
    now: Date.now(),
  }));
  return (
    <ActivityScreen
      state={state}
      bundled={bundled}
      apps={store.kind === "data" ? store.value.apps : []}
      timeZone={timeZone}
      now={now}
      onRefresh={() => activity.refresh()}
      onLoadMore={() => activity.loadMore()}
      onRow={(row) => onOpen(activityTarget(row, storeApps.entitledAppIds(), new Set(Object.keys(bundled))))}
      onErrorShown={() => activity.errorShown()}
    />
  );
}

/**
 * Activity in the flat-frosted frame (ActivityScreen.kt): under the shell's Back circle, a large title,
 * then each day's header over that day's rows as one inset group.
 */
export function ActivityScreen({
  state,
  bundled,
  apps,
  timeZone,
  now,
  onRefresh,
  onLoadMore,
  onRow,
  onErrorShown,
}: {
  state: ScreenState<ActivityContent>;
  bundled: Bundled;
  apps: readonly StoreAppOut[];
  timeZone: string;
  /** Epoch millis of "today", read once per visit. */
  now: number;
  onRefresh: () => void;
  onLoadMore: () => void;
  onRow: (row: ActivityOut) => void;
  onErrorShown: () => void;
}) {
  const translator = useT();
  const { t } = translator;
  const snackbar = useSnackbar();
  const data = state.kind === "data" ? state : null;

  // Shown once per error, then reported shown as it goes; Retry only for a failed reload.
  const showError = useEffectEvent((message: UserMessage) =>
    snackbar.show({
      text: resolve(translator, message),
      action: data?.reloadFailed ? { label: t("superin_action_retry"), onClick: onRefresh } : undefined,
      onDismiss: onErrorShown,
    }),
  );
  const error = data?.error;
  useEffect(() => {
    if (error) showError(error);
  }, [error]);

  return (
    <div className="flex flex-1 flex-col">
      <ScreenContent state={state} onRetry={onRefresh} title={t("activity_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={data?.refreshing === true} onRefresh={onRefresh}>
            <ActivityList
              content={content}
              bundled={bundled}
              apps={apps}
              timeZone={timeZone}
              now={now}
              onLoadMore={onLoadMore}
              onRow={onRow}
            />
          </PullToRefresh>
        )}
      </ScreenContent>
    </div>
  );
}

function ActivityList({ content, bundled, apps, timeZone, now, onLoadMore, onRow }: {
  content: ActivityContent;
  bundled: Bundled;
  apps: readonly StoreAppOut[];
  timeZone: string;
  now: number;
  onLoadMore: () => void;
  onRow: (row: ActivityOut) => void;
}) {
  const { t, locale } = useT();
  const days = useMemo(() => activityDays(content.items, timeZone), [content.items, timeZone]);
  const today = dayNumber(now, timeZone);
  const clock = useMemo(() => new Intl.DateTimeFormat(locale, { timeStyle: "short", timeZone }), [locale, timeZone]);
  // `day` is a calendar day number, so it is formatted as that UTC day whatever the user's zone.
  const dated = useMemo(
    () => new Intl.DateTimeFormat(locale, { weekday: "long", day: "numeric", month: "long", timeZone: "UTC" }),
    [locale],
  );
  const dayLabel = (day: number) =>
    day === today ? t("chat_history_today") : day === today - 1 ? t("chat_history_yesterday") : dated.format(day * 86_400_000);
  return (
    <div className="relative flex flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...ITEM}>
          <LargeTitle>{t("activity_title")}</LargeTitle>
        </motion.div>
        {days.length === 0 && (
          <motion.div key="empty" {...ITEM} className="flex min-h-[50dvh] flex-col justify-center">
            <IllustratedState pose="rest" title={t("activity_empty_title")} body={t("activity_empty_body")} />
          </motion.div>
        )}
        {days.map(({ day, rows }) => (
          <motion.div key={`day-${day}`} {...ITEM}>
            <SectionHeader>{dayLabel(day)}</SectionHeader>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {rows.map((row, i) => (
                  <motion.div key={row.id} {...rowMotion}>
                    <ActivityRow
                      row={row}
                      bundled={bundled}
                      apps={apps}
                      time={clock.format(serverTimeMillis(row.created_at))}
                      separator={i > 0}
                      onClick={() => onRow(row)}
                    />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        ))}
        {content.nextCursor !== null && (
          <motion.div key="more" {...ITEM} className="flex justify-center pt-2">
            <button type="button" onClick={onLoadMore} className="min-h-12 px-4 text-label-large text-tint">
              {t("superin_action_load_more")}
            </button>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
