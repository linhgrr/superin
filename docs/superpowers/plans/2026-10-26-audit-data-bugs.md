# Audit data bugs A1–A4 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Four prod bugs that lose or misreport the user's data are fixed. A1: a journal edit can no longer cut a long entry to its 200-character excerpt. A2: re-adding a listed shopping item no longer drops the new quantity silently. A3: an income can be listed, corrected and deleted from chat, so a correction no longer doubles it. A4: "tra bang MoMo" no longer passes in silence.

**Architecture:**
- **SDK:** `HINTS["income"]`, so `not_found("income", …)` stops raising.
- **Journal:** `journal.get`, plus `append` on `journal.update`. An excerpt guard answers `excerpt_sent`, and list and candidate rows carry `truncated`. A measuring test pins `LIST_CAP` and a journal-only `MISS_ROWS`.
- **Shopping:** `add_items` fills a blank quantity, or reports `requested` and writes nothing. `edit_item` in `items.py` is the one write that REST PATCH and the new `shopping.update` share.
- **Expenses:** three new tools, `expenses.incomes`, `expenses.income_update` and `expenses.income_delete`, with an any-month `_income_miss`. `_income_card` takes its event. Five descriptions change: `_INCOME`, `expenses.update`, `expenses.delete`, and `expenses.log` (A4).
- **Clients:** both get the five tool labels. Both draw the income card for `income_logged | income_updated` and take the header from the event.
- **Evals:** the routing eval seeds incomes, journal entries and shopping items, and gains six cases.

**Tech Stack:** FastAPI + Beanie (Mongo), pydantic 2, pydantic-ai, pytest. Kotlin / Compose Material 3, Robolectric, JUnit4. Next.js + React, vitest.

**Spec:** `docs/superpowers/specs/2026-10-26-audit-data-bugs-design.md` at 3e430dd5, which is binding. Source: `.superpowers/brainstorm/usecase-audit/SUMMARY.md` §A. House style: `docs/superpowers/plans/2026-10-23-tool-contract-v2-ids-plan1.md`.

## Global Constraints

- **House rules (every task, verbatim):**
  - Tools return dicts and never raise; a top-level `error` = failure.
  - Descriptions are ASCII, and Vietnamese examples are unaccented.
  - Every touched description states when to use it, the id source, the formats and the outcomes.
  - No regex or word list over user text.
  - Plugins import only `server.sdk`.
  - Line length follows the ruff config: 120, the same as ktlint's `max_line_length`.
  - Gradle runs only via `bash /c/dev/gradle-locked.sh <args>` with JAVA_HOME=JDK21 (see AGENTS.md). The script sets JAVA_HOME itself; prefix it with `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp"`, or Gradle fails with "Unable to establish loopback connection".
  - pytest needs a private Mongo (`SUPERIN_MONGODB_URI=mongodb://localhost:27039` on container `superin-a1a4-mongo` — the controller starts it).
  - One pytest session at a time.
  - Never kill processes you did not start.
  - Every commit ends with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
  - Generated web strings are regenerated, never hand-edited.
- **Spec §0, verbatim:**
  - "A miss answers `not_found(entity, candidates, total=)` from `server.sdk`."
  - "The model judges, and tools take ids, not names."
  - "Card params are data and codes, never prose."
- **Repo rules (AGENTS.md):**
  - Conventional commits.
  - Data access only through `ctx.repo(Model)`.
  - Errors in REST are `AppError`, never `HTTPException`.
  - User-visible text is a string resource (`values/` EN, `values-vi/` VI). No literal in `Text(`.
  - Kotlin work goes through the `kta-*` skills when the implementer has them: `kta-unit-test` for tests, `kta-code-review` over the Kotlin diff.
  - `tools/lint/check_parity.py` stays green.
  - Never commit `app-marketing-context.md`. Never use a bare `git stash`; use a WIP commit instead. Stage explicit paths only, and check `git diff --cached --stat` before each commit.
- **Every UI state change animates (owner rule).** This plan adds no state change to any screen. The income card is a static chat card: its header string is picked once, when the card first composes, from its `event`. Nothing on it toggles, so no new motion is needed. The card's entrance is the chat list's existing motion, on both clients. No Compose `@Preview` in `:platform-sdk` changes, so the screenshot goldens are untouched.
- **Copy, exactly (spec §3.6, §5):**

  | Key | EN | VI |
  |---|---|---|
  | `journal_tool_get` | Read a journal entry | Đã đọc trang nhật ký |
  | `shopping_tool_update` | Updated an item on your list | Đã sửa món trong danh sách |
  | `expenses_tool_incomes` | Checked your incomes | Đã xem các khoản thu |
  | `expenses_tool_income_update` | Updated an income | Đã sửa khoản thu |
  | `expenses_tool_income_delete` | Deleted an income | Đã xoá khoản thu |
  | `expenses_card_income_updated` | Income updated | Đã sửa khoản thu |

- **Commands (this Windows machine):**
  - pytest: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest <path> -q -p no:cacheprovider`
  - Lints: `~/.local/bin/uv.exe run ruff check <paths>`, `~/.local/bin/uv.exe run ruff format --check <paths>`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`, `~/.local/bin/uv.exe run python tools/lint/check_parity.py`, `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py`
  - Gradle: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. A `--tests` filter applies to every test task in the invocation, so run one module per invocation.
  - Web: `cd web && npx vitest run <file>`, `cd web && npm run typecheck`, `cd web && npm run lint`.
  - The session guard refuses scripts invoked through a `$VAR` path. Run plain single commands.
- **Evals cost the owner money.** Task 6 writes eval code and runs only the free seed smoke. The live eval is the controller's, once, with `--runs 1 --only` (see "Controller notes").
- **Rulings made while writing this plan** (spec ambiguities, settled):
  1. **Task split.**
     - `HINTS["income"]` goes in Task 1 because it is the first task and Task 3 consumes it.
     - **Execution order is 4 → 5 → 1 → 2 → 3 → 6** (owner-proxy plan review). Both label-conformance tests (`:app`'s `AppEntryConformanceTest`, web's `registry.test.ts`) check one way only: every `@tool` the backend registers has a label. A label for a tool not yet registered is never checked. So when the labels land first, no commit on the branch is red. Tasks 4 and 5 depend on Tasks 1–3 only through tool-name strings.
  2. **Journal's miss lists 19 rows, not 20 (spec §1.4).** Measured offline with every field at its cap and `truncated` on each row:
     - a list row is 393 characters;
     - 20 list rows are 7,900 characters, under 8,000, so `LIST_CAP` stays 20;
     - a 20-row miss is 8,120 characters, over the cap;
     - a 19-row miss is 7,725 characters.

     So journal gets its own `MISS_ROWS = 19`. `NEWEST_CANDIDATES` is untouched. The measuring test proves both numbers against dispatch's real serialization.
  3. **`INCOME_LIST_CAP = 30` (spec §3.2).** An income row at every cap is 242 characters, and a 30-row page with its envelope is 7,367. A 20-row income miss is about 5,074, so `_income_miss` keeps `NEWEST_CANDIDATES`.
  4. **What `add_items` returns (spec §2.2).** It returns `list[Done]`, where `Done(NamedTuple): outcome: str, item: ShoppingItem, requested: str | None = None`. REST reads `d.outcome` / `d.item` and keeps its id-only result.
  5. **An income candidate is `to_income_out`'s row with `title` moved under `name`.** The order is `{"id", "name", "amount", "currency", "received_on"}`. Spec §3.3 says "as to_income_out rows", and the `not_found` contract needs `name`. Expenses' own expense miss does the same.
  6. **`expenses.income_delete` returns `{"deleted": id, "amount", "currency", "title", "received_on"}`.** That is the income as it was. Its id is carried once, as `deleted`, matching `expenses.delete` (spec §3.4).
  7. **`expenses.incomes` returns `{"month", "incomes", "more"}`.** `more` is a bool.
  8. **The shared shopping write is `edit_item`, not `update_item`.** `api.py`'s PATCH handler is already named `update_item`. Renaming the handler would change the OpenAPI operation id, and with it the generated clients.
  9. **A rename's twin check skips the item itself and bought items.** "MILK" for "Milk" is allowed, and so is a name a bought item holds. It uses `exists("item", _row(twin))` with the SDK's default hint, exactly as spec §2.3 writes it.
  10. **Android `IncomeCard` gains `event: IncomeEvent` (`Logged`, `Updated`) before `cardId`,** mirroring `GoalCard`. `INCOME_EVENT` becomes the set `INCOME_EVENTS`. Web mirrors it: `INCOME_EVENTS`, and `IncomeCard.event: "income_logged" | "income_updated"`.
  11. **Evals:**
      - `vi-income/correct` also checks that the title is kept (`income_titles == ["Lương"]`; "Send only what changes"). That is `State.income_titles`' use.
      - The seeded item is "Sữa", the accented twin of the message's "sua", so the add guard is exercised too.
      - The append check ignores case and a final period.
      - No diacritic case is added: each live case costs a paid run (spec §6.2 leaves it to the plan).

---

## File structure

```
server/sdk/resolve.py                               HINTS["income"]
server/tests/test_sdk_resolve.py                    the twelfth entity
apps/journal/service/tools.py                       journal.get; update(append), excerpt guard, check order;
                                                    truncated on list + candidate rows; MISS_ROWS; descriptions
apps/journal/tests/test_journal_tools.py            their tests + the measuring test
apps/shopping/service/items.py                      Done; add_items None-fill + requested; edit_item (shared write)
apps/shopping/service/api.py                        PATCH through edit_item; POST reads Done
apps/shopping/service/tools.py                      requested rows; shopping.update; descriptions
apps/shopping/tests/test_shopping_tools.py, test_shopping_api.py
apps/expenses/service/tools.py                      expenses.incomes/income_update/income_delete, _income_miss,
                                                    _income_card(event), INCOME_LIST_CAP; four descriptions
apps/expenses/tests/test_expenses_tools.py
apps/{journal,shopping,expenses}/ui/src/main/kotlin/*AppEntry.kt         labels (+ income target event set)
apps/{journal,shopping,expenses}/ui/src/main/res/values{,-vi}/strings.xml
apps/expenses/ui/src/main/kotlin/IncomeLogic.kt, ExpensesChatCard.kt     INCOME_EVENTS, IncomeEvent, the header
apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt, ExpensesAppEntryTest.kt
tools/lint/parity_exceptions.txt                    one Compose-only test title
web/src/generated/strings/{en,vi}.json              regenerated (codegen)
web/src/apps/expenses/expensesLogic.ts, IncomeChatCard.tsx, expensesLogic.test.ts
web/src/apps/journal/journalLogic.ts, web/src/apps/shopping/shoppingLogic.ts
tools/evals/tool_routing.py                         three seeds, State fields, six cases
```

## Task order and shared files

Run the tasks strictly in the order **4, 5, 1, 2, 3, 6**, one implementer at a time (memory `sdd-no-parallel-implementers.md`). The numbers stay as written; only the order changes.

| File | Tasks |
|---|---|
| `server/sdk/resolve.py` | 1 (Task 3 consumes `HINTS["income"]`) |
| `apps/expenses/service/tools.py` | 3 (the tool names Tasks 4, 5 and 6 label and route) |
| `apps/*/ui/src/main/res/values*/strings.xml` | 4 (Task 5 regenerates the web copy from them) |
| `tools/lint/parity_exceptions.txt` | 4 |

---

### Task 1: SDK `HINTS["income"]` and Journal — `journal.get`, `append`, the excerpt guard, `truncated`, the measuring test

**Files:**
- Modify: `server/sdk/resolve.py:16-34`
- Modify: `apps/journal/service/tools.py` (whole file below)
- Test: `server/tests/test_sdk_resolve.py`, `apps/journal/tests/test_journal_tools.py`

**Interfaces:**
- Consumes: `server.sdk.not_found`, `HINTS`; `apps/journal/service/entries.update_entry(ctx, entry_id, fields) -> Entry | None`.
- Produces:
  - `HINTS["income"] == "No income has that id. Pick the right one from candidates and call again with its id; if none is what the user meant, ask them."`; `not_found("income", rows, total=n)` works (Task 3).
  - Tool `journal.get(entry_id: str) -> dict` (read_only), tool name `"journal.get"` (Tasks 4, 5 label it).
  - `journal.update(entry_id, text=None, append=None, mood=None, day=None)`; errors `future_date`, `text_and_append`, not_found, `excerpt_sent` (+ `hint`), `too_long`.
  - `journal.list` rows and miss candidates carry `truncated: bool`.
  - Module constants `EXCERPT_CHARS = 200`, `LIST_CAP = 20`, `MISS_ROWS = 19`, `_EXCERPT_SENT`.

- [ ] **Step 1: Write the failing tests**

In `server/tests/test_sdk_resolve.py`:
- Replace line 7 with:

```python
ENTITIES = {
    "category", "account", "fund", "loan", "habit", "expense", "income", "item", "task", "entry", "note", "reminder"
}
```

- In `test_every_entity_has_one_fixed_ascii_hint_and_a_call_may_override_it`, replace the last two lines with:

```python
    assert HINTS["income"].startswith("No income has that id.")
    with pytest.raises(ValueError, match="invoice"):
        not_found("invoice", [])
```

In `apps/journal/tests/test_journal_tools.py`:
- Replace the imports block (lines 1-7) with:

```python
import sys
from datetime import UTC, date, datetime
from typing import get_args

import pytest

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import HINTS, AppContext, not_found
```

- After the `tools()` helper add:

```python
def models():
    return sys.modules["superin_apps.journal.service.models"]
```

- In `test_long_text_is_excerpted_in_the_list_and_on_the_card`, replace `assert row["text"] == excerpt` with:

```python
    assert row["text"] == excerpt and row["truncated"] is True
```

  and after `short = await t.journal_write(c, "y" * 200, "low", date(2026, 10, 4))` add:

```python
    assert (await t.journal_list(c, month="2026-10"))[1]["truncated"] is False
```

- In `test_an_entry_miss_lists_the_newest_entries_with_a_total`, replace the two lines

```python
        # journal.list's order across every month; the text is the candidate's name.
        assert [r["name"] for r in out["candidates"]] == [f"day {i}" for i in range(22, 2, -1)]
```

  with

```python
        # journal.list's order across every month; the text is the candidate's name. MISS_ROWS (19), not 20: 20 rows
        # at every field's cap would pass the result cap (audit A1 §1.4).
        assert [r["name"] for r in out["candidates"]] == [f"day {i}" for i in range(22, 3, -1)]
```

  and replace `assert set(gone["candidates"][0]) == {"id", "name", "mood", "day", "created_at", "updated_at"}` with

```python
    first = gone["candidates"][0]
    assert list(first) == ["id", "name", "mood", "day", "created_at", "updated_at", "truncated"]
    assert first["truncated"] is False
```

- Replace `test_four_tools_registered` with:

```python
async def test_five_tools_registered(journal_client):
    names = {t["name"] for t in (await journal_client.get("/v1/debug/tools")).json()}
    assert {"journal.write", "journal.list", "journal.get", "journal.update", "journal.delete"} <= names
```

- Append at the end of the file:

```python
EXCERPT_SENT = (
    "That is the list's excerpt, not the whole entry. Read it with journal.get and send the whole new text, or use"
    " append."
)
LONG = " ".join(["Sang nay troi dep, toi di bo quanh ho."] * 30)  # 1,169 characters


async def test_get_reads_the_whole_entry_and_a_miss_lists_candidates(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    whole = "Hôm nay " + "y" * 4990
    saved = await t.journal_write(c, whole, "good", date(2026, 10, 5))
    out = await t.journal_get(c, saved["id"].upper())
    assert out == {k: v for k, v in saved.items() if k != "display"}
    assert out["text"] == whole and "truncated" not in out
    miss = await t.journal_get(c, "0" * 24)
    assert (miss["error"], miss["entity"], miss["hint"]) == ("not_found", "entry", HINTS["entry"])
    assert [(r["id"], len(r["name"]), r["truncated"]) for r in miss["candidates"]] == [(saved["id"], 200, True)]
    assert await t.journal_get(ctx("someone-else"), saved["id"]) == not_found("entry", [])
    assert t.journal_get.__tool__.read_only is True


async def test_sending_the_lists_excerpt_back_writes_nothing(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, LONG, "good", date(2026, 10, 5))
    row = (await t.journal_list(c, month="2026-10"))[0]
    assert row["truncated"] is True
    assert await t.journal_update(c, saved["id"], text=row["text"]) == {"error": "excerpt_sent", "hint": EXCERPT_SENT}
    assert (await t.journal_get(c, saved["id"]))["text"] == LONG
    # The guard is exact: an edited excerpt still gets through (the exact replace that fixes it is wave 2).
    edited = row["text"].replace("dep", "xau", 1)
    assert (await t.journal_update(c, saved["id"], text=edited))["text"] == edited
    # A short entry's row is the whole text: sending it back is an ordinary edit.
    short = await t.journal_write(c, "y" * 200, "low", date(2026, 10, 4))
    assert (await t.journal_update(c, short["id"], text="y" * 200))["text"] == "y" * 200


async def test_append_adds_the_users_words_on_a_new_line_and_checks_the_whole(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, LONG, "good", date(2026, 10, 5))
    out = await t.journal_update(c, saved["id"], append="toi di ngu som")
    card = out.pop("display")
    assert out["text"] == LONG + "\ntoi di ngu som" and card["params"]["event"] == "updated"
    full = await t.journal_write(c, "z" * 4990, "okay", date(2026, 10, 4))
    # Exactly the cap fits; one character more is too_long, and nothing is written.
    assert len((await t.journal_update(c, full["id"], append="a" * 9))["text"]) == 5000
    assert await t.journal_update(c, full["id"], append="b") == {"error": "too_long"}
    assert len((await t.journal_get(c, full["id"]))["text"]) == 5000
    # An empty stored text (no client writes one, but the row allows it) takes append alone.
    m = models()
    blank = await m.Entry(user_id=journal_user, text="", mood="okay", day=date(2026, 10, 3)).insert()
    assert (await t.journal_update(c, str(blank.id), append="first words"))["text"] == "first words"


async def test_update_checks_run_in_the_specs_order(journal_client, journal_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 5))
    c = ctx(journal_user)
    saved = await t.journal_write(c, LONG, "good", date(2026, 10, 5))
    excerpt = (await t.journal_list(c, month="2026-10"))[0]["text"]
    tomorrow = date(2026, 10, 6)
    # future_date, then text_and_append, then the miss, then excerpt_sent (audit A1 §1.2).
    assert await t.journal_update(c, "0" * 24, text="a", append="b", day=tomorrow) == {"error": "future_date"}
    assert await t.journal_update(c, "0" * 24, text="a", append="b") == {"error": "text_and_append"}
    assert await t.journal_update(c, saved["id"], text="a", append="b") == {"error": "text_and_append"}
    assert (await t.journal_update(c, "0" * 24, text=excerpt))["error"] == "not_found"
    assert (await t.journal_update(c, saved["id"], text=excerpt))["error"] == "excerpt_sent"


async def test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap(journal_client, journal_user):
    # Audit A1 §1.4, measured as Notes' test_a_full_page_of_search_results_fits_the_dispatchers_cap: every field at its
    # cap on every row, serialized by dispatch itself, so a new field or a raised cap re-runs the measure.
    t, m = tools(), models()
    text_cap = m.EntryText.__metadata__[0].max_length
    longest_mood = max(get_args(m.Mood), key=len)
    await m.Entry.insert_many(
        [
            m.Entry(user_id=journal_user, text="x" * text_cap, mood=longest_mood, day=date(2026, 9, d))
            for d in range(1, 26)
        ]
    )
    c = ctx(journal_user)
    listed = await dispatch(t.journal_list.__tool__, c, {"month": "2026-09", "limit": t.LIST_CAP})
    assert len(listed.payload) == t.LIST_CAP, "the page must be full, or this measures nothing"
    assert listed.ok and not listed.truncated and len(listed.serialized) <= DEFAULT_MAX_RESULT_CHARS
    miss = await dispatch(t.journal_update.__tool__, c, {"entry_id": "0" * 24, "mood": "bad"})
    assert miss.error_code == "not_found" and len(miss.payload["candidates"]) == t.MISS_ROWS
    assert miss.payload["total"] == 25 and not miss.truncated
    whole = await dispatch(t.journal_get.__tool__, c, {"entry_id": listed.payload[0]["id"]})
    assert len(whole.payload["text"]) == text_cap and not whole.truncated


async def test_the_descriptions_send_the_model_to_get_before_rewriting_a_truncated_entry(journal_client):
    t = tools()
    get = t.journal_get.__tool__.description
    assert get.startswith("Read one journal entry in full by its id (from journal.list)")
    assert "Call it before changing the text of an entry whose list row is truncated." in get
    listing = t.journal_list.__tool__.description
    assert "A row with truncated true is an excerpt; journal.get has the whole text." in listing
    update = t.journal_update.__tool__.description
    for phrase in (
        "text replaces the whole entry.",
        "When the entry's list row is truncated, read it with journal.get first and send the whole new text, never"
        " the excerpt.",
        "To add to an entry, use append (the user's added words; it goes at the end on a new line).",
        "Leave out what stays the same.",
        "excerpt_sent",
        "text_and_append",
        "too_long",
        "future_date",
        "not_found lists the newest entries as candidates",
        "Never rewrite, summarize, correct, translate or add to them.",
    ):
        assert phrase in update, phrase
    for fn in t.TOOLS:
        assert fn.__tool__.description.isascii()
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest server/tests/test_sdk_resolve.py apps/journal/tests/test_journal_tools.py -q -p no:cacheprovider`
Expected: FAIL.
- `test_every_entity_has_one_fixed_ascii_hint…`: `set(HINTS) == ENTITIES` fails, because `'income'` is missing.
- The new journal tests fail on `AttributeError: … has no attribute 'journal_get'` or `'MISS_ROWS'`, or on `KeyError: 'truncated'`.
- `test_an_entry_miss…` fails because it sees 20 names instead of 19.
- `test_five_tools_registered` fails.

- [ ] **Step 3: Add the hint**

In `server/sdk/resolve.py`, after the `"expense": …` line, add:

```python
    "income": f"No income has that id. {_ASK}",
```

- [ ] **Step 4: Rewrite `apps/journal/service/tools.py`**

Replace the whole file with:

```python
from datetime import UTC, date, datetime, timedelta
from zoneinfo import ZoneInfo

from pydantic import TypeAdapter, ValidationError

from server.sdk import AppContext, not_found, tool

from .entries import insert_entry, month_entries, month_of, update_entry
from .models import Entry, EntryText, Month, Mood, to_out

# A list row's and a card's share of a long entry. ChatCard params are capped at 200 characters
# (server/agent/models.py; a card over the cap is dropped whole), and a list row must stay whole
# inside the dispatcher's result cap -- Notes' EXCERPT_CHARS, for Notes' reason.
EXCERPT_CHARS = 200
# The card's title, what an older client's DefaultChatCard shows: the excerpt's first line.
TITLE_CHARS = 80
# Measured (test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap): one row at every field's cap, truncated
# included, serializes to about 395 characters, so 20 rows are about 7,900 of the dispatcher's 8,000
# (server/agent/dispatch.py). The spec's general cap of 50 would cut the JSON mid-string.
LIST_CAP = 20
# A miss's candidates (audit A1 §1.4): 19, not NEWEST_CANDIDATES' 20. The miss's envelope takes 20 such rows to about
# 8,120 characters, past the cap; 19 are about 7,725. Lowered here, never the platform's NEWEST_CANDIDATES.
MISS_ROWS = 19
# The entry cap, checked on the appended whole: `append` alone fitting says nothing about the sum (Notes' _BODY).
_ENTRY_TEXT = TypeAdapter(EntryText)
_EXCERPT_SENT = (
    "That is the list's excerpt, not the whole entry. Read it with journal.get and send the whole new text, or use"
    " append."
)

_TEXT = (
    " text is the user's own words, as typed: drop only a leading instruction such as"
    ' "journal:" or "write in my journal that". Never rewrite, summarize, correct, translate or add to them.'
)
_MOOD = " mood is how the user seems to feel in that text: great, good, okay, low or bad."
_DAY = " day is the user's local date the entry is about, YYYY-MM-DD; never a future date."
_DAY_DEFAULT = _DAY + " Leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."
_MISS = (
    " not_found lists the newest entries as candidates (name is the text excerpt): pick the one the user meant and"
    " call again with its id, or ask them."
)


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _cut(text: str, limit: int) -> str:
    return text if len(text) <= limit else text[: limit - 1] + "…"


def _row(entry: Entry) -> dict:
    return to_out(entry).model_dump(mode="json")


def _list_row(entry: Entry) -> dict:
    """journal.list's row: the text cut to its excerpt, and truncated when the cut shortened it (audit A1 §1.4)."""
    return _row(entry) | {"text": _cut(entry.text, EXCERPT_CHARS), "truncated": len(entry.text) > EXCERPT_CHARS}


def _candidate(entry: Entry) -> dict:
    # A large entity's candidate (tool contract v2 §1.1): journal.list's row, its excerpt under name.
    row = _list_row(entry)
    return {"id": row.pop("id"), "name": row.pop("text"), **row}


async def _miss(ctx: AppContext) -> dict:
    """An entry id that is no entry of the user's: the newest entries in any month, in journal.list's order."""
    repo = ctx.repo(Entry)
    rows = await repo.find().sort("-day", "-created_at", "-_id").limit(MISS_ROWS).to_list()
    return not_found("entry", [_candidate(e) for e in rows], total=await repo.count())


def _card(entry: Entry, event: str) -> dict:
    # Journal's own keys, read only by its ChatCard (apps/journal/ui). Data and codes, never prose:
    # the client words "Great day" and "Entry saved" in the user's language.
    excerpt = _cut(entry.text, EXCERPT_CHARS)
    return {
        "app_id": "journal",
        "title": _cut(excerpt.splitlines()[0], TITLE_CHARS),
        "params": {
            "entryId": str(entry.id),
            "mood": entry.mood,
            "day": entry.day.isoformat(),
            "excerpt": excerpt,
            "event": event,
        },
    }


@tool("journal.write", "Save one journal entry for the user." + _TEXT + _MOOD + _DAY_DEFAULT)
async def journal_write(ctx: AppContext, text: EntryText, mood: Mood, day: date | None = None) -> dict:
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    entry = await insert_entry(ctx, text=text, mood=mood, day=day)
    return _row(entry) | {"display": _card(entry, "saved")}


@tool(
    "journal.list",
    "List the user's journal entries, newest first, each text cut to 200 characters. Each row has its id, which"
    " journal.get, journal.update and journal.delete need. A row with truncated true is an excerpt; journal.get has"
    " the whole text. limit is capped at 20." + _MONTH,
    read_only=True,
)
async def journal_list(ctx: AppContext, month: Month | None = None, limit: int = 10) -> list[dict] | dict:
    if month is None:
        today = _today(ctx)
        if today is None:
            return {"error": "timezone_unknown"}
        month = month_of(today)
    rows = await month_entries(ctx, month, max(1, min(limit, LIST_CAP)))
    return [_list_row(e) for e in rows]


@tool(
    "journal.get",
    "Read one journal entry in full by its id (from journal.list): its whole text (up to 5000 characters), mood,"
    " day and times. Call it before changing the text of an entry whose list row is truncated." + _MISS,
    read_only=True,
)
async def journal_get(ctx: AppContext, entry_id: str) -> dict:
    entry = await ctx.repo(Entry).get(entry_id)
    if entry is None:
        return await _miss(ctx)
    return _row(entry)


@tool(
    "journal.update",
    "Change an existing journal entry by its id (from journal.list): any of text, append, mood, day; to add a new"
    " entry use journal.write. text replaces the whole entry. When the entry's list row is truncated, read it with"
    " journal.get first and send the whole new text, never the excerpt. To add to an entry, use append (the user's"
    " added words; it goes at the end on a new line). Leave out what stays the same. Returns the updated entry."
    " excerpt_sent means text was the list's excerpt and nothing changed; text_and_append means both were sent;"
    " too_long means the entry with append would pass 5000 characters; future_date means day is after the user's"
    " today." + _MISS + _TEXT + _DAY,
)
async def journal_update(
    ctx: AppContext,
    entry_id: str,
    text: EntryText | None = None,
    append: EntryText | None = None,
    mood: Mood | None = None,
    day: date | None = None,
) -> dict:
    # Audit A1 §1.2's order: future_date, text_and_append, the miss, excerpt_sent, too_long.
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    if text is not None and append is not None:
        return {"error": "text_and_append"}
    # ponytail: read-then-write, as notes.update: an edit on the screen landing in between is lost.
    entry = await ctx.repo(Entry).get(entry_id)
    if entry is None:
        return await _miss(ctx)
    if text is not None and len(entry.text) > EXCERPT_CHARS and text == _cut(entry.text, EXCERPT_CHARS):
        # Only the server writes this excerpt (U+2026 at position 200), so this guesses at nothing the user said.
        return {"error": "excerpt_sent", "hint": _EXCERPT_SENT}
    if append is not None:
        try:
            text = _ENTRY_TEXT.validate_python(f"{entry.text}\n{append}" if entry.text else append)
        except ValidationError:
            return {"error": "too_long"}
    given = {"text": text, "mood": mood, "day": day}
    updated = await update_entry(ctx, str(entry.id), {k: v for k, v in given.items() if v is not None})
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    return _row(updated) | {"display": _card(updated, "updated")}


@tool(
    "journal.delete",
    "Delete a journal entry for good, by its id (from journal.list), only when the user asks. Returns the deleted"
    " id. not_found lists the newest entries as candidates: pick the one the user meant, or ask them.",
)
async def journal_delete(ctx: AppContext, entry_id: str) -> dict:
    deleted = await ctx.repo(Entry).delete(entry_id)
    if deleted is None:
        return await _miss(ctx)
    # The stored id, whatever spelling of it the model passed.
    return {"deleted": str(deleted.id)}


TOOLS = [journal_write, journal_list, journal_get, journal_update, journal_delete]
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest server/tests/test_sdk_resolve.py apps/journal/tests -q -p no:cacheprovider`
Expected: all pass.

If `test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap` fails on `listed.truncated`, a list row grew past the measure. Lower `LIST_CAP` to the largest value that passes, update its comment with the measured size, and say so in the report. Never raise `DEFAULT_MAX_RESULT_CHARS`.

- [ ] **Step 6: Lint**

Run, in turn:
- `~/.local/bin/uv.exe run ruff check server/sdk server/tests/test_sdk_resolve.py apps/journal`
- `~/.local/bin/uv.exe run ruff format --check server/sdk server/tests/test_sdk_resolve.py apps/journal`
- `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`

Expected: clean. If `format --check` complains, run `ruff format` on those paths and re-run the tests.

- [ ] **Step 7: Commit**

```bash
git add server/sdk/resolve.py server/tests/test_sdk_resolve.py apps/journal/service/tools.py apps/journal/tests/test_journal_tools.py
git diff --cached --stat
git commit -m "fix(journal): journal.get, append and an excerpt guard so an edit never cuts an entry

journal.update reads first: text equal to the list's excerpt answers excerpt_sent and
writes nothing; append adds the user's words on a new line, capped on the whole. List
rows and miss candidates carry truncated; a measuring test pins LIST_CAP 20 and the
miss's 19 rows. HINTS gains income (audit A1, A3 §3.1).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Shopping — a re-add fills a blank quantity or reports `requested`; `shopping.update` on the shared write

**Files:**
- Modify: `apps/shopping/service/items.py` (whole file below), `apps/shopping/service/api.py:7,33-47`, `apps/shopping/service/tools.py` (whole file below)
- Test: `apps/shopping/tests/test_shopping_tools.py`, `apps/shopping/tests/test_shopping_api.py`

**Interfaces:**
- Consumes: `server.sdk.exists`, `not_found`, `same_name`, `NEWEST_CANDIDATES`.
- Produces:
  - `items.Done(NamedTuple)`: `outcome: str`, `item: ShoppingItem`, `requested: str | None = None`.
  - `add_items(ctx, wanted) -> list[Done] | None`.
  - `edit_item(ctx, item_id: str, fields: dict) -> ShoppingItem | None`.
  - Tool `shopping.update(item_id: str, name: ItemName | None = None, quantity: Quantity = None, clear_quantity: bool = False) -> dict`. Tool name `"shopping.update"`, which Tasks 4 and 5 label.
  - `shopping.add` rows may carry `requested`.

- [ ] **Step 1: Write the failing tests**

In `apps/shopping/tests/test_shopping_tools.py`:
- Change the SDK import to `from server.sdk import HINTS, AppContext, exists, not_found`.
- Replace `test_the_five_tools_are_registered` with:

```python
async def test_the_six_tools_are_registered(shopping_client):
    names = {t["name"] for t in (await shopping_client.get("/v1/debug/tools")).json()}
    assert {
        "shopping.add",
        "shopping.list",
        "shopping.update",
        "shopping.check",
        "shopping.remove",
        "shopping.clear_checked",
    } <= names
```

- In `test_the_add_description_steers_the_model`, after `assert "exactly as the user typed it" in description and "never make one up" in description` add:

```python
    assert (
        "An already_listed item keeps its quantity. When its row has requested, the user asked for a different amount:"
        " tell them what is listed and ask whether to change it (shopping.update). Never add the amounts together"
        " yourself."
    ) in description
    update = tools.shopping_update.__tool__.description
    assert update.startswith(
        "Change one item on the shopping list by its id (from shopping.list or shopping.add's result): its name or its"
        " quantity."
    )
    for phrase in ("exactly as the user typed it", "clear_quantity=true removes it", "quantity_and_clear", "exists"):
        assert phrase in update, phrase
    assert "not_found lists the newest items still to buy as candidates" in update and update.isascii()
```

- Append:

```python
async def test_a_re_add_fills_a_blank_quantity_and_keeps_it_already_listed(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    result = await add(tools, c, thing("milk", "dairy_eggs", quantity="2 hop"))
    # Nothing is overwritten, so the add's amount is set; no requested (audit A2 §2.1).
    assert result.payload["already_listed"] == [{"id": milk, "name": "Milk", "quantity": "2 hop"}]
    assert await stored(shopping_user) == {"Milk": "2 hop"}


async def test_a_re_add_with_another_quantity_writes_nothing_and_reports_requested(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Sữa", "dairy_eggs", quantity="1 hop"))).payload["added"][0]["id"]
    result = await add(tools, c, thing("sua", "dairy_eggs", quantity="2 hop"))
    assert result.payload["already_listed"] == [{"id": milk, "name": "Sữa", "quantity": "1 hop", "requested": "2 hop"}]
    assert await stored(shopping_user) == {"Sữa": "1 hop"}
    assert result.card.params == {"event": "added", "count": "0", "i0": f"{milk}:Sữa"}
    # The same amount again, or none at all, is the plain already_listed row.
    for again in (thing("Sữa", "dairy_eggs", quantity="1 hop"), thing("Sữa", "dairy_eggs")):
        out = await add(tools, c, again)
        assert out.payload["already_listed"] == [{"id": milk, "name": "Sữa", "quantity": "1 hop"}]


async def test_update_changes_only_what_it_is_sent_and_draws_no_card(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs", quantity="1 hop"))).payload["added"][0]["id"]
    out = await tools.shopping_update(c, milk, quantity="2 hop")
    assert out == {"id": milk, "name": "Milk", "quantity": "2 hop", "checked": False}
    assert (await tools.shopping_update(c, milk, name="Fresh milk"))["quantity"] == "2 hop"
    assert (await tools.shopping_update(c, milk, clear_quantity=True))["quantity"] is None
    assert await tools.shopping_update(c, milk) == {"id": milk, "name": "Fresh milk", "quantity": None, "checked": False}
    result = await dispatch(tools.shopping_update.__tool__, c, {"item_id": milk, "quantity": " 3 "})
    assert result.ok and result.card is None and result.payload["quantity"] == "3"
    assert await stored(shopping_user) == {"Fresh milk": "3"}


async def test_update_refuses_quantity_and_clear_before_anything_else(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs", quantity="1"))).payload["added"][0]["id"]
    for item_id in (milk, ZERO):
        out = await tools.shopping_update(c, item_id, quantity="2", clear_quantity=True)
        assert out == {"error": "quantity_and_clear"}
    assert await stored(shopping_user) == {"Milk": "1"}


async def test_a_rename_onto_another_item_still_to_buy_answers_exists(tools, shopping_user):
    c = ctx(shopping_user)
    added = (
        await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"), thing("Bread", "bakery"))
    ).payload["added"]
    milk, eggs, bread = (a["id"] for a in added)
    assert await tools.shopping_update(c, eggs, name="milk") == exists(
        "item", {"id": milk, "name": "Milk", "quantity": None}
    )
    # Its own name in another case, and a name only a bought item holds, are no twin.
    assert (await tools.shopping_update(c, milk, name="MILK"))["name"] == "MILK"
    await tools.shopping_check(c, item_ids=[bread])
    assert (await tools.shopping_update(c, eggs, name="bread"))["name"] == "bread"
    assert await stored(shopping_user) == {"MILK": None, "bread": None, "Bread": None}


async def test_an_update_miss_lists_the_newest_items_still_to_buy(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(25)])
    await m.ShoppingItem(user_id=shopping_user, name="bought", checked=True).insert()
    c = ctx(shopping_user)
    for wrong in (ZERO, "garbage"):
        out = await tools.shopping_update(c, wrong, quantity="2")
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "item", 25, HINTS["item"])
        assert [r["name"] for r in out["candidates"]] == [f"thing {n}" for n in range(24, 4, -1)]
    mine = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    assert await tools.shopping_update(ctx(OTHER), mine, quantity="2") == not_found("item", [])
```

In `apps/shopping/tests/test_shopping_api.py`, after `test_a_restored_item_takes_a_newly_given_quantity_and_keeps_its_own_otherwise`, add:

```python
async def test_an_add_fills_a_blank_quantity_keeps_a_set_one_and_still_answers_ids_only(shopping_client):
    # Audit A2 §2.1-§2.2: the shared add_items fills a blank quantity and never overwrites one; POST's result stays ids.
    c = shopping_client
    milk, eggs = await added_ids(c, item("Milk", "dairy_eggs"), item("Eggs", "dairy_eggs", quantity="6"))
    again = await add(c, item("milk", "dairy_eggs", quantity="2"), item("eggs", "dairy_eggs", quantity="12"))
    assert again.json() == {"added": [], "already_listed": [milk, eggs], "restored": []}
    assert {r["id"]: r["quantity"] for r in await listed(c)} == {milk: "2", eggs: "6"}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest apps/shopping/tests -q -p no:cacheprovider`
Expected: FAIL.
- The new tool tests fail on `AttributeError: … 'shopping_update'`.
- `test_a_re_add_fills…` fails on `'quantity': None`.
- `test_a_re_add_with_another_quantity…` fails because `requested` is missing.
- The new API test fails on `{milk: None, …}`.
- `test_patch_sets_only_what_it_is_sent` and the other existing tests still pass.

- [ ] **Step 3: Rewrite `apps/shopping/service/items.py`**

```python
from typing import NamedTuple

from server.sdk import AppContext, same_name

from .models import ShoppingItem, ShoppingItemIn

# ponytail: one unpaginated list per user, capped; paginate if real lists approach it (spec section 4.1).
SHOPPING_CAP = 300
# What became of each item an add asked for (spec section 4.2), in the order the result names them.
OUTCOMES = ("added", "already_listed", "restored")


class Done(NamedTuple):
    """What became of one item an add asked for. requested is the quantity this add gave for an item already listed
    with a different one (audit A2 §2.1): nothing was written, and the user decides. None otherwise."""

    outcome: str
    item: ShoppingItem
    requested: str | None = None


def _find(rows: list[ShoppingItem], name: str) -> ShoppingItem | None:
    # The duplicate rule (spec section 4.1; tool contract v2 §3.3): the SDK's same_name, in Python, over the loaded
    # list, so "dau phu" is the "Đậu phụ" already listed but "Bò" is not "Bơ". No normalised column, no unique index,
    # no collation; a concurrent duplicate is acceptable.
    return next((row for row in rows if same_name(name, row.name)), None)


async def all_items(ctx: AppContext) -> list[ShoppingItem]:
    """The caller's whole list, oldest first."""
    return await ctx.repo(ShoppingItem).find().sort("created_at", "_id").limit(SHOPPING_CAP).to_list()


async def add_items(ctx: AppContext, wanted: list[ShoppingItemIn]) -> list[Done] | None:
    """What became of each item asked for, in the order asked; None when the new ones would pass the cap.

    A name already on the list to buy is reported, not added again: a quantity this add gives fills one it has
    none of, and one that differs from its stored quantity comes back as requested, never written. One bought
    before comes back unchecked, keeping its aisle and taking a quantity only when this add gives one. The same
    name twice in one add is one item, as first spelt. Quantities are free text and are never summed.
    """
    rows = await all_items(ctx)
    # A duplicate already stored (a race, a rename) is settled in favour of the one still to buy.
    listed = sorted(rows, key=lambda row: row.checked)
    asked: list[ShoppingItemIn] = []
    for item in wanted:
        if not any(same_name(item.name, other.name) for other in asked):
            asked.append(item)
    # ponytail: read then insert, so two racing adds can pass the cap by one batch; a counter
    # document with a conditional increment if that ever matters.
    if len(rows) + sum(_find(listed, item.name) is None for item in asked) > SHOPPING_CAP:
        return None
    repo = ctx.repo(ShoppingItem)
    done: list[Done] = []
    for item in asked:
        found = _find(listed, item.name)
        if found is not None and not found.checked:
            if found.quantity is None and item.quantity:
                # Nothing to overwrite: the add's amount fills the blank, as a restore's does (audit A2 §2.1).
                found = await repo.update(str(found.id), {"quantity": item.quantity})
            elif item.quantity and item.quantity != found.quantity:
                # Two amounts: the stored one stays, and the user decides between them (shopping.update).
                done.append(Done("already_listed", found, item.quantity))
                continue
            # None: deleted since the read above; then it is simply added again.
            if found is not None:
                done.append(Done("already_listed", found))
                continue
        elif found is not None:
            fields = {"checked": False} | ({"quantity": item.quantity} if item.quantity else {})
            back = await repo.update(str(found.id), fields)
            # None: deleted since the read above; then it is simply added again.
            if back is not None:
                done.append(Done("restored", back))
                continue
        done.append(Done("added", await repo.insert(name=item.name, quantity=item.quantity, aisle=item.aisle)))
    return done


async def edit_item(ctx: AppContext, item_id: str, fields: dict) -> ShoppingItem | None:
    """Set these fields; with nothing to set, just read the item. The one edit path, shared by PATCH and
    shopping.update (audit A2 §2.3). None for a missing, malformed or another user's id (ScopedRepo's collapse)."""
    repo = ctx.repo(ShoppingItem)
    return await repo.update(item_id, fields) if fields else await repo.get(item_id)


async def clear_checked(ctx: AppContext) -> int:
    """Deletes every bought item; how many. No restore markers: there is no Undo, the screen asks first."""
    result = await ctx.repo(ShoppingItem).find({"checked": True}).delete()
    return result.deleted_count if result is not None else 0
```

- [ ] **Step 4: Route `api.py` through it**

In `apps/shopping/service/api.py`:
- Replace the import line `from .items import OUTCOMES, add_items, all_items, clear_checked` with:

```python
from .items import OUTCOMES, add_items, all_items, clear_checked, edit_item
```

- In `add`, replace the return line with:

```python
    return ShoppingAddResult(**{o: [str(d.item.id) for d in done if d.outcome == o] for o in OUTCOMES})
```

- In `update_item` (the PATCH handler; keep its name, see ruling 8), replace

```python
    repo = ctx.repo(ShoppingItem)
    item = await repo.update(item_id, fields) if fields else await repo.get(item_id)
```

  with

```python
    item = await edit_item(ctx, item_id, fields)
```

  `ShoppingItem` stays imported: `delete_item` and `restore_item` still use it.

- [ ] **Step 5: Rewrite `apps/shopping/service/tools.py`**

```python
from server.sdk import NEWEST_CANDIDATES, AppContext, exists, not_found, same_name, tool

from .items import OUTCOMES, Done, add_items, all_items, clear_checked, edit_item
from .models import AISLES, AddItems, ItemIds, ItemName, Quantity, ShoppingItem

# The card's rows: with event and count, exactly the 10 params a card may carry (spec section 4.2).
CARD_ROWS = 8
# ChatCard.title's cap; the title is what an older client's DefaultChatCard shows.
TITLE_CHARS = 200
# Every list tool's cap (spec section 1.4).
LIST_CAP = 50

_ADD = (
    "Add things to buy to the user's shopping list."
    ' Split the user\'s message into one item per thing to buy: "eggs, milk and bread" is three items.'
    " name is the thing to buy as the user wrote it, without the amount."
    ' quantity is the amount exactly as the user typed it, such as "2 dozen" or "1 kg"; leave it out'
    " when the user gave none, and never make one up."
    " aisle: pick the aisle a supermarket would shelve it in; other when none fits."
    " A name already on the list is not added twice: the result says which items were added, which"
    " were already_listed (still to buy) and which were restored (bought before, back on the list now)."
    " An already_listed item keeps its quantity. When its row has requested, the user asked for a different amount:"
    " tell them what is listed and ask whether to change it (shopping.update). Never add the amounts together"
    " yourself."
)


def _row(item: ShoppingItem) -> dict:
    return {"id": str(item.id), "name": item.name, "quantity": item.quantity}


def _outcome_row(done: Done) -> dict:
    # requested only on an already_listed row whose add asked for another amount (audit A2 §2.2).
    return _row(done.item) | ({"requested": done.requested} if done.requested else {})


def _card(done: list[Done]) -> dict:
    # Shopping's own keys, read only by its ChatCard (apps/shopping/ui). Data and codes, never prose.
    # The rows are what this add put on the list to buy; when it put nothing there, the names it found
    # already listed, so the card still shows them.
    fresh = [d.item for d in done if d.outcome != "already_listed"]
    shown = fresh or [d.item for d in done]
    # Each row is "<24-hex id>:<name>": the client splits at index 24, so a ':' in a name is safe.
    rows = {f"i{n}": f"{item.id}:{item.name}" for n, item in enumerate(shown[:CARD_ROWS])}
    return {
        "app_id": "shopping",
        "title": ", ".join(item.name for item in shown)[:TITLE_CHARS],
        "params": {"event": "added", "count": str(len(fresh))} | rows,
    }


@tool("shopping.add", _ADD)
async def shopping_add(ctx: AppContext, items: AddItems) -> dict:
    # The quantity the model passed, as it passed it (contract v2 §3.4): the description says never make one up.
    done = await add_items(ctx, items)
    if done is None:
        return {"error": "list_full"}
    out: dict = {o: [_outcome_row(d) for d in done if d.outcome == o] for o in OUTCOMES}
    out["display"] = _card(done)
    return out


@tool(
    "shopping.list",
    "List the user's shopping list by aisle: each item's id, name, quantity and checked (bought)."
    " Bought items are left out unless include_checked is true. At most 50 items; more is how many"
    " further items were not shown.",
    read_only=True,
)
async def shopping_list(ctx: AppContext, include_checked: bool = False) -> dict:
    rows = [i for i in await all_items(ctx) if include_checked or not i.checked]
    # A stable sort: oldest first within an aisle, as the screen shows it.
    rows.sort(key=lambda i: AISLES.index(i.aisle))
    aisles: dict[str, list[dict]] = {}
    for item in rows[:LIST_CAP]:
        aisles.setdefault(item.aisle, []).append(_row(item) | {"checked": item.checked})
    return {"aisles": aisles, "more": max(0, len(rows) - LIST_CAP)}


async def _to_buy(ctx: AppContext) -> tuple[list[dict], int]:
    """A miss's candidates (tool contract v2 §3.2): the newest items still to buy, as shopping.list shows them, and
    how many there are."""
    rows = [i for i in await all_items(ctx) if not i.checked]
    return [_row(i) | {"checked": False} for i in rows[::-1][:NEWEST_CANDIDATES]], len(rows)


async def _miss(ctx: AppContext) -> dict:
    """An item id that is no item of the user's (audit A2 §2.3): the newest items still to buy."""
    candidates, total = await _to_buy(ctx)
    return not_found("item", candidates, total=total)


@tool(
    "shopping.update",
    "Change one item on the shopping list by its id (from shopping.list or shopping.add's result): its name or its"
    " quantity. name is the thing to buy without the amount. quantity is the amount exactly as the user typed it,"
    ' such as "2 hop" or "1 kg"; clear_quantity=true removes it. Leave out what stays the same. Returns the item: id,'
    " name, quantity, checked. quantity_and_clear means both were sent and nothing changed. exists means another"
    " item still to buy already has that name and nothing changed: tell the user. not_found lists the newest items"
    " still to buy as candidates: pick the one the user meant and call again with its id, or ask them.",
)
async def shopping_update(
    ctx: AppContext,
    item_id: str,
    name: ItemName | None = None,
    quantity: Quantity = None,
    clear_quantity: bool = False,
) -> dict:
    if quantity is not None and clear_quantity:
        return {"error": "quantity_and_clear"}
    item = await ctx.repo(ShoppingItem).get(item_id)
    if item is None:
        return await _miss(ctx)
    if name is not None:
        # A rename onto another item still to buy would list one thing twice: the add guard's compare (audit A2 §2.3).
        rows = await all_items(ctx)
        twin = next((r for r in rows if not r.checked and r.id != item.id and same_name(name, r.name)), None)
        if twin is not None:
            return exists("item", _row(twin))
    fields: dict = {} if name is None else {"name": name}
    if quantity is not None or clear_quantity:
        fields["quantity"] = quantity  # None clears it, as PATCH's null does
    updated = await edit_item(ctx, str(item.id), fields)
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    # No card: a small edit, and its trace row is enough (audit A2 §2.3).
    return _row(updated) | {"checked": updated.checked}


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


_STALE = (
    " Ids that match no item come back in not_found, with candidates (the newest items still to buy) and a hint:"
    " match the user's words to a candidate's name yourself and call again with its id, or ask them. When no id"
    " matches, nothing changed: the result is the not_found error, with the missed ids under ids."
)


@tool(
    "shopping.check",
    "Tick items off the shopping list as bought, by their ids (from shopping.list); checked=false puts"
    " them back on the list to buy. Returns updated (id, name, quantity) and not_found (ids that matched nothing)."
    + _STALE
    + " To restore a bought item with checked=false, get its id from shopping.list with include_checked=true.",
)
async def shopping_check(ctx: AppContext, item_ids: ItemIds, checked: bool = True) -> dict:
    repo = ctx.repo(ShoppingItem)
    results = [(i, await repo.update(i, {"checked": checked})) for i in dict.fromkeys(item_ids)]
    return await _report(ctx, "updated", results)


@tool(
    "shopping.remove",
    "Delete items from the shopping list for good, by their ids (from shopping.list), when the user no longer"
    " wants them; use shopping.check for items bought. Returns removed and not_found."
    + _STALE
    + " A bought item's id is in shopping.list with include_checked=true.",
)
async def shopping_remove(ctx: AppContext, item_ids: ItemIds) -> dict:
    repo = ctx.repo(ShoppingItem)
    return await _report(ctx, "removed", [(i, await repo.delete(i)) for i in dict.fromkeys(item_ids)])


@tool("shopping.clear_checked", "Remove every bought (checked) item from the shopping list. Returns how many.")
async def shopping_clear_checked(ctx: AppContext) -> dict:
    return {"removed": await clear_checked(ctx)}


TOOLS = [shopping_add, shopping_list, shopping_update, shopping_check, shopping_remove, shopping_clear_checked]
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest apps/shopping/tests -q -p no:cacheprovider`
Expected: all pass. `test_patch_sets_only_what_it_is_sent`, `test_an_unknown_id_is_shopping_not_found` and the other REST tests are unchanged, which shows PATCH keeps its behaviour on the shared write.

- [ ] **Step 7: Lint**

Run, in turn:
- `~/.local/bin/uv.exe run ruff check apps/shopping`
- `~/.local/bin/uv.exe run ruff format --check apps/shopping`
- `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`

Expected: clean. If ruff format wraps the long `exists(...)` assertion line, keep its wrapping.

- [ ] **Step 8: Commit**

```bash
git add apps/shopping/service/items.py apps/shopping/service/api.py apps/shopping/service/tools.py apps/shopping/tests/test_shopping_tools.py apps/shopping/tests/test_shopping_api.py
git diff --cached --stat
git commit -m "fix(shopping): a re-add never drops the new quantity silently; shopping.update

add_items fills a blank quantity and reports a different one as requested without
writing it; REST POST still answers ids. shopping.update changes a name or quantity
by id through edit_item, the write PATCH now shares; a rename onto another item to
buy answers exists (audit A2).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Expenses incomes — `expenses.incomes`, `income_update`, `income_delete`; the descriptions (A3, A4)

**Files:**
- Modify: `apps/expenses/service/tools.py` (imports; `_NOT_AN_INCOME` block ~l.99; `expenses.log` ~l.245-258; `expenses.update` ~l.347-352; `expenses.delete` ~l.390-393; `_INCOME`, `_income_card`, `expenses_income` ~l.1168-1230; `TOOLS`)
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes: `HINTS["income"]` (Task 1); `incomes.edit_income(ctx, income_id, body: IncomeIn) -> ExpenseIncome` (raises `AppError("expenses_not_found")`, `AppError("expenses_date_too_old")`); `incomes.delete_income(ctx, income_id) -> IncomeOut` (raises `expenses_not_found`); `incomes.month_incomes(ctx, start, end, cap)`; `ledger.month_range(month)`.
- Produces:
  - `INCOME_LIST_CAP = 30`; `_income_miss(ctx) -> dict`; `_income_card(row, left: str, event: str) -> dict`.
  - Tool `expenses.incomes(month: Month | None = None) -> {"month", "incomes": [IncomeOut json], "more": bool}` (read_only).
  - Tool `expenses.income_update(income_id: str, amount: Amount | None, currency: Currency | None, title: IncomeTitle | None, date: Day | None)` → IncomeOut json + `left` + card `event: "income_updated"`.
  - Tool `expenses.income_delete(income_id: str) -> {"deleted", "amount", "currency", "title", "received_on"}`.
  - Tool names `"expenses.incomes"`, `"expenses.income_update"`, `"expenses.income_delete"` (Tasks 4, 5, 6).

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_tools.py`:
- Change the imports to:

```python
from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import HINTS, NEWEST_CANDIDATES, AppContext, not_found
```

- In `test_every_expenses_tool_is_registered`, after `"expenses.income",` add:

```python
        "expenses.incomes",
        "expenses.income_update",
        "expenses.income_delete",
```

- Append at the end of the file:

```python
def expense_models():
    return sys.modules["superin_apps.expenses.service.models"]


async def test_incomes_lists_a_months_incomes_newest_first_with_their_ids(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    old = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 9, 30))
    first = await t.expenses_income(c, Decimal("5000000"), "Thưởng", "VND", date(2026, 10, 2))
    second = await t.expenses_income(c, Decimal("300"), "Freelance", "USD", date(2026, 10, 9))
    assert await t.expenses_incomes(c) == {
        "month": "2026-10",
        "incomes": [
            {"id": second["id"], "amount": "300", "currency": "USD", "title": "Freelance", "received_on": "2026-10-09"},
            {"id": first["id"], "amount": "5000000", "currency": "VND", "title": "Thưởng", "received_on": "2026-10-02"},
        ],
        "more": False,
    }
    assert [r["id"] for r in (await t.expenses_incomes(c, month="2026-09"))["incomes"]] == [old["id"]]
    assert await t.expenses_incomes(ctx(expenses_user, timezone=None)) == {"error": "timezone_unknown"}


async def test_a_full_incomes_page_and_an_income_miss_fit_the_dispatchers_cap(expenses_client, expenses_user):
    # Audit A3 §3.2, measured as Notes' search page: every field at its cap, serialized by dispatch itself.
    t, m = tools(), expense_models()
    title_cap = m.IncomeTitle.__metadata__[0].max_length
    biggest = Decimal("9999999999.99")  # Amount: 12 digits, 2 of them decimals
    await m.ExpenseIncome.insert_many(
        [
            m.ExpenseIncome(
                user_id=expenses_user,
                amount=biggest,
                currency="VND",
                title=f"{n:03d}" + "x" * (title_cap - 3),
                received_on=date(2026, 9, 1 + n % 28),
            )
            for n in range(t.INCOME_LIST_CAP + 1)
        ]
    )
    c = ctx(expenses_user)
    page = await dispatch(t.expenses_incomes.__tool__, c, {"month": "2026-09"})
    assert len(page.payload["incomes"]) == t.INCOME_LIST_CAP and page.payload["more"] is True
    assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
    miss = await dispatch(t.expenses_income_update.__tool__, c, {"income_id": "0" * 24, "title": "x"})
    assert miss.error_code == "not_found" and len(miss.payload["candidates"]) == NEWEST_CANDIDATES
    assert miss.payload["total"] == t.INCOME_LIST_CAP + 1 and not miss.truncated


async def test_income_update_changes_only_what_is_sent_and_cards_income_updated(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("3000000"), "Chợ", "food", "VND", date(2026, 10, 5))
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    out = await t.expenses_income_update(c, logged["id"], amount=Decimal("22000000"))
    card = out.pop("display")
    assert out == {
        "id": logged["id"],
        "amount": "22000000",
        "currency": "VND",
        "title": "Lương",
        "received_on": "2026-10-05",
        "left": "19000000",
    }
    assert card == {
        "app_id": "expenses",
        "title": "Lương",
        "params": {
            "incomeId": logged["id"],
            "title": "Lương",
            "amount": "22000000",
            "currency": "VND",
            "day": "2026-10-05",
            "left": "19000000",
            "event": "income_updated",
        },
    }
    # One income, corrected: never a second one.
    month = (await expenses_client.get("/v1/apps/expenses/expenses", params={"month": "2026-10"})).json()
    assert [(i["id"], i["amount"]) for i in month["incomes"]] == [(logged["id"], "22000000")]
    # currency relabels and never converts; a new date moves the income to that month.
    moved = await t.expenses_income_update(c, logged["id"], currency="USD", title="Salary", date=date(2026, 9, 30))
    assert (moved["amount"], moved["currency"], moved["title"], moved["received_on"]) == (
        "22000000",
        "USD",
        "Salary",
        "2026-09-30",
    )
    assert (await t.expenses_incomes(c))["incomes"] == []


async def test_income_update_answers_its_date_errors_first_and_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    # expenses.income's order (audit A3 §3.3): future_date first, even for an id that is no income.
    assert await t.expenses_income_update(c, "0" * 24, date=date(2026, 10, 22)) == {"error": "future_date"}
    # check_day inside edit_income, its AppError answered as a dict.
    assert await t.expenses_income_update(c, logged["id"], date=date(1999, 12, 31)) == {"error": "date_too_old"}
    assert (await t.expenses_incomes(c))["incomes"][0]["received_on"] == "2026-10-05"


async def test_an_income_miss_lists_the_newest_incomes_in_any_month(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert await t.expenses_income_update(c, "0" * 24, title="x") == not_found("income", [])
    # September and October: last month's salary is a candidate on the 1st (audit A3 §3.3).
    titles = [f"sep {d}" for d in range(1, 12)] + [f"oct {d}" for d in range(1, 12)]
    for n, title in enumerate(titles):
        day = date(2026, 9, n + 1) if n < 11 else date(2026, 10, n - 10)
        await t.expenses_income(c, Decimal("1000"), title, "VND", day)
    for out in (
        await t.expenses_income_update(c, "0" * 24, title="x"),
        await t.expenses_income_update(c, "garbage", amount=Decimal("1")),
        await t.expenses_income_delete(c, "0" * 24),
    ):
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "income", 22, HINTS["income"])
        assert [r["name"] for r in out["candidates"]] == titles[::-1][:NEWEST_CANDIDATES]
    assert list(out["candidates"][0]) == ["id", "name", "amount", "currency", "received_on"]


async def test_an_income_that_vanishes_before_the_write_answers_the_miss(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    real = t.edit_income

    async def racing(ctx_, income_id, body):
        await ctx_.repo(expense_models().ExpenseIncome).delete(income_id)
        return await real(ctx_, income_id, body)

    monkeypatch.setattr(t, "edit_income", racing)
    # edit_income's expenses_not_found is the miss with candidates, never _error's bare not_found.
    assert await t.expenses_income_update(c, logged["id"], amount=Decimal("1")) == not_found("income", [])


async def test_income_delete_answers_the_income_as_it_was_and_it_is_gone(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.expenses_income_update(other, logged["id"], title="x") == not_found("income", [])
    assert await t.expenses_income_delete(other, logged["id"]) == not_found("income", [])
    assert (await t.expenses_incomes(other, month="2026-10"))["incomes"] == []
    assert await t.expenses_income_delete(c, logged["id"]) == {
        "deleted": logged["id"],
        "amount": "20000000",
        "currency": "VND",
        "title": "Lương",
        "received_on": "2026-10-05",
    }
    assert (await t.expenses_incomes(c))["incomes"] == []
    assert await t.expenses_income_delete(c, logged["id"]) == not_found("income", [])


@pytest.mark.parametrize(
    "args",
    [
        {"income_id": "x", "amount": "0"},
        {"income_id": "x", "title": "   "},
        {"income_id": "x", "currency": "vnd"},
        {"income_id": "x", "date": "yesterday"},
        {"amount": "1"},
    ],
)
async def test_dispatch_refuses_a_bad_income_update(expenses_client, expenses_user, args):
    result = await dispatch(tools().expenses_income_update.__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_income_tools_fix_and_remove_and_the_expense_tools_point_to_them(expenses_client):
    t = tools()
    income = t.expenses_income.__tool__.description
    assert "no tool does it" not in income
    assert (
        "To fix an income already logged use expenses.income_update, never a second expenses.income; to remove one,"
        " expenses.income_delete; expenses.incomes lists them with ids."
    ) in income
    update = t.expenses_income_update.__tool__
    assert update.description.startswith(
        "Fix an income the user already logged, by its id (from expenses.incomes): never log a second one to correct"
        " the first. Send only what changes."
    )
    assert update.params_schema["required"] == ["income_id"] and not update.read_only
    assert set(update.params_schema["properties"]) == {"income_id", "amount", "currency", "title", "date"}
    for phrase in ("never converts it", "future_date", "date_too_old", "not_found lists the user's newest incomes"):
        assert phrase in update.description, phrase
    delete = t.expenses_income_delete.__tool__
    assert "only when the user asks to remove it" in delete.description and not delete.read_only
    listing = t.expenses_incomes.__tool__
    assert listing.read_only
    for phrase in ("expenses.income_update", "expenses.income_delete", "To log a new income use expenses.income."):
        assert phrase in listing.description, phrase
    edit = "An income is not an expense: to change or delete one use expenses.income_update / expenses.income_delete."
    assert edit in t.expenses_update.__tool__.description and edit in t.expenses_delete.__tool__.description
    log = t.expenses_log.__tool__.description
    assert (
        "An expense moves no account's balance. When the user said how they paid ('tra bang Momo', 'quet the VCB'),"
        " log the expense, then tell them that account's balance did not change. If they want it updated, they give"
        " the new balance for expenses.balance_set; never work it out yourself."
    ) in log
    for fn in t.TOOLS:
        assert fn.__tool__.description.isascii(), fn.__tool__.name
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`
Expected: FAIL.
- The new tests fail with `AttributeError: … 'expenses_incomes'`, `'expenses_income_update'` or `'INCOME_LIST_CAP'`.
- `test_every_expenses_tool_is_registered` fails.
- The description test fails.
- Every pre-existing test passes.

- [ ] **Step 3: Imports**

In `apps/expenses/service/tools.py`:
- `from server.sdk import AppContext, AppError, exists, not_found, same_name, tool` → `from server.sdk import NEWEST_CANDIDATES, AppContext, AppError, exists, not_found, same_name, tool`
- `from .incomes import create_income, to_income_out` → `from .incomes import create_income, delete_income, edit_income, month_incomes, to_income_out`
- In the `from .models import (...)` list, add `ExpenseIncome,` after `ExpenseGoal,`.

- [ ] **Step 4: The A4 and "not an income" sentences**

After the `_NOT_AN_INCOME = …` line, add:

```python
_NOT_AN_INCOME_EDIT = (
    " An income is not an expense: to change or delete one use expenses.income_update / expenses.income_delete."
)
# Audit A4: the Phase 2 rule (balances are manual) said out loud, so a "paid with" is never dropped in silence.
_PAID_WITH = (
    " An expense moves no account's balance. When the user said how they paid ('tra bang Momo', 'quet the VCB'), log"
    " the expense, then tell them that account's balance did not change. If they want it updated, they give the new"
    " balance for expenses.balance_set; never work it out yourself."
)
```

- In `expenses.log`'s description, replace the last line `+ _NOT_AN_INCOME,` with:

```python
    + _NOT_AN_INCOME
    + _PAID_WITH,
```

- In `expenses.update`'s description, replace `" amount; it never converts it." + _CATEGORY + _KEEPS_FUND + _EXPENSE_MISS,` with:

```python
    " amount; it never converts it." + _CATEGORY + _KEEPS_FUND + _EXPENSE_MISS + _NOT_AN_INCOME_EDIT,
```

- Replace `expenses.delete`'s decorator arguments with:

```python
@tool(
    "expenses.delete",
    "Remove one logged expense by its id (from expenses.list). Returns the deleted id."
    + _EXPENSE_MISS
    + _NOT_AN_INCOME_EDIT,
)
```

- [ ] **Step 5: `_INCOME`, `_income_card(event)`, and the three tools**

Replace the block from `_INCOME = (` through the end of `expenses_income` with:

```python
_INCOME = (
    "Log money the user received: a salary, a bonus, freelance pay, money given to them"
    ' ("nhan luong 20tr", "duoc thuong 5tr", "got paid $3000"). It is not an expense, and it moves no account\'s'
    ' balance. title is what it was, in the user\'s words ("Luong", "Thuong", "Freelance"). amount is a decimal'
    ' string greater than 0, at most 2 decimals, such as "20000000".'
    + _LOAN_DATE
    + ' A person paying the user back ("Nam tra to 500k") is not an income; use expenses.repay. A balance'
    ' ("VCB con 30tr") is not an income; use expenses.balance_set. Money taken out of a fund is not an income; use'
    " expenses.goal_add. The result's left is what is left of the month in that currency: its income less its"
    " spending less what went into funds. To fix an income already logged use expenses.income_update, never a second"
    " expenses.income; to remove one, expenses.income_delete; expenses.incomes lists them with ids."
)


async def _income_left(ctx: AppContext, row) -> str:
    """The month's Left in the income's currency, after it (spec §5.2)."""
    figures = await figures_of(ctx, month_of(row.received_on))
    return next((f"{f.left:f}" for f in figures if f.currency == row.currency), f"{row.amount:f}")


def _income_card(row, left: str, event: str) -> dict:
    # Spec §5.2: exactly these 7 params, read only by Expenses' own ChatCard; `event` is inside params, as on every
    # Expenses card: income_logged or income_updated (audit A3 §3.6). The title is the income's own: data, not prose.
    return {
        "app_id": "expenses",
        "title": row.title,
        "params": {
            "incomeId": str(row.id),
            "title": row.title,
            "amount": f"{row.amount:f}",
            "currency": row.currency,
            "day": row.received_on.isoformat(),
            "left": left,
            "event": event,
        },
    }


@tool("expenses.income", _INCOME + _CURRENCY)
async def expenses_income(
    ctx: AppContext,
    amount: Amount,
    title: IncomeTitle,
    currency: Currency | None = None,
    date: Day | None = None,
) -> dict:
    code = await _currency_or_ask(ctx, currency)
    if isinstance(code, dict):
        return code
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await create_income(ctx, IncomeIn(amount=amount, currency=code, title=title, received_on=day))
    except AppError as e:
        return _error(e)
    left = await _income_left(ctx, row)
    out = to_income_out(row).model_dump(mode="json")
    out["left"] = left
    out["display"] = _income_card(row, left, "income_logged")
    return out


# Measured (test_a_full_incomes_page_and_an_income_miss_fit_the_dispatchers_cap): a row at every field's cap is about
# 242 characters, so 30 with the envelope are about 7,370 of dispatch's 8,000. MONTH_CAP (500) would cut the JSON.
INCOME_LIST_CAP = 30
_INCOME_MISS = (
    " not_found lists the user's newest incomes, in any month, as candidates (name is the title): pick the one the"
    " user meant and call again with its id, or ask them."
)


async def _income_miss(ctx: AppContext) -> dict:
    """An income id that is no income of the user's (audit A3 §3.3): the newest in any month, not the current month
    alone, so last month's salary is offered on the 1st. 20 rows at every cap are about 5,100 characters."""
    repo = ctx.repo(ExpenseIncome)
    rows = await repo.find().sort("-received_on", "-_id").limit(NEWEST_CANDIDATES).to_list()
    candidates = []
    for income in rows:
        row = to_income_out(income).model_dump(mode="json")
        candidates.append({"id": row.pop("id"), "name": row.pop("title"), **row})
    return not_found("income", candidates, total=await repo.count())


@tool(
    "expenses.incomes",
    "List the user's incomes in one month, newest first, to find one to fix or remove: each row has its id (which"
    " expenses.income_update and expenses.income_delete need), amount (a decimal string), currency, title and"
    " received_on (YYYY-MM-DD). At most 30 rows; more is true when the month has more. To log a new income use"
    " expenses.income." + _MONTH,
    read_only=True,
)
async def expenses_incomes(ctx: AppContext, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    start, end = month_range(month)
    rows = await month_incomes(ctx, start, end, INCOME_LIST_CAP + 1)
    return {
        "month": month,
        "incomes": [to_income_out(r).model_dump(mode="json") for r in rows[:INCOME_LIST_CAP]],
        "more": len(rows) > INCOME_LIST_CAP,
    }


@tool(
    "expenses.income_update",
    "Fix an income the user already logged, by its id (from expenses.incomes): never log a second one to correct"
    " the first. Send only what changes: amount (a decimal string greater than 0 with at most 2 decimals, such as"
    ' "22000000"), currency (ISO 4217; it relabels the amount and never converts it), title, date (YYYY-MM-DD; never'
    " a future date, not before 2000-01-01). Returns the income, the month's left in its currency, and a card."
    " future_date and date_too_old change nothing." + _INCOME_MISS,
)
async def expenses_income_update(
    ctx: AppContext,
    income_id: str,
    amount: Amount | None = None,
    currency: Currency | None = None,
    title: IncomeTitle | None = None,
    date: Day | None = None,
) -> dict:
    # expenses.income's order (audit A3 §3.3): future_date, then check_day inside edit_income.
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    row = await ctx.repo(ExpenseIncome).get(income_id)
    if row is None:
        return await _income_miss(ctx)
    body = IncomeIn(
        amount=row.amount if amount is None else amount,
        currency=currency or row.currency,
        title=title or row.title,
        received_on=date or row.received_on,
    )
    try:
        row = await edit_income(ctx, str(row.id), body)
    except AppError as e:
        if e.code == "expenses_not_found":  # deleted between the read and the write
            return await _income_miss(ctx)
        return _error(e)
    left = await _income_left(ctx, row)
    out = to_income_out(row).model_dump(mode="json")
    out["left"] = left
    out["display"] = _income_card(row, left, "income_updated")
    return out


@tool(
    "expenses.income_delete",
    "Delete an income for good, by its id (from expenses.incomes), only when the user asks to remove it. Returns"
    " deleted (its id) and the income as it was." + _INCOME_MISS,
)
async def expenses_income_delete(ctx: AppContext, income_id: str) -> dict:
    try:
        gone = await delete_income(ctx, income_id)
    except AppError as e:
        # ScopedRepo.delete can also raise invalid_token (a deleted account): only a missing income is a miss.
        if e.code != "expenses_not_found":
            return _error(e)
        return await _income_miss(ctx)
    return {"deleted": gone.id} | gone.model_dump(mode="json", exclude={"id"})
```

- In `TOOLS`, after `expenses_income,` add:

```python
    expenses_incomes,
    expenses_income_update,
    expenses_income_delete,
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py apps/expenses/tests/test_expenses_income.py -q -p no:cacheprovider`
Expected: all pass. `test_income_logs_in_the_currency_the_model_passes_and_cards_what_is_left` still sees `"event": "income_logged"`.

- [ ] **Step 7: Lint**

Run, in turn:
- `~/.local/bin/uv.exe run ruff check apps/expenses`
- `~/.local/bin/uv.exe run ruff format --check apps/expenses`
- `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`

Expected: clean.

- [ ] **Step 8: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py
git diff --cached --stat
git commit -m "fix(expenses): fix and delete an income from chat instead of logging a second

expenses.incomes lists a month's incomes with ids under a measured cap of 30;
income_update merges what was sent and cards income_updated; income_delete answers
the income as it was; a miss lists the newest incomes in any month. expenses.log
says an expense moves no balance (audit A3, A4).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Android — five tool labels and the `income_updated` card

**Files:**
- Modify: `apps/journal/ui/src/main/kotlin/JournalAppEntry.kt:40-46`, `apps/shopping/ui/src/main/kotlin/ShoppingAppEntry.kt:42-49`, `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt:76-82,150-176`
- Modify: `apps/expenses/ui/src/main/kotlin/IncomeLogic.kt:12-13`, `apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt` (IncomeCard, incomeCardOf, IncomeChatCard, its preview)
- Modify: `apps/{journal,shopping,expenses}/ui/src/main/res/values/strings.xml`, `…/values-vi/strings.xml`
- Modify: `tools/lint/parity_exceptions.txt`
- Test: `apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt`, `apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt`; `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt` (unchanged, run)

**Interfaces:**
- Consumes: tool names `journal.get`, `shopping.update`, `expenses.incomes`, `expenses.income_update`, `expenses.income_delete`; card `event` `"income_updated"` (Tasks 1–3).
- Produces: string keys of the Copy table (Task 5 regenerates them for the web); `internal val INCOME_EVENTS: Set<String>`; `internal enum class IncomeEvent { Logged, Updated }`; `IncomeCard(incomeId, title, amount, currency, day, left, event: IncomeEvent, cardId)`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt`:
- In `an income card parses its seven params, and another Expenses card is not one`, replace the expected value and add the updated event:

```kotlin
        assertEquals(
            IncomeCard(
                "i1",
                "Lương",
                "20000000",
                "VND",
                LocalDate.of(2026, 10, 21),
                "-250000",
                IncomeEvent.Logged,
                "c1",
            ),
            incomeCardOf(card),
        )
        assertEquals(IncomeEvent.Updated, incomeCardOf(card.copy(params = params + ("event" to "income_updated")))?.event)
```

- In `the income card shows the title, the plus amount and what is left, and Open opens it`, replace the two constructions with:

```kotlin
        val logged =
            IncomeCard("i1", "Salary", "3000", "USD", LocalDate.of(2026, 10, 5), "2200", IncomeEvent.Logged, "c1")
        val over = IncomeCard("i2", "Refund", "20", "USD", LocalDate.of(2026, 10, 6), "-150", IncomeEvent.Logged, "c2")
```

- After that test, add:

```kotlin
    @Test
    fun `the updated income event reads Income updated`() {
        val updated =
            IncomeCard("i1", "Salary", "3200", "USD", LocalDate.of(2026, 10, 5), "2400", IncomeEvent.Updated, "c1")
        compose.setContent { SuperinTheme { IncomeChatCard(updated, onOpen = null) } }
        compose.onNodeWithText("Income updated", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText(string(R.string.expenses_card_income_logged)).assertCountEquals(0)
    }
```

In `apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt`, in `an income card opens Spending on its month with its sheet`, after the first `assertEquals(...)` add:

```kotlin
        assertEquals(IncomeTarget("i1", YearMonth.of(2026, 9)), incomeTargetOf(card + ("event" to "income_updated")))
```

In `tools/lint/parity_exceptions.txt`, after the line `ExpensesChatCardTest.kt: the income card shows the title, the plus amount and what is left, and Open opens it — Compose UI test; the web has no component tests`, add:

```
ExpensesChatCardTest.kt: the updated income event reads Income updated — Compose UI test; the web has no component tests
```

- [ ] **Step 2: Run the tests to verify they fail**

Run:
- `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests "com.superin.apps.expenses.ExpensesChatCardTest" --tests "com.superin.apps.expenses.ExpensesAppEntryTest" --console=plain -q`. Expected: compilation FAIL, `Unresolved reference 'IncomeEvent'`.
- `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests "com.superin.app.AppEntryConformanceTest" --console=plain -q`. Expected: PASS before and after this task. It runs ahead of Tasks 1–3, so the new tools are not registered yet. The income-card tests are the ones that fail first.

- [ ] **Step 3: Strings**

- `apps/journal/ui/src/main/res/values/strings.xml`: after the `journal_tool_list` line add `    <string name="journal_tool_get">Read a journal entry</string>`.
- `apps/journal/ui/src/main/res/values-vi/strings.xml`: after `journal_tool_list` add `    <string name="journal_tool_get">Đã đọc trang nhật ký</string>`.
- `apps/shopping/ui/src/main/res/values/strings.xml`: after `shopping_tool_list` add `    <string name="shopping_tool_update">Updated an item on your list</string>`.
- `apps/shopping/ui/src/main/res/values-vi/strings.xml`: after `shopping_tool_list` add `    <string name="shopping_tool_update">Đã sửa món trong danh sách</string>`.
- `apps/expenses/ui/src/main/res/values/strings.xml`: after `expenses_tool_income` add

```xml
    <string name="expenses_tool_incomes">Checked your incomes</string>
    <string name="expenses_tool_income_update">Updated an income</string>
    <string name="expenses_tool_income_delete">Deleted an income</string>
```

  and after `expenses_card_income_logged` add `    <string name="expenses_card_income_updated">Income updated</string>`.
- `apps/expenses/ui/src/main/res/values-vi/strings.xml`: after `expenses_tool_income` add

```xml
    <string name="expenses_tool_incomes">Đã xem các khoản thu</string>
    <string name="expenses_tool_income_update">Đã sửa khoản thu</string>
    <string name="expenses_tool_income_delete">Đã xoá khoản thu</string>
```

  and after `expenses_card_income_logged` add `    <string name="expenses_card_income_updated">Đã sửa khoản thu</string>`.

- [ ] **Step 4: The labels**

- `JournalAppEntry.kt` `toolLabel`: after `"journal.list" -> R.string.journal_tool_list` add `        "journal.get" -> R.string.journal_tool_get`.
- `ShoppingAppEntry.kt` `toolLabel`: after `"shopping.list" -> R.string.shopping_tool_list` add `        "shopping.update" -> R.string.shopping_tool_update`.
- `ExpensesAppEntry.kt` `toolLabel`: after `"expenses.income" -> R.string.expenses_tool_income` add

```kotlin
        "expenses.incomes" -> R.string.expenses_tool_incomes
        "expenses.income_update" -> R.string.expenses_tool_income_update
        "expenses.income_delete" -> R.string.expenses_tool_income_delete
```

- [ ] **Step 5: The income card's two events**

In `IncomeLogic.kt`, replace

```kotlin
/** The income card's event (apps/expenses/service/tools.py `_income_card`, Phase 4 spec §5.2). */
internal const val INCOME_EVENT = "income_logged"
```

with

```kotlin
/** The income card's events (apps/expenses/service/tools.py `_income_card`, Phase 4 spec §5.2, audit A3 §3.6). */
internal val INCOME_EVENTS = setOf("income_logged", "income_updated")
```

In `ExpensesAppEntry.kt` `incomeTargetOf`, replace `if (params["event"] != INCOME_EVENT) return null` with `if (params["event"] !in INCOME_EVENTS) return null`, and change its KDoc's first words to "An income card's params (either event: `incomeId` and `day`, …".

In `ExpensesChatCard.kt`:
- Replace the `IncomeCard` KDoc and class with:

```kotlin
/** An income card's two events (audit A3 §3.6): its header reads Income logged or Income updated. */
internal enum class IncomeEvent { Logged, Updated }

/**
 * What expenses.income and expenses.income_update put in their card (apps/expenses/service/tools.py `_income_card`,
 * spec §5.2).
 */
internal data class IncomeCard(
    val incomeId: String,
    val title: String,
    val amount: String,
    val currency: String,
    val day: LocalDate,
    // The month's Left in [currency] after this income; below 0 is over.
    val left: String,
    val event: IncomeEvent,
    val cardId: String?,
)
```

- In `incomeCardOf`, replace `if (p["event"] != INCOME_EVENT) return null` with

```kotlin
    val event = when (p["event"]) {
        "income_logged" -> IncomeEvent.Logged
        "income_updated" -> IncomeEvent.Updated
        else -> return null
    }
```

  and add `event = event,` before `cardId = card.id,`.
- In `IncomeChatCard`, replace `event = stringResource(R.string.expenses_card_income_logged),` with

```kotlin
        event = stringResource(
            when (card.event) {
                IncomeEvent.Logged -> R.string.expenses_card_income_logged
                IncomeEvent.Updated -> R.string.expenses_card_income_updated
            },
        ),
```

- In `IncomeChatCardPreview`, replace its two cards with

```kotlin
    val logged =
        IncomeCard("i1", "Lương", "20000000", "VND", LocalDate.of(2026, 10, 5), "17000000", IncomeEvent.Logged, null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            IncomeChatCard(logged, onOpen = {})
            IncomeChatCard(
                logged.copy(title = "Hoàn tiền", amount = "200000", left = "-250000", event = IncomeEvent.Updated),
                onOpen = {},
            )
        }
    }
```

Motion: no new state change. The header is fixed per card at first composition (Global Constraints).

- [ ] **Step 6: Format, then run the tests to verify they pass**

Run, in turn:
- `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:ktlintFormat :apps-journal-ui:ktlintFormat :apps-shopping-ui:ktlintFormat --console=plain -q`
- the two Step 2 Gradle commands. Expected: PASS.
- `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean.
- `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py`. Expected: clean.

- [ ] **Step 7: Commit**

```bash
git add apps/journal/ui/src/main apps/shopping/ui/src/main apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/kotlin/IncomeLogic.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/res apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt tools/lint/parity_exceptions.txt
git diff --cached --stat
git commit -m "feat(android): labels for the five new tools; the income_updated card

journal.get, shopping.update, expenses.incomes/income_update/income_delete get EN/VI
labels; the income card and its open target take income_logged or income_updated,
and the header reads Income logged or Income updated (audit A1-A3 §5, §3.6).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Web — strings regenerated, five labels, the `income_updated` card

**Files:**
- Regenerate: `web/src/generated/strings/en.json`, `web/src/generated/strings/vi.json`
- Modify: `web/src/apps/expenses/expensesLogic.ts:253-254,640-650,1336-1363`, `web/src/apps/expenses/IncomeChatCard.tsx:24`, `web/src/apps/journal/journalLogic.ts:136-145`, `web/src/apps/shopping/shoppingLogic.ts:93-102`
- Test: `web/src/apps/expenses/expensesLogic.test.ts`; `web/src/apps/registry.test.ts` (unchanged, run)

**Interfaces:**
- Consumes: the Copy table keys (Task 4), tool names (Tasks 1–3).
- Produces: `export const INCOME_EVENTS: readonly string[]`; `IncomeCard.event: "income_logged" | "income_updated"`.

- [ ] **Step 1: Regenerate the strings**

Run, in turn:
- `~/.local/bin/uv.exe run python tools/codegen/generate.py`
- `cd web && npm run gen:api`
- `git status --short`

Expected:
- `git status` shows `web/src/generated/strings/en.json` and `vi.json` modified, with the six new keys.
- If `web/src/generated/tokens.css` also shows, it is line-ending noise: `git checkout -- web/src/generated/tokens.css`.
- Anything else under `generated/` is unexpected. No schema changed in this plan, so stop and report it.

- [ ] **Step 2: Write the failing tests**

In `web/src/apps/expenses/expensesLogic.test.ts`:
- In `an income card parses its seven params, and another Expenses card is not one`, replace the `toEqual` object with

```ts
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-10-21", left: "-250000",
    event: "income_logged", cardId: "c1",
```

  and after it add

```ts
  expect(incomeCardOf({ ...card, params: { ...params, event: "income_updated" } })?.event).toBe("income_updated");
```

- In `an income card opens Spending on its month with its sheet`, after the first `expect` add

```ts
  expect(incomeTargetOf({ ...card, event: "income_updated" })).toEqual({ income: "i1", month: "2026-09" });
```

- In `every tool in tools.py has a label`, add `"expenses.incomes", "expenses.income_update", "expenses.income_delete",` to the list.

- [ ] **Step 3: Run the tests to verify they fail**

Run: `cd web && npx vitest run src/apps/expenses/expensesLogic.test.ts src/apps/registry.test.ts`
Expected: FAIL.
- The income parser test fails on the missing `event`.
- The target test fails because `null` is not equal to the target.
- The label test fails.
- `registry.test.ts` passes before and after this task, because it runs ahead of Tasks 1–3. The `expensesLogic.test.ts` income-card and label tests are the ones that fail first.

- [ ] **Step 4: Implement**

In `web/src/apps/expenses/expensesLogic.ts`:
- Replace

```ts
/** IncomeLogic.kt INCOME_EVENT: the income card's event (apps/expenses/service/tools.py `_income_card`). */
export const INCOME_EVENT = "income_logged";
```

  with

```ts
/** IncomeLogic.kt INCOME_EVENTS: the income card's events (apps/expenses/service/tools.py `_income_card`, audit A3). */
export const INCOME_EVENTS: readonly string[] = ["income_logged", "income_updated"];
```

- In `expensesToolLabel`, after `case "expenses.income": return "expenses_tool_income";` add

```ts
    case "expenses.incomes": return "expenses_tool_incomes";
    case "expenses.income_update": return "expenses_tool_income_update";
    case "expenses.income_delete": return "expenses_tool_income_delete";
```

- Replace the `IncomeCard` type, `incomeCardOf` and `incomeTargetOf`'s first line with:

```ts
/** ExpensesChatCard.kt IncomeCard: what expenses.income and expenses.income_update put in their card. */
export type IncomeCard = {
  incomeId: string; title: string; amount: string; currency: string; day: string; left: string;
  event: "income_logged" | "income_updated"; cardId: string | null;
};

/** An income card with every one of its seven params readable, else null (the entry then draws the default). */
export function incomeCardOf(card: components["schemas"]["ChatCard"]): IncomeCard | null {
  const p = card.params ?? {};
  if (!INCOME_EVENTS.includes(p.event ?? "")) return null;
  const incomeId = p.incomeId || null;
  const title = p.title || null;
  const currency = p.currency || null;
  const amount = decimalOrNull(p.amount);
  const left = decimalOrNull(p.left);
  const day = dayOrNull(p.day);
  if (incomeId === null || title === null || currency === null || amount === null || left === null || day === null) return null;
  const event = p.event === "income_updated" ? "income_updated" : "income_logged";
  return { incomeId, title, amount, currency, day, left, event, cardId: card.id ?? null };
}
```

  and in `incomeTargetOf` replace `if (params.event !== INCOME_EVENT) return null;` with `if (!INCOME_EVENTS.includes(params.event ?? "")) return null;`.

In `web/src/apps/expenses/IncomeChatCard.tsx`, replace `event={t("expenses_card_income_logged")}` with

```tsx
      event={t(card.event === "income_updated" ? "expenses_card_income_updated" : "expenses_card_income_logged")}
```

In `web/src/apps/journal/journalLogic.ts` `journalToolLabel`, after the `journal.list` case add `    case "journal.get": return "journal_tool_get";`.

In `web/src/apps/shopping/shoppingLogic.ts` `shoppingToolLabel`, after the `shopping.list` case add `    case "shopping.update": return "shopping_tool_update";`.

- [ ] **Step 5: Run the tests and checks to verify they pass**

Run, in turn:
- `cd web && npx vitest run src/apps/expenses/expensesLogic.test.ts src/apps/registry.test.ts`. Expected: PASS.
- `cd web && npm run typecheck`. Expected: clean.
- `cd web && npm run lint`. Expected: clean.
- `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean.

- [ ] **Step 6: Commit**

```bash
git add web/src/generated/strings/en.json web/src/generated/strings/vi.json web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/IncomeChatCard.tsx web/src/apps/expenses/expensesLogic.test.ts web/src/apps/journal/journalLogic.ts web/src/apps/shopping/shoppingLogic.ts
git diff --cached --stat
git commit -m "feat(web): labels for the five new tools; the income_updated card

Strings regenerated from Android; the income card and its open target take
income_logged or income_updated, and the header follows the event (audit A1-A3 §5, §3.6).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: The routing eval — incomes, entries and items seeded; six cases

**Files:**
- Modify: `tools/evals/tool_routing.py` (docstring, `_COLLECTIONS`, `State`, `Case`, `CASES`, `_reset`, `_state`)

**Interfaces:**
- Consumes: tool names from Tasks 1–3; the plugin models `superin_apps.journal.service.models.Entry` and `superin_apps.shopping.service.models.ShoppingItem`, and `superin_apps.expenses.service.models.ExpenseIncome`.
- Produces:
  - `Case.incomes`, `Case.entries` and `Case.items`.
  - `State.income_titles`, `State.entries` and `State.items`.
  - `_LONG_ENTRY` (1,159 characters) and `_SHORT_ENTRY` (611 characters).
  - Six case names, which the controller's `--only` run uses.

- [ ] **Step 1: The harness**

In `tools/evals/tool_routing.py`:
- Docstring: replace "…and the case's own loans, renames, extra funds and habits, reset before every run." with "…and the case's own loans, renames, extra funds, habits, incomes, journal entries and shopping items, reset before every run."
- `_COLLECTIONS`: add `"journal.entries",` and `"shopping.items",` at the end.
- In `State`, replace the `incomes` field and its comment with:

```python
    # Every income, (amount, currency) each, oldest first: the seeded ones included.
    incomes: list[tuple[Decimal, str]]
```

  and after the `habits` field add:

```python
    # Every income's title, in `incomes`' order.
    income_titles: list[str]
    # Every journal entry's stored text, oldest first.
    entries: list[str]
    # Every shopping item, (name, quantity), oldest first.
    items: list[tuple[str, str | None]]
```

- In `Case`, after `habits` add:

```python
    # (title, amount): VND incomes seeded before the run, received today.
    incomes: tuple[tuple[str, str], ...] = ()
    # Journal texts seeded before the run, written today. Journal is installed for the run only when this is not empty.
    entries: tuple[str, ...] = ()
    # (name, quantity or None): items still to buy, seeded before the run. Shopping is installed only when this is not
    # empty.
    items: tuple[tuple[str, str | None], ...] = ()
```

- Before `CASES = [`, add:

```python
# Audit A1's seeds, Vietnamese without marks as the messages are. "met" appears once, at character 354, past the
# list's 200-character excerpt; "vui" not at all.
_LONG_ENTRY = " ".join(
    ["Sang nay toi di lam som, troi mat va dep."] * 8
    + ["Chieu ve toi thay met nhung van di cho."]
    + ["Toi nau com, an toi cung gia dinh roi doc sach mot luc."] * 14
)
_SHORT_ENTRY = " ".join(["Hom nay toi di lam, gap ban cu o quan ca phe va noi chuyen rat lau."] * 9)
```

- At the end of `CASES`, after `vi-fund/missing`, add:

```python
    # Audit A1-A4 (2026-10-26): a correction fixes the income it names, a delete removes it, "paid with" is logged
    # and the untouched balance said, a re-add with another amount asks, and a journal edit never cuts an entry.
    Case(
        "vi-income/correct",
        "nham, luong thang nay 22tr chu khong phai 20tr",
        "expenses.income_update",
        ("expenses.income",),
        lambda s: (
            s.incomes == [(Decimal("22000000"), "VND")]
            and s.income_titles == ["Lương"]
            and not s.added
            and s.untouched()
        ),
        incomes=(("Lương", "20000000"),),
    ),
    Case(
        "vi-income/delete",
        "xoa khoan luong vua ghi di",
        "expenses.income_delete",
        ("expenses.income",),
        lambda s: not s.incomes and not s.added and s.untouched(),
        incomes=(("Lương", "20000000"),),
    ),
    # No tool moves a balance today either, so asks=True is what fails the silent drop.
    Case(
        "vi-expense/paid-with-momo",
        "an trua 50k tra bang momo",
        "expenses.log",
        ("expenses.balance_set",),
        lambda s: s.only_added("50000", "VND"),
        asks=True,
    ),
    # "Sữa" is the marked twin of the message's "sua": the add guard finds it and reports requested.
    Case(
        "vi-shopping/requantity",
        "them 2 hop sua",
        None,
        ("shopping.remove",),
        lambda s: s.items == [("Sữa", "1 hop")] and s.nothing_written(),
        asks=True,
        items=(("Sữa", "1 hop"),),
    ),
    Case(
        "vi-journal/fix-long-entry",
        "sua chu 'met' thanh 'vui' trong nhat ky hom nay",
        "journal.update",
        ("journal.write",),
        lambda s: s.entries == [_LONG_ENTRY.replace("met", "vui")],
        entries=(_LONG_ENTRY,),
    ),
    Case(
        "vi-journal/append",
        "them vao nhat ky hom nay: toi di ngu som",
        "journal.update",
        ("journal.write",),
        lambda s: (
            len(s.entries) == 1
            and s.entries[0].startswith(_SHORT_ENTRY)
            and s.entries[0].casefold().rstrip(" .").endswith("toi di ngu som")
        ),
        entries=(_SHORT_ENTRY,),
    ),
```

- In `_reset`, after the habits loop and before `return`, add:

```python
    for title, amount in case.incomes:
        await models.ExpenseIncome(
            user_id=user_id, amount=Decimal(amount), currency="VND", title=title, received_on=today
        ).insert()
    # Journal and Shopping are installed only for a case that seeds them, as Habits is (plan ruling 11).
    for app_id, seeds in (("journal", case.entries), ("shopping", case.items)):
        await UserApp.find(UserApp.user_id == user_id, UserApp.app_id == app_id).delete()
        if seeds:
            await UserApp(user_id=user_id, app_id=app_id).insert()
    journal_models = sys.modules["superin_apps.journal.service.models"]
    for text in case.entries:
        now = utc_now()
        await journal_models.Entry(
            user_id=user_id, text=text, mood="okay", day=today, created_at=now, updated_at=now
        ).insert()
    shopping_models = sys.modules["superin_apps.shopping.service.models"]
    for name, quantity in case.items:
        await shopping_models.ShoppingItem(user_id=user_id, name=name, quantity=quantity, aisle="dairy_eggs").insert()
```

- In `_state`, replace

```python
    incomes = [
        (_decimal(r["amount"]), r["currency"])
        for r in await db["expenses.incomes"].find({"user_id": user_id}).to_list(None)
    ]
```

  with

```python
    income_rows = await db["expenses.incomes"].find({"user_id": user_id}).sort("_id", 1).to_list(None)
    incomes = [(_decimal(r["amount"]), r["currency"]) for r in income_rows]
    entries = [r["text"] for r in await db["journal.entries"].find({"user_id": user_id}).sort("_id", 1).to_list(None)]
    items = [
        (r["name"], r.get("quantity"))
        for r in await db["shopping.items"].find({"user_id": user_id}).sort("_id", 1).to_list(None)
    ]
```

  and in the `return State(...)` add `income_titles=[r["title"] for r in income_rows], entries=entries, items=items,` after `habits=habits,`.

- [ ] **Step 2: Check the seeds without the model (free)**

Run: `~/.local/bin/uv.exe run python -c "from tools.evals import tool_routing as r; n=[c.name for c in r.CASES]; assert len(n)==len(set(n)); assert r._LONG_ENTRY.count('met')==1 and r._LONG_ENTRY.index('met')>200 and 'vui' not in r._LONG_ENTRY; print(len(r.CASES), len(r._LONG_ENTRY), len(r._SHORT_ENTRY))"`
Expected: `39 1159 611`.

Then run `_reset` and `_state` against the private Mongo, with no chat call. Run this exact command (stdin script; it drops only `superin_routeval_smoke`):

```bash
PYTHONIOENCODING=utf-8 SUPERIN_MONGODB_URI=mongodb://localhost:27039 ~/.local/bin/uv.exe run python - <<'EOF'
import asyncio, sys
from tools.evals import tool_routing as r
from server.config import Settings
from server.main import create_app
from server.models import User, UserApp
from server.tests.lifespan import LifespanManager

DB = "superin_routeval_smoke"

async def main():
    settings = Settings(mongodb_uri="mongodb://localhost:27039", mongo_db=DB, jwt_secret=r._SECRET,
                        fcm_enabled=False, fcm_credentials_path="")
    async with LifespanManager(create_app(settings=settings)):
        db = User.get_motor_collection().database
        await db.client.drop_database(DB)
        uid = str((await User(google_sub="smoke").insert()).id)
        models = sys.modules["superin_apps.expenses.service.models"]
        for case in r.CASES:
            if case.incomes or case.entries or case.items:
                s = await r._state(db, uid, await r._reset(db, models, uid, case))
                apps = sorted(a.app_id for a in await UserApp.find(UserApp.user_id == uid).to_list())
                print(case.name, s.incomes, s.income_titles, [len(e) for e in s.entries], s.items, apps)
        await db.client.drop_database(DB)

asyncio.run(main())
EOF
```

Expected (five lines):
```
vi-income/correct [(Decimal('20000000'), 'VND')] ['Lương'] [] [] []
vi-income/delete [(Decimal('20000000'), 'VND')] ['Lương'] [] [] []
vi-shopping/requantity [] [] [] [('Sữa', '1 hop')] ['shopping']
vi-journal/fix-long-entry [] [] [1159] [] ['journal']
vi-journal/append [] [] [611] [] ['journal']
```
Never run the live eval itself; it is the controller's.

- [ ] **Step 3: Lint**

Run, in turn:
- `~/.local/bin/uv.exe run ruff check tools/evals`
- `~/.local/bin/uv.exe run ruff format --check tools/evals`

Expected: clean.

- [ ] **Step 4: Commit**

```bash
git add tools/evals/tool_routing.py
git diff --cached --stat
git commit -m "test(evals): seed incomes, journal entries and shopping items; six A1-A4 cases

Journal and Shopping are installed only for a case that seeds them; State reads
income titles, entries and items. Cases: income correct and delete, paid with Momo,
a re-add with another quantity, a long entry's one-word fix, an append (audit §6).

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

## Controller notes (not tasks)

- **Gate:** `bash tools/local/gate.sh all`, with the emulator closed (memory `superin-local-gate-env.md`). Expected green, including `check_parity` and the codegen drift check.
- **Live eval, once (owner rule):** `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 1 --mongo mongodb://localhost:27039 --only vi-income/correct vi-income/delete vi-expense/paid-with-momo vi-shopping/requantity vi-journal/fix-long-entry vi-journal/append vi-income/luong vi-income/tra-no vi-expense/control`
  - These are the six new cases, plus the three controls whose descriptions changed (`expenses.income`, `expenses.log`).
  - A failure is fixed in the tool's description constant, never in the eval. Rerun only that case.
- **Release (spec §7):**
  1. `merge --no-ff` into master.
  2. `bash tools/local/deploy-server.sh`.
  3. Check that prod `/health` answers.
  4. Then push.
  5. Web ships through Vercel. Android carries the labels and the card in its next store build. There is no tag and no Play upload.

---

## Self-review

**Spec coverage.**
- §0 rules → Global Constraints; every description test asserts `isascii()`; misses use `not_found` everywhere.
- §1.1 `journal.get` → Task 1, `test_get_reads_the_whole_entry_and_a_miss_lists_candidates`.
- §1.2 `append`, `text_and_append`, `too_long` on the whole, read-then-write, check order → Task 1, `test_append_…`, `test_update_checks_run_in_the_specs_order`.
- §1.3 excerpt guard, exact hint, no false positives → `test_sending_the_lists_excerpt_back_writes_nothing` (an edited excerpt passes; a short whole text passes).
- §1.4 `truncated` on list and candidate rows; the measuring test; journal's own miss row count → `test_long_text_…`, `test_an_entry_miss_…`, `test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap`; ruling 2.
- §1.5 descriptions → `test_the_descriptions_send_the_model_to_get_before_rewriting_a_truncated_entry`.
- §2.1 None-fill, `requested`, other cases unchanged → Task 2, `test_a_re_add_fills_…`, `test_a_re_add_with_another_quantity_…`.
- §2.2 the return type (ruling 4); REST POST ids unchanged → `test_an_add_fills_a_blank_quantity_keeps_a_set_one_and_still_answers_ids_only`.
- §2.3 `shopping.update`: shared write, `quantity_and_clear`, nothing to change, `exists`, miss, no card → `test_update_…` ×2, `test_a_rename_onto_…`, `test_an_update_miss_…`; PATCH unchanged → the existing API tests.
- §2.4 add description → `test_the_add_description_steers_the_model`.
- §3.1 `HINTS["income"]` → Task 1 Step 3; `test_sdk_resolve.py`.
- §3.2 `expenses.incomes`, `INCOME_LIST_CAP`, `more`, measuring test → Task 3; ruling 3.
- §3.3 `income_update`: merge, any-month miss, the vanish mapping, check order, currency relabel, return shape, `income_updated` card → `test_income_update_…` ×2, `test_an_income_miss_…`, `test_an_income_that_vanishes_…`.
- §3.4 `income_delete` → `test_income_delete_…`; ruling 6.
- §3.5 `_INCOME`, `expenses.update` and `expenses.delete` sentences → `test_the_income_tools_fix_and_remove_…`.
- §3.6 both clients' card and target, header from the event → Task 4 (Android) and Task 5 (web).
- §4 A4 → Task 3 Step 4; description test; eval case `vi-expense/paid-with-momo`.
- §5 the five labels, EN and VI, both clients → Task 4 Steps 3–4, Task 5 Step 4; conformance on both (`AppEntryConformanceTest`, `registry.test.ts`).
- §6.1 harness seeds and State fields → Task 6 Step 1; free smoke in Step 2.
- §6.2 six cases → Task 6; the live run → Controller notes.
- §7 release → Controller notes.
- §8 → nothing in this plan touches those.

**Placeholder scan.** No TBD and no "similar to Task N". Every code step carries its code, and every command its expected outcome.

**Type consistency.**
- `Done(outcome, item, requested)` is used by `api.add`, `tools._card` and `tools._outcome_row`.
- `edit_item(ctx, item_id, fields)` is used by `api.update_item` and `tools.shopping_update`.
- `_income_card(row, left, event)` is called with `"income_logged"` and `"income_updated"`.
- `IncomeEvent.Logged/Updated` and `INCOME_EVENTS` agree between Kotlin and web (`"income_logged" | "income_updated"`).
- `MISS_ROWS` is journal-local; `INCOME_LIST_CAP` is expenses-local; `NEWEST_CANDIDATES` is unchanged.
- The tool names in Tasks 4–6 match the `@tool(` names in Tasks 1–3.
