"use client";
import { motion } from "motion/react";
import { medium } from "./motion";

/**
 * iOS's segmented control (FloatingChrome.kt CapsuleSegmentedControl): a gray capsule track, the
 * selected segment a raised thumb that slides between segments. Each segment is a tab, or a radio when
 * `role` says the control is a form choice (Reminders' repeat, Journal's mood), 48px tall for touch,
 * the 34px track drawn inside. A label never ellipsises: with more than three options every label
 * takes the small size (CSS cannot measure one shared size, so it steps by count); a label that still
 * does not fit wraps to two lines, and the track and thumb grow with the row.
 *
 * @param label names the group for a screen reader.
 */
export function CapsuleSegmentedControl<T extends string>({ options, selected, onSelect, role = "tab", label }: {
  options: readonly { value: T; label: string }[];
  selected: T;
  onSelect(v: T): void;
  role?: "tab" | "radio";
  label?: string;
}) {
  const index = options.findIndex((o) => o.value === selected);
  const text = options.length <= 3 ? "text-label-large" : "text-label-small";
  return (
    <div role={role === "tab" ? "tablist" : "radiogroup"} aria-label={label} className="relative flex min-h-12 px-0.5">
      <span aria-hidden className="absolute inset-x-0 inset-y-1 rounded-md bg-gray-fill" />
      {index >= 0 && (
        // The thumb's band: the track less 2px a side, as are the segments, so it follows the row's height and never sets it.
        <span aria-hidden className="absolute inset-x-0.5 inset-y-[6px]">
          <motion.span
            initial={false}
            animate={{ x: `${index * 100}%` }}
            transition={medium}
            className="block h-full rounded-[10px] border border-hairline bg-segment-thumb"
            style={{ width: `${100 / options.length}%` }}
          />
        </span>
      )}
      {options.map((o) => {
        const on = o.value === selected;
        return (
          <button
            key={o.value}
            type="button"
            role={role}
            aria-selected={role === "tab" ? on : undefined}
            aria-checked={role === "radio" ? on : undefined}
            onClick={() => onSelect(o.value)}
            // Inside the touch box: a wrapped label stays within the thumb.
            className={`relative min-h-12 min-w-0 flex-1 px-2 py-2 text-center break-words transition-colors ${on ? "text-label" : "text-label2 hover:text-label"} ${text}`}
          >
            {o.label}
          </button>
        );
      })}
    </div>
  );
}
