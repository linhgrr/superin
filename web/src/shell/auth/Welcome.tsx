"use client";
import { useRef, type ReactNode, type Touch } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { Wordmark, Wing } from "@/platform/ui/Brand";
import { Icon } from "@/platform/ui/Icon";
import { Mascot, type MascotPose } from "@/platform/ui/Mascot";
import { medium } from "@/platform/ui/motion";

/** A single reminder, from request through to the card Superin returns. */
export function Welcome({ pose, step, children, skip, onSwipe }: {
  onSwipe?: (direction: -1 | 1) => void;
  pose: MascotPose;
  step?: number;
  children: ReactNode;
  skip?: ReactNode;
}) {
  const { t } = useT();
  const start = useRef<Touch | null>(null);
  return (
    <div className="welcome">
      <div className="welcome-frame">
        <header className="flex items-center justify-between">
          <Wordmark />
          {skip}
        </header>
        <main
          className="welcome-grid"
          onTouchStart={(event) => { start.current = event.touches.length === 1 ? event.touches[0] : null; }}
          onTouchEnd={(event) => {
            const from = start.current;
            start.current = null;
            if (!from || !onSwipe) return;
            const to = event.changedTouches[0];
            const dx = to.clientX - from.clientX;
            if (Math.abs(dx) > Math.max(52, Math.abs(to.clientY - from.clientY) * 2)) onSwipe(dx < 0 ? 1 : -1);
          }}
        >
          <div className="welcome-copy">{children}</div>
          <div className="stationery">
            <div className="notepaper" aria-hidden />
            <Mascot pose={pose} size={480} priority />
            {step !== undefined && (
              <AnimatePresence mode="wait" initial={false}>
                <motion.div
                  key={step}
                  className="paper-example"
                  initial={{ opacity: 0, y: 8 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, y: -4 }}
                  transition={medium}
                >
                  {step === 0 ? (
                    <>
                      <Icon name="superin_ic_chat" className="shrink-0 text-tint" />
                      <span>{t("intro_demo_prompt")}</span>
                    </>
                  ) : step === 2 ? (
                    <div className="flex w-full justify-evenly text-tint">
                      <Icon name="expenses_ic_app" size={32} />
                      <Icon name="habits_ic_app" size={32} />
                      <Icon name="shopping_ic_app" size={32} />
                    </div>
                  ) : (
                    <>
                      <Icon name="reminders_ic_app" className="shrink-0 text-tint" />
                      <div className="flex-1">
                        <div className="font-medium">{t("intro_demo_title")}</div>
                        <div className="text-body-small text-label2">{t("intro_demo_when")}</div>
                      </div>
                      <span className="text-tint"><Wing size={28} /></span>
                    </>
                  )}
                </motion.div>
              </AnimatePresence>
            )}
          </div>
        </main>
      </div>
    </div>
  );
}
