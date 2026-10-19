"use client";
import { useState } from "react";
import { useT } from "@/platform/i18n";
import { Sheet } from "@/platform/ui/Sheet";
import type { ReportReason } from "./chatApi";

/** The server's `ReportRequest.note` max_length; longer input is cut here rather than rejected there. */
const NOTE_MAX_CHARS = 500;

/** Every `ReportRequest.reason`, in the enum's order; a new server value fails the typecheck here. */
const REASON_LABEL: Record<ReportReason, string> = {
  offensive: "chat_report_reason_offensive",
  misleading: "chat_report_reason_misleading",
  other: "chat_report_reason_other",
};

/** Reports one assistant reply (ChatReportSheet.kt, Play's AI-content policy): a reason, an optional note, Send. */
export function ChatReportSheet({ open, onClose, onSubmit }: {
  open: boolean;
  onClose(): void;
  onSubmit(reason: ReportReason, note: string): void;
}) {
  const { t } = useT();
  return (
    <Sheet open={open} onOpenChange={(o) => !o && onClose()} title={t("chat_report_title")}>
      {/* Content unmounts once closed, so each report starts blank. */}
      <ReportForm onSubmit={onSubmit} />
    </Sheet>
  );
}

function ReportForm({ onSubmit }: { onSubmit(reason: ReportReason, note: string): void }) {
  const { t } = useT();
  const [reason, setReason] = useState<ReportReason | null>(null);
  const [note, setNote] = useState("");
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        if (reason !== null) onSubmit(reason, note);
      }}
      className="flex flex-col gap-4 pb-4"
    >
      <div role="radiogroup" aria-label={t("chat_report_title")} className="flex flex-col">
        {(Object.keys(REASON_LABEL) as ReportReason[]).map((r) => (
          <label key={r} className="flex min-h-12 items-center gap-3 text-body-large text-label">
            <input
              type="radio"
              name="reason"
              value={r}
              checked={reason === r}
              onChange={() => setReason(r)}
              className="size-5 shrink-0 accent-tint"
            />
            {t(REASON_LABEL[r])}
          </label>
        ))}
      </div>
      <textarea
        value={note}
        onChange={(e) => setNote(e.target.value.slice(0, NOTE_MAX_CHARS))}
        maxLength={NOTE_MAX_CHARS}
        rows={3}
        placeholder={t("chat_report_note")}
        aria-label={t("chat_report_note")}
        className="resize-none rounded-md border border-outline bg-card px-4 py-3 text-body-large text-label outline-none transition-colors duration-200 placeholder:text-label2 focus:border-tint"
      />
      <button
        type="submit"
        disabled={reason === null}
        className="rounded-full bg-tint px-6 py-3 text-label-large text-grouped transition-opacity duration-200 disabled:opacity-40"
      >
        {t("chat_report_send")}
      </button>
    </form>
  );
}
