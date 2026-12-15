"use client";
import { useEffect, useEffectEvent, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { components } from "@/generated/api";
import type { AppEntry, PlatformContext } from "@/platform/AppEntry";
import { accentOf, appIconOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { useOnline } from "@/platform/online";
import { routeOf } from "@/platform/routes";
import type { ScreenState } from "@/platform/screenState";
import { AppTile } from "@/platform/ui/AppTile";
import { CircleButton } from "@/platform/ui/CircleButton";
import { Icon } from "@/platform/ui/Icon";
import { useAutosize } from "@/platform/ui/autosize";
import { AgentAvatar, Mascot } from "@/platform/ui/Mascot";
import { fast, rowMotion } from "@/platform/ui/motion";
import { resolve } from "@/platform/userMessage";
import { countText } from "../billing/plan";
import { BUNDLED_BY_ID } from "../bundled";
import { navigate } from "../router";
import type { StoreAppOut } from "../store/storeApi";
import { catalogueApps, pendingOf, type StoreContent } from "../store/storeLogic";
import type { ReportReason } from "./chatApi";
import { ChatBubble, PendingTurn } from "./ChatBubble";
import { ChatAppsSheet } from "./ChatAppsSheet";
import { useChatState, type ChatController } from "./ChatController";
import { ChatEmptyState } from "./ChatEmptyState";
import { ChatHistorySheet } from "./ChatHistorySheet";
import { ChatReportSheet } from "./ChatReportSheet";
import type { ChatUiState } from "./chatLogic";
import { usingText } from "./ChatToolTrace";
import { askStates, chatStatus, installedEntries, quotaLine, relativeTimeOf, retryTexts, visibleMessages } from "./presentation";

type EntitlementOut = components["schemas"]["EntitlementOut"];

/** Within this many px of the end counts as at the bottom: a reply then keeps itself in view. */
const BOTTOM_SLOP = 48;

export type ChatScreenProps = {
  resume: ReturnType<ChatController["resume"]>;
  state: ChatUiState;
  /** Handed through to the chat cards. */
  platform: PlatformContext;
  /** The clock for "Today" and for whether a quota reset already passed. */
  now: number;
  /** The user's given name for the greeting; null shows the greeting alone. */
  givenName: string | null;
  /** The catalogue, [] until it answers: names and icons for apps this build does not bundle. */
  apps: readonly StoreAppOut[];
  /** App ids with an install in flight, so the empty chat's Install shows progress. */
  pendingInstalls: ReadonlySet<string>;
  /** The apps Superin can use, or null while the catalogue has not answered (which is not "none"). */
  installed: readonly AppEntry[] | null;
  /** The apps a chat card may open, or null while unknown (routeForCard then goes by bundled alone). */
  entitledAppIds: ReadonlySet<string> | null;
  /** The plan, or null while unknown (read as free). */
  entitlement: EntitlementOut | null;
  /** False while the browser is offline: the composer cannot send (spec decision 4). */
  online: boolean;
  onInstall(appId: string): void;
  /** Undo on an app the agent added: the Store's uninstall. */
  onUninstall(appId: string): void;
  onBrowseStore(): void;
  onUpgrade(): void;
  onSend(text: string): void;
  /** A tap on an ask's options: the asking reply's id, the labels the user sees, the values sent. */
  onAnswer(to: string, labels: string[], values: string[]): void;
  onRetry(): void;
  /** Opens the history sheet; also its retry. */
  onOpenHistory(): void;
  onCloseHistory(): void;
  onOpenConversation(id: string): void;
  onDeleteConversation(id: string): void;
  onLoadMoreHistory(): void;
  onNewConversation(): void;
  onLoadOlder(): void;
  onReport(messageId: string, reason: ReportReason, note: string): void;
  onDismissSuggestion(appId: string): void;
  /** Resolves true once the text is on the clipboard. */
  onCopy(text: string): Promise<boolean>;
  onOpenCard(route: string): void;
  onConsumePrefill(): void;
  onFocusHandled(): void;
  onClearNotice(): void;
};

/** The Chat tab's integration half (ChatRoute in ChatScreen.kt): subscribes and wires callbacks. */
export function ChatRoute({
  controller, platform, givenName, storeState, entitledAppIds, entitlement, onInstall, onUninstall, onBrowseStore, onUpgrade,
}: {
  controller: ChatController;
  platform: PlatformContext;
  givenName: string | null;
  storeState: ScreenState<StoreContent>;
  entitledAppIds: ReadonlySet<string> | null;
  entitlement: EntitlementOut | null;
  onInstall(appId: string): void;
  onUninstall(appId: string): void;
  onBrowseStore(): void;
  onUpgrade(): void;
}) {
  const state = useChatState(controller);
  const online = useOnline();
  const apps = catalogueApps(storeState);
  const installed = useMemo(() => installedEntries(entitledAppIds, BUNDLED_BY_ID, apps), [entitledAppIds, apps]);
  // Re-read whenever the page comes back: a PWA resumed the next day must not still say "Today".
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const onVisible = () => document.visibilityState === "visible" && setNow(Date.now());
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, []);
  // A failed turn's row leaves with the screen; the transcript stays (Android's DisposableEffect).
  useEffect(() => () => controller.clearError(), [controller]);
  // Stable, so the Screen's effects keyed on a callback do not re-run on every streamed delta.
  const actions = useMemo(
    () => ({
      onSend: (text: string) => controller.send(text),
      onAnswer: (to: string, labels: string[], values: string[]) => controller.answer(to, labels, values),
      onRetry: () => controller.retry(),
      onOpenHistory: () => controller.openHistory(),
      onCloseHistory: () => controller.closeHistory(),
      onOpenConversation: (id: string) => controller.loadConversation(id),
      onDeleteConversation: (id: string) => controller.deleteConversation(id),
      onLoadMoreHistory: () => controller.loadMoreHistory(),
      onNewConversation: () => controller.newConversation(),
      onLoadOlder: () => controller.loadOlderMessages(),
      onReport: (messageId: string, reason: ReportReason, note: string) => controller.report(messageId, reason, note),
      onDismissSuggestion: (appId: string) => controller.dismissSuggestion(appId),
      onCopy: (text: string) =>
        navigator.clipboard ? navigator.clipboard.writeText(text).then(() => true, () => false) : Promise.resolve(false),
      onOpenCard: (route: string) => navigate(route),
      onConsumePrefill: () => controller.consumePrefill(),
      onFocusHandled: () => controller.composerFocusHandled(),
      onClearNotice: () => controller.clearNotice(),
    }),
    [controller],
  );
  const resume = controller.resume();
  return (
    <ChatScreen
      key={resume.visit}
      resume={resume}
      state={state}
      platform={platform}
      now={now}
      givenName={givenName}
      apps={apps}
      pendingInstalls={pendingOf(storeState)}
      installed={installed}
      entitledAppIds={entitledAppIds}
      entitlement={entitlement}
      online={online}
      onInstall={onInstall}
      onUninstall={onUninstall}
      onBrowseStore={onBrowseStore}
      onUpgrade={onUpgrade}
      {...actions}
    />
  );
}

/**
 * The Chat tab (ChatScreen.kt), a pure function of its props: top controls, the transcript with its
 * own scroll, and the quota, error and notice rows over the composer, whose "+" opens the Apps sheet.
 */
export function ChatScreen({
  resume,
  state, platform, now, givenName, apps, pendingInstalls, installed, entitledAppIds, entitlement, online, onInstall, onUninstall, onBrowseStore, onUpgrade, onSend,
  onAnswer, onRetry, onOpenHistory, onCloseHistory, onOpenConversation, onDeleteConversation, onLoadMoreHistory, onNewConversation, onLoadOlder,
  onReport, onDismissSuggestion, onCopy, onOpenCard, onConsumePrefill, onFocusHandled, onClearNotice,
}: ChatScreenProps) {
  const tr = useT();
  const { t } = tr;
  const [initial] = useState(resume);
  const [draft, setDraft] = useState(initial.draft);
  const returnCard = useRef<string | undefined>(undefined);
  const scroller = useRef<HTMLDivElement>(null);
  const content = useRef<HTMLDivElement>(null);
  const composer = useRef<HTMLTextAreaElement>(null);
  const atBottom = useRef(initial.reading === null);
  const shown = useRef<{ height: number; firstKey?: string; lastKey?: string }>({ height: 0 });
  const [sentinel, setSentinel] = useState<HTMLDivElement | null>(null);
  // The reply whose flag opened the report sheet; null while it is closed.
  const [reportId, setReportId] = useState<string | null>(null);
  const [appsOpen, setAppsOpen] = useState(false);
  const appsHintId = useId();
  // Celebrate only the end of a live, successful turn, never a restored transcript.
  const [wasStreaming, setWasStreaming] = useState(state.streaming);
  const [celebrating, setCelebrating] = useState(false);
  if (wasStreaming !== state.streaming) {
    setWasStreaming(state.streaming);
    const reply = state.messages.at(-1);
    setCelebrating(
      !state.streaming && !state.error && !state.quotaExhausted &&
      reply?.fromUser === false && !reply.ask && reply.steps.every((step) => step.ok === true),
    );
  }
  useEffect(() => {
    if (!celebrating) return;
    const timer = setTimeout(() => setCelebrating(false), 1400);
    return () => clearTimeout(timer);
  }, [celebrating]);

  // Null while the plan is unknown: no offer or upgrade card promises anything about it (shownSuggestions).
  const premiumActive = entitlement === null ? null : entitlement.premium_active;
  const dismissed = useMemo(() => new Set(state.dismissedSuggestions), [state.dismissedSuggestions]);
  const visible = useMemo(
    () => visibleMessages(state.messages, BUNDLED_BY_ID, apps, dismissed, premiumActive),
    [state.messages, apps, dismissed, premiumActive],
  );
  const retryText = useMemo(() => retryTexts(visible), [visible]);
  // From the transcript, not the visible rows: an ask is open only while nothing at all follows it.
  const asks = useMemo(() => askStates(state.messages), [state.messages]);
  const newest = visible.at(-1);
  const pendingTurn = state.streaming && newest?.fromUser === true;
  const status = chatStatus(state);
  const statusText =
    status.kind === "idle" ? t("superin_agent_name") : status.kind === "thinking" ? t("chat_thinking") : usingText(tr, status.tool, apps);
  const timeOf = useMemo(() => {
    const f = new Intl.DateTimeFormat(tr.locale, { timeStyle: "short" });
    return (at: number) => f.format(at);
  }, [tr.locale]);
  // Not a dead end: when the allowance comes back and, unless the plan is already Premium, the way past
  // it. Read against `now`, which a return to the tab refreshes; the server stays the authority, so
  // nothing here touches the composer.
  const premium = entitlement?.premium_active === true;
  const quota = quotaLine(state, entitlement, now);
  const quotaText =
    quota === null
      ? null
      : quota.out
        ? quota.resetsAt === null
          ? t("chat_quota_exhausted")
          : t("chat_quota_exhausted_until", relativeTimeOf(quota.resetsAt, now, tr.locale))
        : tr.plural("chat_quota_low", quota.remaining, countText(quota.remaining, tr.locale), relativeTimeOf(quota.resetsAt, now, tr.locale));
  const upgrade = !premium && (
    <button type="button" onClick={onUpgrade} className="min-h-10 shrink-0 rounded-full px-3 text-label-large text-tint">
      {t("action_upgrade")}
    </button>
  );
  const canSend = online && !state.streaming && draft.trim() !== "";

  const send = () => {
    if (!canSend) return;
    onSend(draft);
    setDraft("");
  };

  // A send-now prompt waits out a turn in flight; a fill prompt goes only into an empty draft, never
  // over what the user typed.
  const onPrompt = (text: string, sendNow: boolean) => {
    if (sendNow) {
      if (!state.streaming) onSend(text);
      return;
    }
    if (draft.trim() === "") setDraft(text);
    composer.current?.focus();
  };

  // A prompt handed over fills the draft during render (React's "adjust state on a prop change"),
  // and only an empty one: it must not discard what the user already typed.
  const [handedOver, setHandedOver] = useState<string | null>(null);
  if (state.prefill !== handedOver) {
    setHandedOver(state.prefill);
    if (state.prefill !== null && draft.trim() === "") setDraft(state.prefill);
  }
  useEffect(() => {
    if (state.prefill === null) return;
    composer.current?.focus();
    onConsumePrefill();
  }, [state.prefill, onConsumePrefill]);

  useEffect(() => {
    if (!state.focusComposer) return;
    composer.current?.focus();
    onFocusHandled();
  }, [state.focusComposer, onFocusHandled]);

  // The report's outcome, then gone.
  useEffect(() => {
    if (state.notice === null) return;
    const id = setTimeout(onClearNotice, 4000);
    return () => clearTimeout(id);
  }, [state.notice, onClearNotice]);

  // Grows with its text up to six lines (the max-height), then scrolls inside.
  useAutosize(composer, draft);

  // A page of older messages keeps the reader's place; the user's own new message is always shown.
  useLayoutEffect(() => {
    const el = scroller.current;
    if (!el) return;
    const prev = shown.current;
    const first = visible[0]?.displayKey;
    if (prev.firstKey !== undefined && first !== prev.firstKey && visible.some((m) => m.displayKey === prev.firstKey)) {
      el.scrollTop += el.scrollHeight - prev.height;
    } else if (newest?.fromUser && newest.displayKey !== prev.lastKey) {
      atBottom.current = true;
      el.scrollTop = el.scrollHeight;
    }
    if (prev.firstKey !== undefined && first === undefined) el.scrollTop = 0;
    shown.current = { height: el.scrollHeight, firstKey: first, lastKey: newest?.displayKey };
  }, [visible, newest]);

  // Whatever grows the transcript or shrinks its window (a streamed delta, the keyboard, the
  // composer's next line) keeps the end in view, but only for a reader who was already there.
  useLayoutEffect(() => {
    const el = scroller.current;
    if (!el || !initial.reading) return;
    const { top, card } = initial.reading;
    el.scrollTop = top;
    const result = card && Array.from(el.querySelectorAll<HTMLElement>("[data-result]"))
      .find((node) => node.dataset.result === card);
    if (result) {
      const button = result.querySelector("button");
      button?.focus({ preventScroll: true });
      button?.scrollIntoView({ block: "nearest" });
    }
  }, [initial]);

  // Read the last committed draft on exit, without saving on every keystroke.
  const remember = useEffectEvent((el: HTMLDivElement | null) => {
    const card = returnCard.current;
    initial.remember(draft, el && (card || !atBottom.current) ? { top: el.scrollTop, card } : null);
  });
  useLayoutEffect(() => {
    const el = scroller.current;
    return () => remember(el);
  }, []);

  useEffect(() => {
    const el = scroller.current;
    const inner = content.current;
    if (!el || !inner) return;
    const ro = new ResizeObserver(() => {
      if (shown.current.firstKey !== undefined && atBottom.current) el.scrollTop = el.scrollHeight;
    });
    ro.observe(el);
    ro.observe(inner);
    return () => ro.disconnect();
  }, []);

  // Older pages load as the top of the transcript comes near; the controller ignores a second ask
  // while one is in flight. Re-armed per page, since a sentinel still in view fires only on observe.
  useEffect(() => {
    const root = scroller.current;
    if (!sentinel || !root) return;
    const io = new IntersectionObserver(([e]) => e.isIntersecting && onLoadOlder(), { root, rootMargin: "200px 0px 0px" });
    io.observe(sentinel);
    return () => io.disconnect();
  }, [sentinel, onLoadOlder, visible.length]);

  return (
    // Sized to the visible part while an iOS keyboard is up (useVisualViewport), 100dvh otherwise.
    <div className="flex h-[var(--vv-height,100dvh)] translate-y-[var(--vv-top,0px)] flex-col">
      <header className="flex items-center justify-between gap-2 px-4 pt-[max(12px,env(safe-area-inset-top))] pb-3">
        <CircleButton label={t("chat_history_title")} disabled={state.streaming} onClick={onOpenHistory}>
          <Icon name="superin_ic_history" />
        </CircleButton>
        <div className="flex min-w-0 items-center">
          <button
            type="button"
            aria-label={statusText}
            aria-describedby={appsHintId}
            disabled={installed === null}
            onClick={() => setAppsOpen(true)}
            className="flex h-11 max-w-full items-center gap-2 rounded-md px-2 transition-colors enabled:hover:bg-hairline"
          >
            {(visible.length > 0 || state.streaming) && (
              <AgentAvatar thinking={state.streaming} happy={celebrating} size={40} label={null} />
            )}
            <motion.span
              layout
              transition={fast}
              aria-hidden
              className="flex h-8 min-w-0 items-center gap-1 overflow-hidden"
            >
              <AnimatePresence mode="popLayout" initial={false}>
                <motion.span
                  key={statusText}
                  layout="position"
                  initial={{ opacity: 0, y: 5 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, y: -5 }}
                  transition={fast}
                  className="min-w-0 truncate text-title-medium text-label"
                >
                  {statusText}
                </motion.span>
              </AnimatePresence>
              {/* Shrinks last: a long "Using ..." ellipsizes, the chevron stays. */}
              <motion.span layout="position" transition={fast} className="grid shrink-0 text-label2">
                <Icon name="superin_ic_chevron_right" size={16} />
              </motion.span>
            </motion.span>
          </button>
          <span id={appsHintId} hidden>{t("cd_open_apps")}</span>
          {/* The polite live region that says Superin started or finished working: one status, the new
              one. Outside the button, whose content is read as its name and never announced. */}
          <span aria-live="polite" className="sr-only">{statusText}</span>
        </div>
        <CircleButton label={t("cd_new_conversation")} disabled={state.streaming} onClick={onNewConversation}>
          <Icon name="superin_ic_add_comment" />
        </CircleButton>
      </header>

      <motion.div
        ref={scroller}
        layoutScroll
        onScroll={(e) => {
          const el = e.currentTarget;
          atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < BOTTOM_SLOP;
        }}
        className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-4 [overflow-anchor:none]"
      >
        <div ref={content} className="mx-auto flex min-h-full max-w-[760px] flex-col">
          <AnimatePresence mode="wait" initial={false}>
            {visible.length === 0 ? (
              <motion.div key="empty" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast} className="flex flex-1 flex-col">
                <ChatEmptyState
                  writing={draft.trim().length > 0}
                  installed={installed}
                  bundled={BUNDLED_BY_ID}
                  apps={apps}
                  pendingInstalls={pendingInstalls}
                  givenName={givenName}
                  online={online}
                  onPrompt={onPrompt}
                  onInstall={onInstall}
                />
              </motion.div>
            ) : (
              <motion.div key="transcript" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast} className="flex flex-col gap-2 py-2">
                {state.messageCursor !== null && (
                  <div ref={setSentinel} className="flex min-h-6 justify-center text-label2">
                    <AnimatePresence initial={false}>
                      {state.loadingOlderMessages && (
                        <motion.span
                          role="progressbar"
                          aria-label={t("superin_cd_loading")}
                          initial={{ opacity: 0 }}
                          animate={{ opacity: 1, rotate: 360 }}
                          exit={{ opacity: 0 }}
                          transition={{ opacity: fast, rotate: { duration: 1, ease: "linear", repeat: Infinity } }}
                          className="grid"
                        >
                          <Icon name="superin_ic_progress_activity" size={20} />
                        </motion.span>
                      )}
                    </AnimatePresence>
                  </div>
                )}
                <p className="text-center text-body-small text-label2">{relativeTimeOf(visible[0].at, now, tr.locale)}</p>
                <AnimatePresence initial={false}>
                  {visible.map((m) => (
                    // Position only: the row grows with every streamed delta and must not scale-stretch; the trace animates its own size.
                    <motion.div key={m.displayKey} {...rowMotion} layout="position">
                      <ChatBubble
                        message={m}
                        platform={platform}
                        apps={apps}
                        entitledAppIds={entitledAppIds}
                        dismissed={dismissed}
                        pendingInstalls={pendingInstalls}
                        retry={m.displayKey in retryText ? () => onPrompt(retryText[m.displayKey], true) : null}
                        thinking={state.streaming && m === newest && m.text.trim() === ""}
                        timeOf={timeOf}
                        onCopy={onCopy}
                        onReport={setReportId}
                        onOpenCard={(route, key) => {
                          returnCard.current = key;
                          onOpenCard(route);
                        }}
                        onInstall={onInstall}
                        onDismissSuggestion={onDismissSuggestion}
                        premiumActive={premiumActive}
                        turnRunning={state.streaming}
                        onUpgrade={onUpgrade}
                        onUninstall={onUninstall}
                        onOpenApp={(id) => onOpenCard(routeOf(id))}
                        askState={asks[m.displayKey] ?? null}
                        askEnabled={online && !state.streaming}
                        onAnswer={(labels, values) => {
                          if (m.id !== null) onAnswer(m.id, labels, values);
                        }}
                        onOther={() => composer.current?.focus()}
                      />
                    </motion.div>
                  ))}
                  {pendingTurn && (
                    <motion.div key="pending" {...rowMotion}>
                      <PendingTurn />
                    </motion.div>
                  )}
                </AnimatePresence>
              </motion.div>
            )}
          </AnimatePresence>
        </div>
      </motion.div>

      {/* Clears the floating tab bar exactly as the shell's shared scroll container does; under a keyboard, which hides the bar, a gap. */}
      <div className="mx-auto flex w-full max-w-[792px] flex-col gap-2 px-4 pt-2 pb-[calc(var(--dock)+8px)] [[data-keyboard]_&]:pb-2">
        <AnimatePresence initial={false}>
          {/* Keyed by kind, not text: 10 left becoming 9 updates in place, while a row that comes, goes, or
              turns from low to out crossfades. Position only: the out card grows when its apps line arrives. */}
          {quota?.out === true && (
            <motion.div key="quota-out" {...rowMotion} layout="position" className="flex max-h-[calc(var(--vv-height,100dvh)*0.4)] shrink-0 items-start gap-3 overflow-y-auto overscroll-contain rounded-lg bg-card p-4">
              <Mascot pose="oops" size={56} />
              <div className="flex min-w-0 flex-1 flex-col gap-2">
                <p aria-live="polite" className="text-body-medium text-label">{quotaText}</p>
                {/* The apps keep working without Superin, so they stay one tap away. */}
                {installed !== null && installed.length > 0 && (
                  <>
                    <p className="text-label-medium text-label2">{t("chat_quota_apps_still_work")}</p>
                    <div className="flex flex-wrap gap-2">
                      {installed.map((entry) => (
                        <button
                          key={entry.appId}
                          type="button"
                          onClick={() => onOpenCard(routeOf(entry.appId))}
                          className="flex min-h-11 items-center gap-2 rounded-full border border-hairline px-3 text-label-large text-label transition-colors duration-200 active:bg-hairline"
                        >
                          <AppTile
                            icon={appIconOf(entry.appId, BUNDLED_BY_ID, apps.find((a) => a.id === entry.appId)?.icon)}
                            accent={accentOf(entry.appId, BUNDLED_BY_ID)}
                            size={18}
                          />
                          {t(entry.titleKey)}
                        </button>
                      ))}
                    </div>
                  </>
                )}
                {upgrade && <div className="flex justify-end">{upgrade}</div>}
              </div>
            </motion.div>
          )}
          {quota?.out === false && (
            <motion.div key="quota-low" {...rowMotion} className="flex items-center gap-2 rounded-lg bg-card py-1 ps-4 pe-1">
              <p aria-live="polite" className="flex-1 py-2 text-body-medium text-label2">{quotaText}</p>
              {upgrade}
            </motion.div>
          )}
          {state.error !== null && (
            // A live region: nothing else reports a failed turn, and silence reads as a send that worked.
            <motion.div key="error" {...rowMotion} role="status" className="flex items-center gap-2 rounded-lg bg-card px-4 py-2 text-body-medium text-red">
              <Icon name="superin_ic_error" label={t("superin_cd_error")} />
              <span className="flex-1">{resolve(tr, state.error)}</span>
              {state.retryable && (
                <button type="button" onClick={onRetry} className="py-2 text-label-large text-tint">
                  {t("superin_action_retry")}
                </button>
              )}
            </motion.div>
          )}
          {state.notice !== null && (
            <motion.div key="notice" {...rowMotion} role="status" className="rounded-lg bg-card px-4 py-2 text-body-medium text-label">
              {resolve(tr, state.notice)}
            </motion.div>
          )}
        </AnimatePresence>
        {!online && (
          <p role="status" className="hidden text-center text-label-medium text-label2 [[data-keyboard]_&]:block">
            {t("superin_offline_write")}
          </p>
        )}
        <div className="composer flex items-end gap-2 rounded-lg p-2">
          <div className="shrink-0">
            <CircleButton label={t("cd_open_apps")} disabled={state.streaming || installed === null} onClick={() => setAppsOpen(true)}>
              <Icon name="superin_ic_add" />
            </CircleButton>
          </div>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              send();
            }}
            className="flex min-w-0 flex-1 items-end gap-2"
          >
            {/* Enter inserts a newline (the iOS keyboard has no other way to); the button sends. */}
            <textarea
              ref={composer}
              rows={1}
              value={draft}
              onChange={(e) => setDraft(e.target.value)}
              placeholder={t("chat_input_placeholder")}
              aria-label={t("chat_input_placeholder")}
              className="max-h-[148px] min-w-0 flex-1 resize-none bg-transparent py-2.5 text-body-large leading-6 text-label outline-none placeholder:text-label2"
            />
            <button
              type="submit"
              aria-label={t("cd_send")}
              disabled={!canSend}
              className="grid size-11 shrink-0 place-items-center rounded-xs bg-tint text-grouped transition-colors disabled:bg-gray-fill disabled:text-label2"
            >
              <Icon name="superin_ic_send" size={20} />
            </button>
          </form>
        </div>
      </div>

      {state.history !== null && (
        <ChatHistorySheet
          history={state.history}
          onClose={onCloseHistory}
          onOpen={onOpenConversation}
          onDelete={onDeleteConversation}
          onLoadMore={onLoadMoreHistory}
          onRetry={onOpenHistory}
        />
      )}
      <ChatAppsSheet
        open={appsOpen}
        installed={installed ?? []}
        bundled={BUNDLED_BY_ID}
        apps={apps}
        streaming={state.streaming}
        online={online}
        onOpenApp={(id) => onOpenCard(routeOf(id))}
        onPrompt={onPrompt}
        onBrowseStore={onBrowseStore}
        onClose={() => setAppsOpen(false)}
      />
      <ChatReportSheet
        open={reportId !== null}
        onClose={() => setReportId(null)}
        onSubmit={(reason, note) => {
          if (reportId !== null) onReport(reportId, reason, note);
          setReportId(null);
        }}
      />
    </div>
  );
}
