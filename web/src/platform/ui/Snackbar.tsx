"use client";
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { fast } from "./motion";

export type SnackbarSpec = { text: string; action?: { label: string; onClick: () => void }; long?: boolean };
type SnackbarApi = { show(s: SnackbarSpec): void; dismiss(): void };
type Current = SnackbarSpec & { id: number };

const ApiContext = createContext<SnackbarApi | null>(null);
const CurrentContext = createContext<Current | null>(null);

/** Material's Short and Long. An action always gets Long: M3 would otherwise leave it up forever. */
const SHORT_MS = 4000;
const LONG_MS = 10000;

/** Holds the one snackbar on screen (SuperinMessageSnackbar): a new `show` replaces it, never queues. */
export function SnackbarProvider({ children }: { children: ReactNode }) {
  const [current, setCurrent] = useState<Current | null>(null);
  const nextId = useRef(0);
  const show = useCallback((s: SnackbarSpec) => setCurrent({ ...s, id: ++nextId.current }), []);
  const dismiss = useCallback(() => setCurrent(null), []);
  const api = useMemo(() => ({ show, dismiss }), [show, dismiss]);

  // Keyed on the id, so a replacement restarts the clock and a stale timer never hides its successor.
  useEffect(() => {
    if (!current) return;
    const ms = current.long || current.action ? LONG_MS : SHORT_MS;
    const timer = setTimeout(() => setCurrent((c) => (c?.id === current.id ? null : c)), ms);
    return () => clearTimeout(timer);
  }, [current]);

  return (
    <ApiContext.Provider value={api}>
      <CurrentContext.Provider value={current}>{children}</CurrentContext.Provider>
    </ApiContext.Provider>
  );
}

/** Stable across renders, so it is safe in effect dependencies. */
export function useSnackbar(): SnackbarApi {
  const api = useContext(ApiContext);
  if (!api) throw new Error("useSnackbar outside SnackbarProvider");
  return api;
}

/** Draws the current snackbar; where it sits is the caller's (the shell puts it above the tab bar). */
export function SnackbarHost({ className }: { className?: string }) {
  const current = useContext(CurrentContext);
  const { dismiss } = useSnackbar();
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
            <span className="min-w-0 flex-1 py-2 text-body-medium text-label">{current.text}</span>
            {current.action && (
              <button
                type="button"
                onClick={() => {
                  current.action?.onClick();
                  dismiss();
                }}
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
