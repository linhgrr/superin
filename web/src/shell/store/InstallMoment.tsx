"use client";
import { useEffect, useEffectEvent, useRef } from "react";
import { animate, useReducedMotion } from "motion/react";
import type { Accent } from "@/platform/AppEntry";
import type { AppIcon } from "@/platform/appIdentity";
import { AppTile } from "@/platform/ui/AppTile";
import { Icon } from "@/platform/ui/Icon";
import { fast } from "@/platform/ui/motion";

// Literal class names so Tailwind emits each --color-accent-* (as AppTile's FILL).
const TINT: Record<Accent, string> = {
  iris: "text-accent-iris", teal: "text-accent-teal", green: "text-accent-green", violet: "text-accent-violet",
  sky: "text-accent-sky", orange: "text-accent-orange", pink: "text-accent-pink", indigo: "text-accent-indigo",
};
/** InstallMoment.kt shouldPlay: a pop needs a key and animation allowed. */
export const shouldPlay = (animatorsEnabled: boolean, popKey: unknown): boolean => popKey != null && animatorsEnabled;

const BURST_ANGLES = [-90, 30, 150];
const POP_TRANSITION = { duration: 0.5, ease: "easeOut" } as const;
/** Kotlin's tween(500): FastOutSlowIn, the progress both the offset and the fade ride. */
const BURST_TRANSITION = { duration: 0.5, ease: fast.ease };

/**
 * An AppTile that pops (0.85 -> 1.06 -> 1) with a three-sparkle burst each time `popKey` changes to a
 * non-null value: the moment an app is installed (InstallMoment.kt). Null, an unchanged key, or reduced
 * motion leave a plain tile, and reduced motion reports the key popped at once. The sparkles are
 * decorative and take no layout space.
 *
 * Imperative, not a keyed mount animation: a row under `AnimatePresence initial={false}` blocks the mount
 * animation of anything that mounts inside it later, which would leave the pop unplayed and never popped.
 */
export function PoppingAppTile({ icon, accent, size, popKey, onPopped }: {
  icon: AppIcon;
  accent: Accent;
  size: number;
  popKey: string | null;
  onPopped(): void;
}) {
  const play = shouldPlay(!(useReducedMotion() ?? false), popKey);
  const popped = useEffectEvent(onPopped);
  const tile = useRef<HTMLSpanElement>(null);
  const burst = useRef<HTMLSpanElement>(null);
  // Tells an unmount from a key change, which re-runs the pop effect at once (StrictMode's replay too).
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  useEffect(() => {
    if (popKey === null) return;
    if (!play) {
      popped();
      return;
    }
    const sparkles = [...(burst.current?.children ?? [])] as HTMLElement[];
    const pop = animate(tile.current!, { scale: [0.85, 1.06, 1] }, POP_TRANSITION);
    const flights = sparkles.map((el, i) => {
      const radians = (BURST_ANGLES[i] * Math.PI) / 180;
      const reach = size * 0.6;
      return animate(el, { x: [0, reach * Math.cos(radians)], y: [0, reach * Math.sin(radians)], opacity: [1, 0] }, BURST_TRANSITION);
    });
    let live = true;
    let done = false;
    void pop.then(() => {
      if (!live) return;
      done = true;
      popped();
    });
    // A new key, or this one cleared by the other tile for the same app (card and sheet hero) finishing
    // first: settle at rest rather than freeze mid-pop.
    return () => {
      live = false;
      [pop, ...flights].forEach((a) => a.complete());
      // Unmounted mid-pop (its sheet closed, its row left the list): nothing else would clear the key,
      // and the next tile for this app would replay a stale pop.
      if (!done) {
        queueMicrotask(() => {
          if (!mounted.current) popped();
        });
      }
    };
  }, [popKey, play, size]);
  return (
    <span className="relative flex shrink-0">
      <span ref={tile} className="flex">
        <AppTile icon={icon} accent={accent} size={size} />
      </span>
      {play && (
        <span ref={burst} aria-hidden className={`pointer-events-none absolute inset-0 flex items-center justify-center ${TINT[accent]}`}>
          {BURST_ANGLES.map((degrees) => (
            <span key={degrees} className="absolute flex">
              <Icon name="superin_ic_auto_awesome" size={size * 0.3} />
            </span>
          ))}
        </span>
      )}
    </span>
  );
}
