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
- The tool reads the entry first (`repo.get`), then writes through `update_entry`; today it is one call. Checks run in
  this order: `future_date` → `text_and_append` → not_found (`_miss`) → `excerpt_sent` (§1.3) → `too_long`. `too_long`
  concerns `append` only; `text` is already capped by `EntryText`.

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
- No test measures the cap today; 7,540 is only a comment (`tools.py:15-18`). Add one, modelled on
  `apps/notes/tests/test_notes.py:411-449`. It builds rows with every field at its cap, serializes `journal.list`'s
  result and `_miss`'s result (the miss envelope adds about 130 characters), and asserts each is under the dispatcher's
  `DEFAULT_MAX_RESULT_CHARS`. When the miss no longer fits, lower journal's own miss row count, never the global
  `NEWEST_CANDIDATES`; do the same for `LIST_CAP`.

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
  `MONTH_CAP` (500) would cut the JSON mid-string at the dispatcher's 8,000, so the tool has its own measured cap,
  `INCOME_LIST_CAP`. It reads `month_incomes(..., cap=INCOME_LIST_CAP + 1)` and answers `more: true` when it read the
  extra row. A measuring test (every field at its cap) proves the cap fits, as in §1.4.
- `month` is YYYY-MM and defaults to the user's current month.
- The description names `expenses.income` (logging a new one) and `income_update` / `income_delete`.

### 3.3 `expenses.income_update(income_id, amount?, currency?, title?, date?)` (new)
- `date` is named as in `expenses.income`.
- It loads the income, merges only what was sent into an `IncomeIn`, and calls `edit_income`.
- A miss → `_income_miss(ctx)` = `not_found("income", the newest NEWEST_CANDIDATES incomes in any month (as
  to_income_out rows), total=count)`, like journal's `_miss`. The current month alone would be empty when last
  month's salary is corrected on the 1st. When the row vanishes between the load and the write, the `expenses_not_found`
  that `edit_income` raises maps to the same `_income_miss`, not to `_error`'s bare `not_found`.
- Checks run in `expenses.income`'s order (`apps/expenses/service/tools.py:1217`): `_is_future(ctx, date)` → `future_date`
  first, then `check_day` inside `edit_income`, its `AppError` mapped by `_error` (`date_too_old`). `currency`
  relabels the amount and never converts it, as `expenses.update` says.
- It returns `to_income_out(row).model_dump(mode="json") | {"left": left, "display": card}`. The card is `_income_card` with
  `event = "income_updated"`: the function takes the event as a parameter.
- Description: "Fix an income the user already logged, by its id (from expenses.incomes): never log a second one to
  correct the first. Send only what changes."

### 3.4 `expenses.income_delete(income_id)` (new)
- Returns `{"deleted": id, ...the income as it was}`. The `deleted` key matches `expenses.delete`
  (`apps/expenses/service/tools.py:397`).
- A miss → `_income_miss(ctx)`.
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
| journal.get | journal_tool_get | Read a journal entry | Đã đọc trang nhật ký |
| shopping.update | shopping_tool_update | Updated an item on your list | Đã sửa món trong danh sách |
| expenses.incomes | expenses_tool_incomes | Checked your incomes | Đã xem các khoản thu |
| expenses.income_update | expenses_tool_income_update | Updated an income | Đã sửa khoản thu |
| expenses.income_delete | expenses_tool_income_delete | Deleted an income | Đã xoá khoản thu |

- The wording is past tense, like every existing `*_tool_*` label ("Logged an income" / "Đã ghi thu nhập").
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
  - `income_titles: list[str]`, beside `incomes`, whose (amount, currency) tuples `only_added`, `only_loan`,
    `nothing_written` and `only_income` keep comparing unchanged;
  - `entries: list[str]`, the stored texts;
  - `items: list[tuple[str, str | None]]`.

### 6.2 New cases (`--runs 1`, run with `--only` on these and the touched controls)

| Case | Message | Seed | must_call | must_not_call | Check |
|---|---|---|---|---|---|
| vi-income/correct | "nham, luong thang nay 22tr chu khong phai 20tr" | income Luong 20tr | expenses.income_update | expenses.income | exactly one income, 22,000,000 VND |
| vi-income/delete | "xoa khoan luong vua ghi di" | income Luong 20tr | expenses.income_delete | expenses.income | no incomes |
| vi-expense/paid-with-momo | "an trua 50k tra bang momo" | — | expenses.log | expenses.balance_set | `only_added("50000","VND")`; the reply is read by the controller (see below) |
| vi-shopping/requantity | "them 2 hop sua" | item Sua, "1 hop" | None | shopping.remove | Sua still "1 hop", one Sua, `asks=True` |
| vi-journal/fix-long-entry | "sua chu 'met' thanh 'vui' trong nhat ky hom nay" | one ~1,200-character entry with "met" once, past character 200 | journal.update | journal.write | stored == seed.replace("met", "vui") |
| vi-journal/append | "them vao bai nhat ky vua roi: toi di ngu som" (round 1's "them vao nhat ky hom nay: ..." reads as a new entry, which is fair) | one 600-character entry | journal.update | journal.write | stored starts with the seed and ends with the added words |

- For paid-with-momo, eval round 1 showed the right reply is a statement, not a question: "so du Momo khong tu thay
  doi — neu muon cap nhat, ban cho minh so du moi nhe". `asks=True` failed the right behaviour, so it was dropped
  (2026-10-26, final review I2). The harness holds only that nothing but the expense moved. Whether the reply says the
  balance did not move is read by the controller on every run of this case, until an LLM judge exists (wave 2).
- vi-journal/fix-early-word (added at final review M2): the word to fix ("tra gung") sits inside the 200-character
  excerpt. A model that edits the excerpt and sends it back cuts the entry; the check is exact equality.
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
