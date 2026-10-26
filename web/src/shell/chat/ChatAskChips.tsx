"use client";
import { useState } from "react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { fadeMotion, fast } from "@/platform/ui/motion";
import type { ChatAsk } from "./chatLogic";
import type { AskState } from "./presentation";

/** Seconds between one chip's entrance and the next (ChatAskChips.kt STAGGER_MS). */
const STAGGER = 0.04;

function Chip({ label, index, selected, destructive, enabled, onClick }: {
  label: string;
  index: number;
  selected: boolean;
  destructive: boolean;
  enabled: boolean;
  onClick(): void;
}) {
  const still = useReducedMotion();
  // A destructive option is outlined and labelled in red, never filled: no accidental emphasis (spec §4.1).
  const look = destructive ? "border border-red text-red" : selected ? "bg-tint-soft text-tint" : "bg-gray-fill text-label";
  return (
    <motion.button
      type="button"
      aria-pressed={selected}
      disabled={!enabled}
      onClick={onClick}
      initial={still ? false : { opacity: 0, scale: 0.9 }}
      animate={{ opacity: 1, scale: 1 }}
      transition={{ ...fast, delay: still ? 0 : index * STAGGER }}
      className="flex min-h-12 shrink-0 items-center"
    >
      <span
        className={`flex h-8 items-center gap-1 rounded-full px-4 text-label-large whitespace-nowrap transition-[color,background-color,opacity] duration-200 ${look} ${
          enabled || selected ? "" : "opacity-38"
        }`}
      >
        <AnimatePresence initial={false}>
          {selected && (
            <motion.span key="check" {...fadeMotion} className="grid">
              <Icon name="superin_ic_check" size={18} />
            </motion.span>
          )}
        </AnimatePresence>
        {label}
      </span>
    </motion.button>
  );
}

/**
 * An ask's options under its reply (chat-ask spec §4.1; ChatAskChips.kt): a wrapping row of chips with "Other…"
 * last, and for a multi ask a Send button that comes in once something is picked. `state` comes from the transcript
 * (askStates): an answered ask shows its picks selected, and an answered or closed one takes no taps. `enabled` is
 * false while a turn streams or offline.
 */
export function ChatAskChips({ ask, state, enabled, onAnswer, onOther }: {
  ask: ChatAsk;
  state: AskState;
  enabled: boolean;
  onAnswer(labels: string[], values: string[]): void;
  onOther(): void;
}) {
  const { t } = useT();
  const multi = ask.multi === true;
  const [picked, setPicked] = useState<string[]>([]);
  const active = state.kind === "open" && enabled;
  const chosen = state.kind === "answered" ? state.values : state.kind === "open" ? picked : [];
  const tap = (label: string, value: string) => {
    if (!multi) onAnswer([label], [value]);
    else setPicked((p) => (p.includes(value) ? p.filter((v) => v !== value) : [...p, value]));
  };
  const send = () => {
    // In the ask's order, whatever order the taps came in.
    const sent = ask.options.filter((o) => picked.includes(o.value));
    onAnswer(sent.map((o) => o.label), sent.map((o) => o.value));
  };
  return (
    <div className="flex flex-col items-start gap-1">
      <div role="group" aria-label={ask.question} className="flex flex-wrap gap-x-2">
        {ask.options.map((o, i) => (
          <Chip
            key={o.value}
            label={o.label}
            index={i}
            selected={chosen.includes(o.value)}
            destructive={o.destructive === true}
            enabled={active}
            onClick={() => tap(o.label, o.value)}
          />
        ))}
        <Chip label={t("chat_ask_other")} index={ask.options.length} selected={false} destructive={false} enabled={active} onClick={onOther} />
      </div>
      <AnimatePresence initial={false}>
        {multi && active && picked.length > 0 && (
          <motion.button
            key="send"
            {...fadeMotion}
            type="button"
            onClick={send}
            className="min-h-10 rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 active:opacity-60"
          >
            {t("chat_ask_send")}
          </motion.button>
        )}
      </AnimatePresence>
    </div>
  );
}
