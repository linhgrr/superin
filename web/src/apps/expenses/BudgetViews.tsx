"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion, useReducedMotion } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { RaisedCard } from "@/platform/ui/InsetGroup";
import { fast, itemMotion, medium } from "@/platform/ui/motion";
import { CategoryGlyph } from "./CategoriesSheet";
import type { BudgetRow, CategoryOut, CurrencyBudget } from "./expensesApi";
import {
  barTone, formatMoney, fractionOf, lookOf, overBy, ringFigureOf, type BarTone, type CategoryLook,
} from "./expensesLogic";

/** The hero ring's size and stroke (BudgetViews.kt RingSize, RingStroke; mockup month-layout.html A). */
const RING_SIZE = 112;
const RING_STROKE = 10;
const RING_RADIUS = (RING_SIZE - RING_STROKE) / 2;
const RING_LENGTH = 2 * Math.PI * RING_RADIUS;

/** The amount inside the ring: titleLarge's 20px, shrinking to 12px (RingAmountMinSize) for a long VND figure. */
const RING_AMOUNT_MAX = 20;
const RING_AMOUNT_MIN = 12;
/** Room for the amount: the ring's inside less a 4px gap each side. */
const RING_AMOUNT_ROOM = RING_SIZE - 2 * (RING_STROKE + 4);
/** Inter's figures run about 0.6em wide. */
const FIGURE_EM = 0.6;

/** A tone's colour (BudgetViews.kt BarTone.color): primary, amber, error. */
const TONE_FILL: Record<BarTone, string> = { normal: "bg-tint", warning: "bg-amber", over: "bg-red" };
const TONE_STROKE: Record<BarTone, string> = { normal: "stroke-tint", warning: "stroke-amber", over: "stroke-red" };

/**
 * A thin pill bar filled to `fraction` in `tone`'s colour (BudgetViews.kt ProgressBar): the month's category bars, the
 * budget bars and the cards' bars. Width and colour both ease to a new value, never jump.
 */
export function ProgressBar({ fraction, tone }: { fraction: number; tone: BarTone }) {
  return (
    <div aria-hidden className="h-1 rounded-full bg-gray-fill">
      {/* The width as a transform, so reduced motion snaps it; the colour eases as a CSS transition. */}
      <motion.div
        initial={false}
        animate={{ scaleX: fraction }}
        style={{ originX: 0 }}
        transition={medium}
        className={`h-full w-full rounded-full transition-colors duration-200 ${TONE_FILL[tone]}`}
      />
    </div>
  );
}

/**
 * One category's line (BudgetViews.kt CategoryBarRow): glyph, name, `trailing` figure, and a ProgressBar under them.
 * One stop for assistive tech, "Food $326.50", as Habits' StatTile: the drawn pair is hidden from it.
 */
export function CategoryBarRow({ look, trailing, fraction, tone }: { look: CategoryLook; trailing: string; fraction: number; tone: BarTone }) {
  return (
    <div className="flex flex-col gap-1">
      <span className="sr-only">{`${look.label} ${trailing}`}</span>
      <div aria-hidden className="flex flex-wrap items-center gap-2">
        <span className="grid shrink-0 place-items-center text-tint">
          <CategoryGlyph look={look} />
        </span>
        <span className="min-w-0 flex-[1_1_5em] truncate text-body-medium text-label">{look.label}</span>
        <span className="ms-auto max-w-full text-end text-label-large text-label">{trailing}</span>
      </div>
      <ProgressBar fraction={fraction} tone={tone} />
    </div>
  );
}

/**
 * A ring of `fraction` in `tone`'s colour over a grey track, starting at twelve o'clock, with `children` centred inside
 * (BudgetViews.kt BudgetRing). The ring speaks `label` in place of what it draws, so the amount inside is not read twice.
 */
export function BudgetRing({ fraction, tone, label, children }: { fraction: number; tone: BarTone; label: string; children: ReactNode }) {
  // MotionConfig's reducedMotion spares only transforms; a drawn sweep must stop too.
  const still = useReducedMotion() ?? false;
  const centre = RING_SIZE / 2;
  return (
    <div role="img" aria-label={label} className="relative grid size-28 shrink-0 place-items-center">
      <svg aria-hidden viewBox={`0 0 ${RING_SIZE} ${RING_SIZE}`} className="absolute inset-0 size-full -rotate-90">
        <circle cx={centre} cy={centre} r={RING_RADIUS} strokeWidth={RING_STROKE} className="fill-none stroke-gray-fill" />
        {/* Nothing drawn at 0, as Kotlin skips the arc: a round cap would leave a dot. */}
        <motion.circle
          cx={centre}
          cy={centre}
          r={RING_RADIUS}
          strokeWidth={RING_STROKE}
          strokeLinecap="round"
          strokeDasharray={RING_LENGTH}
          initial={false}
          animate={{ strokeDashoffset: RING_LENGTH * (1 - fraction), opacity: fraction > 0 ? 1 : 0 }}
          transition={still ? { duration: 0 } : { strokeDashoffset: medium, opacity: fast }}
          className={`fill-none transition-[stroke] duration-200 ${TONE_STROKE[tone]}`}
        />
      </svg>
      <div aria-hidden className="relative grid">{children}</div>
    </div>
  );
}

/**
 * The month against an active budget (BudgetViews.kt BudgetHero, spec §3.1): the ring with what is left (or how far
 * over), "spent / limit", and, in the current month only, the per-day line and the pace pill. The whole card opens the
 * budget editor.
 */
export function BudgetHero({ budget, isCurrentMonth, categories, onOpen }: {
  budget: CurrencyBudget;
  isCurrentMonth: boolean;
  categories: readonly CategoryOut[];
  onOpen(): void;
}) {
  const { t, locale } = useT();
  const figure = ringFigureOf(budget.remaining);
  const amount = formatMoney(figure.amount, budget.currency, locale);
  const limit = formatMoney(budget.total_limit, budget.currency, locale);
  const description = t(figure.over ? "expenses_budget_ring_over" : "expenses_budget_ring_left", amount, limit);
  const spentOf = t("expenses_budget_spent_of", formatMoney(budget.total_spent, budget.currency, locale), limit);
  const daily = isCurrentMonth && budget.daily_left ? t("expenses_budget_daily", formatMoney(budget.daily_left, budget.currency, locale)) : null;
  const pace = isCurrentMonth && budget.pace
    ? t("expenses_budget_pace", lookOf(budget.pace.category, categories, t).label, formatMoney(budget.pace.over, budget.currency, locale))
    : null;
  return (
    <div className="pt-2">
      <button
        type="button"
        onClick={onOpen}
        className="flex w-full items-center gap-4 rounded-lg bg-card p-4 text-start transition-colors duration-200 active:bg-hairline"
      >
        <BudgetRing fraction={fractionOf(budget.total_spent, budget.total_limit)} tone={barTone(budget.total_spent, budget.total_limit)} label={description}>
          {/* A switch between two budgets cross-fades the figure, as the total does. */}
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={`${amount}:${figure.over}`} className="flex flex-col items-center px-3.5">
              <RingFigure amount={amount} over={figure.over} />
            </FadeSwap>
          </AnimatePresence>
        </BudgetRing>
        {/* No gap: the rows that come and go bring their own. */}
        <span className="flex min-w-0 flex-1 flex-col">
          <FadingText text={spentOf} className="text-title-small text-label" />
          <AnimatedRow shown={daily !== null} className="pt-1">
            {daily && <FadingText text={daily} className="text-body-medium text-label2" />}
          </AnimatedRow>
          <AnimatedRow shown={pace !== null} className="pt-2">
            {pace && <PacePill text={pace} />}
          </AnimatedRow>
        </span>
      </button>
    </div>
  );
}

/** What the ring says inside: the amount, shrunk to fit as TextAutoSize does, and whether it is left or over. */
function RingFigure({ amount, over }: { amount: string; over: boolean }) {
  const { t } = useT();
  const size = Math.max(RING_AMOUNT_MIN, Math.min(RING_AMOUNT_MAX, Math.floor(RING_AMOUNT_ROOM / (FIGURE_EM * amount.length))));
  return (
    <>
      <span
        className={`text-title-large whitespace-nowrap ${over ? "text-red" : "text-label"}`}
        style={{ fontSize: size, lineHeight: 1.25 }}
      >
        {amount}
      </span>
      <span className={`text-label-medium ${over ? "text-red" : "text-label2"}`}>
        {t(over ? "expenses_budget_over" : "expenses_budget_left")}
      </span>
    </>
  );
}

/** `text` cross-faded when it changes (another currency's budget); only the current text is spoken. */
function FadingText({ text, className }: { text: string; className: string }) {
  return (
    <span className="relative grid">
      <AnimatePresence mode="popLayout" initial={false}>
        <FadeSwap key={text} className={className}>{text}</FadeSwap>
      </AnimatePresence>
    </span>
  );
}

/**
 * "Food: on pace to go ~$130 over", amber on a faint amber tint (spec §3.1), cross-faded when it changes. The tint is
 * the amber text's own hue at 6% (BudgetViews.kt PACE_TINT_ALPHA): any stronger and light amber text over the white
 * card falls under AA.
 */
function PacePill({ text }: { text: string }) {
  return (
    <span className="relative grid">
      <AnimatePresence mode="popLayout" initial={false}>
        <FadeSwap key={text} className="w-fit rounded-full bg-amber/6 px-2 py-1 text-label-medium text-amber">{text}</FadeSwap>
      </AnimatePresence>
    </span>
  );
}

/**
 * Every category against its limit, in the user's order (BudgetViews.kt BudgetCategoryCard, spec §3.1): "spent / limit",
 * a bar in the row's tone, and "Over X" under an overspent row.
 */
export function BudgetCategoryCard({ budget, categories }: { budget: CurrencyBudget; categories: readonly CategoryOut[] }) {
  const { t } = useT();
  return (
    <div className="pt-4 pb-2">
      <RaisedCard className="flex flex-col gap-3 p-4">
        <h2 className="text-title-small text-label">{t("expenses_by_category")}</h2>
        {/* Keyed, so a row's bar eases from its own old value when a category comes or goes. */}
        <AnimatePresence initial={false} mode="popLayout">
          {budget.rows.map((row) => (
            <motion.div key={row.category} {...itemMotion}>
              <BudgetBar row={row} categories={categories} currency={budget.currency} />
            </motion.div>
          ))}
        </AnimatePresence>
      </RaisedCard>
    </div>
  );
}

function BudgetBar({ row, categories, currency }: { row: BudgetRow; categories: readonly CategoryOut[]; currency: string }) {
  const { t, locale } = useT();
  const tone = barTone(row.spent, row.limit);
  return (
    <div className="flex flex-col">
      <CategoryBarRow
        look={lookOf(row.category, categories, t)}
        trailing={t("expenses_budget_spent_of", formatMoney(row.spent, currency, locale), formatMoney(row.limit, currency, locale))}
        fraction={fractionOf(row.spent, row.limit)}
        tone={tone}
      />
      <AnimatedRow shown={tone === "over"} className="pt-1">
        <span className="text-label-medium text-red">
          {t("expenses_budget_row_over", formatMoney(overBy(row.spent, row.limit), currency, locale))}
        </span>
      </AnimatedRow>
    </div>
  );
}
