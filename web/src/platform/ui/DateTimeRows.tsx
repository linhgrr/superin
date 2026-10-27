"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { formatDate, formatTime, pickedDay } from "../dates";
import { useT } from "../i18n";
import { Separator } from "./InsetGroup";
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
      {separator && <Separator />}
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

/**
 * A calendar day row. A day outside `min`..`max` becomes the nearer bound. A null `value` is no day yet: the row
 * shows `placeholder`, and the picker opens on today. The picker's own Clear ("") calls `onClear` when it is given
 * (an optional day going back to none, e.g. Reminders' Ends "Never"), and is ignored otherwise.
 */
export function DateRow({ label, value, min, max, placeholder, onChange, onClear, separator }: {
  label: string;
  value: string | null;
  min?: string;
  max?: string;
  placeholder?: string;
  onChange(v: string): void;
  onClear?: () => void;
  separator?: boolean;
}) {
  const { locale } = useT();
  return (
    <PickerRow label={label} shown={value === null ? (placeholder ?? "") : formatDate(value, locale)} separator={separator}>
      <input
        type="date"
        value={value ?? ""}
        min={min}
        max={max}
        aria-label={label}
        onChange={(e) => {
          const day = pickedDay(e.target.value, min, max);
          if (day !== null) onChange(day);
          else onClear?.();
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
