import type { AppEntry } from "@/platform/AppEntry";
import { appNameOf } from "@/platform/appIdentity";
import type { Translator } from "@/platform/i18n";
import type { ChatUiState, ConversationRow, ToolStep } from "./chatLogic";

// The Chat tab's rules (ChatPresentation.kt), kept out of components so each has a test.

export type PartOfDay = "morning" | "afternoon" | "evening";

/** Spec §2.6: 05–11 morning, 12–17 afternoon, 18–04 evening. */
export const partOfDay = (hour: number): PartOfDay =>
  hour >= 5 && hour <= 11 ? "morning" : hour >= 12 && hour <= 17 ? "afternoon" : "evening";

export type ChatStatus = { kind: "idle" } | { kind: "thinking" } | { kind: "using"; tool: string };

export function chatStatus(state: ChatUiState): ChatStatus {
  if (!state.streaming) return { kind: "idle" };
  const last = state.messages.findLast((m) => !m.fromUser);
  const running = last?.steps.findLast((s) => s.ok === null);
  return running ? { kind: "using", tool: running.tool } : { kind: "thinking" };
}

/** `todo__add` -> `todo.add`; a name with a dot is already readable and returned as is. */
export const readableToolName = (tool: string): string => (tool.includes(".") ? tool : tool.replaceAll("__", "."));

/** The longest app id the tool is prefixed by (`my.notes` beats `my`); `todolist.add` is not `todo`'s. */
export function appIdOfTool(tool: string, appIds: Iterable<string>): string | null {
  const name = readableToolName(tool);
  let best: string | null = null;
  for (const id of appIds) if (name.startsWith(`${id}.`) && (best === null || id.length > best.length)) best = id;
  return best;
}

export type StepLabel =
  | { kind: "known"; key: string }
  | { kind: "usedApp"; appId: string }
  | { kind: "raw"; tool: string };

/** What one step reads: the plugin's own label, else "Used <app>", else the raw tool. */
export function stepLabel(tool: string, bundled: Record<string, AppEntry>, catalogueIds: readonly string[]): StepLabel {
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

/** Days since the epoch of the calendar day `ms` falls on in `timeZone`. */
export function dayNumber(ms: number, timeZone: string | undefined): number {
  const ymd = new Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" }).format(ms);
  const [y, m, d] = ymd.split("-").map(Number);
  return Date.UTC(y, m - 1, d) / 86_400_000;
}

/**
 * "Today, 12:32 PM" (relativeTimeOf in ChatChrome.kt): the day said relative to `now` within a week
 * either way, an absolute date past that, always with the time.
 */
export function relativeTimeOf(at: number, now: number, locale: string, timeZone?: string): string {
  const days = dayNumber(at, timeZone) - dayNumber(now, timeZone);
  if (Math.abs(days) >= 7) {
    return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short", timeZone }).format(at);
  }
  const day = new Intl.RelativeTimeFormat(locale, { numeric: "auto" }).format(days, "day");
  const time = new Intl.DateTimeFormat(locale, { timeStyle: "short", timeZone }).format(at);
  return `${day.charAt(0).toLocaleUpperCase(locale)}${day.slice(1)}, ${time}`;
}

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
