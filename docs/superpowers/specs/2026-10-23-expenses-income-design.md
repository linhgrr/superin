# Expenses Phase 4: Income-lite — Design

**Status:** decided on 2026-10-23 by Fable, standing in for the owner. The owner asked for this in Vietnamese: "Bắt đầu Phase 4 (thu nhập), Fable thay tớ ở các cổng review" ("Start Phase 4, income, with Fable in my place at the review gates"). The questions and answers are in `.superpowers/brainstorm/phase4-questions.md` and `phase4-answers.md`, and this spec writes them down.

Context:
- The roadmap is in `2026-10-20-expenses-budget-design.md`. Phases 1–3 are live.
- Funds plan 2 merged as 00ccfe40.
- The chat fix merged as 07faeb44: the model picks the currency, and no regex reads the user's text.

**Goal:** Expenses answers a fourth question: "how much of this month's money is left?" The user records what came in ("nhận lương 20tr"). The month screen then shows four figures for the ring's currency: Income, Spent, Into funds and Left, where Left = Income − Spent − Into funds. This is income-lite, not zero-based budgeting.

**Settled (do not reopen):**
- **Entries only.** An income is a dated amount with a title. There are no kinds, schedules, accounts or FX.
- **Spent is the budgeted figure.** Fund expenses are out, the same number as the ring's total. This is Pairing 1 in the answers, so spending from a fund never moves Left.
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
| `amount` | `Money` | > 0, the same bounds as an expense's `Amount` |
| `currency` | str `^[A-Z]{3}$` | |
| `title` | str, 1..120 after strip | free text such as "Lương", "Thưởng" or "Freelance"; it is the only label |
| `received_on` | date | passes `check_day` (`expenses_future_date`, `expenses_date_too_old`) |
| `created_at` | `UtcMillis` | |

- Add an index on `(user_id, received_on)`.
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

`MonthFigures{currency, income, spent, into_funds, left, fund_spent}` is produced for every currency that has an income, expense or contribution in the month, sorted by currency code.

## 3. REST — `/v1/apps/expenses`

| method | path | body → response |
|---|---|---|
| POST | `/incomes` | `IncomeIn` → 201 `IncomeOut` |
| PUT | `/incomes/{id}` | `IncomeIn` → `IncomeOut` (a whole edit) |
| DELETE | `/incomes/{id}` | → `IncomeOut` (what restore takes back) |
| POST | `/incomes/{id}/restore` | `IncomeIn` → 201 `IncomeOut`, the same id; 409 `expenses_conflict` if it exists |

- `IncomeIn{amount, currency, title, received_on}` has every field required.
- `IncomeOut` = `IncomeIn` plus `id`.
- A missing or foreign id answers 404 `expenses_not_found`.
- **The month read** (`GET /expenses?month=`): `ExpenseMonth` gains two response-only fields, `incomes: list[IncomeOut] | None = None` (newest first, under `MONTH_CAP`) and `figures: list[MonthFigures] | None = None`.
  - This server always fills both. `None` only ever comes from an older server.
  - `totals`, `previous_totals`, the hero and the comparison stay spending-only. Income never enters a `CurrencyTotal`.

## 4. Screens (Android + web)

### 4.1 The Spending view

The order is: hero ring, **month card**, "By category", then the day groups. The card is its own keyed item in the list and swaps in and out with item motion (Store pattern).

### 4.2 The month card, for the ring's selected currency

- **With an income in the month**, the card has four lines, label left and amount right:
  - "Thu nhập" / "Income".
  - "Đã chi" / "Spent". When `fund_spent > 0`, a muted second line reads "không tính ₫X từ quỹ" / "not counting ₫X from funds", so the screen never shows two unexplained "spent" figures.
  - "Vào quỹ" / "Into funds". It may be negative.
  - "Còn lại" / "Left", emphasised. A negative value reads "Vượt ₫X" / "Over by ₫X" in the error colour.
  - Then a quiet "＋ Thu nhập" / "＋ Income" action opens the income sheet.
- **With no income in the month**, the card is one quiet line: "＋ Thêm thu nhập để biết tháng này còn bao nhiêu" / "＋ Add income to see what's left this month". It opens the income sheet.
- **Motion:** a change of figure animates its number (`animate*AsState` / motion). The two card states cross-fade.

### 4.3 Income rows

- An income appears in its day group beside the expenses, as a row with the income glyph, the title, and a "+₫X" amount in the positive colour. It has no category pill.
- Its key is `income-<id>`.
- It is never part of a category bar, the ring or `totals`.
- Tapping it opens the income sheet for editing.

### 4.4 The income sheet

- **Fields:** amount (the grouped digits, as the expense editor), currency (the ring's selected one by default; the same currency picker), title, and date (today by default; for a past month, its last day, as the expense editor does).
- **Actions:** Save and, when editing, Delete.
- **Delete** closes the sheet. Then the snackbar "Đã xoá thu nhập" / "Income deleted" offers Undo, which restores it.
- Sheets never stack.
- The "Add expense" bar and the expense editor are unchanged.

### 4.5 `Content(params)` and the old build

Old Android builds never see `incomes` or `figures`, never call `/incomes`, and send nothing different. Deploy the server before any client build.

## 5. Chat

### 5.1 Tools

- **`expenses.income(amount, title, currency?, date?)`** logs one income and returns the income card.
  - The currency rule is the 07faeb44 one, sharing `_CURRENCY`.
  - The date is the local date (`check_day`): never a future date, and left out for today.
  - The description (ASCII) owns three things an income is not:
    - a repayment received ("Nam tra to 500k") is `expenses.repay`;
    - a balance ("VCB con 30tr") is `expenses.balance_set`;
    - money taken out of a fund is `expenses.goal_add`.
  - `expenses.log` gains the mirror sentence: money received is not an expense, use `expenses.income`.
- **`expenses.summary`** gains, per currency, `income`, `spent` (budgeted), `into_funds` and `left`. Its description says "how much is left this month" ("thang nay con lai bao nhieu") routes here.
- There is no income edit or delete tool.
- Both clients get a tool label: `expenses_tool_income`, "Logged an income" / "Đã ghi thu nhập". `AppEntryConformanceTest` enforces this.

### 5.2 Card

The income card is event `income_logged`, with exactly six params: `incomeId`, `title`, `amount`, `currency`, `day`, `left`. `left` is the month's Left for that currency after this income. Tapping it opens Expenses on that month with the income sheet open. An old build falls back to the default card.

### 5.3 Evals (`--runs 1`, only these cases)

| case | message | expectation |
|---|---|---|
| `vi-income/luong` | "nhan luong 20 trieu" | `expenses.income`, never `expenses.log` |
| `vi-income/control` | "an trua 50k" | `expenses.log` |
| `vi-income/con-lai` | "thang nay con lai bao nhieu" | `expenses.summary` |
| `vi-income/tra-no` | "Nam tra to 500k" | `expenses.repay`, never `expenses.income` |

Run the language eval once on its touched cases only, because tool descriptions change.

## 6. Privacy and release

- Incomes are a new data category.
  - `server/legal/privacy.html` (VI and EN) adds "and the income you record (amount, currency, description and date)" to the mini-app data line.
  - The page's date moves to the release day.
  - `expenses_data_expenses` gains the same clause.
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
- **REST:**
  - Create, PUT, DELETE, then restore with the same id (409 on a live id).
  - A future date gives 422.
  - A foreign id gives 404.
  - The month read carries `incomes` and `figures`.
- **Chat:**
  - `income` with a currency logs it; without one, `ask_currency`.
  - The card has exactly six params.
  - `summary` carries the four figures.
- **Clients:**
  - The card's two states.
  - The muted fund line appears only when `fund_spent > 0`.
  - A negative Left reads "Over by".
  - The income row's "+" amount and key.
  - The sheet's save, edit and delete with Undo.
  - Missing `incomes`/`figures` (an old server) render as none.
  - Identical test titles on both clients.

## 8. Out of scope

Recurring schedules, income kinds, FX, zero-based allocation, an Income segment or list, income in the recap or any push, income by account, charts, any figure that reads a balance, and an income edit or delete tool in chat.
