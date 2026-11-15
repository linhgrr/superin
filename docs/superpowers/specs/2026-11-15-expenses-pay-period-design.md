# Expenses: the user's month starts on their payday — Design

**Status:** the owner approved the questions below and §1 on 2026-11-15, then went to sleep: "cứ làm đi, chỗ nào cần review thì bảo fable 5.2 nhé" ("go ahead; ask Fable 5.2 wherever a review is needed"). Fable stands in for the owner at the rest of the gates.

**Goal:** a user paid on the 15th sees each month run from the 15th to the 14th of the next month, and not only in the budget. The tracking month, the budget, the warnings, the amount left per day, the figures, the summaries, the funds' pace and the net worth all follow it. Today every one of them assumes the calendar month.

**Settled with the owner (do not reopen):**
1. **Scope: the whole of Expenses.** One notion of "month" everywhere. No screen shows a calendar month beside a pay month.
2. **Label: the date range.** A month that starts on the 15th reads "15/10 – 14/11". With the start day at 1 the label stays "Tháng 11 năm 2026", exactly as now.
3. **Days 29–31 fall back to the month's last day.** The setting accepts 1–31. A month shorter than the start day starts on its own last day: start day 31 gives 30/11, 28/02 (29/02 in a leap year).
4. **Changing the start day re-cuts everything, past months included.** There is one setting and no history of it. Old months are read with the new day.
5. **Set it both ways.** In chat ("lương tớ về ngày 15") and on the Expenses screen. A user who never sets it keeps day 1, so nothing changes for them.
6. **Approach: keep the month key, change its meaning.** `YYYY-MM` stays on the wire, in storage and in the tools. It now names the user's month that *starts in* that calendar month. Only one server module knows how to cut it.
7. **Existing data keeps working untouched.** No migration. Expenses, incomes, contributions, snapshots and loans are stored by date and are only cut on read. Budget versions keep their `from_month`.
8. **The agent gets a tool to change the start day that cannot leave things half-done.** It validates the day, is idempotent, and says what changed. Every month-shaped tool answer carries the month's real days, so the model never has to work them out.

**Conventions that still apply:** every Phase 1–4 and tool-contract-v2 convention.
- Local dates. Money as decimal strings. Errors as `AppError("expenses_…")` on REST and `{error, hint}` dicts in tools.
- Strings go in `values/`, `values-vi/` and both clients' message tables.
- Sheets never stack. Every state change animates. The UX rules: Store-like segments, critique of placement and copy.
- The tool description standard: name, first sentence, id sources, formats, both outcomes, ASCII.
- LLM judges, not regexes: the server gives raw data and the model decides. Nothing in code reads the user's words to guess a payday.

---

## 1. The rule and where it lives

### 1.1 `apps/expenses/service/period.py` (new; the only place that cuts a month)

`start_day` is an int from 1 to 31. `month` is a validated `YYYY-MM`.

| function | returns |
|---|---|
| `month_start(month, start_day) -> date` | `date(y, m, min(start_day, days_in_calendar_month(y, m)))` |
| `period_range(month, start_day) -> (date, date)` | `[month_start(month), month_start(next calendar month))`: half-open, like `month_range` today |
| `period_of(day, start_day) -> str` | the key of the month holding `day`. That is `day`'s calendar month if `day >= month_start(that month)`, else the month before. |
| `days_in_period(month, start_day) -> int` | `(end - start).days` |
| `day_of_period(day, start_day) -> int` | 1-based: the period's first day is 1 |
| `days_left(day, start_day) -> int` | `end - day` in days, today included (≥ 1) |
| `next_month(month)`, `previous_month(month)` | calendar steps of the key. `previous_month` moves here from `ledger.py`. |

Worked examples, which are also the table tests:
- start 15, `2026-10`: 2026-10-15 → 2026-11-14. 14/11 belongs to `2026-10` and 15/11 to `2026-11`.
- start 31, `2026-11`: 2026-11-30 → 2026-12-30. `2026-12`: 2026-12-31 → 2027-01-30. `2027-01`: 2027-01-31 → 2027-02-27. `2027-02`: 2027-02-28 → 2027-03-30.
- start 30, `2028-02` (leap year): 2028-02-29 → 2028-03-29.
- start 29, `2027-02` (not a leap year): 2027-02-28 → 2027-03-28.
- Starts 30 and 31 cut November the same way: both start it on 30/11.
- start 1: `period_range` equals today's `month_range` and `period_of` equals today's `month_of`. A property test over every day of 2025–2028 holds both.

Keys never skip and never overlap. Every day belongs to exactly one key, consecutive keys are contiguous, and the first day of each key lies in its own calendar month. A property test checks every start day 1–31 across 2025–2028.

`ledger.month_range`, `ledger.month_of` and `ledger.days_in` are removed. Every caller passes `start_day` through `period.py`, so no call site cuts a month on its own. A leftover call fails the build instead of silently cutting a calendar month. `period.py` imports nothing from the rest of Expenses.

### 1.2 The setting: `expenses.settings` (new collection)

| field | type | notes |
|---|---|---|
| `user_id` | str | scoped by `ctx.repo`; unique index |
| `start_day` | int, 1..31 | |
| `updated_at` | `UtcMillis` | |

- `async start_day(ctx) -> int`: the stored day, or 1 when the user has no row. A read never writes.
- `async set_start_day(ctx, day) -> tuple[int, int]`: an upsert that returns `(before, after)`. Setting the same day again leaves the row as it was.
- Add `"expenses.settings"` to `app.toml` `collections` and the document to the module's `DOCUMENTS`. The loader requires the two to match (`server/loader.py:159`), and account deletion sweeps the declared collections (`server/account.py:183`).
- One row per user, read once per request. A month read today already makes about 8 queries; this adds one indexed `find_one`.

### 1.3 Changing the day

Every read re-cuts with the current day (settled 4).

- **Budgets:** versions are unchanged. `from_month = 2026-11` now means "from the month starting in November". Under day 15 that is from 15/11.
- **Push keys:** `budget:{month}:{cur}:{cat}:{slot}` gets a `@{start_day}` suffix when `start_day != 1`. A month cut anew can warn again. Day-1 users keep their exact keys, so nothing they were already sent is sent twice.
- **Confirm tokens** (`expenses.budget_off`) keep `{currency, month}`. A token issued before a change of day names the same key and is still honest.
- **A budget can start later than expected (spec review 1).**
  - Example: a budget set this calendar month has `from_month = 2026-11`. On 10/11 the user sets day 15. Today's key becomes `2026-10` (15/10–14/11), and the budget only applies from 15/11.
  - Versions stay untouched; nothing rewrites a budget behind the user's back. Instead, the change says so.
  - `ExpenseSettingsChange` and the tool answer carry `budgets_from: [{currency, from_day}]`. It lists each currency whose budget is active at some key but not at today's key, with the first day of the first key where it applies.
  - The snackbar then reads "Ngân sách áp dụng từ 15 thg 11" and the agent says it.
  - Tested.
- **The push suffix re-warns** after a change such as 15→16 within one period. That is harmless while `LIVE_PUSH_TYPES` is empty. Revisit it before flipping the switch.

---

## 2. Server maths

Every function below takes `start_day` from its caller. Each entry point reads it once per request with `start_day(ctx)`.

### 2.1 Totals and the month read
- `totals(ctx, month, start_day, *, budgeted)` sums over `period_range(month, start_day)`.
- `totals_between` is unchanged. It already takes any span.
- `month_totals(ctx, start, end, start_day)`, the per-month split of a span, can no longer group by `$dateToString "%Y-%m"`. It groups by day (`"%Y-%m-%d"`, with the same `$match`), then buckets the days into keys in Python with `period_of`. At most `MAX_RANGE_DAYS` rows per currency come back, the span cap that `day_range` already enforces. Each row is `{month, from_day, to_day, currency, total}`, where `from_day` and `to_day` are that month's days clipped to the span.
- `_summary_between` adds `months` when `period_of(start) != period_of(end - 1 day)`, replacing today's `month_of` test (`tools.py:508`).
- `figures_of`, `into_funds`, `month_incomes`, and the income tool's `left` all take their span from `period_range`.

### 2.2 Budget figures (`currency_budgets` / `_currency_budget`)
- **The current month:** `current = today is not None and period_of(today, start_day) == month`.
- **The projection:** `spent / day_of_period(today) * days_in_period(month)`. It starts once `day_of_period(today) >= PACE_FROM_DAY` (7). So "day 7" means the 7th day of the user's month: the 21st for a start of 15.
- **The amount left per day:** `per_day_left(left, currency, today, start_day)` divides by `days_left(today, start_day)`.
- **Last month's suggestion and hint:** `totals(previous_month(month))` under the same `start_day`.

### 2.3 Pushes (`triggers.py`)
- `month = period_of(today, start_day)`.
- Keys follow §1.3.
- `dailyLeft` uses the new `per_day_left`. The recap's `dailyLeft` reads "a day left this month", which is now the user's month.
- `LIVE_PUSH_TYPES` stays as it is. This spec flips no switch.

### 2.4 Funds' pace (`goals.py`)
- `month_gap(start, end, start_day) = key_index(period_of(end)) - key_index(period_of(start))`.
- `months_left = gap + 1`, with this month counted; `overdue_months` uses the same gap.
- A goal due on 14/12 under start day 15 is due in the month `2026-11`. Seen from 20/11 that is this month: `months_left = 1`.

### 2.5 Net worth (`ledger.month_ends` / `net_figures`)
- The 12 points are the ends of the user's months M−11..M, where M is `period_of(today)`.
- A past month's point is its last day, `period_range(m)[1] - 1 day`. M's point is today.
- `change_vs_last_month` is against the end of the previous user month.
- `MonthNet.month` keeps the key, and the clients label points by its calendar month as now. With day 15 the "Nov" point is 14/12's value. That is accepted: a sparkline label is too small to read as a range.
- `MonthNet` gains `day`, the point's date (spec review 2).
  - The hero's change line reads "%1$s vs end of %2$s" with a month name (`expenses_assets_change`, `AssetsView.kt:203`). Under day 15 that would say "vs end of October" for a 14/11 value.
  - So when `start_day != 1`, the line names the previous point's `day` instead: "so với 14 thg 11" / "vs Nov 14". The same holds on web and in `expenses.net_worth`'s answer, which also carries the previous point's day.
  - Day-1 users keep the month wording.

### 2.6 Cards
- **The expense card** (`_card`): `month = period_of(expense.spent_on)`. Adds params `periodFrom` and `periodTo`, the month's first and last day (inclusive, YYYY-MM-DD).
- **The budget card** (`_budget_card`): adds `periodFrom` and `periodTo` for the version's current month, and keeps `fromMonth`.
- **The income card** (`_income_card`), spec review 3: adds `periodFrom` and `periodTo` for `period_of(received_on)`.
  - Its client target today opens `YearMonth.from(day)` (`ExpensesAppEntry.kt:81`). An income on 10/11 under day 15 lives in `2026-10`, so the target follows §5.1's rule and fallback on both clients.
- Old clients ignore unknown params (§5.4).

---

## 3. REST

- **`GET /expenses`**
  - `month` becomes optional. Without it the server reads the month holding `today`, so `today` is then required: `AppError("expenses_bad_day", status_code=422)` when both are missing.
  - `ExpenseMonth` gains:

    | field | meaning |
    |---|---|
    | `month` | the key read |
    | `from_day`, `to_day` | its days, inclusive |
    | `start_day` | |
    | `current_month` | `period_of(today)`; null without `today` |

    These are response-only fields with no defaults, per the codegen rule.
  - An old client still sends `month` and gets the same answer plus fields it ignores.
- **`GET /settings`** returns `ExpenseSettingsOut{start_day}`.
- **`PUT /settings?today=`**
  - Takes `ExpenseSettingsIn{start_day: int 1..31}` and returns `ExpenseSettingsChange{start_day, previous_start_day, current_month, from_day, to_day, budgets_from}` (§1.3).
  - Without `today`, the last three fields are null.
  - It is idempotent. There is no restore route: the Undo is a PUT of `previous_start_day`.
- **`PUT /budgets/{cur}?month=`** and **`DELETE /budgets/{cur}?month=`** are unchanged on the wire. The key means the user's month.
- **`GET /assets?today=`** and **`GET /goals?today=`** are unchanged on the wire, with values per §2.4–2.5.
- Codegen: `tools/codegen/generate.py` produces the Kotlin models and `web/openapi.json` produces the TypeScript types. Both are regenerated, and the drift check stays green.

---

## 4. Tools (the agent)

### 4.1 New: `expenses.month_start_set`
- **Description, in substance (ASCII in code):**
  - "Set the day the user's month starts on, usually their payday ('luong ve ngay 15', 'tinh thang tu ngay 25'). Every month in Expenses then runs from that day to the day before it in the next month: budgets, their warnings and amount left per day, summaries, figures, funds' pace and net worth. Past months are re-cut the same way. Nothing stored changes, and setting it back restores every number."
  - "day is a whole number from 1 to 31. A month shorter than day starts on its last day. 1 is the calendar month."
  - "Use this only when the user wants their month to start on a day from now on. For one report over some dates, use from_day/to_day on expenses.list or expenses.summary instead."
  - "For 'the last day of the month' pass 31."
  - "If the user reports money received ('luong ve 20 trieu hom nay'), that is expenses.income, not this tool."
  - "Returns start_day, previous_start_day, changed (false when it already was that day), the user's current month with its from_day and to_day, and budgets_from: currencies whose budget now starts on a later day. Tell the user the new month's dates and any budgets_from. To undo, call again with previous_start_day."
- **Arguments:** `day: Annotated[int, Field(ge=1, le=31)]`. Validation rejects anything else before the handler runs: dispatch answers `{"error": "invalid_arguments", "fields": [...]}` naming `day` (`server/agent/dispatch.py:75`), so the model can always fix the call. The description states the bounds.
- **Without a known time zone:** the setting is still saved, and the answer carries `current_month: null` with `hint: "timezone unknown, dates not shown"`.
- **No confirm gate.** The change is fully reversible and destroys nothing, like `budget_set`.

### 4.2 The month in every other tool
- **`_MONTH` becomes:** " month is YYYY-MM: the user's month that starts in that calendar month (their month starts on the day in the expenses month line of 'Your data'); the answer's from_day/to_day are its days. It defaults to the user's current month. When the start day is not 1, say the month's dates in the reply; if the user wants a calendar month, use from_day/to_day."
- **`expenses.summary`, `expenses.budget`, `expenses.budget_set`, `expenses.incomes`:** each month-shaped answer adds `from_day` and `to_day`. `expenses.summary` also adds `previous_from_day` and `previous_to_day`, beside its `previous_month`. `expenses.budget_off` adds `from_day`.
- **`expenses.list`** already answers `from_day`/`to_day`; for a month those are now the period's days.
- **The span `months` split** (§2.1) is described as "the user's months".
- **"Calendar month" in descriptions:** every use, such as summary's "touches more than one calendar month", becomes "the user's month". `_BUDGET` says "It repeats every month (the user's month)".

### 4.3 'Your data'
- `expenses_context` adds a first line:
  - title: `expenses month`
  - shape: `start day; this month key = from..to; last month key = from..to`
  - content: e.g. `15; 2026-11 = 2026-11-15..2026-12-14; 2026-10 = 2026-10-15..2026-11-14`
  - tool: `expenses.month_start_set`
- It changes only when the setting changes or a new month begins. That is a rare prefix-cache miss, like the currencies line.
- Without a time zone it reads just the start day.

### 4.4 Evals (`tools/evals/tool_routing.py`), `--runs 1`, touched cases only
- **`vi-period/set`:** "lương tớ về ngày 15, tính tháng từ ngày đó nhé". Expect `expenses.month_start_set(day=15)`.
- **`vi-period/left`:** the user's start day is seeded as 15 and today is the 20th. "tháng này còn lại bao nhiêu". Expect `expenses.summary` with no month or the current key, and a reply naming 15/11–14/12. This needs the eval harness to seed settings, a small addition there.
- **`en-period/report`:** "how much did I spend from Oct 15 to Nov 14". Expect a `from_day/to_day` summary and no setting change.
- **`vi-period/income-not-set`:** "lương về rồi, 20 triệu". Expect `expenses.income` and no setting change.
- **Re-run:** the existing month cases `vi-income/con-lai` and the budget cases. If DeepSeek credits are out, record "skipped: credits" and continue (owner rule: evals save credits).

---

## 5. Clients (Android and web ship together)

### 5.1 The month the screen reads
- **First load:** sends no `month`, only `today`. The response's `month` and `current_month` seed the view model.
- **‹ and ›:** step the key (`YearMonth`, `addMonths`). `canGoNext` is `month < current_month`.
- **`isCurrentMonth`:** `month == current_month`. It gates the hero's daily line and pace, as now.
- **Opening from a chat card:** the card's `periodFrom` picks the month (the key of that date's month, i.e. `periodFrom`'s `YYYY-MM`, because a month's first day always lies in its key's calendar month, §1.1). A card without `periodFrom`, from before this change, falls back to its day's calendar month and then reloads around it.

### 5.2 Labels
- **The switcher label:** `start_day == 1` keeps "Tháng 11 năm 2026" (the platform `MonthSwitcher` unchanged). Otherwise it shows the range.
  - Format: "15 thg 10 – 14 thg 11" in Vietnamese and "Oct 15 – Nov 14" in English, from the locale's short day-month skeleton.
  - The year is added to both ends when the range crosses a year or is not in the current year.
  - The shared `MonthSwitcher`, on Android and web, gains an optional `label` (Journal passes none and is unchanged). The label cross-fades as now.
- **The budget editor's "Applies from {month}":** becomes "Applies from {from_day}" when `start_day != 1`, e.g. "Áp dụng từ 15 thg 11".
- **"vs last month" comparisons and "this month" phrases:** keep their words. The user's month is their month.

### 5.3 Setting the day on screen
- **Where (spec review 8): three ways in, so a user who never budgets finds it.**
  1. **The foot of the month (primary).** The Spending view's foot group holds "Manage categories" (`ManageCategoriesRow`, `ExpensesScreen.kt:1340`), shown on every month, full or empty, budget or not.
     - It becomes a two-row `InsetGroup`: "Manage categories", then "Tháng bắt đầu ngày" / "Month starts on" with the value "15" (or "1") trailing and a chevron.
     - Web: the same group.
  2. **The budget editor (secondary).** A row under "Manage categories" there, with the same words and value.
     - It does what that link does today: it closes the editor (typed, unsaved limits are dropped, as they are for "Manage categories") and opens the month-start sheet, since sheets never stack.
     - A test pins this hand-off.
  3. **The switcher label (shortcut).** When `start_day != 1`, tapping the range label opens the sheet too. Its accessibility label says so ("15 thg 10 – 14 thg 11, đổi ngày bắt đầu tháng").
- **The month-start sheet:**
  - Title: "Tháng của bạn bắt đầu ngày" / "Your month starts on".
  - A "Cuối tháng" / "Last day" chip above the grid. It selects 31, since 31 always falls back to each month's last day. It is shown selected whenever 31 is.
  - A 7-column grid of 1–31, calendar-like, with the current day selected.
  - A one-line note: "Lương về ngày nào thì chọn ngày đó." / "Pick your payday."
    - With 29, 30 or 31 selected, the note names the concrete fallback (spec review 9). The next shorter month is computed from today, e.g. "Tháng 2 sẽ bắt đầu ngày 28." / "February will start on the 28th."
    - With 31 it names the next 30-day month instead when that comes first.
  - A live preview line: "Tháng này: 15 thg 11 – 14 thg 12", computed on the client from the pure rule (a port of `period_range`, unit-tested against the same table as §1.1). It is only a preview; the server's answer is what the screen shows after Save.
  - Save is a PUT. Then the sheet closes, the screen reloads the current month, and a snackbar reads "Tháng giờ bắt đầu ngày 15 · Hoàn tác" with Undo PUTting the previous day.
    - When the answer's `budgets_from` is not empty, the snackbar says so instead: "Tháng giờ bắt đầu ngày 15. Ngân sách VND áp dụng từ 15 thg 11 · Hoàn tác".
    - Save is disabled while the selection equals the stored day.
- **Motion:** the grid selection animates and the reload swaps through the existing transitions.

### 5.4 Chat cards
- **Expense card "This month on food":** the line shows "this month" when today lies in `[periodFrom, periodTo]`, and otherwise the month label (a range when the dates differ from calendar bounds). Without the params, the old logic is kept.
- **Budget card:** shows the daily line only when today lies in its period. The "from" label uses `periodFrom` when present.
- **Old Android builds** decode params as a string map and ignore new keys. This was verified for `ExpensesChatCard`'s params (the plan's first task checks the decoder). Their labels stay calendar-worded, which is accepted until they update. The store build ships with this change.

### 5.5 Smaller dates
- **The new-expense and new-income default day for a past month:** that month's `to_day`, not the calendar month's end.
- **Assets sparkline labels:** unchanged (§2.5).

---

## 6. Compatibility, rollout and order

- **No migration and no rollout switch.**
  - A user without a setting sees exactly today's numbers and labels. The day-1 property tests prove it.
  - **An old app, with a start day set through chat, has a known defect (spec review 4).**
    - The old app seeds its month as `YearMonth.from(today)` (`ExpensesViewModel.kt:72`; the web always runs the newest build). So before the start day each month, it opens the month that has not started yet: an empty screen, and a budget saved there targets that next month.
    - The server has no client-version signal to gate on.
    - Accepted: the store build ships in the same batch, the setting can only be set through chat on an old app, and the owner is the only user with old builds on the internal track.
    - Its labels are also calendar-worded until it updates.
- **Order:** gates, then the server deploy, then the master push (which deploys the web), then the internal store build. The store build is pre-approved; announce it.
- **The account-deletion and export paths** pick up `expenses.settings` from `app.toml`. A test asserts the collection is listed.

---

## 7. Review gates (Fable stands in)

- **Spec review: done 2026-11-15**, approved with changes, all applied. Prior art:
  - Finny re-cuts history from one setting, as this spec does, but caps the day at 28.
  - Emma offers named options such as "last working day".
  - Lunch Money has open bugs for starts on 29–31 and for "last day".
  - Realbyte and BudgetBakers put the setting in settings.
  - YNAB, Monarch and Copilot have no custom start.
  - Conclusion: the 1–31 fallback with property tests and the range label are at least as good as anything found.
- **Plan review.**
- **UX:** the setting's placement (§5.3) and the range label (§5.2).
- **Final whole-branch review.**

## 8. Testing

- **`period.py`:** the §1.1 table; the contiguity property for every start day across 2025–2028; day-1 equivalence with the old functions.
- **Settings:** the default is 1 with no row written; the upsert returns `(before, after)`; same-day is a no-op; the REST validation (0, 32 and a string give 422); `app.toml` lists the collection; `budgets_from` for a budget whose `from_month` is after today's key under the new day.
- **Cards:** the income card carries `periodFrom`/`periodTo`; both clients' income target opens the period's key.
- **Net worth wording:** `MonthNet.day`; the change line names a day when `start_day != 1` on both clients.
- **Ledger and budgets with start 15:**
  - totals at the 14th/15th boundary;
  - a figure's income on the 14th counts in the previous month;
  - `daily_left` on 20/11 (25 days left of 15/11–14/12);
  - the projection from day 7 of the period;
  - the suggestion from the previous period.
- **Pushes:** key suffix only when `start_day != 1`; a warning on 16/11 lands in `2026-11@15`.
- **Goals:** `months_left` and `overdue_months` across a period boundary.
- **Net worth:** the points at period ends; the change against the previous period's end.
- **Tools:**
  - `month_start_set`: success, same-day `changed: false`, a schema-rejected 0/32, no time zone;
  - `summary`, `budget`, `incomes` answers carry `from_day`/`to_day`;
  - the span `months` split buckets by period with clipped `from_day`/`to_day`;
  - the context line.
- **REST:** `GET /expenses` without `month` with `today`; without both gives 422; the new fields; `PUT /settings` idempotence.
- **Android:**
  - the view model seeds from the response; the navigation bounds; the switcher label for day 1 vs 15 and across a year;
  - the month-start sheet's grid, preview, Save and Undo;
  - the editor row;
  - card logic with and without `periodFrom`;
  - goldens for the new sheet (light and dark).
- **Web:** the same, in `ExpensesController.test.ts` and `expensesLogic.test.ts`, plus a component test of the sheet.
- **Evals:** §4.4.

## 9. Out of scope

- Weekly, bi-weekly and twice-a-month pay cycles.
- A start day per currency.
- Moving the payday to the business day before a weekend or holiday.
- Budget rollover.
- Journal's month.
- A history of start days (settled 4).
