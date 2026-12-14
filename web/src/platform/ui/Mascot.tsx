"use client";
import { AnimatePresence, motion } from "motion/react";
import { fast } from "./motion";

const appPoses = ["todo", "reminders", "notes", "shopping", "expenses", "habits", "journal"] as const;
export type AppPose = (typeof appPoses)[number];
export const appPose = (id: string) => appPoses.find((pose) => pose === id);

export type MascotPose = AppPose | "wave" | "bell" | "unpack" | "key" | "shop" | "idle" | "listen" | "think" | "happy" | "present" | "rest" | "oops" | "avatar";

/** The web artwork lives outside /mascot, which codegen syncs with Android. */
export function Mascot({ pose, size, label, priority = false }: {
  pose: MascotPose;
  size: number;
  label?: string;
  priority?: boolean;
}) {
  const art = pose === "rest" || pose === "present" ? "idle" : pose;
  return (
    <span
      className="owl"
      role={label ? "img" : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
      style={{ width: size }}
    >
      <AnimatePresence initial={false}>
        <motion.span
          key={art}
          className="absolute inset-0"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={fast}
        >
          {/* eslint-disable-next-line @next/next/no-img-element -- Sized static WebPs ship in the offline cache. */}
          <img
            className="owl-art"
            data-pose={art}
            src={`/owl/${art}.webp`}
            width={size}
            height={size}
            fetchPriority={priority ? "high" : "auto"}
            alt=""
            draggable={false}
          />
          {art === "avatar" && (
            <svg className="owl-lids" viewBox="0 0 1254 1254" aria-hidden>
              {/* Eye centres in the source artwork. A folded lid closes over each pupil. */}
              {[409, 896].map((x) => (
                <g key={x}>
                  <ellipse cx={x} cy="664" rx="155" ry="161" fill="#f6e7d6" />
                  <path d={`M${x - 100} 658 q100 100 200 0`} fill="none" stroke="var(--color-slate-900)" strokeWidth="40" strokeLinecap="round" />
                </g>
              ))}
            </svg>
          )}
        </motion.span>
      </AnimatePresence>
    </span>
  );
}

/** The head stays readable at transcript size. The header has room for the full pose. */
export function AgentAvatar({ thinking, size, label, className, happy }: {
  thinking: boolean;
  size: number;
  label: string | null;
  className?: string;
  happy?: boolean;
}) {
  const pose = happy ? "happy" : thinking && size >= 36 ? "think" : "avatar";
  return (
    <span className={`owl-avatar flex shrink-0 ${className ?? ""}`} data-thinking={thinking}>
      <Mascot pose={pose} size={size} label={label ?? undefined} />
    </span>
  );
}
