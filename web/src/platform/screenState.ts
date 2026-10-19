import type { UserMessage } from "./userMessage";

export type ScreenState<T> =
  | { kind: "loading" }
  | { kind: "data"; value: T; error?: UserMessage; refreshing?: boolean; reloadFailed?: boolean }
  | { kind: "error"; message: UserMessage };

/** An error over standing content keeps the content; over nothing it is the screen (ScreenState.kt). */
export function failing<T>(s: ScreenState<T>, message: UserMessage, reload = false): ScreenState<T> {
  return s.kind === "data"
    ? { ...s, error: message, refreshing: false, reloadFailed: reload }
    : { kind: "error", message };
}
