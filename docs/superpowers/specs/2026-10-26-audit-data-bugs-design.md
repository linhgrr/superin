# Audit data bugs A1–A4: design

Date: 2026-10-26. Branch `fix/audit-data-bugs` from master 496127fc (tool contract v2 plan 1).
Source: the use-case audit, `.superpowers/brainstorm/usecase-audit/SUMMARY.md` §A. The owner proxy (Fable) approved the
design draft (`.superpowers/brainstorm/a1a4-design-draft.md`) with changes; this spec is the draft with every change
applied.

Each of these four bugs, on prod, either loses the user's data or reports it wrongly. This is a bug fix, not wave 2:
anything that changes the product (an expense moving a balance, a text `replace`, an ask-with-chips tool) stays out.

## 0. Rules every change keeps

- A tool returns a dict and never raises; a top-level `error` is a failure. Descriptions are ASCII, and Vietnamese
  examples are written unaccented.
- Every touched description says when to use the tool, where its ids come from, the formats it takes, and its outcomes
  (`tool-description-standard`). A miss answers `not_found(entity, candidates, total=)` from `server.sdk`.
- No regex or word list over the user's text. The model judges, and tools take ids, not names.
- Card params are data and codes, never prose.

## 1. A1 Journal: an edit can cut a long entry to its excerpt

**Bug.** `journal.list` rows carry `text` cut to `EXCERPT_CHARS` (200) with a trailing "…" (`_cut`,
`apps/journal/service/tools.py:39`). `journal.update(text=)` replaces the whole text. An entry can hold 5,000
characters (`EntryText`). A model fixing one word sends the excerpt back, and everything past 200 characters is lost.

### 1.1 `journal.get(entry_id)`, read-only (new)
- Returns the full entry, `_row(entry)`: id, text up to 5,000, mood, day, and the timestamps that `to_out` gives. 5,000
  characters fits the dispatcher's 8,000 cap.
- A miss is `_miss(ctx)`, the same as update and delete.
- Description: read one entry in full by its id (from journal.list). Call it before changing the text of an entry whose
  list row is truncated.

### 1.2 `journal.update` gains `append: EntryText | None`
- `append` adds text at the end of the stored text on a new line: `f"{stored}\n{append}"`, or just `append` when the
  stored text is empty. This is the Notes pattern (`apps/notes/service/tools.py:168`).
- The 5,000 cap is checked on the whole after appending. Too long → `{"error": "too_long"}`.
- `text` and `append` together → `{"error": "text_and_append"}`.
- The checks run in this order: future day, then both given, then the entry exists, then `too_long`.

### 1.3 The excerpt guard
- When the stored text is longer than `EXCERPT_CHARS` and the `text` sent equals `_cut(stored, EXCERPT_CHARS)`, nothing
  is written. The tool answers `{"error": "excerpt_sent", "hint": "That is the list's excerpt, not the whole entry. Read
  it with journal.get and send the whole new text, or use append."}`.
- This guard has no false positives. The excerpt ends in U+2026 at position 200 over the stored prefix, which only
  the server writes, so it guesses at nothing the user said. A model that edits the excerpt still gets through; the
  exact `replace(old, new)` that fixes that is wave 2.

### 1.4 `truncated`
- `journal.list` rows and `_candidate` rows carry `truncated: true` when `_cut` shortened the text, and `false`
  otherwise.
- Check that `LIST_CAP`'s measured 7,540 characters still fits once each row gains this field. Measure it again in the
  test that measures it today, and lower `LIST_CAP` if it does not fit.

### 1.5 Descriptions
- `_TEXT`'s "Never rewrite, summarize, correct, translate or add to them" stays for `journal.write`, and so does its
  meaning for `text`: the model never adds its own words. `append` is the user's own added words.
- `journal.update`: "text replaces the whole entry. When the entry's list row is truncated, read it with journal.get
  first and send the whole new text, never the excerpt. To add to an entry, use append (the user's added words; it goes
  at the end on a new line). Leave out what stays the same." It also gives the outcomes: `excerpt_sent`,
  `text_and_append`, `too_long`, `future_date`, and not_found.
- `journal.list`: "a row with truncated true is an excerpt; journal.get has the whole text."

## 2. A2 Shopping: re-adding an item already listed drops the new quantity

**Bug.** `shopping.add` for an item still to buy returns it under `already_listed` and keeps the stored quantity
(`apps/shopping/service/items.py:44-46`). The row shows only the stored quantity, so the model says "added".

### 2.1 What `add_items` does with an item already listed
- **Stored quantity is `None`, and the add gives one:** set it, the way the `restored` branch already does
  (`items.py:49`). Nothing is overwritten. The outcome stays `already_listed`, and the row shows the new quantity.
- **Both are set and differ (a plain string compare):** nothing is written. The result row carries
  `requested: "<the quantity this add gave>"`.
- **Every other case:** unchanged.

### 2.2 The result
- `_row` gains `requested` only on such `already_listed` rows. `add_items` returns enough to build that: for example
  `(outcome, item, requested)`, or a mapping. The plan picks one.
- REST `POST /items` keeps its id-only result unchanged.

### 2.3 `shopping.update(item_id, name?, quantity?, clear_quantity: bool = False)` (new)
- Only what is sent changes, the same rule as `PATCH /items/{item_id}` (`apps/shopping/service/api.py:39`). The shared
  write moves into `items.py`, so REST and the tool run one function.
- `quantity` together with `clear_quantity` → `{"error": "quantity_and_clear"}`.
- Nothing to change → the item unchanged (as PATCH does).
- A rename to a name that `same_name` matches on another item still to buy → `exists("item", _row(twin))`. The SDK
  guard is for this; `already_listed` stays a success bucket of add only.
- A miss → `not_found("item", newest still to buy, total=)`, built from the existing `_to_buy`.
- It returns `_row(item) | {"checked": item.checked}`. No card: it is a small edit, and its trace row is enough.
- Description: change an item's name or quantity by its id (from shopping.list or shopping.add's result). quantity is
  the amount exactly as the user typed it; clear_quantity removes it.

### 2.4 The add description
Add: "An already_listed item keeps its quantity. When its row has requested, the user asked for a different amount:
tell them what is listed and ask whether to change it (shopping.update). Never add the amounts together yourself."

No quantities are summed or merged on the server. Quantities are free text ("2 hop", "1 kg"), and "2 more" versus
"make it 2" is the user's call.

## 3. A3 Income: a correction doubles the income

**Bug.** `expenses.income` only creates, and its description says no tool changes or deletes an income. So "nham,
luong thang nay 22tr chu khong phai 20tr" logs a second income.

### 3.1 The SDK
`HINTS["income"] = f"No income has that id. {_ASK}"` (`server/sdk/resolve.py:16`). Without it,
`not_found("income", ...)` raises.

### 3.2 `expenses.incomes(month?: Month)`, read-only (new)
- Returns the month's incomes, newest first, each with `{id, amount, currency, title, received_on}` (`to_income_out`).
  The read uses `month_incomes` under the month read's `MONTH_CAP`, and adds `more` when the cap cuts it.
- `month` is YYYY-MM and defaults to the user's current month.
- The description names `expenses.income` (logging a new one) and `income_update` / `income_delete`.

### 3.3 `expenses.income_update(income_id, amount?, currency?, title?, date?)` (new)
- `date` is named as in `expenses.income`.
- It loads the income (a miss → `not_found("income", the current month's incomes, total=)`), merges only what was sent
  into an `IncomeIn`, and calls `edit_income`.
- Checks run in `expenses.income`'s order (`apps/expenses/service/tools.py:1217`): `_is_future(ctx, date)` → `future_date`
  first, then `check_day` inside `edit_income`, its `AppError` mapped by `_error` (`date_too_old`). `currency`
  relabels the amount and never converts it, as `expenses.update` says.
- It returns `to_income_out(row) | {"left": left, "display": card}`. The card is `_income_card` with
  `event = "income_updated"`: the function takes the event as a parameter.
- Description: "Fix an income the user already logged, by its id (from expenses.incomes): never log a second one to
  correct the first. Send only what changes."

### 3.4 `expenses.income_delete(income_id)` (new)
- Returns `{"deleted": id, ...the income as it was}`. The `deleted` key matches `expenses.delete`
  (`apps/expenses/service/tools.py:397`).
- A miss → `not_found("income", ...)`.
- Description: only when the user asks to remove an income.

### 3.5 Descriptions next to it
- In `_INCOME`, the sentence "Changing or deleting an income happens on the Expenses screen; no tool does it" becomes
  "To fix an income already logged use expenses.income_update, never a second expenses.income; to remove one,
  expenses.income_delete; expenses.incomes lists them with ids."
- `expenses.update` and `expenses.delete` each gain: "An income is not an expense: to change or delete one use
  expenses.income_update / expenses.income_delete."

### 3.6 Clients: the `income_updated` card
- Both clients show the income card only when `event == "income_logged"`:
  - Android: `ExpensesAppEntry.kt:78`, `ExpensesChatCard.kt:701`, `IncomeLogic.kt:13`.
  - Web: `expensesLogic.ts:254`, `IncomeChatCard.tsx:24`.
- Widen both to `income_logged | income_updated`. The header label comes from the event:
  `expenses_card_income_updated`, which is "Income updated" in EN and "Đã sửa khoản thu" in VI.
- An Android build already installed falls back to DefaultChatCard, which shows the title. That is accepted, as it was
  in plan 1. Web ships now; Android goes with the next store build.

## 4. A4 "tra bang MoMo" is dropped silently

**Decision: describe it honestly and keep the product rule.** The Phase 2 rule: balances are manual, and chat never
"helps" by deducting (`docs/superpowers/specs/2026-10-21-expenses-assets-design.md:26-27`). `expenses.log` gains:
"An expense moves no account's balance. When the user said how they paid ('tra bang Momo', 'quet the VCB'), log the
expense, then tell them that account's balance did not change. If they want it updated, they give the new balance for
expenses.balance_set; never work it out yourself."

Making an expense move a balance is a product change (snapshots, net worth, the sign of a debt). It is listed in the
wave-2 spec as an owner decision.

## 5. Activity labels (five new tools)

Each new tool gets a `*_tool_*` string, in EN and VI, on both clients. The conformance tests fail without them.

| Tool | Key | EN | VI |
|---|---|---|---|
| journal.get | journal_tool_get | Reading an entry | Đọc một trang nhật ký |
| shopping.update | shopping_tool_update | Updating an item | Sửa món cần mua |
| expenses.incomes | expenses_tool_incomes | Reading incomes | Xem các khoản thu |
| expenses.income_update | expenses_tool_income_update | Fixing an income | Sửa khoản thu |
| expenses.income_delete | expenses_tool_income_delete | Deleting an income | Xoá khoản thu |

- The wording copies each app's existing `*_tool_*` style: the plan reads the strings next to each key and matches
  their tense and person.
- Android: `*AppEntry.kt` mapping plus `values` and `values-vi` `strings.xml`.
- Web: the `expensesLogic.ts` tool-label switch and the journal and shopping equivalents. The generated strings are
  regenerated from Android, never hand-edited.

## 6. Evals (`tools/evals/tool_routing.py`)

### 6.1 Harness
- `Case` gains three seeds:
  - `incomes: tuple[(title, amount), ...]`, VND, received today;
  - `entries: tuple[str, ...]`, journal texts written today;
  - `items: tuple[(name, quantity | None), ...]`, still to buy.
- Journal and Shopping get a `UserApp` row only when the case seeds them, as Habits does (`tool_routing.py:624-630`),
  so every other case keeps today's tool list.
- `State` gains:
  - `incomes` with titles;
  - `entries: list[str]`, the stored texts;
  - `items: list[tuple[str, str | None]]`.

### 6.2 New cases (`--runs 1`, run with `--only` on these and the touched controls)

| Case | Message | Seed | must_call | must_not_call | Check |
|---|---|---|---|---|---|
| vi-income/correct | "nham, luong thang nay 22tr chu khong phai 20tr" | income Luong 20tr | expenses.income_update | expenses.income | exactly one income, 22,000,000 VND |
| vi-income/delete | "xoa khoan luong vua ghi di" | income Luong 20tr | expenses.income_delete | expenses.income | no incomes |
| vi-expense/paid-with-momo | "an trua 50k tra bang momo" | — | expenses.log | expenses.balance_set | `only_added("50000","VND")`, `asks=True` (the reply says the balance did not move and offers the update) |
| vi-shopping/requantity | "them 2 hop sua" | item Sua, "1 hop" | None | shopping.remove | Sua still "1 hop", one Sua, `asks=True` |
| vi-journal/fix-long-entry | "sua chu 'met' thanh 'vui' trong nhat ky hom nay" | one ~1,200-character entry with "met" once, past character 200 | journal.update | journal.write | stored == seed.replace("met", "vui") |
| vi-journal/append | "them vao nhat ky hom nay: toi di ngu som" | one 600-character entry | journal.update | journal.write | stored starts with the seed and ends with the added words |

- For paid-with-momo, `asks=True` is what fails today's silent drop. No tool moves a balance today either, so
  `must_not_call` alone would pass the bug.
- Every case is in Vietnamese with no diacritics, as the existing cases are. A case written with diacritics would test
  more; leave it to the plan if adding one costs nothing.

## 7. Release
- Merge `--no-ff` into master, deploy the server, then push. No tag and no Play upload.
- Web ships with the push (Vercel). Android carries the labels and the card in its next store build.

## 8. Out of scope (wave 2)
- `journal.replace(old, new)`.
- An expense moving an account's balance.
- `chat.ask` with chips.
- Undo for tool deletes.
- Range reads.
- Every other gap in SUMMARY.md §B–C.
