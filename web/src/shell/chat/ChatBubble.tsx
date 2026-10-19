"use client";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { BUNDLED_BY_ID } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { AgentAvatar } from "@/platform/ui/Mascot";
import { fast } from "@/platform/ui/motion";
import { routeForCard } from "../cardRouting";
import { ChatCardView } from "./ChatCardView";
import type { ChatMessage } from "./chatLogic";
import { ChatMarkdown } from "./ChatMarkdown";
import { ChatToolTrace } from "./ChatToolTrace";

const BUNDLED_IDS: ReadonlySet<string> = new Set(Object.keys(BUNDLED_BY_ID));

/** A bubble is at most three quarters of the transcript; code fences scroll inside it. */
const BUBBLE = "max-w-[75%] rounded-[19px] px-3 py-2";

/** Three dots whose opacity cycles while Superin has nothing to show yet; still under reduced motion. */
export function ThinkingDots() {
  const { t } = useT();
  const still = useReducedMotion();
  return (
    <div role="img" aria-label={t("cd_superin_thinking")} className="flex min-h-6 items-center gap-1">
      {[0, 1, 2].map((i) => (
        <motion.span
          key={i}
          className="size-1.5 rounded-full bg-label2"
          animate={{ opacity: still ? 1 : [0.3, 1] }}
          transition={{ duration: 0.45, ease: "linear", repeat: Infinity, repeatType: "reverse", delay: i * 0.15 }}
        />
      ))}
    </div>
  );
}

/** A pending turn: the avatar and the dots, before any reply event has arrived. */
export function PendingTurn() {
  const { t } = useT();
  return (
    <div className="flex min-h-6 items-center gap-2">
      <AgentAvatar thinking size={22} label={t("superin_agent_name")} />
      <ThinkingDots />
    </div>
  );
}

function IconButton({ icon, label, onClick }: { icon: "superin_ic_content_copy" | "superin_ic_flag"; label: string; onClick: () => void }) {
  return (
    <button type="button" aria-label={label} onClick={onClick} className="grid size-11 place-items-center text-label2">
      <Icon name={icon} size={20} />
    </button>
  );
}

/** ChatBubble.kt: the user's literal bubble, or an agent turn (trace or avatar, reply, cards, footer). */
export function ChatBubble({ message, thinking, timeOf, onCopy, onReport, onOpenCard }: {
  message: ChatMessage;
  /** This is the newest turn, still streaming, with no prose yet. */
  thinking: boolean;
  timeOf: (at: number) => string;
  onCopy: (text: string) => void;
  onReport: (messageId: string) => void;
  onOpenCard: (route: string) => void;
}) {
  const t = useT();
  if (message.fromUser) {
    // The user's own message stays literal: Markdown would rewrite what they see themselves having sent.
    const text = message.text.trim();
    return (
      <div className="flex flex-col items-end">
        <p aria-label={t.t("chat_cd_user_said", text)} className={`${BUBBLE} rounded-br-[4px] bg-sent text-body-large whitespace-pre-wrap break-words text-on-sent`}>
          {text}
        </p>
        <span className="mt-1 text-body-small text-label2">{timeOf(message.at)}</span>
      </div>
    );
  }
  // Trimmed: a round usually ends in a newline, and a card-only turn collapses to its cards.
  const body = message.text.trim();
  const avatarThinking = thinking && body === "";
  const id = message.id;
  return (
    <div className="flex flex-col items-start gap-2">
      {message.steps.length > 0 ? (
        <ChatToolTrace steps={message.steps} noReplyText={body === ""} avatarThinking={avatarThinking} />
      ) : (
        <AgentAvatar thinking={avatarThinking} size={22} label={t.t("superin_agent_name")} />
      )}
      {body !== "" && (
        <div className={`${BUBBLE} rounded-bl-[4px] bg-received text-label`}>
          <ChatMarkdown content={body} />
        </div>
      )}
      {thinking && <ThinkingDots />}
      {message.cards.length >= 2 && (
        <h3 className="text-label-medium text-label2">{t.plural("chat_cards_done", message.cards.length, message.cards.length)}</h3>
      )}
      {message.cards.map((card, i) => {
        const route = routeForCard(card, null, BUNDLED_IDS);
        const Card = BUNDLED_BY_ID[card.app_id]?.ChatCard ?? ChatCardView;
        return (
          <div key={card.id ?? i} className="self-stretch">
            <Card card={card} onOpen={route === null ? null : () => onOpenCard(route)} />
          </div>
        );
      })}
      <div className="flex items-center">
        <span className="text-body-small text-label2">{timeOf(message.at)}</span>
        {/* Only where there is prose to copy: a button that copies "" is a lie. */}
        {body !== "" && <IconButton icon="superin_ic_content_copy" label={t.t("cd_copy_reply")} onClick={() => onCopy(body)} />}
        {/* Only a stored reply can be reported; a live one's id lands with `done`, so the flag fades in. */}
        <AnimatePresence initial={false}>
          {body !== "" && id !== null && (
            <motion.span initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast}>
              <IconButton icon="superin_ic_flag" label={t.t("cd_report_reply")} onClick={() => onReport(id)} />
            </motion.span>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}
