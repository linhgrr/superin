"use client";
import { createContext, createElement, useContext, type ReactNode } from "react";
import en from "@/generated/strings/en.json";
import vi from "@/generated/strings/vi.json";

export type Locale = "en" | "vi";
type Table = { strings: Record<string, string>; plurals: Record<string, Record<string, string>> };
const TABLES: Record<Locale, Table> = { en, vi } as Record<Locale, Table>;

/** Android's `%1$s` / `%2$d` / `%s` / `%d` / `%%`, as getString() formats them. */
export function format(template: string, args: readonly (string | number)[]): string {
  let next = 0;
  return template.replace(/%(?:(\d+)\$)?([sdf%])/g, (whole, pos: string | undefined, kind: string) => {
    if (kind === "%") return "%";
    const i = pos ? Number(pos) - 1 : next++;
    return i < args.length ? String(args[i]) : whole;
  });
}

/** values/ is English and values-vi/ Vietnamese (AGENTS.md); anything else reads English. */
export function pickLocale(langs: readonly string[]): Locale {
  return langs[0]?.toLowerCase().startsWith("vi") ? "vi" : "en";
}

export type Translator = {
  locale: Locale;
  t(key: string, ...args: (string | number)[]): string;
  plural(key: string, count: number, ...args: (string | number)[]): string;
};

export function makeTranslator(locale: Locale): Translator {
  const own = TABLES[locale];
  const rules = new Intl.PluralRules(locale);
  const lookup = (key: string) => own.strings[key] ?? TABLES.en.strings[key];
  return {
    locale,
    t: (key, ...args) => {
      const template = lookup(key);
      return template === undefined ? key : format(template, args);
    },
    plural: (key, count, ...args) => {
      const forms = own.plurals[key] ?? TABLES.en.plurals[key];
      if (!forms) return key;
      const template = forms[rules.select(count)] ?? forms.other;
      return format(template, args);
    },
  };
}

const I18nContext = createContext<Translator>(makeTranslator("en"));

export function I18nProvider({ value, children }: { value: Translator; children: ReactNode }) {
  return createElement(I18nContext.Provider, { value }, children);
}

export const useT = (): Translator => useContext(I18nContext);
