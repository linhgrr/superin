"use client";
import { AnimatePresence, motion } from "motion/react";
import { fast } from "./motion";

export type MascotPose = "idle" | "listen" | "think" | "happy" | "present" | "rest" | "oops" | "avatar" | "avatar_think";

export function Mascot({ pose, size, label }: { pose: MascotPose; size: number; label?: string }) {
  // eslint-disable-next-line @next/next/no-img-element -- static export, no image optimisation
  return <img src={`/mascot/${pose}.webp`} width={size} height={size} alt={label ?? ""} draggable={false} />;
}

/**
 * Superin's face (Mascot.kt AgentAvatar): the thinking pose crossfades in and bobs while Superin
 * works. A null `label` hides it from screen readers, for where something next to it says the name.
 */
export function AgentAvatar({ thinking, size, label, className }: {
  thinking: boolean;
  size: number;
  label: string | null;
  className?: string;
}) {
  return (
    <motion.span
      role={label ? "img" : undefined}
      aria-label={label ?? undefined}
      aria-hidden={label ? undefined : true}
      className={`relative block shrink-0 ${className ?? ""}`}
      style={{ width: size, height: size }}
      animate={{ y: thinking ? [-2, 2] : 0 }}
      transition={thinking ? { duration: 0.8, repeat: Infinity, repeatType: "reverse", ease: "easeInOut" } : fast}
    >
      <AnimatePresence initial={false}>
        <motion.span
          key={thinking ? "think" : "idle"}
          className="absolute inset-0"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={fast}
        >
          <Mascot pose={thinking ? "avatar_think" : "avatar"} size={size} />
        </motion.span>
      </AnimatePresence>
    </motion.span>
  );
}
