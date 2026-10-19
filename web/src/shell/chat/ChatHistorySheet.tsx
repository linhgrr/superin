"use client";
import { useMemo, useRef, useState, type MouseEvent, type PointerEvent } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { Mascot } from "@/platform/ui/Mascot";
import { fast, rowMotion } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { Sheet, SheetClose } from "@/platform/ui/Sheet";
import type { ChatHistoryContent, ConversationRow } from "./chatLogic";
import { groupHistory, relativeTimeOf, type HistoryBucket } from "./presentation";

const BUCKET_LABEL: Record<HistoryBucket, string> = {
  today: "chat_history_today",
  yesterday: "chat_history_yesterday",
  previous7Days: "chat_history_week",
  older: "chat_history_older",
};

/** Android's long-press timeout; a finger that travels further than the slop is scrolling instead. */
const LONG_PRESS_MS = 500;
const PRESS_SLOP_PX = 10;

/**
 * The history sheet (ChatHistorySheet.kt): every conversation, newest first, grouped by day.
 * ScreenContent draws loading, the error over a retry, and the inline error over standing rows (a
 * failed row tap or load-more must not blank a list still being read). Mounted while
 * `state.history` is non-null; a chosen row slides the sheet shut first, then opens.
 */
export function ChatHistorySheet({ history, onClose, onOpen, onDelete, onLoadMore, onRetry }: {
  history: ScreenState<ChatHistoryContent>;
  onClose(): void;
  onOpen(id: string): void;
  onDelete(id: string): void;
  onLoadMore(): void;
  onRetry(): void;
}) {
  const { t } = useT();
  const [open, setOpen] = useState(true);
  // The row that closed the sheet: opened once the slide-out ends (Android's hide-then-select).
  const chosen = useRef<string | null>(null);
  return (
    <Sheet
      open={open}
      onOpenChange={setOpen}
      onClosed={() => (chosen.current === null ? onClose() : onOpen(chosen.current))}
      title={t("chat_history_title")}
    >
      <ScreenContent state={history} onRetry={onRetry}>
        {(content) => (
          <AnimatePresence mode="wait" initial={false}>
            {content.items.length === 0 ? (
              <motion.div key="empty" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast} className="flex flex-col items-center gap-3 py-6">
                <Mascot pose="rest" size={96} />
                <p className="text-body-large text-label2">{t("chat_history_empty")}</p>
              </motion.div>
            ) : (
              <motion.div key="list" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast}>
                <HistoryList content={content} onChoose={(id) => (chosen.current = id)} onDelete={onDelete} onLoadMore={onLoadMore} />
              </motion.div>
            )}
          </AnimatePresence>
        )}
      </ScreenContent>
    </Sheet>
  );
}

function HistoryList({ content, onChoose, onDelete, onLoadMore }: {
  content: ChatHistoryContent;
  onChoose(id: string): void;
  onDelete(id: string): void;
  onLoadMore(): void;
}) {
  const { t } = useT();
  // "Now" is fixed for the sheet's life: one left open across midnight keeps yesterday's grouping.
  const [now] = useState(Date.now);
  const groups = useMemo(
    () => groupHistory(content.items, now, Intl.DateTimeFormat().resolvedOptions().timeZone),
    [content.items, now],
  );
  const [confirmId, setConfirmId] = useState<string | null>(null);
  // The confirm row replaces a row while the long-press finger is still down, and WebKit clicks
  // wherever it lifts: only a press that began on the confirm row (or a keyboard click) may act.
  const pressedConfirm = useRef(false);
  const askToDelete = (id: string) => {
    pressedConfirm.current = false;
    setConfirmId(id);
  };
  const confirmed = (e: MouseEvent, act: () => void) => {
    if (pressedConfirm.current || e.detail === 0) act();
  };
  // Every row animates its place, so a delete closes the gap and a loaded page fades in.
  return (
    <div className="flex flex-col pb-4">
      <AnimatePresence initial={false}>
        {groups.flatMap(([bucket, rows]) => [
          <motion.h3 key={bucket} {...rowMotion} className="px-4 pt-4 pb-2 text-body-small text-label2 uppercase">
            {t(BUCKET_LABEL[bucket])}
          </motion.h3>,
          ...rows.map((row, i) => (
            <motion.div
              key={row.id}
              {...rowMotion}
              // Position only: swapping to the taller confirm row would otherwise scale-stretch its text.
              layout="position"
              className={`overflow-hidden bg-card ${i === 0 ? "rounded-t-md" : "border-t border-hairline"} ${i === rows.length - 1 ? "rounded-b-md" : ""}`}
            >
              <AnimatePresence mode="wait" initial={false}>
                {confirmId === row.id ? (
                  <motion.div key="confirm" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast} role="group" aria-label={t("chat_history_delete_title")} onPointerDown={() => (pressedConfirm.current = true)} className="flex flex-col gap-1 px-4 pt-3 pb-1">
                    <p className="text-body-large text-label">{t("chat_history_delete_title")}</p>
                    <p className="text-body-small text-label2">{t("chat_history_delete_body")}</p>
                    <div className="flex justify-end gap-2">
                      {/* Focus lands here, not back on the page, when the row appears. */}
                      <button type="button" autoFocus onClick={(e) => confirmed(e, () => setConfirmId(null))} className="px-3 py-2 text-label-large text-tint">
                        {t("action_cancel")}
                      </button>
                      <button
                        type="button"
                        onClick={(e) =>
                          confirmed(e, () => {
                            onDelete(row.id);
                            setConfirmId(null);
                          })
                        }
                        className="px-3 py-2 text-label-large text-red"
                      >
                        {t("chat_history_delete")}
                      </button>
                    </div>
                  </motion.div>
                ) : (
                  <motion.div key="row" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={fast}>
                    <HistoryRow row={row} now={now} onChoose={onChoose} onLongPress={() => askToDelete(row.id)} />
                  </motion.div>
                )}
              </AnimatePresence>
            </motion.div>
          )),
        ])}
        {/* Only while the server says there is another page. */}
        {content.nextCursor !== null && (
          <motion.div key="load_more" {...rowMotion} className="flex justify-center pt-2">
            <button type="button" onClick={onLoadMore} className="px-4 py-2 text-label-large text-tint">
              {t("superin_action_load_more")}
            </button>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/** Tap opens; long-press, right-click or the Delete key asks to delete (combinedClickable's onLongClick). */
function HistoryRow({ row, now, onChoose, onLongPress }: {
  row: ConversationRow;
  now: number;
  onChoose(id: string): void;
  onLongPress(): void;
}) {
  const { t, locale } = useT();
  const press = useRef<{ x: number; y: number; timer: number } | null>(null);
  // Set when the long-press fired, so the click its release produces neither opens nor closes.
  const longPressed = useRef(false);
  const cancel = () => {
    if (press.current) clearTimeout(press.current.timer);
    press.current = null;
  };
  const down = (e: PointerEvent) => {
    cancel();
    longPressed.current = false;
    const timer = window.setTimeout(() => {
      longPressed.current = true;
      onLongPress();
    }, LONG_PRESS_MS);
    press.current = { x: e.clientX, y: e.clientY, timer };
  };
  const move = (e: PointerEvent) => {
    const p = press.current;
    if (p && Math.hypot(e.clientX - p.x, e.clientY - p.y) > PRESS_SLOP_PX) cancel();
  };
  return (
    <SheetClose asChild>
      <button
        type="button"
        aria-keyshortcuts="Delete"
        onPointerDown={down}
        onPointerMove={move}
        onPointerUp={cancel}
        onPointerLeave={cancel}
        onPointerCancel={cancel}
        onContextMenu={(e) => {
          e.preventDefault();
          cancel();
          onLongPress();
        }}
        onKeyDown={(e) => {
          if (e.key !== "Delete" && e.key !== "Backspace") return;
          e.preventDefault();
          onLongPress();
        }}
        onClick={(e) => {
          // preventDefault also stops SheetClose from closing the sheet.
          if (longPressed.current) {
            longPressed.current = false;
            e.preventDefault();
            return;
          }
          onChoose(row.id);
        }}
        className="flex w-full flex-col px-4 py-3 text-left select-none [-webkit-touch-callout:none]"
      >
        {/* Titled from the first turn; one that never got that far has none, and a blank row reads as nothing. */}
        <span className="w-full truncate text-body-large text-label">{row.title?.trim() || t("chat_history_untitled")}</span>
        <span className="text-body-small text-label2">{relativeTimeOf(row.updatedAtMillis, now, locale)}</span>
      </button>
    </SheetClose>
  );
}
