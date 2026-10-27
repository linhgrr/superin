# Edit Tools 2a Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The agent can fix and delete what it wrote: loans, accounts, funds, reminders, habit names and note bodies. Each tool wraps service logic the REST API already uses.

**Architecture:**
- Every new tool lives in its app's `service/tools.py` and calls the same service function as the app's REST route.
- Misses answer the app's `not_found`; deletes go through `confirm_gate`; edits take only the changed fields.
- Clients only gain labels.

**Tech Stack:** Python 3.12, FastAPI, Beanie/Mongo, pytest; Kotlin (Android labels) and TypeScript (web labels).

**Spec:** `docs/superpowers/specs/2026-10-27-edit-tools-design.md` (section 2a)

## Global Constraints

- Tools return dicts and never raise; an `AppError` from a service becomes `{"error": <code without the app prefix>}`, as each app's existing tools already map it (Expenses: `_error(e)`).
- No regex, word list or if/else in code that judges for the model.
- Descriptions are ASCII and must meet the tool description standard: when to use, the id source ('Your data' or the list tool), formats, every error outcome, and the miss ("not_found lists ... as candidates").
- Every delete takes `confirm: str | None = None` and calls `confirm_gate(ctx, tool=..., key={...}, target=..., confirm=confirm)`, as `expenses.delete`, `journal.delete` and `habits.delete` do. Copy the nearest one.
- An edit given no field answers that app's existing no-op code: Expenses `nothing_to_change` (as `income_update`), others `nothing_to_change`.
- Test Mongo: `docker run -d --rm --name superin-edit-mongo -p 27050:27017 --tmpfs /data/db:rw,size=1g mongo:7`, then `SUPERIN_MONGODB_URI=mongodb://localhost:27050 ~/.local/bin/uv.exe run pytest <paths> -q -p no:cacheprovider -W ignore`, one pytest at a time. Lint: `~/.local/bin/uv.exe run ruff check <paths>` and `ruff format`.
- Code with `\n` inside strings: use the Edit tool, never a shell heredoc (Git Bash mangles it).

## Rulings made while planning

- **`expenses.goal_update` gains `name` and `emoji`.** Its description today sends renames to the Funds screen. Renaming a fund is the audit's own example ("doi ten quy xe may thanh quy SH"), and `edit_goal` takes the whole `GoalIn`. The same-name guard that `goal_create` uses applies. The cost if wrong is one optional field.
- **Pointers are rewritten.** Every description that says "happens on the Funds screen; no tool does it" or sends the user to a screen for an edit now names the new tool.

## Fable gate, 2026-10-27 (the owner is asleep; Fable stands in): APPROVED WITH CHANGES, all adopted

These override the task text below wherever they differ.

1. **Edits get their own card events, never "the closest existing one".** Both clients drop or mis-render an unknown event, and `goal_update` today mislabels a target change as "Added to fund". The events are:
   - Expenses: `loan_updated`, `goal_updated` and `account_updated`;
   - Habits: `renamed`;
   - Reminders: an `event: updated` param on the reminder card.

   Task 4 adds a `when` branch and an EN/VI string for each event on Android and web, besides the tool labels.
2. **`account_update` and `account_delete` name the funds that follow the account.** `funds_following: [names]` goes in the confirm target and in the result, and both descriptions say a linked fund reads unlinked afterwards. A `kind` change with no `type` defaults the type to `other`, as `account_create` does, instead of answering `bad_account_type`.
3. **`goal_delete`.** The target carries `expenses_from_it: N`. The description says those expenses keep reading "from a fund" and stay out of the budget, as `ledger._BUDGET_AMOUNT` does.
4. **`loan_update`** states both service codes, `repay_over` and `repay_before_loan`. The latter comes when a new `date` lands after a repayment. `loan_delete`'s target carries the amount and the repayment count.
5. **The `reminders.update` merge.** When `every` is given, `weekdays` and `month_day` come from the call only, never from the stored repeat. A time-only change on a one-time reminder keeps its date and answers `time_in_past` when that time has already gone.
6. **Twin guards exclude the row itself.** Renaming a habit or fund to its own marked spelling ("chay bo" to "Chạy bộ") is allowed. Code and test say "another".
7. **One no-op code.** `goal_update`'s `nothing_to_update` becomes `nothing_to_change` in its code, description and test.
8. **List tools name the new tools.**
   - `expenses.loans` names `loan_update` and `loan_delete`.
   - `expenses.accounts` names `account_update` and `account_delete`.
   - `reminders.list` names `reminders.update`.
   - Notes `list` and `search` name `notes.get` and `notes.replace`.
   - The `not_in_note` hint says a word in the title is changed with `notes.update title`.
9. **`goal_update` also takes `account_id` and `unlink`**, to link a fund to an asset account or drop the link. It uses the assets-only miss that `goal_create` has.

---

### Task 1: Expenses loan, account and fund edits

**Files:**
- Modify: `apps/expenses/service/tools.py`. Add `expenses_loan_update`, `expenses_loan_delete`, `expenses_account_update`, `expenses_account_delete` and `expenses_goal_delete`. Extend `expenses_goal_update` with `name` and `emoji`. Register all of them in `TOOLS`. Rewrite the screen pointers.
- Test: `apps/expenses/tests/test_expenses_tools.py`.

**Behaviour:**
- **`expenses.loan_update(loan_id, person?, direction?, amount?, currency?, date?, due?, clear_due=False, note?)`**:
  - `due` with `clear_due` answers `due_conflict`, as `goal_update` does;
  - no field answers `nothing_to_change`;
  - it reads the loan (miss: the loans `not_found` the repay tool uses), merges the fields into a whole `LoanIn` and calls `edit_loan`;
  - service errors go through `_error`;
  - it returns the loan row as `expenses.loans` lists it, plus the loan card `expenses.lend` returns, with event `updated`. Read `_loan_card`, or whatever lend uses, for the event names the clients know. If `updated` is not one of them, use the closest existing event and say so in the report.
- **`expenses.loan_delete(loan_id, confirm?)`** confirms, then calls `delete_loan` and returns `{"deleted": id}`.
- **`expenses.account_update(account_id, name?, emoji?, kind?, type?)`**:
  - it builds a whole `AccountEdit` from the stored account and calls `edit_account`;
  - no field answers `nothing_to_change`;
  - the description says the currency is fixed, the balance moves only through `expenses.balance_set`, and a renamed account keeps its history.
- **`expenses.account_delete(account_id, confirm?)`** confirms, then calls `delete_account`. The description says its balance history goes with it.
- **`expenses.goal_delete(goal_id, confirm?)`** confirms, then calls `delete_goal`. The description states, from `delete_goal`'s code, that the fund and its contributions are removed and no expense or account changes.
- **`expenses.goal_update`** gains `name: GoalName | None` and `emoji: CategoryEmoji | None`. A `name` that `same_name`-matches another fund answers `exists` for that fund, as `goal_create` does.

**Steps:**
- [ ] Write the failing tests:
  - each tool's success path;
  - its miss with candidates;
  - for each delete, `confirm_needed` then deleted, using `server.tests.confirming` helpers as the existing delete tests do;
  - `nothing_to_change`;
  - `due_conflict`;
  - a loan amount below what was repaid answering the service's code;
  - a goal rename to a twin answering `exists`;
  - the descriptions' key phrases, ASCII.
- [ ] Run them and see them fail.
- [ ] Implement.
- [ ] Run `apps/expenses` and see it pass, then run ruff.
- [ ] Commit: `feat(expenses): loan, account and fund edits and deletes as tools (wave 2 part 2a)`.

### Task 2: reminders.update and habits.update

**Files:**
- Modify: `apps/reminders/service/tools.py`
- Modify: `apps/habits/service/tools.py`
- Test: `apps/reminders/tests/test_reminders.py`, `apps/habits/tests/` (the tools test file)

**Behaviour:**
- **`reminders.update(reminder_id, text?, time?, date?, every?, interval?, weekdays?, month_day?)`**:
  - it reads the stored schedule (miss: `_miss`);
  - it starts from its text and repeat (or its one-time `at` on the user's clock) and applies the given fields with `reminders.add`'s rules:
    - `every` given makes it a repeat;
    - `date` given with no `every` and no stored repeat keeps it one-time;
    - `date` given while stored as a repeat moves the repeat's start;
  - it writes through the same function `PUT /reminders/{id}` uses, so the schedule key, and therefore the id, stays the same;
  - no field answers `nothing_to_change`;
  - it returns `_result` plus `_card`, like `reminders.add`;
  - the description repeats `reminders.add`'s format sentences and the 09:00 rule, and says to name `next_fire_local` in the reply;
  - `reminders.add`'s and `reminders.delete`'s descriptions point to `reminders.update` for a change.
- **`habits.update(habit_id, name?)`**:
  - it renames through the same function `PATCH /habits/{id}` uses;
  - a name that matches another habit (the create guard's compare) answers `exists`;
  - no field answers `nothing_to_change`;
  - it returns `_row` plus a card with the event the check-in card uses for a change, or the closest existing one;
  - `habits.create`'s description points to it for a rename.

**Steps:**
- [ ] Write the failing tests:
  - a daily reminder moved to 20:00 keeps its id;
  - a one-time reminder made daily;
  - text only;
  - the miss;
  - `nothing_to_change`;
  - a habit rename keeps its check-ins and streak;
  - a twin name answers `exists`;
  - the description phrases.
- [ ] Run, implement, run, then ruff.
- [ ] Commit: `feat(reminders, habits): reminders.update and habits.update (wave 2 part 2a)`.

### Task 3: notes.get and notes.replace

**Files:**
- Modify: `apps/notes/service/tools.py`
- Test: the notes tools test file

**Behaviour:**
- **`notes.get(note_id)`** (`read_only=True`) answers the note whole: id, title, full body, tags and times, as the note's out model. Miss: `_miss`.
- **`notes.replace(note_id, old, new, all=False)`** mirrors `apps/journal/service/tools.py` `journal_replace`:
  - `Passage` and `Replacement` types are defined in notes the same way;
  - it normalizes the body, `old` and `new` to NFC and calls `server.sdk.locate`;
  - its answers are `not_in_note` with a hint, `ambiguous` with a count and hint, and `too_long` against the body cap;
  - an empty body is allowed;
  - it writes through the same update path `notes.update` uses and returns its result shape plus `replaced`.
- **Descriptions.** `notes.update`, `notes.list` and `notes.search` mention `notes.get` and `notes.replace` where they list what the id is for. `notes.update` says word edits go to `notes.replace`.

**Steps:**
- [ ] Write the failing tests, mirroring the journal replace tests in `apps/journal/tests/test_journal_tools.py`:
  - one passage replaced;
  - unmarked `old` finds marked words;
  - twice gives `ambiguous`, and `all` changes both;
  - `not_in_note`;
  - `too_long`;
  - cutting a passage;
  - a decomposed (NFD) body;
  - `notes.get` returns the whole body past the excerpt, and its miss.
- [ ] Run, implement, run, then ruff.
- [ ] Commit: `feat(notes): notes.get and notes.replace (wave 2 part 2a)`.

### Task 4: Client labels

**Files:**
- Modify:
  - `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`
  - `apps/reminders/ui/src/main/kotlin/RemindersAppEntry.kt`
  - `apps/habits/ui/src/main/kotlin/HabitsAppEntry.kt`
  - `apps/notes/ui/src/main/kotlin/NotesAppEntry.kt`
  - each app's `res/values/strings.xml` and `res/values-vi/strings.xml` when a new string is needed
  - `web/src/apps/{expenses,reminders,habits,notes}/*Logic.ts`
  - the web strings source the codegen reads (`web/src/generated/strings/*.json` are generated: find their source and regenerate)
- Test: `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt` and `web/src/apps/registry.test.ts` (both read `tools.py`; they must pass unchanged).

**Behaviour:**
- Each new tool maps to its app's existing "updated" or "deleted" label when one exists, for example `expenses.loan_update` to the loan or `expenses_tool_update` string.
- Otherwise it maps to a new string, in English and Vietnamese ("Updated a loan" / "Đã sửa khoản vay"), following the app's existing naming.

**Steps:**
- [ ] Add the mappings and strings, and regenerate the web strings if they are generated.
- [ ] Run the web tests (`cd web && npm test -- --run src/apps`) and the Android conformance test (`bash tools/local/gradle-locked.sh :app:testDebugUnitTest --tests '*AppEntryConformanceTest*'` with JAVA_HOME at JDK 21; see the gate script for the exact env).
- [ ] Commit: `feat(clients): labels for the wave 2a tools`.

### Task 5: Evals

**Files:**
- Modify: `tools/evals/tool_routing.py`. Add seeds a case needs that the harness lacks, for example a loan with repayments (the existing `loans` field may suffice), and the seven spec 2a cases.
- **Checks** read `State`, extended where needed. Loans already carry amount; funds by name; account names (`balances` keys); `reminder_times` and `reminders`; habits; notes' bodies, a new `note_bodies` field.

**Steps:**
- [ ] Add the cases.
- [ ] Run them once each with `--only` and the existing touched cases: `vi-fund/*`, `vi-lend/*`, `vi-confirm/*`, the notes and reminder cases.
- [ ] Fix descriptions for real failures.
- [ ] Commit: `test(evals): wave 2a edit cases`.

### Task 6: Review, gate, release

- [ ] Run a whole-branch review subagent, then fix what is real.
- [ ] Run `bash tools/local/gate.sh`, which covers python, android and web, with the emulator closed.
- [ ] Merge `--no-ff` into master from `C:/dev/superin`, run `bash tools/local/deploy-server.sh --skip-gate`, push, and check Vercel.
- [ ] Update the `superin-tool-contract-v2` memory.
