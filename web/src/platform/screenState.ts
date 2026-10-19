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

/** A pull-to-refresh over standing rows: clears the old error and flags the pull; anything else is untouched (ScreenState.kt). */
export function refreshing<T>(s: ScreenState<T>): ScreenState<T> {
  return s.kind === "data" ? { ...s, error: undefined, reloadFailed: false, refreshing: true } : s;
}

/** The error was shown: drop it and the reload flag, keep the rows (ScreenState.kt). */
export function errorShown<T>(s: ScreenState<T>): ScreenState<T> {
  return s.kind === "data" ? { ...s, error: undefined, reloadFailed: false } : s;
}
