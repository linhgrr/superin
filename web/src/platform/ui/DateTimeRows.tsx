"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { clampDay, formatDate, formatTime } from "../dates";
import { useT } from "../i18n";
import { fadeMotion } from "./motion";

/**
 * An InsetRow-like line, the label on the left and the formatted value in tint on the right, with the
 * native input laid transparent over the whole row: a tap opens the iOS wheel, which replaces
 * Material's pickers. The input is what assistive tech reads, so the drawn text is hidden from it.
 */
function PickerRow({ label, shown, separator, children }: {
  label: string;
  shown: string;
  separator?: boolean;
  children: ReactNode;
}) {
  return (
    <div className="relative flex min-h-12 items-center gap-2 px-4 py-3">
      {separator && <div aria-hidden className="absolute start-4 end-0 top-0 h-px bg-hairline" />}
      {/* The label may change in place too (Reminders' "Starts on" becomes "Date"): it cross-fades as the value does. */}
      <span aria-hidden className="relative grid min-w-0 flex-1">
        <AnimatePresence mode="popLayout" initial={false}>
          <motion.span key={label} {...fadeMotion} className="text-body-large text-label">
            {label}
          </motion.span>
        </AnimatePresence>
      </span>
      {/* A change cross-fades the value, so a pick reads as a change, not a redraw. */}
      <AnimatePresence mode="popLayout" initial={false}>
        <motion.span key={shown} aria-hidden {...fadeMotion} className="shrink-0 text-body-large text-tint">
          {shown}
        </motion.span>
      </AnimatePresence>
      {children}
    </div>
  );
}

// 16px, so iOS does not zoom on focus.
const NATIVE = "absolute inset-0 size-full text-base opacity-0";

/** A calendar day row. iOS's Clear ("") is ignored, and a day past `max` becomes `max`. */
export function DateRow({ label, value, max, onChange, separator }: {
  label: string;
  value: string;
  max?: string;
  onChange(v: string): void;
  separator?: boolean;
}) {
  const { locale } = useT();
  return (
    <PickerRow label={label} shown={formatDate(value, locale)} separator={separator}>
      <input
        type="date"
        value={value}
        max={max}
        aria-label={label}
        onChange={(e) => {
          const v = e.target.value;
          if (v) onChange(max ? clampDay(v, max) : v);
        }}
        className={NATIVE}
      />
    </PickerRow>
  );
}

/** A wall-time row ("HH:mm"). iOS's Clear ("") is ignored. */
export function TimeRow({ label, value, onChange, separator }: {
  label: string;
  value: string;
  onChange(v: string): void;
  separator?: boolean;
}) {
  const { locale } = useT();
  return (
    <PickerRow label={label} shown={formatTime(value, locale)} separator={separator}>
      <input
        type="time"
        value={value}
        aria-label={label}
        onChange={(e) => e.target.value && onChange(e.target.value)}
        className={NATIVE}
      />
    </PickerRow>
  );
}
