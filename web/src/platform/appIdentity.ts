import type { IconName } from "@/generated/icons";
import type { Accent, Bundled } from "./AppEntry";

/** What an app's tile draws: a glyph this build ships, or the catalogue's emoji (AppIdentity.kt). */
export type AppIcon = { kind: "glyph"; name: IconName } | { kind: "emoji"; text: string };

/** Bundled plugin's own glyph, else the catalogue emoji (blank counts as absent), else the generic mini-app glyph. */
export function appIconOf(appId: string, bundled: Bundled, emoji?: string | null): AppIcon {
  const own = bundled[appId]?.icon;
  if (own) return { kind: "glyph", name: own };
  if (emoji?.trim()) return { kind: "emoji", text: emoji };
  return { kind: "glyph", name: "superin_ic_extension" };
}

/** The plugin's accent, else iris for a catalogue app this build does not bundle. */
export function accentOf(appId: string, bundled: Bundled): Accent {
  return bundled[appId]?.accent ?? "iris";
}

/** A bundled app's own title (follows the app language), else the catalogue's name. */
export function appNameOf(appId: string, bundled: Bundled, fallback: string, t: (key: string) => string): string {
  const entry = bundled[appId];
  return entry ? t(entry.titleKey) : fallback;
}
