import type { IconName } from "@/generated/icons";
import { Icon } from "./Icon";

/**
 * A chip as spec §4 draws it (Components.kt CapsuleChip): a 32px gray capsule, tint-soft with tint
 * text when selected, the two colours easing, inside a 48px touch box. A toggle by default; with
 * `single` it reads as a radio, one category, aisle, currency or tag of several: put
 * `role="radiogroup"` on the row that holds them.
 */
export function CapsuleChip({ selected, onClick, label, icon, single }: {
  selected: boolean;
  onClick(): void;
  label: string;
  icon?: IconName;
  single?: boolean;
}) {
  return (
    <button
      type="button"
      role={single ? "radio" : undefined}
      aria-checked={single ? selected : undefined}
      aria-pressed={single ? undefined : selected}
      onClick={onClick}
      className="flex min-h-12 shrink-0 items-center"
    >
      <span
        className={`flex h-8 items-center gap-2 rounded-full pe-4 text-label-large whitespace-nowrap transition-colors duration-200 ${
          icon ? "ps-2" : "ps-4"
        } ${selected ? "bg-tint-soft text-tint" : "bg-gray-fill text-label"}`}
      >
        {icon && <Icon name={icon} size={18} className="shrink-0" />}
        {label}
      </span>
    </button>
  );
}
