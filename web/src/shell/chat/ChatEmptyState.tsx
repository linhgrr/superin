"use client";
import { useState } from "react";
import { useT } from "@/platform/i18n";
import { Mascot } from "@/platform/ui/Mascot";
import { partOfDay } from "./presentation";

/**
 * The empty conversation (ChatEmptyState.kt): mascot and a greeting by part of day. The suggestion
 * cards and the installable apps need the catalogue (plan 2), so the mascot keeps its listening pose.
 */
export function ChatEmptyState({ givenName }: { givenName: string | null }) {
  const { t } = useT();
  // Read once per visit, as Android's remember: the greeting never flips under the reader.
  const [part] = useState(() => partOfDay(new Date().getHours()));
  const greeting = givenName?.trim() ? t(`chat_greeting_${part}`, givenName) : t(`chat_greeting_${part}_plain`);
  return (
    <div className="flex flex-1 flex-col items-center justify-center px-4 py-4 text-center">
      <Mascot pose="listen" size={120} />
      <h2 className="mt-4 text-headline-medium text-label">{greeting}</h2>
      <p className="mt-1 text-body-large text-label2">{t("chat_empty_prompt")}</p>
    </div>
  );
}
