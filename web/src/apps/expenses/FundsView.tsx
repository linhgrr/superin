"use client";
import { useId, type ReactNode } from "react";
import { AnimatePresence, motion, PresenceContext } from "motion/react";
import { formatDate } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { medium } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { TEXT_INDENT, ViewItem } from "./AssetsView";
import type { GoalOut, GoalsOut } from "./expensesApi";
import {
  fillOf, formatMoney, GOAL_GLYPH, goalLine, openGoals, paceShowsYear, reachedGoals, shortDate, TET_GLYPH, type GoalLine,
} from "./expensesLogic";
import { DoneToggle } from "./LoansView";

/**
 * The Funds view (FundsView.kt fundsItems, spec §4.2) under the large title and the switch: the view's own state, so the
 * user can switch back while it loads or fails. Data is the open goals with no header (deviation 12) and "＋ New fund"
 * in one group, then "Reached (N)", which opens onto the reached goals; with no goal, the empty state. Each item is a
 * keyed ViewItem for the list's AnimatePresence; every key is "funds-…" or "goal-<id>", never a Spending or an Assets
 * key, so a switch is one set of items leaving and another arriving. A leaving row is inert, so its old tap never acts.
 *
 * @param today the device's day, which the pace's date is read against.
 * @param reachedOpen whether "Reached (N)" shows the reached goals.
 * @param onAddTet the empty state's "🧧 Tết"; null after the Tết table's last date, and the button hides.
 */
export function fundsItems({
  state, t, today, reachedOpen, onRetry, onOpen, onAdd, onAddTet, onToggleReached,
}: {
  state: ScreenState<GoalsOut>;
  t: Translator["t"];
  today: string;
  reachedOpen: boolean;
  onRetry(): void;
  onOpen(goal: GoalOut): void;
  onAdd(): void;
  onAddTet: (() => void) | null;
  onToggleReached(): void;
}): ReactNode[] {
  if (state.kind !== "data") {
    // The skeleton, or the retry centred in the spare height.
    return [
      <ViewItem key={state.kind === "error" ? "funds-error" : "funds-loading"} className="flex flex-1 flex-col">
        <ScreenContent state={state} onRetry={onRetry} inlineError={false}>{() => null}</ScreenContent>
      </ViewItem>,
    ];
  }
  const goals = state.value.goals;
  if (goals.length === 0) {
    return [
      <ViewItem key="funds-empty" className="flex flex-1 flex-col justify-center">
        <FundsEmpty onAddTet={onAddTet} onAdd={onAdd} />
      </ViewItem>,
    ];
  }
  const open = openGoals(goals);
  const reached = reachedGoals(goals);
  const items: ReactNode[] = [
    <ViewItem key="funds-open" className="pt-2">
      <InsetGroup className="relative">
        <AnimatePresence initial={false} mode="popLayout">
          {open.map((goal, i) => (
            <ViewItem key={`goal-${goal.id}`}>
              <GoalRow goal={goal} today={today} separator={i > 0} onOpen={() => onOpen(goal)} />
            </ViewItem>
          ))}
          <ViewItem key="funds-add">
            {/* The plus is a symbol, the same in every language; the words are the string. */}
            <InsetRow title={`＋ ${t("expenses_goal_new")}`} onClick={onAdd} separator={open.length > 0} />
          </ViewItem>
        </AnimatePresence>
      </InsetGroup>
    </ViewItem>,
  ];
  if (reached.length === 0) return items;
  items.push(
    <ViewItem key="funds-reached" className="pt-2 pb-4">
      <DoneToggle label={t("expenses_goals_reached", reached.length)} open={reachedOpen} onToggle={onToggleReached} />
      <AnimatedRow shown={reachedOpen}>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {reached.map((goal, i) => (
              <ViewItem key={`goal-${goal.id}`}>
                <GoalRow goal={goal} today={today} separator={i > 0} onOpen={() => onOpen(goal)} />
              </ViewItem>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </AnimatedRow>
    </ViewItem>,
  );
  return items;
}

/** No fund yet (deviation 14): "🧧 Tết" opens a new fund filled for the next Tết, "Another fund" a blank one. */
function FundsEmpty({ onAddTet, onAdd }: { onAddTet: (() => void) | null; onAdd(): void }) {
  const { t } = useT();
  const actions = [
    ...(onAddTet ? [{ key: "tet", label: `${TET_GLYPH} ${t("expenses_goal_tet")}`, onClick: onAddTet }] : []),
    { key: "other", label: t("expenses_goal_other"), onClick: onAdd },
  ];
  return (
    <div className="flex flex-col items-center">
      <IllustratedState pose="expenses" title={t("expenses_funds_empty_title")} />
      <div className="flex flex-wrap justify-center gap-x-2 px-4 pb-4">
        {actions.map(({ key, label, onClick }) => (
          // A 40px tonal pill inside a 48px target, as Material's FilledTonalButton in its touch box.
          <button key={key} type="button" onClick={onClick} className="flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint-soft px-5 text-label-large text-tint">{label}</span>
          </button>
        ))}
      </div>
    </div>
  );
}

/** "Feb 6" / "6 thg 2" within the next 12 months; beyond them the medium date, with its year (deviation 12). */
export const paceDate = (due: string, today: string, locale: Translator["locale"]): string =>
  (paceShowsYear(due, today) ? formatDate(due, locale) : shortDate(due, locale));

function goalLineText(line: GoalLine, currency: string, today: string, { t, plural, locale }: Translator): string {
  switch (line.kind) {
    case "pace": return t("expenses_goal_pace", formatMoney(line.perMonth, currency, locale), paceDate(line.due, today, locale));
    case "overdue": return plural("expenses_goal_overdue", line.months, line.months);
    case "percent": return t("expenses_goal_percent", line.percent);
    case "reached": return t("expenses_goal_reached");
  }
}

/**
 * One goal (FundsView.kt GoalRow, spec §4.2): the emoji tile, the name and "X / Y", the bar, then one line (the pace,
 * the months overdue in red, the percent, or "Reached ✓" in the tint), and "Linked to <account>" while the link holds.
 * The whole row opens the sheet. The line cross-fades and its colour fades as the goal changes; the linked line opens and closes (spec §4.6).
 */
function GoalRow({ goal, today, separator, onOpen }: { goal: GoalOut; today: string; separator: boolean; onOpen(): void }) {
  const translator = useT();
  const { t, locale } = translator;
  const id = useId();
  const line = goalLine(goal);
  const text = goalLineText(line, goal.currency, today, translator);
  const tone = line.kind === "overdue" ? "text-red" : line.kind === "reached" ? "text-tint" : "text-label2";
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      {/* The row's button is laid over it, never around it: AnimatedRow and FadeSwap are divs, which a button may not hold
          (LoanRow's way). Named by the row's own lines. */}
      <button
        type="button"
        onClick={onOpen}
        aria-labelledby={`${id}-name ${id}-progress ${id}-line ${id}-linked`}
        className="absolute inset-0 size-full transition-colors duration-200 active:bg-hairline"
      />
      <div className="pointer-events-none relative flex min-h-12 items-center gap-3 px-4 py-2">
        {/* Decorative: the name is the row's first line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-title-medium">
          {goal.emoji ?? GOAL_GLYPH}
        </span>
        <div aria-hidden className="flex min-w-0 flex-1 flex-col">
          <div className="flex items-baseline gap-2">
            <span id={`${id}-name`} className="min-w-0 flex-1 truncate text-title-small text-label">{goal.name}</span>
            <span id={`${id}-progress`} className="shrink-0 text-body-medium text-label2">
              {t("expenses_goal_progress", formatMoney(goal.progress, goal.currency, locale), formatMoney(goal.target, goal.currency, locale))}
            </span>
          </div>
          <div className="pt-1">
            <GoalBar fraction={fillOf(goal)} overdue={line.kind === "overdue"} />
          </div>
          <div id={`${id}-line`} className="relative grid pt-1">
            <AnimatePresence mode="popLayout" initial={false}>
              <FadeSwap key={text} className={`text-body-medium transition-colors duration-200 ${tone}`}>{text}</FadeSwap>
            </AnimatePresence>
          </div>
          <AnimatedRow shown={goal.account_name !== null}>
            {goal.account_name !== null && (
              <span id={`${id}-linked`} className="block text-body-small text-label2">{t("expenses_goal_linked_to", goal.account_name)}</span>
            )}
          </AnimatedRow>
        </div>
      </div>
    </div>
  );
}

/**
 * A fund's bar (FundsView.kt GoalBar, spec §4.6): it grows from 0 the first time it shows, then eases to each new
 * value; its colour fades. The width is a transform, so reduced motion snaps it. Decorative: the row's text says the same.
 */
export function GoalBar({ fraction, overdue = false }: { fraction: number; overdue?: boolean }) {
  return (
    <div aria-hidden className="h-1.5 rounded-full bg-gray-fill">
      {/* No presence context: rows present at a list's first render sit under AnimatePresence initial={false}, which
          would skip the `initial` and draw the bar full. Later values still ease from the old one. */}
      <PresenceContext.Provider value={null}>
        <motion.div
          initial={{ scaleX: 0 }}
          animate={{ scaleX: fraction }}
          style={{ originX: 0 }}
          transition={medium}
          className={`h-full w-full rounded-full transition-colors duration-200 ${overdue ? "bg-red" : "bg-tint"}`}
        />
      </PresenceContext.Provider>
    </div>
  );
}
