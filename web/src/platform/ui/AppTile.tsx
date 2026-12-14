import { Icon } from "./Icon";
import type { Accent } from "../AppEntry";
import type { AppIcon } from "../appIdentity";

// Literal class names so Tailwind emits each --color-accent-* (an unused theme variable is dropped).
export const appInk: Record<Accent, string> = {
  iris: "text-accent-iris", teal: "text-accent-teal", green: "text-accent-green", violet: "text-accent-violet",
  sky: "text-accent-sky", orange: "text-accent-orange", pink: "text-accent-pink", indigo: "text-accent-indigo",
};

/** A folded paper icon. The app's accent supplies both the ink and the paper tint. */
export function AppTile({ icon, accent, size }: { icon: AppIcon; accent: Accent; size: number }) {
  return (
    <span
      aria-hidden
      className={`flex shrink-0 items-center justify-center app-glyph rounded-[20%] ${appInk[accent]}`}
      style={{ width: size, height: size }}
    >
      {icon.kind === "glyph" ? (
        <Icon name={icon.name} size={Math.round(size * 0.56)} />
      ) : (
        <span style={{ fontSize: size * 0.5, lineHeight: 1 }}>{icon.text}</span>
      )}
    </span>
  );
}
