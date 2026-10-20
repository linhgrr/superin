"use client";
import { useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { Mascot, type MascotPose } from "@/platform/ui/Mascot";
import { fast, medium } from "@/platform/ui/motion";

const PAGES: { pose: MascotPose; title: string; body: string }[] = [
  { pose: "idle", title: "intro_meet_title", body: "intro_meet_body" },
  { pose: "listen", title: "intro_say_title", body: "intro_say_body" },
  { pose: "happy", title: "intro_apps_title", body: "intro_apps_body" },
];

/** Three pages that sell the idea; reaching the end, by Next or Skip, is what counts as seeing them. */
export function IntroScreen({ onFinish }: { onFinish: () => void }) {
  const { t } = useT();
  const [page, setPage] = useState(0);
  const { pose, title, body } = PAGES[page];
  const last = page === PAGES.length - 1;
  return (
    <div className="mx-auto flex h-full w-full max-w-[480px] flex-col pt-[env(safe-area-inset-top)] pb-[env(safe-area-inset-bottom)]">
      <div className="relative flex-1 overflow-hidden">
        <AnimatePresence mode="wait" initial={false}>
          <motion.div
            key={page}
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={fast}
            className="absolute inset-0 flex flex-col items-center justify-center gap-4 overflow-y-auto p-4 text-center"
          >
            <Mascot pose={pose} size={160} />
            <h1 className="text-headline-large text-label">{t(title)}</h1>
            <p className="text-body-large text-label2">{t(body)}</p>
          </motion.div>
        </AnimatePresence>
      </div>
      <div className="flex items-center justify-between px-4 py-2">
        <button type="button" onClick={onFinish} className="px-4 py-3 text-label-large text-tint">
          {t("intro_skip")}
        </button>
        <div role="img" aria-label={t("intro_page", page + 1, PAGES.length)} className="flex items-center gap-2">
          {PAGES.map((_, i) => (
            // A layout (transform) animation, so reduced motion snaps it; a scaleX would squash the pill's ends.
            <motion.span
              key={i}
              layout
              transition={medium}
              style={{ borderRadius: 4 }}
              className={`h-2 transition-colors duration-200 ${i === page ? "w-5 bg-tint" : "w-2 bg-outline"}`}
            />
          ))}
        </div>
        <button
          type="button"
          onClick={() => (last ? onFinish() : setPage(page + 1))}
          className="rounded-full bg-tint px-6 py-3 text-label-large text-grouped"
        >
          {t("intro_next")}
        </button>
      </div>
    </div>
  );
}
