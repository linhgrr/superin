"use client";
import { useState, type MouseEvent } from "react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { fadeMotion, fast } from "@/platform/ui/motion";
import type { ChatAsk } from "./chatLogic";
import type { AskState } from "./presentation";

/** Seconds between one chip's entrance and the next (ChatAskChips.kt STAGGER_MS). */
const STAGGER = 0.04;
/** The check's 18px plus the 4px before the label: the width a selected pill grows by. */
const CHECK_WIDTH = 22;

/** Whether a click came from the keyboard: only then is there a focus to hand on when the chip goes away. */
const byKeyboard = (e: MouseEvent<HTMLElement>) => e.currentTarget.matches(":focus-visible");

function Chip({ label, index, entering, toggle, selected, destructive, enabled, onClick }: {
  label: string;
  index: number;
  /** Plays the staggered entrance: an open ask arriving, never an answered or closed one in history. */
  entering: boolean;
  /** An option, with a selected state; false for "Other…", which only moves focus. */
  toggle: boolean;
  selected: boolean;
  destructive: boolean;
  enabled: boolean;
  onClick(keyboard: boolean): void;
}) {
  const still = useReducedMotion();
  // A destructive option is outlined and labelled in red, never filled: no accidental emphasis (spec §4.1).
  const look = destructive ? "border border-red text-red" : selected ? "bg-tint-soft text-tint" : "bg-gray-fill text-label";
  return (
    <motion.button
      type="button"
      aria-pressed={toggle ? selected : undefined}
      disabled={!enabled}
      onClick={(e) => onClick(byKeyboard(e))}
      initial={still || !entering ? false : { opacity: 0, scale: 0.9 }}
      animate={{ opacity: 1, scale: 1 }}
      transition={{ ...fast, delay: still || !entering ? 0 : index * STAGGER }}
      // min-w-0 and max-w-full: a long label wraps inside the screen rather than running off it.
      className="flex min-h-12 max-w-full min-w-0 items-center text-left"
    >
      <span
        className={`flex min-h-8 max-w-full min-w-0 items-center rounded-full px-4 py-1 text-label-large transition-[color,background-color,opacity] duration-200 ${look} ${
          enabled || selected ? "" : "opacity-38"
        }`}
      >
        <AnimatePresence initial={false}>
          {selected && (
            // The pill grows by the check's width as it fades in, so the label slides over rather than jumping.
            <motion.span
              key="check"
              initial={{ width: 0, opacity: 0 }}
              animate={{ width: CHECK_WIDTH, opacity: 1 }}
              exit={{ width: 0, opacity: 0 }}
              transition={still ? { duration: 0 } : fast}
              className="grid shrink-0 justify-start overflow-hidden"
            >
              <Icon name="superin_ic_check" size={18} />
            </motion.span>
          )}
        </AnimatePresence>
        <span className="min-w-0 break-words whitespace-normal">{label}</span>
      </span>
    </motion.button>
  );
}

/**
 * An ask's options under its reply (chat-ask spec §4.1; ChatAskChips.kt): a wrapping row of chips with "Other…"
 * last, and for a multi ask a Send button that comes in once something is picked. `state` comes from the transcript
 * (askStates): an answered ask shows its picks selected, and an answered or closed one takes no taps. `enabled` is
 * false while a turn streams or offline. `onOther` focuses the composer: "Other…" asks for it, and a keyboard answer
 * hands focus there, since the chip it was on is disabled by the turn it starts.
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
  const open = state.kind === "open";
  const active = open && enabled;
  const chosen = state.kind === "answered" ? state.values : open ? picked : [];
  const tap = (label: string, value: string, keyboard: boolean) => {
    if (multi) {
      setPicked((p) => (p.includes(value) ? p.filter((v) => v !== value) : [...p, value]));
      return;
    }
    onAnswer([label], [value]);
    if (keyboard) onOther();
  };
  const send = (keyboard: boolean) => {
    // In the ask's order, whatever order the taps came in.
    const sent = ask.options.filter((o) => picked.includes(o.value));
    onAnswer(sent.map((o) => o.label), sent.map((o) => o.value));
    if (keyboard) onOther();
  };
  return (
    <div className="flex flex-col items-start gap-1">
      <div role="group" aria-label={ask.question} className="flex max-w-full flex-wrap gap-x-2">
        {ask.options.map((o, i) => (
          <Chip
            // By position too: nothing promises an ask's values are unique.
            key={`${i}:${o.value}`}
            label={o.label}
            index={i}
            entering={open}
            toggle
            selected={chosen.includes(o.value)}
            destructive={o.destructive === true}
            enabled={active}
            onClick={(keyboard) => tap(o.label, o.value, keyboard)}
          />
        ))}
        <Chip
          label={t("chat_ask_other")}
          index={ask.options.length}
          entering={open}
          toggle={false}
          selected={false}
          destructive={false}
          enabled={active}
          onClick={onOther}
        />
      </div>
      <AnimatePresence initial={false}>
        {multi && active && picked.length > 0 && (
          // A 40px pill inside a 48px target, as Material's Button in its touch box.
          <motion.button
            key="send"
            {...fadeMotion}
            type="button"
            onClick={(e) => send(byKeyboard(e))}
            className="group flex min-h-12 items-center"
          >
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-active:opacity-60">
              {t("chat_ask_send")}
            </span>
          </motion.button>
        )}
      </AnimatePresence>
    </div>
  );
}
