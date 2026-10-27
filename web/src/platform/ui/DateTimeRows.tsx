"use client";
import { useRef, type ReactNode } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import { formatDate, formatTime, pickedDay } from "../dates";
import { useT } from "../i18n";
import { Icon } from "./Icon";
import { Separator } from "./InsetGroup";
import { fadeMotion, fast } from "./motion";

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
 * shows `placeholder` (and is read as "label, placeholder"), and the picker opens on today.
 *
 * `onClear` makes the day optional (Reminders' Ends going back to "Never"). A set day then shows a remove button
 * named `clearLabel` at the row's end, since iOS's own Reset is hard to find in the wheel and may restore rather than
 * clear. The picker's Clear ("") calls `onClear` too; without `onClear` it is ignored.
 */
export function DateRow({ label, value, min, max, placeholder, onChange, onClear, clearLabel, separator }: {
  label: string;
  value: string | null;
  min?: string;
  max?: string;
  placeholder?: string;
  onChange(v: string): void;
  onClear?: () => void;
  clearLabel?: string;
  separator?: boolean;
}) {
  const { locale } = useT();
  const input = useRef<HTMLInputElement>(null);
  const empty = value === null;
  return (
    <PickerRow label={label} shown={empty ? (placeholder ?? "") : formatDate(value, locale)} separator={separator}>
      <input
        ref={input}
        type="date"
        value={value ?? ""}
        min={min}
        max={max}
        aria-label={empty && placeholder ? `${label}, ${placeholder}` : label}
        onChange={(e) => {
          const day = pickedDay(e.target.value, min, max);
          if (day !== null) onChange(day);
          else onClear?.();
        }}
        className={NATIVE}
      />
      <AnimatePresence initial={false}>
        {onClear && !empty && (
          <ClearDay
            key="clear"
            label={clearLabel}
            onClear={(byKeyboard) => {
              onClear();
              // The button leaves with the day: a keyboard user's focus goes back to the row rather than to the page.
              // Not after a tap: focusing a date input inside a tap opens iOS's wheel.
              if (byKeyboard) input.current?.focus({ preventScroll: true });
            }}
          />
        )}
      </AnimatePresence>
    </PickerRow>
  );
}

/**
 * The remove control at a set day's end (LoanSheet's ClearDue): a 44px target over the row's transparent input,
 * growing in and out so the value beside it slides instead of jumping. On its way out it is neither read nor tappable.
 */
function ClearDay({ label, onClear }: { label?: string; onClear(byKeyboard: boolean): void }) {
  const present = useIsPresent();
  return (
    <motion.button
      type="button"
      aria-label={label}
      // detail is 0 for a click the keyboard made (Enter, Space), 1+ for a pointer's.
      onClick={(event) => onClear(event.detail === 0)}
      aria-hidden={present ? undefined : true}
      tabIndex={present ? undefined : -1}
      style={present ? undefined : { pointerEvents: "none" }}
      initial={{ opacity: 0, width: 0 }}
      animate={{ opacity: 1, width: 44 }}
      exit={{ opacity: 0, width: 0 }}
      transition={fast}
      // -my keeps the 44px target from growing the 48px row.
      className="relative -my-2.5 grid h-11 shrink-0 place-items-center overflow-hidden text-label2"
    >
      <Icon name="superin_ic_close" size={20} />
    </motion.button>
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
