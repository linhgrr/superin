"use client";
import { useId } from "react";
import type { Bundled } from "@/platform/AppEntry";
import { accentOf, appIconOf, appNameOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { PremiumPill } from "@/platform/ui/StatusPill";
import { PoppingAppTile } from "./InstallMoment";
import { StoreActionButton } from "./StoreActionButton";
import type { StoreAppOut } from "./storeApi";
import { storeAction, type StoreAction } from "./storeLogic";

const TILE = 52;
/** Where a row's text starts (16 padding + tile + 12 gap), so the separator above it starts there too. */
const TEXT_INDENT = 16 + TILE + 12;

/**
 * One app in an inset group: the Store's "All apps" and My apps' "Suggested" (StoreAppRow.kt). A 52px
 * squircle, the name with a Premium badge, the description (two lines at most), and a gray capsule.
 *
 * A bundled app's row opens its detail sheet. One this build does not bundle is inert, says to
 * update, and has no button: installing would grant an entitlement for code the user does not have.
 * It is dropped rather than disabled, because a disabled Install reads as "try later".
 */
export function StoreAppRow({
  app,
  bundled,
  separator,
  busy,
  popKey = null,
  onPopped = () => {},
  onOpenDetails,
  onAction,
}: {
  app: StoreAppOut;
  bundled: Bundled;
  separator: boolean;
  busy: boolean;
  /** The app just installed, when it is this row's: its tile pops. */
  popKey?: string | null;
  onPopped?: () => void;
  onOpenDetails: () => void;
  onAction: (action: StoreAction) => void;
}) {
  const { t } = useT();
  const entry = Object.hasOwn(bundled, app.id) ? bundled[app.id] : undefined;
  const action = storeAction(app, entry !== undefined);
  const nameId = useId();
  return (
    <div className="relative flex items-center gap-3 px-4 py-3">
      {separator && <div aria-hidden className="pointer-events-none absolute end-0 top-0 h-px bg-hairline" style={{ insetInlineStart: TEXT_INDENT }} />}
      <PoppingAppTile
        icon={appIconOf(app.id, bundled, app.icon)}
        accent={accentOf(app.id, bundled)}
        size={TILE}
        popKey={popKey}
        onPopped={onPopped}
      />
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        {/* Wrapping, not sharing: the name keeps the whole line and the badge drops under it when the
            two do not fit. The ellipsis only guards a name wider than the row. */}
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <span id={nameId} className="max-w-full truncate text-title-medium text-label">{appNameOf(app.id, bundled, app.name, t)}</span>
          {app.premium && <PremiumPill />}
        </div>
        <p className="line-clamp-2 text-body-small text-label2">{t(entry?.descriptionKey ?? "store_needs_update")}</p>
      </div>
      {/* Over the text, under the capsule: the row's tap opens Details, the capsule's does its own thing. */}
      {entry && (
        <button
          type="button"
          aria-label={t("apps_action_details")}
          // Which app's Details: VoiceOver would otherwise hear one identical button per row.
          aria-describedby={nameId}
          onClick={onOpenDetails}
          className="absolute inset-0 transition-colors duration-200 active:bg-hairline"
        />
      )}
      {action && <StoreActionButton action={action} busy={busy} onAction={onAction} variant="gray" />}
    </div>
  );
}
