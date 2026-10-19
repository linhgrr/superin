import { Icon } from "./Icon";
import type { Accent } from "../AppEntry";
import type { AppIcon } from "../appIdentity";

// Literal class names so Tailwind emits each --color-accent-* (an unused theme variable is dropped).
const FILL: Record<Accent, string> = {
  iris: "bg-accent-iris", teal: "bg-accent-teal", green: "bg-accent-green", violet: "bg-accent-violet",
  sky: "bg-accent-sky", orange: "bg-accent-orange", pink: "bg-accent-pink", indigo: "bg-accent-indigo",
};

/** An app's squircle: its accent fill with a white glyph (60% of the tile) or an emoji (50%). Decorative. */
export function AppTile({ icon, accent, size }: { icon: AppIcon; accent: Accent; size: number }) {
  return (
    <span
      aria-hidden
      className={`flex shrink-0 items-center justify-center rounded-[22%] text-white ${FILL[accent]}`}
      style={{ width: size, height: size }}
    >
      {icon.kind === "glyph" ? (
        <Icon name={icon.name} size={size * 0.6} />
      ) : (
        <span style={{ fontSize: size * 0.5, lineHeight: 1 }}>{icon.text}</span>
      )}
    </span>
  );
}
