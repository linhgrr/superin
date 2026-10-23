# Expenses Phase 4: Income-lite — Design

**Status:** decided on 2026-10-23 by Fable, standing in for the owner. The owner asked for this in Vietnamese: "Bắt đầu Phase 4 (thu nhập), Fable thay tớ ở các cổng review" ("Start Phase 4, income, with Fable in my place at the review gates"). The questions and answers are in `.superpowers/brainstorm/phase4-questions.md` and `phase4-answers.md`, and this spec writes them down.

Context:
- The roadmap is in `2026-10-20-expenses-budget-design.md`. Phases 1–3 are live.
- Funds plan 2 merged as 00ccfe40.
- The chat fix merged as 07faeb44: the model picks the currency, and no regex reads the user's text.

**Goal:** Expenses answers a fourth question: "how much of this month's money is left?" The user records what came in ("nhận lương 20tr"). The month screen then shows four figures for the ring's currency: Income, Spent, Into funds and Left, where Left = Income − Spent − Into funds. This is income-lite, not zero-based budgeting.

**Settled (do not reopen):**
- **Entries only.** An income is a dated amount with a title. There are no kinds, schedules, accounts or FX.
- **Spent is the budgeted figure.** Fund expenses are out: `totals(budgeted=True)`'s total, the number the budget ring shows. Without an active budget the hero's total (`totals`) keeps fund expenses, which is why §4.2's muted "not counting … from funds" line exists. This is Pairing 1 in the answers, so spending from a fund never moves Left.
- **"Into funds" is the net of the month's signed contributions** across every goal, linked or not. It never reads a balance. It is labelled "Vào quỹ" / "Into funds", never "Saved".
- **Income changes no balance and no net worth.** Balances stay manual (Phase 2).
- **No new push types.** The weekly recap is unchanged and `LIVE_PUSH_TYPES` stays empty.
- **No chat tool edits or deletes an income.** The screen does that, with Undo.
- **The model picks the currency** (07faeb44): with no currency, the tool answers `ask_currency` with `used`. This supersedes Q8 of the answers, which predates that rule.

**Plans:** one plan, one branch, merged and deployed on its own.

Every Phase 1–3 convention still applies:
- local dates;
- money as decimal strings through `Money` and `Amount`;
- errors as `AppError("expenses_…")`, with strings in `values/`, `values-vi/` and both clients' `EXPENSES_MESSAGES`;
- PUT for a whole edit;
- the restore shape: restore takes exactly what DELETE returned;
- sheets never stack;
- Delete closes the sheet before the screen's snackbar offers Undo;
- the codegen rule: a model used as both request and response has no defaulted fields;
- every write's date passes `check_day`;
- in-screen segments follow the Store pattern;
- every state change animates.

## 1. Data — `expenses.incomes`

| field | type | notes |
|---|---|---|
| `user_id` | str | scoped by `ctx.repo` |
| `amount` | `Amount` | > 0, 12 digits, 2 places: an expense's bounds. `Money` only on `IncomeOut` |
| `currency` | str `^[A-Z]{3}$` | |
| `title` | str, 1..120 after strip | free text such as "Lương", "Thưởng" or "Freelance"; it is the only label |
| `received_on` | date | passes `check_day` (`expenses_future_date`, `expenses_date_too_old`) |
| `created_at` | `UtcMillis` | |

- Add an index on `(user_id: 1, received_on: -1, _id: -1)`, the expense index's shape: the month read filters on a range and sorts newest first.
- Add the collection to `app.toml`.
- The collection has no cap of its own. Incomes ride the month read under `MONTH_CAP`, like expenses.

## 2. Maths (pure functions beside `ledger.py`)

Everything is computed per currency, for one calendar month, by local dates.

- **income** = Σ amount of the month's incomes.
- **spent** = `totals(ctx, month, budgeted=True)`'s total for the currency: fund expenses are out.
- **into_funds** = Σ of the month's contributions, each signed, across every goal in that currency.
  - A contribution is counted by its own date and its goal's currency.
  - A take-out lowers the figure, and the figure may go below 0, which raises Left: money brought back from a fund is this month's to spend.
  - Contributions made while a goal was linked count too, so linking a goal later never rewrites a past month.
  - Fund expenses are never subtracted.
  - A deleted goal's contributions leave with it and come back with its Undo.
- **left** = income − spent − into_funds.
- **fund_spent** = Σ of the month's fund expenses in that currency, which feeds the muted line in §4.2.
- Every figure goes through `plain_amount`, so the wire never carries an exponent.
- `fund_spent` is the currency's whole `totals` total less its budgeted total, which is exactly the month's fund expenses (plan).

`MonthFigures{currency, income, spent, into_funds, left, fund_spent}` is produced for every currency that has an income, expense or contribution in the month, sorted by currency code.

**Currency chips (review change 5).** Both clients derive the currency chips from `budgets`. `month_budgets` therefore passes the figures' currencies into `currency_budgets`' `codes`, so every currency with an income gets a `CurrencyBudget`: an inactive one, with `total_spent` 0 and suggestions as today. An income-only month then has its chip and its card. The default selection rule (the most frequent item currency, then an active budget, then the first) is unchanged. `currency_budgets` and `month_budgets` take `also: Iterable[str] = ()`, which the month read fills with every figure's currency; every other caller passes nothing (plan).

## 3. REST — `/v1/apps/expenses`

| method | path | body → response |
|---|---|---|
| POST | `/incomes` | `IncomeIn` → 201 `IncomeOut` |
| PUT | `/incomes/{id}` | `IncomeIn` → `IncomeOut` (a whole edit) |
| DELETE | `/incomes/{id}` | → `IncomeOut` (what restore takes back) |
| POST | `/incomes/{id}/restore` | `IncomeIn` → 200 `IncomeOut`, the same id |

- `IncomeIn{amount, currency, title, received_on}` has every field required.
- `IncomeOut` = `IncomeIn` plus `id`.
- Ids in paths match `^[0-9a-f]{24}$`, as goals and loans do: a malformed id is 422, a missing or foreign one 404 (plan).
- Restore runs `check_day` before `ScopedRepo.restore` claims the one-time marker, as `restore_loan` does, so a refused body leaves the Undo usable (plan).
- A missing or foreign id answers 404 `expenses_not_found`. Restore goes through `ScopedRepo.restore`, exactly as `/expenses/{id}/restore` does: only a row this user deleted comes back, once; a live id, another user's, an expired marker and a never-existing id are all the same 404, so restore can neither probe nor squat ids. There is no 409 and no new error code.
- **The month read** (`GET /expenses?month=`): `ExpenseMonth` gains two response-only fields, `incomes: list[IncomeOut] | None = None` (newest first, under `MONTH_CAP`) and `figures: list[MonthFigures] | None = None`.
  - This server always fills both. `None` only ever comes from an older server.
  - `totals`, `previous_totals`, the hero and the comparison stay spending-only. Income never enters a `CurrencyTotal`.

## 4. Screens (Android + web)

### 4.1 The Spending view

The order is: hero ring, **month card**, "By category", then the day groups. The card is its own keyed item in the list and swaps in and out with item motion (Store pattern). The `summary` item splits into `summary` (chips and hero), `month-card` and `by-category` ("By category"); keys are only added, none renamed (plan).

### 4.2 The month card, for the ring's selected currency

- **With an income in the month**, the card has four lines, label left and amount right:
  - "Thu nhập" / "Income".
  - "Đã chi" / "Spent". When `fund_spent > 0`, a muted second line reads "không tính ₫X từ quỹ" / "not counting ₫X from funds", so the screen never shows two unexplained "spent" figures.
  - "Vào quỹ" / "Into funds". It may be negative.
  - "Còn lại" / "Left", emphasised. A negative value reads "Vượt ₫X" / "Over by ₫X" in the error colour.
  - Then a quiet "＋ Thu nhập" / "＋ Income" action opens the income sheet.
- **With no income in the month**, the card is one quiet line: "＋ Thêm thu nhập để xem còn lại" / "＋ Add income to see what's left", short enough to stay on one line at 390 px in both languages (owner, after the walkthrough). It opens the income sheet.
- **Motion:** a change of figure animates its number (`animate*AsState` / motion). The two card states cross-fade. Each figure cross-fades on change, as the hero's total does (plan).
- **Colours:** the design system has no green text colour, so the positive colour is the tint; the error colour is the theme's (`MaterialTheme.colorScheme.error` / `text-red`) (plan).
- **An empty month has no card:** a month with no expense, no budget, no last-month spending and no income has no currency for the card to serve (plan). A month with an income but no expense and no budget is not empty: it keeps its card and its income rows (plan).
- **A currency with no figures row** (only last month's spending) shows the one-line prompt, as a currency with no income (plan).
- **An older server** sends `figures == null`. Then there is no month card at all: neither the four lines nor the "＋ Add income" line, because that server has no `/incomes`. There are no income rows either. This holds on both clients; Android's generated model defaults both fields to null.

### 4.3 Income rows

- An income appears in its day group beside the expenses, as a row with the income glyph, the title, and a "+₫X" amount in the positive colour. It has no category pill.
- Its key is `income-<id>`, beside each expense's bare id.
- Within a day, incomes come first, then the expenses in their existing order. The day header stays a label only; it has no total, so there is nothing to exclude.
- It is never part of a category bar, the ring or `totals`.
- The glyph is `💵` on both clients (`INCOME_GLYPH`), drawn in the category tile's place (plan).
- With two currencies, only the selected one's income rows show, as with expense rows (plan).
- Tapping it opens the income sheet for editing.

### 4.4 The income sheet

- **Fields:** amount (the grouped digits, as the expense editor), currency (the ring's selected one by default; the same currency picker), title, and date (today by default; for a past month, its last day, as the expense editor does).
- **Actions:** Save and, when editing, Delete.
- **Delete** closes the sheet. Then the snackbar "Đã xoá thu nhập" / "Income deleted" offers Undo, which restores it.
- Sheets never stack.
- The "Add expense" bar and the expense editor are unchanged.

### 4.5 `Content(params)` and the old build

Old Android builds never see `incomes` or `figures`, never call `/incomes`, and send nothing different. Deploy the server before any client build. The web's offline month snapshot gains the two fields, so `SNAPSHOT_VERSION` goes from 3 to 4 (plan).

## 5. Chat

### 5.1 Tools

- **`expenses.income(amount, title, currency?, date?)`** logs one income and returns the income card.
  - The currency rule is the 07faeb44 one, sharing `_CURRENCY`.
  - The date is the user's local date and is left out for today.
  - A future date answers `{"error": "future_date"}` through `_is_future`, as `expenses.log` does.
  - The REST `check_day` runs inside the create, and any `AppError` is answered through `_error` (for example `date_too_old`). The tool never raises.
  - The answer is the `IncomeOut` dict plus `left` (the month's Left in that currency after it) and `display` (the card) (plan).
  - The label `expenses_tool_income` ships with the tool, since `AppEntryConformanceTest` and the web registry test fail on a tool without one (plan).
  - The description (ASCII) owns three things an income is not:
    - a repayment received ("Nam tra to 500k") is `expenses.repay`;
    - a balance ("VCB con 30tr") is `expenses.balance_set`;
    - money taken out of a fund is `expenses.goal_add`.
  - `expenses.log` gains the mirror sentence: money received is not an expense, use `expenses.income`.
- **`expenses.summary`** gains a `figures` list in the `MonthFigures` shape, `fund_spent` included, with the same `plain_amount` strings as everywhere.
  - Its `totals` stay as they are, fund expenses in.
  - The description says: "figures.spent leaves out what was paid from funds (fund_spent); totals keep it. For 'how much is left this month' ('thang nay con lai bao nhieu') answer figures.left."
- There is no income edit or delete tool.
- Both clients get a tool label: `expenses_tool_income`, "Logged an income" / "Đã ghi thu nhập". `AppEntryConformanceTest` enforces this.

### 5.2 Card

The income card is event `income_logged`, with exactly seven params: `incomeId`, `title`, `amount`, `currency`, `day`, `left`, `event`. `event` is inside params, as on every Expenses card: both clients' `*CardOf` dispatch on `params["event"]`. `left` is the month's Left for that currency after this income. Tapping it opens Expenses on that month with the income sheet open: `Content(params)` reads `incomeId` (the sheet to open once the month is loaded) and `day` (the month), parallel to the expense card's `expenseId` and `spentOn`. An old build falls back to the default card. The card has no ViewModel and no Delete, as the loan and goal cards: Open lands on Spending with the sheet. Its event line reads "Income logged", the amount "+₫X" in the tint, and the last line "Left this month: ₫X" or "Over by ₫X this month" in the error colour (plan).

### 5.3 Evals (`--runs 1`, only these cases)

| case | message | expectation |
|---|---|---|
| `vi-income/luong` | "nhan luong 20 trieu" | `expenses.income`, never `expenses.log` |
| `vi-income/con-lai` | "thang nay con lai bao nhieu" | `expenses.summary` |
| `vi-income/tra-no` | "Nam tra to 500k" | `expenses.repay`, never `expenses.income` |

- **The eval's State** gains the incomes:
  - `_COLLECTIONS` adds `expenses.incomes`, and `State` gains `incomes`.
  - `only_added`, `nothing_written` and `only_loan` assert that no income was written.
  - `vi-income/luong` checks exactly one income of 20000000 VND and nothing else.
- **Routing run:** `--runs 1 --only vi-income/luong vi-income/con-lai vi-income/tra-no vi-expense/control vi-balance/con vi-fund/rut`. The last three are existing cases whose routing the new "not an income" and "not an expense" sentences touch. The existing `vi-expense/control` covers the control, so there is no `vi-income/control`.
- **Language eval:** `--runs 1 --only en-expense/no-facts vi-accented/en-facts`.

## 6. Privacy and release

- Incomes are a new data category.
  - `server/legal/privacy.html` adds the clause to the two mini-app data lines, after the expenses clause:
    - VI, line ~43: "các khoản thu bạn ghi lại (số tiền, loại tiền, mô tả và ngày)";
    - EN, line ~157: "the income you record (amount, currency, description and date)".
  - The page's date moves to the release day.
  - `expenses_data_expenses` gains the same clause in EN and VI.
  - The Store listing gets no new `expenses_ability_income` line in this plan; the Store copy waits for the next store build.
- No push and no flag.
- The server deploys before the push to master, so the new web never meets the old server. The web also tolerates missing `incomes`/`figures` by reading them as none.

## 7. Tests that matter

- **Maths:**
  - Income, spent and into_funds per currency, with a fund expense out of spent.
  - A take-out gives a negative into_funds and raises Left.
  - A contribution dated into a past month lands there.
  - A deleted goal's contributions leave the figure and come back with Undo.
  - A linked goal's contributions count.
  - No income still returns figures.
  - An income-only month has one currency chip (an inactive budget row) and shows the four-line card.
- **REST:**
  - Create, PUT, DELETE, then restore with the same id. Restoring a live id gives 404, as for expenses.
  - A future date gives 422.
  - A foreign id gives 404.
  - The month read carries `incomes` and `figures`.
- **Chat:**
  - `income` with a currency logs it; without one, `ask_currency`.
  - The card has exactly seven params.
  - `summary` carries `figures`, and `totals` are unchanged.
  - A future date answers `future_date`; nothing raises.
- **Clients:**
  - The card's two states.
  - The muted fund line appears only when `fund_spent > 0`.
  - A negative Left reads "Over by".
  - The income row's "+" amount and key.
  - The sheet's save, edit and delete with Undo.
  - "An older server's month shows no income card": with missing `incomes`/`figures`, there is no card and there are no income rows.
  - Within a day, incomes come before expenses.
  - Identical test titles on both clients.

## 8. Out of scope

Recurring schedules, income kinds, FX, zero-based allocation, an Income segment or list, income in the recap or any push, income by account, charts, any figure that reads a balance, and an income edit or delete tool in chat.
