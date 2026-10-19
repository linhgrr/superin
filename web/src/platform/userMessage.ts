import type { Translator } from "./i18n";

/** A string resource and its arguments: what a ViewModel hands a screen (UserMessage.kt). */
export type UserMessage = { key: string; args?: readonly (string | number)[] };

export const resolve = (t: Translator, m: UserMessage): string => t.t(m.key, ...(m.args ?? []));
