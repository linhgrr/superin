"use client";
import { useT } from "../i18n";

export type StatusTone = "neutral" | "positive" | "attention";

// Neutral reads `label`, not label2: label2 on gray-fill is under AA (Components.kt).
const TONES: Record<StatusTone, string> = {
  neutral: "bg-gray-fill text-label",
  positive: "bg-tint-soft text-tint",
  attention: "bg-red-soft text-red",
};

/** A small capsule naming a state: a quiet fact, a good state, or one that needs the user. */
export function StatusPill({ text, tone }: { text: string; tone: StatusTone }) {
  return (
    <span className={`inline-block max-w-full truncate whitespace-nowrap rounded-full px-2 py-1 text-label-small ${TONES[tone]}`}>
      {text}
    </span>
  );
}

/** The Premium badge (PremiumPill.kt). */
export function PremiumPill() {
  const { t } = useT();
  return <span className="shrink-0 text-label-medium tracking-normal text-label2">{t("store_badge_premium")}</span>;
}
