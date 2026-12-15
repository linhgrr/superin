"use client";
import { motion } from "motion/react";
import type { IconName } from "@/generated/icons";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import type { AppEntry } from "@/platform/AppEntry";
import { Wordmark } from "@/platform/ui/Brand";
import { reserveHeight } from "@/platform/ui/reserveHeight";
import { medium } from "@/platform/ui/motion";

export type TabRoute = "chat" | "store" | "apps" | "profile";

export const TABS: { route: TabRoute; labelKey: string; icon: IconName; iconSelected: IconName }[] = [
  { route: "chat", labelKey: "tab_chat", icon: "superin_ic_chat", iconSelected: "superin_ic_chat_filled" },
  { route: "store", labelKey: "tab_store", icon: "superin_ic_storefront", iconSelected: "superin_ic_storefront_filled" },
  { route: "apps", labelKey: "tab_apps", icon: "superin_ic_apps", iconSelected: "superin_ic_apps_filled" },
  { route: "profile", labelKey: "tab_profile", icon: "superin_ic_account_circle", iconSelected: "superin_ic_account_circle_filled" },
];

const measureTabs = reserveHeight("--tabs-space");

/** One navigation tree keeps the selected tab when the viewport changes. */
export function CapsuleTabBar({ selected, onSelect, shortcuts, current, onOpen }: {
  selected: TabRoute;
  onSelect(r: TabRoute): void;
  shortcuts: AppEntry[];
  current?: string;
  onOpen(id: string): void;
}) {
  const { t } = useT();
  return (
    <nav data-plugin={current}>
      <div className="sidebar-only mb-6 px-3"><Wordmark /></div>
      <div ref={measureTabs} className="tabs">
        {TABS.map((tab) => {
          const lit = tab.route === selected;
          return (
            <button
              key={tab.route}
              type="button"
              aria-current={lit && !current ? "page" : undefined}
              data-selected={lit}
              onClick={() => onSelect(tab.route)}
              className="tab"
            >
              {lit && <motion.span layoutId="tab-pill" transition={medium} className="absolute inset-0 rounded-[inherit] bg-tint-soft" />}
              <Icon name={lit ? tab.iconSelected : tab.icon} size={22} className="relative" />
              <span className="tab-label relative max-w-full text-label-small">{t(tab.labelKey)}</span>
            </button>
          );
        })}
      </div>
      {shortcuts.length > 0 && (
        <div className="sidebar-only shortcuts mt-6 border-t border-hairline pt-5">
          <h2 className="mb-1 px-3 text-label-medium text-label2">{t("apps_title")}</h2>
          {shortcuts.map((app) => (
            <button key={app.appId} type="button" className="shortcut" aria-current={app.appId === current ? "page" : undefined}
              onClick={() => onOpen(app.appId)}>
              <Icon name={app.icon} size={22} />
              <span className="truncate">{t(app.titleKey)}</span>
            </button>
          ))}
        </div>
      )}
    </nav>
  );
}
