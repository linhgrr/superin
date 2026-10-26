import { expect, test } from "vitest";
import { ChatStreamTruncatedError } from "@/platform/errors";
import { chatEvents } from "./sse";

const stream = (...chunks: string[]) =>
  new ReadableStream<Uint8Array>({
    start(c) {
      chunks.forEach((s) => c.enqueue(new TextEncoder().encode(s)));
      c.close();
    },
  });
const collect = async (s: ReadableStream<Uint8Array>) => {
  const out = [];
  for await (const e of chatEvents(s)) out.push(e);
  return out;
};

test("data lines become events, split across chunks, pings ignored", async () => {
  const events = await collect(
    stream(': ping\n\ndata: {"type":"te', 'xt","text":"Hi"}\n\n', 'data: {"type":"done","conversation_id":"c1"}\n\n'),
  );
  expect(events.map((e) => e.type)).toEqual(["text", "done"]);
  expect(events[0].text).toBe("Hi");
});

test("unknown types and bad JSON are skipped, not fatal", async () => {
  const events = await collect(stream('data: {"type":"hologram"}\n', "data: {not json\n", 'data: {"type":"done"}\n'));
  expect(events.map((e) => e.type)).toEqual(["done"]);
});

test("EOF without done or error is a truncated stream", async () => {
  await expect(collect(stream('data: {"type":"text","text":"x"}\n'))).rejects.toBeInstanceOf(ChatStreamTruncatedError);
});

test("an error event is terminal too", async () => {
  const events = await collect(stream('data: {"type":"error","error_code":"llm_unavailable"}\n'));
  expect(events[0]).toMatchObject({ type: "error", error_code: "llm_unavailable" });
});

test("CRLF line endings work", async () => {
  const events = await collect(stream('data: {"type":"done"}\r\n\r\n'));
  expect(events).toHaveLength(1);
});

test("a consumer that stops early releases the body", async () => {
  let cancelled = false;
  const body = new ReadableStream<Uint8Array>({
    start(c) {
      c.enqueue(new TextEncoder().encode('data: {"type":"text","text":"a"}\n'));
    },
    cancel() {
      cancelled = true;
    },
  });
  for await (const e of chatEvents(body)) {
    expect(e.type).toBe("text");
    break;
  }
  expect(cancelled).toBe(true);
});

test("an ask event is known and keeps its options", async () => {
  const events = await collect(
    stream(
      'data: {"type":"ask","ask":{"question":"Q?","options":[{"label":"A","value":"a"},{"label":"B","value":"b","destructive":true}]}}\n',
      'data: {"type":"done"}\n',
    ),
  );
  expect(events.map((e) => e.type)).toEqual(["ask", "done"]);
  expect(events[0].ask?.options.map((o) => o.value)).toEqual(["a", "b"]);
});
