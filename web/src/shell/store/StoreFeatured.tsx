"use client";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { Mascot } from "@/platform/ui/Mascot";
import { StoreActionButton } from "./StoreActionButton";
import type { StoreAppOut } from "./storeApi";
import { storeAction } from "./storeLogic";

/** The owl presents a single ability. Keep its prompt readable at phone widths. */
export function StoreFeatured({
  app,
  entry,
  bundled,
  busy,
  onOpenDetails,
  onInstall,
}: {
  app: StoreAppOut;
  entry: AppEntry;
  bundled: Bundled;
  busy: boolean;
  onOpenDetails: () => void;
  onInstall: () => void;
}) {
  const { t } = useT();
  const prompt = entry.prompts[0];
  // Bundled by construction (featuredApp), so the rule never returns null here.
  const action = storeAction(app, true);
  return (
    <div className="relative mx-4 mt-3 flex flex-col gap-4 overflow-hidden rounded-lg paper-card bg-card p-4 text-label sm:p-6">
      <div className="grid grid-cols-[1fr_auto] items-center gap-x-3 gap-y-2 sm:gap-x-6">
        <div className="flex min-w-0 flex-col gap-1 sm:self-end">
          <p className="text-label-medium tracking-normal text-label2">{t("store_featured")}</p>
          <h2 className="text-headline-large font-semibold">{appNameOf(app.id, bundled, app.name, t)}</h2>
        </div>
        <span className="pointer-events-none flex w-20 sm:row-span-2 sm:w-32"><Mascot pose={busy ? "think" : "shop"} size={128} /></span>
        <p className="col-span-full max-w-prose text-body-medium tracking-normal text-pretty text-label2 sm:col-span-1 sm:self-start">{t(entry.descriptionKey)}</p>
      </div>
      <div className="flex items-center justify-between gap-3">
        {prompt && (
          <span className="min-w-0 border-s-2 border-tint ps-3 text-body-medium tracking-normal text-pretty">
            {t("store_prompt_quoted", t(prompt.textKey))}
          </span>
        )}
        {action && <StoreActionButton action={action} busy={busy} onAction={onInstall} variant="featured" />}
      </div>
      {/* Over the card, under the capsule (z-10): the card's tap opens Details. */}
      <button
        type="button"
        aria-label={t("apps_action_details")}
        onClick={onOpenDetails}
        className="absolute inset-0 transition-colors duration-200 hover:bg-hairline active:bg-hairline"
      />
    </div>
  );
}
