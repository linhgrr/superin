import type { components } from "@/generated/api";
import type { AppEntry, AppPrompt, Bundled } from "@/platform/AppEntry";
import { appNameOf } from "@/platform/appIdentity";
import { dayNumber } from "@/platform/dates";
import type { Translator } from "@/platform/i18n";
import type { StoreAppOut } from "../store/storeApi";
import type { ChatMessage, ChatUiState, ConversationRow, ToolStep } from "./chatLogic";

type EntitlementOut = components["schemas"]["EntitlementOut"];

// The Chat tab's rules (ChatPresentation.kt), kept out of components so each has a test.

export type PartOfDay = "morning" | "afternoon" | "evening";

/** Spec §2.6: 05–11 morning, 12–17 afternoon, 18–04 evening. */
export const partOfDay = (hour: number): PartOfDay =>
  hour >= 5 && hour <= 11 ? "morning" : hour >= 12 && hour <= 17 ? "afternoon" : "evening";

export type ChatStatus = { kind: "idle" } | { kind: "thinking" } | { kind: "using"; tool: string };

export function chatStatus(state: ChatUiState): ChatStatus {
  if (!state.streaming) return { kind: "idle" };
  const last = state.messages.findLast((m) => !m.fromUser);
  // A waiting step is the user's to answer, not a call still running (chat-ask spec §2).
  const running = last?.steps.findLast((s) => s.ok === null && !s.waiting);
  return running ? { kind: "using", tool: running.tool } : { kind: "thinking" };
}

/** `todo__add` -> `todo.add`; a name with a dot is already readable and returned as is. */
export const readableToolName = (tool: string): string => (tool.includes(".") ? tool : tool.replaceAll("__", "."));

/** The platform's trash tools read as one named subject, like an app: no app owns them (ChatToolTrace.tsx appLabel). */
export const TRASH_SUBJECT = "trash";

/** The longest app id the tool is prefixed by (`my.notes` beats `my`); `todolist.add` is not `todo`'s. */
export function appIdOfTool(tool: string, appIds: Iterable<string>): string | null {
  const name = readableToolName(tool);
  if (name.startsWith(`${TRASH_SUBJECT}.`)) return TRASH_SUBJECT;
  let best: string | null = null;
  for (const id of appIds) if (name.startsWith(`${id}.`) && (best === null || id.length > best.length)) best = id;
  return best;
}

export type StepLabel =
  | { kind: "known"; key: string }
  | { kind: "usedApp"; appId: string }
  | { kind: "raw"; tool: string };

/** The platform's own tools: no app owns them, so their labels come before the app lookup. */
const PLATFORM_STEP_LABELS: Record<string, string> = {
  "trash.list": "chat_step_trash_list",
  "trash.restore": "chat_step_trash_restore",
};

/** What one step reads: the plugin's own label, else "Used <app>", else the raw tool. */
export function stepLabel(tool: string, bundled: Record<string, AppEntry>, catalogueIds: readonly string[]): StepLabel {
  const platform = PLATFORM_STEP_LABELS[readableToolName(tool)];
  if (platform) return { kind: "known", key: platform };
  const appId = appIdOfTool(tool, [...Object.keys(bundled), ...catalogueIds]);
  if (appId === null) return { kind: "raw", tool };
  const key = bundled[appId]?.toolLabel?.(readableToolName(tool));
  return key ? { kind: "known", key } : { kind: "usedApp", appId };
}

/**
 * A finished step's words (AppViews.kt doneStepText), shared by Chat's trace and the Activity rows: the
 * plugin's label, else "Used <app>" (a bundled app's own title, else the catalogue's name), else the raw tool.
 */
export function doneStepText(
  tool: string,
  bundled: Record<string, AppEntry>,
  apps: readonly { id: string; name: string }[],
  t: Translator["t"],
): string {
  const label = stepLabel(tool, bundled, apps.map((a) => a.id));
  if (label.kind === "known") return t(label.key);
  if (label.kind === "raw") return t("chat_apps_used", label.tool);
  const name = apps.find((a) => a.id === label.appId)?.name ?? label.appId;
  return t("chat_apps_used", appNameOf(label.appId, bundled, name, t));
}

/** Each step's app id (or its raw tool when no app claims it), distinct, in order of first use. */
export function appsUsed(steps: ToolStep[], appIds: Iterable<string>): string[] {
  const ids = [...appIds];
  return [...new Set(steps.map((s) => appIdOfTool(s.tool, ids) ?? s.tool))];
}

export type HistoryBucket = "today" | "yesterday" | "previous7Days" | "older";
const BUCKET_ORDER: HistoryBucket[] = ["today", "yesterday", "previous7Days", "older"];

export { dayNumber, dayOfYear, relativeTimeOf } from "@/platform/dates";

/** Spec §2.2's groups, by calendar day in `timeZone`; a timestamp ahead of `now` is today. */
export function historyBucket(updatedAtMillis: number, now: number, timeZone: string): HistoryBucket {
  const age = dayNumber(now, timeZone) - dayNumber(updatedAtMillis, timeZone);
  return age <= 0 ? "today" : age === 1 ? "yesterday" : age <= 7 ? "previous7Days" : "older";
}

/** Rows grouped by bucket, buckets in order, rows in the order given (newest first); empty buckets are omitted. */
export function groupHistory(
  rows: ConversationRow[],
  now: number,
  timeZone: string,
): [HistoryBucket, ConversationRow[]][] {
  const groups = new Map<HistoryBucket, ConversationRow[]>();
  for (const r of rows) {
    const b = historyBucket(r.updatedAtMillis, now, timeZone);
    groups.set(b, [...(groups.get(b) ?? []), r]);
  }
  return BUCKET_ORDER.flatMap((b) => {
    const items = groups.get(b);
    return items ? [[b, items] as [HistoryBucket, ConversationRow[]]] : [];
  });
}

/** One empty-chat suggestion card; `appId` null for a cross-app prompt. */
export type Suggestion = { appId: string | null; textKey: string; sendNow: boolean };

/** The empty chat's prompts that need no one app (ChatEmptyState.kt). */
export const CROSS_APP_PROMPTS: AppPrompt[] = [
  { textKey: "chat_prompt_plan_day", sendNow: true },
  { textKey: "chat_prompt_week", sendNow: true },
];

/**
 * Spec §2.6: a cross-app prompt first when two or more apps are installed, then one prompt per
 * installed app; the app order and each app's prompt rotate by `dayOfYear`, so the screen changes
 * day to day without randomness a test could not pin. At most four.
 */
export function suggestions(
  installed: readonly AppEntry[],
  dayOfYear: number,
  crossApp: readonly AppPrompt[] = CROSS_APP_PROMPTS,
): Suggestion[] {
  const out: Suggestion[] = [];
  if (installed.length >= 2 && crossApp.length > 0) {
    const p = crossApp[dayOfYear % crossApp.length];
    out.push({ appId: null, textKey: p.textKey, sendNow: p.sendNow });
  }
  const withPrompts = installed.filter((e) => e.prompts.length > 0);
  const shift = withPrompts.length > 0 ? dayOfYear % withPrompts.length : 0;
  for (const e of [...withPrompts.slice(shift), ...withPrompts.slice(0, shift)]) {
    const p = e.prompts[dayOfYear % e.prompts.length];
    out.push({ appId: e.appId, textKey: p.textKey, sendNow: p.sendNow });
  }
  return out.slice(0, 4);
}

/**
 * The apps Superin can use right now: entitled, bundled, in catalogue order. Null while entitlement is
 * unknown, which the screens render as "no number" rather than as zero.
 */
export function installedEntries(
  entitledAppIds: ReadonlySet<string> | null,
  bundled: Bundled,
  apps: readonly StoreAppOut[],
): AppEntry[] | null {
  if (entitledAppIds === null) return null;
  return apps.flatMap((a) => (entitledAppIds.has(a.id) && Object.hasOwn(bundled, a.id) ? [bundled[a.id]] : []));
}

/** "Superin can also…" (spec §2.6): bundled catalogue apps not installed yet, at most two. */
export const installableEntries = (bundled: Bundled, apps: readonly StoreAppOut[]): StoreAppOut[] =>
  apps.filter((a) => !a.installed && Object.hasOwn(bundled, a.id)).slice(0, 2);

/** Where a chat card's app came from: the agent proposed it, or the agent already installed it. */
export type SuggestionOrigin = "suggested" | "installed";

/** One card to draw under a reply: the catalogue row and how the turn brought it up. */
export type ShownSuggestion = { app: StoreAppOut; origin: SuggestionOrigin };

/** What the card says and offers (spec section 3), derived from the live catalogue row each time, never stored. */
export type SuggestionState = "offer" | "upgrade" | "added" | "ready";

/**
 * The card's state from the row as the Store holds it now, so an install, an undo or a plan change redraws it.
 * An app the user can use is Added when the agent installed it this turn, Ready when they installed it from an
 * offer. A Premium app is an Upgrade for a free user whether or not its row is installed (a locked install stays
 * locked); everything else is an Offer.
 */
export function suggestionState(app: StoreAppOut, origin: SuggestionOrigin, premiumActive: boolean): SuggestionState {
  if (app.installed && app.entitled === true) return origin === "installed" ? "added" : "ready";
  if (app.premium && (app.installed || !premiumActive)) return "upgrade";
  return "offer";
}

/**
 * The cards that will draw under a message (ChatSuggestionCard.kt): the apps the agent installed first, then the
 * ones it proposed minus any it also installed (one card per app), each an app this build can draw (bundled, and
 * the catalogue knows it). The one rule for both the transcript filter and the bubble, so a turn is never kept
 * for a card that is not drawn.
 *
 * Dismissal ("Not now") hides a card that is an Offer or an Upgrade now, whatever its origin (an undone install
 * is an Offer again); an Added or Ready card stays, it is a record of what happened.
 * `premiumActive` null means the plan is not known yet: no Offer or Upgrade card draws then, since either would
 * promise something about a plan nobody has read; an app already installed and usable still draws. While the
 * catalogue is loading or failing a turn holding only cards draws no row: there is no app name to show.
 */
export function shownSuggestions(
  message: ChatMessage,
  bundled: Bundled,
  apps: readonly StoreAppOut[],
  dismissed: ReadonlySet<string>,
  premiumActive: boolean | null,
): ShownSuggestion[] {
  const installed = message.installedApps.map((id) => [id, "installed"] as const);
  const suggested = message.suggestedApps
    .filter((id) => !message.installedApps.includes(id))
    .map((id) => [id, "suggested"] as const);
  return [...installed, ...suggested].flatMap(([id, origin]) => {
    const app = apps.find((a) => a.id === id);
    if (!app || !Object.hasOwn(bundled, id)) return [];
    const usable = app.installed && app.entitled === true;
    if (dismissed.has(id) && !usable) return [];
    if (premiumActive === null && !usable) return [];
    return [{ app, origin }];
  });
}

/**
 * The transcript's rows (ChatScreen.kt `visible`). The reply bubble is appended empty and filled as
 * events arrive, so a message with nothing to draw is dropped. Steps count (a first-round tool call
 * leaves the bubble steps-only), and so does a drawn suggestion: a turn can be nothing but an install offer.
 */
export const visibleMessages = (
  messages: ChatMessage[],
  bundled: Bundled,
  apps: readonly StoreAppOut[],
  dismissed: ReadonlySet<string>,
  premiumActive: boolean | null,
): ChatMessage[] =>
  messages.filter(
    (m) =>
      m.text.trim() !== "" ||
      m.cards.length > 0 ||
      m.steps.length > 0 ||
      shownSuggestions(m, bundled, apps, dismissed, premiumActive).length > 0,
  );

/** What "Try again" re-sends, per turn with a suggestion (by `displayKey`): the user message before it. One pass. */
export function retryTexts(messages: ChatMessage[]): Record<string, string> {
  let lastAsked: string | null = null;
  const out: Record<string, string> = {};
  for (const m of messages) {
    if (m.fromUser) lastAsked = m.text;
    else if (lastAsked !== null && m.suggestedApps.length > 0) out[m.displayKey] = lastAsked;
  }
  return out;
}

/**
 * What is left of the plan's allowance when that is a tenth of the limit or less (0 when none is,
 * which `used` past `limit` after a downgrade also reads as), or null above that. Integer division, as
 * the owner set it: the free plan's 100 warns from 10 left, Premium's 2,000 from 200 (ChatChrome.kt).
 */
export function remainingIfLow(e: EntitlementOut): number | null {
  const left = Math.max(e.messages_limit - e.messages_used, 0);
  return left <= Math.floor(e.messages_limit / 10) ? left : null;
}

/** The one quota row above the composer: out of messages (with when they return, if known), or only low. */
export type QuotaLine = { out: true; resetsAt: number | null } | { out: false; remaining: number; resetsAt: number };

/**
 * ChatScreen.kt's quotaLine. A refused send outranks the plan's count (the count was read after the last
 * turn), and each is gone once its window has reset: "available again: yesterday" would contradict
 * itself. At none left the count says the refusal's own words, so the two are one row, never twins.
 */
export function quotaLine(
  state: Pick<ChatUiState, "quotaExhausted" | "quotaResetsAt">,
  entitlement: EntitlementOut | null,
  now: number,
): QuotaLine | null {
  if (state.quotaExhausted && (state.quotaResetsAt ?? Infinity) > now) return { out: true, resetsAt: state.quotaResetsAt };
  if (entitlement === null) return null;
  const resetsAt = Date.parse(entitlement.messages_reset_at);
  // NaN (a stamp that does not parse) fails this too: the row needs a time to show.
  if (!(resetsAt > now)) return null;
  const remaining = remainingIfLow(entitlement);
  if (remaining === null) return null;
  return remaining === 0 ? { out: true, resetsAt } : { out: false, remaining, resetsAt };
}

/** Where an ask stands (chat-ask spec §4.1). */
export type AskState = { kind: "open" } | { kind: "answered"; values: string[] } | { kind: "closed" };

/**
 * Each asking reply's state, by displayKey, read from the transcript so it survives a reload (ChatPresentation.kt
 * askStates). Only an ask with a stored id is drawn: an answer must name it, and a live one gets its id from `done`
 * (plan ruling 16). The message after it decides: none, open; a user message answering this ask, answered; anything
 * else, closed. The null checks are loose: an offline copy saved before asks existed has neither field.
 */
export function askStates(messages: readonly ChatMessage[]): Record<string, AskState> {
  const out: Record<string, AskState> = {};
  messages.forEach((m, i) => {
    if (m.fromUser || m.ask == null || m.id === null) return;
    const next = messages[i + 1];
    const answer = next?.fromUser ? next.answer : null;
    out[m.displayKey] =
      next === undefined
        ? { kind: "open" }
        : answer && answer.to === m.id
          ? { kind: "answered", values: answer.values }
          : { kind: "closed" };
  });
  return out;
}
