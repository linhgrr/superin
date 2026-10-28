# Range and sum reads Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The agent answers "this week / a trip / the biggest / how was my month / how many times / longest streak"
from server-side counts and sums over every matching row, never from a page it adds up itself.

**Architecture:** A shared inclusive day range in the SDK; `expenses.list`, `expenses.summary` and `journal.list`
take it and answer totals computed with Mongo `$group` (or a capped Python scan when `q` filters); Habits gains a
read-only `habits.stats` and `best`/`total` on its list rows.

**Tech Stack:** FastAPI + Beanie/Mongo, pydantic-ai tools via `server.sdk.tool`, pytest; Android Compose strings;
Next.js web labels; DeepSeek routing eval.

**Spec:** `docs/superpowers/specs/2026-10-28-range-reads-design.md` (owner approved the design 2026-10-28).

## Global Constraints

- Tools return dicts and never raise; every error is `{"error": code, ...}`.
- Tool descriptions are ASCII only and list every outcome (tool description standard: when to use, id source,
  formats, miss -> candidates).
- New read tools are `read_only=True` (otherwise they become sequential barriers).
- No regex or word list over user text, no if/else that judges for the model (owner rule).
- A tool result must stay under dispatch's 8,000 characters (`server/agent/dispatch.py`).
- Money is `Decimal`; sums are exact (`$sum` over Decimal128); amounts serialize as decimal strings.
- Python runs via `~/.local/bin/uv.exe run ...`; tests need a private Mongo (see `tools/local/gate.sh` / existing
  conftest); run only the touched test files while coding.
- Commit trailer: `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Never commit
  `app-marketing-context.md` or `docs/superpowers/plans/2a-task*-report.md`.

---

### Task 1: Shared day range in the SDK

**Files:**
- Create: `server/sdk/ranges.py`
- Modify: `server/sdk/__init__.py` (export)
- Test: `server/tests/test_sdk_ranges.py` (or the folder where other `server/sdk` tests live)

**Interfaces — Produces:**
```python
MAX_RANGE_DAYS = 366
RANGE: str  # ASCII description fragment:
# " from_day and to_day (YYYY-MM-DD) give a span of days, both included, at most 366 days; to_day defaults to today."
def day_range(today: date, from_day: date | None, to_day: date | None) -> tuple[date, date] | dict
    # -> (start, end_exclusive) or {"error": "invalid_range", "reason": ...}
    # reasons (exact): "from_day is required with to_day", "from_day is after to_day", "longer than 366 days; split it"
    # precondition: callers only call it when from_day or to_day is given
def one_period(*given: object) -> dict | None
    # more than one non-None -> {"error": "invalid_range", "reason": "give month, day or from_day/to_day, not more than one"}
    # callers pass (month, day, from_day or to_day)
def span(start: date, end: date) -> dict  # {"from_day": start.isoformat(), "to_day": (end - 1 day).isoformat()}
```

- [ ] Tests: default to_day = today; to_day alone refused; from after to refused; exactly 366 days ok, 367 refused;
  `one_period` with 0/1/2 given; `span` inclusive end.
- [ ] Implement, run tests, commit `feat(sdk): a shared inclusive day range for reads`.

### Task 2: `expenses.list` over a range, sorted, with total and sums

**Files:** `apps/expenses/service/tools.py`, `apps/expenses/tests/test_expenses_tools.py` (+ any test asserting the
old list shape; `grep -rn "expenses_list\|expenses.list" apps tools server`).

Spec §2.1 is the requirement. Notes:
- Parameters added: `from_day: date | None`, `to_day: date | None`, `currency: Currency | None`,
  `sort: Literal["newest", "amount"] = "newest"`.
- Always answers `{from_day, to_day, expenses, total, sums}`; `sums` = `[{"currency", "amount"}]` sorted by code,
  amount as a decimal string as the rows serialize money.
- Without q: rows `find(*clauses).sort(...)` + limit; `total` = count of the same clauses; `sums` from
  `find(*clauses).aggregate([{"$group": {"_id": "$currency", "amount": {"$sum": "$amount"}}}])` (see
  `ledger.totals` for the pattern and the Decimal128 note).
- With q: read the period newest first up to `SCAN_CAP = 5000` (replacing `SEARCH_READ` here), filter with
  `matches`, then sort the filtered rows for `sort="amount"` in Python; `complete: False` only when the read hit the
  cap. Miss: `_expense_miss(ctx, hint=SEARCH_MISS)` as today.
- `sort="amount"`: `.sort("-amount", "-spent_on", "-_id")`.
- Description: rewrite to cover every parameter and outcome (spec §2.1 sentence), ASCII.
- [ ] Tests: a range of 3 days with 60 rows, limit 20 -> 20 rows, total 60, sums exact over all 60; two currencies
  -> two sums; sort=amount puts the largest first; currency filter; q + range sums only the matches; q miss
  -> not_found; month and from_day together -> invalid_range; to_day alone -> invalid_range; month default still
  this month and answers the new shape.
- [ ] Fix every existing test that read the old bare-list / `{matches,total}` shape.
- [ ] Commit `feat(expenses): list over a day range with total, sums and sort`.

### Task 3: `expenses.summary` over a range

**Files:** `apps/expenses/service/ledger.py`, `apps/expenses/service/tools.py`, tests.

Spec §2.2. Notes:
- `totals_between(ctx, start, end, *, budgeted=False)`; `totals(ctx, month, ...)` becomes a call to it.
- `month_totals(ctx, start, end) -> list[dict]` with one `$group` on
  `{"currency": "$currency", "month": {"$dateToString": {"format": "%Y-%m", "date": "$spent_on"}}}`; included only
  when `start` and `end - 1 day` are in different months.
- `income` from `income_totals(ctx, start, end)` -> `[{"currency", "amount"}]` sorted by code.
- With month/no period: the result is byte-for-byte as today. `one_period(month, from_day or to_day)`.
- Description: add the range sentence and "with from_day/to_day there is no figures or previous period; for 'how
  much is left this month' use month".
- [ ] Tests: range over two months gives months rows and exact totals; one-month range has no `months`; income
  summed; month path unchanged (existing tests pass); invalid ranges.
- [ ] Commit `feat(expenses): summary over a day range with income and months`.

### Task 4: `journal.list` over a range with total and moods

**Files:** `apps/journal/service/tools.py`, `apps/journal/service/entries.py`, `apps/journal/tests/test_journal_tools.py`.

Spec §3. Notes:
- Answers `{from_day, to_day, entries, total, moods, days_written}` always (with q and no period, the span is the
  12-month search span).
- Without q: `total` = count; `moods` from `$group` on `$mood`, every key of `Mood` present (0 default);
  `days_written` = `len(distinct("day"))` or a `$group` on `$day` count. Rows as today, limit cap 20.
- With q: read up to `SCAN_CAP = 1000` (replaces `SEARCH_READ` 400), filter, count from the filtered list,
  `complete: False` when capped.
- Check the 8,000-character budget: 20 rows at the 200-char excerpt plus the envelope must fit; if a test of 20
  rows at the cap shows it does not, lower the cap and say so in the description.
- [ ] Tests: 30 entries over 2 weeks with moods, range of one week -> total/moods/days_written exact while rows <=
  limit; two entries on one day count one day_written; q + range; q miss; month + from_day refused; default month
  answers new shape.
- [ ] Commit `feat(journal): list over a day range with total and mood counts`.

### Task 5: Habits `best`/`total` on list rows and `habits.stats`

**Files:** `apps/habits/service/tools.py`, `apps/habits/service/streaks.py` (a helper if needed),
`apps/habits/tests/` (new `test_habits_stats.py`), `apps/habits/ui/src/main/kotlin/HabitsAppEntry.kt`,
`apps/habits/ui/src/main/res/values/strings.xml`, `values-vi/strings.xml`, web habits label switch
(`web/src/apps/habits/habitsLogic.ts`) and its i18n strings.

Spec §4. Notes:
- `habits.list` rows: summary dump `| {"best": habit.best, "total": habit.total}`.
- `habits.stats(habit_id, from_day=None, to_day=None)`, `read_only=True`. Default range: today-29 .. today.
  Read every check-in of the habit once; `runs(days, habit.pauses)` gives fresh best/total; count days in range;
  `paused_days` = days in range with `paused_on(habit.pauses, d)` true; `months` = counts per YYYY-MM inside the
  range (oldest first, months with 0 included); `days` only when the range is at most 92 days;
  `tracked_from` = created_at on the user's clock.
- Errors: `timezone_unknown`, `invalid_range`, `_miss(ctx)`.
- `_RENAME` / `habits.list` description: mention habits.stats for counts over a period and the longest run.
- Labels: EN "Looked at a habit's history", VI "Đã xem lịch sử thói quen" (key `habits_tool_stats`; web key alike).
- [ ] Tests: count in range; paused days; best recomputed when a pause bridges a gap added after the last
  check-in; days omitted past 92 days; months with zeros; bad id -> not_found candidates; invalid range.
- [ ] Android: run `:apps-habits-ui` unit tests via gradle-locked.sh; web: `npm test -- habits` in `web/`.
- [ ] Commit `feat(habits): habits.stats and best/total on list rows`.

### Task 6: Evals

**Files:** `tools/evals/tool_routing.py`.

Spec §5. Notes:
- `State.reply: str` (final assistant text) and `State.calls: list[tuple[str, dict]]` (every tool call, in order).
- Journal seeds: `entries` items may be `(text, days_back, mood)`.
- Habit seeds: `checkins: tuple[tuple[str, tuple[int, ...]], ...]` (habit name, days back), with the stored counters
  written as a check-in writes them (reuse the streaks writer).
- `_says_amount(reply, Decimal)`: digits of the reply with `.`/`,`/space grouping removed contain the amount's
  digits, or a "triệu"/"tr" form equals it. `_says_int(reply, n)`: n appears as a whole number.
- The 7 cases of spec §5 table; seeds are relative to the run's today (week starts Monday).
- Run the new cases plus every touched case with `--runs 1 --only ...`; record results in the ledger.
- [ ] Commit `test(evals): range and sum read cases`.
