# Tool contract v2, wave 1: ids, not names — design

Date: 2026-10-23. Branch `feat/contract-v2-ids` (from master 269c1029).
Decided by the owner in this session, with Fable standing in at the gates.
Q&A: `.superpowers/brainstorm/v2w1-questions.md` and `v2w1-answers.md`.
Evidence: `model-decides-audit.md` (the code) and `harness-research.md` (Notion, Todoist, GitHub, Stripe, Anthropic, OpenAI, pydantic-ai).

## 0. Why, and the rule

The tools still try to understand names on the server, and every plugin does it its own way:
- Expenses folds accents.
- Habits only casefolds, so "doc sach" creates a second "Đọc sách".
- Journal rejects text that is not in this one message.
- Shopping silently drops a quantity it cannot find in the message.

One bug is silent: after a user renames Shopping to "Food", the category "food" still resolves to the original Food row.

The owner's rule, as of 2026-10-23, has five parts.
- **A tool that acts on an existing thing takes an id, not a name.** The model matches the user's words to a row itself. It reads the rows from a list in its context (plan 2), from the app's list or search tool, or from the candidates of a miss.
- **The server checks structure only:** ids, keys, ISO codes, formats, caps.
- **A bad id answers `not_found` with candidates**, in one shape across the whole platform.
- **A search may fold accents and case on the query the model wrote.** That is data hygiene, not interpreting the user. Nothing else folds, except the create-time duplicate guards, which are a safety net.
- No regex or word list ever reads user text. Tools return dicts and never raise. Descriptions are ASCII.

The work splits into three plans, in this order:
1. **Plan 1, the id contract:** §1–§4.
2. **Plan 2, preloaded lists:** §5.
3. **Plan 3, large-entity search:** §6.

Each plan merges and deploys on its own.

## 1. Platform contract (plan 1)

### 1.1 `server/sdk/resolve.py`, exported from `server.sdk`

- **`fold(text: str) -> str`** is today's `apps/expenses/service/categories.py` `plain()`, moved to the SDK. It casefolds, maps đ to d, applies NFKD and drops the combining marks, and squashes whitespace to single spaces with the ends trimmed. It has exactly two uses:
  - a search `q` (plan 3);
  - the create-time duplicate guards (§3.3).

  `plain()` and Shopping's `_squash()` are deleted. Their callers use `fold`.
- **`not_found(entity: str, candidates: list[dict], *, total: int | None = None, hint: str | None = None) -> dict`** returns:
  ```
  {"error": "not_found", "entity": <entity>, "candidates": [...], "hint": <hint or HINTS[entity]>}
  ```
  It adds `"total": n` only when `total` is given and is larger than `len(candidates)`.
  - `entity` is one of: `category`, `account`, `fund`, `loan`, `habit`, `expense`, `item`, `task`, `entry`, `note`, `reminder`.
  - `HINTS` holds one fixed ASCII sentence per entity, all in the same voice. For example:
    - fund: "No fund has that id. Pick the right one from candidates and call again with its id; if none is what the user meant, ask them."
    - category: "No category has that key. Pick the right one from candidates and call again with its key; to make a new one use expenses.category_create."
  - Only a search miss may override `hint` (plan 3).
- **`exists(entity: str, row: dict, *, hint: str | None = None) -> dict`** returns `{"error": "exists", "entity", "id", "name", ...row extras, "hint"}`. It is used only by a create whose duplicate would be harmful (§3.3).
- **A candidate row** is `{"id": str, "name": str, ...extras}`. The extras are exactly the ones that entity's list tool shows, in the same order. The preload line (§5) uses the same words, so a model that learned one reads the other. Examples:
  - a category: `{"id": key, "name", "emoji"}`, where a category's id is its key;
  - an account: `{"id", "name", "kind", "currency", "balance"}`;
  - a fund: `{"id", "name", "currency"}`;
  - a loan: `{"id", "name": person, "direction", "currency", "remaining"}`;
  - a habit: `{"id", "name"}`;
  - a large entity's row: its list row, with the title or text under `name`.
- **How many candidates:**
  - Small entities (categories, accounts, funds, loans, habits) return **every row**. Their own caps of 20–50 bound the list.
  - Large entities (expenses, incomes, shopping items, tasks, journal entries, notes, reminders) return the **20 newest rows** (plan: expenses 15, tasks 10, reminders 10, notes 5), plus `total` when more exist.
- **A malformed id** (not 24 hex characters) gets the same `not_found`. `ScopedRepo` already collapses malformed ids, missing ids and other users' ids into `None`.

### 1.2 Dispatch reports a returned error as a failure (contract-audit item 1)

`server/agent/dispatch.py` treats a tool result that is a dict with a top-level `"error"` key as a failure. It returns `DispatchResult(ok=False, error_code=<that code>, payload=result, serialized=…)`, and the model still reads the whole dict.

`tool_finished` then carries `ok=false`, and `run_turn` records no action for it (loop.py:301). Today Activity reads "Logged an expense" over an `ask_currency`; after this change it no longer does.

A failed result never carries a card: a `display` key next to an `error` is dropped and logged as `tool_bad_display`.

### 1.3 The chat trace drops a miss the model corrected (both clients)

With §1.2 in place, a miss the model fixes on its next call would show a red "Couldn't finish · Expenses" above the step that worked, or flash red for the seconds before the retry. That is noise in a normal flow.

The rule has three parts. It lives in both clients' step logic: Android `ChatViewModel` `resolveStep` and `failUnresolvedSteps`, the web twin, and the history rebuild from `tool_calls`.
1. **While the turn streams**, a step with `ok=false` is drawn in the running style, never red.
2. **A later `tool_started` of the same tool adopts** that tool's latest failed row: it sets the row back to running instead of appending a new one. A miss and its correction are therefore one row, which ends as, for example, "Updated a fund".
3. **When the turn ends**, where `failUnresolvedSteps` already runs, every row still at `ok=false` turns red. That keeps an `ask_*` the user still has to answer red, and also a miss the model gave up on. Nothing appears and then vanishes.

The parity title, on both sides, is "a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends".

This does not change what the transcript stores: `ToolCallRecord` keeps every call. Older Android builds keep showing the red line over corrected misses until the next store build, which is acceptable.

### 1.4 `ctx.user_message` leaves the SDK

The field is removed from `AppContext` (`server/sdk/context.py:179`), and so is the `replace(ctx, user_message=…)` in loop.py:226. Its only readers are Journal's `_verbatim` and Shopping's `_typed`, and §3.4 removes both. Leaving the plumbing in place would invite the next evidence check.

## 2. Expenses (plan 1)

### 2.1 Categories: the key only

The tool parameters take the existing `CategoryKey` (`^[a-z0-9_]{1,32}$`, already in `models.py`), and `CategoryRef` is deleted.
- A default's key is its readable word, such as `food`. A custom category's key is `c` followed by 8 hex characters.
- A default the user never renamed has `name=None`. Its candidate `name` and its §5.2 line use the English label, as `_category_row` does today: `food: Food`, and after a rename, `food: Xe`.
- `find_category` matches `row.key` only. The name match and the English-label match are deleted.
- The same rule covers:
  - the `category` argument of `expenses.log`, `expenses.list`, `expenses.update`, `category_update` and `category_delete`;
  - the keys of `budget_set limits`.
- A miss answers `not_found("category", every row as {id: key, name, emoji})`.
- `_CATEGORY` reads: "category is its key from expenses.categories (or the context list): match the user's words to a category name yourself, then pass that row's key."

### 2.2 Accounts: by id, and a list tool

- **New tool, `expenses.accounts`.** It is `read_only=True` and has no arguments. It returns `{"accounts": [{id, name, kind, type, currency, balance}]}`, ordered as the Assets view orders them.
  - It needs the tool label `expenses_tool_accounts`, worded "Checked your accounts" / "Đã xem tài khoản" on both clients. That matches the voice of "Checked your loans", "Checked your funds" and "Checked your budget".
- `expenses.balance_set(account_id, balance, as_of?)` replaces `account`.
- `expenses.goal_create(..., account_id?)` replaces `account`.
- The account rows of `expenses.net_worth` gain `id`.
- A miss answers `not_found("account", …)`, and `unknown_account` is removed.
  - For `balance_set`, the candidates are every account.
  - For `goal_create`, they are the asset accounts only, since a debt cannot be linked (funds deviation 8), and the hint says so.
- `find_accounts` loses its name branch. Callers use `ctx.repo(Account).get(id)`.

### 2.3 Funds: by id

The renamed arguments:
- `expenses.log(..., fund_id?)` replaces `fund`.
- `expenses.goal_add(goal_id, ...)` replaces `goal`.
- `expenses.goal_update(goal_id, ...)` replaces `goal`.

Behaviour:
- **No currency pre-filter.** `_fund_of` no longer narrows funds to the expense's currency (audit D1). Today `expenses_log` never calls `check_expense_fund`, because the pre-filter did that job, and the REST create is its only caller. So after the id resolves, the tool now calls `check_expense_fund(ctx, None, fund_id, currency)` itself, inside its try/except. It answers the `AppError` through `_error` (`bad_fund`), as `expenses.update` already does, because tools never raise.
- **Misses:** a miss answers `not_found("fund", every fund)`. `unknown_fund` and `unknown_goal` are removed.
- **The create guard:** `goal_create`'s twin check keeps the fold, and it now answers `exists("fund", that fund's row)` in place of `goal_exists`.
- **Descriptions:** `_FUND`, `_GOAL_ADD` and `_GOAL_UPDATE` drop "its name without the word fund (quy)". They now say: the id from `expenses.goals` (or the context list).

### 2.4 Loans: by id, people exact

- `expenses.repay(loan_id, amount?, date?)` replaces `person_or_id`.
  - With no `amount`, it still pays everything that remains. That is a documented convention and out of scope here.
- `expenses.loans(include_settled?)` loses its `person` filter. The list is small and carries ids.
- `people_of` compares exact strings, so "Lan" and "Làn" are two people.
- A miss answers `not_found("loan", every open loan)`. `unknown_loan` is removed.
- `find_loans` loses its name branch.

### 2.5 What stays

`ask_currency` with `used`, `confirm_suggestions`, the `future_date` and `timezone_unknown` errors, `repay_over`, `goal_overdrawn`, and every cap stay as they are. These are already the target pattern.

## 3. Habits, Journal, Shopping, and the other misses (plan 1)

### 3.1 Habits

- `habits.check_in(habit_id, day?)`: `habit_id` is required, and the `name` fallback that created a habit is deleted along with `habit_id_or_name_required`.
- The description says: to start tracking something new, call `habits.create`, which returns the id.
- A miss answers `not_found("habit", every habit)`. This covers `check_in`, `undo_check_in` and `delete`.

### 3.2 Large entities' misses

These tools answer `not_found(entity, the 20 newest rows (plan: expenses 15, tasks 10, reminders 10, notes 5), total=…)` in place of the bare `{"error": "not_found"}`:
- `expenses.update`, `expenses.delete` (expense);
- `shopping.check` and `shopping.remove` keep their per-id report, `{"updated"|"removed": [rows], "not_found": [ids]}`. It is per id on purpose: "got the milk and the eggs" with one stale id still ticks the other.
  - When **some** ids miss, the same success-shaped dict gains `candidates` (the 20 newest unchecked items) and `hint`.
  - When **every** id misses, nothing was written, and the answer is `not_found("item", candidates, total=…)` plus `ids`, which names the misses.
- `todo.update`, `todo.delete` (task);
- `journal.update`, `journal.delete` (entry);
- `notes.update`, `notes.delete` (note);
- `reminders.delete` (reminder).

### 3.3 Create-time duplicate guards (the safety net)

All three guards compare through the SDK `same_name(asked, stored)`, not through `fold` directly. Vietnamese marks tell words apart ("Bò" beef and "Bơ" butter, "Cá" and "Cà", "Dưa" and "Dừa", "Đường" and "Dương" all fold to one key), so a bare fold would merge two different items and restore the wrong one. `same_name` compares exactly after NFC, case and spacing; only when the asked name carries no mark at all (no combining mark in its NFKD form and no đ) does it fall back to `fold(asked) == fold(stored)`. So "dau phu" still finds "Đậu phụ", and "Bò" never finds "Bơ". It is a property of the name's characters, not a word list. `fold` itself stays for search (`q`).

| Guard | Which create | Answer on a duplicate |
|---|---|---|
| Habits `named()` | `habits.create` only | Unchanged: the existing row with `created: false`. That is a successful, harmless outcome, and it still catches "doc sach" against "Đọc sách" but keeps "Ăn cà" apart from "Ăn cá". |
| Shopping `_find` | `shopping.add` | Unchanged: the item lands in `already_listed` or `restored`. |
| Expenses `goal_create` twin | `goal_create` | `exists("fund", row)`. |

`named()` is deleted from every other path.

### 3.4 Removed evidence checks

- **Journal:** `_plain` and `_verbatim` are deleted, along with the `text_not_verbatim` error and the description sentence that demanded verbatim text. `journal.write` and `journal.update` keep "the user's own words" as an instruction in the description.
- **Shopping:** `_typed` is deleted. `shopping.add` keeps the quantity the model passed. The description keeps "never make one up".

## 4. Clients, evals, specs (plan 1)

- **Clients.**
  - Labels: `expenses_tool_accounts` goes in Android `values/` and `values-vi/`, and in the web registry, so that `AppEntryConformanceTest` and `registry.test.ts` pass.
  - Chat trace: the §1.3 rule.
  - Older store builds: they show the "Used Expenses" fallback for the new tool, which is acceptable without a store build.
  - Chat cards: unchanged.
- **Evals.** These run with `--runs 1` and `--only` set to the touched cases.
  - Update the existing cases that pass names, so they reach their goal through a list call or through the candidates: balances by account name, funds by name, and repay by person.
  - Add seven new cases to `tools/evals/tool_routing.py`. Each asserts on the effect in the database. Where a read leaves no effect, it reads the stored `ToolCallRecord.args`.
    1. A custom category named by a synonym: "ca phe 30k" lands under the custom "Cà phê" key.
    2. A renamed default: with Shopping renamed to "Ăn ngoài", "an ngoai 50k" lands under the key `shopping`. (Renaming it to "Food" instead would give two rows the same label, the default Food and the renamed one, which is a real ambiguity the model should ask about, not an eval target.)
    3. An account by abbreviation: "VCB con 12tr" sets Vietcombank's balance.
    4. A fund by a loose name: "de danh 2tr mua xe" adds to "Mua xe".
    5. A loan by first name: "Nam tra 200k" repays "Nam Nguyen".
    6. A habit twin: "hom nay doc sach roi" checks in "Đọc sách" and creates no second habit.
    7. A fund that does not exist: "rut 1tr tu quy du lich" with no such fund asks the user and writes nothing.
- **Specs amended in the same plan:**
  - wave-2 §1.4: the id contract, `not_found`/`exists`, and §1.2/§1.3 of this spec;
  - funds §5.1: replace "goal is the fund's name or id";
  - the habits, journal and shopping sentences that described the removed checks.
- **Privacy:** unchanged, since no new data is collected.
- **Release.** Deploy the server before pushing master. No Play build is needed.

### 4.1 Rulings made while planning plan 1 (plan)

Plan `docs/superpowers/plans/2026-10-23-tool-contract-v2-ids-plan1.md` settled these where this spec left room.

1. **(plan)** **A category argument is typed `CategoryKey`** (§2.1 names the type). A string outside `^[a-z0-9_]{1,32}$` ("Ăn uống", "Food") is therefore refused by dispatch as `tool_invalid_arguments` naming the field, before the tool runs; a well-formed key that is no category ("coffee", "xe") answers `not_found("category", …)`. Ids (`account_id`, `fund_id`, `goal_id`, `loan_id`, `habit_id`, and the existing `expense_id`, `task_id`, `entry_id`, `note_id`, `item_ids`, `reminder_id`) stay plain `str`, so a malformed id reaches `ScopedRepo` and answers the same `not_found` as a missing one (§1.1).
2. **(plan)** **"(or the context list)" is left out of every description in plan 1.** Plan 1 ships alone (spec §0: "each plan merges and deploys on its own"); the context list does not exist until plan 2, which adds the words with the list.
3. **(plan)** **`goal_create`'s account miss overrides the hint** (`ASSETS_ONLY_HINT`), as §2.2 requires ("the hint says so"), although §1.1 reserves overrides for search misses. It is the only non-search override.
4. **(plan)** **A large entity's miss lists fewer than 20 rows where 20 worst-case rows would pass dispatch's 8,000-character result cap** and cut the JSON mid-string, the reason `apps/notes/service/tools.py`'s `SEARCH_LIMIT` comment gives. Measured with every field at its cap: an expense row is 428 characters → 15 rows; a task 679 (a title may be 500) → 10; a reminder about 600 → 10; a note about 1,460 → 5 (`SEARCH_LIMIT`). Journal entries (375, `LIST_CAP`'s measure) and shopping items (200) keep 20. Each adds `total` as usual.
5. **(plan)** **"Newest" per large entity:** expenses by `spent_on` then `_id` (as `expenses.list`); tasks by `created_at` then `_id`, done or not, since `todo.update` can reopen one; journal entries by `day`, `created_at`, `_id` (as `journal.list`); notes by `updated_at`, `_id` (as `notes.list`); shopping items still to buy, newest added first; reminders in `reminders.list`'s order (next to fire first), since a schedule carries no creation time a tool can read.
6. **(plan)** **§3.4 moves into Task 1** with the `user_message` removal: `_verbatim` and `_typed` are the field's only readers, so the field cannot go without them.
7. **(plan)** **`exists`' default hint** is "The user already has one with that name. Offer to use or change that one; never create a second one unasked." `goal_create` passes the compact goal row (`_goal_row`), so `exists` carries `id`, `name`, `currency`, `progress`, `target`, … as `goal_exists`' `goal` did.
8. **(plan)** **The trace keeps a miss as `ok == null` plus a `missed` flag** rather than a third colour state: the renderers draw `ok == null` as running already, so neither `ChatToolTrace.kt` nor `ChatToolTrace.tsx` changes, and the existing motion is untouched.
9. **(plan)** **`habits.check_in`'s answer drops `created`**: it can no longer create. `habits.create` keeps it.
10. **(plan)** **A shopping partial miss lists candidates read after the write**, so an item this call just ticked off is not offered again.
11. **(plan)** **The routing eval installs Habits only for the case that seeds a habit**, and seeds Expenses' categories explicitly every run, so every other case keeps today's tool list and data.

## 5. Preloaded lists (plan 2)

### 5.1 The plugin hook

A plugin module may export `CONTEXT: Callable[[AppContext], Awaitable[str | None]]`, alongside `TOOLS`, `DOCUMENTS` and `TRIGGERS`. The loader collects it.

The rules for the hook:
- **Inputs:** `run_turn` calls it once per turn for each **installed** app that has one, in app-id order. It passes `replace(ctx, app_id=<that app>)`, the same way dispatch does.
- **Determinism:** rows are sorted by `(created_at, _id)` (categories by `position`), so that unchanged data gives a byte-identical string.
- **Cost:** at most one indexed read per entity.
- **Isolation:** an exception is logged as `app_context_failed` and that app is skipped, the same way a memory recall failure is handled.
- **Bounds:** at most **30 rows per entity list**. Past that, the list becomes one line, "<n> accounts; call expenses.accounts". A list is never dropped silently. The whole context block is capped at **2,500 characters**. Past that cap, lists are replaced by their count lines, starting from the end of the app order, until the block fits.

### 5.2 Placement and format

The block goes after "Apps the user can install" and **before the current-time line**. Everything before the time line is stable between turns, so DeepSeek's prefix cache can reuse it.

Its heading is: "Your data (use these ids; never invent one):". Then, one line per entity, in the vocabulary of §1.1:

```
expenses categories (key: name): food: Food, transport: Xe, c1a2b3c4d: Cà phê
expenses accounts (id: name, currency): 6ad...: Vietcombank (VND)
expenses funds (id: name, currency): 6ad...: Mua xe (VND)
expenses open loans (id: person, direction, currency): 6ad...: Nam Nguyen (lent, VND)
habits (id: name): 6ad...: Đọc sách
```

A default category the user renamed shows as `food: Xe`, so the model never infers a key from its spelling.

### 5.3 Measuring it

The eval harness records `usage` per turn, including DeepSeek's `prompt_cache_hit_tokens` when the response carries it. Plan 2 reruns plan 1's seven cases once each and reports, against plan 1's run:
- tool calls per case;
- cache-hit tokens;
- total input tokens.

If the preload does not cut round trips or raise the hit rate, the hook stays and the lists shrink. The owner sees the numbers.

### 5.4 As built (2026-10-27)

Prior art, in `.superpowers/brainstorm/preload-research.md`: Home Assistant preloads its exposed entities' names and areas
with no state and serves live state through a tool; Claude Code loads CLAUDE.md up front and greps the rest; Apple
App Intents enumerate a small entity set and search a large one; Letta keeps small core blocks in context and
searches archival memory. Every one is a hybrid, none publishes a threshold, and every caching guide puts the
volatile part last. The owner asked for the common, effective way; this section is how plan 2 follows it.

Changes from §5.1–§5.3:
- **The hook returns `list[ContextList]`, not a string.** `ContextList(entity, columns, rows, tool)` is in
  `server.sdk`; the platform (`server/agent/context_block.py`) renders and caps it, so no plugin formats the block
  or can break the caps.
- **One row per line, `- <row>`, under `<entity> (<columns>):`.** A name is the user's own text, so each row's
  whitespace is squashed onto one line: a line break in a name can never pass for a row of its own.
- **A list past 30 rows keeps its first 30 and ends "- and <n> more: call <tool>"**, rather than turning into a
  count line. Only the 2,500-character cap turns lists into count lines, from the last app back.
- **A hook gets 1.5 s.** Past that it is skipped and logged, like a hook that raised.
- **An app installed mid-turn has no list that turn**: the block is built once, before the model runs. Its tools'
  descriptions still name the list tool, so the model reads the ids from there.
- **An empty list says `none`.** The model then knows there is nothing to look up.
- **The heading tells the model the list holds no state:** "Your data (ids and names only; use these ids, never
  invent one). For balances, amounts, streaks or whether something is done, call the app's tool; when the thing
  the user means is not listed, call the tool named on its line."
- **What is preloaded:** Expenses categories (key: name), accounts and funds (id: name, currency), open loans (id:
  person, direction, the amount lent, currency); Habits (id: name). No balances, remaining amounts or streaks,
  so a daily write leaves the
  block and the cached prefix unchanged.
- **Descriptions** name the source as "'Your data' (or <list tool>)". `habits.list` is now for state only.
- **Measuring:** every turn logs `turn_usage` (requests, tool_calls, input_tokens, output_tokens,
  cache_hit_tokens), and the routing eval prints it per run and in total.

Plan 1's seven cases, `--runs 1`, before (master bdbaacd3) and after:

| | before | after |
|---|---|---|
| passed | 7/7 | 7/7 |
| model requests | 20 | 15 |
| tool calls | 13 | 8 |
| input tokens | 237,511 | 181,144 |
| of which cache hits | 160,640 | 102,528 |

Five of the seven now act in one call. `vi-fund/missing` still reads `expenses.goals` before it asks, and
`vi-category/renamed-default` retried its log in two of three runs.

## 6. Large-entity search (plan 3)

Every search filters in Python over a bounded read, with the match `fold(q) in fold(field)`. There are no tokens, no stemming and no ranking, and no stored folded fields or backfills. Each bound is stated in the tool's description.

| Tool | Change | Bound |
|---|---|---|
| `shopping.list(include_checked?, q?)` | `q` filters names | All items (cap 300); answers ≤50 with `total` |
| `expenses.list(month?, category?, day?, q?, limit?)` | `day` narrows to one day; `q` filters titles | The month's 500 rows read; ≤50 answered, with `total` |
| `todo.list(include_done?, limit?, due_before?, q?)` | `q` filters titles | The newest 500 unfinished (or done, if asked) read; `total` |
| `journal.list(month?, q?, limit?)` | `q` searches text across the last 12 months when no `month` is given | 400 rows read; ≤20 answered, with `total` |

- **A search miss:** `not_found(entity, the newest rows, hint="Nothing matches q; widen q or the date range, or ask the user.")`.
- **Notes:** `notes.search` keeps Mongo `$text`.
- **Clients:** no new tools, only new arguments, so no labels are needed.
- **Four new eval cases:**
  1. a shopping item past the 50th, checked by `q`;
  2. a task completed by `q`;
  3. a journal entry deleted by `q`;
  4. "mua 2 qua trung", which keeps quantity 2 now that `_typed` is gone.

### 6.1 As built (2026-10-27)

- **The match:** `server.sdk.matches(q, text)` is `fold(q) in fold(text)`. `q` is a `SearchQuery`: stripped, 1–100 characters, so a blank `q` is refused at the tool boundary.
- **The answer's shape:**
  - With `q`, `todo.list`, `expenses.list` and `journal.list` answer `{"matches": [...], "total": n}`. The rows are the same as without `q`, in the same order, at most `limit` of them.
  - Without `q`, each keeps its old shape, so no client changes.
  - `shopping.list` keeps `{"aisles", "more"}` and filters inside it.
- **The bounds:**

  | Tool | Rows read |
  |---|---|
  | `todo.list` | the newest 500 |
  | `expenses.list` | 500 of the month or `day` |
  | `journal.list` | 400 |
  | `shopping.list` | every item, which the app caps at 300 |

  With `q` and no `month`, `journal.list` reads from the first day of the month 11 months back to the end of this one.
- **A miss:** every tool answers its app's own `not_found` with the newest rows as candidates, plus `SEARCH_MISS` as the hint.
- **The evals:** the four cases above are `vi-search/shopping-past-50`, `vi-search/todo-oldest`, `vi-search/journal-delete-old` and `vi-shopping/add-two-eggs`. The first three seed the thing past what a bare list answers: the 60th item, the oldest of 60 tasks (todo.list answers 50 at most), and an entry 100 days back.

## 7. Tests that matter

Titles are given in the style of the other specs; the plans give them in full.

**Platform**
- `fold` folds Vietnamese marks, đ, case and spacing, and only those.
- `not_found` lists every candidate for a small entity, and the newest 20 with a total for a large one.
- `exists` carries the row's id.
- dispatch reports a returned error as a failure, and a failed result carries no card.
- loop records no action for a returned error.

**Expenses**
- a category resolves by key only: a renamed default no longer answers to its old name.
- `expenses.accounts` lists ids, and `balance_set` takes one.
- a fund miss lists every fund, including those in other currencies.
- `repay` takes a loan id, and the people list keeps "Lan" and "Làn" apart.
- `goal_create` answers `exists` for an accent twin.
- a fund in another currency answers `bad_fund`, and nothing is logged.
- a shopping check with one stale id still ticks the others and lists candidates.

**Habits**
- `check_in` requires an id and never creates.
- `create` finds "doc sach" as "Đọc sách".

**Journal**
- write keeps the model's text, with no verbatim check.

**Shopping**
- add keeps a quantity that is not in the message.

**Every plugin**
- an update or delete miss answers `not_found` with candidates.

**Chat trace (both clients, parity)**
- a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends.

**Conformance**
- every tool has a label, and descriptions stay ASCII.

**Plan 2**
- the context block is deterministic, capped per list and overall, isolated on failure, and placed before the time line.

**Plan 3**
- each search folds `q`, respects its bound, and reports `total`.
