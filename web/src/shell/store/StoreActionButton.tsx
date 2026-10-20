"use client";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { useOnline } from "@/platform/online";
import { Icon } from "@/platform/ui/Icon";
import { fast } from "@/platform/ui/motion";
import type { StoreAction } from "./storeLogic";

const LABEL: Record<StoreAction, string> = { install: "action_install", open: "action_open", upgrade: "action_upgrade" };

/**
 * Busy keeps each pair (no disabled dimming), so the capsule does not fade into its row or card.
 * gray: the inset list's (gray fill, tint text). featured: white with Iris text, on the Iris card.
 * tint: the detail sheet's, tonal for Open.
 */
const colors = (variant: "gray" | "tint" | "featured", action: StoreAction) =>
  variant === "gray"
    ? "bg-gray-fill text-tint"
    : variant === "featured"
      ? "bg-white text-accent-iris"
      : action === "open"
        ? "bg-tint-soft text-tint"
        : "bg-tint text-grouped";

/**
 * Every Store capsule (StoreAction.kt): one label, busy state and shape wherever it sits. While busy
 * a spinner is drawn over the label, which stays laid out (invisible) so the button keeps its width,
 * and the button keeps the label as its name for VoiceOver.
 */
export function StoreActionButton({
  action,
  busy,
  onAction,
  variant,
}: {
  action: StoreAction;
  busy: boolean;
  onAction: (action: StoreAction) => void;
  variant: "gray" | "tint" | "featured";
}) {
  const { t } = useT();
  const name = t(LABEL[action]);
  const online = useOnline();
  // Offline, Install rests (spec decision 4); Open and Upgrade only navigate, so they stay. Dimmed, unlike busy, which keeps its colours under the spinner.
  const resting = action === "install" && !online;
  return (
    <button
      type="button"
      disabled={busy || resting}
      aria-label={name}
      aria-busy={busy}
      onClick={() => onAction(action)}
      className={`relative z-10 grid min-h-10 shrink-0 place-items-center rounded-full px-5 text-label-large transition-opacity duration-200 ${resting ? "opacity-38" : ""} ${colors(variant, action)}`}
    >
      <motion.span aria-hidden animate={{ opacity: busy ? 0 : 1 }} transition={fast} className="col-start-1 row-start-1">
        {name}
      </motion.span>
      {/* No initial={false}: a spinner mounted under it never turns. */}
      <AnimatePresence>
        {busy && (
          <motion.span
            key="spinner"
            aria-hidden
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={fast}
            className="col-start-1 row-start-1"
          >
            <Icon name="superin_ic_progress_activity" size={20} className="animate-spin" />
          </motion.span>
        )}
      </AnimatePresence>
    </button>
  );
}
