"use client";
import { useEffect, useEffectEvent, useRef, type ReactNode } from "react";
import { AnimatePresence, animate, motion, useMotionValue, useTransform } from "motion/react";
import { useT } from "../i18n";
import { fast, medium } from "./motion";
import { Icon } from "./Icon";
import { PULL_THRESHOLD, pullCommits, pullOffset, pullTriggers } from "./pull";

const CIRCLE = "col-start-1 row-start-1 grid size-9 place-items-center rounded-full border border-hairline bg-frosted text-tint backdrop-blur-xl";

/** Every scroller from the touched element up is at its top, so a downward drag is a pull. */
function atTop(target: EventTarget | null): boolean {
  for (let n = target instanceof Element ? target : null; n; n = n.parentElement) if (n.scrollTop > 0) return false;
  return true;
}

/**
 * Pull-to-refresh (SuperinRefreshBox) for content inside a scroll container. Touch only: a mouse
 * or trackpad does nothing, as on Android, where the snackbar's Try again is the pointer path.
 * The content follows the finger (rubber-banded), and springs back on release; a release past
 * the threshold refreshes. A pull while `refreshing` does nothing.
 */
export function PullToRefresh({ refreshing, onRefresh, children, className }: {
  refreshing: boolean;
  onRefresh(): void;
  children: ReactNode;
  className?: string;
}) {
  const t = useT();
  const ref = useRef<HTMLDivElement>(null);
  const y = useMotionValue(0);
  const progress = useTransform(y, [0, PULL_THRESHOLD], [0, 1]);
  const rotate = useTransform(y, (v) => v * 3);
  const canPull = useEffectEvent(() => !refreshing);
  const release = useEffectEvent((deltaY: number) => pullTriggers(deltaY) && onRefresh());

  // Native listeners: React's touchmove is passive, and a committed pull must preventDefault the
  // scroller's own top bounce while it moves the content.
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    let startX = 0;
    let startY: number | null = null;
    let deltaY = 0;
    let committed = false;
    const start = (e: TouchEvent) => {
      deltaY = 0;
      committed = false;
      startY = null;
      // A touch in an open dialog bubbles here through the DOM; the content behind it stays put.
      if (e.target instanceof Element && e.target.closest("dialog")) return;
      if (e.touches.length !== 1 || !canPull() || !atTop(e.target)) return;
      startX = e.touches[0].clientX;
      startY = e.touches[0].clientY;
    };
    const move = (e: TouchEvent) => {
      if (startY === null) return;
      deltaY = e.touches[0].clientY - startY;
      if (!committed) {
        const decision = pullCommits(e.touches[0].clientX - startX, deltaY);
        if (decision === "undecided") return;
        if (decision === "release") {
          startY = null;
          return;
        }
        committed = true;
      }
      if (e.cancelable) e.preventDefault();
      y.set(pullOffset(deltaY));
    };
    const end = (refresh: boolean) => {
      if (startY === null) return;
      startY = null;
      if (!committed) return;
      if (refresh) release(deltaY);
      animate(y, 0, medium);
    };
    const touchEnd = () => end(true);
    const touchCancel = () => end(false);
    el.addEventListener("touchstart", start, { passive: true });
    el.addEventListener("touchmove", move, { passive: false });
    el.addEventListener("touchend", touchEnd);
    el.addEventListener("touchcancel", touchCancel);
    return () => {
      el.removeEventListener("touchstart", start);
      el.removeEventListener("touchmove", move);
      el.removeEventListener("touchend", touchEnd);
      el.removeEventListener("touchcancel", touchCancel);
    };
  }, [y]);

  return (
    <div ref={ref} className={`relative flex flex-col ${className ?? ""}`}>
      <div className="pointer-events-none absolute inset-x-0 top-2 z-10 grid justify-center">
        <motion.span aria-hidden style={{ opacity: progress, rotate }} className={CIRCLE}>
          <Icon name="superin_ic_progress_activity" size={20} />
        </motion.span>
        {/* No initial={false}: a spinner mounted under it never turns. */}
        <AnimatePresence>
          {refreshing && (
            <motion.span
              key="spinner"
              role="progressbar"
              aria-label={t.t("superin_cd_loading")}
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={fast}
              className={CIRCLE}
            >
              <Icon name="superin_ic_progress_activity" size={20} className="animate-spin" />
            </motion.span>
          )}
        </AnimatePresence>
      </div>
      <motion.div style={{ y }} className="flex flex-1 flex-col">{children}</motion.div>
    </div>
  );
}
