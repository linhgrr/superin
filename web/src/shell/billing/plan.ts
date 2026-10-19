import type { Translator } from "@/platform/i18n";

// The plan's words (Plan.kt), read by Profile, Chat and the paywall alike.

type T = Translator["t"];

/** A stamp as a Date, or null when it does not parse: a screen drops only the line that needed it. */
function parse(stamp: string | null | undefined): Date | null {
  if (!stamp) return null;
  const at = new Date(stamp);
  return Number.isNaN(at.getTime()) ? null : at;
}

/**
 * "Active until <date, time>" for `premiumUntil`, or null when there is no date to show -- none sent,
 * or one that does not parse: the plan still renders, and a bad stamp must not crash the screen.
 * Medium date and short time in the app's locale and the device's zone. The time is what tells a
 * subscription ending later today from one with a day left.
 */
export function activeUntilText(premiumUntil: string | null | undefined, t: T, locale: string): string | null {
  const at = parse(premiumUntil);
  if (!at) return null;
  return t("billing_active_until", new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short" }).format(at));
}

/** `n` grouped the app locale's way: "2,000", and "2.000" in Vietnamese. */
export const countText = (n: number, locale: string): string => new Intl.NumberFormat(locale).format(n);

/** How full the allowance bar is. `used` can pass `limit` just after a downgrade: the bar stops at full. */
export const allowanceFraction = (used: number, limit: number): number =>
  Math.min(Math.max(used / Math.max(limit, 1), 0), 1);

/**
 * When the allowance resets, absolute, in the device's zone: the group is read at leisure, not against
 * a clock. Time and date apart, each in its slot of the string: vi's combined format opens with "lúc"
 * of its own, which read "Làm mới lúc lúc 7:00 …" (F-Q1). Null for a stamp that does not parse.
 */
export function resetLine(resetAt: string | null | undefined, t: T, locale: string): string | null {
  const at = parse(resetAt);
  if (!at) return null;
  const time = new Intl.DateTimeFormat(locale, { timeStyle: "short" }).format(at);
  const date = new Intl.DateTimeFormat(locale, { day: "numeric", month: "short" }).format(at);
  return t("profile_messages_reset", time, date);
}

/**
 * Play's own subscription center, opened on this app's subscription: where a subscriber cancels,
 * changes payment method or resubscribes. The URL shape is the one Play documents for "Manage
 * subscription" links.
 */
export const MANAGE_SUBSCRIPTION_URL =
  "https://play.google.com/store/account/subscriptions?sku=premium_monthly&package=com.superin.app";

/**
 * A legal page on the backend. Each page carries both languages under `#vi` and `#en`, and
 * `legal_lang` picks the section the app is showing. One helper for Profile's rows and the sign-in
 * consent line, so the two cannot drift.
 */
export const legalUrl = (page: "privacy" | "terms", t: T): string =>
  `${process.env.NEXT_PUBLIC_API_BASE_URL}/legal/${page}#${t("legal_lang")}`;
