"use client";
import { useEffect, useId, useState, type ReactNode, type Ref } from "react";
import { animate, AnimatePresence, motion, useIsPresent, useReducedMotion } from "motion/react";
import { useT, type Translator } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, RaisedCard, Separator } from "@/platform/ui/InsetGroup";
import { itemMotion, medium } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import type { AccountOut, AssetsOut, LoanOut } from "./expensesApi";
import { DoneToggle, LoanRow } from "./LoansView";
import {
  ASSET, accountGlyph, assetAccounts, changeSinceDay, countedAmount, DEBT, debtAccounts, formatMoney, monthInSentence, shortDate, signedMoney,
  openLoans, settledLoans, sparkline, type SparkPoint,
} from "./expensesLogic";

/** The three views under the large title (ExpensesScreen.kt ExpensesView), in the switch's order. */
export type ExpensesView = "spending" | "assets" | "funds";

/**
 * Where a row's text starts: the row's 16px inset, the 40px tile, the 12px gap. The separator lines up on it. An
 * account row and an expense row (ExpensesScreen.tsx) share it.
 */
export const TEXT_INDENT = 68;

/** The sparkline's own coordinates, stretched to the card's width; the padding keeps the round caps inside. */
const W = 100;
const H = 48;
const PAD = 4;

/** "Spending | Assets | Funds" (ExpensesScreen.kt ViewSwitch, spec §4.1): each view draws it with its own segment selected. */
export function ViewSwitch({ view, onView }: { view: ExpensesView; onView(v: ExpensesView): void }) {
  const { t } = useT();
  return (
    <CapsuleSegmentedControl<ExpensesView>
      options={[
        { value: "spending", label: t("expenses_view_spending") },
        { value: "assets", label: t("expenses_view_assets") },
        { value: "funds", label: t("expenses_view_funds") },
      ]}
      selected={view}
      onSelect={onView}
    />
  );
}

/** A chip per currency, only when there are two or more (ExpensesScreen.kt CurrencyChips); each view has its own. */
export function CurrencyChips({ codes, selected, onSelect }: {
  codes: readonly string[];
  selected: string | null;
  onSelect(code: string): void;
}) {
  const { t } = useT();
  return (
    <AnimatedRow shown={codes.length >= 2}>
      <div role="radiogroup" aria-label={t("expenses_field_currency")} className="flex gap-2 overflow-x-auto pb-2">
        {codes.map((code) => (
          <CapsuleChip key={code} single selected={code === selected} onClick={() => onSelect(code)} label={code} />
        ))}
      </div>
    </AnimatedRow>
  );
}

/**
 * One top-level item of the Expenses list (ExpensesScreen.kt rowMotion), a keyed child of its
 * `<AnimatePresence mode="popLayout">`: it fades in and out and slides when one above it comes or goes. A leaving one
 * only fades on screen and is hidden from assistive tech, so one view is read at a time. `ref` is popLayout's.
 */
export function ViewItem({ className, children, ref }: { className?: string; children: ReactNode; ref?: Ref<HTMLDivElement> }) {
  const present = useIsPresent();
  return (
    // A leaving row is neither read aloud nor tappable: its handlers belong to the view the user just left.
    <motion.div
      ref={ref}
      {...itemMotion}
      aria-hidden={present ? undefined : true}
      // inert also blocks focus and the pointer-events-auto buttons inside (a loan row's Repaid).
      inert={!present}
      style={present ? undefined : { pointerEvents: "none" }}
      className={className}
    >
      {children}
    </motion.div>
  );
}

/**
 * The Assets view (AssetsView.kt assetsItems, spec §4.2) under the large title and the switch, which the Expenses list
 * draws for both views: the view's own state, so the user can switch back while it loads or fails. Data is the chips
 * and the hero, the Assets and Debts groups, the loans card (loanItems), and "＋ Add account"; with no account and no
 * loan, the empty state. Each item is a keyed ViewItem for the list's AnimatePresence; every key starts "assets-",
 * never a Spending key, so a switch is one set of items leaving and another arriving.
 *
 * @param today the device's day, which the due pills count from and the change line's day carries its year against.
 * @param doneOpen whether "Done (N)" shows the settled loans.
 * @param onAdd opens the account sheet for a new account of that kind.
 * @param onRepay the one-tap Repaid on an open loan.
 * @param onAddLoan opens the loan sheet for a new loan.
 */
export function assetsItems({
  state, t, today, doneOpen, onRetry, onSelectCurrency, onOpenAccount, onAdd, onToggleDone, onOpenLoan, onRepay, onAddLoan,
}: {
  state: ScreenState<AssetsOut>;
  t: Translator["t"];
  today: string;
  doneOpen: boolean;
  onRetry(): void;
  onSelectCurrency(code: string): void;
  onOpenAccount(account: AccountOut): void;
  onAdd(kind: string): void;
  onToggleDone(): void;
  onOpenLoan(loan: LoanOut): void;
  onRepay(loan: LoanOut): void;
  onAddLoan(): void;
}): ReactNode[] {
  if (state.kind !== "data") {
    // The skeleton, or the retry centred in the spare height; ScreenContent cross-fades the two.
    return [
      <ViewItem key="assets-state" className="flex flex-1 flex-col">
        <ScreenContent state={state} onRetry={onRetry} inlineError={false}>{() => null}</ScreenContent>
      </ViewItem>,
    ];
  }
  const content = state.value;
  if (content.currencies.length === 0) {
    return [
      <ViewItem key="assets-empty" className="flex flex-1 flex-col justify-center">
        <AssetsEmpty onAdd={onAdd} onAddLoan={onAddLoan} />
      </ViewItem>,
    ];
  }
  const groups = [
    { key: "assets-assets", title: t("expenses_assets_title"), rows: assetAccounts(content.accounts) },
    { key: "assets-debts", title: t("expenses_debts_title"), rows: debtAccounts(content.accounts) },
  ];
  return [
    // No gap: hidden chips must leave none.
    <ViewItem key="assets-summary" className="flex flex-col px-4">
      <CurrencyChips codes={content.currencies} selected={content.currency} onSelect={onSelectCurrency} />
      <NetWorthHero content={content} today={today} />
    </ViewItem>,
    // A kind change moves the row between the groups.
    ...groups.filter((g) => g.rows.length > 0).map((g) => (
      <ViewItem key={g.key}>
        <SectionHeader>{g.title}</SectionHeader>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {g.rows.map((account, i) => (
              <motion.div key={account.id} {...itemMotion}>
                <AccountRow account={account} separator={i > 0} onOpen={() => onOpenAccount(account)} />
              </motion.div>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </ViewItem>
    )),
    ...loanItems({ loans: content.loans, today, doneOpen, t, onToggleDone, onOpen: onOpenLoan, onRepay, onAdd: onAddLoan }),
    <ViewItem key="assets-add" className="pt-8 pb-4">
      <InsetGroup>
        {/* The plus is a symbol, the same in every language; the words are the string. */}
        <InsetRow title={`＋ ${t("expenses_account_add")}`} onClick={() => onAdd(ASSET)} />
      </InsetGroup>
    </ViewItem>,
  ];
}

/**
 * The loans card (LoansView.kt loanItems, spec §4.2, plan 2), after the Debts group. "Lent / Borrowed" heads the open
 * loans, then comes "＋ Lend / borrow" (deviation 9), then "Done (N)", which opens onto the settled loans. With no
 * loan at all, the card is the add row alone. The items are `assets-loans` (the header, the open rows and the add row
 * `assets-loans-add`) and `assets-loans-done` (the toggle and the settled rows). Each row is a keyed `loan-<id>`
 * ViewItem, so Repaid fades the row out of the open group and, with the Done list open, into the settled one; a row
 * that is leaving is neither read nor tappable.
 */
function loanItems({ loans, today, doneOpen, t, onToggleDone, onOpen, onRepay, onAdd }: {
  loans: readonly LoanOut[];
  today: string;
  doneOpen: boolean;
  t: Translator["t"];
  onToggleDone(): void;
  onOpen(loan: LoanOut): void;
  onRepay(loan: LoanOut): void;
  onAdd(): void;
}): ReactNode[] {
  const open = openLoans(loans);
  const settled = settledLoans(loans);
  const items: ReactNode[] = [
    // Without a header above it, the add row keeps the gap a group gets.
    <ViewItem key="assets-loans" className={loans.length === 0 ? "pt-8" : undefined}>
      <AnimatedRow shown={loans.length > 0}>
        <SectionHeader>{t("expenses_loans_title")}</SectionHeader>
      </AnimatedRow>
      <InsetGroup className="relative">
        <AnimatePresence initial={false} mode="popLayout">
          {open.map((loan, i) => (
            <ViewItem key={`loan-${loan.id}`}>
              <LoanRow loan={loan} today={today} separator={i > 0} onOpen={() => onOpen(loan)} onRepay={() => onRepay(loan)} />
            </ViewItem>
          ))}
          <ViewItem key="assets-loans-add">
            {/* The plus is a symbol, the same in every language; the words are the string. */}
            <InsetRow title={`＋ ${t("expenses_loan_add")}`} onClick={onAdd} separator={open.length > 0} />
          </ViewItem>
        </AnimatePresence>
      </InsetGroup>
    </ViewItem>,
  ];
  if (settled.length === 0) return items;
  items.push(
    <ViewItem key="assets-loans-done" className="pt-2">
      <DoneToggle label={t("expenses_loans_done", settled.length)} open={doneOpen} onToggle={onToggleDone} />
      <AnimatedRow shown={doneOpen}>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {settled.map((loan, i) => (
              <ViewItem key={`loan-${loan.id}`}>
                <LoanRow loan={loan} today={today} separator={i > 0} onOpen={() => onOpen(loan)} onRepay={null} />
              </ViewItem>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </AnimatedRow>
    </ViewItem>,
  );
  return items;
}

/** No account and no loan yet (spec §4.2): an asset, a debt or a loan, each opening its sheet. */
function AssetsEmpty({ onAdd, onAddLoan }: { onAdd(kind: string): void; onAddLoan(): void }) {
  const { t } = useT();
  const actions = [
    { key: ASSET, label: t("expenses_account_kind_asset"), onClick: () => onAdd(ASSET) },
    { key: DEBT, label: t("expenses_assets_empty_debt"), onClick: () => onAdd(DEBT) },
    { key: "loan", label: t("expenses_loan_add"), onClick: onAddLoan },
  ];
  return (
    <div className="flex flex-col items-center">
      <IllustratedState pose="expenses" title={t("expenses_assets_empty_title")} body={t("expenses_assets_empty_body")} />
      {/* Three buttons may not fit one line in Vietnamese: they wrap, centred. */}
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

/**
 * The hero (AssetsView.kt NetWorthHero): "Net worth", the net counting to its value, the change since the end of last
 * month, the 12-month sparkline, then the split. One image to assistive tech, its label the whole sentence.
 */
function NetWorthHero({ content, today }: { content: AssetsOut; today: string }) {
  const { t, locale } = useT();
  const currency = content.currency;
  if (currency === null) return null;
  const title = t("expenses_assets_net_worth");
  const net = formatMoney(content.net, currency, locale);
  // The month before the current one is the second-last point's; named as it reads mid-sentence.
  const previousPoint = content.months.at(-2);
  const previous = previousPoint?.month ?? null;
  const changed = content.change_vs_last_month;
  // A month starting after the 1st names the previous point's day, not a month (pay-period spec §2.5).
  const sinceDay = changeSinceDay(content.start_day, previousPoint, today, locale);
  const change = changed !== null && sinceDay !== null
    ? t("expenses_assets_change_day", signedMoney(changed, currency, locale), sinceDay)
    : changed !== null && previous !== null
      ? t("expenses_assets_change", signedMoney(changed, currency, locale), monthInSentence(previous, locale))
      : null;
  const split = t(
    "expenses_assets_split",
    formatMoney(content.assets_total, currency, locale),
    formatMoney(content.debts_total, currency, locale),
  );
  const description = [title, net, change, split].filter((s) => s !== null).join(". ");
  return (
    <div role="img" aria-label={description} className="py-2">
      {/* No gap: the change line comes and goes with its own. */}
      <RaisedCard className="flex flex-col p-4">
        <span className="text-title-small text-label2">{title}</span>
        <CountingMoney amount={content.net} currency={currency} />
        <AnimatedRow shown={change !== null} className="relative grid pt-1">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={change ?? ""} className="text-body-medium text-label2">{change}</FadeSwap>
          </AnimatePresence>
        </AnimatedRow>
        <Sparkline nets={content.months.map((m) => m.net)} />
        <span className="pt-3 text-body-medium text-label2">{split}</span>
      </RaisedCard>
    </div>
  );
}

/**
 * The net, counting from the figure it showed to the new one (spec §4.6), at full digits on one line whose size shrinks
 * with the card (spec §4.2). A negative net keeps the label colour: red is for debts and an over budget. Another
 * currency shows at once: a count between two currencies would mean nothing.
 */
function CountingMoney({ amount, currency }: { amount: string; currency: string }) {
  const { locale } = useT();
  const reduce = useReducedMotion() === true;
  const [count, setCount] = useState({ start: amount, end: amount, progress: 1, currency });
  // Adjusted while rendering: a new figure counts from wherever the count stands, so a reload mid-count never jumps back.
  if (count.currency !== currency) {
    setCount({ start: amount, end: amount, progress: 1, currency });
  } else if (count.end !== amount) {
    setCount({ start: countedAmount(count.start, count.end, count.progress, currency), end: amount, progress: reduce ? 1 : 0, currency });
  }
  useEffect(() => {
    if (reduce || count.start === count.end) return;
    const controls = animate(0, 1, { ...medium, onUpdate: (progress) => setCount((c) => ({ ...c, progress })) });
    return () => controls.stop();
  }, [count.start, count.end, reduce]);
  return (
    <div className="pt-1 [container-type:inline-size]">
      {/* displaySmall at most, 18px at least, as Kotlin's TextAutoSize. */}
      <span className="block text-display-small whitespace-nowrap text-label" style={{ fontSize: "clamp(18px, 9cqw, 34px)" }}>
        {formatMoney(countedAmount(count.start, count.end, count.progress, currency), currency, locale)}
      </span>
    </div>
  );
}

/** The 12 month-ends as a line that draws in (spec §4.6), empty before the first point. Decorative: the hero speaks. */
function Sparkline({ nets }: { nets: readonly (string | null)[] }) {
  const reduce = useReducedMotion() === true;
  const clip = useId();
  const present = sparkline(nets).filter((p): p is SparkPoint => p !== null);
  if (present.length === 0) return <div aria-hidden className="mt-3 h-12" />;
  const at = (p: SparkPoint) => `${PAD + p.x * (W - 2 * PAD)} ${PAD + (1 - p.y) * (H - 2 * PAD)}`;
  const line = present.map((p, i) => `${i === 0 ? "M" : "L"}${at(p)}`).join(" ");
  // Keyed on the data: other months draw in again.
  const key = nets.join("|");
  const stroke = {
    fill: "none", stroke: "currentColor", vectorEffect: "non-scaling-stroke", strokeLinecap: "round", strokeLinejoin: "round",
  } as const;
  return (
    <svg aria-hidden viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" className="mt-3 h-12 w-full text-tint">
      {/* A clip that widens draws the line in. Not pathLength: its dash pattern, measured before the
          stretch, leaves gaps in a non-scaling stroke under preserveAspectRatio="none". */}
      <defs>
        <clipPath id={clip}>
          <motion.rect key={key} height={H} initial={{ width: reduce ? W : 0 }} animate={{ width: W }} transition={medium} />
        </clipPath>
      </defs>
      <path d={line} strokeWidth={2} {...stroke} clipPath={`url(#${clip})`} />
      {/* Today's point: a zero-length stroke with round caps, a true dot however the line is stretched. */}
      <motion.path
        key={`${key}:today`}
        d={`M${at(present[present.length - 1])} l0 0`}
        strokeWidth={6}
        {...stroke}
        initial={{ opacity: reduce ? 1 : 0 }}
        animate={{ opacity: 1 }}
        transition={medium}
      />
    </svg>
  );
}

/** One account, a row of its kind's inset group (AssetsView.kt AccountRow): the whole row opens its sheet. */
function AccountRow({ account, separator, onOpen }: { account: AccountOut; separator: boolean; onOpen(): void }) {
  const { t, locale } = useT();
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the name is the row's first line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-title-medium">
          {accountGlyph(account.kind, account.type, account.emoji)}
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate text-title-small text-label">{account.name}</span>
          <span className="truncate text-body-medium text-label2">
            {t("expenses_account_updated", shortDate(account.balance_date, locale))}
          </span>
        </span>
        {/* Debts in the error colour (spec §4.2); assets plain. */}
        <span className={`shrink-0 text-title-small ${account.kind === ASSET ? "text-label" : "text-red"}`}>
          {formatMoney(account.balance, account.currency, locale)}
        </span>
      </button>
    </div>
  );
}
