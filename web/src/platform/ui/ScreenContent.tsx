"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { ScreenState } from "../screenState";
import { useT } from "../i18n";
import { resolve } from "../userMessage";
import { fast } from "./motion";
import { Icon } from "./Icon";
import { Mascot } from "./Mascot";
import { LargeTitle } from "./LargeTitle";

const SKELETON_CARDS = 4;

/** The list-loading placeholder: cards in the Store/Apps row shape (ScreenContent.kt). */
function Skeleton() {
  const t = useT();
  return (
    <div role="progressbar" aria-label={t.t("superin_cd_loading")} className="flex flex-col py-2">
      {Array.from({ length: SKELETON_CARDS }, (_, i) => (
        <div
          key={i}
          className={`flex items-center gap-3 bg-card px-4 py-3 ${i === 0 ? "rounded-t-md" : "border-t border-hairline"} ${i === SKELETON_CARDS - 1 ? "rounded-b-md" : ""}`}
        >
          <div className="size-13 shrink-0 animate-pulse rounded-md bg-gray-fill" />
          <div className="flex flex-1 flex-col gap-2">
            <div className="h-3.5 w-[55%] animate-pulse rounded-xs bg-gray-fill" />
            <div className="h-3 w-4/5 animate-pulse rounded-xs bg-gray-fill" />
          </div>
          {i < 2 && <div className="h-7.5 w-17 animate-pulse rounded-full bg-gray-fill" />}
        </div>
      ))}
    </div>
  );
}

/** Shown inline over standing content; a failed reload keeps the data (SuperinInlineError). */
export function InlineError({ text }: { text: string }) {
  const t = useT();
  return (
    <div role="status" className="flex items-center gap-2 py-2 text-body-medium text-red">
      <Icon name="superin_ic_error" label={t.t("superin_cd_error")} />
      <span className="flex-1">{text}</span>
    </div>
  );
}

/**
 * Draws loading and error; hands over only when there is data. The three states
 * cross-fade, keyed on the state kind, so a new payload updates in place.
 */
export function ScreenContent<T>({
  state,
  onRetry,
  title,
  inlineError = true,
  children,
}: {
  state: ScreenState<T>;
  onRetry: () => void;
  /** Draws a LargeTitle above Loading and Error; Data leaves it to the screen's own first item. */
  title?: string;
  /** false: Data never draws the inline error row (the screen shows `error` as a snackbar). */
  inlineError?: boolean;
  children: (value: T) => ReactNode;
}) {
  const t = useT();
  return (
    <AnimatePresence mode="wait" initial={false}>
      <motion.div
        key={state.kind}
        initial={{ opacity: 0 }}
        animate={{ opacity: 1 }}
        exit={{ opacity: 0 }}
        transition={fast}
        className="flex min-h-0 flex-1 flex-col"
      >
        {state.kind === "loading" && (
          <>
            {title && <LargeTitle>{title}</LargeTitle>}
            <Skeleton />
          </>
        )}
        {state.kind === "error" && (
          <>
            {title && <LargeTitle>{title}</LargeTitle>}
            <div className="flex flex-1 flex-col items-center justify-center gap-4 p-6 text-center">
              <Mascot pose="oops" size={160} />
              <p className="text-title-medium text-label">{resolve(t, state.message)}</p>
              <button
                type="button"
                onClick={onRetry}
                className="rounded-full bg-tint px-6 py-3 text-label-large text-grouped"
              >
                {t.t("superin_action_retry")}
              </button>
            </div>
          </>
        )}
        {state.kind === "data" && (
          <>
            {inlineError && state.error && <InlineError text={resolve(t, state.error)} />}
            {children(state.value)}
          </>
        )}
      </motion.div>
    </AnimatePresence>
  );
}
