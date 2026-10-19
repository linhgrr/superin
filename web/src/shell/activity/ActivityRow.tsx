import type { Bundled } from "@/platform/AppEntry";
import { accentOf, appIconOf } from "@/platform/appIdentity";
import { useT } from "@/platform/i18n";
import { AppTile } from "@/platform/ui/AppTile";
import { InsetRow } from "@/platform/ui/InsetGroup";
import { doneStepText } from "../chat/presentation";
import type { StoreAppOut } from "../store/storeApi";
import type { ActivityOut } from "./activityApi";

const TILE = 40;
/** Where a row's text starts (16 padding + tile + 8 gap), so the separator above it starts there too. */
const TEXT_INDENT = 16 + TILE + 8;

/**
 * One thing the agent did (ActivityRow.kt): what it did, the card's title when it left one, and the
 * local time of day; the whole row opens it. `time` arrives formatted, so the row is a pure function of its props.
 */
export function ActivityRow({ row, bundled, apps, time, separator, onClick }: {
  row: ActivityOut;
  bundled: Bundled;
  apps: readonly StoreAppOut[];
  time: string;
  separator: boolean;
  onClick: () => void;
}) {
  const { t } = useT();
  const emoji = apps.find((a) => a.id === row.app_id)?.icon;
  return (
    <InsetRow
      leading={<AppTile icon={appIconOf(row.app_id, bundled, emoji)} accent={accentOf(row.app_id, bundled)} size={TILE} />}
      title={<span className="block truncate">{doneStepText(row.tool, bundled, apps, t)}</span>}
      subtitle={row.card?.title ? <span className="block truncate">{row.card.title}</span> : undefined}
      trailing={<span className="shrink-0 text-label-medium text-label2">{time}</span>}
      separator={separator}
      indent={TEXT_INDENT}
      onClick={onClick}
    />
  );
}
