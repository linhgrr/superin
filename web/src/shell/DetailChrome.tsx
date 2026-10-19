"use client";
import { useRef, type ReactNode } from "react";
import { useT } from "@/platform/i18n";
import { Icon } from "@/platform/ui/Icon";
import { AgentAvatar } from "@/platform/ui/Mascot";

const CIRCLE =
  "pointer-events-auto grid size-11 place-items-center rounded-full border border-hairline bg-frosted text-label backdrop-blur-xl";

/**
 * A pushed detail's frame (PluginDestinations.kt DetailChrome): "‹" (a paywall's "✕") top left and, on
 * a plugin, the Ask Superin avatar top right, floating over content that scrolls under them. Plugin
 * routes, Activity and the paywall all go through it, so the three cannot drift.
 *
 * @param onBack at most once per visit: a second tap during the exit fade would pop the tab below too.
 * @param onAskSuperin unset on a detail that is not an app (Activity, the paywall): no avatar circle.
 * @param closeIcon the paywall's way out: a Close circle where Back sits.
 */
export function DetailChrome({
  onBack,
  onAskSuperin,
  closeIcon,
  children,
}: {
  onBack: () => void;
  onAskSuperin?: () => void;
  closeIcon?: boolean;
  children: ReactNode;
}) {
  const { t } = useT();
  const leaving = useRef(false);
  const back = () => {
    if (leaving.current) return;
    leaving.current = true;
    onBack();
  };
  return (
    <div className="relative h-full">
      {/* First in DOM order, so VoiceOver reads the circles before the content they float over.
          10px under the safe area: with the 44px circle and an 8px gap, the content's 62px. */}
      <div className="pointer-events-none absolute inset-x-0 top-[calc(env(safe-area-inset-top)+10px)] z-10 flex justify-between px-4">
        <button
          type="button"
          aria-label={t(closeIcon ? "billing_cd_close" : "superin_cd_back")}
          onClick={back}
          className={CIRCLE}
        >
          <Icon name={closeIcon ? "superin_ic_close" : "superin_ic_chevron_left"} />
        </button>
        {onAskSuperin && (
          <button type="button" aria-label={t("cd_ask_superin")} onClick={onAskSuperin} className={CIRCLE}>
            {/* The circle carries the name; the avatar saying it too would be read twice. */}
            <AgentAvatar thinking={false} size={32} label={null} />
          </button>
        )}
      </div>
      <div className="flex h-full flex-col overflow-y-auto pt-[calc(env(safe-area-inset-top)+62px)] pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]">
        {children}
      </div>
    </div>
  );
}
