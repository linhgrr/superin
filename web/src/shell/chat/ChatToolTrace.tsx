"use client";
import { useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import { BUNDLED_BY_ID } from "@/shell/bundled";
import { useT, type Translator } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { AgentAvatar } from "@/platform/ui/Mascot";
import { fast, rowMotion } from "@/platform/ui/motion";
import type { StoreAppOut } from "../store/storeApi";
import type { ToolStep } from "./chatLogic";
import { TRASH_SUBJECT, appIdOfTool, appsUsed, doneStepText } from "./presentation";

/** Every id a tool can belong to: the bundled set's and the catalogue's. */
const appIdsOf = (apps: readonly StoreAppOut[]) => [...Object.keys(BUNDLED_BY_ID), ...apps.map((a) => a.id)];

/** The plugin's own title when bundled, else the catalogue's name, else null when nothing claims `appId` (ChatChrome.kt appLabel). */
const appLabel = (t: Translator, appId: string, apps: readonly StoreAppOut[]): string | null =>
  appId === TRASH_SUBJECT ? t.t("chat_subject_trash") : Object.hasOwn(BUNDLED_BY_ID, appId) ? t.t(BUNDLED_BY_ID[appId].titleKey) : (apps.find((a) => a.id === appId)?.name ?? null);

/** An app's name, else `subject` itself (a raw tool). */
const nameOf = (t: Translator, subject: string, apps: readonly StoreAppOut[]): string => appLabel(t, subject, apps) ?? subject;

/** "Using Todo…" for a running tool: the status pill and the running step say it the same way. */
export function usingText(t: Translator, tool: string, apps: readonly StoreAppOut[]): string {
  const appId = appIdOfTool(tool, appIdsOf(apps));
  return t.t("chat_status_using", (appId && appLabel(t, appId, apps)) ?? tool);
}

function stepText(t: Translator, step: ToolStep, apps: readonly StoreAppOut[], asked: boolean): string {
  const subject = () => nameOf(t, appIdOfTool(step.tool, appIdsOf(apps)) ?? step.tool, apps);
  if (step.waiting) return t.t(asked ? "chat_step_asked" : "chat_step_waiting", subject());
  if (step.ok === null) return usingText(t, step.tool, apps);
  if (!step.ok) return t.t("chat_step_failed", subject());
  return doneStepText(step.tool, BUNDLED_BY_ID, apps, t.t);
}

function StepRow({ step, apps, asked }: { step: ToolStep; apps: readonly StoreAppOut[]; asked: boolean }) {
  const t = useT();
  // Waiting is neutral: no error colour, an hourglass (chat-ask spec §2); once the question is answered or passed
  // it reads "Asked you", with a chat bubble.
  const [icon, tint] = step.waiting
    ? ([asked ? "superin_ic_chat" : "superin_ic_hourglass_empty", "text-label2"] as const)
    : step.ok === null
      ? (["superin_ic_progress_activity", "text-tint"] as const)
      : step.ok
        ? (["superin_ic_check_circle", "text-accent-green"] as const)
        : (["superin_ic_error", "text-red"] as const);
  const running = step.ok === null && !step.waiting;
  return (
    <div className="flex items-center gap-2">
      {/* Spinner, check and error crossfade, stacked in one 18px cell. No initial={false}: motion would
          block the mount animation of an icon present at first render, and the spinner would never turn. */}
      <span className="relative size-[18px] shrink-0">
        <AnimatePresence>
          <motion.span
            key={icon}
            initial={{ opacity: 0 }}
            animate={running ? { opacity: 1, rotate: 360 } : { opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={running ? { opacity: fast, rotate: { duration: 1, ease: "linear", repeat: Infinity } } : fast}
            className={`absolute inset-0 grid place-items-center ${tint}`}
          >
            <Icon name={icon} size={18} />
          </motion.span>
        </AnimatePresence>
      </span>
      <span className={`text-body-small ${step.ok === false ? "text-red" : "text-label"}`}>{stepText(t, step, apps, asked)}</span>
    </div>
  );
}

/**
 * What a turn did with the apps (ChatToolTrace.kt): a "Used Todo" row that toggles one row per
 * step. Pinned open while a call runs or the turn has no prose, since the steps are then the only
 * account of the turn; togglable otherwise. A step waiting on the user's answer is settled, so it does not pin.
 */
export function ChatToolTrace({ steps, apps, noReplyText, avatarThinking, asked = false }: {
  steps: ToolStep[];
  /** The catalogue, for the names of apps this build does not bundle. */
  apps: readonly StoreAppOut[];
  noReplyText: boolean;
  avatarThinking: boolean;
  /** The question these steps waited on was answered or passed: waiting steps read "Asked you". */
  asked?: boolean;
}) {
  const t = useT();
  const [expanded, setExpanded] = useState(false);
  // A waiting step is settled: only a running one keeps the steps pinned open.
  const pinnedOpen = noReplyText || steps.some((s) => s.ok === null && !s.waiting);
  const showSteps = pinnedOpen || expanded;
  const names = appsUsed(steps, appIdsOf(apps)).map((s) => nameOf(t, s, apps));
  const row = (
    <>
      <AgentAvatar thinking={avatarThinking} size={22} label={t.t("superin_agent_name")} />
      <span className="min-w-0 text-label-medium text-label2">{t.t("chat_apps_used", names.join(" · "))}</span>
    </>
  );
  return (
    <motion.div layout transition={fast} className="flex flex-col">
      {pinnedOpen ? (
        <div className="flex min-h-12 items-center gap-2">{row}</div>
      ) : (
        <button
          type="button"
          // aria-expanded is the web's stateDescription: VoiceOver says expanded/collapsed itself.
          aria-expanded={expanded}
          onClick={() => setExpanded((e) => !e)}
          className="flex min-h-12 items-center gap-2 text-left"
        >
          {row}
          <motion.span animate={{ rotate: showSteps ? 90 : 0 }} transition={fast} className="grid text-label2">
            <Icon name="superin_ic_chevron_right" size={16} />
          </motion.span>
        </button>
      )}
      <AnimatePresence initial={false}>
        {showSteps && (
          <motion.div {...rowMotion} className="flex flex-col gap-2 pb-1">
            {steps.map((s, i) => (
              <StepRow key={i} step={s} apps={apps} asked={asked} />
            ))}
          </motion.div>
        )}
      </AnimatePresence>
    </motion.div>
  );
}
