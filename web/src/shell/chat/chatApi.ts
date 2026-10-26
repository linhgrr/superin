import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";
import { chatEvents, type ChatEvent } from "./sse";

type S = components["schemas"];
export type ConversationPage = S["ConversationPage"];
export type MessagePage = S["MessagePage"];
export type ReportReason = S["ReportRequest"]["reason"];

export interface ChatApi {
  send(message: string, conversationId: string | null, clientMessageId: string, answer: S["ChatAnswer"] | null): AsyncIterable<ChatEvent>;
  conversations(cursor?: string | null, limit?: number): Promise<ConversationPage>;
  messages(conversationId: string, cursor?: string | null, limit?: number): Promise<MessagePage>;
  deleteConversation(id: string): Promise<void>;
  report(messageId: string, reason: ReportReason, note: string | null): Promise<void>;
}

const clock = (): "12h" | "24h" => {
  const hc = new Intl.DateTimeFormat(undefined, { hour: "numeric" }).resolvedOptions().hourCycle;
  return hc === "h11" || hc === "h12" ? "12h" : "24h";
};

export function createChatApi(http: Http): ChatApi {
  return {
    async *send(message, conversationId, clientMessageId, answer) {
      const res = await http.fetch("/v1/chat", {
        method: "POST",
        headers: { accept: "text/event-stream" },
        body: JSON.stringify({
          message,
          conversation_id: conversationId,
          timezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
          clock: clock(),
          client_message_id: clientMessageId,
          answer,
        }),
      });
      yield* chatEvents(res.body!);
    },
    conversations: (cursor, limit) =>
      must(http.api.GET("/v1/conversations", { params: { query: { cursor: cursor ?? undefined, limit } } })),
    messages: (id, cursor, limit) =>
      must(
        http.api.GET("/v1/conversations/{conversation_id}/messages", {
          params: { path: { conversation_id: id }, query: { cursor: cursor ?? undefined, limit } },
        }),
      ),
    deleteConversation: async (id) => {
      await http.api.DELETE("/v1/conversations/{conversation_id}", { params: { path: { conversation_id: id } } });
    },
    report: async (messageId, reason, note) => {
      await http.api.POST("/v1/chat/messages/{message_id}/report", {
        params: { path: { message_id: messageId } },
        body: { reason, note },
      });
    },
  };
}
