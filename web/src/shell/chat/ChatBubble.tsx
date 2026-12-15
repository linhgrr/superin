"use client";
import { useEffect, useState } from "react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import type { IconName } from "@/generated/icons";
import type { PlatformContext } from "@/platform/AppEntry";
import { BUNDLED_BY_ID } from "@/shell/bundled";
import { accentOf, appIconOf, appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { DefaultChatCard } from "@/platform/ui/ActionCard";
import { Icon } from "@/platform/ui/Icon";
import { AgentAvatar } from "@/platform/ui/Mascot";
import { fadeMotion, fast, rowMotion } from "@/platform/ui/motion";
import { routeForCard } from "../cardRouting";
import type { StoreAppOut } from "../store/storeApi";
import { ChatAskChips } from "./ChatAskChips";
import type { ChatMessage } from "./chatLogic";
import { ChatMarkdown } from "./ChatMarkdown";
import { AppSuggestionCard } from "./ChatSuggestionCard";
import { ChatToolTrace } from "./ChatToolTrace";
import { shownSuggestions, suggestionState, type AskState } from "./presentation";

const BUNDLED_IDS: ReadonlySet<string> = new Set(Object.keys(BUNDLED_BY_ID));

/** A bubble is at most three quarters of the transcript; code fences scroll inside it. */
const BUBBLE = "max-w-[85%] rounded-lg px-4 py-3";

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
      <AgentAvatar thinking size={28} label={t("superin_agent_name")} />
      <ThinkingDots />
    </div>
  );
}

/** How long the copy icon shows its check after a copy landed. */
const COPIED_MS = 1500;

function IconButton({ icon, label, onClick }: { icon: IconName; label: string; onClick: () => void }) {
  return (
    <button type="button" aria-label={label} onClick={onClick} className="grid size-11 place-items-center text-label2">
      <Icon name={icon} size={20} />
    </button>
  );
}

/**
 * Copies the reply. iOS shows no clipboard preview of its own (Android 13+ does, hence no toast in
 * ChatBubble.kt), so the icon crossfades to a check for a moment, and only when the copy landed.
 */
function CopyButton({ text, onCopy }: { text: string; onCopy: (text: string) => Promise<boolean> }) {
  const { t } = useT();
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const id = setTimeout(() => setCopied(false), COPIED_MS);
    return () => clearTimeout(id);
  }, [copied]);
  return (
    <button
      type="button"
      aria-label={t("cd_copy_reply")}
      onClick={() => void onCopy(text).then((ok) => ok && setCopied(true))}
      className="relative grid size-11 place-items-center text-label2"
    >
      <AnimatePresence initial={false}>
        <motion.span key={copied ? "check" : "copy"} {...fadeMotion} className="absolute inset-0 grid place-items-center">
          <Icon name={copied ? "superin_ic_check" : "superin_ic_content_copy"} size={20} />
        </motion.span>
      </AnimatePresence>
    </button>
  );
}

/**
 * ChatBubble.kt: the user's literal bubble, or an agent turn (trace or avatar, reply, cards, suggestion
 * cards, footer).
 */
export function ChatBubble({
  message, platform, apps, entitledAppIds, dismissed, pendingInstalls, retry, thinking, timeOf, onCopy, onReport, onOpenCard,
  onInstall, onDismissSuggestion, premiumActive, turnRunning, onUpgrade, onUninstall, onOpenApp, askState, askEnabled, onAnswer,
  onOther,
}: {
  message: ChatMessage;
  /** Handed to every card, so a plugin's card talks through the one Http. */
  platform: PlatformContext;
  /** The catalogue, so the trace can name an app this build does not bundle, and a suggestion can draw. */
  apps: readonly StoreAppOut[];
  /** The apps a card may open, or null while unknown (then bundled alone decides: routeForCard). */
  entitledAppIds: ReadonlySet<string> | null;
  /** Suggestions waved off this conversation. */
  dismissed: ReadonlySet<string>;
  pendingInstalls: ReadonlySet<string>;
  /** Re-sends the user message before this turn; null when there is none, so no Try again. */
  retry: (() => void) | null;
  /** This is the newest turn, still streaming, with no prose yet. */
  thinking: boolean;
  timeOf: (at: number) => string;
  /** Resolves true once the text is on the clipboard. */
  onCopy: (text: string) => Promise<boolean>;
  onReport: (messageId: string) => void;
  onOpenCard: (route: string, key: string) => void;
  onInstall: (appId: string) => void;
  onDismissSuggestion: (appId: string) => void;
  /** The plan, or null while unknown: then no offer or upgrade card draws (shownSuggestions). */
  premiumActive: boolean | null;
  /** A turn is streaming: Undo on an agent install waits, its toolset keeps the unlocked tools. */
  turnRunning: boolean;
  onUpgrade: () => void;
  onUninstall: (appId: string) => void;
  onOpenApp: (appId: string) => void;
  /** Where this reply's ask stands (askStates), or null when it has none to draw. */
  askState: AskState | null;
  /** False while a turn streams or offline: an answer is a send. */
  askEnabled: boolean;
  onAnswer: (labels: string[], values: string[]) => void;
  /** "Other…": the composer takes focus, and nothing is sent. */
  onOther: () => void;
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
    // Every part of a turn arrives mid-stream, so each fades in and out; popLayout lets the leaving
    // one step out of the column at once, and rowMotion's layout slides the rest into place.
    <div className="relative flex flex-col items-start gap-2">
      <AnimatePresence mode="popLayout" initial={false}>
        {message.steps.length > 0 ? (
          <motion.div key="trace" {...rowMotion} className="self-stretch">
            <ChatToolTrace
              steps={message.steps}
              apps={apps}
              noReplyText={body === ""}
              avatarThinking={avatarThinking}
              asked={askState !== null && askState.kind !== "open"}
            />
          </motion.div>
        ) : (
          <motion.div key="avatar" {...rowMotion}>
            <AgentAvatar thinking={avatarThinking} size={28} label={t.t("superin_agent_name")} />
          </motion.div>
        )}
        {body !== "" && (
          // Position only: a full layout animation would scale-stretch the text on every streamed delta.
          <motion.div key="reply" {...rowMotion} layout="position" className={`${BUBBLE} rounded-bl-[4px] paper-card bg-card text-label`}>
            <ChatMarkdown content={body} />
          </motion.div>
        )}
        {thinking && (
          <motion.div key="dots" {...rowMotion}>
            <ThinkingDots />
          </motion.div>
        )}
        {message.ask && askState && (
          // Position only: the Send button coming in grows the row, and the chips must not scale-squash.
          <motion.div key="ask" {...rowMotion} layout="position" className="self-stretch">
            <ChatAskChips ask={message.ask} state={askState} enabled={askEnabled} onAnswer={onAnswer} onOther={onOther} />
          </motion.div>
        )}
        {message.cards.length >= 2 && (
          <motion.h3 key="cards-done" {...rowMotion} className="text-label-medium text-label2">
            {t.plural("chat_cards_done", message.cards.length, message.cards.length)}
          </motion.h3>
        )}
        {message.cards.map((card, i) => {
          const route = routeForCard(card, entitledAppIds, BUNDLED_IDS);
          const Card = BUNDLED_BY_ID[card.app_id]?.ChatCard;
          const key = JSON.stringify([message.displayKey, card.id ?? i]);
          const onOpen = route === null ? null : () => onOpenCard(route, key);
          const app = Card ? undefined : apps.find((a) => a.id === card.app_id);
          return (
            <motion.div data-result={key} key={`card-${card.id ?? i}`} {...rowMotion} className="self-stretch">
              {Card ? (
                <Card card={card} platform={platform} onOpen={onOpen} />
              ) : (
                <DefaultChatCard
                  icon={appIconOf(card.app_id, BUNDLED_BY_ID, app?.icon)}
                  accent={accentOf(card.app_id, BUNDLED_BY_ID)}
                  appName={appNameOf(card.app_id, BUNDLED_BY_ID, app?.name ?? card.app_id, t.t)}
                  card={card}
                  onOpen={onOpen}
                />
              )}
            </motion.div>
          );
        })}
        {shownSuggestions(message, BUNDLED_BY_ID, apps, dismissed, premiumActive).map(({ app, origin }) => (
          // Position only: asking turns into installed in place, and the card must not scale-stretch.
          <motion.div key={`suggest-${app.id}`} {...rowMotion} layout="position" className="self-stretch">
            <AppSuggestionCard
              app={app}
              entry={BUNDLED_BY_ID[app.id]}
              // A null plan draws no offer (shownSuggestions), so only a usable Added/Ready card reaches here.
              state={suggestionState(app, origin, premiumActive === true)}
              installing={pendingInstalls.has(app.id)}
              undoEnabled={!turnRunning}
              onInstall={() => onInstall(app.id)}
              onNotNow={() => onDismissSuggestion(app.id)}
              onUpgrade={onUpgrade}
              onUndo={() => onUninstall(app.id)}
              onOpen={() => onOpenApp(app.id)}
              onTryAgain={retry}
            />
          </motion.div>
        ))}
        <motion.div key="footer" layout="position" transition={fast} className="flex items-center">
          <span className="text-body-small text-label2">{timeOf(message.at)}</span>
          <AnimatePresence initial={false}>
            {/* Only where there is prose to copy: a button that copies "" is a lie. */}
            {body !== "" && (
              <motion.span key="copy" {...fadeMotion}>
                <CopyButton text={body} onCopy={onCopy} />
              </motion.span>
            )}
            {/* Only a stored reply can be reported; a live one's id lands with `done`, so the flag fades in. */}
            {body !== "" && id !== null && (
              <motion.span key="report" {...fadeMotion}>
                <IconButton icon="superin_ic_flag" label={t.t("cd_report_reply")} onClick={() => onReport(id)} />
              </motion.span>
            )}
          </AnimatePresence>
        </motion.div>
      </AnimatePresence>
    </div>
  );
}
