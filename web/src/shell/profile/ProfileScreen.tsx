"use client";
import { useState } from "react";
import { useT } from "@/platform/i18n";
import type { Appearance } from "@/platform/theme";
import { Icon } from "@/platform/ui/Icon";
import { loadIdentity } from "../auth/identity";

const OPTIONS: { value: Appearance; labelKey: string }[] = [
  { value: "system", labelKey: "settings_appearance_system" },
  { value: "light", labelKey: "settings_appearance_light" },
  { value: "dark", labelKey: "settings_appearance_dark" },
];

/** Identity, appearance and Sign out; the plan and settings rows arrive with their own features. */
export function ProfileScreen({
  appearance,
  onAppearance,
  onSignOut,
}: {
  appearance: Appearance;
  onAppearance: (a: Appearance) => void;
  onSignOut: () => void;
}) {
  const { t } = useT();
  const [identity] = useState(loadIdentity);
  return (
    <div className="flex flex-col gap-6 px-4 pt-[max(16px,env(safe-area-inset-top))]">
      <header>
        <h1 className="text-display-small text-label">{identity?.displayName ?? t("profile_signed_in")}</h1>
        {identity?.email && <p className="mt-1 text-body-medium text-label2">{identity.email}</p>}
      </header>
      <section className="flex flex-col gap-2">
        <h2 id="appearance" className="px-4 text-label-medium text-label2">
          {t("settings_appearance")}
        </h2>
        <div role="radiogroup" aria-labelledby="appearance" className="flex rounded-md bg-gray-fill p-1">
          {OPTIONS.map((o) => (
            <button
              key={o.value}
              type="button"
              role="radio"
              aria-checked={appearance === o.value}
              onClick={() => onAppearance(o.value)}
              className={`flex-1 rounded-xs py-2 text-label-large transition-colors duration-200 ${appearance === o.value ? "bg-segment-thumb text-label" : "text-label2"}`}
            >
              {t(o.labelKey)}
            </button>
          ))}
        </div>
      </section>
      <button
        type="button"
        onClick={onSignOut}
        className="flex items-center gap-3 rounded-md bg-card p-4 text-left text-body-large text-red"
      >
        <Icon name="superin_ic_logout" />
        {t("settings_sign_out")}
      </button>
    </div>
  );
}
