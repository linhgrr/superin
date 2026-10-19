"use client";
import { motion } from "motion/react";
import { medium } from "./motion";

/**
 * The iOS switch's look alone: a 51×31 track, tint when on, and a thumb that springs across. The thumb
 * moves by layout (justify start/end), so it slides the right way in RTL too.
 */
function SwitchTrack({ checked }: { checked: boolean }) {
  return (
    <span
      aria-hidden
      className={`flex h-[31px] w-[51px] shrink-0 rounded-full p-0.5 transition-colors duration-200 ${checked ? "justify-end bg-tint" : "justify-start bg-gray-fill"}`}
    >
      <motion.span layout="position" transition={medium} className="size-[27px] rounded-full bg-segment-thumb shadow-sm" />
    </span>
  );
}

/**
 * A label and the switch, the whole row the `role="switch"` target (Compose's `toggleable` row with
 * `Switch(onCheckedChange = null)`); the track is only its look.
 */
export function SwitchRow({ label, checked, onChange }: { label: string; checked: boolean; onChange(checked: boolean): void }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      onClick={() => onChange(!checked)}
      className="flex min-h-12 w-full items-center gap-2 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
    >
      <span className="min-w-0 flex-1 text-body-large text-label">{label}</span>
      <SwitchTrack checked={checked} />
    </button>
  );
}
