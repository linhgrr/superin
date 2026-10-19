"use client";
import { motion } from "motion/react";
import { medium } from "./motion";

/**
 * The iOS switch's look alone: a 51×31 track, tint when on, and a thumb that springs across. For a
 * row that is itself the `role="switch"` target (Compose's `toggleable` row with `Switch(onCheckedChange = null)`).
 * The thumb moves by layout (justify start/end), so it slides the right way in RTL too.
 */
export function SwitchTrack({ checked }: { checked: boolean }) {
  return (
    <span
      aria-hidden
      className={`flex h-[31px] w-[51px] shrink-0 rounded-full p-0.5 transition-colors duration-200 ${checked ? "justify-end bg-tint" : "justify-start bg-gray-fill"}`}
    >
      <motion.span layout="position" transition={medium} className="size-[27px] rounded-full bg-segment-thumb shadow-sm" />
    </span>
  );
}

/** The iOS switch as its own control. */
export function Switch({ checked, onChange, label, disabled }: {
  checked: boolean;
  onChange(checked: boolean): void;
  label: string;
  disabled?: boolean;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className="shrink-0 rounded-full disabled:opacity-50"
    >
      <SwitchTrack checked={checked} />
    </button>
  );
}
