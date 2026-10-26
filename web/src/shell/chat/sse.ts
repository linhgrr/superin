import type { components } from "@/generated/api";
import { ChatStreamTruncatedError } from "@/platform/errors";

export type ChatEvent = components["schemas"]["ChatEvent"];

// A Record over the generated union: a new event type in the schema fails typecheck here, on purpose.
const KNOWN: Record<ChatEvent["type"], true> = {
  text: true, tool_started: true, tool_finished: true, card: true, app_suggestion: true, app_installed: true, ask: true,
  done: true, error: true,
};

/**
 * One `data:` line per event, no multi-line events, no ids, no reconnection (server/agent/protocol.py).
 * Reads to EOF past the terminal event; the contract only obliges noticing EOF without one.
 */
export async function* chatEvents(body: ReadableStream<Uint8Array>): AsyncGenerator<ChatEvent> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let terminal = false;
  const parse = (line: string): ChatEvent | null => {
    if (!line.startsWith("data:")) return null;
    try {
      const event = JSON.parse(line.slice(5).trim()) as ChatEvent;
      return event && Object.hasOwn(KNOWN, event.type) ? event : null;
    } catch {
      return null;
    }
  };
  // A consumer that leaves early (sign-out) releases the HTTP body instead of leaving it streaming.
  try {
    for (;;) {
      const { value, done } = await reader.read();
      buffer += decoder.decode(value, { stream: !done });
      const lines = buffer.split(/\r?\n/);
      buffer = done ? "" : lines.pop()!;
      for (const line of lines) {
        const event = parse(line);
        if (!event) continue;
        if (event.type === "done" || event.type === "error") terminal = true;
        yield event;
      }
      if (done) break;
    }
  } finally {
    await reader.cancel().catch(() => {});
  }
  if (!terminal) throw new ChatStreamTruncatedError();
}
