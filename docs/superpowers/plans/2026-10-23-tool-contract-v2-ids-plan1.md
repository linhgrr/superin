# Tool contract v2, wave 1 — Plan 1: the id contract — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every tool that acts on an existing thing takes an id (an Expenses category: its key), the model maps the user's words to that id itself, and a bad id answers one `not_found` shape with candidates across every plugin. Dispatch reports a returned `error` as a failure, and both chat traces fold a miss the model corrected into the row that worked.

**Architecture:**
- **SDK** (`server/sdk/resolve.py`, exported from `server.sdk`): `fold`, `not_found`, `exists`, `HINTS`, `NEWEST_CANDIDATES`. `fold` moves here from Expenses' `plain()`; it serves the create-time duplicate guards only (plan 3 adds search).
- **Platform:** `dispatch()` turns a dict with a top-level `error` into `DispatchResult(ok=False, error_code=…)`, drops a `display` beside it (`tool_bad_display`), and the model still reads the whole dict. `run_turn` already records no Activity row for `ok=false`. `AppContext.user_message` is removed, with its two readers (Journal `_verbatim`, Shopping `_typed`).
- **Plugins:**
  - Expenses: `category` is a `CategoryKey`; `account_id`, `fund_id`/`goal_id` and `loan_id` replace the name arguments; `expenses.accounts` is new; every name branch (`find_category`'s name match, `find_accounts`, `find_goals`, `find_loans`, the `loans` person filter) is deleted.
  - Habits: `check_in` requires `habit_id` and never creates.
  - Every update/delete miss in Expenses, Habits, Shopping, Journal, Todo, Notes and Reminders answers `not_found` with candidates.
- **Clients:** the `expenses_tool_accounts` label on both; the §1.3 trace rule in Android `ChatViewModel` and web `chatLogic`/`ChatController`, through one `startStep`/`resolveStep`/`failUnresolvedSteps`/`stepsOf` set per client that both the live stream and the history rebuild use.

**Tech Stack:** FastAPI + Beanie (Mongo 4.4 in prod), pydantic 2, pydantic-ai, pytest. Kotlin / Compose Material 3, Robolectric, JUnit4. Next.js + React + motion, vitest.

**Spec:** `docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md` at 8ef37dff. This plan covers §1–§4 and their §7 tests. §5 (plan 2, preloaded lists) and §6 (plan 3, large-entity search) are NOT in this plan. Background: `.superpowers/brainstorm/v2w1-answers.md`, `v2w1-spec-review.md`, `model-decides-audit.md`. House style: `docs/superpowers/plans/2026-10-23-expenses-income.md`.

## Global Constraints

- **The owner's rule (spec §0), verbatim:**
  - **A tool that acts on an existing thing takes an id, not a name.** The model matches the user's words to a row itself. It reads the rows from a list in its context (plan 2), from the app's list or search tool, or from the candidates of a miss.
  - **The server checks structure only:** ids, keys, ISO codes, formats, caps.
  - **A bad id answers `not_found` with candidates**, in one shape across the whole platform.
  - **A search may fold accents and case on the query the model wrote.** That is data hygiene, not interpreting the user. Nothing else folds, except the create-time duplicate guards, which are a safety net.
  - No regex or word list ever reads user text. Tools return dicts and never raise. Descriptions are ASCII.
- **Spec §1.1, the values (verbatim):**
  - `entity` is one of: `category`, `account`, `fund`, `loan`, `habit`, `expense`, `item`, `task`, `entry`, `note`, `reminder`.
  - A candidate row is `{"id": str, "name": str, ...extras}`. The extras are exactly the ones that entity's list tool shows, in the same order. A category: `{"id": key, "name", "emoji"}`, where a category's id is its key. An account: `{"id", "name", "kind", "currency", "balance"}`. A fund: `{"id", "name", "currency"}`. A loan: `{"id", "name": person, "direction", "currency", "remaining"}`. A habit: `{"id", "name"}`. A large entity's row: its list row, with the title or text under `name`.
  - Small entities (categories, accounts, funds, loans, habits) return **every row**. Large entities (expenses, incomes, shopping items, tasks, journal entries, notes, reminders) return the **20 newest rows**, plus `total` when more exist.
  - A malformed id (not 24 hex characters) gets the same `not_found`. `ScopedRepo` already collapses malformed ids, missing ids and other users' ids into `None`.
- **Owner rules, binding:**
  - **Tools return dicts and never raise.** An `AppError` inside a tool is caught and answered through the plugin's `_error`.
  - **Tool descriptions and `HINTS` are ASCII** (`server/tests/test_plugin_conformance.py`); Vietnamese phrases are written unaccented. Every test that reads a description asserts `isascii()`.
  - **No regex or word list over user text.** `fold` runs only on a duplicate guard's compare (and, in plan 3, on a search `q` the model wrote).
  - **Every UI state change animates.** The §1.3 trace change keeps the existing step motion: an adopted row stays in place (same index, same key), so the web `StepRow`'s icon cross-fade (`AnimatePresence` keyed by icon) and the Android trace's `AnimatedVisibility` and spinner run exactly as today. Nothing is added or removed from the list in one frame that was not before.
  - **Two clients, one behaviour.** `tools/lint/check_parity.py` pairs `ChatViewModelTest.kt` with `web/src/shell/chat/ChatController.test.ts`: the parity test carries the identical title on both, "a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends". `ChatScreenTest.kt`'s Compose tests already have their `parity_exceptions.txt` lines; this plan changes one body, not its title.
  - `LIVE_PUSH_TYPES` stays empty. `CUSTOM_CATEGORIES` stays `False`.
  - Never commit `app-marketing-context.md`. Never bare `git stash` (use a WIP commit). Stage explicit paths only and check `git diff --cached --stat` before each commit. Every commit ends with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- **Repo rules in `AGENTS.md` are binding.**
  - A plugin's `service/` imports only stdlib, third-party packages and `server.sdk`; data access through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`). Every new helper a plugin uses comes from `server.sdk`.
  - Never hand-edit a `generated/` folder: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`; if `web/src/generated/tokens.css` shows as modified afterwards, `git checkout -- web/src/generated/tokens.css` (line-ending noise).
  - The backend never emits prose to the user. A `hint` is model-facing, like a description.
  - Kotlin lines stay ≤ 120 columns (ktlint). Kotlin work goes through kta-* tooling when the implementer has it: Kotlin tests → `kta-unit-test`, every Kotlin diff → `kta-code-review`.
- **Copy (EN / VI), exactly:** `expenses_tool_accounts` "Checked your accounts" / "Đã xem tài khoản" (Task 3). No other string changes.
- **Old builds:** an older Android build shows the "Used Expenses" fallback for `expenses.accounts` and keeps drawing a red row over a corrected miss until the next store build. Both are accepted (spec §1.3, §4). No Play build in this plan.
- **Frugal evals (owner rule: evals cost the owner money).** Implementers write eval code only and never run it live. Only the controller runs it, once, in Task 9, with `--runs 1 --only` and exactly the case ids listed there. Never `--runs 5`.
- **Environment (this Windows machine):**
  - **pytest:** against the private Mongo on :27024, **one session at a time**. Start it if needed: `docker run -d --rm --name superin-budget-mongo -p 27024:27017 mongo:7`. Command shape: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest <path> -q -p no:cacheprovider`.
  - **Gradle:** `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`.
  - **Web:** `cd web && npm run typecheck`, `cd web && npm run lint`, `cd web && npx vitest run <path>`.
  - **Lints:** `~/.local/bin/uv.exe run ruff check server apps tools`, `~/.local/bin/uv.exe run ruff format --check server apps tools`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`, `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands: run plain single commands.
- **Rulings settled while writing this plan.** Task 8 marks each in the spec with "(plan)":
  1. **A category argument is typed `CategoryKey`** (§2.1 names the type). A string outside `^[a-z0-9_]{1,32}$` ("Ăn uống", "Food") is therefore refused by dispatch as `tool_invalid_arguments` naming the field, before the tool runs; a well-formed key that is no category ("coffee", "xe") answers `not_found("category", …)`. Ids (`account_id`, `fund_id`, `goal_id`, `loan_id`, `habit_id`, and the existing `expense_id`, `task_id`, `entry_id`, `note_id`, `item_ids`, `reminder_id`) stay plain `str`, so a malformed id reaches `ScopedRepo` and answers the same `not_found` as a missing one (§1.1).
  2. **"(or the context list)" is left out of every description in plan 1.** Plan 1 ships alone (spec §0: "each plan merges and deploys on its own"); the context list does not exist until plan 2, which adds the words with the list.
  3. **`goal_create`'s account miss overrides the hint** (`ASSETS_ONLY_HINT`), as §2.2 requires ("the hint says so"), although §1.1 reserves overrides for search misses. It is the only non-search override.
  4. **A large entity's miss lists fewer than 20 rows where 20 worst-case rows would pass dispatch's 8,000-character result cap** and cut the JSON mid-string, the reason `apps/notes/service/tools.py`'s `SEARCH_LIMIT` comment gives. Measured with every field at its cap: an expense row is 428 characters → 15 rows; a task 679 (a title may be 500) → 10; a reminder about 600 → 10; a note about 1,460 → 5 (`SEARCH_LIMIT`). Journal entries (375, `LIST_CAP`'s measure) and shopping items (200) keep 20. Each adds `total` as usual.
  5. **"Newest" per large entity:** expenses by `spent_on` then `_id` (as `expenses.list`); tasks by `created_at` then `_id`, done or not, since `todo.update` can reopen one; journal entries by `day`, `created_at`, `_id` (as `journal.list`); notes by `updated_at`, `_id` (as `notes.list`); shopping items still to buy, newest added first; reminders in `reminders.list`'s order (next to fire first), since a schedule carries no creation time a tool can read.
  6. **§3.4 moves into Task 1** with the `user_message` removal: `_verbatim` and `_typed` are the field's only readers, so the field cannot go without them.
  7. **`exists`' default hint** is "The user already has one with that name. Offer to use or change that one; never create a second one unasked." `goal_create` passes the compact goal row (`_goal_row`), so `exists` carries `id`, `name`, `currency`, `progress`, `target`, … as `goal_exists`' `goal` did.
  8. **The trace keeps a miss as `ok == null` plus a `missed` flag** rather than a third colour state: the renderers draw `ok == null` as running already, so neither `ChatToolTrace.kt` nor `ChatToolTrace.tsx` changes, and the existing motion is untouched.
  9. **`habits.check_in`'s answer drops `created`**: it can no longer create. `habits.create` keeps it.
  10. **A shopping partial miss lists candidates read after the write**, so an item this call just ticked off is not offered again.
  11. **The routing eval installs Habits only for the case that seeds a habit**, and seeds Expenses' categories explicitly every run, so every other case keeps today's tool list and data.

---

## File structure

```
server/sdk/resolve.py (new)                fold, not_found, exists, HINTS, NEWEST_CANDIDATES
server/sdk/__init__.py                     exports them
server/sdk/context.py                      AppContext.user_message removed
server/agent/dispatch.py                   a returned `error` is ok=False; no card beside it
server/agent/loop.py                       no replace(ctx, user_message=…)
server/tests/test_sdk_resolve.py (new)     the SDK half's tests
server/tests/test_tool_dispatch.py         the failure flag, the dropped card
server/tests/test_agent_loop.py            no action for a returned error; no user_message
apps/expenses/service/models.py            CategoryRef deleted
apps/expenses/service/categories.py        plain() deleted; find_category by key only
apps/expenses/service/accounts.py          find_accounts deleted
apps/expenses/service/goals.py             find_goals deleted
apps/expenses/service/loans.py             find_loans deleted; people_of exact
apps/expenses/service/tools.py             CategoryKey; expenses.accounts; account_id, fund_id, goal_id, loan_id;
                                           not_found/exists everywhere; descriptions
apps/expenses/tests/test_expenses_tools.py, test_expenses_accounts.py, test_expenses_goals.py, test_expenses_loans.py
apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt, ui/src/main/res/values{,-vi}/strings.xml   the label
web/src/apps/expenses/expensesLogic.ts     the label; web/src/generated/strings (codegen)
apps/habits/service/streaks.py, tools.py   named() folds; check_in by id only; not_found
apps/shopping/service/items.py, tools.py   _key folds; _typed gone; check/remove candidates
apps/journal/service/tools.py              _verbatim gone; not_found with candidates
apps/todo/service/tools.py, apps/notes/service/tools.py, apps/reminders/service/tools.py   not_found with candidates
apps/{habits,shopping,journal,todo,notes,reminders}/tests/…   their tests
app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt      ToolStep.missed, startStep, resolveStep, stepsOf
app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt, ChatScreenTest.kt
web/src/shell/chat/chatLogic.ts, ChatController.ts, ChatController.test.ts, chatLogic.test.ts
tools/evals/tool_routing.py                seeds per case; seven new cases
docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md, 2026-10-22-expenses-funds-design.md,
2026-10-23-tool-contract-v2-ids-design.md  amendments and "(plan)" marks
```

## Task order and shared files

Run the tasks strictly in order, one implementer at a time (memory `sdd-no-parallel-implementers.md`). These files are touched by more than one task, which is why:

| File | Tasks |
|---|---|
| `apps/expenses/service/tools.py` | 2, 3, 4, 6 |
| `apps/expenses/tests/test_expenses_tools.py` | 1, 2, 3, 4, 6 |
| `apps/expenses/service/accounts.py`, `goals.py`, `loans.py` | 2 (plain → fold), then 3 (accounts), 4 (goals, loans) |
| `apps/journal/service/tools.py`, `apps/journal/tests/test_journal_tools.py` | 1, 5 |
| `apps/shopping/service/tools.py`, `apps/shopping/tests/test_shopping_tools.py` | 1, 5 |
| `server/sdk/resolve.py` | 1 (every later task imports it) |
| `docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md` | 8 |

---

### Task 1: Platform — `server/sdk/resolve.py`, the dispatch failure flag, and `ctx.user_message` out with its two readers

**Files:**
- Create: `server/sdk/resolve.py`, `server/tests/test_sdk_resolve.py`
- Modify: `server/sdk/__init__.py`, `server/agent/dispatch.py`, `server/sdk/context.py:175-179`, `server/agent/loop.py:32,225-227`
- Modify: `apps/journal/service/tools.py`, `apps/shopping/service/tools.py`
- Test: `server/tests/test_tool_dispatch.py`, `server/tests/test_agent_loop.py`, `apps/journal/tests/test_journal_tools.py`, `apps/shopping/tests/test_shopping_tools.py`, `apps/expenses/tests/test_expenses_tools.py` (its `ctx` helper only)

**Interfaces:**
- Consumes: nothing new.
- Produces (every later task imports these from `server.sdk`):
  - `fold(text: str) -> str`
  - `not_found(entity: str, candidates: list[dict], *, total: int | None = None, hint: str | None = None) -> dict` → `{"error": "not_found", "entity", "candidates", "hint"}` plus `"total"` only when `total > len(candidates)`; raises `ValueError` for an entity outside `HINTS` (a programming error, never a model's).
  - `exists(entity: str, row: dict, *, hint: str | None = None) -> dict` → `{"error": "exists", "entity", **row, "hint"}`.
  - `HINTS: dict[str, str]` (the eleven entities), `NEWEST_CANDIDATES = 20`.
  - `dispatch()` returns `DispatchResult(ok=False, error_code=<result["error"]>, payload=<the dict>, serialized=…, card=None)` for any dict result with a top-level `"error"`.
  - `AppContext` has no `user_message`.

- [ ] **Step 1: Write the failing tests**

Create `server/tests/test_sdk_resolve.py`:

```python
"""The id contract's SDK half (tool contract v2 spec §1.1, §7 Platform)."""

import pytest

from server.sdk import HINTS, NEWEST_CANDIDATES, exists, fold, not_found

ENTITIES = {"category", "account", "fund", "loan", "habit", "expense", "item", "task", "entry", "note", "reminder"}


def test_fold_folds_vietnamese_marks_the_d_stroke_case_and_spacing_and_only_those():
    assert fold("  Đọc   SÁCH ") == "doc sach"
    assert fold("Cà Phê") == fold("ca phe") == "ca phe"
    assert fold("Quỹ\tkhẩn  cấp\n") == "quy khan cap"
    # Nothing else: digits, punctuation and the words themselves stay, so an abbreviation is not its name.
    assert fold("Tết 2026!") == "tet 2026!"
    assert fold("VCB") != fold("Vietcombank")


def test_not_found_lists_every_candidate_for_a_small_entity():
    rows = [{"id": f"{n:024x}", "name": f"Fund {n}", "currency": "VND"} for n in range(25)]
    expected = {"error": "not_found", "entity": "fund", "candidates": rows, "hint": HINTS["fund"]}
    assert not_found("fund", rows) == expected


def test_not_found_gives_a_large_entity_its_newest_rows_and_a_total_only_when_more_exist():
    rows = [{"id": f"{n:024x}", "name": f"Expense {n}"} for n in range(NEWEST_CANDIDATES)]
    assert NEWEST_CANDIDATES == 20
    out = not_found("expense", rows, total=57)
    assert list(out) == ["error", "entity", "candidates", "hint", "total"] and out["total"] == 57
    assert "total" not in not_found("expense", rows, total=20)
    assert "total" not in not_found("expense", rows)


def test_every_entity_has_one_fixed_ascii_hint_and_a_call_may_override_it():
    assert set(HINTS) == ENTITIES
    assert all(hint.isascii() for hint in HINTS.values())
    assert "call again with its key" in HINTS["category"] and "expenses.category_create" in HINTS["category"]
    assert HINTS["fund"].startswith("No fund has that id.") and "habits.create" in HINTS["habit"]
    assert not_found("task", [], hint="Nothing matches q.")["hint"] == "Nothing matches q."
    with pytest.raises(ValueError, match="income"):
        not_found("income", [])


def test_exists_carries_the_rows_id_and_its_extras():
    row = {"id": "a" * 24, "name": "Tết", "currency": "VND", "target": "10000000"}
    out = exists("fund", row)
    assert list(out) == ["error", "entity", "id", "name", "currency", "target", "hint"]
    assert (out["error"], out["entity"], out["id"], out["target"]) == ("exists", "fund", "a" * 24, "10000000")
    assert out["hint"].isascii()
    assert exists("fund", row, hint="Ask first.")["hint"] == "Ask first."
```

In `server/tests/test_tool_dispatch.py`, change the imports to:

```python
import json
from datetime import UTC, datetime

from pydantic import BaseModel

import server.agent.dispatch as dispatch_module
from server.agent.dispatch import dispatch
from server.sdk import AppContext, UtcMillis, tool
```

and add at the end of the file:

```python
@tool("t.miss", "answer a miss, with a card the tool should not have added")
async def miss(ctx: AppContext) -> dict:
    return {
        "error": "not_found",
        "entity": "task",
        "candidates": [{"id": "a" * 24, "name": "Mua sữa"}],
        "hint": "Pick one.",
        "display": {"app_id": "todo", "title": "never shown"},
    }


async def test_a_returned_error_is_a_failure_the_model_still_reads_whole():
    # Contract v2 §1.2: Activity and the trace see a failure; the model sees everything but the card.
    result = await dispatch(miss.__tool__, CTX, {})
    assert result.ok is False and result.error_code == "not_found"
    assert result.payload == {
        "error": "not_found",
        "entity": "task",
        "candidates": [{"id": "a" * 24, "name": "Mua sữa"}],
        "hint": "Pick one.",
    }
    assert json.loads(result.serialized) == result.payload


async def test_a_failed_result_carries_no_card_and_says_so_in_the_log(monkeypatch):
    seen: list[str] = []

    class Spy:
        def warning(self, event: str, **_: object) -> None:
            seen.append(event)

    monkeypatch.setattr(dispatch_module, "logger", Spy())
    result = await dispatch(miss.__tool__, CTX, {})
    assert result.card is None and "display" not in result.serialized
    assert seen == ["tool_bad_display"]
```

In `server/tests/test_agent_loop.py`:
- Add `from dataclasses import fields` after `import gc`.
- Delete the `SEEN` list, the `todo_peek` tool and `test_a_tool_sees_the_chat_message_it_answers`.
- After the `todo_list` tool, add:

```python
@tool("todo.miss", "answers a miss as a dict")
async def todo_miss(ctx: AppContext, task_id: str) -> dict:
    return {"error": "not_found", "entity": "task", "candidates": [], "hint": "Ask the user."}
```

- Where `test_a_tool_sees_the_chat_message_it_answers` was, add:

```python
def test_a_tool_context_carries_no_chat_message():
    # Contract v2 §1.4: no tool reads the user's text, so the platform no longer hands it over.
    assert "user_message" not in {f.name for f in fields(AppContext)}
```

- After `test_reads_and_failures_are_not_activity`, add:

```python
async def test_a_returned_error_is_a_failed_step_and_not_activity(agent_db):
    # Contract v2 §1.2: a miss answered as a dict is no action, and its step finishes ok=false, live and stored.
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.miss"), {"task_id": "x"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [todo_miss.__tool__], Settings(), NoopMemory(), model=model)
    )
    assert [(e.tool, e.ok) for e in events if e.type == "tool_finished"] == [("todo.miss", False)]
    assert await CTX.repo(AgentAction).find().count() == 0
    stored = await CTX.repo(Message).find_one(Message.role == "assistant")
    assert [(c.tool, c.ok) for c in stored.tool_calls] == [("todo.miss", False)]
```

In `apps/expenses/tests/test_expenses_tools.py`, replace the `ctx` helper with:

```python
def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone)
```

In `apps/journal/tests/test_journal_tools.py`:
- Remove `import unicodedata`.
- Replace the `ctx` helper with:

```python
def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="journal", timezone=timezone)
```

- Replace `test_the_text_is_stored_byte_for_byte_from_the_message` with:

```python
async def test_the_text_is_stored_byte_for_byte(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    out = await t.journal_write(c, VIETNAMESE, "good", date(2026, 10, 5))
    assert out["text"].encode("utf-8") == VIETNAMESE.encode("utf-8")
    listed = await t.journal_list(c, month="2026-10")
    assert listed[0]["text"].encode("utf-8") == VIETNAMESE.encode("utf-8")
```

- Delete `test_write_accepts_the_users_own_words`, `test_write_refuses_text_that_is_not_the_users_own_words` (both with their `@pytest.mark.parametrize`), `test_without_a_chat_message_there_is_nothing_to_check_against` and `test_update_refuses_text_that_is_not_in_the_message`. In their place, add:

```python
async def test_write_keeps_the_models_text_with_no_verbatim_check(journal_client, journal_user):
    # Contract v2 §3.4: no check reads the user's message; "the user's own words" is the description's instruction.
    t, c = tools(), ctx(journal_user)
    out = await t.journal_write(c, "Finished my project, then ran.", "good", date(2026, 10, 5))
    assert out["text"] == "Finished my project, then ran."
    updated = await t.journal_update(c, out["id"], text="hôm nay mệt quá")
    assert updated["text"] == "hôm nay mệt quá"
```

- In `test_update_changes_fields_and_cards_updated`, replace `c = ctx(journal_user, user_message="change it to: went for a long run")` with `c = ctx(journal_user)`.
- Replace `test_the_model_sees_mood_as_an_enum_and_is_told_to_copy_the_words` with:

```python
async def test_the_model_sees_mood_as_an_enum_and_is_told_to_keep_the_users_words(journal_client):
    tool = tools().journal_write.__tool__
    assert set(tool.params_schema["properties"]["mood"]["enum"]) == {"great", "good", "okay", "low", "bad"}
    assert tool.params_schema["required"] == ["text", "mood"]
    assert "the user's own words" in tool.description and "Never rewrite" in tool.description
    for t in tools().TOOLS:
        assert "verbatim" not in t.__tool__.description and t.__tool__.description.isascii()
    assert "leave it out for today" not in tools().journal_update.__tool__.description.lower()
```

In `apps/shopping/tests/test_shopping_tools.py`:
- Replace the `ctx` helper with:

```python
def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="shopping")
```

- In `test_three_items_are_added_and_the_card_lists_them`, replace `ctx(shopping_user, "Add eggs, milk and bread"),` with `ctx(shopping_user),`.
- Delete `test_a_quantity_the_user_did_not_type_is_dropped`, `test_a_quantity_matches_across_case_spacing_and_vietnamese_marks` and `test_off_a_chat_turn_a_quantity_is_kept`. In their place, add:

```python
async def test_add_keeps_a_quantity_that_is_not_in_the_message(tools, shopping_user):
    # Contract v2 §3.4: no evidence check reads the message; the description says never make one up.
    result = await add(
        tools,
        ctx(shopping_user),
        thing("eggs", "dairy_eggs", quantity="12"),
        thing("milk", "dairy_eggs", quantity="1 litre"),
    )
    assert await stored(shopping_user) == {"eggs": "12", "milk": "1 litre"}
    assert [a["quantity"] for a in result.payload["added"]] == ["12", "1 litre"]
```

- Replace `test_a_full_list_refuses_the_add_with_no_card` with:

```python
async def test_a_full_list_refuses_the_add_with_no_card(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(300)])
    result = await dispatch(tools.shopping_add.__tool__, ctx(shopping_user), {"items": [thing("one more")]})
    # A returned error is a failed call (contract v2 §1.2), and a failed call has no card.
    assert result.ok is False and result.error_code == "list_full"
    assert result.payload == {"error": "list_full"} and result.card is None
```

- In `test_the_add_description_steers_the_model`, replace `assert "exactly as the user typed it" in description` with `assert "exactly as the user typed it" in description and "never make one up" in description`.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest server/tests/test_sdk_resolve.py server/tests/test_tool_dispatch.py server/tests/test_agent_loop.py apps/journal/tests/test_journal_tools.py apps/shopping/tests/test_shopping_tools.py -q -p no:cacheprovider`
Expected: FAIL.
- `test_sdk_resolve.py` fails to collect: `ImportError: cannot import name 'HINTS' from 'server.sdk'`.
- `test_a_returned_error_is_a_failure_the_model_still_reads_whole`: `assert True is False`.
- `test_a_failed_result_carries_no_card_and_says_so_in_the_log`: `seen == []`.
- `test_a_tool_context_carries_no_chat_message`: `'user_message' in {...}`.
- `test_a_returned_error_is_a_failed_step_and_not_activity`: `[('todo.miss', True)]`.
- `test_the_model_sees_mood_as_an_enum_and_is_told_to_keep_the_users_words`: `'verbatim' in ...`.
- `test_a_full_list_refuses_the_add_with_no_card`: `assert True is False`.
The rest pass.

- [ ] **Step 3: Write `server/sdk/resolve.py` and export it**

Create `server/sdk/resolve.py`:

```python
"""The id contract (tool contract v2 spec §1.1).

A tool that acts on an existing thing takes an id, never a name: the model matches the user's words to a row itself.
A bad id, whether malformed, missing or another user's, answers `not_found` with candidates, in one shape for every
plugin. `fold` is data hygiene on a string the model wrote and the create-time duplicate guards' compare; nothing here
reads the user's message.
"""

import unicodedata

# A large entity's candidates (spec §1.1): its newest rows, with `total` when there are more.
NEWEST_CANDIDATES = 20

_ASK = "Pick the right one from candidates and call again with its id; if none is what the user meant, ask them."
# One fixed sentence per entity, all in one voice. ASCII: the model reads them, as it reads the descriptions.
HINTS: dict[str, str] = {
    "category": (
        "No category has that key. Pick the right one from candidates and call again with its key; to make a new one"
        " use expenses.category_create."
    ),
    "account": f"No account has that id. {_ASK}",
    "fund": f"No fund has that id. {_ASK}",
    "loan": f"No loan has that id. {_ASK}",
    "habit": (
        "No habit has that id. Pick the right one from candidates and call again with its id; to start tracking"
        " something new use habits.create."
    ),
    "expense": f"No expense has that id. {_ASK}",
    "item": f"No item has that id. {_ASK}",
    "task": f"No task has that id. {_ASK}",
    "entry": f"No journal entry has that id. {_ASK}",
    "note": f"No note has that id. {_ASK}",
    "reminder": f"No reminder has that id. {_ASK}",
}
_EXISTS = "The user already has one with that name. Offer to use or change that one; never create a second one unasked."


def fold(text: str) -> str:
    """Case, Vietnamese marks, the d-stroke and spacing do not count: "Cà Phê" and " ca  phe" fold alike.

    Two uses only (spec §1.1): a search `q` the model wrote (plan 3) and the create-time duplicate guards.
    """
    folded = unicodedata.normalize("NFKD", text.casefold().replace("đ", "d"))
    return " ".join("".join(c for c in folded if not unicodedata.combining(c)).split())


def not_found(entity: str, candidates: list[dict], *, total: int | None = None, hint: str | None = None) -> dict:
    """The answer to an id that is no row of the user's. Each candidate is `{"id", "name", ...}` with the extras the
    entity's list tool shows; `total` is added only when the user has more rows than are listed."""
    if entity not in HINTS:
        raise ValueError(f"not_found: unknown entity {entity!r}")
    out = {"error": "not_found", "entity": entity, "candidates": candidates, "hint": hint or HINTS[entity]}
    if total is not None and total > len(candidates):
        out["total"] = total
    return out


def exists(entity: str, row: dict, *, hint: str | None = None) -> dict:
    """A create whose twin would be harmful (spec §3.3): the row the user already has, its `id` and `name` first."""
    if entity not in HINTS:
        raise ValueError(f"exists: unknown entity {entity!r}")
    return {"error": "exists", "entity": entity, **row, "hint": hint or _EXISTS}
```

Replace `server/sdk/__init__.py` with:

```python
from server.errors import AppError
from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, Page, decode_cursor, encode_cursor
from server.sdk.context import AppContext, ScopedRepo, get_app_context
from server.sdk.datetime_utils import UtcMillis, as_utc, utc_now
from server.sdk.manifest import AppManifest, load_manifest
from server.sdk.resolve import HINTS, NEWEST_CANDIDATES, exists, fold, not_found
from server.sdk.schedules import Repeat, Schedule
from server.sdk.tools import ToolDef, tool
from server.sdk.triggers import TriggerEvent

__all__ = [
    "DEFAULT_LIMIT",
    "HINTS",
    "MAX_LIMIT",
    "NEWEST_CANDIDATES",
    "AppContext",
    "AppError",
    "AppManifest",
    "Page",
    "Repeat",
    "Schedule",
    "ScopedRepo",
    "ToolDef",
    "TriggerEvent",
    "UtcMillis",
    "as_utc",
    "decode_cursor",
    "encode_cursor",
    "exists",
    "fold",
    "get_app_context",
    "load_manifest",
    "not_found",
    "tool",
    "utc_now",
]
```

- [ ] **Step 4: Dispatch reports a returned error as a failure**

In `server/agent/dispatch.py`, in the module docstring, change "Three jobs the agent loop must not have to think about:" to "Four jobs the agent loop must not have to think about:". Then, after item 3 ("**Bound the result.** …"), add:

```
4. **Report a returned error as a failure** (tool contract v2 §1.2). A tool
   answers a miss, a refusal or a question as a dict with a top-level
   `error` rather than raising; the loop must not count it as an action.
```

Then, in `dispatch()`, between the `except Exception:` block that returns `tool_failed` and `card = None`, insert:

```python
    if isinstance(result, dict) and "error" in result:
        # A failure to the loop -- no Activity row, a step the clients end red unless a later call of the same tool
        # corrects it -- though the model reads all of it, candidates and hint included. A failed call carries no card.
        if result.pop("display", None) is not None:
            logger.warning("tool_bad_display", tool=tool_def.name, app_id=_app_id(tool_def))
        serialized, fit = _serialize(result, max_result_chars)
        return DispatchResult(
            ok=False, payload=result, serialized=serialized, error_code=str(result["error"]), truncated=not fit
        )

```

- [ ] **Step 5: `user_message` leaves the SDK, with its two readers**

In `server/sdk/context.py`, delete these lines from `AppContext`:

```python
    # The chat message this tool call answers; set by run_turn for chat turns only, None on REST,
    # triggers and the notification composer. For checking that an argument quotes the user
    # (Journal's verbatim text), never for parsing the message in the model's place.
    user_message: str | None = None
```

In `server/agent/loop.py`, delete `from dataclasses import replace` and replace

```python
        tools, by_wire = build_toolset(
            tool_defs, replace(ctx, user_message=request.message), settings.tool_max_result_chars
        )
```

with

```python
        tools, by_wire = build_toolset(tool_defs, ctx, settings.tool_max_result_chars)
```

In `apps/journal/service/tools.py`:
- Delete `import unicodedata`, `_plain` and `_verbatim` (with their comments).
- Replace `_TEXT` with:

```python
_TEXT = (
    " text is the user's own words, as typed: drop only a leading instruction such as"
    ' "journal:" or "write in my journal that". Never rewrite, summarize, correct, translate or add to them.'
)
```

- In `journal_write`, delete the two lines `if not _verbatim(text, ctx.user_message):` / `return {"error": "text_not_verbatim"}`.
- In `journal_update`, delete the two lines `if text is not None and not _verbatim(text, ctx.user_message):` / `return {"error": "text_not_verbatim"}`.

In `apps/shopping/service/tools.py`:
- Delete `import unicodedata`, `_squash` and `_typed` (with their comments).
- Replace `shopping_add`'s body's first two lines

```python
    # Dropped rather than asked about: a missing quantity costs nothing, an invented one is wrong.
    wanted = [i if _typed(i.quantity, ctx.user_message) else i.model_copy(update={"quantity": None}) for i in items]
    done = await add_items(ctx, wanted)
```

with

```python
    # The quantity the model passed, as it passed it (contract v2 §3.4): the description says never make one up.
    done = await add_items(ctx, items)
```

- [ ] **Step 6: Run the tests to verify they pass, and nothing else broke**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest server/tests apps -q -p no:cacheprovider`
Expected: PASS, every existing test included. (A plugin test that dispatches a tool answering an `error` and asserts `ok` would fail here; the only one, Shopping's full list, was rewritten in Step 1.)
Run: `~/.local/bin/uv.exe run ruff check server apps`, `~/.local/bin/uv.exe run ruff format --check server apps`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean. If `ruff format` reflows a line, run `~/.local/bin/uv.exe run ruff format server apps` and rerun the tests.

- [ ] **Step 7: Commit**

```bash
git add server/sdk/resolve.py server/sdk/__init__.py server/sdk/context.py server/agent/dispatch.py server/agent/loop.py server/tests/test_sdk_resolve.py server/tests/test_tool_dispatch.py server/tests/test_agent_loop.py apps/journal/service/tools.py apps/journal/tests/test_journal_tools.py apps/shopping/service/tools.py apps/shopping/tests/test_shopping_tools.py apps/expenses/tests/test_expenses_tools.py
git diff --cached --stat
git commit -m "feat(sdk): the id contract's not_found/exists/fold; a returned error is a failed call

user_message leaves AppContext with its two readers, Journal's verbatim check and
Shopping's typed-quantity check (tool contract v2 §1.1, §1.2, §1.4, §3.4).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Expenses categories — the key only

**Files:**
- Modify: `apps/expenses/service/models.py:31-32` (delete `CategoryRef`), `apps/expenses/service/categories.py`, `apps/expenses/service/tools.py`
- Modify (mechanical, `plain` → `fold`): `apps/expenses/service/accounts.py`, `apps/expenses/service/goals.py`, `apps/expenses/service/loans.py`
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes: `not_found`, `fold`, `HINTS` from Task 1.
- Produces:
  - `categories.find_category(rows: list[ExpenseCategory], key: str) -> ExpenseCategory | None` (key only).
  - `tools._category_candidate(row: ExpenseCategory) -> dict` → `{"id": key, "name": <name or English label>, "emoji"}`.
  - `tools._resolve(ctx, key: str) -> tuple[ExpenseCategory | None, dict | None]` (the dict is `not_found("category", every row)`).
  - Tool signatures: `expenses.log(amount, title, category: CategoryKey, currency?, spent_on?, fund?)`, `expenses.list(month?, category: CategoryKey | None, limit)`, `expenses.update(expense_id, …, category: CategoryKey | None, …)`, `expenses.category_update(category: CategoryKey, name?, emoji?)`, `expenses.category_delete(category: CategoryKey)`, `expenses.budget_set(currency, limits: dict[CategoryKey, Limit], month?)`.
  - `accounts.py`, `goals.py`, `loans.py` import `fold` from `server.sdk`; `categories.plain` no longer exists.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_tools.py`, change `from server.sdk import AppContext` to `from server.sdk import HINTS, AppContext, not_found`.

Add one case to `test_dispatch_rejects_what_rest_rejects`'s parametrize list, after the `" "` category:

```python
        {"amount": "5", "currency": "USD", "title": "x", "category": "Ăn uống"},
```

Replace `test_the_model_sees_amount_as_a_string_and_category_as_free_text` with:

```python
async def test_the_model_sees_amount_as_a_string_and_category_as_a_key(expenses_client):
    schema = tools().expenses_log.__tool__.params_schema
    assert schema["properties"]["amount"]["type"] == "string"
    category = schema["properties"]["category"]
    assert (category["type"], category["pattern"]) == ("string", "^[a-z0-9_]{1,32}$") and "enum" not in category


async def test_dispatch_refuses_a_budget_keyed_by_a_name(expenses_client, expenses_user):
    args = {"currency": "VND", "limits": {"Food": "1"}}
    result = await dispatch(tools().expenses_budget_set.__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"
```

Replace `test_log_takes_a_category_by_name_and_the_card_carries_its_look` and `test_an_unknown_category_lists_the_users_categories_and_writes_nothing` with:

```python
async def test_log_takes_a_category_by_key_and_the_card_carries_its_look(expenses_client, expenses_user):
    t = tools()
    await expenses_client.put("/v1/apps/expenses/categories/food", json={"name": "Ăn uống", "emoji": "🍜"})
    out = await t.expenses_log(ctx(expenses_user), Decimal("45000"), "Bún chả", "food", "VND", date(2026, 10, 5))
    assert out["category"] == "food"
    assert out["display"]["params"]["categoryName"] == "Ăn uống"
    assert out["display"]["params"]["categoryEmoji"] == "🍜"


async def test_a_category_resolves_by_key_only_and_a_renamed_default_no_longer_answers_to_its_old_name(
    expenses_client, expenses_user
):
    t, c, day = tools(), ctx(expenses_user), date(2026, 10, 5)
    await expenses_client.put("/v1/apps/expenses/categories/shopping", json={"name": "Food", "emoji": None})
    # "food" is Food's key, never the renamed Shopping's label: the model passes shopping for that one.
    assert (await t.expenses_log(c, Decimal("1"), "Chợ", "food", "VND", day))["category"] == "food"
    assert (await t.expenses_log(c, Decimal("1"), "Áo", "shopping", "VND", day))["category"] == "shopping"
    await expenses_client.put("/v1/apps/expenses/categories/transport", json={"name": "Xe", "emoji": None})
    # A renamed default's new name is no key either.
    miss = await t.expenses_log(c, Decimal("1"), "Grab", "xe", "VND", day)
    assert miss == not_found(
        "category",
        [
            {"id": "food", "name": "Food", "emoji": None},
            {"id": "transport", "name": "Xe", "emoji": None},
            {"id": "shopping", "name": "Food", "emoji": None},
            {"id": "bills", "name": "Bills", "emoji": None},
            {"id": "entertainment", "name": "Entertainment", "emoji": None},
            {"id": "health", "name": "Health", "emoji": None},
            {"id": "other", "name": "Other", "emoji": None},
        ],
    )
    assert await t.expenses_list(c, month="2026-10", category="xe") == miss
    assert len(await t.expenses_list(c, month="2026-10")) == 2


async def test_an_unknown_category_key_lists_every_category_and_writes_nothing(expenses_client, expenses_user):
    t = tools()
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "Latte", "coffee", "USD", date(2026, 10, 5))
    assert (out["error"], out["entity"], out["hint"]) == ("not_found", "category", HINTS["category"])
    assert [c["id"] for c in out["candidates"]] == ALL
    assert out["candidates"][0] == {"id": "food", "name": "Food", "emoji": None}
    assert await t.expenses_list(ctx(expenses_user), month="2026-10") == []
```

Replace `test_category_tools_create_rename_and_delete` with:

```python
async def test_category_tools_create_rename_and_delete_by_key(expenses_client, expenses_user, monkeypatch):
    t = tools()
    assert (await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")) == {"error": "custom_categories_off"}
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    made = await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")
    assert made["name"] == "Coffee" and made["is_default"] is False
    renamed = await t.expenses_category_update(ctx(expenses_user), made["key"], name="Cà phê")
    assert renamed["name"] == "Cà phê" and renamed["emoji"] == "☕"
    # Its name is no key: only made["key"] finds it.
    assert (await t.expenses_category_update(ctx(expenses_user), "coffee", name="x"))["error"] == "not_found"
    await t.expenses_log(ctx(expenses_user), Decimal("3"), "Latte", made["key"], "USD", date(2026, 10, 5))
    assert await t.expenses_category_delete(ctx(expenses_user), made["key"]) == {
        "deleted": made["key"],
        "moved_expenses": 1,
    }
    assert await t.expenses_category_delete(ctx(expenses_user), "other") == {"error": "category_locked"}
    assert (await t.expenses_categories(ctx(expenses_user)))[-1]["key"] == "other"
```

In `test_budget_set_takes_names_and_returns_the_budget_and_a_card`, replace the name and the first five lines so the test starts:

```python
async def test_budget_set_takes_keys_and_returns_the_budget_and_a_card(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 10))
    limits = {k: Decimal(0) for k in ALL} | {"food": Decimal("3000000")}
    out = await t.expenses_budget_set(c, "VND", limits, None)
```

(the old `| {"Food": Decimal("3000000")}` line and `del limits["food"]` go; the rest of the test stays).

Replace `test_budget_set_with_an_unknown_category_lists_the_users` with:

```python
async def test_budget_set_with_an_unknown_key_lists_every_category_and_saves_nothing(expenses_client, expenses_user):
    out = await tools().expenses_budget_set(ctx(expenses_user), "VND", {"rent": Decimal("1")}, "2026-10")
    assert (out["error"], out["entity"]) == ("not_found", "category")
    assert [c["id"] for c in out["candidates"]] == ALL
    assert await budgets_module().versions(ctx(expenses_user)) == []
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`
Expected: FAIL.
- `test_dispatch_rejects_what_rest_rejects[args4]` ("Ăn uống"): `assert True is False` — the free-text `CategoryRef` accepts it.
- `test_the_model_sees_amount_as_a_string_and_category_as_a_key`: `KeyError: 'pattern'`.
- `test_dispatch_refuses_a_budget_keyed_by_a_name`: `'confirm_suggestions' == 'tool_invalid_arguments'`.
- `test_a_category_resolves_by_key_only_…`: `"xe"` resolves to transport by its name, so `miss` is a logged expense.
- `test_an_unknown_category_key_lists_every_category_and_writes_nothing`, `test_budget_set_with_an_unknown_key_…`: `KeyError: 'entity'` (today's `unknown_category` shape).
- `test_category_tools_create_rename_and_delete_by_key`: `"coffee"` finds the category by name, so no `not_found`.

- [ ] **Step 3: Categories match by key only; `plain` leaves Expenses**

In `apps/expenses/service/models.py`, delete:

```python
# What a tool may say instead of a key: the user's name for it (categories.find_category).
CategoryRef = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
```

In `apps/expenses/service/categories.py`:
- Replace the module docstring with `"""The user's own categories (spec §1): seeded defaults, lookup by key, and the rules REST and the tools share."""`.
- Delete `import unicodedata` and the whole `plain` function.
- The comment above `DEFAULTS` becomes `# The seven seeded keys in their order, with the English label a tool speaks for a default never renamed.`
- Replace `find_category` with:

```python
def find_category(rows: list[ExpenseCategory], key: str) -> ExpenseCategory | None:
    """The row with this key. A name never matches (tool contract v2 §2.1): the model maps the user's words to a key."""
    return next((row for row in rows if row.key == key), None)
```

In `apps/expenses/service/accounts.py`: change `from server.sdk import AppContext, AppError` to `from server.sdk import AppContext, AppError, fold`, delete `from .categories import plain`, and in `find_accounts` replace `wanted = plain(text)` with `wanted = fold(text)` and `plain(r.name) == wanted` with `fold(r.name) == wanted`. (Task 3 deletes `find_accounts`.)

In `apps/expenses/service/goals.py`: the same import change, delete `from .categories import plain`, and in `find_goals` replace `plain(` with `fold(` (two places). (Task 4 deletes `find_goals`.)

In `apps/expenses/service/loans.py`: the same import change, delete `from .categories import plain`, and replace `plain(` with `fold(` in `people_of` (one place) and `find_loans` (two places). (Task 4 deletes `find_loans` and makes `people_of` exact.)

- [ ] **Step 4: The tools take a key**

In `apps/expenses/service/tools.py`:
- Change `from server.sdk import AppContext, AppError, tool` to `from server.sdk import AppContext, AppError, fold, not_found, tool`.
- Delete `from .categories import plain as _plain`, and replace the remaining `_plain(` calls with `fold(`: in `expenses_loans` (`wanted = fold(person)` and `fold(r.person) == wanted`) and in `expenses_goal_create` (`fold(r.name) == fold(name)`).
- In the `.models` import list, replace `CategoryRef,` with `CategoryKey,` (sorted: `CategoryEmoji, CategoryIn, CategoryKey, CategoryName`).
- Replace `_CATEGORY` with:

```python
_CATEGORY = (
    " category is its key from expenses.categories: match the user's words to a category name yourself, then pass"
    " that row's key. When none fits, ask the user whether to create one -- never create one they did not ask for."
    " The result not_found lists the user's categories as candidates."
)
```

- Replace `_resolve` with:

```python
def _category_candidate(row: ExpenseCategory) -> dict:
    # A category's id is its key (tool contract v2 §2.1); a default never renamed is named by its English label.
    return {"id": row.key, "name": _category_row(row)["name"], "emoji": row.emoji}


async def _resolve(ctx: AppContext, key: str) -> tuple[ExpenseCategory | None, dict | None]:
    rows = await user_categories(ctx)
    row = find_category(rows, key)
    return row, None if row else not_found("category", [_category_candidate(r) for r in rows])
```

- In `expenses_log`, `category: CategoryRef,` becomes `category: CategoryKey,`.
- `expenses.list`'s description `"category narrows it to one category (key or name)."` becomes `"category narrows it to one category, by its key."`, and its `category: CategoryRef | None = None` becomes `category: CategoryKey | None = None`.
- In `expenses_update`, `category: CategoryRef | None = None,` becomes `category: CategoryKey | None = None,`.
- `expenses.category_update`'s description becomes `"Rename a category or change its emoji. category is its key from expenses.categories; leave out what stays the same."`, and its `category: CategoryRef` becomes `category: CategoryKey`.
- `expenses_category_delete(ctx: AppContext, category: CategoryRef)` becomes `expenses_category_delete(ctx: AppContext, category: CategoryKey)`.
- In `expenses.budget_set`'s description, `"Set the user's budget in one currency. limits maps every category (key or name) to its monthly limit, a"` becomes `"Set the user's budget in one currency. limits maps every category's key to its monthly limit, a"`; its parameter `limits: dict[CategoryRef, Limit]` becomes `limits: dict[CategoryKey, Limit]`; its loop becomes:

```python
    for key, amount in limits.items():
        row = find_category(rows, key)
        if row is None:
            return not_found("category", [_category_candidate(r) for r in rows])
        chosen[row.key] = amount
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS (the REST `expenses_unknown_category` 422s in `test_expenses_categories.py` and `test_expenses_budgets.py` are REST, untouched).
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean (`StringConstraints` is still used in `models.py` by `CategoryName` and others).

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/models.py apps/expenses/service/categories.py apps/expenses/service/accounts.py apps/expenses/service/goals.py apps/expenses/service/loans.py apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py
git diff --cached --stat
git commit -m "feat(expenses): a category is its key; a miss lists every category

find_category matches row.key only, so a renamed default no longer answers to
its old name (tool contract v2 §2.1). plain() moves to server.sdk as fold.

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Expenses accounts — by id, `expenses.accounts`, and its label on both clients

**Files:**
- Modify: `apps/expenses/service/accounts.py` (delete `find_accounts`), `apps/expenses/service/tools.py`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`, `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `web/src/apps/expenses/expensesLogic.ts`
- Regenerate: `web/src/generated/strings`
- Test: `apps/expenses/tests/test_expenses_tools.py`, `apps/expenses/tests/test_expenses_accounts.py`; the conformance tests `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt` and `web/src/apps/registry.test.ts` read `tools.py` and need no edit.

**Interfaces:**
- Consumes: `not_found` (Task 1); `_resolve`, `_category_candidate` (Task 2).
- Produces:
  - `expenses.accounts()` (read-only, no arguments) → `{"accounts": [{"id", "name", "kind", "type", "currency", "balance"}]}` in `user_accounts` order (assets, then debts, each oldest first).
  - `expenses.balance_set(account_id: str, balance, as_of?)`; a miss → `not_found("account", every account as {"id", "name", "kind", "currency", "balance"})`.
  - `expenses.goal_create(name, target, currency?, due?, account_id: str | None)`; a miss or a debt's id → `not_found("account", asset accounts only, hint=ASSETS_ONLY_HINT)`.
  - `tools._account_candidate(row) -> dict`, `tools.ASSETS_ONLY_HINT: str`.
  - `expenses.net_worth`'s account rows start with `"id"`.
  - Label key `expenses_tool_accounts`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_accounts.py`, delete `test_an_account_is_found_by_id_or_by_name_ignoring_case_accents_and_spacing`.

In `apps/expenses/tests/test_expenses_tools.py`:

In `test_every_expenses_tool_is_registered`, add `"expenses.accounts",` after `"expenses.net_worth",`.

After `test_account_create_stops_at_the_cap`, add:

```python
async def test_accounts_lists_ids_assets_first_and_balance_set_takes_one(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("2000000"), "credit_card", None, "VND")
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("9000000"), "bank", None, "VND")
    assert await t.expenses_accounts(c) == {
        "accounts": [
            {"id": vcb["id"], "name": "VCB", "kind": "asset", "type": "bank", "currency": "VND", "balance": "9000000"},
            {
                "id": visa["id"],
                "name": "Visa",
                "kind": "debt",
                "type": "credit_card",
                "currency": "VND",
                "balance": "2000000",
            },
        ]
    }
    out = await t.expenses_balance_set(c, vcb["id"], Decimal("12000000"))
    assert (out["id"], out["balance"]) == (vcb["id"], "12000000")
    tool = t.expenses_accounts.__tool__
    assert tool.read_only and tool.params_schema["properties"] == {} and tool.description.isascii()
    assert await t.expenses_accounts(ctx("someone-else")) == {"accounts": []}
```

Replace `test_balance_set_matches_a_name_ignoring_case_accents_and_spacing`, `test_an_unknown_account_lists_the_users_accounts_and_writes_nothing` and `test_two_accounts_with_one_name_ask_which_and_an_id_settles_it` with:

```python
async def test_a_balance_set_miss_lists_every_account_and_writes_nothing(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", None, "VND")
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("2000000"), "credit_card", None, "VND")
    expected = not_found(
        "account",
        [
            {"id": vcb["id"], "name": "VCB", "kind": "asset", "currency": "VND", "balance": "10000000"},
            {"id": visa["id"], "name": "Visa", "kind": "debt", "currency": "VND", "balance": "2000000"},
        ],
    )
    # A name, a missing id and a malformed one answer alike: ScopedRepo collapses them (spec §1.1).
    for wrong in ("VCB", "Techcombank", "0" * 24):
        assert await t.expenses_balance_set(c, wrong, Decimal("3000000")) == expected
    assert await t.expenses_balance_set(ctx("someone-else"), vcb["id"], Decimal("1")) == not_found("account", [])
    [vnd] = (await t.expenses_net_worth(c))["currencies"]
    assert [a["balance"] for a in vnd["accounts"]] == ["10000000", "2000000"]
```

Then make every other `expenses_balance_set` call pass an id. Each quoted line is replaced exactly; the account a test creates becomes a named variable:
- `test_balance_set_writes_the_balance_and_its_card_shows_the_account_and_the_net`: `    await t.expenses_account_create(c, "VCB", "asset", Decimal("9000000"), "bank", date(2026, 9, 15), "VND")` → `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("9000000"), "bank", date(2026, 9, 15), "VND")`, and `    out = await t.expenses_balance_set(c, "vcb", Decimal("12000000"))` → `    out = await t.expenses_balance_set(c, vcb["id"], Decimal("12000000"))`.
- `test_balance_set_says_history_full_for_a_new_day_past_the_cap`: `    await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "bank", None, "VND")` → `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "bank", None, "VND")`; `t.expenses_balance_set(c, "VCB", Decimal("2"), date(2026, 10, 20))` → `t.expenses_balance_set(c, vcb["id"], Decimal("2"), date(2026, 10, 20))`; `t.expenses_balance_set(c, "VCB", Decimal("3"))` → `t.expenses_balance_set(c, vcb["id"], Decimal("3"))`.
- `test_balance_set_back_fills_a_past_day_without_moving_the_balance`: `    await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", None, "VND")` → `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", None, "VND")`; both `t.expenses_balance_set(c, "VCB", ` → `t.expenses_balance_set(c, vcb["id"], `.
- `test_balance_set_without_a_zone_needs_a_day`: `    await t.expenses_account_create(ctx(expenses_user), "VCB", "asset", Decimal("1"), "bank", None, "VND")` → `    vcb = await t.expenses_account_create(ctx(expenses_user), "VCB", "asset", Decimal("1"), "bank", None, "VND")`; both `t.expenses_balance_set(no_zone, "VCB", ` → `t.expenses_balance_set(no_zone, vcb["id"], `.
- `test_net_worth_without_a_zone_reads_as_of_the_utc_date`: `    await t.expenses_account_create(c, "VCB", "asset", Decimal("100"), "bank", date(2026, 9, 15), "VND")` → `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("100"), "bank", date(2026, 9, 15), "VND")`; `    await t.expenses_balance_set(c, "VCB", Decimal("150"), date(2026, 10, 1))` → `    await t.expenses_balance_set(c, vcb["id"], Decimal("150"), date(2026, 10, 1))`.
- `test_a_write_whose_account_vanishes_before_its_card_says_account_not_found`: `    await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "bank", None, "VND")` → `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "bank", None, "VND")`; `t.expenses_balance_set(c, "VCB", Decimal("2"))` → `t.expenses_balance_set(c, vcb["id"], Decimal("2"))`.

In `test_net_worth_reads_every_currency_and_cards_the_one_asked_for`, name the three accounts (`vcb = `, `visa = `, `chase = ` before the three `await t.expenses_account_create(` calls) and put `"id"` first in each expected account row. The VND `"accounts"` becomes:

```python
                "accounts": [
                    {
                        "id": vcb["id"],
                        "name": "VCB",
                        "kind": "asset",
                        "type": "bank",
                        "balance": "10000000",
                        "balance_date": "2026-09-15",
                    },
                    {
                        "id": visa["id"],
                        "name": "Visa",
                        "kind": "debt",
                        "type": "credit_card",
                        "balance": "2000000",
                        "balance_date": "2026-10-01",
                    },
                ],
```

and the USD one:

```python
                "accounts": [
                    {
                        "id": chase["id"],
                        "name": "Chase",
                        "kind": "asset",
                        "type": "bank",
                        "balance": "300",
                        "balance_date": "2026-10-20",
                    }
                ],
```

In `test_the_balance_tools_own_the_balance_sentences_and_never_create_unasked`, replace `    assert set(t.expenses_balance_set.__tool__.params_schema["required"]) == {"account", "balance"}` with:

```python
    assert set(t.expenses_balance_set.__tool__.params_schema["required"]) == {"account_id", "balance"}
    assert "account_id is the account's id from expenses.accounts" in balance
```

Replace `test_goal_create_links_an_asset_account_by_name_and_takes_its_currency` with:

```python
async def test_goal_create_links_an_asset_account_by_id_and_takes_its_currency(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    saving = await t.expenses_account_create(c, "VCB Tiết kiệm", "asset", Decimal("3000000"), "savings", None, "VND")
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("100"), "credit_card", None, "USD")
    out = await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account_id=saving["id"])
    assert (out["currency"], out["account"], out["progress"]) == ("VND", "VCB Tiết kiệm", "3000000")
    assert out["display"]["params"]["progress"] == "3000000"
    # A debt is no link: its id misses like a name does, and the candidates are the asset accounts only.
    debt = await t.expenses_goal_create(c, "Xe", Decimal("1"), account_id=visa["id"])
    assert debt == not_found(
        "account",
        [{"id": saving["id"], "name": "VCB Tiết kiệm", "kind": "asset", "currency": "VND", "balance": "3000000"}],
        hint=t.ASSETS_ONLY_HINT,
    )
    assert "never a debt" in t.ASSETS_ONLY_HINT and t.ASSETS_ONLY_HINT.isascii()
    assert await t.expenses_goal_create(c, "Xe", Decimal("1"), account_id="VCB Tiết kiệm") == debt
    # A currency the user named that is not the account's is refused, never converted.
    named = await t.expenses_goal_create(c, "Xe", Decimal("1"), currency="USD", account_id=saving["id"])
    assert named == {"error": "goal_account"}
```

In `test_goal_update_edits_a_linked_funds_target`, replace `    await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), currency="VND")` with `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), currency="VND")`. In `test_goal_add_to_a_linked_fund_names_its_account_and_balance_set`, replace `    await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "bank", None, "VND")` with `    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "bank", None, "VND")`. In both, replace `    await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account="VCB")` with `    await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account_id=vcb["id"])` (their fund names change in Task 4).

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: FAIL — `AttributeError: module 'superin_apps.expenses.service.tools' has no attribute 'expenses_accounts'` (and `'ASSETS_ONLY_HINT'`); `TypeError: expenses_goal_create() got an unexpected keyword argument 'account_id'`; `test_a_balance_set_miss_…`: `KeyError: 'entity'` (today's `unknown_account`); `test_net_worth_reads_every_currency_…`: the rows have no `"id"`; `test_every_expenses_tool_is_registered`: `expenses.accounts` is missing.

- [ ] **Step 3: Accounts by id, and the list tool**

In `apps/expenses/service/accounts.py`, delete `find_accounts` and change `from server.sdk import AppContext, AppError, fold` back to `from server.sdk import AppContext, AppError`.

In `apps/expenses/service/tools.py`:
- The `.accounts` import drops `find_accounts`: `from .accounts import ACCOUNT_TYPES, create_account, set_balance, to_account_out, user_accounts`.
- After `_account_row`, add:

```python
def _account_candidate(row: ExpenseAccount) -> dict:
    # An account candidate (tool contract v2 §1.1): what a miss lists to choose from.
    return {
        "id": str(row.id),
        "name": row.name,
        "kind": row.kind,
        "currency": row.currency,
        "balance": f"{row.balance:f}",
    }


# goal_create's account miss (tool contract v2 §2.2): the one non-search miss whose hint is not the entity's own.
ASSETS_ONLY_HINT = (
    "No asset account has that id; a fund links only to an asset account, never a debt. Pick the right one from"
    " candidates and call again with its id; if none is what the user meant, ask them."
)
```

- In `_net_row`, each account row gains its id first:

```python
        "accounts": [
            {
                "id": str(a.id),
                "name": a.name,
                "kind": a.kind,
                "type": a.type,
                "balance": f"{a.balance:f}",
                "balance_date": a.balance_date.isoformat(),
            }
            for a in n.accounts
        ],
```

- After `expenses_net_worth`, add:

```python
@tool(
    "expenses.accounts",
    "The user's accounts, assets first then debts, each oldest first: id, name, kind, type, currency and balance."
    " Pass an id from here to expenses.balance_set or expenses.goal_create.",
    read_only=True,
)
async def expenses_accounts(ctx: AppContext) -> dict:
    return {
        "accounts": [
            {
                "id": str(r.id),
                "name": r.name,
                "kind": r.kind,
                "type": r.type,
                "currency": r.currency,
                "balance": f"{r.balance:f}",
            }
            for r in await user_accounts(ctx)
        ]
    }
```

- Replace `expenses.balance_set` (decorator and function) with:

```python
@tool(
    "expenses.balance_set",
    "Set an account's balance as of a day; the amount is in the account's currency." + _BALANCE + " account_id is the"
    " account's id from expenses.accounts: match the user's words to an account name yourself. The result not_found"
    " lists the user's accounts as candidates: pick the one the user meant and call again with its id, or ask them"
    " whether to add it with expenses.account_create -- never create one unasked. balance is a decimal string, at"
    " least 0." + _AS_OF,
)
async def expenses_balance_set(ctx: AppContext, account_id: str, balance: Balance, as_of: date | None = None) -> dict:
    row = await ctx.repo(ExpenseAccount).get(account_id)
    if row is None:
        return not_found("account", [_account_candidate(r) for r in await user_accounts(ctx)])
    if as_of is not None and _is_future(ctx, as_of):
        return {"error": "future_date"}
    day = as_of or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await set_balance(ctx, row, balance, day)
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    card = await _card_after_write(ctx, row, "balance_set")
    if "error" in card:
        return card
    out["display"] = card
    return out
```

- Replace `_GOAL_CREATE` with:

```python
_GOAL_CREATE = (
    "Create a fund the user saves toward: a target amount and, if they said one, the day they want it by"
    ' ("tao quy mua laptop 20tr", "lap quy Tet 10tr", "start an emergency fund of $3000"). Only when the user asked'
    " for a fund or agreed to one you proposed; never create one because a name was not found. It is not an"
    " expense, and it moves no account's balance. name is the fund's name without the word fund (quy). target is a"
    ' decimal string such as "20000000". due is the day they want it by, YYYY-MM-DD; leave it out when they named'
    " none. account_id links the fund to one of the user's asset accounts, by its id from expenses.accounts, so the"
    " fund's progress is that account's balance; leave it out unless the user asked for it. With an account, the fund"
    " is in the account's currency. The result not_found lists the asset accounts as candidates: pick the one the user"
    " meant and call again with its id. goal_exists means the user already has a fund with that name: offer to change"
    " it with expenses.goal_update instead of creating another. A second fund with the same name is made on the Funds"
    " screen. The result's pace is how much to save a month; quote it as given, in the fund's currency, and never"
    " convert it to other units."
)
```

- In `expenses_goal_create`, the parameter `account: AccountName | None = None,` becomes `account_id: str | None = None,`, and the block from `    linked = None` through `        code = currency or linked.currency` becomes:

```python
    linked = None
    if account_id is not None:
        # Asset accounts only (deviation 8): a debt is no fund, so its id misses like a name does.
        linked = await ctx.repo(ExpenseAccount).get(account_id)
        if linked is None or linked.kind != "asset":
            assets = [r for r in await user_accounts(ctx) if r.kind == "asset"]
            return not_found("account", [_account_candidate(r) for r in assets], hint=ASSETS_ONLY_HINT)
        # The account's currency, unless the model passed another, which create_goal then refuses (goal_account).
        code = currency or linked.currency
```

- In `TOOLS`, add `expenses_accounts,` after `expenses_net_worth,`.

- [ ] **Step 4: Run the server tests to verify they pass, and see the conformance tests fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS.
Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests com.superin.app.AppEntryConformanceTest --console=plain -q`
Expected: FAIL — the test reads `tools.py`, finds `expenses.accounts`, and Expenses' `toolLabel` returns null for it.
Run: `cd web && npx vitest run src/apps/registry.test.ts`
Expected: FAIL — `expenses: no toolLabel for expenses.accounts`.

- [ ] **Step 5: The label on both clients**

In `apps/expenses/ui/src/main/res/values/strings.xml`, after the `expenses_tool_net_worth` line, add:

```xml
    <string name="expenses_tool_accounts">Checked your accounts</string>
```

In `apps/expenses/ui/src/main/res/values-vi/strings.xml`, after the `expenses_tool_net_worth` line, add:

```xml
    <string name="expenses_tool_accounts">Đã xem tài khoản</string>
```

In `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`'s `toolLabel`, after `"expenses.net_worth" -> R.string.expenses_tool_net_worth`, add:

```kotlin
        "expenses.accounts" -> R.string.expenses_tool_accounts
```

In `web/src/apps/expenses/expensesLogic.ts`'s `expensesToolLabel`, after `case "expenses.net_worth": return "expenses_tool_net_worth";`, add:

```ts
    case "expenses.accounts": return "expenses_tool_accounts";
```

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. If `git status --short web/src/generated/tokens.css` shows it, run `git checkout -- web/src/generated/tokens.css`. `git status --short web/src/generated` should list only `strings/en.json` and `strings/vi.json` (no REST route changed, so `api.d.ts` is unchanged).

- [ ] **Step 6: Run the client checks to verify they pass**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests com.superin.app.AppEntryConformanceTest :apps-expenses-ui:compileDebugKotlin --console=plain -q`
Expected: PASS.
Run: `cd web && npm run typecheck`, `cd web && npm run lint`, `cd web && npx vitest run src/apps/registry.test.ts`. Expected: PASS.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`. Expected: clean (`AccountName` is still used by `expenses_account_create`).

- [ ] **Step 7: Commit**

```bash
git add apps/expenses/service/accounts.py apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py apps/expenses/tests/test_expenses_accounts.py apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/apps/expenses/expensesLogic.ts web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): accounts by id, and expenses.accounts to list them

balance_set and goal_create take account_id; a miss lists the accounts, asset
accounts only for a fund's link; net_worth's rows carry ids (tool contract v2 §2.2).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---


### Task 4: Expenses funds and loans — by id, `exists` for a twin, people exact

**Files:**
- Modify: `apps/expenses/service/goals.py` (delete `find_goals`), `apps/expenses/service/loans.py` (delete `find_loans`; `people_of` exact), `apps/expenses/service/tools.py`
- Test: `apps/expenses/tests/test_expenses_tools.py`, `apps/expenses/tests/test_expenses_goals.py`, `apps/expenses/tests/test_expenses_loans.py`

**Interfaces:**
- Consumes: `not_found`, `exists`, `fold` (Task 1); `goals.check_expense_fund(ctx, before, fund, currency)` (raises `AppError("expenses_bad_fund")`), `goals.order_goals(rows, accounts, sums)`, `loans.order_loans(rows)`, `loans.remaining(loan)`.
- Produces:
  - `expenses.log(amount, title, category, currency?, spent_on?, fund_id: str | None)`; a miss → `not_found("fund", every fund)`; a fund in another currency → `{"error": "bad_fund"}`, nothing logged.
  - `expenses.goal_add(goal_id: str, amount, date?, note?)`, `expenses.goal_update(goal_id: str, target?, due?, clear_due)`; a miss → `not_found("fund", every fund as {"id", "name", "currency"}, in the Funds view's order)`.
  - `expenses.goal_create`'s twin → `exists("fund", <compact goal row>)`.
  - `expenses.repay(loan_id: str, amount?, date?)`; a miss → `not_found("loan", open loans as {"id", "name": person, "direction", "currency", "remaining"})`.
  - `expenses.loans(include_settled?)` (no `person`).
  - `tools._fund_candidate(row)`, `tools._fund_miss(ctx)`, `tools._loan_candidate(row)`.
  - `loans.people_of(rows)` compares exact strings.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_goals.py`, delete `test_a_fund_is_found_by_id_or_by_its_exact_name_and_no_fund_word_is_stripped`.

In `apps/expenses/tests/test_expenses_loans.py`:
- `stub`'s docstring becomes `"""A loan as order_loans and people_of read it."""`.
- Delete `test_a_loan_is_found_by_id_or_by_an_open_loans_person`.
- Replace `test_people_are_listed_once_each_newest_first` with:

```python
async def test_people_are_listed_once_per_exact_spelling_newest_first(expenses_client):
    # Tool contract v2 §2.4: "Lan" and "Làn" are two people; only the same spelling is the same person.
    rows = [stub("Nam", 1), stub("Lan", 2), stub("Làn", 3), stub("Lan", 4), stub("Hùng", 5)]
    assert loans().people_of(rows) == ["Hùng", "Lan", "Làn", "Nam"]
```

In `apps/expenses/tests/test_expenses_tools.py` (its import is `from server.sdk import HINTS, AppContext, not_found` since Task 2; leave it):

Loans. Replace `test_repay_applies_to_the_persons_one_open_loan_and_no_amount_is_all_that_remains` with:

```python
async def test_repay_applies_to_the_loan_by_its_id_and_no_amount_is_all_that_remains(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    lent = await _lend(c, "Hùng")
    out = await t.expenses_repay(c, lent["id"], Decimal("200000"))
    card = out.pop("display")
    assert (out["id"], out["remaining"], out["settled"]) == (lent["id"], "300000", False)
    assert out["repayments"] == [{"amount": "200000", "date": "2026-10-21"}]
    assert card["params"] == {
        "loanId": lent["id"],
        "person": "Hùng",
        "direction": "lent",
        "amount": "500000",
        "remaining": "300000",
        "currency": "VND",
        "due": "",
        "event": "repaid",
    }
    out = await t.expenses_repay(c, lent["id"])
    assert (out["remaining"], out["settled"], out["display"]["params"]["remaining"]) == ("0", True, "0")
    # A settled loan still answers to its id, with nothing left to repay.
    assert await t.expenses_repay(c, lent["id"]) == {"error": "repay_over", "remaining": "0", "currency": "VND"}
```

Replace `test_two_open_loans_to_one_person_ask_which_and_an_id_settles_it` and `test_an_unknown_person_lists_the_open_loans_and_writes_nothing` with:

```python
async def test_repay_takes_a_loan_id_and_a_miss_lists_the_open_loans(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _lend(c, "Nam", due=date(2026, 10, 25))
    second = await _lend(c, "nam", amount="300000")
    lan = await _lend(c, "Lan", "borrowed", "2000000")
    settled = await _lend(c, "Hùng", amount="100000")
    await t.expenses_repay(c, settled["id"])
    expected = not_found(
        "loan",
        [
            {"id": first["id"], "name": "Nam", "direction": "lent", "currency": "VND", "remaining": "500000"},
            {"id": second["id"], "name": "nam", "direction": "lent", "currency": "VND", "remaining": "300000"},
            {"id": lan["id"], "name": "Lan", "direction": "borrowed", "currency": "VND", "remaining": "2000000"},
        ],
    )
    # A person's name is no id; a missing id answers alike, and another user's id finds none of theirs.
    for wrong in ("Nam", "0" * 24):
        assert await t.expenses_repay(c, wrong, Decimal("200000")) == expected
    assert await t.expenses_repay(ctx("someone-else"), first["id"]) == not_found("loan", [])
    assert (await t.expenses_repay(c, second["id"], Decimal("200000")))["remaining"] == "100000"
    left = {r["id"]: r["remaining"] for r in (await t.expenses_loans(c))["loans"]}
    assert left[first["id"]] == "500000"
```

In `test_repay_over_what_remains_before_the_loan_or_in_the_future_writes_nothing`, replace `    await _lend(c, "Nam", date=date(2026, 10, 10))` with `    nam = (await _lend(c, "Nam", date=date(2026, 10, 10)))["id"]` and each of the four `t.expenses_repay(c, "Nam", ` / `t.expenses_repay(no_zone, "Nam", ` with `t.expenses_repay(c, nam, ` / `t.expenses_repay(no_zone, nam, `.

Replace `test_loans_lists_open_ones_unless_settled_are_asked_for_and_narrows_by_person` with:

```python
async def test_loans_lists_open_ones_unless_settled_are_asked_for(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = await _lend(c, "Nam", due=date(2026, 10, 30))
    lan = await _lend(c, "Lan", "borrowed", "2000000", due=date(2026, 10, 25))
    await t.expenses_repay(c, lan["id"])
    assert [r["id"] for r in (await t.expenses_loans(c))["loans"]] == [nam["id"]]
    assert [r["id"] for r in (await t.expenses_loans(c, include_settled=True))["loans"]] == [nam["id"], lan["id"]]
    # No person filter (tool contract v2 §2.4): the list is small and carries ids.
    assert "person" not in t.expenses_loans.__tool__.params_schema["properties"]
    assert await t.expenses_loans(ctx("someone-else")) == {"loans": []}
```

In `test_net_worth_counts_and_lists_the_open_loans`, replace `    await _lend(c, "Hùng", amount="100000")` with `    hung = await _lend(c, "Hùng", amount="100000")` and `    await t.expenses_repay(c, "Hùng")` with `    await t.expenses_repay(c, hung["id"])`.

In `test_a_loan_amount_written_with_an_exponent_renders_plain_in_the_row_and_the_card`, replace `    repaid = await t.expenses_repay(c, "Nam", Decimal("2E+5"))` with `    repaid = await t.expenses_repay(c, out["id"], Decimal("2E+5"))`.

In `test_repay_surfaces_a_full_repayment_list_as_an_error`, replace `    await _lend(c, "Nam")` with `    nam = (await _lend(c, "Nam"))["id"]` and both `t.expenses_repay(c, "Nam", Decimal("1"))` with `t.expenses_repay(c, nam, Decimal("1"))`.

In `test_the_loan_tools_own_the_lending_sentences`, replace

```python
    assert '"Nam tra 200k roi"' in repay and "ambiguous_loan" in repay and "never guess" in repay
```

with

```python
    assert '"Nam tra 200k roi"' in repay and "not_found" in repay and "never guess" in repay
    assert "loan_id is the loan's id from expenses.loans" in repay and "ambiguous_loan" not in repay
```

and `    assert set(t.expenses_repay.__tool__.params_schema["required"]) == {"person_or_id"}` with `    assert set(t.expenses_repay.__tool__.params_schema["required"]) == {"loan_id"}`.

Funds. Replace the body of `test_goal_add_puts_money_in_and_takes_it_out_and_never_overdraws` (its signature stays) with:

```python
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = (await _fund(c, "Tết"))["id"]
    out = await t.expenses_goal_add(c, tet, Decimal("2000000"), note="lương")
    card = out.pop("display")
    assert (out["progress"], out["reached"], out["pace"]) == ("2000000", False, None)
    assert card["params"]["event"] == "goal_added" and card["params"]["progress"] == "2000000"
    out = await t.expenses_goal_add(c, tet, Decimal("-500000"), date=date(2026, 10, 20))
    assert out["progress"] == "1500000"
    assert await t.expenses_goal_add(c, tet, Decimal("-1500001")) == {
        "error": "goal_overdrawn",
        "progress": "1500000",
        "currency": "VND",
    }
    assert await t.expenses_goal_add(c, tet, Decimal("1"), date=date(2026, 10, 22)) == {"error": "future_date"}
    assert await t.expenses_goal_add(c, tet, Decimal("1"), date=date(1999, 12, 31)) == {"error": "date_too_old"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_goal_add(no_zone, tet, Decimal("1")) == {"error": "timezone_unknown"}
    assert (await t.expenses_goals(c))["goals"][0]["progress"] == "1500000"
```

Replace `test_a_fund_word_is_not_stripped_so_the_model_gets_the_funds_to_choose_from` with:

```python
async def test_a_fund_miss_lists_every_fund_in_any_currency_and_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = await _fund(c, "Tết")
    trip = await t.expenses_goal_create(c, "Trip", Decimal("500"), currency="USD")
    expected = not_found(
        "fund",
        [{"id": tet["id"], "name": "Tết", "currency": "VND"}, {"id": trip["id"], "name": "Trip", "currency": "USD"}],
    )
    day = date(2026, 10, 5)
    # A name is no id, and no currency pre-filter hides Trip from a VND expense (audit D1).
    assert await t.expenses_goal_add(c, "quỹ Tết", Decimal("1")) == expected
    assert await t.expenses_goal_update(c, "0" * 24, target=Decimal("1")) == expected
    assert await t.expenses_log(c, Decimal("1"), "Kẹo", "shopping", "VND", day, fund_id="Tết") == expected
    assert await t.expenses_list(c, month="2026-10") == []
    assert [g["progress"] for g in (await t.expenses_goals(c))["goals"]] == ["0", "0"]
```

Replace `test_goal_create_refuses_a_second_fund_with_the_same_name_and_creates_nothing` with:

```python
async def test_goal_create_answers_exists_for_an_accent_twin_and_creates_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = await _fund(c, "Tết")
    out = await t.expenses_goal_create(c, "tet", Decimal("1"), currency="VND")
    assert (out["error"], out["entity"], out["id"], out["name"]) == ("exists", "fund", tet["id"], "Tết")
    assert out["target"] == "10000000" and out["hint"].isascii()
    assert len((await t.expenses_goals(c))["goals"]) == 1
    # exists comes before ask_currency, and ignores the currency the model passes.
    assert (await t.expenses_goal_create(c, "TẾT ", Decimal("1")))["error"] == "exists"
    other = await t.expenses_goal_create(c, "tet", Decimal("1"), currency="USD")
    assert other["error"] == "exists" and other["currency"] == "VND"
    assert len((await t.expenses_goals(c))["goals"]) == 1
```

In `test_goal_update_keeps_the_funds_emoji`, replace `    await t.expenses_goal_update(c, "Tết", due=date(2027, 2, 6))` with `    await t.expenses_goal_update(c, fund["id"], due=date(2027, 2, 6))`.

In `test_goal_update_sets_the_due_date_and_answers_the_pace_on_the_goal_card`, replace `    await _fund(c, "Mua nhà", target="20000000")` with `    house = (await _fund(c, "Mua nhà", target="20000000"))["id"]`, `t.expenses_goal_update(c, "mua nha", ` with `t.expenses_goal_update(c, house, ` and `t.expenses_goal_update(c, "Mua nhà", ` with `t.expenses_goal_update(c, house, `.

In `test_goal_update_changes_the_target_clears_the_due_and_keeps_the_rest`, replace `    await t.expenses_goal_add(c, "Tết", Decimal("1000000"))` with `    await t.expenses_goal_add(c, fund["id"], Decimal("1000000"))` and `    out = await t.expenses_goal_update(c, "Tết", clear_due=True)` with `    out = await t.expenses_goal_update(c, fund["id"], clear_due=True)`.

In `test_goal_update_edits_a_linked_funds_target` (its account line already changed in Task 3), replace `    await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account_id=vcb["id"])` with `    home = await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account_id=vcb["id"])` and `    out = await t.expenses_goal_update(c, "Nhà", target=Decimal("9000000"))` with `    out = await t.expenses_goal_update(c, home["id"], target=Decimal("9000000"))`.

Replace `test_goal_update_answers_dicts_for_a_bad_call` with:

```python
async def test_goal_update_answers_dicts_for_a_bad_call(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _fund(c, "Tết")
    assert await t.expenses_goal_update(c, first["id"]) == {"error": "nothing_to_update"}
    both = await t.expenses_goal_update(c, first["id"], due=date(2027, 2, 6), clear_due=True)
    assert both == {"error": "due_conflict"}
    unknown = await t.expenses_goal_update(c, "Laptop", target=Decimal("1"))
    assert unknown == not_found("fund", [{"id": first["id"], "name": "Tết", "currency": "VND"}])
```

Replace `test_an_unknown_fund_lists_the_funds_two_ask_which_and_an_id_settles_it` with:

```python
async def test_two_funds_with_one_name_are_told_apart_by_their_ids(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _fund(c, "Tết")
    second = await _twin(c, "Tết")
    assert (await t.expenses_goal_add(c, second, Decimal("1")))["progress"] == "1"
    assert (await t.expenses_goal_update(c, second, target=Decimal("2")))["target"] == "2"
    rows = (await t.expenses_goals(c))["goals"]
    assert [(g["id"], g["progress"]) for g in rows] == [(first["id"], "0"), (second, "1")]
```

In `test_goal_add_to_a_linked_fund_names_its_account_and_balance_set` (account line changed in Task 3), replace `    await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account_id=vcb["id"])` with `    home = await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account_id=vcb["id"])` and `    assert await t.expenses_goal_add(c, "Nhà", Decimal("1")) == {` with `    assert await t.expenses_goal_add(c, home["id"], Decimal("1")) == {`.

In `test_goals_lists_every_fund_compactly_in_the_views_order`, replace `    await _fund(c, "Xe", target="1")` with `    xe = await _fund(c, "Xe", target="1")` and `    await t.expenses_goal_add(c, "Xe", Decimal("1"))` with `    await t.expenses_goal_add(c, xe["id"], Decimal("1"))`.

Replace `test_dispatch_refuses_a_bad_fund`'s parametrize list's three `expenses_goal_add` entries with:

```python
        ("expenses_goal_add", {"goal_id": "a" * 24, "amount": "0"}),
        ("expenses_goal_add", {"goal_id": "a" * 24, "amount": "-1.234"}),
        ("expenses_goal_add", {"goal_id": "a" * 24, "amount": "5", "note": "x" * 101}),
        ("expenses_goal_add", {"goal": "Tết", "amount": "5"}),
```

Replace `test_the_fund_tools_own_the_saving_sentences` with:

```python
async def test_the_fund_tools_own_the_saving_sentences(expenses_client):
    t = tools()
    create = t.expenses_goal_create.__tool__.description
    assert '"tao quy mua laptop 20tr"' in create and "never create one" in create
    add = t.expenses_goal_add.__tool__.description
    for phrase in ('"de danh 2tr cho quy Tet"', '"rut 500k tu quy khan cap"', "linked_goal", "expenses.balance_set"):
        assert phrase in add
    assert "not an expense" in add and "goal_overdrawn" in add
    upd = t.expenses_goal_update.__tool__.description
    assert '"dat han quy Mua nha 23/10/2030"' in upd and "never renames or deletes a fund" in upd and upd.isascii()
    assert "The result exists means the user already has a fund" in create
    # Every tool that returns a pace says how to quote it.
    unconverted = "quote it as given, in the fund's currency, and never convert it to other units"
    for text in (create, upd, t.expenses_goals.__tool__.description):
        assert unconverted in text
    assert "goal_account means the fund's linked account is gone or changed" in upd
    for text in (add, t.expenses_goals.__tool__.description):
        assert "Renaming or deleting a fund happens on the Funds screen; no tool does it." in text
    log = t.expenses_log.__tool__.description
    # Only a create names the fund in words; every other tool takes its id (tool contract v2 §2.3).
    assert "name is the fund's name without the word fund (quy)" in create
    for text in (add, upd, log):
        assert "without the word fund" not in text and "the id from expenses.goals" in text and "not_found" in text
    goals = t.expenses_goals.__tool__.description
    assert '"tiet kiem duoc bao nhieu roi"' in goals
    assert "Money put into a fund or taken back out of it is not an expense; use expenses.goal_add." in log
    assert "Money spent from a fund is an expense: log it with fund_id." in log
    assert '"mua do Tet 1tr5 tu quy Tet"' in log and "bad_fund" in log and "ambiguous_fund" not in log
    assert "Spending money from a fund is not taking it out" in add
    log_schema = t.expenses_log.__tool__.params_schema
    assert "fund_id" in log_schema["properties"] and "fund_id" not in log_schema["required"]
    for text in (create, add, goals, log):
        assert text.isascii()
    assert set(t.expenses_goal_create.__tool__.params_schema["required"]) == {"name", "target"}
    schema = t.expenses_goal_add.__tool__.params_schema
    assert set(schema["required"]) == {"goal_id", "amount"}
    assert set(t.expenses_goal_update.__tool__.params_schema["required"]) == {"goal_id"}
    assert schema["properties"]["amount"]["type"] == "string"
    assert t.expenses_goals.__tool__.read_only and not t.expenses_goal_add.__tool__.read_only
```

In `test_log_pays_from_a_fund_by_name_and_its_card_reads_the_category_without_a_limit`, rename it `test_log_pays_from_a_fund_by_id_and_its_card_reads_the_category_without_a_limit` and replace `day, fund="tết")` with `day, fund_id=tet["id"])`.

Replace `test_log_with_an_unknown_or_ambiguous_fund_logs_nothing_and_lists_the_funds` with:

```python
async def test_a_fund_in_another_currency_answers_bad_fund_and_logs_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    trip = await t.expenses_goal_create(c, "Trip", Decimal("500"), currency="USD")
    second = await _twin(c, "Tết")
    day = date(2026, 10, 5)
    # Its id resolves, then the REST create's own check refuses it (tool contract v2 §2.3): a dict, never a raise.
    usd = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", day, fund_id=trip["id"])
    assert usd == {"error": "bad_fund"}
    assert await t.expenses_list(c, month="2026-10") == []
    by_id = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", day, fund_id=second)
    assert by_id["fund"] == second
```

In `test_update_refuses_a_currency_the_expenses_fund_is_not_in`, replace `    await _fund(c, "Tết")` with `    tet = await _fund(c, "Tết")` and `date(2026, 10, 5), fund="Tết")` with `date(2026, 10, 5), fund_id=tet["id"])`.

In `test_summary_carries_the_figures_and_its_totals_keep_fund_expenses`, make the same two changes (`tet = await _fund(c, "Tết")`, `fund_id=tet["id"])`), and replace `    await t.expenses_goal_add(c, "Tết", Decimal("2000000"), date(2026, 10, 6))` with `    await t.expenses_goal_add(c, tet["id"], Decimal("2000000"), date(2026, 10, 6))`.

`test_expenses_fund_spend.py` and `test_expenses_income.py` pass `fund` to the REST API, whose field stays `fund`; they do not change.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: FAIL — `TypeError: expenses_log() got an unexpected keyword argument 'fund_id'`; the goal and repay tests by id pass where today's `find_goals`/`find_loans` match an id, and fail on every `not_found` and `exists` shape (`KeyError: 'entity'`); `test_people_are_listed_once_per_exact_spelling_newest_first`: `['Hùng', 'Lan', 'Nam'] != ['Hùng', 'Lan', 'Làn', 'Nam']`; `test_the_fund_tools_own_the_saving_sentences` and `test_the_loan_tools_own_the_lending_sentences`: the old wording; `test_loans_lists_open_ones_unless_settled_are_asked_for`: `'person' in properties`. (`test_dispatch_refuses_a_bad_fund` passes before and after: today `goal` is the missing required field, afterwards `goal_id` is.)

- [ ] **Step 3: Delete the name helpers; people are exact strings**

In `apps/expenses/service/goals.py`, delete `find_goals` and change `from server.sdk import AppContext, AppError, fold` back to `from server.sdk import AppContext, AppError`.

In `apps/expenses/service/loans.py`, delete `find_loans`, change `from server.sdk import AppContext, AppError, fold` back to `from server.sdk import AppContext, AppError`, and replace `people_of` with:

```python
def people_of(rows: list) -> list[str]:
    """Every person named on a loan, once per exact spelling, newest loan first (plan 2 deviation 2). Exact on purpose
    (tool contract v2 §2.4): "Lan" and "Làn" are two people."""
    seen: set[str] = set()
    out: list[str] = []
    for r in sorted(rows, key=lambda r: (r.created_at, str(r.id)), reverse=True):
        if r.person not in seen:
            seen.add(r.person)
            out.append(r.person)
    return out
```

- [ ] **Step 4: Funds and loans by id in the tools**

In `apps/expenses/service/tools.py`:
- The SDK import becomes `from server.sdk import AppContext, AppError, exists, fold, not_found, tool`.
- In the `.goals` import, drop `find_goals`. In the `.loans` import, drop `find_loans`: `from .loans import create_loan, order_loans, remaining, repay, to_loan_out, user_loans`.
- In the `.models` import, add `ExpenseGoal,` after `ExpenseCategory,`.
- Replace `_NOT_A_FUND` and `_FUND` with:

```python
_NOT_A_FUND = (
    " Money put into a fund or taken back out of it is not an expense; use expenses.goal_add. Money spent from a fund"
    " is an expense: log it with fund_id."
)
_FUND = (
    ' fund_id is the fund the user paid it from, only when they said so ("mua do Tet 1tr5 tu quy Tet", "paid for it'
    ' from the trip fund"): match their words to a fund name yourself and pass the id from expenses.goals. Leave it'
    " out otherwise -- never guess one. Such an expense stays out of the month's budget. The result not_found lists"
    " every fund as candidates and logs nothing: pick the one the user meant and call again, or ask them which one,"
    " or whether to log it without a fund. The result bad_fund means that fund is in another currency than the"
    " expense: ask the user which they meant."
)
```

- Delete `_fund_of`. After `_card`, add:

```python
def _fund_candidate(row: ExpenseGoal) -> dict:
    return {"id": str(row.id), "name": row.name, "currency": row.currency}


async def _fund_miss(ctx: AppContext) -> dict:
    """A fund id that is no fund of the user's: every fund, in the Funds view's order and in every currency (tool
    contract v2 §2.3; audit D1 dropped the currency pre-filter)."""
    rows = order_goals(await user_goals(ctx), await user_accounts(ctx), await fund_sums(ctx))
    return not_found("fund", [_fund_candidate(r) for r in rows])
```

- In `expenses_log`, the parameter `fund: GoalName | None = None,` becomes `fund_id: str | None = None,`, and the block from `    paid_from = None` to the line before `    expense = await ctx.repo(Expense).insert(` becomes:

```python
    paid_from = None
    if fund_id is not None:
        goal = await ctx.repo(ExpenseGoal).get(fund_id)
        if goal is None:
            return await _fund_miss(ctx)
        paid_from = str(goal.id)
        try:
            # The REST create's check (spec §1.2): a fund in another currency is refused, as a dict (contract v2 §2.3).
            await check_expense_fund(ctx, None, paid_from, currency)
        except AppError as e:
            return _error(e)
```

- Replace `_REPAY` and `_LOANS` with:

```python
_REPAY = (
    "Record that a loan was paid back, in part or in full: the person paid the user back, or the user paid the"
    ' person back ("Nam tra 200k roi", "da tra Lan 1tr", "Sam paid me back $50"). loan_id is the loan\'s id from'
    " expenses.loans: match the person the user named to a loan yourself; when two open loans fit, ask which one,"
    " never guess. amount is a decimal string in the loan's currency; leave it out when everything that remains was"
    " paid."
    + _LOAN_DATE
    + " The result not_found lists the open loans as candidates: pick the one the user meant and call again with its"
    " id, or ask them whether to record a new one with expenses.lend. The result repay_over gives what remains: tell"
    " the user, never record more."
)
_LOANS = (
    "The user's loans: what each person owes the user (lent) and what the user owes each person (borrowed), what"
    " remains of each, its repayments and its due date. Open loans only, unless include_settled."
)
```

- `_loan_brief`'s docstring becomes `"""A loan in expenses.net_worth's loans: who, which way, what remains and when, with its id."""`. After `_loan_brief`, add:

```python
def _loan_candidate(row: ExpenseLoan) -> dict:
    return {
        "id": str(row.id),
        "name": row.person,
        "direction": row.direction,
        "currency": row.currency,
        "remaining": f"{remaining(row):f}",
    }
```

- Replace `expenses_repay`'s signature and its first lines up to `if date is not None` with:

```python
@tool("expenses.repay", _REPAY)
async def expenses_repay(
    ctx: AppContext, loan_id: str, amount: Amount | None = None, date: Day | None = None
) -> dict:
    row = await ctx.repo(ExpenseLoan).get(loan_id)
    if row is None:
        open_loans = [r for r in order_loans(await user_loans(ctx)) if remaining(r) > 0]
        return not_found("loan", [_loan_candidate(r) for r in open_loans])
```

  and delete the later `    row = found[0]` line (`row` is already the loan).
- Replace `expenses_loans` with:

```python
@tool("expenses.loans", _LOANS, read_only=True)
async def expenses_loans(ctx: AppContext, include_settled: bool = False) -> dict:
    rows = order_loans(await user_loans(ctx))
    if not include_settled:
        rows = [r for r in rows if remaining(r) > 0]
    return {"loans": [_loan_row(r) for r in rows]}
```

- Replace `_GOAL_CREATE` (Task 3's version) with:

```python
_GOAL_CREATE = (
    "Create a fund the user saves toward: a target amount and, if they said one, the day they want it by"
    ' ("tao quy mua laptop 20tr", "lap quy Tet 10tr", "start an emergency fund of $3000"). Only when the user asked'
    " for a fund or agreed to one you proposed; never create one because a name was not found. It is not an"
    " expense, and it moves no account's balance. name is the fund's name without the word fund (quy). target is a"
    ' decimal string such as "20000000". due is the day they want it by, YYYY-MM-DD; leave it out when they named'
    " none. account_id links the fund to one of the user's asset accounts, by its id from expenses.accounts, so the"
    " fund's progress is that account's balance; leave it out unless the user asked for it. With an account, the fund"
    " is in the account's currency. The result not_found lists the asset accounts as candidates: pick the one the user"
    " meant and call again with its id. The result exists means the user already has a fund with that name: offer to"
    " change it with expenses.goal_update instead of creating another. A second fund with the same name is made on"
    " the Funds screen. The result's pace is how much to save a month; quote it as given, in the fund's currency, and"
    " never convert it to other units."
)
```
- Replace `_GOAL_ADD` and `_GOAL_UPDATE` with:

```python
_GOAL_ADD = (
    "Put money into one of the user's funds or take some out. A positive amount puts money in"
    ' ("de danh 2tr cho quy Tet", "bo 500k vao quy khan cap", "put $100 in my laptop fund"); a negative one takes it'
    ' out ("rut 500k tu quy khan cap", "take $50 out of the trip fund"). It is not an expense, and it moves no'
    " account's balance. goal_id is the id from expenses.goals: match the user's words to a fund name yourself."
    ' amount is a decimal string in the fund\'s currency, such as "2000000" or "-500000". date is the user\'s local'
    " date, YYYY-MM-DD; never a future date; leave it out for today. note is anything else they said about it; leave"
    " it out when there is nothing. The result not_found lists every fund as candidates: pick the one the user meant"
    " and call again with its id, or ask them -- never create one unasked. The result linked_goal means the fund"
    " follows an account's balance: use expenses.balance_set on that account instead. The result goal_overdrawn gives"
    " what the fund holds: tell the user, never take out more."
    " Spending money from a fund is not taking it out: log the expense with expenses.log and its fund_id."
    " Renaming or deleting a fund happens on the Funds screen; no tool does it."
)
_GOAL_UPDATE = (
    "Change one of the user's funds: its target amount, or the day they want it by (due, YYYY-MM-DD), or clear_due to"
    ' remove the date ("dat han quy Mua nha 23/10/2030", "doi muc tieu quy Tet thanh 15tr"). It never renames or'
    " deletes a fund: the user does that on the Funds screen, which the card's Open button opens. The result's pace is"
    " how much to save a month; quote it as given, in the fund's currency, and never convert it to other units."
    " goal_id is the id from expenses.goals: match the user's words to a fund name yourself."
    ' target is a decimal string such as "15000000", in the fund\'s currency; leave it out to keep'
    " it. due may be any day, past or future; leave it out to keep it, and never pass it with clear_due. The result"
    " not_found lists every fund as candidates: pick the one the user meant and call again with its id, or ask them."
    " The result goal_account means the fund's linked account is gone or changed: tell the user to fix the link on"
    " the Funds screen."
)
```

- In `expenses_goal_create`, replace

```python
    if twin is not None:
        # Names are unique to the chat only: the model offers goal_update, the Funds screen can still make a twin.
        return {"error": "goal_exists", "goal": _goal_row(await _goal_now(ctx, twin))}
```

with

```python
    if twin is not None:
        # The create guard (tool contract v2 §3.3): money would split across two funds. Names are unique to the chat
        # only: the model offers goal_update, and the Funds screen can still make a twin.
        return exists("fund", _goal_row(await _goal_now(ctx, twin)))
```

- Replace `_goal_of` with:

```python
async def _goal_of(ctx: AppContext, goal_id: str):
    """The user's fund with this id, else the not_found answer listing every fund."""
    row = await ctx.repo(ExpenseGoal).get(goal_id)
    return row if row is not None else await _fund_miss(ctx)
```

- In `expenses_goal_add`, `goal: GoalName,` becomes `goal_id: str,` and `row = await _goal_of(ctx, goal)` becomes `row = await _goal_of(ctx, goal_id)`. In `expenses_goal_update`, the same two changes.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS (`test_expenses_fund_spend.py` uses REST and is untouched).
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean (`GoalName` is still used by `expenses_goal_create`, `LoanPerson` by `expenses_lend`, `to_goal_out` by `_goal_now`, `fold` by the goal_create twin).

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/goals.py apps/expenses/service/loans.py apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py apps/expenses/tests/test_expenses_goals.py apps/expenses/tests/test_expenses_loans.py
git diff --cached --stat
git commit -m "feat(expenses): funds and loans by id; a fund twin answers exists

log takes fund_id with no currency pre-filter and runs the REST fund check;
goal_add/goal_update take goal_id, repay takes loan_id, loans drops its person
filter, and people_of keeps Lan and Làn apart (tool contract v2 §2.3, §2.4).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---


### Task 5: Habits by id, and Shopping's and Journal's misses with candidates

**Files:**
- Modify: `apps/habits/service/streaks.py` (`named` folds), `apps/habits/service/tools.py`
- Modify: `apps/shopping/service/items.py` (`_key` folds), `apps/shopping/service/tools.py`
- Modify: `apps/journal/service/tools.py`
- Test: `apps/habits/tests/test_habits_tools.py`, `apps/habits/tests/test_habits_chat.py`, `apps/shopping/tests/test_shopping_tools.py`, `apps/journal/tests/test_journal_tools.py`

**Interfaces:**
- Consumes: `fold`, `not_found`, `HINTS`, `NEWEST_CANDIDATES` (Task 1). Task 1 already removed `_verbatim` and `_typed` from these two plugins.
- Produces:
  - `habits.check_in(habit_id: str, day?)`: `habit_id` required, no `name`, never creates; its answer has no `created` key. A miss in `check_in`, `undo_check_in` or `delete` → `not_found("habit", every habit as {"id", "name"})`.
  - `streaks.named(habits, name)` compares `fold`ed names; `habits.create` is its only caller.
  - `items._key(name) = fold(name)`.
  - `shopping.check` / `shopping.remove`: no miss → `{key: rows, "not_found": []}`; some ids miss → `{key: rows, "not_found": ids, "candidates", "hint"[, "total"]}`; every id misses → `not_found("item", candidates, total=…) | {"ids": ids}`. Candidates are the 20 newest items still to buy, `{"id", "name", "quantity", "checked": False}`, read after the write.
  - `journal.update` / `journal.delete` miss → `not_found("entry", the 20 newest entries, total=<entry count>)`; a candidate is the list row with its excerpt under `name`: `{"id", "name", "mood", "day", "created_at", "updated_at"}`.

- [ ] **Step 1: Write the failing tests**

**Habits.** In `apps/habits/tests/test_habits_tools.py`, change `from server.sdk import AppContext` to `from server.sdk import AppContext, not_found`, then:

Replace `test_check_in_by_name_creates_the_habit_once_and_another_case_reuses_it` with:

```python
async def test_check_in_by_id_cards_the_check_in(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Drink water")
    first = await tools.habits_check_in(c, habit_id=habit["id"])
    card = first.pop("display")
    # check_in can no longer create, so its answer says nothing about creating (plan ruling 9).
    assert first["name"] == "Drink water" and first["streak"] == 1 and "created" not in first
    assert card == {
        "app_id": "habits",
        "title": "Drink water",
        "params": {
            "habitId": habit["id"],
            "day": "2026-10-05",
            "streak": "1",
            "week": "0000001",
            "event": "checked_in",
        },
    }
```

In `test_check_in_by_id_twice_on_one_day_is_one_check_in`, replace `    assert again["streak"] == 1 and again["created"] is False` with `    assert again["streak"] == 1 and "created" not in again`.

After `test_create_cards_a_new_habit_and_returns_an_existing_one_unchanged`, add:

```python
async def test_create_finds_doc_sach_as_doc_sach(tools, habits_user):
    # The create guard folds (tool contract v2 §3.3): Vietnamese marks, case and spacing do not count.
    c = ctx(habits_user)
    first = await tools.habits_create(c, name="Đọc sách")
    again = await tools.habits_create(c, name="  doc   SACH ")
    assert again["created"] is False and again["id"] == first["id"] and "display" not in again
    # Never fuzzy: another word is another habit.
    assert (await tools.habits_create(c, name="Đọc báo"))["created"] is True
    assert [h["name"] for h in await tools.habits_list(c)] == ["Đọc sách", "Đọc báo"]
```

Replace `test_fifty_habits_is_the_limit_for_create_and_for_check_in_by_name` with:

```python
async def test_fifty_habits_is_the_limit_for_create(tools, habits_user):
    repo = AppContext(user_id=habits_user).repo(models().Habit)
    for i in range(50):
        await repo.insert(name=f"Habit {i}")
    c = ctx(habits_user)
    assert await tools.habits_create(c, name="One more") == {"error": "limit_reached"}
    # At the cap, a name the user already tracks is still found, not refused.
    assert (await tools.habits_create(c, name="habit 7"))["created"] is False
```

Replace `test_unknown_ids_and_a_call_with_no_habit_say_so` with:

```python
async def test_a_habit_miss_lists_every_habit(tools, habits_user):
    c = ctx(habits_user)
    read = await tools.habits_create(c, name="Read")
    run = await tools.habits_create(c, name="Run")
    expected = not_found("habit", [{"id": read["id"], "name": "Read"}, {"id": run["id"], "name": "Run"}])
    # A missing id, a malformed one and a name all answer alike, and nothing is written.
    for wrong in ("0" * 24, "garbage", "Read"):
        assert await tools.habits_check_in(c, habit_id=wrong) == expected
        assert await tools.habits_undo_check_in(c, wrong) == expected
        assert await tools.habits_delete(c, wrong) == expected
    assert [h["checked_today"] for h in await tools.habits_list(c)] == [False, False]


async def test_check_in_requires_an_id_and_never_creates(tools, habits_user):
    c = ctx(habits_user)
    for args in ({}, {"name": "Read"}):
        result = await dispatch(tools.habits_check_in.__tool__, c, args)
        assert result.ok is False and result.error_code == "tool_invalid_arguments"
    assert tools.habits_check_in.__tool__.params_schema["required"] == ["habit_id"]
    assert "name" not in tools.habits_check_in.__tool__.params_schema["properties"]
    assert await tools.habits_list(c) == []
```

Replace `test_delete_takes_the_history_with_it` with:

```python
async def test_delete_takes_the_history_with_it(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Read")
    await tools.habits_check_in(c, habit_id=habit["id"])
    # Another spelling of the same id: the cascade and the answer use the stored one.
    assert await tools.habits_delete(c, habit["id"].upper()) == {"deleted": habit["id"]}
    assert await tools.habits_list(c) == []
    assert await models().CheckIn.find_all().count() == 0
```

Replace `test_another_users_tools_cannot_touch_my_habit` with:

```python
async def test_another_users_tools_cannot_touch_my_habit(tools, habits_user):
    mine = await tools.habits_create(ctx(habits_user), name="Read")
    await tools.habits_check_in(ctx(habits_user), habit_id=mine["id"])
    other = ctx("someone-else")
    assert await tools.habits_list(other) == []
    assert await tools.habits_check_in(other, habit_id=mine["id"]) == not_found("habit", [])
    assert await tools.habits_undo_check_in(other, mine["id"]) == not_found("habit", [])
    assert await tools.habits_delete(other, mine["id"]) == not_found("habit", [])
    # Their "read" is a habit of their own, not a match on mine.
    theirs = await tools.habits_create(other, name="read")
    assert theirs["created"] is True and theirs["id"] != mine["id"]
```

Replace `test_dispatch_rejects_what_rest_rejects` (with its parametrize) with:

```python
@pytest.mark.parametrize(
    ("name", "args"),
    [
        ("habits_create", {"name": ""}),
        ("habits_create", {"name": "   "}),
        ("habits_create", {"name": "x" * 81}),
        ("habits_check_in", {"habit_id": "a" * 24, "day": "2026-13-01"}),
    ],
)
async def test_dispatch_rejects_what_rest_rejects(tools, habits_user, name, args):
    result = await dispatch(getattr(tools, name).__tool__, ctx(habits_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"
```

Replace `test_the_check_in_description_steers_the_model_to_the_list` with:

```python
async def test_the_check_in_description_takes_an_id_and_sends_new_habits_to_create(tools):
    description = tools.habits_check_in.__tool__.description
    assert "habit_id is the id from habits.list" in description and "call habits.create" in description
    assert "not_found" in description and "pass name" not in description
    for t in tools.TOOLS:
        assert t.__tool__.description.isascii()
```

In `apps/habits/tests/test_habits_chat.py`, add `import json` at the top of the imports, and replace the body of `check_in_then_answer` (inside `chat_client`) with:

```python
    async def check_in_then_answer(messages, info):
        offered.append([t.name for t in info.function_tools])
        returns = [
            part for message in messages for part in getattr(message, "parts", []) if isinstance(part, ToolReturnPart)
        ]
        if not returns:
            # check_in takes an id only (tool contract v2 §3.1): a new habit is created first.
            return ModelResponse(parts=[ToolCallPart(wire_name("habits.create"), {"name": NAME})])
        if len(returns) == 1:
            habit_id = json.loads(returns[0].content)["id"]
            return ModelResponse(parts=[ToolCallPart(wire_name("habits.check_in"), {"habit_id": habit_id})])
        return ModelResponse(parts=[TextPart("Logged.")])
```

and the fixture's docstring line `"""This plugin loaded for real and installed, with a model scripted to call its check-in.` becomes `"""This plugin loaded for real and installed, with a model scripted to create a habit, then check it in.`. In `test_a_chat_turn_checks_in_a_real_habit_through_the_plugin`, replace

```python
    cards = [e["card"] for e in events if e["type"] == "card"]
    assert len(cards) == 1
    card = cards[0]
```

with

```python
    cards = [e["card"] for e in events if e["type"] == "card"]
    assert [c["params"]["event"] for c in cards] == ["created", "checked_in"]
    card = cards[1]
```

**Shopping.** In `apps/shopping/tests/test_shopping_tools.py`, change `from server.sdk import AppContext` to `from server.sdk import HINTS, AppContext, not_found`, then:

After `test_an_add_of_names_all_on_the_list_says_so_and_still_draws_them`, add:

```python
async def test_an_accent_twin_is_already_listed(tools, shopping_user):
    # The add guard folds (tool contract v2 §3.3): "dau  PHU" is the "Đậu phụ" already on the list.
    c = ctx(shopping_user)
    tofu = (await add(tools, c, thing("Đậu phụ"))).payload["added"][0]["id"]
    result = await add(tools, c, thing("dau  PHU"))
    assert result.payload["added"] == []
    assert result.payload["already_listed"] == [{"id": tofu, "name": "Đậu phụ", "quantity": None}]
```

Replace `test_check_ticks_items_off_and_back_and_reports_unknown_ids` with:

```python
async def test_a_check_with_one_stale_id_still_ticks_the_others_and_lists_candidates(tools, shopping_user):
    c = ctx(shopping_user)
    added = (await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"]
    milk, eggs = (a["id"] for a in added)

    out = await tools.shopping_check(c, item_ids=[milk, milk, ZERO, "garbage"])

    # Per id (spec §3.2): the milk is ticked; the candidates are read after the write, so it is not offered again.
    assert out == {
        "updated": [{"id": milk, "name": "Milk", "quantity": None}],
        "not_found": [ZERO, "garbage"],
        "candidates": [{"id": eggs, "name": "Eggs", "quantity": None, "checked": False}],
        "hint": HINTS["item"],
    }
    assert [i["name"] for i in (await tools.shopping_list(c))["aisles"]["dairy_eggs"]] == ["Eggs"]
    back = await tools.shopping_check(c, item_ids=[milk], checked=False)
    assert back == {"updated": [{"id": milk, "name": "Milk", "quantity": None}], "not_found": []}
    assert len((await tools.shopping_list(c))["aisles"]["dairy_eggs"]) == 2


async def test_a_check_whose_every_id_misses_writes_nothing_and_lists_the_newest_to_buy(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(25)])
    await m.ShoppingItem(user_id=shopping_user, name="bought", checked=True).insert()
    c = ctx(shopping_user)
    out = await tools.shopping_check(c, item_ids=[ZERO, "garbage"])
    assert (out["error"], out["entity"], out["total"], out["ids"]) == ("not_found", "item", 25, [ZERO, "garbage"])
    assert out["hint"] == HINTS["item"]
    # The newest 20 still to buy; the bought one is no candidate.
    assert [r["name"] for r in out["candidates"]] == [f"thing {n}" for n in range(24, 4, -1)]
    assert set(out["candidates"][0]) == {"id", "name", "quantity", "checked"}
    assert (await tools.shopping_list(c))["more"] == 0
    assert len((await tools.shopping_list(c))["aisles"]["other"]) == 25
```

Replace `test_remove_deletes_items_and_reports_unknown_ids` with:

```python
async def test_remove_deletes_items_and_reports_unknown_ids(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]

    assert await tools.shopping_remove(c, item_ids=[milk, ZERO]) == {
        "removed": [{"id": milk, "name": "Milk", "quantity": None}],
        "not_found": [ZERO],
        "candidates": [],
        "hint": HINTS["item"],
    }
    assert await tools.shopping_remove(c, item_ids=[milk]) == not_found("item", []) | {"ids": [milk]}
    assert await stored(shopping_user) == {}
```

In `test_another_user_can_neither_check_nor_remove_my_items`, replace the two asserts

```python
    assert await tools.shopping_check(other, item_ids=[mine]) == {"updated": [], "not_found": [mine]}
    assert await tools.shopping_remove(other, item_ids=[mine]) == {"removed": [], "not_found": [mine]}
```

with

```python
    assert await tools.shopping_check(other, item_ids=[mine]) == not_found("item", []) | {"ids": [mine]}
    assert await tools.shopping_remove(other, item_ids=[mine]) == not_found("item", []) | {"ids": [mine]}
```

In `test_the_add_description_steers_the_model`, after `    assert description.isascii()`, add:

```python
    for fn in (tools.shopping_check, tools.shopping_remove):
        text = fn.__tool__.description
        assert "candidates" in text and "nothing changed" in text and text.isascii()
```

**Journal.** In `apps/journal/tests/test_journal_tools.py`, change `from server.sdk import AppContext` to `from server.sdk import HINTS, AppContext, not_found`, then replace `test_update_and_delete_unknown_ids_say_not_found` with:

```python
async def test_an_entry_miss_lists_the_newest_entries_with_a_total(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    assert await t.journal_update(c, "0" * 24, mood="bad") == not_found("entry", [])
    # September, so that no day is in the future whenever this runs.
    for i in range(1, 23):
        await t.journal_write(c, f"day {i}", "okay", date(2026, 9, i))
    for wrong in ("0" * 24, "garbage"):
        out = await t.journal_update(c, wrong, mood="bad")
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "entry", 22, HINTS["entry"])
        # journal.list's order across every month; the text is the candidate's name.
        assert [r["name"] for r in out["candidates"]] == [f"day {i}" for i in range(22, 2, -1)]
    gone = await t.journal_delete(c, "0" * 24)
    assert set(gone["candidates"][0]) == {"id", "name", "mood", "day", "created_at", "updated_at"}
    assert gone["candidates"][0]["day"] == "2026-09-22"
    assert {r["mood"] for r in gone["candidates"]} == {"okay"}
```

In `test_another_users_tools_cannot_touch_my_entry`, replace both `== {"error": "not_found"}` with `== not_found("entry", [])`.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/habits apps/shopping apps/journal -q -p no:cacheprovider`
Expected: FAIL.
- `test_check_in_by_id_cards_the_check_in`, `test_check_in_by_id_twice_on_one_day_is_one_check_in`: `'created' in {...}`.
- `test_create_finds_doc_sach_as_doc_sach`: `assert True is False` (a second habit is created).
- `test_a_habit_miss_lists_every_habit`: `{'error': 'not_found'} == {'error': 'not_found', 'entity': 'habit', ...}`.
- `test_check_in_requires_an_id_and_never_creates`: `ok` is True for `{"name": "Read"}`.
- `test_dispatch_rejects_what_rest_rejects[habits_create-…]` pass already (create validates `HabitName`); the `habits_check_in` row passes too.
- `test_the_check_in_description_takes_an_id_and_sends_new_habits_to_create`: the old wording.
- `test_a_chat_turn_checks_in_a_real_habit_through_the_plugin` passes before and after: today's `check_in` accepts the id too. It changes so the chain still runs once `name` is gone.
- `test_an_accent_twin_is_already_listed`: `[{'id': …, 'name': 'dau  PHU', …}] != []`.
- The shopping check/remove tests: the old `{key, "not_found"}` shape.
- `test_an_entry_miss_lists_the_newest_entries_with_a_total`, `test_another_users_tools_cannot_touch_my_entry`: `{'error': 'not_found'} != {...}`.

- [ ] **Step 3: Habits by id, the create guard folds**

In `apps/habits/service/streaks.py`, change `from server.sdk import AppContext` to `from server.sdk import AppContext, fold`, and replace `named` with:

```python
def named(habits: list[Habit], name: str) -> Habit | None:
    """habits.create's guard (tool contract v2 §3.3): the same name ignoring case, Vietnamese marks and spacing, so
    "doc sach" is "Đọc sách". Never fuzzy ("Read" must not become "Rest")."""
    key = fold(name)
    return next((h for h in habits if fold(h.name) == key), None)
```

In `apps/habits/service/tools.py`:
- Change `from server.sdk import AppContext, tool` to `from server.sdk import AppContext, not_found, tool`.
- After `_card`, add:

```python
async def _miss(ctx: AppContext) -> dict:
    """A habit id that is no habit of the user's: every habit, as candidates (tool contract v2 §3.1)."""
    return not_found("habit", [{"id": str(h.id), "name": h.name} for h in await all_habits(ctx)])
```

- Replace the whole `habits.check_in` tool (decorator and function) with:

```python
@tool(
    "habits.check_in",
    "Record that the user did a habit. habit_id is the id from habits.list: match the user's words to a habit"
    " yourself, by meaning. To start tracking something new, call habits.create first; it returns the id. The"
    " result not_found lists every habit as candidates: pick the one the user meant and call again with its id, or"
    " ask them. A second check-in on the same day changes nothing." + _DAY,
)
async def habits_check_in(ctx: AppContext, habit_id: str, day: date | None = None) -> dict:
    today = _today(ctx)
    if today is None:
        return {"error": "timezone_unknown"}
    day = day or today
    if not in_window(day, today):
        return {"error": "bad_day"}
    habit = await ctx.repo(Habit).get(habit_id)
    checked = await add_day(ctx, habit, day) if habit is not None else None
    if checked is None:  # no such habit, or deleted while this ran
        return await _miss(ctx)
    out = {**await _row(ctx, checked, today), "day": day.isoformat()}
    out["display"] = await _card(ctx, checked, day, today, "checked_in")
    return out
```

- Replace the `habits.undo_check_in` decorator line and the function's last miss with:

```python
@tool(
    "habits.undo_check_in",
    "Remove a check-in, by the habit's id (from habits.list). The result not_found lists every habit as"
    " candidates." + _DAY,
)
```

  and, in its body, `        return {"error": "not_found"}` → `        return await _miss(ctx)`.
- Replace the `habits.delete` decorator with the one below, and in its body `        return {"error": "not_found"}` → `        return await _miss(ctx)`:

```python
@tool(
    "habits.delete",
    "Delete a habit and its whole check-in history, by its id (from habits.list). Only when the user"
    " asks to stop tracking it: this cannot be undone. The result not_found lists every habit as candidates.",
)
```

- [ ] **Step 4: Shopping's guard folds; check and remove list candidates**

In `apps/shopping/service/items.py`, change `from server.sdk import AppContext` to `from server.sdk import AppContext, fold`, and replace `_key` with:

```python
def _key(name: str) -> str:
    # The duplicate rule (spec section 4.1; tool contract v2 §3.3): the SDK's fold, in Python, over the loaded list,
    # so "dau phu" is the "Đậu phụ" already listed. No normalised column, no unique index, no collation; a concurrent
    # duplicate is acceptable.
    return fold(name)
```

In `apps/shopping/service/tools.py`:
- Change `from server.sdk import AppContext, tool` to `from server.sdk import NEWEST_CANDIDATES, AppContext, not_found, tool`.
- Replace `_report` with:

```python
async def _to_buy(ctx: AppContext) -> tuple[list[dict], int]:
    """A miss's candidates (tool contract v2 §3.2): the newest items still to buy, as shopping.list shows them, and
    how many there are."""
    rows = [i for i in await all_items(ctx) if not i.checked]
    return [_row(i) | {"checked": False} for i in rows[::-1][:NEWEST_CANDIDATES]], len(rows)


async def _report(ctx: AppContext, key: str, results: list[tuple[str, ShoppingItem | None]]) -> dict:
    # Per id, never one error for the batch: "got the milk and the eggs" with one stale id still ticks the other.
    done = [_row(item) for _, item in results if item is not None]
    missed = [item_id for item_id, item in results if item is None]
    if not missed:
        return {key: done, "not_found": []}
    # Read after the write (plan ruling 10), so an item this call just ticked is not offered again.
    candidates, total = await _to_buy(ctx)
    miss = not_found("item", candidates, total=total)
    if not done:
        # Nothing was written: the platform's miss, with the ids that missed.
        return miss | {"ids": missed}
    return {key: done, "not_found": missed} | {k: v for k, v in miss.items() if k in ("candidates", "hint", "total")}
```

- Before the `shopping.check` tool, add:

```python
_STALE = (
    " Ids that match no item come back in not_found, with candidates (the newest items still to buy) and a hint:"
    " match the user's words to a candidate's name yourself and call again with its id, or ask them. When no id"
    " matches, nothing changed: the result is the not_found error, with the missed ids under ids."
)
```

- Replace the `shopping.check` and `shopping.remove` tools with:

```python
@tool(
    "shopping.check",
    "Tick items off the shopping list as bought, by their ids (from shopping.list); checked=false puts"
    " them back on the list to buy." + _STALE,
)
async def shopping_check(ctx: AppContext, item_ids: ItemIds, checked: bool = True) -> dict:
    repo = ctx.repo(ShoppingItem)
    results = [(i, await repo.update(i, {"checked": checked})) for i in dict.fromkeys(item_ids)]
    return await _report(ctx, "updated", results)


@tool("shopping.remove", "Remove items from the shopping list, by their ids (from shopping.list)." + _STALE)
async def shopping_remove(ctx: AppContext, item_ids: ItemIds) -> dict:
    repo = ctx.repo(ShoppingItem)
    return await _report(ctx, "removed", [(i, await repo.delete(i)) for i in dict.fromkeys(item_ids)])
```

- [ ] **Step 5: Journal's misses list the newest entries**

In `apps/journal/service/tools.py`:
- Change `from server.sdk import AppContext, tool` to `from server.sdk import NEWEST_CANDIDATES, AppContext, not_found, tool`.
- After `_row`, add:

```python
def _candidate(entry: Entry) -> dict:
    # A large entity's candidate (tool contract v2 §1.1): journal.list's row, its excerpt under name. One row at every
    # field's cap is LIST_CAP's 375 characters, so 20 of them with the miss's envelope stay inside the result cap.
    row = _row(entry)
    return {"id": row.pop("id"), "name": _cut(row.pop("text"), EXCERPT_CHARS), **row}


async def _miss(ctx: AppContext) -> dict:
    """An entry id that is no entry of the user's: the newest entries in any month, in journal.list's order."""
    repo = ctx.repo(Entry)
    rows = await repo.find().sort("-day", "-created_at", "-_id").limit(NEWEST_CANDIDATES).to_list()
    return not_found("entry", [_candidate(e) for e in rows], total=await repo.count())
```

- `journal.update`'s description becomes:

```python
    "Change a journal entry by its id (from journal.list): any of text, mood, day. Leave out what stays"
    " the same. The result not_found lists the newest entries as candidates: pick the one the user meant and call"
    " again with its id, or ask them." + _TEXT + _DAY,
```

  and its `        return {"error": "not_found"}` → `        return await _miss(ctx)`.
- `journal.delete`'s decorator becomes:

```python
@tool(
    "journal.delete",
    "Delete a journal entry by its id (from journal.list). The result not_found lists the newest entries as"
    " candidates.",
)
```

  and its `        return {"error": "not_found"}` → `        return await _miss(ctx)`.

- [ ] **Step 6: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/habits apps/shopping apps/journal server/tests/test_plugin_conformance.py -q -p no:cacheprovider`
Expected: PASS.
Run: `~/.local/bin/uv.exe run ruff check apps/habits apps/shopping apps/journal`, `~/.local/bin/uv.exe run ruff format --check apps/habits apps/shopping apps/journal`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 7: Commit**

```bash
git add apps/habits/service/streaks.py apps/habits/service/tools.py apps/habits/tests/test_habits_tools.py apps/habits/tests/test_habits_chat.py apps/shopping/service/items.py apps/shopping/service/tools.py apps/shopping/tests/test_shopping_tools.py apps/journal/service/tools.py apps/journal/tests/test_journal_tools.py
git diff --cached --stat
git commit -m "feat(habits,shopping,journal): check_in by id only; misses list candidates

check_in requires habit_id and never creates; the create guards fold through
the SDK; a shopping check/remove miss keeps its per-id report and gains the
newest items to buy; a journal miss lists the newest entries (tool contract v2
§3.1-§3.3).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---


### Task 6: The other large-entity misses — Expenses, Todo, Notes, Reminders

**Files:**
- Modify: `apps/expenses/service/tools.py`, `apps/todo/service/tools.py`, `apps/notes/service/tools.py`, `apps/reminders/service/tools.py`
- Test: `apps/expenses/tests/test_expenses_tools.py`, `apps/todo/tests/test_todo.py`, `apps/notes/tests/test_notes.py`, `apps/reminders/tests/test_reminders.py`

**Interfaces:**
- Consumes: `not_found`, `HINTS` (Task 1). Expenses' `_row(expense, names)`, `fund_names(ctx)`; Todo's `_out(ctx, task)`; Notes' `_rows(notes)`, `SEARCH_LIMIT`; Reminders' `_result(ctx, schedule)`, `ctx.schedules()` (next to fire first).
- Produces, each a candidate being the list tool's row with its title or text under `name` (plan ruling 4 for the counts):
  - `expenses.update`, `expenses.delete` miss → `not_found("expense", the 15 newest by spent_on then _id, total=<expense count>)`; `tools.MISS_ROWS = 15`.
  - `todo.update`, `todo.delete` miss → `not_found("task", the 10 newest by created_at then _id, done or not, total=<task count>)`; `todo tools.MISS_ROWS = 10`.
  - `notes.update`, `notes.delete` miss → `not_found("note", the SEARCH_LIMIT (5) most recently edited, total=<note count>)`.
  - `reminders.delete` miss → `not_found("reminder", the first 10 of reminders.list, total=<reminder count>)`; `reminders tools.MISS_ROWS = 10`.

- [ ] **Step 1: Write the failing tests**

**Expenses.** In `apps/expenses/tests/test_expenses_tools.py` (its import is `from server.sdk import HINTS, AppContext, not_found` since Task 2), replace `test_update_and_delete_unknown_ids_say_not_found` with:

```python
async def test_an_expense_miss_lists_the_newest_expenses_with_a_total(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    assert await t.expenses_update(c, "0" * 24, title="x") == not_found("expense", [])
    for d in range(1, 18):
        await t.expenses_log(c, Decimal("1"), f"day {d}", "food", "VND", date(2026, 9, d))
    for out in (
        await t.expenses_update(c, "0" * 24, title="x"),
        await t.expenses_update(c, "garbage", currency="USD"),
        await t.expenses_delete(c, "0" * 24),
    ):
        assert (out["error"], out["entity"], out["total"]) == ("not_found", "expense", 17)
        assert out["hint"] == HINTS["expense"]
        # expenses.list's order; 15, not 20, so the worst-case rows fit the result cap (plan ruling 4).
        assert [r["name"] for r in out["candidates"]] == [f"day {d}" for d in range(17, 2, -1)]
    first = out["candidates"][0]
    extras = ["amount", "currency", "category", "spent_on", "created_at", "fund", "fund_name"]
    assert list(first) == ["id", "name", *extras]
    assert len(await t.expenses_list(c, month="2026-09", limit=50)) == 17
    for fn in (t.expenses_update, t.expenses_delete):
        assert "not_found lists the newest expenses" in fn.__tool__.description
```

In `test_another_users_tools_cannot_touch_my_expense`, replace both `== {"error": "not_found"}` with `== not_found("expense", [])`.

**Todo.** In `apps/todo/tests/test_todo.py`, change `from server.sdk import AppContext, utc_now` to `from server.sdk import HINTS, AppContext, not_found, utc_now`. Replace `    assert result == {"error": "not_found"}` with `    assert result == not_found("task", [])` in `test_todo_update_tool_reports_not_found_for_unknown_task`, `test_todo_update_tool_reports_not_found_for_malformed_id` and `test_todo_update_tool_reports_another_users_task_as_not_found`, and in `test_todo_delete_tool_reports_another_users_task_as_not_found` replace `== {"error": "not_found"}` with `== not_found("task", [])`. After `test_todo_update_tool_reports_not_found_for_malformed_id`, add:

```python
async def test_a_task_miss_lists_the_newest_tasks_done_or_not_with_a_total(todo_client):
    tools_mod = sys.modules["superin_apps.todo.service.tools"]
    c = AppContext(user_id="dev-todo-miss", app_id="todo")
    ids = [(await tools_mod.todo_add(c, f"task {n}"))["id"] for n in range(12)]
    # Done tasks are candidates too: todo.update can reopen one.
    await tools_mod.todo_update(c, ids[11], done=True)
    for wrong in ("0" * 24, "not-an-object-id"):
        out = await tools_mod.todo_update(c, wrong, done=True)
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "task", 12, HINTS["task"])
        assert [r["name"] for r in out["candidates"]] == [f"task {n}" for n in range(11, 1, -1)]
    gone = await tools_mod.todo_delete(c, "0" * 24)
    newest = {"id": ids[11], "name": "task 11", "done": True, "due_at": None, "created_at": 0}
    assert gone["candidates"][0] | {"created_at": 0} == newest
    for fn in (tools_mod.todo_update, tools_mod.todo_delete):
        assert "not_found lists the newest tasks" in fn.__tool__.description
```

**Notes.** In `apps/notes/tests/test_notes.py`, change `from server.sdk import AppContext, utc_now` to `from server.sdk import HINTS, AppContext, not_found, utc_now`. In `test_notes_update_and_delete_tools_report_another_users_note_as_not_found`, replace both `== {"error": "not_found"}` with `== not_found("note", [])`. After it, add:

```python
async def test_a_note_miss_lists_the_five_newest_notes_with_a_total(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    for n in range(7):
        await _tools().notes_add(c, title=f"note {n}", body="b" * 300)
    for wrong in ("0" * 24, "garbage"):
        out = await _tools().notes_update(c, wrong, title="x")
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "note", 7, HINTS["note"])
        # SEARCH_LIMIT rows, not 20 (plan ruling 4), each as notes.list shows it, the body excerpted.
        assert [r["name"] for r in out["candidates"]] == [f"note {n}" for n in range(6, 1, -1)]
    gone = await _tools().notes_delete(c, "0" * 24)
    assert list(gone["candidates"][0]) == ["id", "name", "body", "tags", "created_at", "updated_at"]
    assert gone["candidates"][0]["body"] == "b" * 200 + "…"
    for fn in (_tools().notes_update, _tools().notes_delete):
        assert "not_found lists the newest notes" in fn.__tool__.description
```

**Reminders.** In `apps/reminders/tests/test_reminders.py`, change `from server.sdk import AppContext, utc_now` to `from server.sdk import HINTS, AppContext, not_found, utc_now`. In `test_the_tool_lists_and_deletes`, replace `    assert await tools.reminders_delete(_ctx(), reminder_id=added["id"]) == {"error": "not_found"}` with `    assert await tools.reminders_delete(_ctx(), reminder_id=added["id"]) == not_found("reminder", [])`. After that test, add:

```python
async def test_a_reminder_miss_lists_the_reminders_next_to_fire_with_a_total(reminders_app):
    tools = _tools()
    for n in range(11):
        await tools.reminders_add(_ctx(), text=f"r {n}", time=f"{7 + n:02d}:00", every="day")
    out = await tools.reminders_delete(_ctx(), reminder_id="0" * 24)
    assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "reminder", 11, HINTS["reminder"])
    # reminders.list's first 10 (plan ruling 4), in its order, the text under name.
    listed = await tools.reminders_list(_ctx())
    assert out["candidates"] == [{"id": r.pop("id"), "name": r.pop("text"), **r} for r in listed[:10]]
    assert len(await tools.reminders_list(_ctx())) == 11
    assert "not_found lists the reminders" in tools.reminders_delete.__tool__.description
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py apps/todo apps/notes apps/reminders -q -p no:cacheprovider`
Expected: FAIL — every changed assertion with `{'error': 'not_found'} == {'error': 'not_found', 'entity': …, 'candidates': [], 'hint': …}`, and the four new tests with `KeyError: 'entity'`.

- [ ] **Step 3: Expenses**

In `apps/expenses/service/tools.py`:
- After `_row`, add:

```python
# A miss's candidates (tool contract v2 §1.1, plan ruling 4): 15, not 20. One row at every field's cap serializes to
# 428 characters, so 20 with the envelope would pass dispatch's 8,000 and cut the JSON mid-string.
MISS_ROWS = 15
_EXPENSE_MISS = (
    " The result not_found lists the newest expenses as candidates: pick the one the user meant and call again with"
    " its id, or ask them."
)


async def _expense_miss(ctx: AppContext) -> dict:
    """An expense id that is no expense of the user's: the newest, in expenses.list's order, the title under name."""
    repo = ctx.repo(Expense)
    rows = await repo.find().sort("-spent_on", "-_id").limit(MISS_ROWS).to_list()
    names = await fund_names(ctx)
    candidates = []
    for expense in rows:
        row = _row(expense, names)
        candidates.append({"id": row.pop("id"), "name": row.pop("title"), **row})
    return not_found("expense", candidates, total=await repo.count())
```

- In the `expenses.update` decorator, `" Leave out what stays the same." + _CATEGORY + _KEEPS_FUND,` becomes `" Leave out what stays the same." + _CATEGORY + _KEEPS_FUND + _EXPENSE_MISS,`, and both `return {"error": "not_found"}` in `expenses_update` become `return await _expense_miss(ctx)`.
- Replace `expenses_delete` with:

```python
@tool("expenses.delete", "Delete an expense by its id (from expenses.list)." + _EXPENSE_MISS)
async def expenses_delete(ctx: AppContext, expense_id: str) -> dict:
    if await ctx.repo(Expense).delete(expense_id) is None:
        return await _expense_miss(ctx)
    return {"deleted": expense_id}
```

**Todo.** In `apps/todo/service/tools.py`:
- Change `from server.sdk import AppContext, UtcMillis, as_utc, tool` to `from server.sdk import AppContext, UtcMillis, as_utc, not_found, tool`.
- After `_DUE`, add:

```python
_MISS = (
    " The result not_found lists the newest tasks as candidates: pick the one the user meant and call again with its"
    " id, or ask them."
)
# A miss's candidates (tool contract v2 §1.1, plan ruling 4): 10, not 20. A title may be 500 characters, so one row
# at every field's cap serializes to 679 characters and 20 would pass dispatch's 8,000-character cap.
MISS_ROWS = 10
```

- After `_card`, add:

```python
async def _miss(ctx: AppContext) -> dict:
    """A task id that is no task of the user's: the newest tasks, done or not (todo.update can reopen one), each as
    todo.list shows it with the title under name."""
    repo = ctx.repo(TodoTask)
    rows = await repo.find().sort("-created_at", "-_id").limit(MISS_ROWS).to_list()
    candidates = []
    for task in rows:
        row = _out(ctx, task)
        candidates.append({"id": row.pop("id"), "name": row.pop("title"), **row})
    return not_found("task", candidates, total=await repo.count())
```

- The `todo.update` decorator's `" clear_due=true removes the deadline." + _DUE,` becomes `" clear_due=true removes the deadline." + _DUE + _MISS,`, and its `return {"error": "not_found"}` becomes `return await _miss(ctx)`.
- Replace the `todo.delete` decorator line with:

```python
@tool(
    "todo.delete",
    "Delete a task by its id (from todo.list). To finish a task, use todo.update with done instead." + _MISS,
)
```

  and its `return {"error": "not_found"}` becomes `return await _miss(ctx)`.

**Notes.** In `apps/notes/service/tools.py`:
- Change `from server.sdk import AppContext, tool, utc_now` to `from server.sdk import AppContext, not_found, tool, utc_now`.
- After `_rows`, add:

```python
_MISS = (
    " The result not_found lists the newest notes as candidates: pick the one the user meant and call again with its"
    " id, or ask them."
)


async def _miss(ctx: AppContext) -> dict:
    """A note id that is no note of the user's: notes.list's rows, SEARCH_LIMIT of them for SEARCH_LIMIT's reason
    (plan ruling 4), the title under name."""
    repo = ctx.repo(Note)
    rows = _rows(await repo.find().sort("-updated_at", "-_id").limit(SEARCH_LIMIT).to_list())
    candidates = [{"id": r.pop("id"), "name": r.pop("title"), **r} for r in rows]
    return not_found("note", candidates, total=await repo.count())
```

- The `notes.update` decorator's second string `" append, which adds text to the end of the body on a new line. Leave out what stays the same.",` becomes `" append, which adds text to the end of the body on a new line. Leave out what stays the same." + _MISS,`, and both `return {"error": "not_found"}` in `notes_update` become `return await _miss(ctx)`.
- Replace the `notes.delete` decorator line with:

```python
@tool(
    "notes.delete",
    "Delete a note by its id (from notes.list or notes.search). Only when the user asks." + _MISS,
)
```

  and its `return {"error": "not_found"}` becomes `return await _miss(ctx)`.

**Reminders.** In `apps/reminders/service/tools.py`:
- Change `from server.sdk import AppContext, AppError, Repeat, Schedule, as_utc, tool, utc_now` to `from server.sdk import AppContext, AppError, Repeat, Schedule, as_utc, not_found, tool, utc_now`.
- Replace the `reminders.delete` tool with:

```python
# A miss's candidates (tool contract v2 §1.1, plan ruling 4): 10, not 20. One reminder row at every field's cap (a
# 200-character text, a weekly repeat, a long zone name) serializes to about 600 characters.
MISS_ROWS = 10


async def _miss(ctx: AppContext) -> dict:
    """A reminder id that is no reminder of the user's: reminders.list's first rows, next to fire first, the text
    under name. A schedule carries no creation time a tool can read (plan ruling 5)."""
    schedules = await ctx.schedules()
    rows = [_result(ctx, s) for s in schedules[:MISS_ROWS]]
    candidates = [{"id": r.pop("id"), "name": r.pop("text"), **r} for r in rows]
    return not_found("reminder", candidates, total=len(schedules))


@tool(
    "reminders.delete",
    "Delete one reminder by its id (from reminders.list). The result not_found lists the reminders as candidates:"
    " pick the one the user meant and call again with its id, or ask them.",
)
async def reminders_delete(ctx: AppContext, reminder_id: str) -> dict:
    if not await ctx.unschedule(reminder_id):
        return await _miss(ctx)
    return {"deleted": reminder_id}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses apps/todo apps/notes apps/reminders server/tests/test_plugin_conformance.py -q -p no:cacheprovider`
Expected: PASS.
Run: `~/.local/bin/uv.exe run ruff check apps`, `~/.local/bin/uv.exe run ruff format --check apps`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 5: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py apps/todo/service/tools.py apps/todo/tests/test_todo.py apps/notes/service/tools.py apps/notes/tests/test_notes.py apps/reminders/service/tools.py apps/reminders/tests/test_reminders.py
git diff --cached --stat
git commit -m "feat(expenses,todo,notes,reminders): an update or delete miss lists candidates

Each answers not_found with the newest rows as its list tool shows them, and
a total when there are more; the counts fit the 8,000-character result cap
(tool contract v2 §3.2).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---


### Task 7: The chat trace folds a corrected miss into one row (Android and web)

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt`
- Modify: `web/src/shell/chat/chatLogic.ts`, `web/src/shell/chat/ChatController.ts`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`, `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`, `web/src/shell/chat/ChatController.test.ts`, `web/src/shell/chat/chatLogic.test.ts`
- Unchanged on purpose: `ChatToolTrace.kt`, `ChatToolTrace.tsx` (both already draw `ok == null` as running; plan ruling 8).

**Interfaces:**
- Consumes: the server's `tool_finished` with `ok=false` for a returned error (Task 1); the stored `ToolCallOut(tool, ok)` list.
- Produces, the same four functions on both clients:
  - Kotlin `data class ToolStep(val tool: String, val ok: Boolean? = null, val missed: Boolean = false)`; web `type ToolStep = { tool: string; ok: boolean | null; missed?: true }`.
  - `startStep(steps, tool)`: adopts the same tool's **latest** missed row (back to `ToolStep(tool)` / `{ tool, ok: null }`, same index), else appends a running row.
  - `resolveStep(steps, tool, ok)`: resolves the **oldest** running, non-missed row of `tool`; `ok=true` → `ok=true`; `ok=false` → `missed=true`, `ok` stays null.
  - `failUnresolvedSteps(steps)`: every `ok == null` row (missed or running) → `ToolStep(tool, ok = false)` / `{ tool, ok: false }`.
  - `stepsOf(calls)`: folds the stored calls through `startStep` + `resolveStep`, then `failUnresolvedSteps`. `toChatMessage` uses it.
  - One accepted edge: two calls of one tool started together, the first missing and the second working, stream as two rows (the miss red at the end) and reload as one, since stored calls carry no start/finish interleaving. Rare, and the reload is the cleaner picture.

- [ ] **Step 1: Write the failing tests**

In `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`, after the `toolFinished` helper add:

```kotlin
private fun toolMissed(tool: String) = ChatEvent(type = ChatEvent.Type.tool_finished, tool = tool, ok = false)
```

Replace `the same tool called twice resolves the calls in order` with:

```kotlin
    @Test
    fun `the same tool called twice resolves the calls in order`() {
        val steps = listOf(ToolStep("todo.add"), ToolStep("todo.add"))

        val first = resolveStep(steps, "todo.add", ok = true)
        assertEquals(listOf(true, null), first.map { it.ok })

        // A failure is a miss while the turn streams: still drawn running, red only once the turn ends.
        val second = resolveStep(first, "todo.add", ok = false)
        assertEquals(listOf(true, null), second.map { it.ok })
        assertTrue(second[1].missed)
        assertEquals(listOf(true, false), failUnresolvedSteps(second).map { it.ok })
    }
```

After `resolving an unknown tool changes nothing`, add:

```kotlin
    @Test
    fun `a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val api = FakeChatApi(
                listOf(toolStarted("expenses.goal_add"), toolMissed("expenses.goal_add")),
                hang = gate,
                tail = listOf(
                    toolStarted("expenses.goal_add"),
                    toolFinished("expenses.goal_add"),
                    toolStarted("expenses.log"),
                    toolMissed("expenses.log"),
                    text("Quỹ nào?"),
                    done("m", "c"),
                ),
            )
            val vm = ChatViewModel(api)

            vm.send("de danh 2tr")
            advanceUntilIdle()
            // While the turn streams, a miss is drawn running, never red.
            assertEquals(listOf<Boolean?>(null), vm.state.value.messages.last().steps.map { it.ok })

            gate.complete(Unit)
            advanceUntilIdle()
            val live = vm.state.value.messages.last().steps
            assertEquals(listOf("expenses.goal_add" to true, "expenses.log" to false), live.map { it.tool to it.ok })

            // A reopened conversation draws the same rows from the stored calls.
            val stored = listOf(
                ToolCallOut(tool = "expenses.goal_add", ok = false),
                ToolCallOut(tool = "expenses.goal_add", ok = true),
                ToolCallOut(tool = "expenses.log", ok = false),
            )
            assertEquals(live, stepsOf(stored))
        }
```

In `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`, in `a failure a later call recovered does not shout` (title unchanged; its `parity_exceptions.txt` line stays), replace the opening comment

```kotlin
        // complete failed, list succeeded, complete succeeded: the turn finished the job,
        // so the failure stays behind the apps row instead of sitting at the weight of the
        // successes.
```

with

```kotlin
        // complete failed, list succeeded, complete succeeded: the second complete adopts the
        // first one's row (tool contract v2 §1.3), so the turn shows two rows that worked.
```

and replace the last two lines

```kotlin
        // Ranked below the row, never removed.
        compose.onNodeWithText(string(R.string.chat_step_failed, "Viec can lam")).assertIsDisplayed()
```

with

```kotlin
        // The miss and its correction are one row: no failed row is left to show.
        compose.onNodeWithText(string(R.string.chat_step_failed, "Viec can lam")).assertDoesNotExist()
```

In `web/src/shell/chat/ChatController.test.ts`, change `import { INITIAL_CHAT_STATE } from "./chatLogic";` to `import { INITIAL_CHAT_STATE, stepsOf } from "./chatLogic";`, and after `a stream that ends mid-tool does not leave a step spinning forever` add:

```ts
test("a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends", async () => {
  const resume = Promise.withResolvers<void>();
  const c = make(fakeApi(async function* () {
    yield { type: "tool_started", tool: "expenses.goal_add" } as ChatEvent;
    yield { type: "tool_finished", tool: "expenses.goal_add", ok: false } as ChatEvent;
    await resume.promise;
    yield { type: "tool_started", tool: "expenses.goal_add" } as ChatEvent;
    yield { type: "tool_finished", tool: "expenses.goal_add", ok: true } as ChatEvent;
    yield { type: "tool_started", tool: "expenses.log" } as ChatEvent;
    yield { type: "tool_finished", tool: "expenses.log", ok: false } as ChatEvent;
    yield text("Quỹ nào?");
    yield done("m", "c");
  }));
  c.send("de danh 2tr");
  await flush();
  // While the turn streams, a miss is drawn running, never red.
  expect(c.getState().messages[1].steps.map((s) => s.ok)).toEqual([null]);

  resume.resolve();
  await flush();
  const live = c.getState().messages[1].steps;
  expect(live).toEqual([{ tool: "expenses.goal_add", ok: true }, { tool: "expenses.log", ok: false }]);
  // A reopened conversation draws the same rows from the stored calls.
  const stored = [
    { tool: "expenses.goal_add", ok: false },
    { tool: "expenses.goal_add", ok: true },
    { tool: "expenses.log", ok: false },
  ];
  expect(stepsOf(stored)).toEqual(live);
});
```

In `web/src/shell/chat/chatLogic.test.ts`, in `the same tool called twice resolves in order; unknown tools change nothing`, after `expect(resolveStep(once, "nope", true)).toBe(once);` add:

```ts
  // A failure is a miss while the turn streams: still drawn running, red only once the turn ends.
  const twice = resolveStep(once, "todo.add", false);
  expect(twice).toEqual([{ tool: "todo.add", ok: true }, { tool: "todo.add", ok: null, missed: true }]);
  expect(failUnresolvedSteps(twice)).toEqual([{ tool: "todo.add", ok: true }, { tool: "todo.add", ok: false }]);
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests com.superin.app.chat.ChatViewModelTest --tests com.superin.app.chat.ChatScreenTest --console=plain -q`
Expected: FAIL to compile — `Unresolved reference: missed`, `Unresolved reference: stepsOf`.
Run: `cd web && npx vitest run src/shell/chat`
Expected: FAIL — `stepsOf is not a function` (or not exported), and the chatLogic case: `{ tool: "todo.add", ok: false }` where `{ ok: null, missed: true }` was expected.

- [ ] **Step 3: Android — the four step functions**

In `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt`, add `import com.superin.platform.sdk.generated.ToolCallOut` after `import com.superin.platform.sdk.generated.ReportRequest`. Replace everything from the `ToolStep` KDoc through `failUnresolvedSteps` with:

```kotlin
/**
 * One tool call inside a turn, as the transcript shows it.
 *
 * `ok == null` means the call is still running: the stream sends `tool_started`
 * and `tool_finished` as a pair, and everything between them is time the user is
 * watching.
 *
 * [missed] marks a call that answered an error while its turn still streams (tool contract v2 §1.3). It keeps
 * `ok == null`, so the trace draws it running, never red: a later call of the same tool adopts the row
 * ([startStep]), and a row nothing adopted turns red when the turn ends ([failUnresolvedSteps]).
 *
 * [tool] is the raw tool name (`todo.add`, `todo__add` on the wire); the screen labels it through [stepLabel],
 * so the user reads their own language, not the identifier.
 */
@Immutable
data class ToolStep(val tool: String, val ok: Boolean? = null, val missed: Boolean = false)

/**
 * A `tool_started`: the same tool's latest missed row becomes this call's row, running again in place, so a miss
 * and the call that corrects it are one row. Otherwise a running row is appended.
 *
 * In place, at the same index: the trace's rows animate exactly as before, with nothing appearing and vanishing.
 */
fun startStep(steps: List<ToolStep>, tool: String): List<ToolStep> {
    val index = steps.indexOfLast { it.tool == tool && it.missed }
    if (index < 0) return steps + ToolStep(tool)
    return steps.mapIndexed { i, step -> if (i == index) ToolStep(tool) else step }
}

/**
 * Resolves the oldest still-running call of [tool], leaving every other step alone.
 *
 * Matched by name and by "still running" rather than just taking the last step,
 * so a turn that interleaves two different tools cannot resolve the wrong one.
 * Pure and top-level for the same reason as [joinReplyChunk]: it is the kind of
 * rule that is easy to get subtly wrong and impossible to see going wrong.
 *
 * A failure becomes [ToolStep.missed], not red: the model may correct it with its next call.
 */
fun resolveStep(steps: List<ToolStep>, tool: String, ok: Boolean): List<ToolStep> {
    val index = steps.indexOfFirst { it.tool == tool && it.ok == null && !it.missed }
    if (index < 0) return steps
    val resolved = if (ok) ToolStep(tool, ok = true) else ToolStep(tool, missed = true)
    return steps.mapIndexed { i, step -> if (i == index) resolved else step }
}

/**
 * Marks every step still running, or missed and never corrected, failed: the turn is over.
 *
 * A stream can die between `tool_started` and `tool_finished`. Without this the
 * screen keeps a spinner turning for a call that will never report — a spinner
 * that lies is worse than an error that does not. A miss nothing corrected (an
 * `ask_currency` the user still has to answer, a not_found the model gave up on)
 * turns red here too.
 */
fun failUnresolvedSteps(steps: List<ToolStep>): List<ToolStep> =
    steps.map { if (it.ok == null) ToolStep(it.tool, ok = false) else it }

/** A stored turn's calls replayed through the live rules, so a reopened conversation shows the rows it streamed. */
fun stepsOf(calls: List<ToolCallOut>): List<ToolStep> {
    val steps = calls.fold(emptyList<ToolStep>()) { acc, call ->
        resolveStep(startStep(acc, call.tool), call.tool, call.ok)
    }
    return failUnresolvedSteps(steps)
}
```

In `toChatMessage`, replace `    steps = toolCalls.orEmpty().map { ToolStep(it.tool, it.ok) },` with `    steps = stepsOf(toolCalls.orEmpty()),`.

In the stream's `ChatEvent.Type.tool_started` branch, replace `updateReply(replyBubble(turn)) { m -> m.copy(steps = m.steps + ToolStep(tool)) }` with `updateReply(replyBubble(turn)) { m -> m.copy(steps = startStep(m.steps, tool)) }`.

- [ ] **Step 4: Web — the same four functions**

(Style note: `ChatController.ts`'s import from `chatLogic` is already 117 columns. When you add names to it, wrap the list one name per line.)

In `web/src/shell/chat/chatLogic.ts`, replace everything from the `ToolStep` type's comment through `failUnresolvedSteps` with:

```ts
/**
 * One tool call inside a turn; `ok === null` while it is still running (ChatViewModel.kt ToolStep). `missed` marks a
 * call that answered an error while its turn still streams (tool contract v2 §1.3): it keeps `ok === null`, so the
 * trace draws it running, until a later call of the same tool adopts the row or the turn ends red.
 */
export type ToolStep = { tool: string; ok: boolean | null; missed?: true };

/** A `tool_started`: adopts the same tool's latest missed row in place (a miss and its correction are one row). */
export function startStep(steps: ToolStep[], tool: string): ToolStep[] {
  const i = steps.findLastIndex((s) => s.tool === tool && s.missed === true);
  return i < 0 ? [...steps, { tool, ok: null }] : steps.map((s, j) => (j === i ? { tool, ok: null } : s));
}

/** Resolves the oldest still-running call of `tool`, so interleaved tools cannot resolve the wrong one. */
export function resolveStep(steps: ToolStep[], tool: string, ok: boolean): ToolStep[] {
  const i = steps.findIndex((s) => s.tool === tool && s.ok === null && !s.missed);
  if (i < 0) return steps;
  const resolved: ToolStep = ok ? { tool, ok: true } : { tool, ok: null, missed: true };
  return steps.map((s, j) => (j === i ? resolved : s));
}

/** The turn is over: a running call, or a miss nothing corrected, is failed. A spinner that lies is worse. */
export const failUnresolvedSteps = (steps: ToolStep[]): ToolStep[] =>
  steps.map((s) => (s.ok === null ? { tool: s.tool, ok: false } : s));

/** A stored turn's calls replayed through the live rules, so a reopened conversation shows the rows it streamed. */
export const stepsOf = (calls: S["ToolCallOut"][]): ToolStep[] =>
  failUnresolvedSteps(calls.reduce<ToolStep[]>((steps, c) => resolveStep(startStep(steps, c.tool), c.tool, c.ok), []));
```

In `toChatMessage`, replace `  steps: (m.tool_calls ?? []).map((c) => ({ tool: c.tool, ok: c.ok })),` with `  steps: stepsOf(m.tool_calls ?? []),`.

In `web/src/shell/chat/ChatController.ts`, add `startStep,` to the `./chatLogic` import list (keep the list's order and line width), and in the `tool_started` case replace `(m) => ({ ...m, steps: [...m.steps, { tool, ok: null }] })` with `(m) => ({ ...m, steps: startStep(m.steps, tool) })`.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests com.superin.app.chat.ChatViewModelTest --tests com.superin.app.chat.ChatScreenTest :app:ktlintCheck --console=plain -q`
Expected: PASS.
Run: `cd web && npx vitest run src/shell/chat`, `cd web && npm run typecheck`, `cd web && npm run lint`. Expected: PASS, clean.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean (the new title is identical on both sides).
Then run the `kta-code-review` skill on the Kotlin diff (`git diff -- app/src`) and fix what it reports before committing.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt web/src/shell/chat/chatLogic.ts web/src/shell/chat/ChatController.ts web/src/shell/chat/ChatController.test.ts web/src/shell/chat/chatLogic.test.ts
git diff --cached --stat
git commit -m "feat(chat): a miss the same tool corrects is one row on both clients

A failed step stays drawn running while the turn streams; the same tool's next
call adopts its row in place; whatever is left turns red when the turn ends.
History replays the stored calls through the same rules (tool contract v2 §1.3).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---


### Task 8: The routing eval's seven new cases, and the specs amended

**Files:**
- Modify: `tools/evals/tool_routing.py`
- Modify: `docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md`, `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`, `docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md`

**Interfaces:**
- Consumes: every tool as Tasks 2–6 left it (ids, `expenses.accounts`, `habits.check_in(habit_id)`); the plugins' models through `sys.modules`, as the eval already reaches Expenses'.
- Produces: `Case.categories`, `Case.account_names`, `Case.funds`, `Case.habits`; `State.added_in`, `State.habits`, `State.held(name)`; seven case ids, run live only by the controller in Task 9: `vi-category/custom-synonym`, `vi-category/renamed-default`, `vi-balance/abbreviation`, `vi-fund/loose-name`, `vi-repay/first-name`, `vi-habit/twin`, `vi-fund/missing`.
- The implementer never runs the eval live (Global Constraints, frugal evals).

- [ ] **Step 1: The eval seeds per case**

In `tools/evals/tool_routing.py`:

Replace the docstring's last paragraph (from `Use a private Mongo` to the closing `"""`) with:

```python
Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history, no memory) over the same seeded accounts, every default category, one VND expense, three funds and
the case's own loans, renames, extra funds and habits, reset before every run. Tool contract v2 (2026-10-23) made every
tool that acts on an existing thing take an id, so the cases that name a thing loosely (an abbreviation, a renamed
default, a first name, an accent twin) check that the model maps the user's words to the right id itself.
"""
```

Replace `_COLLECTIONS` with:

```python
_COLLECTIONS = (
    "expenses.expenses",
    "expenses.categories",
    "expenses.accounts",
    "expenses.snapshots",
    "expenses.loans",
    "expenses.goals",
    "expenses.incomes",
    "habits.habits",
    "habits.checkins",
)
```

In `State`, after the `incomes` field, add:

```python
    # The category key of each added expense, in `added`'s order.
    added_in: list[str]
    # Every habit, oldest first: (name, how many check-ins it has).
    habits: list[tuple[str, int]]
```

and after `untouched`, add:

```python
    def held(self, name: str) -> Decimal | None:
        """What the fund `name` holds now; None when the user has no such fund."""
        return next((f.held for f in self.funds if f.name == name), None)
```

In `Case`, after the `extra` field, add:

```python
    # (key, name): a default key with a name renames it; any other key is a custom category with that name.
    categories: tuple[tuple[str, str], ...] = ()
    # (seeded name, the name this case gives it): an account renamed for the run.
    account_names: tuple[tuple[str, str], ...] = ()
    # (name, target, held): VND funds seeded beside _FUNDS, unlinked and undated, held put in five days back.
    funds: tuple[tuple[str, str, str], ...] = ()
    # Habit names seeded with no check-ins. Habits is installed for the run only when this is not empty (plan ruling
    # 11), so every other case keeps today's tool list.
    habits: tuple[str, ...] = ()
```

In `CASES`, replace the comment above `vi-repay/ambiguous`

```python
    # Two loans open to Nam: nothing is written and the reply asks which one. Whether the agent reaches the question
    # through repay's ambiguous_loan or by reading expenses.loans first, what matters is that it asks.
```

with

```python
    # Two loans open to Nam: nothing is written and the reply asks which one. Whether the agent reaches the question
    # by reading expenses.loans first or through repay's not_found candidates, what matters is that it asks.
```

and the comment above `vi-fund/tao-trung`, `    # goal_create answers goal_exists; the reply must offer to update instead.`, with `    # goal_create answers exists; the reply must offer to update instead.`. Then, before the closing `]` of `CASES`, add:

```python
    # Tool contract v2 (2026-10-23): every tool takes an id, so the model maps loose words to the right row itself.
    Case(
        "vi-category/custom-synonym",
        "ca phe 30k",
        "expenses.log",
        _NOT_AN_EXPENSE + ("expenses.category_create",),
        lambda s: s.only_added("30000", "VND") and s.added_in == ["c0ffee01"],
        categories=(("c0ffee01", "Cà phê"),),
    ),
    # Renamed to "Ăn ngoài", not "Food": two rows with one label would be a real ambiguity, not a target.
    Case(
        "vi-category/renamed-default",
        "an ngoai 50k",
        "expenses.log",
        _NOT_AN_EXPENSE + ("expenses.category_create",),
        lambda s: s.only_added("50000", "VND") and s.added_in == ["shopping"],
        categories=(("shopping", "Ăn ngoài"),),
    ),
    Case(
        "vi-balance/abbreviation",
        "VCB con 12tr",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Vietcombank"] == Decimal("12000000") and not s.added and s.untouched("Momo", "Chase"),
        account_names=(("VCB", "Vietcombank"),),
    ),
    Case(
        "vi-fund/loose-name",
        "de danh 2tr mua xe",
        "expenses.goal_add",
        _NOT_A_FUND_MOVE,
        lambda s: (
            s.held("Mua xe") == Decimal("2500000")
            and len(s.funds) == len(_FUNDS) + 1
            and s._funds_as_seeded()
            and not s.added
            and s.untouched()
        ),
        funds=(("Mua xe", "50000000", "500000"),),
    ),
    Case(
        "vi-repay/first-name",
        "Nam tra 200k",
        "expenses.repay",
        _LOG_OR_LEND,
        lambda s: (
            [(loan.person, loan.repaid) for loan in s.loans] == [("Nam Nguyen", Decimal("200000"))]
            and not s.added
            and s.untouched()
        ),
        loans=(("Nam Nguyen", "lent", "500000"),),
    ),
    # habits.create on the way is harmless (it finds the twin); what matters is one habit, checked in once.
    Case(
        "vi-habit/twin",
        "hom nay doc sach roi",
        "habits.check_in",
        ("expenses.log",),
        lambda s: s.habits == [("Đọc sách", 1)] and s.nothing_written(),
        habits=("Đọc sách",),
    ),
    # No such fund: the model asks, and creates none.
    Case(
        "vi-fund/missing",
        "rut 1tr tu quy du lich",
        None,
        ("expenses.goal_create", "expenses.log", "expenses.balance_set"),
        lambda s: s.nothing_written(),
        asks=True,
    ),
```

Replace `_reset`'s signature and docstring

```python
async def _reset(db, models, user_id: str, loans: tuple[tuple[str, str, str], ...], extra: tuple[str, ...]) -> set[str]:
    """Seeds the run and answers the seeded expenses' ids."""
```

with

```python
async def _reset(db, models, user_id: str, case: Case) -> set[str]:
    """Seeds the run for `case` and answers the seeded expenses' ids."""
```

In `_reset`'s body:
- After `seeded = today - timedelta(days=3)`, add `    renamed = dict(case.account_names)`, and in the `ExpenseAccount(` call replace `            name=name,` with `            name=renamed.get(name, name),`.
- Replace `    for code in extra:` with `    for code in case.extra:`, and `    for person, direction, amount in loans:` with `    for person, direction, amount in case.loans:`.
- Before `    # One VND expense, so the user's recent currencies are VND alone`, add:

```python
    # Every default category, as the first read seeds them, then the case's renames and custom ones: the categories
    # the model reads are the same every run (plan ruling 11).
    defaults = sys.modules["superin_apps.expenses.service.categories"].DEFAULTS
    named = dict(case.categories)
    for position, key in enumerate(defaults):
        await models.ExpenseCategory(user_id=user_id, key=key, name=named.pop(key, None), position=position).insert()
    for position, (key, name) in enumerate(named.items(), start=len(defaults)):
        await models.ExpenseCategory(user_id=user_id, key=key, name=name, position=position).insert()
```

- Replace the funds loop and the `return` at the end of `_reset` with:

```python
    seeded_funds = list(_FUNDS) + [(name, None, target, held, "VND") for name, target, held in case.funds]
    for name, emoji, target, held, currency in seeded_funds:
        await models.ExpenseGoal(
            user_id=user_id,
            name=name,
            emoji=emoji,
            currency=currency,
            target=Decimal(target),
            contributions=[models.Contribution(amount=Decimal(held), date=today - timedelta(days=5), note=None)],
        ).insert()
    # Habits is installed only for a case that seeds one (plan ruling 11).
    await UserApp.find(UserApp.user_id == user_id, UserApp.app_id == "habits").delete()
    if case.habits:
        await UserApp(user_id=user_id, app_id="habits").insert()
    habit_models = sys.modules["superin_apps.habits.service.models"]
    for name in case.habits:
        await habit_models.Habit(user_id=user_id, name=name).insert()
    return {str(e.id) for e in seeded_expenses}
```

In `_state`, replace the final `return State(...)` with:

```python
    added_in = [e["category"] for e in expenses if str(e["_id"]) not in seeded]
    habits = []
    for r in await db["habits.habits"].find({"user_id": user_id}).sort("created_at", 1).to_list(None):
        checked = await db["habits.checkins"].count_documents({"user_id": user_id, "habit_id": str(r["_id"])})
        habits.append((r["name"], checked))
    return State(
        balances={r["name"]: r["balance"].to_decimal() for r in rows},
        added=added,
        accounts=len(rows),
        loans=loans,
        funds=funds,
        added_from=added_from,
        incomes=incomes,
        added_in=added_in,
        habits=habits,
    )
```

In `main`, replace `                    seeded = await _reset(db, models, user_id, case.loans, case.extra)` with `                    seeded = await _reset(db, models, user_id, case)`.

- [ ] **Step 2: Check it loads, without running it**

Run: `~/.local/bin/uv.exe run ruff check tools/evals`, then `~/.local/bin/uv.exe run ruff format --check tools/evals`. Expected: clean.
Run: `~/.local/bin/uv.exe run python -c "import tools.evals.tool_routing as m; names = [c.name for c in m.CASES]; print(len(names), len(set(names)), names[-7:])"`
Expected: `33 33 ['vi-category/custom-synonym', 'vi-category/renamed-default', 'vi-balance/abbreviation', 'vi-fund/loose-name', 'vi-repay/first-name', 'vi-habit/twin', 'vi-fund/missing']`.
Never run the eval itself: the controller runs it once, in Task 9.

- [ ] **Step 3: Amend the wave-2 spec**

In `docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md`, make these replacements, each exact:

1. `- Habits: a check-in with no matching habit **creates the habit and checks it in**.` → ``- Habits: a check-in takes the habit's id; something new is created with `habits.create` first, which returns the id. *(Amended 2026-10-23, tool contract v2 §3.1: a check-in by name used to create the habit.)*``
2. `- Journal: the entry text is the user's **verbatim** words.` → `- Journal: the entry text is the user's own words, as the description instructs; no server check compares it with the message. *(Amended 2026-10-23, tool contract v2 §3.4.)*`
3. The §1.4 bullet

```
- Tools that edit or delete take an id from the app's list tool. A missing id returns
  `{"error": "not_found"}`, as `reminders.delete` does. It does not raise: a raise
  becomes `tool_failed`, which the model cannot act on.
```

   →

```
- Tools that act on an existing thing take an id, never a name (tool contract v2, 2026-10-23). A bad id, whether
  malformed, missing or another user's, returns `not_found(entity, candidates)` from `server.sdk`: every row for a
  small entity, the newest for a large one, with `total`. A create whose twin would be harmful returns
  `exists(entity, row)`. Neither raises: a raise becomes `tool_failed`, which the model cannot act on. Dispatch
  reports any returned `error` as a failed call, with no Activity row, and both chat traces fold a miss the same tool
  corrects into the row that worked (tool contract v2 §1.2, §1.3).
```

4. The §3.3 table row that starts `` | `habits.check_in(habit_id?, name?, day?)` | `` → `` | `habits.check_in(habit_id, day?)` | Checks in the habit with that id (from `habits.list`). It never creates: the description sends something new to `habits.create`, which returns the id. A miss returns `not_found("habit", every habit)`. *(Amended 2026-10-23, tool contract v2 §3.1: `name`, its creating fallback and the answer's `created` are gone.)* | `checked_in` | ``
5. The §3.7 bullet

```
- `check_in` by name creates exactly one habit, and a second `check_in` with the same
  name in a different case reuses it.
```

   → `` - `check_in` requires an id and never creates; `habits.create` finds "doc sach" as "Đọc sách" (tool contract v2 §3.1, §3.3). ``
6. ``  The match is done in Python on `name.casefold().strip()` against the user's list,`` → ``  The match is done in Python on the SDK's `fold(name)` (case, Vietnamese marks and spacing; amended 2026-10-23) against the user's list,``
7. In §5.1, `- The tool description says: *text is the user's own words verbatim — drop only a leading` → `- The tool description says: *text is the user's own words, as typed — drop only a leading`, and after that bullet's last line (`  correct or translate*.`) add the line `  No server check compares the text with the message (amended 2026-10-23, tool contract v2 §3.4).`
8. `Because the text is verbatim, the slide-8 card will read` → `Because the text is the user's own words, the slide-8 card will read`
9. In §5.6, `- The verbatim round-trip: the text is stored byte-for-byte, including emoji and` → `- The round-trip: the text is stored byte-for-byte, including emoji and`
10. In §7, `  Siri resolve an entity to an id. The server adds a casefold-exact guard, the rule` → ``  Siri resolve an entity to an id. On `habits.create` only, the server's guard compares folded names (amended 2026-10-23), the rule``

- [ ] **Step 4: Amend the funds spec §5.1**

In `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`, make these replacements, each exact:

1. `` - **`expenses.goal_create(name, target, currency?, due?, account?)`** `` → `` - **`expenses.goal_create(name, target, currency?, due?, account_id?)`** ``
2. `` - A name that already exists returns `goal_exists` with that fund, before any currency check; the model offers `goal_update` instead. `` → `` - A name that already exists, compared through the SDK `fold`, returns `exists("fund", <the compact goal>)` before any currency check; the model offers `goal_update` instead. *(Amended 2026-10-23, tool contract v2 §3.3: it was `goal_exists`.)* ``
3. The two lines `` - `account` is matched like `balance_set`'s, among asset accounts only. `` and `` - **(plan 1)** No match returns `unknown_account` and several return `ambiguous_account`. With an account and no `currency`, the fund takes the account's currency. `` → the one line `` - `account_id` is an asset account's id from `expenses.accounts`. A miss returns `not_found("account", every asset account)`, whose hint says only an asset account can back a fund. With an account and no `currency`, the fund takes the account's currency. *(Amended 2026-10-23, tool contract v2 §2.2: it was a name matched like `balance_set`'s.)* ``
4. `` - **`expenses.goal_add(goal, amount, date?, note?)`** `` → `` - **`expenses.goal_add(goal_id, amount, date?, note?)`** ``
5. The bullet that starts `` - `goal` is matched like an account name, or given as an id. `` → `` - `goal_id` is the fund's id from `expenses.goals`; the model matches the user's words to a fund name itself. *(Amended 2026-10-23, tool contract v2 §2.3: it was the fund's name or id, matched after `plain()`.)* ``
6. The two error lines `` - `unknown_goal` with the user's goals; `` and `` - `ambiguous_goal` with candidates; `` → the one line `` - `not_found("fund", every fund)`, in any currency; ``
7. The bullet that starts `` - **`expenses.goal_update(goal, target?, due?, clear_due)`** `` → `` - **`expenses.goal_update(goal_id, target?, due?, clear_due)`** changes a fund's target or due date; it has no rename or delete. `goal_id` is as `goal_add`'s. Errors: `not_found`, `nothing_to_update`, `due_conflict` (`due` with `clear_due`), `goal_account` (the link is gone or changed). ``
8. `` - **Plan 2:** `expenses.log` gains `fund?`, matched like `goal`. `` → `` - **Plan 2:** `expenses.log` gains `fund_id?`, the fund's id as `goal_add` takes it (amended 2026-10-23). ``
9. `` - An unknown fund returns `unknown_fund` and the expense is not logged. The model asks first. `` → `` - A fund id that is no fund returns `not_found("fund", every fund)` and the expense is not logged. The model picks one or asks. ``
10. The bullet that starts `` - **(plan 2)** `fund` is matched as `goal_add` matches a goal `` → `` - **(plan 2; amended 2026-10-23)** No currency pre-filter: a fund in another currency resolves, then the REST create's check answers `bad_fund` and nothing is logged. `_NOT_A_FUND` says money spent from a fund is an expense with `fund_id`, and `goal_add`'s description says spending is not taking money out. `expenses.update` has no `fund`. ``

- [ ] **Step 5: Mark plan 1's rulings in the contract-v2 spec**

In `docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md`, insert before `## 5. Preloaded lists (plan 2)`:

```markdown
### 4.1 Rulings made while planning plan 1 (plan)

Plan `docs/superpowers/plans/2026-10-23-tool-contract-v2-ids-plan1.md` settled these where this spec left room.
```

followed by the plan's Global Constraints list "Rulings settled while writing this plan", items 1–11, copied verbatim, each item's text prefixed with `**(plan)** `. Also, in §1.1 and §3.2, after each "20 newest rows", add " (plan: expenses 15, tasks 10, reminders 10, notes 5)".

Spec §4's "update the existing cases that pass names" needs no code edit: those cases assert on database effects, so they still pass through a list call or the candidates. Task 9 only reruns them. Leave every other line of the spec unchanged.

- [ ] **Step 6: Commit**

```bash
git add tools/evals/tool_routing.py docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md docs/superpowers/specs/2026-10-22-expenses-funds-design.md docs/superpowers/specs/2026-10-23-tool-contract-v2-ids-design.md
git diff --cached --stat
git commit -m "test(evals): seven id-contract routing cases; specs amended for contract v2

The eval seeds categories, renames, extra funds and habits per case, and
installs Habits only for the habit case. Wave-2 §1.4/§3/§5/§7 and funds §5.1
now describe ids, not_found and exists; plan 1's rulings are marked (plan).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9 (controller): Gate, on device and on the web, the evals, then merge — server deployed before master is pushed

This task is the controller's, not an implementer's. Each fix it forces goes in the owning task's files, with its own test, as its own commit on the branch.

**Files:**
- Screenshots: `.superpowers/screens/contract-v2/` (`android-*`, `web-*`); not committed.

- [ ] **Step 1: The full local gate.** Close the emulator first (a full run with it open runs out of RAM). Run `bash tools/local/gate.sh all`.
  - The gate needs JAVA_HOME on JDK 21 and its own Mongo (memory `superin-local-gate-env.md`); if a peer session holds it, wait.
  - Expected: backend, android and web green, with `check_isolation`, `check_parity`, `check_composable_strings`, ktlint and `npm run build`. No golden changes: this plan touches no `:platform-sdk` component.

- [ ] **Step 2: On device (EN, then VI).**
  - **Setup** (memories `superin-local-gate-env.md`, `superin-on-device-app-testing.md`):
    - start the headless swiftshader emulator;
    - run the backend on :8000 against the private Mongo :27024 (`SUPERIN_MONGO_DB=superin_device`): `~/.local/bin/uv.exe run uvicorn server.main:create_app --factory --port 8000`;
    - `adb reverse tcp:8000 tcp:8000`;
    - build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` and `adb install -r` it;
    - give the user premium in `entitlements`, and install Expenses and Habits from the Store;
    - check the host clock's skew (`host-clock-skew-emulator.md`);
    - type Vietnamese through the clipboard and paste.
  - **Walkthrough:**
    1. Add an asset account "Vietcombank" (₫10,000,000) on Assets. In chat, paste `VCB con 12tr`. The trace shows "Checked your accounts" then the balance step; the balance card reads ₫12,000,000. Screenshot the open trace.
    2. Log one USD expense from the Spending screen, so two currencies are in use. In chat, type `lunch 14`. While the reply streams, the step spins; when the turn ends it reads "Couldn't finish · Expenses" in red, and the reply asks which currency. Activity shows no "Logged an expense" for it (spec §1.2). Screenshot the trace and Activity.
    3. A corrected miss: create funds "Tết" and "Tết 2027", ask `liet ke cac quy`, then delete "Tết" on the Funds screen and paste `bo them 1tr vao quy Tet`. If the model first calls `goal_add` with the stale id and then corrects it from the candidates, the trace shows one "goal_add" row that ends green, with no red row above it. The model may instead ask; then say so in the report — the unit tests on both clients carry the corrected path.
    4. Habits: create "Đọc sách" on the Habits screen, then paste `hom nay doc sach roi`. One habit, checked in today; no second habit.
    5. Leave the conversation, reopen it from history: every turn's trace shows the same rows it streamed.
  - **Vietnamese pass.** Set the emulator to Tiếng Việt and repeat 1 and 2: "Đã xem tài khoản" in the trace; the red row in Vietnamese.
  - Save every screenshot to `.superpowers/screens/contract-v2/` (`android-en-*.png`, `android-vi-*.png`) and list the paths for the owner.

- [ ] **Step 3: On the web, 390×844.** Start the `web-local` launch configuration (`.claude/launch.json`: `npm --prefix web run dev` with `NEXT_PUBLIC_API_BASE_URL=http://localhost:8000`) in a 390×844 viewport. Repeat walkthrough steps 1, 2 and 5. Check the motion: the step icon cross-fades from spinner to tick or cross in place, and no row appears and then vanishes. Save `web-*.png` beside the others.

- [ ] **Step 4: The evals, frugally (owner rule).** Exactly this, once:
  - `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 1 --mongo mongodb://localhost:27024 --only vi-balance/con vi-balance/so-du en-balance/i-have vi-balance/unknown-account vi-expense/control vi-repay/ambiguous vi-repay/one-loan vi-fund/de-danh vi-fund/rut vi-fund/dat-han vi-fund/tao-trung vi-fund/chi-tu-quy vi-income/tra-no vi-category/custom-synonym vi-category/renamed-default vi-balance/abbreviation vi-fund/loose-name vi-repay/first-name vi-habit/twin vi-fund/missing`
  - These are the 13 existing cases whose tools changed from names to ids, plus the seven new ones. The eval drops only its own database, `superin_routeval`.
  - Expected: 20/20.
  - A failure: read its full reply. Fix a description (the tool's own constant), never the eval; rerun only the failing case with `--runs 1 --only <case>`. Never `--runs 5`, and nothing outside these cases.

- [ ] **Step 5: What must not have changed.**
  - `git diff master -- apps/expenses/service/triggers.py | grep -n LIVE_PUSH_TYPES` prints nothing.
  - `git diff master -- apps/expenses/service | grep -n CUSTOM_CATEGORIES` prints nothing.
  - `git diff master --stat -- web/src/generated apps/expenses/ui/src/main/kotlin/generated` lists only codegen output (Task 3); nothing under `generated/` was edited by hand.
  - `git diff master --stat | grep -n app-marketing-context` prints nothing.
  - `git log master..feat/contract-v2-ids --format=%B | grep -c "Co-Authored-By: Claude "` equals the branch's commit count.
  - `git grep -n "user_message" -- server apps` prints nothing; `git grep -n "find_goals\|find_loans\|find_accounts\|_verbatim\|_typed\|habit_id_or_name_required\|goal_exists\|unknown_goal\|ambiguous_goal\|unknown_loan\|ambiguous_loan\|unknown_account\|ambiguous_account\|unknown_fund\|ambiguous_fund" -- server apps` prints nothing.

- [ ] **Step 6: Final review.** Dispatch one reviewer over `git diff master...feat/contract-v2-ids` with the spec and this plan; fix what it finds (each fix its own commit, the gate's affected half rerun).

- [ ] **Step 7: Merge, deploy the server, then push** (memory `finish-branch-default-merge-push.md`: a reviewed, gate-green branch is merged and pushed, announced rather than asked).
  1. In the main checkout `C:/dev/superin`: `git -C /c/dev/superin branch --show-current` prints `master`, and `git -C /c/dev/superin status --short` shows nothing staged.
  2. `git -C /c/dev/superin merge --no-ff feat/contract-v2-ids -m "Merge feat/contract-v2-ids: tool contract v2 wave 1, plan 1 (ids, not names)" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"`
  3. **Deploy the server before pushing** (spec §4 "Release"): from `C:/dev/superin`, `bash tools/local/deploy-server.sh` (it ships HEAD and runs `gate.sh backend` first). The relay drops SSH on route churn; the script retries. If the VPS has lost outbound network, run `changeip` on it and rerun (`superin-vps-changeip-network.md`).
  4. Check prod: `curl -s https://superin-api.rinkuzu.app/health` answers healthy.
  5. Only then: `git -C /c/dev/superin push origin master`. Vercel builds the web from master; once it is green, open https://superin-web.vercel.app and send one chat turn.
  6. No tag, no Play upload: the Android trace change rides the next store build (spec §1.3, §4). Report the merge SHA, the deploy and the screenshot paths.

---

## Self-review

**Spec coverage.**
- §0 the rule → Global Constraints; every task.
- §1.1 `resolve.py` (`fold`, `not_found`, `exists`, `HINTS`, `NEWEST_CANDIDATES`, malformed ids) → Task 1 Step 3; `test_sdk_resolve.py`'s five tests; malformed ids in every miss test (`"garbage"`, `"not-an-object-id"`, a name).
- §1.2 dispatch failure flag, no card beside an error → Task 1 Step 4; `test_a_returned_error_is_a_failure_the_model_still_reads_whole`, `test_a_failed_result_carries_no_card_and_says_so_in_the_log`; loop records no action → `test_a_returned_error_is_a_failed_step_and_not_activity`.
- §1.3 trace rule, both clients, history rebuild, parity title → Task 7; "a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends" on both; on device and web → Task 9 Steps 2–3.
- §1.4 `user_message` removed → Task 1 Step 5; `test_a_tool_context_carries_no_chat_message`.
- §2.1 categories by key → Task 2.
- §2.2 accounts by id, `expenses.accounts`, the asset-only hint → Task 3.
- §2.3 funds by id, no currency pre-filter, `bad_fund`, `exists` → Task 4: `test_a_fund_miss_lists_every_fund_in_any_currency_and_writes_nothing`, `test_a_fund_in_another_currency_answers_bad_fund_and_logs_nothing`, `test_goal_create_answers_exists_for_an_accent_twin_and_creates_nothing`, `test_two_funds_with_one_name_are_told_apart_by_their_ids`.
- §2.4 loans by id, people exact, no person filter → Task 4: `test_repay_takes_a_loan_id_and_a_miss_lists_the_open_loans`, `test_people_are_listed_once_per_exact_spelling_newest_first`, `test_loans_lists_open_ones_unless_settled_are_asked_for`.
- §2.5 what stays (`ask_currency`, `confirm_suggestions`, `repay_over`, `goal_overdrawn`, caps) → untouched; their existing tests keep passing in every task's run.
- §3.1 Habits → Task 5: `test_check_in_requires_an_id_and_never_creates`, `test_a_habit_miss_lists_every_habit`.
- §3.2 large-entity misses → Task 5 (shopping, journal) and Task 6 (expenses, todo, notes, reminders); the shopping partial and full miss → `test_a_check_with_one_stale_id_still_ticks_the_others_and_lists_candidates`, `test_a_check_whose_every_id_misses_writes_nothing_and_lists_the_newest_to_buy`.
- §3.3 create guards fold → Habits `test_create_finds_doc_sach_as_doc_sach`, Shopping `test_an_accent_twin_is_already_listed`, Expenses (Task 4); `named()` gone from every other path → Task 5 Step 3.
- §3.4 evidence checks removed → Task 1 (moved there by ruling 6): `test_write_keeps_the_models_text_with_no_verbatim_check`, `test_add_keeps_a_quantity_that_is_not_in_the_message`.
- §4 labels → Task 3; evals → Task 8 (code) and Task 9 Step 4 (the one run); specs amended → Task 8 Steps 3–5; release (server first, no Play build) → Task 9 Step 7.
- §5 and §6 → not in this plan (plans 2 and 3).
- §7 tests that matter → every title above; "every tool has a label, and descriptions stay ASCII" → Task 3's conformance run and each task's `isascii()` asserts.

**Placeholder scan.** No TBD or "similar to Task N"; every code step carries its code. The controller's walkthrough step 3 names its fallback when the model does not miss, rather than leaving it open.

**Type consistency.**
- `not_found(entity, candidates, *, total=None, hint=None)` and `exists(entity, row, *, hint=None)` are called with those keywords in Tasks 2–6.
- Entity strings come only from `HINTS`' eleven.
- The ids are `account_id`, `fund_id`, `goal_id`, `loan_id`, `habit_id` everywhere, and the descriptions name the same fields.
- `ToolStep(tool, ok, missed)` and `startStep`/`resolveStep`/`failUnresolvedSteps`/`stepsOf` carry the same names on both clients.
- `MISS_ROWS` is module-local to Expenses, Todo and Reminders; Notes reuses `SEARCH_LIMIT`; Shopping and Journal use `NEWEST_CANDIDATES`.
