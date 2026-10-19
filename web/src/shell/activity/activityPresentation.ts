import { serverTimeMillis } from "@/platform/serverTime";
import { routeForCard } from "../cardRouting";
import { dayNumber } from "../chat/presentation";
import type { ActivityOut } from "./activityApi";

/** Where an Activity row goes (spec §5): the card's own route when routable, else the turn that did it. */
export type ActivityTarget = { kind: "route"; route: string } | { kind: "conversation"; id: string };

/** routeForCard's rules unchanged (bundled, then entitled) with the conversation as the fallback, never "nothing". */
export function activityTarget(
  row: ActivityOut,
  entitledAppIds: ReadonlySet<string> | null,
  bundledAppIds: ReadonlySet<string>,
): ActivityTarget {
  const route = row.card ? routeForCard(row.card, entitledAppIds, bundledAppIds) : null;
  return route !== null ? { kind: "route", route } : { kind: "conversation", id: row.conversation_id };
}

/** The timeline's sticky-header groups: by calendar day in `timeZone`, in the order given (newest first). */
export function activityDays(rows: ActivityOut[], timeZone: string): { day: number; rows: ActivityOut[] }[] {
  const days = new Map<number, ActivityOut[]>();
  for (const row of rows) {
    const day = dayNumber(serverTimeMillis(row.created_at), timeZone);
    const group = days.get(day);
    if (group) group.push(row);
    else days.set(day, [row]);
  }
  return [...days].map(([day, rows]) => ({ day, rows }));
}
