"use client";
import { useEffect, useEffectEvent, useRef } from "react";
import { animate, useReducedMotion } from "motion/react";
import type { Accent } from "@/platform/AppEntry";
import type { AppIcon } from "@/platform/appIdentity";
import { appInk, AppTile } from "@/platform/ui/AppTile";
import { Wing } from "@/platform/ui/Brand";
import { fast } from "@/platform/ui/motion";

/** InstallMoment.kt shouldPlay: a pop needs a key and animation allowed. */
export const shouldPlay = (animatorsEnabled: boolean, popKey: unknown): boolean => popKey != null && animatorsEnabled;

const SETTLE = { duration: 0.48, ease: fast.ease };

/**
 * An AppTile that pops (0.94 -> 1) with a folded checkmark each time `popKey` changes to a
 * non-null value: the moment an app is installed (InstallMoment.kt). Null, an unchanged key, or reduced
 * motion leave a plain tile, and reduced motion reports the key popped at once. The wing is
 * decorative and takes no layout space.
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
    const pop = animate(tile.current!, { scale: [0.94, 1] }, SETTLE);
    const reach = size * 0.48;
    const flight = animate(burst.current!, { x: [0, reach], y: [0, -reach], opacity: [0, 1, 0] }, SETTLE);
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
      pop.complete();
      flight.complete();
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
        <span ref={burst} aria-hidden className={`pointer-events-none absolute inset-0 flex items-center justify-center ${appInk[accent]}`}>
          <Wing size={size * 0.45} />
        </span>
      )}
    </span>
  );
}
