"use client";
import { createContext, createElement, useContext, type ReactNode } from "react";
import { makeTranslator, type Translator } from "./strings";

export { format, makeTranslator, pickLocale, type Locale, type Translator } from "./strings";

const I18nContext = createContext<Translator>(makeTranslator("en"));

export function I18nProvider({ value, children }: { value: Translator; children: ReactNode }) {
  return createElement(I18nContext.Provider, { value }, children);
}

export const useT = (): Translator => useContext(I18nContext);
