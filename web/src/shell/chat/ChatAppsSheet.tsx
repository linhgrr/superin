"use client";
import { useRef } from "react";
import { flushSync } from "react-dom";
import type { AppEntry, Bundled } from "@/platform/AppEntry";
import { appIconOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { AppTile } from "@/platform/ui/AppTile";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { Sheet, SheetClose } from "@/platform/ui/Sheet";
import type { StoreAppOut } from "../store/storeApi";

/**
 * The composer's "+" sheet (ChatAppsSheet.kt): each installed app with its first two prompts as
 * chips, then a way to the Store. `onPrompt` gets the resolved text. While a turn is `streaming`, the
 * chips that would send wait it out; the ones that only fill the draft stay live.
 *
 * Every choice slides the sheet shut first. Sending and browsing act once it has gone. A fill chip acts
 * inside the tap instead: iOS raises the keyboard only for a focus() the gesture itself makes, so the
 * sheet lets go of the focus at once and keeps it from returning to the "+" as it unmounts.
 */
export function ChatAppsSheet({ open, installed, bundled, apps, streaming, onPrompt, onBrowseStore, onClose }: {
  open: boolean;
  installed: readonly AppEntry[];
  bundled: Bundled;
  apps: readonly StoreAppOut[];
  streaming: boolean;
  onPrompt(text: string, sendNow: boolean): void;
  onBrowseStore(): void;
  onClose(): void;
}) {
  const { t } = useT();
  const close = useRef<HTMLButtonElement>(null);
  // The choice taking the sheet away, run once it has slid out. Set means leaving: the sheet stays
  // tappable while it slides, and a second tap must not send a prompt or navigate twice.
  const leaving = useRef<(() => void) | null>(null);
  // A fill chip moved the focus to the composer; the close must not hand it back to the opener.
  const keepFocus = useRef(false);
  const slideAway = (effect: () => void) => {
    if (leaving.current) return;
    leaving.current = effect;
    close.current?.click();
  };
  const fillNow = (text: string) => {
    if (leaving.current) return;
    leaving.current = () => {};
    keepFocus.current = true;
    // Closed synchronously, so the dialog's focus trap is off before the composer takes the focus.
    flushSync(() => close.current?.click());
    onPrompt(text, false);
  };
  return (
    <Sheet
      open={open}
      onOpenChange={(o) => !o && onClose()}
      onClosed={() => {
        const effect = leaving.current;
        leaving.current = null;
        effect?.();
      }}
      onCloseAutoFocus={(e) => {
        if (keepFocus.current) e.preventDefault();
        keepFocus.current = false;
      }}
      title={t("chat_apps_sheet_title")}
      bare
    >
      <SheetClose ref={close} hidden />
      {installed.length === 0 ? (
        <IllustratedState
          pose="present"
          title={t("chat_apps_empty_title")}
          body={t("chat_apps_empty_body")}
          action={{ label: t("chat_browse_store"), onClick: () => slideAway(onBrowseStore) }}
        />
      ) : (
        <div className="flex flex-col gap-4 pb-4">
          <h2 aria-hidden className="px-4 text-title-medium text-label">{t("chat_apps_sheet_title")}</h2>
          <InsetGroup>
            {installed.map((entry, i) => (
              <div key={entry.appId} className="relative flex flex-col gap-2 p-4">
                {i > 0 && <div aria-hidden className="absolute end-0 start-4 top-0 h-px bg-hairline" />}
                <div className="flex items-center gap-3">
                  <AppTile
                    icon={appIconOf(entry.appId, bundled, apps.find((a) => a.id === entry.appId)?.icon)}
                    accent={entry.accent}
                    size={40}
                  />
                  <span className="text-title-small text-label">{t(entry.titleKey)}</span>
                </div>
                <div className="flex flex-wrap gap-x-2 gap-y-1">
                  {entry.prompts.slice(0, 2).map((prompt) => {
                    const text = t(prompt.textKey);
                    return (
                      <button
                        key={prompt.textKey}
                        type="button"
                        disabled={streaming && prompt.sendNow}
                        onClick={() => (prompt.sendNow ? slideAway(() => onPrompt(text, true)) : fillNow(text))}
                        className="min-h-10 rounded-full bg-tint-soft px-4 py-2 text-start text-label-large text-tint transition-opacity duration-200 active:opacity-60 disabled:opacity-40"
                      >
                        {text}
                      </button>
                    );
                  })}
                </div>
              </div>
            ))}
          </InsetGroup>
          <InsetGroup>
            <button
              type="button"
              onClick={() => slideAway(onBrowseStore)}
              className="flex min-h-12 w-full items-center gap-3 px-4 py-3 text-start text-title-small text-tint transition-colors duration-200 active:bg-hairline"
            >
              <Icon name="superin_ic_storefront" />
              {t("chat_browse_store")}
            </button>
          </InsetGroup>
        </div>
      )}
    </Sheet>
  );
}
