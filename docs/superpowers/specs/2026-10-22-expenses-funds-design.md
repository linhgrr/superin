# Expenses Phase 3: Funds and savings goals — Design

**Status:** decided on 2026-10-22 by Fable, standing in for the owner. The owner asked for this in Vietnamese: "Bắt đầu Phase 3 (quỹ & mục tiêu tiết kiệm), Fable thay tớ ở các cổng review" ("Start Phase 3, funds and savings goals, with Fable in my place at the review gates"). The questions and answers are in `.superpowers/brainstorm/phase3-questions.md` and `phase3-answers.md`; this spec writes them down. Fable reviewed the written spec the same day, and its 8 changes are applied here. The roadmap is in `2026-10-20-expenses-budget-design.md`. Phase 2 is `2026-10-21-expenses-assets-design.md`, and both of its plans are live.

**Goal:** Expenses answers a third question: "what am I saving for, and am I on track?" The user creates a fund ("Quỹ"), such as Tết, an emergency fund or a laptop. Each fund has a target and, optionally, a date. Its progress comes from one of two places: an asset account's balance, or money the user records going in and out. A dated fund says how much to save each month to make it in time. Plan 2 lets an expense be paid from a fund. That expense then leaves the month's budget alone. This is how the Tết month's budget survives Tết.

**Settled (do not reopen):**
- **One entity.** It is called the goal in code and "Quỹ" / "Funds" on screen. A target is required and a date is optional.
- **Two sources, never mixed.**
  - A **linked** goal's progress is the current balance of one asset account.
  - An **unlinked** goal's progress is the sum of its contributions, each signed + or −. In plan 2, expenses paid from the goal are subtracted as well.
- **Goals never change net worth.** They earmark money the net worth already counts.
- **Reached is derived, never stored.** A goal is reached when its progress ≥ its target. A reached goal whose progress drops goes back to the open list.
- **No new push types.** `LIVE_PUSH_TYPES` is untouched.
- **Balances stay manual**, as in Phase 2. No tool and no expense moves an account's balance.
- **Phase 3 does not compute "Saved".** Phase 4 defines it when it shows it. Phase 3 keeps it computable: contributions are dated, snapshots exist, and expenses carry `fund`.
- **Deleting comes with Undo, and there is no archive.** No chat tool deletes or renames, as in Phase 2.

**Plans:** two. Each is one branch, merged and deployed on its own.
- **Plan 1, funds:** §1.1, §2, §3, §4 (without §4.5), §5 (without the `fund` param), and §6.
- **Plan 2, spending from a fund:** §1.2, the `fund` parts of §2, §4.5 and §5, and the budget exclusion.

The Phase 1, wave-2 and Phase 2 conventions all apply unchanged:
- local dates;
- money as decimal strings, through `Money` and `Amount`;
- `AppError("expenses_…")`, with strings in `values/`, `values-vi/` and both clients' `EXPENSES_MESSAGES`;
- PUT for a whole edit;
- the restore shape (restore takes exactly what DELETE returned);
- sheets never stack;
- Delete closes the sheet before the screen's snackbar offers Undo;
- the codegen rule: a model used as both request and response has no defaulted fields;
- every write's date passes `check_day`;
- in-screen segments follow the Store pattern;
- every state change animates.

## 1. Data

### 1.1 `expenses.goals` (plan 1)

| field | type | notes |
|---|---|---|
| `user_id` | str | |
| `name` | str 1..40, trimmed | names need not be unique |
| `emoji` | one grapheme \| None | None draws 🎯 |
| `currency` | ISO 4217 | fixed at creation |
| `target` | Amount (> 0) | |
| `due` | date \| None | any date, past ones included |
| `account_id` | str \| None | the linked account; None means unlinked |
| `contributions` | `[{amount: SignedAmount, date: Day, note: str ≤ 100 \| None}]` | kept when linked, ignored while linked |
| `created_at` | UtcMillis | |

- **`SignedAmount`:** a non-zero decimal whose absolute value fits `Amount`'s digits.
- **Linking rules:**
  - An `account_id` must name one of this user's **asset** accounts, in the goal's **currency**, when it is written. Anything else returns 422 `expenses_goal_account`.
  - Two goals may link the same account. Both then read its full balance, and this is not checked.
- **Read-time resolution** (Q11). A linked account that has since been deleted, has become a debt, or no longer matches the currency resolves as **unlinked**: progress is Σ contributions. **(plan 1)** `GoalOut.account_id` is then null, so the sheet opens that fund as "Tự ghi" ("Manual"), and Save clears the dead link. "Không có" ("None") remains only the due row's word. A restore whose account is gone brings the fund back unlinked.
  - **(plan 1)** Save on an unchanged fund sends nothing, so a dead link stays stored until the fund is next edited; it reads as unlinked meanwhile, and an account Undo relinks it.
  - **(plan 1)** Linked means resolved: `/add`'s 409 `expenses_goal_linked` and `goal_add`'s `linked_goal` apply only while the account resolves, so a goal whose account is gone takes contributions.
  - Deleting an account writes nothing to goals, so the account's Undo relinks them for free.
- **Overdraw:** a write whose final Σ contributions is below 0 returns 422 `expenses_goal_overdrawn`. Only the final sum counts, so a withdrawal dated before a deposit that was logged later is accepted. The sheet's Save check uses the same final sum. Plan 2's expenses are not checked (§2).
- **Caps:**
  - 20 goals per user. One more returns 409 `expenses_goal_limit`; a restore is counted too.
  - 500 contributions per goal (`CONTRIBUTION_CAP`). One more returns 409 `expenses_contributions_full`. The cap also bounds the restore body.
- **Index:** `(user_id, created_at)`.

### 1.2 `Expense.fund` (plan 2)
- `fund: str | None` names a goal id. On a write it must be one of this user's goals, in the expense's currency; anything else returns 422 `expenses_bad_fund`.
  - A linked goal may be a fund too. The expense leaves the budget, and the goal's progress stays the account's balance, because balances are manual.
  - **(plan 2)** A fund is checked only when it changes: on a POST that names one, on a PATCH that names a different one, and on a PATCH that changes the currency of an expense that keeps one. A fund the expense already had is never checked again, so a deleted goal's expenses stay editable. A currency change that keeps a deleted or foreign fund returns 422; the clients drop the fund when the currency changes.
  - **(plan 2)** Restore takes exactly what DELETE returned and does not check `fund`, so a deleted goal's expense comes back still excluded. `expenses.update` (chat) has no `fund`; a currency change on a fund expense through it answers `bad_fund`.
- **Deleting the goal** leaves its expenses' `fund` in place. They stay out of the budget, and their label falls back to "từ quỹ" ("from a fund") with no name. February's budget history never changes.
- **Old clients.** Expenses are edited by PATCH with `ExpenseUpdate`, where `None` means "leave it alone".
  - **(plan 2)** The "PUT" that omits `fund` is this PATCH: expenses are edited by PATCH with `ExpenseUpdate`, never PUT.
  - `ExpenseUpdate.fund` is `str | None = None`.
  - **(plan 2)** `fund` is required in the published schema of `ExpenseIn` and `ExpenseUpdate` and defaulted in the model (`json_schema_extra`). Generated clients must always send it, `null` included, because kotlinx leaves a defaulted `null` out of a body and could never clear a fund. An old build, which never sends `fund`, still passes.
  - `update_expense` writes `fund` whenever the field is in `body.model_fields_set`, `null` included. It is the only field whose explicit `null` is applied. An omitted `fund` is kept, so a Play build that predates plan 2 cannot wipe it on an edit.
  - `ExpenseIn.fund` is `str | None = None`. The model is request-only, so the default is allowed. An old build's `POST /expenses` and `/restore` still pass, and a restore from an old build comes back without a fund.

## 2. Maths (pure functions in `apps/expenses/service/goals.py`)

- **progress:**
  - **linked**, with the account resolved: the account's `balance`;
  - **unlinked**: Σ contributions, minus Σ the amounts of expenses whose `fund` is this goal (plan 2). It may be negative after plan 2.
  - **(plan 2)** A linked goal that pays for expenses keeps its account's balance as progress: balances are manual, so subtracting the spending again would count it twice.
- **(plan 2) `spent`** = Σ the amounts of the goal's fund expenses in the goal's own currency, over all dates. A negative progress clamps the ratio to 0, and a dated goal's pace grows. The overdraw check (§1.1) stays on Σ contributions only, and `goal_add`'s `goal_overdrawn` still reports Σ contributions as `progress`.
- **reached** = progress ≥ target.
- **ratio** = clamp(progress ÷ target, 0, 1). It drives the bar. The amount shows unclamped.
- **pace** applies to a dated, unreached goal whose `due` ≥ today:
  - `months_left` = (due.year·12 + due.month) − (today.year·12 + today.month) + 1, which counts this month;
  - `per_month` = ⌈(target − progress) ÷ months_left⌉, rounded up to the currency's whole unit.
- **overdue_months** applies to a dated, unreached goal whose `due` < today: max(1, the month difference).
- **(plan 1) Rounding:** the whole unit is 1 in every currency (a đồng, a dollar), so `per_month` rounds up to an integer everywhere. `ratio` floors, not rounds, to 4 places, so a bar never reads full before the goal is reached.
- **Orders** (Q14):
  - **Open goals:** `due` ascending, undated last, ties oldest first.
  - **Reached goals:** newest created first.
- `today` is the client's local today, within ±1 day of the server's UTC date. This is Phase 2's `?today=` rule, and an out-of-range value returns 422 `expenses_bad_day`.

## 3. REST — `/v1/apps/expenses`

- **`GET /goals?today=`** returns `GoalsOut`:
  ```
  GoalsOut {
    goals: [GoalOut],                   # open, then reached (§2 orders)
    accounts: [AccountOut],             # this user's asset accounts in every currency, for the link picker; the sheet filters them to the goal's currency
  }
  GoalOut {
    id, name, emoji, currency, target, due, account_id,   # account_id is null when it does not resolve (§1.1)
    account_name: str | null,
    contributions: [{amount, date, note}],                # date order
    progress, ratio, reached,
    pace: {per_month, months_left} | null,
    overdue_months: int | null,
    spent,                                                # (plan 2) required and declared last (§4.5)
  }
  ```
  **(plan 2)** `GoalOut.spent` is required, not defaulted, because `GoalOut` is inside `GoalDeleted`, the restore body; a restore ignores it, as it is derived.
  `ratio` is a decimal string with 4 places, which the clients only draw.
- **`POST /goals`** takes `GoalIn {name, emoji, currency, target, due, account_id, contributions}` and returns 201 `GoalOut`. Every field is required, as with `LoanIn`.
- **`PUT /goals/{id}`** takes a whole `GoalIn`.
  - Changing `currency` returns 422 `expenses_goal_currency`.
  - Linking or unlinking keeps the contributions (Q15).
- **`POST /goals/{id}/add`** takes `AddIn {amount: SignedAmount, date, note}` and returns `GoalOut`.
  - It is the screen's "＋ Nạp / − Rút" ("＋ Add / − Take out") and the chat tool's write. **(plan 1)** In plan 1 only the chat tool writes through it; the sheet saves with PUT (§4.3).
  - A linked goal returns 409 `expenses_goal_linked`.
- **`DELETE /goals/{id}`** returns `GoalDeleted {id, goal: GoalOut, created_at}`.
- **`POST /goals/{id}/restore`** takes exactly what DELETE returned.
  - **(plan 1)** A link that no longer resolves is dropped, and the fund comes back unlinked. A malformed goal returns 404 `expenses_not_found` without spending the Undo, and an overdrawn one returns 422.
- **(plan 1)** A write's `GoalOut` (POST, PUT, `/add`, DELETE, restore) carries no `?today=`, so it dates its pace by the server's UTC day. The clients reload `GET /goals?today=` after every write and never read a write's figures.
- An unknown id, or another user's, returns 404 `expenses_not_found`.
- **Plan 2:** `ExpenseIn` and `ExpenseOut` gain `fund`, and `ExpenseOut` also gains `fund_name: str | null`. The month view's per-currency budget figures exclude fund expenses (§4.5).
  - **(plan 2)** `ExpenseMonth.funds: [FundOption{id, name, emoji, currency}]` lists every goal, oldest first, reached ones included, for the editor's chips. It is `list | None = None`, as `ExpenseOut.fund` and `fund_name` are `str | None = None`, all response-only, so a client meeting an older server reads none.
  - **(plan 2)** `CurrencyBudget.previous_spent: dict[str, Money] | None = None` is last month's budgeted spending per category, only categories above 0. It is response-only and this server always sends it. Tool answers do not carry it.

## 4. Screens (Android + web)

### 4.1 The switch
The switch becomes three segments: **"Chi tiêu | Tài sản | Quỹ"** / **"Spending | Assets | Funds"**.
- It follows the Store pattern: the title and the switch are fixed items, the rows are keyed, and nothing slides as a page.
- `view=funds` opens the Funds view, and nothing about the choice is remembered.
- The accessory follows the view. On Funds it reads "Quỹ mới" ("New fund") and opens the goal sheet.

### 4.2 The Funds view, top to bottom
- **There are no currency chips** (Q13). Every goal is listed, each in its own currency.
- **One row per open goal**, keyed `goal-<id>`. A row shows:
  - the emoji tile;
  - the name;
  - `formatMoney(progress) / formatMoney(target)`, through the existing formatter on both clients;
  - a progress bar that animates to `ratio`;
  - one line, which is one of:
    - the pace: "Để dành 1.334.000 ₫/tháng là kịp 6 thg 2" ("Save ₫1,334,000 a month to make it by Feb 6");
    - "Quá hạn N tháng" ("N months overdue"), shown in the error colour;
    - for an undated goal, "Đã được 20%" ("20% there").
  - For a linked goal, a small line "Gắn với VCB Tiết kiệm" ("Linked to VCB Savings"). The sheet's toggle option keeps the wording "Theo tài khoản" ("From an account").
- **"＋ Quỹ mới"** ("＋ New fund") ends the open rows.
- **"Đã đạt (N)"** ("Reached (N)") follows, collapsed. It opens like the loans' "Đã xong" ("Done") group. A reached row shows "Đã đạt ✓" ("Reached ✓") and its amount, without a pace line.
- **Empty state:** "Tạo quỹ đầu tiên" ("Make your first fund"), with the "🧧 Tết" chip (§4.3) and "Quỹ khác" ("Another fund").
- **(plan 1) Rows and reloads:**
  - The open rows have no section header.
  - A bar is the tint colour, turns red while overdue, and is full once reached.
  - The pace date shows its year only when it is more than 12 months away.
  - Funds reloads quietly each time it is shown, because a balance changed elsewhere moves a linked fund.
  - The empty state's "🧧 Tết" button opens the sheet already filled, as a clean sheet.
  - "Quỹ khác" ("Another fund") opens a blank sheet. After 2036 the "🧧 Tết" button is hidden, as the chip is.

### 4.3 Goal sheet
- **Fields:**
  - name, with the **"🧧 Tết" suggestion chip** while the name is empty on a new goal (Q17). It fills the name "Tết", the emoji 🧧, and `due` = the next Tết date after today, from a static table shared by both clients:
    `2027-02-06, 2028-01-26, 2029-02-13, 2030-02-02, 2031-01-23, 2032-02-11, 2033-01-31, 2034-02-19, 2035-02-08, 2036-01-28`.
    The plan checks this table against the Vietnamese calendar. After 2036 the chip is hidden (`ponytail:`). **(plan 1)** 2030 is 2 February: in Vietnam (UTC+7) that is the day of the new moon, so the date differs from the Chinese 3 February. This was checked with Hồ Ngọc Đức's algorithm. **(plan 1)** "The next Tết" is the first table date strictly after today: on Tết itself the chip offers next year's.
  - emoji;
  - currency, on create only;
  - target;
  - due, which reads "Không có" ("None") with a remove control, as the loan sheet does;
  - **source**, a two-option toggle: "Tự ghi" / "Theo tài khoản" ("Manual" / "From an account"). "Theo tài khoản" shows an account row that picks one of `accounts` in the goal's currency. With none to pick, the row reads "Chưa có tài khoản tài sản" ("No asset account yet") and is disabled.
- **Contribution rows, under "Tự ghi" only.** Each row shows a signed amount, a date and a remove control. Below them are "＋ Nạp" ("＋ Add") and "− Rút" ("− Take out"), each of which adds a row dated today. Rows animate in and out with stable ids, the pattern loans settled.
- **Save** sends PUT of the whole goal, or POST for a new one. Save is disabled, with the reason shown, while the rows would overdraw.
- **(plan 1) Row and write details:**
  - A contribution row is typed as a positive amount. The "＋ Nạp" ("＋ Add") or "− Rút" ("− Take out") button that added the row sets its sign.
  - The sheet has no note field. A note written from chat is kept through an edit.
  - Saving goes through PUT of the whole goal. `/add` is the chat tool's write path (§3).
- **Delete** confirms, then closes the sheet, and the snackbar offers Undo.

### 4.4 `Content(params)`
- `view=funds` opens Funds.
- `goal=<id>` also opens that goal's sheet once the goal is loaded. A goal that is gone is ignored.
- The goal card's own params open it too: an `event` of `goal_created` or `goal_added`, with `goalId`.

### 4.5 Spending from a fund (plan 2)
- **Expense editor:** a "Từ quỹ" ("From a fund") row, shown when the user has any goal in the expense's currency, reached ones included. A reached Tết fund is exactly the one the user spends from. The row picks one, or "Không" ("None").
- **Spending list:** a fund expense shows a small "từ quỹ Tết" ("from the Tết fund") line, or "từ quỹ" when its goal is gone.
- **Budget figures** leave fund expenses out:
  - the ring's spent and left;
  - the per-category bars;
  - the pace;
  - the trigger's 80%, 100% and pace pushes.

  The month's **total spent** and the category list still include them.
- **(plan 2) What the budget leaves out.** Budget figures are `CurrencyBudget`'s `total_spent`, `remaining`, the rows' `spent` and `projected`, `daily_left`, `pace`, `suggested` and `previous_spent`; all of them, and the budget trigger, count a fund expense as 0. `suggested` is included so a Tết month never suggests a Tết-sized budget for March. `ExpenseMonth.totals` and `previous_totals` keep fund expenses, and so do the weekly recap's week sums (its nearest category and per-day figure are the budget's and leave them out).
- **(plan 2) The budget editor's per-row hint is a budget figure.** It reads `previous_spent`, not `previous_totals`, so a Tết month does not show "Spent ₫1,700,000 in February" over a field prefilled with the budgeted 200,000. Both clients' `BudgetEditor` drop their `previous` parameter.
- **(plan 2) The fund row is a chip row.** Label "Từ quỹ", then a "Không" chip, then one chip per fund in the expense's currency (emoji, else 🎯, and name), as the category chips are. It shows while the user has a fund in that currency or the expense names one, and animates open and closed. A fund whose goal is gone shows as a selected "Quỹ đã xoá" ("Deleted fund") chip until another is picked. Changing the currency keeps the fund only if the new currency's funds include it. The web editor's chip copies that are leaving are inert.
- **(plan 2) Spending reloads quietly each time it shows again**, on recreation too, as Funds does: a fund made, renamed or deleted there reaches the chips and the rows' marks. It does nothing before the first load or while a load is in flight.
- **(plan 2) The row's mark** is a third line under the category, body-small, in the tint, and it opens and closes when a reload adds or drops it.
- **(plan 2) The sheet's spent line shows only when `spent` > 0**, in either source, and opens and closes with the sheet's rows.
- **The goal's sheet:** plan 2 adds `GoalOut.spent: Money`, the sum of the goal's fund expenses. The sheet shows it as one line under the contributions: "Đã chi từ quỹ 1.500.000 ₫" ("Spent from this fund ₫1,500,000"). There is no per-expense list.

### 4.6 Motion (owner rule)
The following animate:
- the three-way segment;
- the progress bars, from 0 on first show and to the new value after a write;
- rows entering and leaving, with `animateItem` on Android and `ViewItem` on web;
- the "Đã đạt" ("Reached") group;
- the source toggle's account row;
- contribution rows.

## 5. Chat

### 5.1 Tools
Tool descriptions are ASCII, as before.
- **`expenses.goal_create(name, target, currency?, due?, account_id?)`**
  - Use it only when the user asked for a fund, or agreed to one you proposed.
  - The currency follows `expenses.log`'s rule.
  - A name that already exists, compared through the SDK `fold`, returns `exists("fund", <the compact goal>)` before any currency check; the model offers `goal_update` instead. *(Amended 2026-10-23, tool contract v2 §3.3: it was `goal_exists`.)*
  - `account_id` is an asset account's id from `expenses.accounts`. A miss returns `not_found("account", every asset account)`, whose hint says only an asset account can back a fund. With an account and no `currency`, the fund takes the account's currency. *(Amended 2026-10-23, tool contract v2 §2.2: it was a name matched like `balance_set`'s.)*
- **`expenses.goal_add(goal_id, amount, date?, note?)`**
  - A positive amount puts money in and a negative one takes it out.
  - `goal_id` is the fund's id from `expenses.goals`; the model matches the user's words to a fund name itself. *(Amended 2026-10-23, tool contract v2 §2.3: it was the fund's name or id, matched after `plain()`.)*
  - Errors:
    - `not_found("fund", every fund)`, in any currency;
    - `linked_goal`, naming `expenses.balance_set` (Q18);
    - `goal_overdrawn`.
- **`expenses.goal_update(goal_id, target?, due?, clear_due)`** changes a fund's target or due date; it has no rename or delete. `goal_id` is as `goal_add`'s. Errors: `not_found`, `nothing_to_update`, `due_conflict` (`due` with `clear_due`), `goal_account` (the link is gone or changed).
- **`expenses.goals()`** is read-only. It returns each goal's name, currency, progress, target, due, pace and reached.
- **(plan 1) Compact answers:** all four tools answer a goal as `id, name, currency, progress, target, due, pace, overdue_months, reached, account`, never the contributions list, which can run to 500.
- **Plan 2:** `expenses.log` gains `fund_id?`, the fund's id as `goal_add` takes it (amended 2026-10-23).
  - It covers "mua đồ Tết 1tr5 từ quỹ Tết" ("bought ₫1.5M of Tết things from the Tết fund").
  - A fund id that is no fund returns `not_found("fund", every fund)` and the expense is not logged. The model picks one or asks.
  - **(plan 2; amended 2026-10-23)** No currency pre-filter: a fund in another currency resolves, then the REST create's check answers `bad_fund` and nothing is logged. `_NOT_A_FUND` says money spent from a fund is an expense with `fund_id`, and `goal_add`'s description says spending is not taking money out. `expenses.update` has no `fund`.
  - **(plan 2)** Expense rows (`log`, `list`, `update`) gain `fund` and `fund_name`. `_goal_row` is unchanged and stays compact, so it gains no `spent`.
- **(plan 2) The expense card** is unchanged in its 10 params and both clients' parse. A fund expense's card sends `monthLimit: ""`, so it has no limit line, and its `monthTotal` is the category's whole month. Any other expense reads the budget's figure (fund expenses left out) only against an active limit; with no active budget it reads the category's whole month, as the list shows it, with no limit line.

### 5.2 Card
The **goal card** has the events `goal_created` and `goal_added` (money moved, or a target or due edit), and exactly 8 params:
`goalId, name, emoji, progress, target, currency, due, event`.
- `emoji` and `due` are `""` when absent, as the loan card's `due` is, so all 8 keys are always present.
- It shows the name, "X / Y", and a bar.
- Open goes to `view=funds&goal=<id>`.
- Old clients show `DefaultChatCard`.

### 5.3 Evals
Following the owner's frugal-eval rule, run `--runs 1` and use `--only` for the cases that changed.
- **Plan 1** adds these routing cases:
  - "de danh 2tr cho quy Tet" ("put 2M aside for the Tết fund") → `goal_add(+2000000)`;
  - "rut 500k tu quy khan cap" ("take 500k out of the emergency fund") → `goal_add(-500000)`;
  - "tiet kiem duoc bao nhieu roi" ("how much have I saved so far") → `goals`;
  - "tao quy mua laptop 20tr" ("make a fund for a 20M laptop") → `goal_create`.

  Each case also checks that no expense was logged.
- **Plan 2** adds:
  - "mua do Tet 1tr5 tu quy Tet" ("bought 1.5M of Tết things from the Tết fund") → `log(fund=…)`;
  - a control, "mua do Tet 1tr5" with no fund named → `log` without `fund`.
  - **(plan 2)** The two cases are `vi-fund/chi-tu-quy` and `vi-fund/chi-control`. `vi-fund/de-danh` and `vi-fund/rut` rerun too, because plan 2 edits the descriptions they route on. All at `--runs 1`.

## 6. Release
- **Privacy page** (`server/legal/privacy.html`, EN + VI, under "Data we collect"): the Expenses line adds "the savings funds you set up and the money you record into them". In VI: "các quỹ tiết kiệm bạn lập và số tiền bạn ghi vào đó". Bump the effective date.
- **`dataUse` line**, as in Phase 2: `expenses_data_assets` gains ", and the funds you save toward". In VI: "…và các quỹ bạn để dành".
  - **(plan 1)** The full strings: EN "The accounts and balances you track, and what you lend and borrow, with the names you give the people involved, and the funds you save toward"; VI "Các tài khoản và số dư bạn theo dõi, cùng những khoản bạn cho vay và đi vay, với tên bạn đặt cho người liên quan, và các quỹ bạn để dành".
- **No new push types.** No tag and no Play upload without the owner's word. `CUSTOM_CATEGORIES` and `LIVE_PUSH_TYPES` are untouched.
- **Old Android builds** never call `/goals` and ignore unknown `ExpenseOut` keys. Plan 2's omit-keeps rule (§1.2) protects their edits.

## 7. Tests that matter
- **Maths:**
  - progress for linked and unlinked goals;
  - a deleted, now-debt or wrong-currency account resolves as unlinked;
  - ratio is clamped;
  - pace rounding: VND whole units, USD whole dollars;
  - `months_left` counts this month;
  - overdue months;
  - orders;
  - reached flips both ways.
- **REST:**
  - every error code in §1 and §3;
  - restore of a tampered body returns 404;
  - the caps;
  - the account link check;
  - currency change returns 422;
  - contributions survive a link and an unlink.
- **Plan 2:**
  - budget spent excludes fund expenses while the month total keeps them;
  - the triggers' warnings ignore fund expenses;
  - a PATCH that omits `fund` keeps it, and an explicit `null` clears it (plan 2: the "PUT" of the first draft is the PATCH, §1.2);
  - goal progress subtracts fund expenses;
  - a deleted goal's expenses stay excluded.
- **Clients:**
  - row order;
  - the pace line;
  - the Tết chip's next date;
  - the source toggle;
  - overdraw disables Save;
  - Store-pattern keys;
  - the card parse;
  - `Content` params.
- **Device** (EN + VI, Android + web): create a Tết fund from the chip, add and take out money, link a fund to an account, and see a fund reached. For plan 2, log a fund expense and see the budget ring unchanged.

## 8. Out of scope
- interest and yield;
- automatic monthly transfers;
- shared goals;
- splitting one account across goals;
- FX;
- reordering;
- archiving;
- per-goal charts;
- a Funds hero figure;
- "Saved" figures (Phase 4);
- goal pushes;
- delete and rename tools.
