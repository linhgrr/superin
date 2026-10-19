"use client";
import { createContext, useCallback, useContext, useEffect, useEffectEvent, useMemo, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "../i18n";
import { resolve, type UserMessage } from "../userMessage";
import { fast } from "./motion";

export type SnackbarSpec = {
  text: string;
  action?: { label: string; onClick: () => void };
  long?: boolean;
  /** Called exactly once when this snackbar leaves (timeout, replaced, `dismiss()`, or its action), unless `cancel` took it. */
  onDismiss?: () => void;
};
type SnackbarApi = {
  /** Returns the snackbar's id, for `cancel`. */
  show(s: SnackbarSpec): number;
  dismiss(): void;
  /** Takes snackbar `id` down without its `onDismiss`, if it is still the one up (a cancelled showSnackbar). */
  cancel(id: number): void;
};
type Current = SnackbarSpec & { id: number };

const ApiContext = createContext<SnackbarApi | null>(null);
const CurrentContext = createContext<{ current: Current | null; act(id: number): void }>({ current: null, act: () => {} });

/** Material's Short and Long. An action always gets Long: M3 would otherwise leave it up forever. */
const SHORT_MS = 4000;
const LONG_MS = 10000;

/** Holds the one snackbar on screen (SuperinMessageSnackbar): a new `show` replaces it, never queues. */
export function SnackbarProvider({ children }: { children: ReactNode }) {
  const [current, setCurrent] = useState<Current | null>(null);
  // The ref is the one truth of what is up, so each snackbar is swapped out, and its onDismiss
  // called, exactly once whichever path takes it down.
  const shown = useRef<Current | null>(null);
  const nextId = useRef(0);
  const replace = useCallback((next: Current | null) => {
    const prev = shown.current;
    shown.current = next;
    setCurrent(next);
    prev?.onDismiss?.();
  }, []);
  const show = useCallback((s: SnackbarSpec) => {
    const id = ++nextId.current;
    replace({ ...s, id });
    return id;
  }, [replace]);
  const dismiss = useCallback(() => replace(null), [replace]);
  const cancel = useCallback((id: number) => {
    if (shown.current?.id !== id) return;
    shown.current = null;
    setCurrent(null);
  }, []);
  const api = useMemo(() => ({ show, dismiss, cancel }), [show, dismiss, cancel]);
  // Dismissed first, so an action that shows a new snackbar keeps it. By id: a replaced pill still
  // fading out must not run its action or take down its successor.
  const act = useCallback((id: number) => {
    const c = shown.current;
    if (c?.id !== id) return;
    replace(null);
    c.action?.onClick();
  }, [replace]);
  const host = useMemo(() => ({ current, act }), [current, act]);

  // Keyed on the id, so a replacement restarts the clock and a stale timer never hides its successor.
  useEffect(() => {
    if (!current) return;
    const ms = current.long || current.action ? LONG_MS : SHORT_MS;
    const timer = setTimeout(() => shown.current?.id === current.id && replace(null), ms);
    return () => clearTimeout(timer);
  }, [current, replace]);

  return (
    <ApiContext.Provider value={api}>
      <CurrentContext.Provider value={host}>{children}</CurrentContext.Provider>
    </ApiContext.Provider>
  );
}

/** Stable across renders, so it is safe in effect dependencies. */
export function useSnackbar(): SnackbarApi {
  const api = useContext(ApiContext);
  if (!api) throw new Error("useSnackbar outside SnackbarProvider");
  return api;
}

/**
 * How a screen's data error reaches the user: shown once per error, then reported shown as it goes.
 * Retry only for a failed reload, so a failed tap is a plain message over the screen it failed on.
 * A screen whose sheet shows the error inline passes `undefined` while the sheet is up.
 *
 * Kotlin's `LaunchedEffect(message)` (SuperinMessageSnackbar): when `error` changes or turns `undefined`,
 * the snackbar this hook showed is cancelled, taken down without `onErrorShown`. Otherwise an old Retry
 * snackbar timing out behind a sheet would report shown, and clear, the error the sheet now shows inline.
 */
export function useErrorSnackbar({ error, reloadFailed, onRetry, onErrorShown }: {
  error: UserMessage | undefined;
  reloadFailed: boolean;
  onRetry(): void;
  onErrorShown(): void;
}): void {
  const translator = useT();
  const snackbar = useSnackbar();
  const show = useEffectEvent((message: UserMessage) =>
    snackbar.show({
      text: resolve(translator, message),
      action: reloadFailed ? { label: translator.t("superin_action_retry"), onClick: onRetry } : undefined,
      onDismiss: onErrorShown,
    }),
  );
  const mine = useRef<number | null>(null);
  useEffect(() => {
    if (mine.current !== null) snackbar.cancel(mine.current);
    mine.current = error ? show(error) : null;
  }, [error, snackbar]);
}

/** Draws the current snackbar; where it sits is the caller's (the shell puts it above the tab bar). */
export function SnackbarHost({ className }: { className?: string }) {
  const { current, act } = useContext(CurrentContext);
  return (
    // The live region stays mounted, so each new pill inside it is announced (politely: whatever
    // the user is reading matters more). One grid cell: a replaced pill fades out under its successor.
    <div role="status" aria-live="polite" className={`pointer-events-none grid ${className ?? ""}`}>
      <AnimatePresence>
        {current && (
          <motion.div
            key={current.id}
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: 8 }}
            transition={fast}
            className="pointer-events-auto col-start-1 row-start-1 flex min-h-12 items-center gap-2 rounded-full border border-hairline bg-frosted py-1 ps-5 pe-2 backdrop-blur-xl"
          >
            <span className="min-w-0 flex-1 py-2 text-body-medium whitespace-pre-line text-label">{current.text}</span>
            {current.action && (
              <button
                type="button"
                onClick={() => act(current.id)}
                className="shrink-0 rounded-full px-3 py-2 text-label-large text-tint"
              >
                {current.action.label}
              </button>
            )}
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
