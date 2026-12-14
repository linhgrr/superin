"use client";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { daysInMonth } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { RaisedCard } from "@/platform/ui/InsetGroup";
import { fast } from "@/platform/ui/motion";
import type { Entry } from "./journalApi";
import { dominantMood, moodIcon, moodLabelKey, moodScore, trendPoints } from "./journalLogic";

/** The line's dot radius, and where great and bad sit: level with the 24px axis glyphs' centres (JournalScreen.kt). */
const DOT = 4;
const EDGE = 12;

/** How long the line takes to draw itself in. */
const DRAW = { duration: 0.5, ease: fast.ease } as const;

/**
 * The month's mood line (JournalScreen.kt MoodTrendCard, spec §5.4), drawn as plain SVG with no chart library: great
 * and bad glyphs on the y axis's ends, a dashed line at Okay, the line through each logged day, and a dot per day.
 * Read to a screen reader as one sentence, "3 days logged · mostly great", on a node that stays through a month
 * step, so the outgoing line never adds a second one.
 */
export function MoodTrendCard({ month, entries }: { month: string; entries: readonly Entry[] }) {
  const { t, plural, locale } = useT();
  const points = trendPoints(entries);
  const mostly = dominantMood(entries);
  const mood = mostly ? t(moodLabelKey(mostly)).toLocaleLowerCase(locale) : "";
  return (
    <RaisedCard className="flex flex-col gap-2 p-4">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-title-small text-label">{t("journal_mood_trend")}</h2>
        <span aria-hidden className="text-body-small text-label2">
          {plural("journal_trend_summary", points.length, points.length, mood)}
        </span>
      </div>
      <div role="img" aria-label={plural("journal_trend_summary", points.length, points.length, mood)} className="flex h-24 gap-2">
        <div aria-hidden className="flex flex-col justify-between text-label2">
          <Icon name={moodIcon("great")} />
          <Icon name={moodIcon("bad")} />
        </div>
        <MoodLine points={points} days={daysInMonth(month)} />
      </div>
    </RaisedCard>
  );
}

/**
 * x = day of the month, y = score. Drawn in the box's own pixels, measured, so the dots stay round and the stroke
 * 2px at any width. A new month or a changed point set cross-fades the old line out while the new one draws in.
 */
function MoodLine({ points, days }: { points: readonly [number, number][]; days: number }) {
  const box = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState<{ w: number; h: number } | null>(null);
  // MotionConfig's reducedMotion spares only transforms; a drawn path must stop too.
  const still = useReducedMotion() ?? false;
  useEffect(() => {
    const observer = new ResizeObserver(([e]) => setSize({ w: e.contentRect.width, h: e.contentRect.height }));
    observer.observe(box.current!);
    return () => observer.disconnect();
  }, []);
  const range = moodScore("great") - moodScore("bad");
  const x = (day: number, w: number) => DOT + ((w - 2 * DOT) * (day - 1)) / (days - 1);
  const y = (score: number, h: number) => EDGE + ((h - 2 * EDGE) * (moodScore("great") - score)) / range;
  return (
    <div ref={box} aria-hidden className="relative min-w-0 flex-1">
      {size && (
        <svg width={size.w} height={size.h} className="absolute inset-0 overflow-visible">
          <line
            x1={0}
            x2={size.w}
            y1={y(moodScore("okay"), size.h)}
            y2={y(moodScore("okay"), size.h)}
            strokeWidth={1}
            strokeDasharray={`${DOT} ${DOT}`}
            className="stroke-hairline"
          />
          <AnimatePresence>
            <motion.g key={`${days}:${points.join(";")}`} initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast}>
              <motion.polyline
                points={points.map(([d, s]) => `${x(d, size.w)},${y(s, size.h)}`).join(" ")}
                initial={still ? false : { pathLength: 0 }}
                animate={{ pathLength: 1 }}
                transition={DRAW}
                strokeWidth={2}
                strokeLinecap="round"
                strokeLinejoin="round"
                className="fill-none stroke-tint"
              />
              {points.map(([d, s]) => (
                <circle key={d} cx={x(d, size.w)} cy={y(s, size.h)} r={DOT} className="fill-tint" />
              ))}
            </motion.g>
          </AnimatePresence>
        </svg>
      )}
    </div>
  );
}
