"use client";
import { useEffect } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { useOnline } from "@/platform/online";
import { fast } from "@/platform/ui/motion";

/** The note's 32px and the 8px gap under it: what everything else above the tab bar is lifted by. */
const NOTE_SPACE = "40px";

/**
 * The one offline note (spec §4, "a needs-a-connection note"): a frosted capsule just above the tab bar while the
 * browser is offline, saying the screens show saved data. While it shows it sets `--offline-note` on <html>, which
 * lifts what else sits over the bar (the snackbar, a plugin's accessory, Chat's composer) and the scroll ends, so
 * nothing covers it. The live region stays mounted, so the note is announced, politely, as it appears.
 */
export function OfflineNote() {
  const online = useOnline();
  const { t } = useT();
  useEffect(() => {
    const root = document.documentElement;
    if (online) root.style.removeProperty("--offline-note");
    else root.style.setProperty("--offline-note", NOTE_SPACE);
    return () => void root.style.removeProperty("--offline-note");
  }, [online]);
  return (
    <div role="status" aria-live="polite" className="flex justify-center">
      <AnimatePresence initial={false}>
        {!online && (
          <motion.p
            key="offline"
            initial={{ opacity: 0, y: 8 }}
            // Enters a beat behind the 200 ms lift of what sits above the bar, so it never shows under it.
            animate={{ opacity: 1, y: 0, transition: { ...fast, delay: 0.1 } }}
            exit={{ opacity: 0, y: 8 }}
            transition={fast}
            className="mb-2 h-8 max-w-full truncate rounded-full border border-hairline bg-frosted px-4 text-label-medium leading-8 text-label2 backdrop-blur-xl"
          >
            {t("superin_offline_banner")}
          </motion.p>
        )}
      </AnimatePresence>
    </div>
  );
}
