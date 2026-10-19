"use client";
import { motion } from "motion/react";
import type { IconName } from "@/generated/icons";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { fast, medium } from "@/platform/ui/motion";

export type TabRoute = "chat" | "store" | "apps" | "profile";

export const TABS: { route: TabRoute; labelKey: string; icon: IconName; iconSelected: IconName }[] = [
  { route: "chat", labelKey: "tab_chat", icon: "superin_ic_chat", iconSelected: "superin_ic_chat_filled" },
  { route: "store", labelKey: "tab_store", icon: "superin_ic_storefront", iconSelected: "superin_ic_storefront_filled" },
  { route: "apps", labelKey: "tab_apps", icon: "superin_ic_apps", iconSelected: "superin_ic_apps_filled" },
  { route: "profile", labelKey: "tab_profile", icon: "superin_ic_account_circle", iconSelected: "superin_ic_account_circle_filled" },
];

/** The floating frosted capsule (CapsuleTabBar.kt): the lit tab's pill slides between tabs. */
export function CapsuleTabBar({ selected, onSelect }: { selected: TabRoute; onSelect: (r: TabRoute) => void }) {
  const { t } = useT();
  return (
    <div
      role="tablist"
      className="relative mx-auto flex h-[62px] w-full max-w-[420px] rounded-full border border-hairline bg-frosted p-1 backdrop-blur-xl"
    >
      {TABS.map((tab) => {
        const lit = tab.route === selected;
        return (
          <button
            key={tab.route}
            type="button"
            role="tab"
            aria-selected={lit}
            onClick={() => onSelect(tab.route)}
            className={`relative flex flex-1 flex-col items-center justify-center rounded-full transition-colors duration-200 ${lit ? "text-tint" : "text-label"}`}
          >
            {lit && (
              <motion.span layoutId="tab-pill" transition={medium} className="absolute inset-0 rounded-full bg-tint-soft" />
            )}
            <motion.span
              key={lit ? "on" : "off"}
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              transition={fast}
              className="relative grid size-6 place-items-center"
            >
              <Icon name={lit ? tab.iconSelected : tab.icon} />
            </motion.span>
            <span className="relative max-w-full truncate text-label-small">{t(tab.labelKey)}</span>
          </button>
        );
      })}
    </div>
  );
}
