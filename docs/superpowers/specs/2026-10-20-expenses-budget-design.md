# Expenses Phase 1 — custom categories, budgets, budget pushes — Design

> Tool contracts here (unknown_*/ambiguous_* errors, name-or-id arguments) are superseded by docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md.

**Status:** approved in chat by the owner on 2026-10-20, section by section (data/API/tools,
month screen layout A, the editors flow, chat card + pushes, tests + release). Layouts were
picked from mockups in `.superpowers/brainstorm/1407-1792513979/content/`
(`month-layout.html`, `editors.html`, `chat-push.html`).

**Goal:** turn Expenses from a spending log into a budget: the user splits each month's
money across their own categories, sees what is left and how fast it goes, and is told
before it runs out — from chat and from the screen, on Android and web.

**Settled (do not reopen):**
- Categories are the user's own: 7 editable defaults; add, rename, re-emoji and delete
  freely. "Other" can be renamed but never deleted. Deleting moves the category's expenses
  into Other, with Undo.
- Budgets are **per currency**, each its own set of limits. No FX conversion.
- **Every category must have a limit**; the total is their sum. A limit may be 0.
- Missing limits are **suggested from last month's spending** (rounded up); the user
  reviews before anything is saved, on screen and in chat.
- A budget **repeats every month**. An edit applies **from the month being viewed onward**;
  earlier months keep the limits they had.
- Pushes: **pace warning**, **80% / 100%**, **Sunday recap**. All three.
- **Android and web** both ship each plan.
- Storage is approach A: one document per category, one per (currency, from-month) budget.

**Roadmap after this phase (re-ordered 2026-10-20):** Phase 2 Assets & debts (net worth,
manual balances + snapshots, lend/borrow with due reminders) → Phase 3 Funds & savings goals
(can link a goal to an asset) → Phase 4 Income (light: Income − Spent − Saved = Left; not
full zero-based). Each gets its own spec.

**Plans:** three, in order, each one branch, merged and deployed on its own:
1. Categories (§1) · 2. Budgets (§2, §3, §4) · 3. Pushes (§5).

Conventions from `2026-10-05-mini-apps-wave2-design.md` §1 (local dates, cards, restore
shape, errors as `AppError("expenses_…")` + strings in `values/` and `values-vi/`, tests and
gates) apply unchanged unless this spec says otherwise.

## 1. Categories (plan 1)

### 1.1 Data — `expenses.categories`

| field | type | notes |
|---|---|---|
| `user_id` | str | scoped by `ctx.repo` |
| `key` | str `^[a-z0-9_]{1,32}$` | stable forever; what `Expense.category` stores |
| `name` | str 1..40 (trimmed) \| None | None = the default's localized label (defaults only) |
| `emoji` | str 1..16 \| None | one grapheme, checked by the clients; None = the default's drawable, or the Other glyph for a custom category |
| `position` | int | defaults 0..6 in today's order; a new category is max + 1 |
| `created_at` | UtcMillis | |

- Unique index `(user_id, key)`. `app.toml` adds `expenses.categories` to `collections`.
- **Defaults** keep today's keys and order: `food, transport, shopping, bills,
  entertainment, health, other`. Existing expenses need no migration.
- **Seeding:** `ensure_categories(ctx)` inserts the 7 defaults when the user has none. A
  duplicate-key error from a concurrent seed is ignored. Every path that reads categories
  calls it (REST reads, tools, the trigger).
- **Custom key:** `"c" + secrets.token_hex(4)`. Retry once on a collision.
- **Cap:** 50 categories per user → 409 `expenses_category_limit`
  (`ponytail:` cap, raise it if someone hits it).
- No reordering UI or endpoint (not asked for).
- **Rollout constant:** `CUSTOM_CATEGORIES = False` in `apps/expenses/service/categories.py`.
  While False, creating a category is refused (403 `expenses_custom_categories_off`, tool
  error `custom_categories_off`); renaming and re-emoji of defaults still work. It flips to
  True by a one-line commit once the Android build that reads string categories is on Play
  (§7). `ponytail:` delete the constant once no pre-Phase-1 Android build is in use.

### 1.2 Expense.category becomes a string

- `Category` stops being a `Literal`. Input models (`ExpenseIn`, `ExpenseUpdate`, tools) take
  `CategoryKey = Annotated[str, Field(pattern=...)]`; the handler checks the key exists for
  this user → 422 `expenses_unknown_category`.
- Output models (`ExpenseOut`, `CategoryTotal`) carry `category: str`. Codegen regenerates
  the Kotlin and TS types; the generated `ExpenseOut.Category` enum goes away.
- Old Android builds decode `category` as a closed enum (no `coerceInputValues`): an unknown
  key fails the whole month read. The constant in §1.1 is what keeps old builds safe.

### 1.3 REST — `/v1/apps/expenses`

- `GET /categories` → `[CategoryOut {key, name, emoji, is_default}]`, ordered by `position`.
- `POST /categories` body `CategoryIn {name, emoji}` (plan 2 adds `month` and
  `limits?: {currency: amount}`, §2.3) → 201 `CategoryOut`.
- `PUT /categories/{key}` body `CategoryIn {name, emoji}`, both keys required and nullable:
  the edit sheet always sends both. `null` resets a default's name or emoji. A custom
  category cannot lose its name → 422 `expenses_category_name_required`. (PUT, not PATCH: the
  generated Kotlin omits a property left at its default, so it could never send the explicit
  `null` a reset needs.)
- `DELETE /categories/{key}` → 200 `CategoryDeleted {id, position, category: CategoryOut,
  moved_expense_ids: [str], moved_limits: [{currency, from_month, amount}]}` (`id` and
  `position` are the document's, so restore puts it back where it was; `moved_limits` stays
  empty until plan 2).
  `other` → 409 `expenses_category_locked`. Order of work: delete the category document
  first (so no new write can validate against the key), then find the ids of its expenses,
  then move exactly those ids to `other` (`find(...).update` through the scoped repo), then
  fold its limits into Other (§2.3).
  `ponytail:` the id list is unbounded (thousands of ids ≈ 100 KB); move to a server-side
  undo token if a user's history makes it heavy.
- `POST /categories/{key}/restore` body `CategoryDeleted` (exactly what DELETE returned;
  wave-2 §1.4 rule) → 200 `CategoryOut`. Restores the document with `ScopedRepo.restore`
  (404 `expenses_not_found` for anything this user did not delete), moves back only the
  listed ids **still in `other`**, and reverses the limit fold (§2.3).
- `GET /expenses?month=` gains `categories: [CategoryOut]` and
  `custom_categories: bool` (the §1.1 constant), so the screen needs one request.

### 1.4 Tools

- `expenses.log` / `expenses.update` / `expenses.list`: `category` is a key, or a name the
  server matches (case, accents and spacing ignored; a default also answers to its English
  label), so the model rarely needs a lookup first. No match returns `{"error": "unknown_category", "categories": [{key, name}]}`; the description
  tells the model to pick from that list or ask the user whether to create one — never
  create one unasked.
- `expenses.categories` (read-only): `[{key, name, emoji, is_default}]`. A default with no
  name returns its English label so the model can talk about it; it speaks the user's
  language anyway.
- `expenses.category_create(name, emoji?)`: "only when the user asked for a new category or
  agreed to one you proposed". New limits are 0 in every active budget.
- `expenses.category_update(key, name?, emoji?)`: what it leaves out stays; the PUT rules apply.
- `expenses.category_delete(key)`: "confirm with the user first; their expenses move to
  Other". Returns `{deleted, moved_expenses: n}`. No Undo from chat (`ponytail:` add a card
  with Undo if it bites).

### 1.5 Screens (Android + web)

- **Category list sheet** (`editors.html` ②): emoji/glyph, name, "custom" hint, Other with
  a lock note; "＋ Add" in the header, hidden while `custom_categories` is false.
- **Category edit sheet** (③): emoji field (system emoji keyboard, one grapheme, no custom
  picker), name; for a default, "Restore default name"; Delete (not for Other).
- **Delete** (④): confirm dialog "Delete "Coffee"? Its expenses move to Other. Its limit is
  added to Other's, so the total stays the same." → snackbar "Moved 12 expenses to Other ·
  Undo" (the count is `moved_expense_ids.size`, no extra request).
- **Expense editor:** the category chip row lists the user's categories in order, then
  "＋ Add" (when allowed), which opens an inline emoji + name row inside the same sheet and
  selects the new category once it is created.
- **One categories sheet, two pages** (list ↔ edit, cross-faded): sheets never stack, because
  the web sheet (vaul) cannot nest. Entry points: a "Manage categories" row at the end of
  the month list (plan 1), and the budget editor's "Manage categories" (plan 2, which swaps
  that sheet to these pages rather than opening a second one).
- **Delete closes the sheet**, then the screen's snackbar offers Undo: a sheet's scrim hides
  the snackbar.
- Every list, row and sheet change animates (owner rule, `superin-smooth-motion`).

## 2. Budgets — data and maths (plan 2)

### 2.1 Data — `expenses.budgets`

| field | type | notes |
|---|---|---|
| `user_id` | str | |
| `currency` | ISO 4217 | |
| `from_month` | `YYYY-MM` | first month this version applies to |
| `limits` | `{key: Money ≥ 0}` \| None | None = budget off from this month |
| `updated_at` | UtcMillis | |

Unique index `(user_id, currency, from_month)`. `app.toml` adds `expenses.budgets`.

### 2.2 Resolution

- The budget for (currency, M) is the version with the greatest `from_month ≤ M`. None, or
  `limits = None` → no active budget for that currency in M.
- A key missing from `limits` reads as 0 (a category created after that version).
- Writing for month M upserts `(currency, M)` and **deletes every version after M**: "from
  this month onward". Editing twice in a month overwrites, so a currency gains at most 12
  versions a year.

### 2.3 Writes that touch budgets

- **`PUT /budgets/{currency}?month=M`** body `{limits: {key: amount}}`: the keys must be
  exactly the user's current category keys → 422 `expenses_budget_incomplete` (missing) or
  `expenses_unknown_category` (extra). Returns that currency's `CurrencyBudget` for M.
- **`DELETE /budgets/{currency}?month=M`**: writes `limits = None` at M (and drops later
  versions). Returns the limits that were active, for the screen's Undo, which simply PUTs
  them back.
- **Create a category** writes no budget version (amended in plan 2): a key missing from
  `limits` already reads 0 (§2.2), which is all that write would have stored. The user sets
  the new category's limit in the budget editor.
- **Delete a category:** in **every** version (all currencies, past ones too) that has the
  key: `other += amount`, remove the key, record `{currency, from_month, amount}`. Past
  months stay consistent because their expenses moved to Other too.
- **Restore a category:** for each recorded entry whose version still exists:
  `other = max(0, other − amount)`, `key = amount`.

### 2.4 Numbers the month read returns

`GET /expenses?month=M&today=D` (`today` optional; ±1 day of server UTC, else 422
`expenses_bad_day`) gains `budgets: [CurrencyBudget]`, one per currency that has spending
in M, spending in M−1 (so the 1st of a month can still offer "Set a budget"; amended in
plan 2) **or** an active budget at M:

```
CurrencyBudget {
  currency, active: bool, from_month?,
  total_limit, total_spent, remaining,          # remaining may be negative
  rows: [{category, limit, spent, projected?}], # every category when active
  daily_left?, pace?: {category, over},         # current month only, see below
  suggested?: {key: amount}                     # only when not active
}
```

- All maths lives in `apps/expenses/service/ledger.py` as pure functions, used by REST,
  tools and the trigger. Clients only display (no third copy to drift).
- `spent` per category comes from the existing `totals()` aggregation.
- **Current month** = M is the month of `today`:
  - `daily_left = max(0, remaining) / (days_in_M − today.day + 1)`, rounded down to the
    currency's minor unit.
  - From day 7: `projected = spent / today.day × days_in_M` per row, and `pace` = the row
    with the largest `projected − limit > 0` among rows with `limit > 0` that are not already
    over (`spent ≤ limit`; an over row shows "Over X" instead), its `over` ceiled to 2
    significant digits like Suggested (a forecast, shown as "~"). Before day 7 both
    are absent (too little data).
- **Suggested** (not active): last month's spent per category, **ceil to 2 significant
  digits** (2,740,000 → 2,800,000; 14.37 → 15); 0 for a category with no spending.
- Suggestions reuse the previous month's totals the read already computes for the
  comparison line; the only new query per month read is one find on `expenses.budgets`.

## 3. Budgets — screens (plan 2, Android + web)

### 3.1 Month screen, layout A (`month-layout.html` A)

Top to bottom, after the month capsule and the currency chips (chips now list
`budgets[].currency`):
- **Active budget → hero card:** a ring of `total_spent / total_limit`; in the ring the
  remaining amount and "left" (or "over X" in red when negative); beside it
  "spent / limit", "X a day left" (current month), and the pace pill
  "⚠ Food: on pace to go ~1.3M over" (when `pace`). The card has a content description
  ("4.2M left of 10M"). Tapping it opens the budget editor.
- **No active budget:** today's hero (month total + comparison line) and a
  "Set a budget" button that opens the editor prefilled with `suggested`.
- **By-category card, active:** every category in `position` order, "spent / limit" and a
  bar of `spent / limit`: primary under 80%, warning from 80%, error over 100% with
  "Over X" under it. A 0 limit with spending is over. Not active: today's card unchanged.
- Past months show the final remaining; no daily line, no pill.
- Ring sweep, bar widths, colours and hero swap animate.

### 3.2 Expense list
Unchanged.

### 3.3 Budget editor sheet (`editors.html` ①)

- Title "Budget VND", Save. Note "Applies from October 2026 onward · earlier months keep
  theirs".
- Live **Total** = sum of fields.
- One row per category: emoji/glyph, name, "spent X in September" hint (from
  `previous_totals`), amount field (decimal keyboard, ≥ 0, required).
- First budget for a currency: fields prefilled from `suggested`, with the banner
  "Suggested from September — review, then Save".
- "Manage categories" closes this sheet and opens the §1.5 list (sheets never stack;
  amended in plan 2). "Turn off budget VND" → DELETE, snackbar with Undo.
- Save → PUT; a failed save keeps the sheet open (as the expense editor does).

### 3.4 `Content(params)`
Unchanged keys, plus `openBudget=<currency>` to land with the budget editor open (the budget
chat card's Open).

## 4. Budgets — chat (plan 2)

### 4.1 Tools

- `expenses.budget(currency?, month?)` (read-only): the `CurrencyBudget` list (§2.4) with
  category names. It answers "how much food money is left?".
- `expenses.budget_set(currency, limits: {key: amount}, month?)`:
  - Any category missing → **writes nothing**, returns
    `{"error": "confirm_suggestions", "suggested": {key: amount}, "names": {key: name}}` for
    the missing keys: the current limit when a budget is active, else last month's spending
    ceiled as in §2.4 (amended in plan 2). The
    description: read the suggested numbers to the user, apply their changes, then call
    again with every category. The server enforces this; the description alone is not
    trusted (wave-2 lesson).
  - Unknown key → `unknown_category` as in §1.4.
  - Complete → PUT semantics (§2.3), returns the budget plus a `display` card.
- `expenses.budget_off(currency, month?)`: "only when the user asked".
- `month` defaults to the user's current month (`ctx.timezone`, else `timezone_unknown`).

### 4.2 Cards

- **Expense card** (`logged` / `updated`) params, exactly 10: `expenseId, amount, currency,
  category, categoryName, categoryEmoji, spentOn, monthTotal, monthLimit, event`.
  `categoryName`/`categoryEmoji` are "" for an unnamed default (the client localizes by
  key). `monthLimit` is the category's limit this month, "" when no active budget. With a limit, the card adds a bar and
  "This month on Food: 2.8M / 3M · 200k left" or "… · 180k over" in red; without, today's
  line.
- **Budget card** (`budget_set`): `currency, totalLimit, totalSpent, dailyLeft, fromMonth,
  categoryCount, event`. "Budget VND 10.5M · From October 2026 · 8 categories", bar, "Spent
  5.8M · 390k a day left". Open → `openBudget`.
- Old clients fall back to `DefaultChatCard` for an unknown event, as today.

## 5. Pushes (plan 3)

### 5.1 Platform change

`server/scheduler.py` `_scan_user` builds the trigger context with the user's device
timezone (`_user_locale_tz`, already there): `AppContext(user_id=..., timezone=tz)`. Every
trigger app gains local time; none uses it today.

### 5.2 The trigger

`apps/expenses/app.toml` sets `notifications = true`; `service` exports
`TRIGGERS = [budget_events]`. The scheduler scans every 15 min; dedup, the daily quota and
the per-app proactive switch are the platform's.

`budget_events(ctx)`: no timezone → `[]`. Uses the user's local now; nothing outside
**08:00–21:00 local**. For the current month, per currency with an active budget, per row
with `limit > 0`:

| event | when | key | type |
|---|---|---|---|
| pace | day ≥ 7, `projected > limit`, `spent < 0.8 × limit` | `budget:{M}:{cur}:{cat}:early` | `expenses_budget_pace` |
| 80% | `0.8 × limit ≤ spent < limit` | `budget:{M}:{cur}:{cat}:early` | `expenses_budget_80` |
| 100% | `spent ≥ limit` | `budget:{M}:{cur}:{cat}:full` | `expenses_budget_full` |

Pace and 80% **share a key**, so a category gets one early warning a month, whichever
comes first. A 0 limit sends nothing (the user planned no spending there; the screen shows
it as over). Params: `currency, category, categoryName, categoryEmoji, spent, limit,
projectedOver, dailyLeft` as strings.

Amended in plan 3:
- `dailyLeft` is the **category's**: `max(0, limit − spent) / days left`, floored. The body reads
  "17k a day keeps you within 3M", and 3M is that category's limit.
- `projectedOver` is ceiled to 2 significant digits, as `pace.over` is.
- Full events go out before early ones, because the daily quota ends the scan.

**Sunday recap:** local Sunday, 19:00–21:00, and at least one expense in the last 14 days →
key `recap:{ISO year-week}`, type `expenses_weekly_recap`, `compose=True` (the agent writes
it; the templated `type`+`params` are the fallback). Params: `currency` (the one with an
active budget, else the most spent this week), `weekSpent`, `previousWeekSpent`,
`dailyLeft`, `nearCategory` (the highest ratio ≥ 80%, or "").

Amended in plan 3:
- "Most spent" counts expenses, not amounts, because two currencies' amounts do not compare.
- The recap also carries `nearCategoryName` (same "" rule) and `nearPercent` (a floored
  integer), so the template fallback can name the category.
- In plan 3 the recap is templated (`compose=False`): the clients word it from `type`+`params`.
  Letting the agent compose it waits for a report path for AI text in pushes; the Play AI-content
  report covers chat messages only.

### 5.3 Clients

`AppEntry.notification(data)` on Android and the web entry map the four types to EN/VI
title and body (`chat-push.html` ③), e.g. "Food is going fast" / "At this pace you'll go
~1.3M over. 17k a day keeps you within 3M." Tapping opens Expenses on the current month.

Amended in plan 3: the platform's `AppNotification` (Android and web) gains `titleArgs`, and every
argument becomes text or one of the plugin's own string resources (`NotificationArg`). Only the
client knows a default category's label in the user's language, and `notification()` has no
Context. `notification(data, locale)` also receives the locale to format amounts in.

## 6. Tests that matter

**Server (pytest, `apps/expenses/tests/`):**
- Resolution: latest version ≤ M; a tombstone turns it off; a write at M drops later ones;
  a missing key reads 0.
- `daily_left` on the last day (÷1) and with negative remaining (0); `projected` absent
  before day 7; `pace` picks the largest overshoot; the month boundary in
  `Asia/Ho_Chi_Minh`.
- Suggestion rounding: 2,740,000 → 2,800,000; 14.37 → 15; 0 stays 0.
- Delete → restore round trip: expenses back, limits back, total unchanged throughout;
  Other edited in between never drops below 0; an expense recategorised after delete is not
  pulled back.
- `other` cannot be deleted; a custom category cannot lose its name; the 50 cap; the
  `CUSTOM_CATEGORIES` refusal on REST and the tool.
- `budget_set` with a missing key writes nothing and returns `confirm_suggestions`.
- Unknown category key rejected on REST and tools. User isolation for both collections.
- Seeding is idempotent under two concurrent first reads.
- Trigger: shared `early` key; the 08:00–21:00 window; recap only in the Sunday window; no
  events without a timezone; a 0 limit sends nothing.
- Platform: `_scan_user` passes the device timezone.

**Android:** ViewModel tests for the budget and category flows; Robolectric screen tests;
light and dark `@Preview`s for the hero (active, over, no budget), the editors and both
cards. (Amended in plan 2: golden infrastructure exists only in `:platform-sdk`, and
recording needs Actions, which is blocked.)
**Web:** vitest for logic and controllers (`expensesLogic`, `ExpensesController`, the card
controller). **Evals:** rerun `tools/evals/language_drift.py` (tool descriptions changed).
**On device:** emulator walkthrough per plan, screenshots in `.superpowers/screens/budget/`.
Gates via `tools/local/gate.sh` while Actions is blocked.

## 7. Release

- Each plan: branch → gates → merge `--no-ff` to master → `tools/local/deploy-server.sh`;
  web deploys from master.
- Plan 1 ships the server with `CUSTOM_CATEGORIES = False`: old Android builds never see a
  key outside the 7 defaults. The constant flips to True only after the owner uploads an
  Android build containing plan 1 and it is live on the Play track in use.
- Amended in plan 3: the server ships with `BUDGET_PUSHES = False` in
  `apps/expenses/service/triggers.py`, and `budget_events` returns `[]` while it is off. An Android
  build without `ExpensesAppEntry.notification` shows a budget push as an empty "Superin" notice and
  still burns the month's dedup key. The switch flips to True once the build with
  `ExpensesAppEntry.notification` is live on the Play track in use, and is deleted once no older build
  is in use.
- No tag and no Play upload without the owner's word (standing rule).
- Privacy page (`server/legal/privacy.html` §"Data we collect", EN + VI): the expenses
  line adds "your expense categories and the monthly budgets you set".

## 8. Out of scope

Rollover between months, rebalancing, per-month-only overrides (Tết belongs to Phase 3
funds), category reordering, FX conversion, a budget shared between users, recurring
expenses, bank sync, budget alerts for 0 limits, Undo for a chat-side category delete.
