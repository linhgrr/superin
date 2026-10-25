# Expenses Phase 2: Assets, debts, and lending — Design

> Tool contracts here (unknown_*/ambiguous_* errors, name-or-id arguments) are superseded by docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md.

**Status:** decided on 2026-10-21 by Fable, standing in for the owner, who delegated every
approval gate of the Expenses roadmap. The questions and the answers are in
`.superpowers/brainstorm/phase2-questions.md` and in this session's ledger. Fable reviewed
the written spec the same day; its 17 changes are applied here. Plan 1
(`docs/superpowers/plans/2026-10-21-expenses-accounts.md`) settled 11 gaps; they are amended in
place and marked "(plan 1)". Plan 1 is merged (`b0cddff7`). Plan 2
(`docs/superpowers/plans/2026-10-22-expenses-loans.md`) settled 11 more, marked "(plan 2)" in
the same way. The roadmap is in
`2026-10-20-expenses-budget-design.md`: Phase 2 assets and debts, then Phase 3 funds and goals,
then Phase 4 income-lite.

**Goal:** Expenses also answers "what do I have and what do I owe". The user keeps their
accounts' balances by hand, sees their net worth and how it moved over 12 months, and
tracks money lent to people and borrowed from them, with a nudge on the due date. All of
this works from chat and from the screen, on Android and web.

**Settled (do not reopen):**
- **Where it lives.** Assets live inside Expenses, behind a segmented switch under the large
  title: **"Chi tiêu | Tài sản"** in VI and **"Spending | Assets"** in EN. The month capsule and
  the spending chips belong to Spending. Assets has its own currency chips. The screen opens on
  Spending unless `view=assets` is set. Nothing about the choice is remembered.
- **Balances are manual. Nothing moves a balance except the user.** Expenses, loans,
  repayments and chat do not move one, and chat never "helps" by deducting.
- **Per currency, with no FX conversion**, as in Phase 1.
- **History is snapshots:** one per account per local day, and the last write that day wins.
  The trend is 12 month-end points, with the last snapshot carried forward. Open loans are
  part of every point.
- **Lending** keeps a list of repayments. "Remaining" is derived from them, never edited.
- **Due pushes come from a trigger**, not from `ctx.schedule`. They are gated **per push
  type**, because each type depends on a different Android build.
- **Deleting has Undo, and there is no archive.** No chat tool deletes or renames.

**Plans:** two. Each is one branch, and each is merged and deployed on its own.
- **Plan 1 — accounts:** §1, §2, §3, §4.1–4.3, and §5 without loans.
- **Plan 2 — lending:** §1.3, the loan parts of §2–§5, and §6.

The conventions of the Phase 1 spec and the wave-2 spec still apply unless this spec says
otherwise:
- local dates;
- money as decimal strings, using `Money` and `Amount` in `models.py`;
- errors as `AppError("expenses_…")`, with strings in `values/` and `values-vi/` and in both
  clients' `EXPENSES_MESSAGES`;
- PUT, not PATCH, for an edit that may need an explicit `null`;
- the restore shape, where restore takes exactly what DELETE returned;
- sheets never stack, and Delete closes the sheet before the screen's snackbar offers Undo;
- the codegen rule: a model used as both a request and a response has no defaulted fields.

## 1. Data

`apps/expenses/app.toml` `collections` adds `expenses.accounts` and `expenses.snapshots` in plan 1,
and `expenses.loans` in plan 2. Account erasure walks this list (`server/loader.py`).

### 1.1 `expenses.accounts` (plan 1)

| field | type | notes |
|---|---|---|
| `user_id` | str | scoped by `ctx.repo` |
| `name` | str 1..40, trimmed | required |
| `emoji` | str 1..16 \| None | None means the type's default glyph, drawn by the client |
| `kind` | `asset` \| `debt` | a pattern-checked string on the wire, not an enum (plan 1) |
| `type` | see below | default glyph only; also helps the chat tool guess the kind |
| `currency` | ISO 4217 | fixed at creation |
| `balance` | Balance: ≥ 0, ≤ 2 decimals, ≤ 15 digits (13 before the point) | always the value of the latest-dated snapshot; a debt's balance is what is owed |
| `balance_date` | date | the local date of that snapshot |
| `created_at` | UtcMillis | |

- **Types.** For an asset: `cash, bank, ewallet, savings, investment, property, other`. For
  a debt: `credit_card, loan, other`. A type that does not match the kind → 422
  `expenses_bad_account_type`.
  - **(plan 1)** `kind` and `type` are pattern-checked strings, not enums: codegen turns an
    enum into a closed Kotlin enum, which a later type would break on an older build.
    `accounts.check_type` holds the lists.
  - **(plan 1)** The balance bound is wider than an expense's `Amount` (12 digits), so a house
    in VND fits.
  - **(plan 1) Default glyphs** are emoji the clients draw: cash 💵, bank 🏦, ewallet 📱,
    savings 🐷, investment 📈, property 🏠, an asset's other 💼, credit_card 💳, loan 🧾, a
    debt's other 📄. The emoji field's placeholder is the same glyph.
- **Index:** `(user_id, created_at)`. The screen orders assets first, then debts, then by
  `created_at`. There is no `position` and no reorder.
- **Cap:** 30 accounts per user → 409 `expenses_account_limit` (`ponytail:` raise it if
  someone reaches it).
- `balance` stays a stored field. Phase 3 links goals to accounts, so it must not become a
  derived value.

### 1.2 `expenses.snapshots` (plan 1)

| field | type | notes |
|---|---|---|
| `user_id` | str | |
| `account_id` | str | |
| `date` | date | local |
| `balance` | Money ≥ 0 | |

Unique index `(user_id, account_id, date)`. A write for the same day replaces that day's
snapshot.

### 1.3 `expenses.loans` (plan 2)

| field | type | notes |
|---|---|---|
| `user_id` | str | |
| `person` | str 1..60, trimmed | free text; no contacts |
| `direction` | `lent` \| `borrowed` | |
| `amount` | Amount (> 0) | |
| `currency` | ISO 4217 | |
| `date` | date | not in the future (§2) |
| `due` | date \| None | any date |
| `note` | str ≤ 200 \| None | |
| `repayments` | `[{amount: Amount, date}]` | each date ≥ the loan's `date`, and not in the future (§2) |
| `created_at` | UtcMillis | |

- `remaining = amount − Σ repayments`. A sum above `amount` → 422 `expenses_repay_over`.
  `settled` means remaining is 0.
- **Index:** `(user_id, created_at)`. The number of loans is unbounded (`ponytail:`), and
  settled loans stay.
- **(plan 2) Two more errors:**
  - A repayment dated before its loan → 422 `expenses_repay_before_loan`. The rule above names
    no code.
  - A loan holds at most 200 repayments (`REPAYMENT_CAP`, `ponytail:`), and one more → 409
    `expenses_repayments_full`. The cap bounds the restore body, which is the client's word,
    as plan 1's `SNAPSHOT_CAP` does.
  - Every date a loan write carries (the loan's `date`, each repayment's, `RepayIn.date`)
    goes through plan 1's `check_day`, so a day before 2000-01-01 is 422
    `expenses_date_too_old` too. `direction` is a pattern-checked string, as `kind` is.

## 2. Maths (pure functions in `apps/expenses/service/ledger.py`)

Every number is computed by the server. Clients only draw, as in Phase 1.

- **Account value at date D:** the latest snapshot dated ≤ D. An account with no snapshot by
  D does not count.
- **Loan remaining at date D:** for a loan dated ≤ D, `amount − Σ repayments dated ≤ D`.
  Lent remaining counts as an asset, borrowed remaining as a debt. (Plan 2. Until then the
  loan term is 0.)
- **Net at date D, per currency:** Σ asset values + Σ lent remaining − Σ debt values −
  Σ borrowed remaining. It may be negative.
- **Today's figures:**
  - `assets_total` = asset balances + lent remaining;
  - `debts_total` = debt balances + borrowed remaining;
  - `net` = `assets_total − debts_total`.
- **Months:** 12 points, for months M−11..M, where M is the month of `today`. Each point is
  the net at that month's last day, or at today for M. A point is `null` while nothing in
  that currency has a snapshot (or, in plan 2, a loan) dated by then. The line is empty
  there, not zero.
- **`change_vs_last_month`:** `net − net at the last day of M−1`. It is absent when that
  point is `null`.
- **"Not in the future", for every write:** a date later than server UTC today + 1 day → 422
  `expenses_future_date`. This applies to a balance's `as_of`, a loan's `date` and a repayment's
  `date` alike. Writes carry no `today` parameter.
- **The as-of rule for a balance write at date A:**
  - Upsert the snapshot for (account, A).
  - If A ≥ `balance_date`, then `balance` and `balance_date` take the new value and A.
    Otherwise only that past day changes.

## 3. REST — `/v1/apps/expenses` (plan 1, with loans in plan 2)

- **`GET /assets?currency=&today=`** returns `AssetsOut` in one request.
  - `today` is optional. It must be within ±1 day of server UTC, else 422 `expenses_bad_day`.
  - The response:
    ```
    AssetsOut {
      currencies: [str],          # every currency with an account or any loan (settled ones too); most rows first, then A–Z
      currency: str | null,       # the requested one if listed, else currencies[0]; null when there is none
      net, assets_total, debts_total,
      change_vs_last_month: Money | null,
      months: [{month: "YYYY-MM", net: Money | null}],   # 12, oldest first
      accounts: [AccountOut],     # this currency
      loans: [LoanOut],           # plan 2: this currency, open then settled
      people: [str]               # plan 2: distinct person names from all of this user's loans, for autocomplete
    }
    AccountOut { id, name, emoji, kind, type, currency, balance, balance_date }
    ```
- **`POST /accounts`** takes `AccountIn {name, emoji, kind, type, currency, balance, as_of}`
  and returns 201 `AccountOut`. It writes the first snapshot.
  - Every field is required, `as_of` included: the generated Kotlin omits a property left at
    its default, so an optional `as_of` would silently become the server's UTC today instead of
    the device's local today. The same holds for `BalanceIn`.
- **`PUT /accounts/{id}`** takes `AccountEdit {name, emoji, kind, type}` and returns
  `AccountOut`.
  - The currency is fixed. It writes no snapshot.
  - Changing `kind` is a correction, so the history follows the new kind.
- **`PUT /accounts/{id}/balance`** takes `BalanceIn {balance, as_of}` and returns `AccountOut`.
  It follows the as-of rule (§2).
- **`DELETE /accounts/{id}`** returns `AccountDeleted {id, account: AccountOut, created_at,
  snapshots: [{date, balance}]}`.
- **`POST /accounts/{id}/restore`** takes exactly what DELETE returned and returns
  `AccountOut`.
  - It uses `ScopedRepo.restore` for the account and inserts the listed snapshots again.
  - Anything this user did not delete → 404 `expenses_not_found`.
  - The account cap is checked: a restore beyond 30 → 409 `expenses_account_limit`.
- **Plan 2 endpoints:**
  - `POST /loans` takes `LoanIn {person, direction, amount, currency, date, due, note,
    repayments}` and returns 201 `LoanOut`.
  - `PUT /loans/{id}` takes a whole `LoanIn` and returns `LoanOut`.
  - `POST /loans/{id}/repay` takes `RepayIn {amount, date}` and returns `LoanOut`. It is the
    one-tap "Đã trả" ("Paid").
  - `DELETE /loans/{id}` returns `LoanDeleted {id, loan: LoanOut, created_at}`.
  - `POST /loans/{id}/restore` takes exactly that and returns `LoanOut`.
  - `LoanOut` is `{id, person, direction, amount, currency, date, due, note, repayments,
    remaining, settled}`.
  - **(plan 2) Orders.** `loans` lists the open loans first, soonest due first, with undated
    ones last and ties oldest first. The settled ones follow, newest first. `people` lists
    each name once, ignoring case, accents and spacing, newest loan first, in that loan's
    spelling.
- An unknown or another user's id → 404 `expenses_not_found`.

## 4. Screens (Android + web)

### 4.1 The switch
A segmented control sits right under the large title, with "Chi tiêu | Tài sản" ("Spending | Assets").
Swapping between them uses `AnimatedContent` with a slide and a fade. Spending is the
Phase 1 screen, unchanged.

### 4.2 The Assets view, top to bottom
- **Currency chips**, shown only when `currencies` has more than one entry. The first time the
  view opens, its currency is the Spending view's selected chip when that is in `currencies`,
  else the server's default.
- **The hero card:**
  - It is titled "Tài sản ròng" ("Net worth").
  - The `net` amount is shown with full digits and auto-sizing text. There is no "tỷ/tr"
    abbreviation.
  - A negative net uses a neutral colour, not red. Red is kept for a budget that is over and
    for debt amounts.
  - Below the amount is the change line, for example "+1.200.000 ₫ so với cuối tháng 9"
    ("+₫1,200,000 vs end of September"). Every amount in Phase 2 uses full digits, through
    `formatMoney`.
  - Then a 12-month sparkline. It is empty before the first point, and the first visible
    point starts the line.
  - Then "Tài sản X · Nợ Y" ("Assets X · Debts Y").
  - The card has a content description.
- **"Tài sản" (Assets) card:** one row per asset account, showing:
  - the emoji or type glyph;
  - the name;
  - "cập nhật 12 thg 10" ("updated 12 Oct"), from `balance_date` in the locale's short date
    format (not a hand-built string);
  - the balance.
- **"Nợ" (Debts) card:** the same rows for debt accounts. The amount is shown in the error
  colour.
- **Plan 2: "Cho vay / Đi vay" (Lent / Borrowed) card:** open loans. Each row shows:
  - the person and the direction ("Nam nợ bạn" / "Bạn nợ Lan", that is, "Nam owes you" / "You owe Lan");
  - the remaining amount, with "đã trả 2.000.000 / 5.000.000 ₫" ("repaid ₫2,000,000 of ₫5,000,000")
    when partly repaid;
  - a due pill: "còn N ngày" (≤ 7 days), "hôm nay", or "quá hạn N ngày" ("N days left" /
    "today" / "N days overdue");
  - a one-tap **"Đã trả"** ("Repaid") button, which records the whole remaining amount at today's
    date. ("Paid" on a lent row would ask "by whom?".)

  Below the rows is a collapsed "Đã xong (N)" ("Done (N)") list of settled loans. With no
  loans at all, only a "＋ Cho vay / đi vay" ("＋ Lend / borrow") row is shown.

  **(plan 2) Rows and the add row:**
  - The due pill is neutral for "N days left" (from 7 days out), the tint for "today", and red
    for "N days overdue".
  - A borrowed row's amount is red, as a debt's is. The tile shows the person's initial.
  - A settled row reads "Nam đã trả hết cho bạn" / "Bạn đã trả hết cho Lan" ("Nam paid you back" / "You paid
    Lan back") with the loan's amount, and has no pill and no "Đã trả".
  - "Đã trả" offers Undo in the snackbar, which puts the loan back as it was: a write made by
    one tap gets an Undo, as a delete does.
  - "＋ Cho vay / đi vay" ends the open rows even when there are loans. The accessory adds an
    account, so without that row a second loan could only come from chat.
- **"＋ Thêm tài khoản"** ("＋ Add account") ends the view.
- **(plan 1) The accessory follows the view:** on Assets it reads "Add account" and opens the
  sheet as a new asset. The switch is an item of each view's list, so it scrolls away with the
  title. While Spending's first load is loading or has failed, its Phase 1 placeholder (the
  title only) shows, and the switch comes with the loaded month.
- **Empty state, when `currencies` is empty:** an illustration line and "Thêm tài khoản đầu tiên"
  ("Add your first account"), with two buttons, "Tài sản" and "Khoản nợ" ("Asset" / "Debt").
  Each opens the account sheet preset to that kind. Plan 2 adds "Cho vay / đi vay" there.

### 4.3 Account sheet
- **Fields:**
  - a kind toggle, Tài sản / Nợ (Asset / Debt);
  - type chips for that kind;
  - emoji (the system keyboard, one grapheme; empty means the type glyph);
  - name;
  - currency, only when creating. It defaults to the selected chip, else the user's usual
    currency;
  - "Số dư" ("Balance");
  - "Tính đến" ("As of"), a date that defaults to today.
- **Defaults for a new account:** kind asset, type bank, as-of today.
- **Tapping a row** opens the sheet for that account with the balance field focused.
- **Save:**
  - a new account → POST;
  - an existing one → PUT `/accounts/{id}` if a metadata field changed, then
    PUT `/balance` if the user changed the balance or the as-of date;
  - a failed save keeps the sheet open. Both PUTs are idempotent, so the retry re-sends
    whichever of the two still differs from what the sheet loaded.
- **Delete** confirms ("Xoá "VCB"? Lịch sử số dư cũng bị xoá.", that is, "Delete "VCB"? Its
  balance history is deleted too."). Then the sheet closes and the snackbar offers Undo.

### 4.4 Loan sheet (plan 2)
- **Fields:**
  - a direction toggle, "Cho vay" / "Đi vay" ("Lend" / "Borrow");
  - person, which autocompletes from `people`;
  - amount;
  - currency;
  - date;
  - due (optional);
  - note.
- **Repayments** are listed as rows, each with a remove control, followed by
  "＋ Thêm lần trả" ("＋ Add repayment").
- **Save** sends PUT of the whole loan.
- **Delete** works as for an account.
- **(plan 2) Field behaviour:**
  - The currency can change on an edit, because PUT takes the whole loan.
  - The person field suggests up to 4 names from `people` that contain what is typed,
    ignoring case and accents.
  - "＋ Thêm lần trả" adds a row for what still remains, dated today.
  - The due row reads "Không có" ("None") until a date is picked, and shows a remove control
    once one is.
  - The loan date and the repayment dates cannot be in the future, and a repayment cannot be
    before the loan.

### 4.5 `Content(params)`
`view=assets` opens the Assets view. `account=<id>` also opens that account's sheet. Plan 2
adds `loan=<id>`. A param pointing at a row that is gone is ignored.

**(plan 1)**
- `Content` opens Assets for three things: `view=assets`, an `account` param, or a net-worth
  card's own params (an `event` of `net_worth`, `account_created` or `balance_set`). So the card
  keeps exactly its 8 params and needs no `view` key.
- The card's `currency` is the currency the view's first open asks for.
- `account=<id>` opens that sheet only when the id is among the loaded view's accounts. An id
  in another currency is ignored, as a gone one is.

**(plan 2)** `Content` also opens Assets for `loan=<id>`, and for a loan card's own params (an
`event` of `loan_added` or `repaid`), whose loan is `loanId`. So the card keeps exactly its 8
params. The push's tap carries `view=assets`, `loan` and `currency`, and so does the card,
through its `currency`. That currency is what the view's first open asks for, because
`loan=<id>` opens the sheet only when the id is among the loaded view's loans.

### 4.6 Motion (owner rule)
These all animate:
- the segment swap;
- the net figure, which counts to its new value;
- the sparkline, which draws in;
- rows, through `animateItem` on Android and the web equivalent;
- the "Đã xong" ("Done") list expanding and collapsing;
- the due pill's colour;
- the sheet's page changes.

## 5. Chat

### 5.1 Tools (dotted names, as in Phase 1)
- **`expenses.net_worth(currency?)`** is read-only. It returns, for each currency:
  - `{currency, net, assets_total, debts_total, change_vs_last_month}`;
  - `accounts: [{name, kind, type, balance, balance_date}]`;
  - in plan 2, `loans: [{id, person, direction, remaining, due}]`.

  It also returns a `display` net-worth card for the `currency` argument, else the currency
  `GET /assets` would default to.
- **`expenses.account_create(name, kind, type?, balance, as_of?, currency?)`**:
  - The description says: "only when the user asked for a new account or agreed to one you
    proposed".
  - The currency follows `expenses.log`'s rule: the currency the model passes, else
    `ask_currency` with the currencies in use.
  - A missing `type` becomes `other` (`bank` for a "…bank" name is the model's job, not the
    server's).
- **`expenses.balance_set(account, balance, as_of?)`**:
  - `account` is a name, matched ignoring case, accents and spacing, like `find_category`.
  - No match → `{"error": "unknown_account", "accounts": [{name, kind, currency}]}`. The
    model asks before creating one, and never creates one unasked.
  - Several matches (names are not unique) → `{"error": "ambiguous_account", "accounts":
    [{id, name, kind, currency, balance}]}`; the model asks which one, then calls again with
    the `id`. `account` therefore also accepts an id.
  - The amount is in the account's currency.
  - The description must own the "còn", "số dư", "balance" and "I have X in…" sentences, or
    `expenses.log` will log "VCB còn 12tr" ("VCB has 12M left") as a 12M expense.
    `expenses.log`'s description gains "a remaining balance is not an expense; use balance_set".
- **`as_of`** defaults to the user's local today. Without `ctx.timezone` the tool returns
  `timezone_unknown`, as in Phase 1 §4.1.
- **(plan 1) Further rules:**
  - `account_create` and `balance_set` refuse an `as_of` after the user's local today, as
    `expenses.log` does, on top of the server's UTC + 1 day bound.
  - `expenses.net_worth` writes nothing, so it needs no zone. Without `ctx.timezone` it uses
    the server's UTC date.
  - `expenses.net_worth` returns every currency. Its `currency` argument only picks which one
    the card shows.
  - Tool descriptions stay ASCII. The existing test pins `expenses.log`'s description as
    ASCII, and accented tool text would leak into the language eval. So the balance phrases
    are written unaccented: "VCB con 12tr", "so du Momo 750k".
- **Plan 2 tools:**
  - **`expenses.lend(person, direction, amount, currency?, date?, due?, note?)`**
    records a loan.
  - **`expenses.repay(person_or_id, amount?, date?)`** works like this:
    - one open loan for that person (matched like an account name) → apply it. A missing
      `amount` means the whole remaining amount;
    - several → `{"error": "ambiguous_loan", "loans": [...]}`;
    - none → `unknown_loan`;
    - more than the remaining amount → `repay_over`.
  - **`expenses.loans(person?, include_settled?)`** is read-only.
  - **(plan 2)** Open loans only, by default:
    - `expenses.net_worth`'s `loans` lists a currency's open loans.
    - `expenses.loans` lists the open ones unless `include_settled` is set.
    - `expenses.repay` matches a person among open loans only. An id matches any loan, and a
      settled one answers `repay_over`.
- No chat tool deletes or renames. "Xoá tài khoản" ("delete account") from chat would collide
  with deleting the user's own superin account. Deleting is done on the screen, with Undo.

### 5.2 Cards (fixed param lists; "" means absent)
- **Net-worth card.** Its events are `net_worth`, `account_created` and `balance_set`, and it
  carries exactly 8 params: `currency, net, assetsTotal, debtsTotal, change, accountName,
  accountBalance, event`.
  - For `balance_set` it shows two lines, "VCB: 12.000.000 ₫" and "Tài sản ròng 152.000.000 ₫"
    ("VCB: ₫12,000,000" / "Net worth ₫152,000,000").
  - Open → the Assets view, in the card's currency (§4.5).
  - **(plan 1) Title and lines:**
    - The title is the currency code, which is data, not prose.
    - The change line reads "+X since last month", because the card carries no month.
    - A `balance_set` card shows the account's balance after the write. A back-filled past
      day leaves the current balance, and that is what it shows.
- **Loan card (plan 2).** Its events are `loan_added` and `repaid` (the `direction` param words
  it), and it carries exactly 8 params:
  `loanId, person, direction, amount, remaining, currency, due, event`.
  - Open → `view=assets&loan=<id>`.
- Old clients show `DefaultChatCard`.

### 5.3 Evals
Add routing cases (the eval set used for tool choice). **(plan 1)** None existed, so plan 1
adds `tools/evals/tool_routing.py`. It is live, like `language_drift.py`, and checks both the
tools called and the data written. Plan 1 adds:
- the balance cases;
- an expense control;
- an unknown-account guard.

Plan 2 appends the lending cases.
- "VCB còn 12tr" → `balance_set`, not `log`;
- "cho Nam mượn 500k" ("lent Nam 500k") → `lend(direction=lent)`;
- "Nam nợ tôi 500k" ("Nam owes me 500k") → `lend(direction=lent)`;
- "mượn Lan 2tr" ("borrowed 2M from Lan") → `lend(direction=borrowed)`;
- "Nam trả 200k rồi" ("Nam paid back 200k") with two loans open to Nam → `ambiguous_loan`,
  then a question.

Then rerun `tools/evals/language_drift.py`.

## 6. Due pushes (plan 2)

- **The trigger.** `loan_due_events(ctx)` joins `budget_events` in `TRIGGERS`. For each open
  loan with `due ≤ today`, in the 08:00–21:00 local window, it emits the type
  `expenses_loan_due`.
  - Key: `loan:{id}:{due}`. Changing the due date re-arms it.
  - Params: `loanId, person, direction, remaining, currency, due`.
  - A loan logged with a past due date gets one push, worded as overdue, on the first scan.
  - Nothing repeats and nothing comes the day before.
- **Order within a scan:** `TRIGGERS = [loan_due_events, budget_events]`, so loan due events,
  then full budget events, then early ones, then the recap. `_scan_user` runs triggers in order
  and cannot interleave them. Due pushes go first because one delayed a day by the quota would
  re-fire as a wrong "quá hạn 1 ngày", while a full warning delayed a day is still true.
- **A per-type gate replaces `BUDGET_PUSHES`.**
  - `LIVE_PUSH_TYPES: frozenset[str] = frozenset()` lives in `triggers.py`. Every trigger's
    events are filtered through it.
  - A trigger whose types are all off returns before any query.
  - To flip a type, add its name to the set. Budget types can go live once the Phase 1 build
    is on Play; `expenses_loan_due` only once the Phase 2 build is.
  - `ponytail:` delete the gate once no older build is in use.
  - Why: `NotificationPresenter.kt:92` posts an empty "Superin" notice for an unknown type and
    burns the key.
- **Clients.** `ExpensesAppEntry.notification` and the web `expensesNotification` word it by
  direction and by due versus overdue:
  - due today: "Nam hẹn trả bạn 500.000 ₫ hôm nay" / "Hôm nay bạn hẹn trả Lan 500.000 ₫"
    ("Nam is due to pay you ₫500,000 today" / "You're due to pay Lan ₫500,000 today");
  - overdue: "Nam nợ bạn 500.000 ₫, quá hạn 3 ngày" / "Bạn nợ Lan 500.000 ₫, quá hạn 3 ngày"
    ("Nam owes you ₫500,000, 3 days overdue" / "You owe Lan ₫500,000, 3 days overdue").

  These reuse the row's phrasing, so the app has one vocabulary.

  The tap opens `view=assets&loan=<id>`.
- **(plan 2) The overdue horizon.** A loan overdue by more than 364 days sends nothing. The
  platform's dedup row (`NotifiedEvent`) expires after 365 days, so without the horizon an open
  loan a year overdue would push again once a year, and "nothing repeats" would break.
- **(plan 2) Push wording.**
  - The title is "Hạn trả hôm nay" / "Quá hạn trả" ("Repayment due today" / "Repayment
    overdue").
  - An Android push body cannot be a plural resource, so each overdue body has a `_one` and an
    `_other` string, picked by `days == 1`.
  - The days are counted on the device, from `due` to its own today, so a push the quota
    delayed still reads right.
  - `LIVE_PUSH_TYPES` ships empty in plan 2. Turning a type on is the owner's call.

## 7. Tests that matter

**Server:**
- the ledger's pure functions: carry-forward, loan as-of, the as-of rule (earlier, same day,
  later, future → 422), a negative net, `null` points before the first snapshot,
  `change_vs_last_month`;
- the account cap, including on restore;
- a type that does not match the kind;
- the delete → restore round trip, with the history back;
- repay over remaining → 422;
- settled loans leaving the net;
- user isolation for all three collections;
- erasure wiping all three;
- tools:
  - `unknown_account`;
  - the currency rule;
  - `ambiguous_loan`;
  - `repay_over`;
- the trigger: the window, the past-due case, the key re-arming on a new due date, and the
  per-type gate (off → no query);
- `_scan_user` unchanged.

**Android:** ViewModel tests for the assets flow, Robolectric screen tests, light and dark
`@Preview`s for the hero, the empty state, both sheets, and both cards.

**Web:** vitest for the logic and the controllers. Web tests port the Kotlin titles (parity lint).

**Device:** an emulator walkthrough per plan. Screenshots go in `.superpowers/screens/assets/`.

**Gates:** `tools/local/gate.sh all`.

## 8. Release

- **Each plan:** branch → gates → merge `--no-ff` → `tools/local/deploy-server.sh`. The web
  deploys from master.
- **Old clients are unaffected.** Phase 2 adds endpoints and collections only. The month read
  is unchanged, old builds ignore `view`, and old cards fall back to the generic card. The only
  gate is the push-type set (§6).
- **Privacy page** (`server/legal/privacy.html`, EN and VI):
  - **"Data we collect"** adds "the accounts and balances you track, and what you lend and
    borrow, with the names you give the people involved".
  - **The FCM item** adds loan reminders, which carry the person's name and the amount.
  - Bump the effective date.
  - **(plan 1) The privacy update is split across the plans.** Plan 1 adds only the accounts
    half: "the accounts and balances you track" (VI "các tài khoản và số dư bạn theo dõi").
    Plan 2 adds the lending half, the FCM loan item and its own date bump. A page must not
    describe data the app does not collect yet.
- **Android `dataUse` and the web entry's list** add the same line (`expenses_data_assets`).
  - **(plan 2)** `expenses_data_assets` becomes "The accounts and balances you track, and what
    you lend and borrow, with the names you give the people involved".
  - `expenses_data_push` adds loan due-date reminders, as the privacy page's FCM item does.
  - The FCM item and `dataUse` describe a push that the empty `LIVE_PUSH_TYPES` keeps from
    being sent until the owner turns it on. The app does collect the data behind it.
- No tag and no Play upload without the owner's word.

## 9. Out of scope

- range pickers on the chart;
- interest, installments and payoff plans;
- contacts;
- transfers between accounts;
- linking expenses or repayments to accounts;
- archiving or hiding accounts;
- account reordering;
- FX conversion;
- bank sync;
- a "tỷ/tr" compact number format;
- forgiving a loan (delete it instead);
- repeat or day-before reminders;
- delete and rename tools.
