"use client";
import { useId } from "react";
import { AnimatePresence, motion } from "motion/react";
import { formatDate, isoWeekday, weekdayName } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { Wing } from "@/platform/ui/Brand";
import { Icon } from "@/platform/ui/Icon";
import { fadeMotion, fast } from "@/platform/ui/motion";
import { NOT_PAUSED, weekDays } from "./habitsLogic";

/**
 * A habit's name, streak and seven dots (HabitWeek.kt): the chat card's body and each screen row's (spec §3.4, §3.5).
 *
 * @param week seven booleans, oldest first, ending at `anchor`, true where checked in.
 * @param anchor the last dot's day, drawn in tint: today on the screen, the check-in day on a card.
 * @param weekPaused aligned with `week`, true where the day was paused: drawn as a dash unless checked.
 * @param pausedLabel non-null while the habit is paused (the screen only): the name and the streak dim, the streak
 *   takes a pause glyph, and this reads under the name. The dots stay at full strength: they are the check-in
 *   control, and a check-in on a paused day counts.
 * @param onResume with `pausedLabel`, a trailing Resume on the streak line; `resumeDisabled` while a write is in flight.
 * @param onToggle omitted draws the dots read-only (the chat card); otherwise each dot toggles its own day.
 * @param nameId the name's element id, for a caller that describes its own controls by it (the card's action).
 */
export function HabitBody({
  name, nameId: givenId, streak, week, anchor, weekPaused = NOT_PAUSED, pausedLabel = null, onResume, resumeDisabled = false, onToggle,
}: {
  name: string;
  nameId?: string;
  streak: number;
  week: readonly boolean[];
  anchor: string;
  weekPaused?: readonly boolean[];
  pausedLabel?: string | null;
  onResume?(): void;
  resumeDisabled?: boolean;
  onToggle?(day: string, checked: boolean): void;
}) {
  const ownId = useId();
  const nameId = givenId ?? ownId;
  const paused = pausedLabel !== null;
  const dim = dimMotion(paused);
  // No gap: the subtitle's opens and closes with it (AnimatedRow).
  return (
    <div className="flex flex-col">
      <motion.span {...dim} id={nameId} className="line-clamp-2 text-title-medium break-words text-label">{name}</motion.span>
      <AnimatedRow shown={paused} className="pt-1">
        {/* "Paused" becomes "Paused · back …" by cross-fading; only the current one is spoken. */}
        <span className="relative grid">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={pausedLabel ?? ""} className="text-body-medium text-label2">{pausedLabel}</FadeSwap>
          </AnimatePresence>
        </span>
      </AnimatedRow>
      <StreakLine
        streak={streak}
        paused={paused}
        dim={dim}
        nameId={nameId}
        onResume={paused ? onResume : undefined}
        resumeDisabled={resumeDisabled}
      />
      <div className="flex w-full pt-2">
        {weekDays(anchor).map((day, i) => (
          <DayDot
            key={day}
            day={day}
            checked={week[i]}
            paused={weekPaused[i] ?? false}
            anchor={day === anchor}
            nameId={nameId}
            onToggle={onToggle && ((on) => onToggle(day, on))}
          />
        ))}
      </div>
    </div>
  );
}

/** A paused row's name and streak (plan 2c ruling 9). */
const PAUSED_OPACITY = 0.6;

/**
 * Spread onto what a pause dims: the name and the streak, never the subtitle or Resume, which are what a paused row
 * is about, nor the dots, the check-in control. Eased (animateFloatAsState on Android); no fade on mount.
 */
const dimMotion = (paused: boolean) =>
  ({ animate: { opacity: paused ? PAUSED_OPACITY : 1 }, initial: false, transition: fast }) as const;

/**
 * `[flame or pause] 12-day streak … Resume` (HabitWeek.kt StreakLine): the glyph cross-fades, Resume comes and goes
 * with the pause. `relative`, so Resume sits above the row's open button; an outgoing Resume is inert (FadeSwap).
 */
function StreakLine({ streak, paused, dim, nameId, onResume, resumeDisabled }: {
  streak: number;
  paused: boolean;
  dim: ReturnType<typeof dimMotion>;
  /** Describes Resume, so a list of paused habits does not read as a row of identical Resumes. */
  nameId: string;
  onResume?: () => void;
  resumeDisabled: boolean;
}) {
  const { t, plural } = useT();
  // Resume's 48px target hangs over the line by its negative margin, so a paused row is no taller than an active one.
  return (
    <div className="flex items-center gap-1 pt-2">
      <motion.span {...dim} className="flex min-w-0 flex-1 items-center gap-1">
        <span className="relative grid size-5 shrink-0">
          <AnimatePresence initial={false}>
            <motion.span key={paused ? "pause" : "flame"} {...fadeMotion} className="absolute inset-0 grid">
              <Icon name={paused ? "habits_ic_pause" : "habits_ic_app"} size={20} className={paused ? "text-label2" : "text-tint"} />
            </motion.span>
          </AnimatePresence>
        </span>
        <span className="text-body-medium text-label">{plural("habits_streak", streak, streak)}</span>
      </motion.span>
      <AnimatePresence mode="popLayout" initial={false}>
        {onResume && (
          <FadeSwap key="resume" className="relative -my-3.5 -me-3 shrink-0">
            <button
              type="button"
              onClick={onResume}
              disabled={resumeDisabled}
              aria-describedby={nameId}
              className="min-h-12 rounded-full px-3 text-label-large text-tint transition-opacity duration-200 active:opacity-60 disabled:opacity-38"
            >
              {t("habits_resume")}
            </button>
          </FadeSwap>
        )}
      </AnimatePresence>
    </div>
  );
}

/**
 * One day: the dot over its narrow weekday. On the screen a checkbox named by its date and described by the habit,
 * so a rotor of dots says whose day each one is; on a card it only states whether its day is checked in, and stays
 * under the card's open overlay so a tap on it opens the card.
 */
function DayDot({ day, checked, paused, anchor, nameId, onToggle }: {
  day: string;
  checked: boolean;
  paused: boolean;
  anchor: boolean;
  nameId: string;
  onToggle?(checked: boolean): void;
}) {
  const { t, locale } = useT();
  // First of: checked, the paused dash, the today ring (Fable gate 2c item 3).
  const dash = paused && !checked;
  const date = formatDate(day, locale);
  const face = (
    <>
      <DotFace checked={checked} dash={dash} anchor={anchor} />
      {/* The dot's label already names the day. */}
      <span aria-hidden className={`text-label-small transition-colors duration-200 ${anchor ? "text-tint" : "text-label2"}`}>
        {weekdayName(isoWeekday(day), locale, "narrow")}
      </span>
    </>
  );
  const common = {
    role: "checkbox",
    "aria-checked": checked,
    "aria-label": dash ? t("habits_dot_paused", date) : date,
    "aria-describedby": nameId,
  } as const;
  const column = "flex min-w-0 flex-1 flex-col items-center gap-1 py-1";
  if (!onToggle) {
    return <span {...common} aria-readonly className={column}>{face}</span>;
  }
  // `relative`, above the row's open button. Its whole column is the target: about 44px wide at 375 (seven share
  // the row) and 57px tall, Apple's 44pt minimum. A press dims the dot at once (Kotlin's ripple), since the dot's
  // own change waits for the server's answer.
  return (
    <button type="button" {...common} onClick={() => onToggle(!checked)} className={`group relative ${column} min-h-12`}>
      {face}
    </button>
  );
}

/**
 * The 32px dot (HabitWeek.kt DotFace). Checked today is the tint with an on-tint check, checked another day the
 * soft tint with a tint check; today not yet is a ring, so it reads apart from any other day. A paused day not
 * checked in is a short dash and no disc. A toggle eases the fill and the ring, and the check and the dash scale and
 * fade in with them.
 */
function DotFace({ checked, dash, anchor }: { checked: boolean; dash: boolean; anchor: boolean }) {
  const fill = checked ? (anchor ? "bg-tint" : "bg-tint-soft") : dash ? "bg-transparent" : anchor ? "bg-card" : "bg-gray-fill";
  return (
    <span
      className={`grid size-8 place-items-center rounded-full border-2 transition-[background-color,border-color,opacity,scale] duration-200 group-active:scale-95 group-active:opacity-60 ${fill} ${
        anchor && !checked && !dash ? "border-tint" : "border-transparent"
      } ${anchor ? "text-grouped" : "text-tint"}`}
    >
      <AnimatePresence initial={false}>
        {dash && (
          <motion.span
            key="dash"
            initial={{ opacity: 0, scale: 0.5 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.5 }}
            transition={fast}
            className="col-start-1 row-start-1 h-[3px] w-3.5 rounded-full bg-label"
          />
        )}
        {checked && (
          <motion.span
            key="check"
            initial={{ opacity: 0, scale: 0.5 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.5 }}
            transition={fast}
            className="col-start-1 row-start-1 grid"
          >
            <Wing size={18} />
          </motion.span>
        )}
      </AnimatePresence>
    </span>
  );
}
