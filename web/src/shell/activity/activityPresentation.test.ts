import { expect, test } from "vitest";
import { routeOf } from "@/platform/routes";
import type { ChatCard } from "../chat/chatLogic";
import type { ActivityOut } from "./activityApi";
import { activityDays, activityTarget } from "./activityPresentation";

const zone = "Asia/Ho_Chi_Minh";
const EPOCH = "1970-01-01T00:00:00Z";
const row = (id: string, createdAt: string, card: ChatCard | null = null, conversationId = "c1"): ActivityOut =>
  ({ id, app_id: "todo", tool: "todo.add", card, conversation_id: conversationId, created_at: createdAt });
const day = (y: number, m: number, d: number) => Date.UTC(y, m - 1, d) / 86_400_000;

test("rows group by local calendar day, newest day first, order kept", () => {
  const rows = [
    row("a", "2026-10-04T08:00:00+07:00"),
    row("b", "2026-10-04T00:30:00+07:00"),
    row("c", "2026-10-03T23:59:00+07:00"),
  ];
  const days = activityDays(rows, zone);
  expect(days.map((d) => d.day)).toEqual([day(2026, 10, 4), day(2026, 10, 3)]);
  expect(days[0].rows.map((r) => r.id)).toEqual(["a", "b"]);
  expect(days[1].rows.map((r) => r.id)).toEqual(["c"]);
});

test("a routable card opens its route", () => {
  const card: ChatCard = { app_id: "todo", title: "Milk", params: { taskId: "t1" } };
  const target = activityTarget(row("a", EPOCH, card), new Set(["todo"]), new Set(["todo"]));
  expect(target).toEqual({ kind: "route", route: routeOf("todo", { taskId: "t1" }) });
});

test("no card, an unbundled app or a lapsed entitlement opens the conversation", () => {
  const card: ChatCard = { app_id: "todo", title: "Milk" };
  const conversation = { kind: "conversation", id: "c1" };
  expect(activityTarget(row("a", EPOCH), new Set(["todo"]), new Set(["todo"]))).toEqual(conversation);
  expect(activityTarget(row("a", EPOCH, card), new Set(["todo"]), new Set())).toEqual(conversation);
  expect(activityTarget(row("a", EPOCH, card), new Set(), new Set(["todo"]))).toEqual(conversation);
});
