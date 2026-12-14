"use client";
import { useState } from "react";
import { preload } from "react-dom";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { Welcome } from "./Welcome";

const PAGES = [
  { pose: "wave", title: "web_meet_title", body: "web_meet_body" },
  { pose: "bell", title: "web_say_title", body: "web_say_body" },
  { pose: "unpack", title: "web_apps_title", body: "web_apps_body" },
] as const;

export function IntroScreen({ onFinish }: { onFinish: () => void }) {
  const { t } = useT();
  const [page, setPage] = useState(0);
  const { pose, title, body } = PAGES[page];
  const last = page === PAGES.length - 1;
  // Fetch the next scene ahead of a swipe, even on the first uncached visit.
  preload(`/owl/${PAGES[page + 1]?.pose ?? "key"}.webp`, { as: "image", fetchPriority: "low" });
  return (
    <Welcome
      pose={pose}
      step={page}
      onSwipe={(direction) => setPage((current) => Math.min(PAGES.length - 1, Math.max(0, current + direction)))}
      skip={<button type="button" onClick={onFinish} className="min-h-11 px-3 text-label-large text-label2 hover:text-tint">{t("intro_skip")}</button>}
    >
      <div aria-live="polite" aria-atomic>
        <div key={page} className="intro-copy">
          <h1>{t(title)}</h1>
          <p>{t(body)}</p>
        </div>
      </div>
      <div className="intro-controls">
        <button type="button" onClick={() => last ? onFinish() : setPage(page + 1)} className="primary-action">
          {t("intro_next")}
          <Icon name="superin_ic_chevron_right" size={20} />
        </button>
        <div className="flex">
          {PAGES.map((_, i) => (
            <button
              key={i}
              type="button"
              className="grid size-11 place-items-center rounded-md"
              aria-current={page === i ? "step" : undefined}
              aria-label={t("intro_page", i + 1, PAGES.length)}
              onClick={() => setPage(i)}
            >
              <span className={`h-1 w-8 rounded-xs transition-colors ${i === page ? "bg-tint" : "bg-gray-fill"}`} />
            </button>
          ))}
        </div>
      </div>
    </Welcome>
  );
}
