/** The app's language override; "" follows the system (Android's empty LocaleListCompat). */
export type Language = "" | "en" | "vi";
const KEY = "superin.language";

export function loadLanguage(): Language {
  try {
    const v = localStorage.getItem(KEY);
    return v === "en" || v === "vi" ? v : "";
  } catch {
    return "";
  }
}

export function saveLanguage(l: Language): void {
  try {
    localStorage.setItem(KEY, l);
  } catch {}
}

/** What pickLocale reads: the chosen language, else the browser's own list. */
export const localesFor = (l: Language, system: readonly string[]): readonly string[] => (l ? [l] : system);
