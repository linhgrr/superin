import type { IconName } from "@/generated/icons";
import { Icon } from "./Icon";

/**
 * A chip as spec §4 draws it (Components.kt CapsuleChip): a 32px gray capsule, tint-soft with tint
 * text when selected, the two colours easing, inside a 48px touch box. A toggle by default; with
 * `single` it reads as a radio, one category, aisle, currency or tag of several: put
 * `role="radiogroup"` on the row that holds them. `emoji`, a user's own glyph, takes the icon's place.
 * `disabled`: no tap, and it eases to the dimmed look a disabled Save has, keeping its selection.
 */
export function CapsuleChip({ selected, onClick, label, icon, emoji, single, disabled }: {
  selected: boolean;
  onClick(): void;
  label: string;
  icon?: IconName;
  emoji?: string;
  single?: boolean;
  disabled?: boolean;
}) {
  const leading = emoji !== undefined || icon !== undefined;
  return (
    <button
      type="button"
      role={single ? "radio" : undefined}
      aria-checked={single ? selected : undefined}
      aria-pressed={single ? undefined : selected}
      onClick={onClick}
      disabled={disabled}
      className="flex min-h-12 shrink-0 items-center transition-opacity duration-200 disabled:opacity-38"
    >
      <span
        className={`flex min-h-8 items-center gap-2 rounded-xs pe-3 text-label-large whitespace-nowrap transition-colors duration-200 ${
          leading ? "ps-2" : "ps-4"
        } ${selected ? "bg-tint-soft text-tint" : "bg-gray-fill text-label"}`}
      >
        {/* Decorative, as the icon is: the label names the chip. */}
        {emoji !== undefined ? (
          <span aria-hidden className="w-[18px] shrink-0 text-center leading-none">{emoji}</span>
        ) : (
          icon && <Icon name={icon} size={18} className="shrink-0" />
        )}
        {label}
      </span>
    </button>
  );
}
