"use client";
import { useId } from "react";
import { AnimatePresence, motion } from "motion/react";
import { formatDate, isoWeekday, weekdayName } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { fast } from "@/platform/ui/motion";
import { weekDays } from "./habitsLogic";

/**
 * A habit's name, streak and seven dots (HabitWeek.kt): the chat card's body and each screen row's (spec §3.4, §3.5).
 *
 * @param week seven booleans, oldest first, ending at `anchor`, true where checked in.
 * @param anchor the last dot's day, drawn in tint: today on the screen, the check-in day on a card.
 * @param onToggle omitted draws the dots read-only (the chat card); otherwise each dot toggles its own day.
 * @param nameId the name's element id, for a caller that describes its own controls by it (the card's action).
 */
export function HabitBody({ name, nameId: givenId, streak, week, anchor, onToggle }: {
  name: string;
  nameId?: string;
  streak: number;
  week: readonly boolean[];
  anchor: string;
  onToggle?(day: string, checked: boolean): void;
}) {
  const { plural } = useT();
  const ownId = useId();
  const nameId = givenId ?? ownId;
  return (
    <div className="flex flex-col gap-2">
      <span id={nameId} className="line-clamp-2 text-title-medium break-words text-label">{name}</span>
      <span className="flex items-center gap-1">
        <Icon name="habits_ic_app" size={20} className="shrink-0 text-tint" />
        <span className="text-body-medium text-label">{plural("habits_streak", streak, streak)}</span>
      </span>
      <div className="flex w-full">
        {weekDays(anchor).map((day, i) => (
          <DayDot
            key={day}
            day={day}
            checked={week[i]}
            anchor={day === anchor}
            nameId={nameId}
            onToggle={onToggle && ((on) => onToggle(day, on))}
          />
        ))}
      </div>
    </div>
  );
}

/**
 * One day: the dot over its narrow weekday. On the screen a checkbox named by its date and described by the habit,
 * so a rotor of dots says whose day each one is; on a card it only states whether its day is checked in, and stays
 * under the card's open overlay so a tap on it opens the card.
 */
function DayDot({ day, checked, anchor, nameId, onToggle }: {
  day: string;
  checked: boolean;
  anchor: boolean;
  nameId: string;
  onToggle?(checked: boolean): void;
}) {
  const { locale } = useT();
  const face = (
    <>
      <DotFace checked={checked} anchor={anchor} />
      {/* The dot's label already names the day. */}
      <span aria-hidden className={`text-label-small transition-colors duration-200 ${anchor ? "text-tint" : "text-label2"}`}>
        {weekdayName(isoWeekday(day), locale, "narrow")}
      </span>
    </>
  );
  const common = {
    role: "checkbox",
    "aria-checked": checked,
    "aria-label": formatDate(day, locale),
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
 * soft tint with a tint check; today not yet is a ring, so it reads apart from any other day. A toggle eases the
 * fill and the ring, and the check scales and fades in with them.
 */
function DotFace({ checked, anchor }: { checked: boolean; anchor: boolean }) {
  const fill = checked ? (anchor ? "bg-tint" : "bg-tint-soft") : anchor ? "bg-card" : "bg-gray-fill";
  return (
    <span
      className={`grid size-8 place-items-center rounded-full border-2 transition-[background-color,border-color,opacity,scale] duration-200 group-active:scale-90 group-active:opacity-60 ${fill} ${
        anchor && !checked ? "border-tint" : "border-transparent"
      } ${anchor ? "text-grouped" : "text-tint"}`}
    >
      <AnimatePresence initial={false}>
        {checked && (
          <motion.span
            key="check"
            initial={{ opacity: 0, scale: 0.5 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.5 }}
            transition={fast}
            className="grid"
          >
            <Icon name="habits_ic_check" size={18} />
          </motion.span>
        )}
      </AnimatePresence>
    </span>
  );
}
