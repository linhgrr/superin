"use client";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { StoreActionButton } from "./StoreActionButton";
import type { StoreAppOut } from "./storeApi";
import { storeAction } from "./storeLogic";

const ART = 78;

/**
 * The Store's Featured card (StoreFeatured.kt): on Iris in both themes, with white text, the eyebrow
 * "FEATURED", the app's name, its store description, its first prompt as a quoted chip, a white
 * capsule, and a 78px white squircle holding the glyph in Iris. Its tap opens the detail sheet, as a
 * row's does; the capsule installs.
 */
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
    <div className="relative mx-4 my-2 flex flex-col gap-3 overflow-hidden rounded-lg bg-accent-iris p-5 text-white">
      <div className="flex items-start gap-3">
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          {/* CSS uppercases it, so VoiceOver reads it in its own case, as SectionHeader does. */}
          <p className="text-label-medium font-semibold uppercase">{t("store_featured")}</p>
          <p className="text-headline-medium">{appNameOf(app.id, bundled, app.name, t)}</p>
          <p className="text-body-medium">{t(entry.descriptionKey)}</p>
        </div>
        <span
          aria-hidden
          className="grid shrink-0 place-items-center rounded-[22%] bg-white text-accent-iris"
          style={{ width: ART, height: ART }}
        >
          <Icon name={entry.icon} size={ART / 2} />
        </span>
      </div>
      {/* The chip takes every px the capsule leaves, ellipsizing only past that. */}
      <div className="flex items-center gap-2">
        {prompt && (
          <span className="min-w-0 truncate rounded-full bg-white/12 px-3 py-2 text-body-medium">
            {t("store_prompt_quoted", t(prompt.textKey))}
          </span>
        )}
        <span className="flex-1" />
        {action && <StoreActionButton action={action} busy={busy} onAction={onInstall} variant="featured" />}
      </div>
      {/* Over the card, under the capsule (z-10): the card's tap opens Details. */}
      <button
        type="button"
        aria-label={t("apps_action_details")}
        onClick={onOpenDetails}
        className="absolute inset-0 transition-colors duration-200 active:bg-white/12"
      />
    </div>
  );
}
