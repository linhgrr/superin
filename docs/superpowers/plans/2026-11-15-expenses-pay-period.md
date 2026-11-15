# Expenses Pay-Period Month Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** the user's month in Expenses runs from a start day they pick (their payday, 1–31) to the day before it next month, everywhere in Expenses.

**Architecture:**
- The `YYYY-MM` key stays on every wire and in storage, but now names the user's month that *starts in* that calendar month.
- One server module, `period.py`, cuts a key into days.
- One per-user row, `expenses.settings`, holds `start_day`; no row means 1.
- Every entry point reads `start_day` once and passes it down.
- Clients learn the current key and the month's days from the server. They only step keys and format labels.

**Tech Stack:**
- Server: Python 3.12, FastAPI, Beanie/Mongo, pytest.
- Android: Kotlin + Compose with Robolectric tests.
- Web: Next.js/React + vitest.

**Spec:** `docs/superpowers/specs/2026-11-15-expenses-pay-period-design.md`. Read it first: section numbers below refer to it.

## Global Constraints

**The key**
- `start_day` is an int from 1 to 31. With no settings row, 1.
- A key's first day is `min(start_day, days in that calendar month)` of that calendar month. Keys are contiguous and never overlap.
- With `start_day == 1`, every number, label and push key must be exactly what it is today. The property tests prove it.

**Data and wire**
- No migration. Budget versions keep `from_month`.
- Strings shown to the user live in `values/` + `values-vi/` (Android) and both clients' message tables. Vietnamese with full diacritics.
- Errors: `AppError("expenses_…")` on REST, `{error, hint?}` dicts in tools. A tool never raises.
- Tool text is ASCII and follows the tool description standard:
  - the name is `app.verb_noun`;
  - the first sentence says what it does and when to pick it over a sibling;
  - formats and bounds are stated;
  - both outcomes are described;
  - `read_only` is accurate.
- LLM judges, not regexes: no code reads the user's words to infer a payday.
- Sheets never stack. Every UI state change animates. Each UI change gets a UX critique of placement, hierarchy and copy.
- Codegen: a model used as both request and response has no defaulted fields. Response-only additions default to `None` when an older server lacks them, following the `ExpenseMonth.funds` comment pattern. This deliberately overrides spec §3's "no defaults" wording (plan review 19).

**Gates and environment** (AGENTS.md; memory `superin-local-gate-env`)
- Gradle runs through `bash /c/dev/gradle-locked.sh`, with `export JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=C:\tmp'` and unsandboxed.
- pytest runs against a private Mongo: `docker run -d --rm --tmpfs /data/db:rw,size=1g --name superin-pp-mongo -p 27041:27017 mongo:7`, with `SUPERIN_MONGODB_URI=mongodb://localhost:27041`.
- While coding, run only the targeted tests. The full gate runs once at the end (owner rule "batch gates").
- Evals: `--runs 1`, touched cases only.

---

## File map

| File | Responsibility |
|---|---|
| `apps/expenses/service/period.py` (new) | the cut rule: pure, imports nothing from Expenses |
| `apps/expenses/service/settings.py` (new) | `read_start_day(ctx)`, `set_start_day(ctx, day)`, `budgets_from(...)` |
| `apps/expenses/service/models.py` | `ExpenseSettings` document, settings I/O models, new `ExpenseMonth`/`MonthNet` fields, `DOCUMENTS` |
| `apps/expenses/app.toml` | `expenses.settings` collection |
| `apps/expenses/service/ledger.py` | totals, budgets maths, figures, month splits, net-worth points, all over periods |
| `apps/expenses/service/goals.py` | `month_gap` by keys |
| `apps/expenses/service/triggers.py` | period month, key suffix |
| `apps/expenses/service/api.py` | optional `month`, new fields, `/settings` |
| `apps/expenses/service/tools.py` | month text, period days in answers, cards, `expenses.month_start_set` |
| `apps/expenses/service/context.py` | `expenses month` line |
| `tools/evals/tool_routing.py` | the period cases |
| `app/.../generated`, `web/openapi.json`, `web/src/generated/api.d.ts` | codegen |
| Android `apps/expenses/ui/src/main/kotlin/*` | view model seeding, the range label, the month-start sheet, rows, cards, assets wording |
| `platform/android/sdk/.../ui/MonthSwitcher.kt`, `web/src/platform/ui/MonthSwitcher.tsx` | optional `label` and `onLabelClick` |
| Web `web/src/apps/expenses/*` | the same as Android |

---

### Task 1: `period.py`, the cut rule

**Files:**
- Create: `apps/expenses/service/period.py`
- Test: `apps/expenses/tests/test_expenses_period.py`

**Interfaces:**
- Produces (all pure):
  - `month_start(month: str, start_day: int) -> date`
  - `period_range(month: str, start_day: int) -> tuple[date, date]` (half-open)
  - `period_of(day: date, start_day: int) -> str`
  - `days_in_period(month: str, start_day: int) -> int`
  - `day_of_period(day: date, start_day: int) -> int` (1-based)
  - `days_left(day: date, start_day: int) -> int` (today included)
  - `previous_month(month: str) -> str`
  - `next_month(month: str) -> str`
  - `key_index(month: str) -> int`, which is year*12 + month - 1

- [ ] **Step 1: Write the failing tests**

```python
import calendar
import sys
from datetime import date, timedelta

import pytest


def period():
    return sys.modules["superin_apps.expenses.service.period"]


@pytest.mark.parametrize(
    ("month", "start_day", "first", "end"),
    [
        ("2026-10", 15, date(2026, 10, 15), date(2026, 11, 15)),
        ("2026-11", 31, date(2026, 11, 30), date(2026, 12, 31)),
        ("2026-12", 31, date(2026, 12, 31), date(2027, 1, 31)),
        ("2027-01", 31, date(2027, 1, 31), date(2027, 2, 28)),
        ("2027-02", 31, date(2027, 2, 28), date(2027, 3, 31)),
        ("2028-02", 30, date(2028, 2, 29), date(2028, 3, 30)),
        ("2027-02", 29, date(2027, 2, 28), date(2027, 3, 29)),
        ("2026-11", 30, date(2026, 11, 30), date(2026, 12, 30)),
        ("2026-12", 1, date(2026, 12, 1), date(2027, 1, 1)),
    ],
)
async def test_the_table(expenses_client, month, start_day, first, end):
    assert period().period_range(month, start_day) == (first, end)


async def test_the_14th_and_the_15th(expenses_client):
    p = period()
    assert p.period_of(date(2026, 11, 14), 15) == "2026-10"
    assert p.period_of(date(2026, 11, 15), 15) == "2026-11"
    assert p.days_left(date(2026, 11, 20), 15) == 25
    assert p.day_of_period(date(2026, 11, 21), 15) == 7


def _days(first: date, last: date):
    d = first
    while d <= last:
        yield d
        d += timedelta(days=1)


async def test_day_one_is_the_calendar_month(expenses_client):
    p = period()
    for d in _days(date(2025, 1, 1), date(2028, 12, 31)):
        key = f"{d:%Y-%m}"
        assert p.period_of(d, 1) == key
        assert p.period_range(key, 1) == (d.replace(day=1), (d.replace(day=28) + timedelta(days=4)).replace(day=1))
        assert p.days_in_period(key, 1) == calendar.monthrange(d.year, d.month)[1]


@pytest.mark.parametrize("start_day", range(1, 32))
async def test_every_day_has_one_key_and_keys_touch(expenses_client, start_day):
    p = period()
    for d in _days(date(2025, 1, 1), date(2028, 12, 31)):
        key = p.period_of(d, start_day)
        first, end = p.period_range(key, start_day)
        assert first <= d < end
        assert f"{first:%Y-%m}" == key  # a key's first day lies in its own calendar month
        assert p.period_range(p.next_month(key), start_day)[0] == end


async def test_key_steps(expenses_client):
    p = period()
    assert p.previous_month("2027-01") == "2026-12"
    assert p.next_month("2026-12") == "2027-01"
    assert p.key_index("2026-11") - p.key_index("2026-10") == 1
```

- [ ] **Step 2: Run it and see it fail.** Run `uv run pytest apps/expenses/tests/test_expenses_period.py -q`. Expected: `KeyError: 'superin_apps.expenses.service.period'`.

- [ ] **Step 3: Write `period.py`**

```python
"""The user's month (pay-period spec §1.1): a YYYY-MM key names the month that starts in that calendar month on the
user's start day, or on its last day when it is shorter. The one place that cuts a month into days; pure."""

import calendar
from datetime import date


def _parts(month: str) -> tuple[int, int]:
    year, mon = map(int, month.split("-"))
    return year, mon


def next_month(month: str) -> str:
    year, mon = _parts(month)
    return f"{year + (mon == 12)}-{mon % 12 + 1:02d}"


def previous_month(month: str) -> str:
    year, mon = _parts(month)
    return f"{year - (mon == 1)}-{(mon - 2) % 12 + 1:02d}"


def key_index(month: str) -> int:
    year, mon = _parts(month)
    return year * 12 + mon - 1


def month_start(month: str, start_day: int) -> date:
    year, mon = _parts(month)
    return date(year, mon, min(start_day, calendar.monthrange(year, mon)[1]))


def period_range(month: str, start_day: int) -> tuple[date, date]:
    """[first day, first day of the next key's month)."""
    return month_start(month, start_day), month_start(next_month(month), start_day)


def period_of(day: date, start_day: int) -> str:
    key = f"{day:%Y-%m}"
    return key if day >= month_start(key, start_day) else previous_month(key)


def days_in_period(month: str, start_day: int) -> int:
    first, end = period_range(month, start_day)
    return (end - first).days


def day_of_period(day: date, start_day: int) -> int:
    return (day - month_start(period_of(day, start_day), start_day)).days + 1


def days_left(day: date, start_day: int) -> int:
    """Days from `day` to the end of its month, `day` included."""
    return (period_range(period_of(day, start_day), start_day)[1] - day).days
```

- [ ] **Step 4: Run the tests and see them pass.** Run `uv run pytest apps/expenses/tests/test_expenses_period.py -q`. Expected: all pass.
- [ ] **Step 5: Commit.** `git add apps/expenses/service/period.py apps/expenses/tests/test_expenses_period.py && git commit -m "feat(expenses): period.py cuts the user's month"`

---

### Task 2: the setting, its store and its REST

**Files:**
- Create: `apps/expenses/service/settings.py`
- Modify:
  - `apps/expenses/service/models.py` (new document and I/O models, `DOCUMENTS`)
  - `apps/expenses/app.toml`
  - `apps/expenses/service/api.py` (two routes)
- Test: `apps/expenses/tests/test_expenses_settings.py`

**Interfaces:**
- Consumes (Task 1): `period_of`, `month_start`, `period_range`, `key_index`.
- Produces:
  - `ExpenseSettings(Document)`, `Settings.name = "expenses.settings"`, with fields `user_id: str`, `start_day: int`, `updated_at: UtcMillis`, and a unique index on `user_id`. Follow the other documents' style in `models.py`.
  - `StartDay = Annotated[int, Field(ge=1, le=31)]`
  - `ExpenseSettingsIn(BaseModel): start_day: StartDay` (request only)
  - `ExpenseSettingsOut(BaseModel): start_day: int`
  - `BudgetFrom(BaseModel): currency: str; from_day: date`
  - `ExpenseSettingsChange(BaseModel)` with fields `start_day: int`, `previous_start_day: int`, `current_month: str | None`, `from_day: date | None`, `to_day: date | None`, `budgets_from: list[BudgetFrom]`. `to_day` is inclusive.
  - In `settings.py`:
    - `async def read_start_day(ctx) -> int`
    - `async def set_start_day(ctx, day: int) -> tuple[int, int]`
    - `def budgets_from(versions: list, start_day: int, today_key: str) -> list[BudgetFrom]`
    - `async def change(ctx, day: int, today: date | None) -> ExpenseSettingsChange`
  - REST: `GET /settings` → `ExpenseSettingsOut`; `PUT /settings?today=` with body `ExpenseSettingsIn` → `ExpenseSettingsChange`.

**Steps:**
- [ ] **Step 1: Write the failing tests** (`ctx(user)` as in `test_expenses_budgets.py`, routes at `/v1/apps/expenses/settings`):
  - `read_start_day` is 1 with no row, and reading writes no row (`await ctx.repo(ExpenseSettings).find().count() == 0`).
  - `set_start_day(c, 15)` returns `(1, 15)`. A second call returns `(15, 15)` and leaves `updated_at` unchanged.
  - `GET` answers `{"start_day": 1}`.
  - `PUT` with `{"start_day": 15}` and `today=2026-11-10` answers:
    - `start_day` 15, `previous_start_day` 1;
    - `current_month` "2026-10", `from_day` "2026-10-15", `to_day` "2026-11-14";
    - `budgets_from` [].
  - The same `PUT` without `today` answers `current_month`, `from_day` and `to_day` as `None`.
  - `PUT` with 0, 32 or `"x"` gives 422.
  - `budgets_from`:
    - A VND version `from_month` "2026-11" with limits, and today 10/11 under day 15 (today's key "2026-10"), gives `[{"currency": "VND", "from_day": "2026-11-15"}]`.
    - A version at "2026-09" (active at today's key) gives `[]`.
    - A tombstone (`limits=None`) later than today's key does not count.
  - `app.toml` lists `expenses.settings`. Read the file and assert the substring.
- [ ] **Step 2: Run it and see it fail.** Run `uv run pytest apps/expenses/tests/test_expenses_settings.py -q`.
- [ ] **Step 3: Implement.** Write `settings.py` as below. In `models.py`, add the document, the models and `DOCUMENTS.append`. Edit `app.toml` (the loader checks the collections against `DOCUMENTS`). Add the routes to `api.py` beside `/categories`.

```python
"""The user's month start day (pay-period spec §1.2): one row per user, 1 when there is none. A read never writes."""

from datetime import date, timedelta

from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, utc_now

from .budgets import active_limits, versions
from .models import BudgetFrom, ExpenseSettings, ExpenseSettingsChange, to_mongo
from .period import key_index, month_start, period_of, period_range

DEFAULT_START_DAY = 1


async def read_start_day(ctx: AppContext) -> int:
    row = await ctx.repo(ExpenseSettings).find_one()
    return row.start_day if row else DEFAULT_START_DAY


async def set_start_day(ctx: AppContext, day: int) -> tuple[int, int]:
    repo = ctx.repo(ExpenseSettings)
    row = await repo.find_one()
    before = row.start_day if row else DEFAULT_START_DAY
    if before == day:
        return before, day
    if row is None:
        try:
            await repo.insert(start_day=day)
            return before, day
        except DuplicateKeyError:  # a second writer inserted first, as budgets.write_limits handles it
            row = await repo.find_one()
    await repo.update(str(row.id), to_mongo({"start_day": day, "updated_at": utc_now()}))
    return before, day


def budgets_from(rows: list, day: int, today_key: str) -> list[BudgetFrom]:
    """Spec §1.3: each currency off at today's key whose budget turns on at a later key, with that key's first day."""
    out = []
    for currency in sorted({r.currency for r in rows}):
        if active_limits(rows, currency, today_key) is not None:
            continue
        later = sorted(
            (r for r in rows if r.currency == currency and r.limits is not None and r.from_month > today_key),
            key=lambda r: key_index(r.from_month),
        )
        if later:
            out.append(BudgetFrom(currency=currency, from_day=month_start(later[0].from_month, day)))
    return out


async def change(ctx: AppContext, day: int, today: date | None) -> ExpenseSettingsChange:
    before, after = await set_start_day(ctx, day)
    if today is None:
        return ExpenseSettingsChange(
            start_day=after, previous_start_day=before, current_month=None, from_day=None, to_day=None, budgets_from=[]
        )
    key = period_of(today, after)
    first, end = period_range(key, after)
    return ExpenseSettingsChange(
        start_day=after,
        previous_start_day=before,
        current_month=key,
        from_day=first,
        to_day=end - timedelta(days=1),
        budgets_from=budgets_from(await versions(ctx), after, key),
    )
```

  Implementation details:
  - Check that `utc_now` and `DuplicateKeyError` are imported the way `budgets.py` imports them, and match it.
  - `updated_at: UtcMillis` follows `ExpenseIncome.created_at`'s pattern.
  - The PUT route calls `_check_today(today)` first.
- [ ] **Step 4: Run the tests and see them pass.** Run `uv run pytest apps/expenses/tests/test_expenses_settings.py apps/expenses/tests/test_expenses_period.py -q`.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses): the month start day setting and /settings"`

**Plan review rulings (Fable, binding; they override the text above):**
- `_check_today` refuses any `today` more than one day from the server's UTC date. The fixed-date cases (10/11 → "2026-10", `budgets_from`) therefore call `settings.change(c, 15, date(2026, 11, 10))` directly. The REST tests send the real UTC today and compute their expectations with `period`.
- Add: the same PUT sent twice answers `previous_start_day == start_day` the second time.

---

### Task 3: ledger maths over periods

**Files:**
- Modify: `apps/expenses/service/ledger.py`, `apps/expenses/service/models.py` (`MonthNet.day`)
- Test: `apps/expenses/tests/test_expenses_budget_math.py`, `test_expenses_assets_math.py`, `test_expenses_income.py`. Update the existing callers' arguments, and add new cases.

**Interfaces:**
- Consumes (Task 1): everything in `period.py`.
- Produces (new signatures; every caller in later tasks uses these):
  - `totals(ctx, month: str, start_day: int, *, budgeted=False)`
  - `month_totals(ctx, start: date, end: date, start_day: int) -> list[dict]`. Each row is `{month, from_day, to_day, currency, total}`; the days are ISO strings, clipped to [start, end − 1 day].
  - `per_day_left(left, currency, today, start_day)`
  - `currency_budgets(month, start_day, keys, current, previous, budget_versions, today, also=())`
  - `month_budgets(ctx, month, start_day, today, also=())`
  - `into_funds(goals, month, start_day)`
  - `figures_of(ctx, month, start_day, *, every=None, goals=None)`
  - `month_ends(today, start_day) -> list[tuple[str, date]]`
  - `net_figures(accounts, history, today, start_day, loans=())`
  - `assets_out(ctx, currency, today, start_day)`
  - `net_worth(ctx, today, start_day)`
  - `MonthNet` gains `day: date | None = None`, the point's date: response-only, older server None.
  - **Removed** from `ledger.py`: `month_range`, `month_of`, `days_in`, `previous_month`. Import `previous_month` from `period` where needed.

**Steps:**
- [ ] **Step 1: Write the new failing tests**
  - `currency_budgets` with start 15, month "2026-11" and today 2026-11-20:
    - `daily_left` = remaining ÷ 25, floored to the unit;
    - `projected` = spent ÷ 6 × 30 is absent on the 20th (day 6), and present on 2026-11-21 (day 7) as spent ÷ 7 × 30;
    - `current` is False for today 2026-11-14 (key 2026-10).
  - `per_day_left(Decimal(250), "VND", date(2026, 11, 20), 15) == 10`.
  - DB tests (`test_expenses_income.py` style, through the REST create):
    - an expense on 2026-11-14 and one on 2026-11-15 under day 15 land in `totals(c, "2026-10", 15)` and `totals(c, "2026-11", 15)` respectively;
    - an income on 2026-11-14 lands in `figures_of(c, "2026-10", 15)`.
  - `month_totals(c, date(2026,10,1), date(2026,12,1), 15)` with expenses on 10/10, 20/10 and 20/11 gives rows:
    - `("2026-09", "2026-10-01", "2026-10-14")`,
    - `("2026-10", "2026-10-15", "2026-11-14")`,
    - `("2026-11", "2026-11-15", "2026-11-30")`,
    each with its total.
  - `month_ends(date(2026,11,20), 15)`: 12 points, the last `("2026-11", 2026-11-20)` and the one before `("2026-10", 2026-11-14)`.
  - `net_figures(...).months[-2].day == date(2026, 11, 14)`.
  - Day-1 regression: the existing tests, with `start_day=1` added at each call, still pass unchanged in their expectations.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement**
  - `totals` reads `period_range`.
  - `_currency_budget`:
    - `current = today is not None and period_of(today, start_day) == month`;
    - `days = days_in_period(month, start_day)`;
    - `elapsed = day_of_period(today, start_day)`;
    - `projecting = current and elapsed >= PACE_FROM_DAY`;
    - `projected = spent / elapsed * days`;
    - `daily_left = per_day_left(remaining, currency, today, start_day)`.
    - The `PACE_FROM_DAY` comment becomes "day 7 of the user's month".
  - `month_budgets` reads the previous key with `previous_month`.
  - `month_totals` groups by `{"currency": "$currency", "day": {"$dateToString": {"format": "%Y-%m-%d", "date": "$spent_on"}}}`, then buckets in Python. It keeps exact Decimal sums (convert each `Decimal128` with `Decimal(str(...))` before adding), sorts by (month, currency), and clips the days to the span.
  - `month_ends`:
    - `months = [period_of(today)]` stepped back 11 times;
    - each point ends at `period_range(m)[1] - 1 day`, except the last, which is today.
    - `net_figures` sets `MonthNet(month=m, day=end, net=...)`.
  - Update the docstrings that say "calendar month".
- [ ] **Step 4: Run the touched modules.** Run `uv run pytest apps/expenses/tests/test_expenses_budget_math.py apps/expenses/tests/test_expenses_assets_math.py apps/expenses/tests/test_expenses_income.py -q`. The callers in `api.py`, `tools.py` and `triggers.py` still pass old arguments until Tasks 4–7. To keep the tree importable at every commit, update every call site in this task to pass `await read_start_day(ctx)` (or `1` in pure test helpers). Tasks 4–7 then add the new behaviour on top.
- [ ] **Step 5: Run the whole Expenses suite** (`uv run pytest apps/expenses/tests -q`) and commit: `git commit -m "feat(expenses): budgets, figures and net worth read the user's month"`

**Plan review rulings (Fable, binding; they override the text above):**
- Every caller of the deleted `month_range` / `month_of` / `days_in` / `previous_month` is mechanically switched in this task: `period_range(m, day)`, `period_of(d, day)` and `period.previous_month`, with `day = await read_start_day(ctx)` read once per entry point.
  - The callers: `api.py:133,141`, `tools.py:270,306,418,485,508,1731,1812` and `triggers.py:72,163`.
  - In `budget_events` the read goes after the timezone and day-window returns, and before `versions`.
  - Parts of the Task 4, 6 and 7 tests may therefore already pass. That is expected.
- `AssetsOut` gains `start_day: int | None = None` (response only), filled by `assets_out`.
- Add the test: under start 15, the suggestion for "2026-11" comes from spending in 15/10–14/11.

---

### Task 4: REST month read

**Files:**
- Modify: `apps/expenses/service/api.py`, `apps/expenses/service/models.py` (`ExpenseMonth`)
- Test: `apps/expenses/tests/test_expenses_api.py`

**Interfaces:**
- Consumes (Tasks 2–3): `read_start_day(ctx)`, the new ledger signatures, `period_of`, `period_range`.
- Produces: `ExpenseMonth` gains response-only fields, each with an `= None` default and the comment "None only from an older server":
  - `month: str | None`
  - `from_day: date | None`
  - `to_day: date | None` (inclusive)
  - `start_day: int | None`
  - `current_month: str | None`

  `GET /expenses` takes `month: MonthQuery | None = None`.

**Steps:**
- [ ] **Step 1: Write the failing tests**
  - `GET /expenses?today=<server's UTC today>` with no month answers `month == current_month` and the calendar bounds under day 1.
  - With no month and no today: 422 `expenses_bad_day`.
  - After `PUT /settings {15}`, `GET ?month=2026-10` answers `from_day 2026-10-15`, `to_day 2026-11-14`, `start_day 15`, and the items of 15/10..14/11 only.
  - `current_month` is null when `today` is absent.
  - `PUT /budgets` and `DELETE /budgets` under day 15 answer budgets of that period. Their wire stays unchanged.
  - `GET /assets?today=`: `months[-1].day == today`.
  - `GET /goals` passes `start_day` through.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement** in `read_month`:

```python
    _check_today(today)
    day = await read_start_day(ctx)
    if month is None:
        if today is None:
            raise AppError("expenses_bad_day", status_code=422)
        month = period_of(today, day)
    start, end = period_range(month, day)
```

  Fill the five new fields, with `to_day = end - timedelta(days=1)` and `current_month = period_of(today, day) if today else None`. Pass `day` to every ledger call. Do the same in `put_budget`, `turn_off_budget`, `read_assets` and `read_goals` (Task 5 changes the goals maths).
- [ ] **Step 4: Run** `uv run pytest apps/expenses/tests/test_expenses_api.py apps/expenses/tests/test_expenses_budgets.py -q`.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses): the month read answers its days and the current month"`

**Plan review rulings (Fable, binding; they override the text above):**
- Drop the `GET /goals` bullet: Task 5 owns goals, and `goals_out`/`goal_out` read the day themselves.
- REST tests send the real UTC `today` (`_check_today`) and compute expected keys with `period`.
- Fill `AssetsOut.start_day` in `read_assets`.

---

### Task 5: funds' pace by the user's month

**Files:**
- Modify: `apps/expenses/service/goals.py` (`month_gap`, `pace`, `overdue_months`, `to_goal_out`, `goals_out`, `goal_out`) and every caller (`api.py`, `tools.py`)
- Test: `apps/expenses/tests/test_expenses_goals.py`

**Interfaces:**
- `month_gap(start, end, start_day) = key_index(period_of(end, start_day)) - key_index(period_of(start, start_day))`
- `pace(target, have, due, today, start_day)`
- `overdue_months(target, have, due, today, start_day)`
- `to_goal_out(row, accounts, today, sums, start_day)`
- `goals_out(ctx, today)` and `goal_out(ctx, row)` read `read_start_day(ctx)` themselves.

**Steps:**
- [ ] **Step 1: Failing tests** (start 15):
  - Due 2026-12-14, seen on 2026-11-20: `months_left == 1`.
  - Due 2026-12-15, seen on 2026-11-20: `months_left == 2`.
  - Due 2026-11-14, seen on 2026-11-20: `overdue_months == 1`.
  - The existing day-1 cases are unchanged.
- [ ] **Step 2: See them fail.**
- [ ] **Step 3: Implement.** Update the docstrings ("months left in the user's months").
- [ ] **Step 4: Run** `uv run pytest apps/expenses/tests/test_expenses_goals.py apps/expenses/tests/test_expenses_fund_spend.py -q`.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses): funds' pace counts the user's months"`

**Plan review rulings (Fable, binding; they override the text above):**
- Replace the weak "due 14/11, seen 20/11 → overdue 1" case, which also passes with calendar code because of `max(1, gap)`. Use: due 2026-10-14, seen 2026-11-15, start 15 → `overdue_months == 2` (calendar gives 1).

---

### Task 6: pushes

**Files:**
- Modify: `apps/expenses/service/triggers.py`
- Test: `apps/expenses/tests/test_expenses_triggers.py`

**Interfaces:**
- `budget_warnings(budgets, today, categories, start_day)` builds the key `budget:{month}{suffix}:{cur}:{cat}:{slot}`, where `suffix = "" if start_day == 1 else f"@{start_day}"` and `month = period_of(today, start_day)`. `dailyLeft` uses `per_day_left(..., start_day)`.
- `budget_events` reads `read_start_day(ctx)` once and only after the cheap early returns. Keep the "nothing is read" property when every type is off: read the day after `on` is known and before `versions`.

**Steps:**
- [ ] **Step 1: Failing tests**
  - With start 15 and today 2026-11-16, a full warning's key is `budget:2026-11@15:VND:food:full`.
  - With start 1, the key is exactly `budget:2026-11:VND:food:full`, as today.
  - `dailyLeft` divides by the period's days left.
  - When every type is off, `budget_events` makes no DB read. Extend the existing test of that property if there is one; otherwise assert that `start_day` is not called by monkeypatching `read_start_day` to raise.
- [ ] **Step 2: See them fail.**
- [ ] **Step 3: Implement.** Change no `LIVE_PUSH_TYPES`.
- [ ] **Step 4: Run** `uv run pytest apps/expenses/tests/test_expenses_triggers.py -q`.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses): budget pushes follow the user's month"`

---

### Task 7: tools and context, the existing ones

**Files:**
- Modify: `apps/expenses/service/tools.py`, `apps/expenses/service/context.py`
- Test: `apps/expenses/tests/test_expenses_tools.py`, `test_expenses_ranges.py`, `test_expenses_context.py`

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces:
  - `_month(ctx, month, start_day) -> str | None`, which is `period_of(_today(ctx), start_day)` by default.
  - Answers:

    | tool | adds |
    |---|---|
    | `expenses.summary` (month form) | `from_day`, `to_day`, `previous_from_day`, `previous_to_day` |
    | `expenses.budget` and `expenses.budget_set` | `from_day`, `to_day` at the top level |
    | `expenses.incomes` | `from_day`, `to_day` |
    | `expenses.budget_off` | `from_day` |
    | `expenses.net_worth` | each currency row `previous_day` (the previous point's date) beside `change_vs_last_month` |

  - Card params:
    - the expense card (`_card`) and the income card (`_income_card`) add `periodFrom` and `periodTo`, inclusive ISO dates of the item's month;
    - `_budget_card` adds `periodFrom` and `periodTo` of the version's current month: of `_month(ctx, None, day)`, or of the `month` argument when set;
    - the net-worth card adds `previousDay`.
  - Context: a first `ContextList("expenses month", "start day; this month key = from..to; last month key = from..to", (line,), "expenses.month_start_set")`. Without a time zone the line is just the start day.

**Steps:**
- [ ] **Step 1: Failing tests** (`test_expenses_tools.py` style, calling the tool functions with a zoned ctx; freeze "today" by the same means the existing month tests use). Under start 15:
  - `expenses.summary()` on 2026-11-20 answers month "2026-11", from 15/11, to 14/12, previous 15/10..14/11.
  - `expenses.list(month="2026-10")` answers `from_day` 2026-10-15 and `to_day` 2026-11-14.
  - `expenses.summary(from_day=2026-10-01, to_day=2026-11-30)` answers `months` with three rows; with `from_day=2026-10-15, to_day=2026-11-14` it answers no `months`.
  - `expenses.log` on 2026-11-14 gives a card with `periodFrom` 2026-10-15 and `periodTo` 2026-11-14.
  - `expenses.income` on 2026-11-14 gives the same period params, and its `left` is the "2026-10" figure.
  - `expenses.budget_off(currency="VND")` answers `from_day`.
  - The context's first line is `15; 2026-11 = 2026-11-15..2026-12-14; 2026-10 = 2026-10-15..2026-11-14`.
  - The day-1 versions of the existing tests are unchanged.
- [ ] **Step 2: See them fail.**
- [ ] **Step 3: Implement.** Description text, copied verbatim:
  - `_MONTH = " month is YYYY-MM: the user's month that starts in that calendar month (their month starts on the day in the expenses month line of 'Your data'); the answer's from_day/to_day are its days. It defaults to the user's current month. When the start day is not 1, say the month's dates in the reply; if the user wants a calendar month, use from_day/to_day."`
  - In `expenses.summary`, replace "touches more than one calendar month, months (the total per month and currency, oldest first)" with "touches more than one of the user's months, months (the total per user month and currency, oldest first, each with its from_day and to_day)".
  - `_BUDGET`'s "It repeats every month" becomes "It repeats every month (the user's month)".
  - In `expenses.list`, "The period is month (YYYY-MM, the default is the user's current month)" becomes "The period is month (YYYY-MM, the user's month; the default is the current one)".
  - Grep `tools.py` for "calendar" and "month" and check every remaining description against spec §4.2.
  - `_summary_between` tests `period_of(start, day) != period_of(end - timedelta(days=1), day)`.
- [ ] **Step 4: Run** `uv run pytest apps/expenses/tests/test_expenses_tools.py apps/expenses/tests/test_expenses_ranges.py apps/expenses/tests/test_expenses_context.py apps/expenses/tests/test_expenses_lists_fit.py -q`. `lists_fit` guards the 8,000-char result cap: the new fields must still fit.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses): tools speak the user's month and carry its days"`

**Plan review rulings (Fable, binding; they override the text above):**
- The three-row `months` test seeds one expense in each of the three periods.
- Drop the net-worth card's `previousDay` param. `_net_worth_card` documents "exactly these 8 params", and its text stays "since last month" (spec §5.2). The tool's answer still carries `previous_day`.

---

### Task 8: the new tool `expenses.month_start_set`

**Files:**
- Modify: `apps/expenses/service/tools.py`
- Test: `apps/expenses/tests/test_expenses_tools.py`, `apps/expenses/tests/test_expenses_chat.py` (registration and schema)

**Interfaces:**
- Consumes: `settings.change(ctx, day, today)` (Task 2).
- Produces: `@tool("expenses.month_start_set", DESCRIPTION)` on `async def expenses_month_start_set(ctx, day: StartDay) -> dict`. It answers `ExpenseSettingsChange` dumped as JSON, plus `changed: bool`; with no time zone it also carries `hint: "timezone unknown, dates not shown"`.

**Steps:**
- [ ] **Step 1: Failing tests**
  - `day=15` on 2026-11-10: `changed` true, `previous_start_day` 1, `current_month` "2026-10", `from_day` 2026-10-15, `to_day` 2026-11-14.
  - The same again: `changed` false.
  - A VND budget `from_month` "2026-11" gives `budgets_from: [{"currency": "VND", "from_day": "2026-11-15"}]`.
  - No time zone: saved, `current_month` None, `hint` present.
  - Through dispatch (`test_expenses_chat.py` has the pattern), `day=0` answers `{"error": "invalid_arguments", ...}` naming `day`.
  - The tool is registered and not `read_only`.
- [ ] **Step 2: See them fail.**
- [ ] **Step 3: Implement.** The description, verbatim, in ASCII:

```python
@tool(
    "expenses.month_start_set",
    "Set the day the user's month starts on, usually their payday ('luong ve ngay 15', 'tinh thang tu ngay 25')."
    " Every month in Expenses then runs from that day to the day before it in the next month: budgets, their warnings"
    " and amount left per day, summaries, figures, funds' pace and net worth. Past months are re-cut the same way;"
    " nothing stored changes, and setting it back restores every number. day is a whole number from 1 to 31; a month"
    " shorter than day starts on its last day, and 1 is the calendar month. For 'the last day of the month' pass 31."
    " Use this only when the user wants their month to start on a day from now on: for one report over some dates use"
    " from_day/to_day on expenses.list or expenses.summary instead. If the user reports money received ('luong ve 20"
    " trieu hom nay'), that is expenses.income, not this tool. Returns start_day, previous_start_day, changed (false"
    " when it already was that day), current_month with its from_day and to_day, and budgets_from: currencies whose"
    " budget now starts on a later day, with that day. Tell the user the new month's dates and any budgets_from. To"
    " undo, call again with previous_start_day.",
)
async def expenses_month_start_set(ctx: AppContext, day: StartDay) -> dict:
    out = (await change(ctx, day, _today(ctx))).model_dump(mode="json")
    out["changed"] = out["start_day"] != out["previous_start_day"]
    if out["current_month"] is None:
        out["hint"] = "timezone unknown, dates not shown"
    return out
```

- [ ] **Step 4: Run** `uv run pytest apps/expenses/tests/test_expenses_tools.py apps/expenses/tests/test_expenses_chat.py -q`.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses): expenses.month_start_set"`

**Plan review rulings (Fable, binding; they override the text above):**
- The dispatch test follows `test_dispatch_rejects_what_rest_rejects` in `test_expenses_tools.py` (`tools().expenses_month_start_set.__tool__`), not `test_expenses_chat.py`. Also add the tool to `test_every_expenses_tool_is_registered`.

---

### Task 9: evals

**Files:**
- Modify: `tools/evals/tool_routing.py`

**Steps:**
- [ ] **Step 1: Add the four cases** of spec §4.4: `vi-period/set`, `vi-period/left`, `en-period/report` and `vi-period/income-not-set`.
  - Follow the file's case structure (`_MONTH_ROWS` seeding at `:476`, the budget seeding at `:1454`).
  - Add a seed step that calls `settings.set_start_day(ctx, 15)` for `vi-period/left`, and fix the eval's "today" as the file does.
  - The expected tool and arguments go in the existing assertion style. For `vi-period/left`, also assert that the reply mentions "15" and "14", if the file supports reply checks; otherwise only the tool.
- [ ] **Step 2: Run** `uv run python tools/evals/tool_routing.py --runs 1 --only vi-period/set vi-period/left en-period/report vi-period/income-not-set vi-income/con-lai`. The CLI's `--only` syntax is in the file's argparse. If DeepSeek answers with a credit or quota error, record "skipped: credits" in the ledger and continue.
- [ ] **Step 3: Commit.** `git commit -m "test(evals): pay-period routing cases"`

**Plan review rulings (Fable, binding; they override the text above):**
- The command is `uv run python -m tools.evals.tool_routing --runs 1 --mongo mongodb://localhost:27041 --only <ids>`. The default port is 27031.
- The harness cannot fix "today" (`_NOW` is real). Add `Case.start_day: int = 1`, seeded with `settings.set_start_day`.
- For `vi-period/left`, build the `says=` check from `period_range(period_of(_NOW, 15), 15)`: the reply must contain both day numbers.
- Use `calls=` to assert that no `month_start_set` call happens in `en-period/report` and `vi-period/income-not-set`.

---

### Task 10: codegen

**Files:** whatever `tools/codegen/generate.py` and the web OpenAPI step regenerate (Kotlin `generated/` under the Expenses UI module, `web/openapi.json`, `web/src/generated/api.d.ts`).

**Steps:**
- [ ] **Step 1: Run the repo's codegen** exactly as AGENTS.md / `tools/local/gate.sh` runs it; find the drift check there.
- [ ] **Step 2: Check the generated models.**
  - New: `ExpenseSettingsIn`, `ExpenseSettingsOut`, `ExpenseSettingsChange`, `BudgetFrom`.
  - New fields on `ExpenseMonth` and `MonthNet`, nullable with defaults.
  - No other drift.
- [ ] **Step 3: Compile.** Run `bash /c/dev/gradle-locked.sh :apps:expenses:ui:compileDebugKotlin` (or the module's real path from `settings.gradle.kts`) and `cd web && npx tsc --noEmit`. Both pass, since nothing uses the new fields yet.
- [ ] **Step 4: Commit.** `git commit -m "chore(codegen): pay-period models"`

**Plan review rulings (Fable, binding; they override the text above):**
- The commands: `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api && npm run typecheck`.
- The Gradle modules are `:apps-expenses-ui` and `:platform-sdk`, so compile with `bash /c/dev/gradle-locked.sh :apps-expenses-ui:compileDebugKotlin`.
- Codegen also generates web strings from Android `strings.xml` (`web/src/generated/strings/{en,vi}.json`).

---

### Task 11: Android, the month the screen reads, and labels

**Files:**
- Modify:
  - `ExpensesApi.kt`: `month(month: YearMonth?, today)` drops the parameter when null; new `settings()` and `putSettings(startDay, today)`.
  - `ExpensesViewModel.kt`
  - `ExpensesScreen.kt`: the switcher call, `comparisonText` untouched.
  - `BudgetEditor.kt`: "Applies from".
  - `ExpenseEditor.kt` and `IncomeLogic.kt`: the default day.
  - `platform/android/sdk/.../ui/MonthSwitcher.kt`: optional `label: String? = null`, `onLabelClick: (() -> Unit)? = null`.
  - `ExpenseFormat.kt` (or a new `PeriodFormat.kt` beside it): the pure label function.
- Test: `ExpensesViewModelTest.kt`, `ExpenseFormatTest.kt` (or `PeriodFormatTest.kt`), `BudgetEditorTest.kt`, `ExpenseEditorTest.kt`, the platform `MonthSwitcher` test if one exists.

**Interfaces:**
- `ExpensesContent` gains:
  - `startDay: Int` (1 when the response lacks it);
  - `fromDay: LocalDate?` and `toDay: LocalDate?` (null from an older server);
  - `currentMonth`, from the response's `current_month`, falling back to `YearMonth.from(today)` when absent.
- The view model's `month` starts as `null`. The first load calls `api.month(null, today())`, and the response's `month` becomes `month`. `showMonth` clamps to `currentMonth` from the loaded state, not to `YearMonth.from(today())`. `nextMonth`/`previousMonth` step the key.
- `fun periodLabel(from: LocalDate, to: LocalDate, today: LocalDate, locale: Locale): String`:
  - "15 thg 10 – 14 thg 11" / "Oct 15 – Nov 14";
  - years on both ends when `from.year != to.year` or `to.year != today.year`;
  - built from `DateFormat.getBestDateTimePattern(locale, "dMMM")`, or `"dMMMyyyy"` when years are shown, joined with " – ".
- `MonthSwitcher(month, onPrevious, onNext, canGoNext, modifier, label = null, onLabelClick = null)`:
  - with `label` it shows that text in place of the month name, cross-faded the same way;
  - with `onLabelClick` the label is clickable with its own `contentDescription`;
  - Journal passes neither.
- `newExpenseDay` and `newIncome` take `toDay: LocalDate?`: for a past month the default is `toDay` (else `atEndOfMonth()`), and today for the current month.

**Steps:**
- [ ] **Step 1: Failing tests**
  - View model:
    - the first load sends no `month` (assert on `TestPlatformHttp`'s recorded URL);
    - the response's `month = 2026-10` and `current_month = 2026-10` seed the state;
    - `nextMonth` from the current month does nothing;
    - `previousMonth` loads 2026-09.
  - `periodLabel`: the vi and en cases; a range crossing 2026→2027 shows years; a 2025 range seen in 2026 shows years.
  - `BudgetEditor`: with `startDay 15` and `fromDay 2026-11-15`, it reads "Áp dụng từ 15 thg 11"; with day 1 it is unchanged.
  - `ExpenseEditor`: a past month with `toDay 2026-11-14` defaults to 14/11.
- [ ] **Step 2: See them fail.** Run `bash /c/dev/gradle-locked.sh :<expenses-ui-module>:testDebugUnitTest --tests '*ExpensesViewModelTest*' ...`.
- [ ] **Step 3: Implement.** The screen passes `label = periodLabel(...)` when `startDay != 1` and both days are known, else `null`. `onLabelClick` stays `null` until Task 12 adds the sheet. Keep the motion: the label is a `FadeSwap`/`AnimatedContent` keyed by the label text.
- [ ] **Step 4: Run** the module's `testDebugUnitTest` for the touched test classes, plus the platform sdk module's tests if `MonthSwitcher` has any.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses-android): the server picks the month; range label"`

**Plan review rulings (Fable, binding; they override the text above):**
- The Gradle module is `:apps-expenses-ui`. Test with `bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '<Class>'`, and `:platform-sdk:testDebugUnitTest` for `MonthSwitcher`.
- Opening on a chat card's month before anything has loaded: with no loaded state, load the target key as given. Clamp after the response: when `month > current_month`, reload the current month.
- Add no new `@Preview` to `MonthSwitcher.kt`: Roborazzi records `:platform-sdk` previews on Linux Actions, which are blocked.

---

### Task 12: Android, setting the day

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/MonthStartSheet.kt`
- Modify: `ExpensesScreen.kt` (the foot group, the switcher label click, the sheet host, the snackbar), `BudgetEditor.kt` (the second row and callback), `ExpensesViewModel.kt` (`setStartDay`), `res/values/strings.xml`, `res/values-vi/strings.xml`
- Test: `MonthStartSheetTest.kt` (new), `ExpensesScreenTest.kt`, `BudgetEditorTest.kt`, `ExpensesViewModelTest.kt`, plus golden screenshots of the sheet in light and dark (follow the repo's golden setup; find it with `grep -rn "golden" apps/expenses/ui/src/test platform/android`).

**Interfaces:**
- `fun nextFallback(startDay: Int, today: LocalDate): YearMonth?`: for 29, 30 or 31, the first month from today's month onward that is shorter than `startDay`; null otherwise. Pure, tested.
- `fun periodPreview(startDay: Int, today: LocalDate): Pair<LocalDate, LocalDate>`: a port of `period_of` + `period_range`, inclusive end. Tested against the §1.1 table rows that fall in a test "today".
- `MonthStartSheet(current: Int, today: LocalDate, onSave: (Int) -> Unit, onDismiss: () -> Unit)`
- `ExpensesViewModel.setStartDay(day: Int, onDone: (ExpenseSettingsChange) -> Unit)`: PUT, then reload the current month (`month = null`, load).
- Strings (vi / en):

| key | vi | en |
|---|---|---|
| `expenses_month_start_row` | "Tháng bắt đầu ngày" | "Month starts on" |
| `expenses_month_start_title` | "Tháng của bạn bắt đầu ngày" | "Your month starts on" |
| `expenses_month_start_last_day` | "Cuối tháng" | "Last day" |
| `expenses_month_start_note` | "Lương về ngày nào thì chọn ngày đó." | "Pick your payday." |
| `expenses_month_start_fallback` | "Tháng %1$s sẽ bắt đầu ngày %2$d." | "%1$s will start on the %2$s." |
| `expenses_month_start_preview` | "Tháng này: %1$s" | "This month: %1$s" |
| `expenses_month_start_saved` | "Tháng giờ bắt đầu ngày %1$d" | "Your month now starts on day %1$d" |
| `expenses_month_start_budget_from` | "Ngân sách %1$s áp dụng từ %2$s" | "%1$s budget applies from %2$s" |
| `expenses_month_start_label_cd` | "%1$s, đổi ngày bắt đầu tháng" | "%1$s, change the day your month starts" |

  For the en ordinal ("the 28th"), use the existing ordinal helper if one exists (`grep -rn "ordinal" platform apps`); otherwise phrase it "%1$s will start on day %2$d".

**Behaviour** (spec §5.3, verbatim intent):
- **The foot group:** "Manage categories", then the month-start row with the value trailing (`SettingsRow` with a value slot; follow how other rows show a value, e.g. in the platform settings screen).
- **The editor row:** closes the editor (typed limits dropped, the same as `onManageCategories`), then opens the sheet.
- **The label click** opens the sheet when `startDay != 1`.
- **The sheet:**
  - the "Last day" chip selects 31 and shows selected whenever 31 is;
  - a 7-column grid of 1..31, with the selection animating;
  - the note line, swapped to the fallback line for 29–31;
  - the preview line;
  - Save, disabled while the selection equals `current`.
- **After Save:** the sheet closes, then the snackbar shows "saved", or "saved. budget from…" for the first `budgets_from` entry, with Undo = `setStartDay(previous)`.

**Steps:**
- [ ] **Step 1: Failing tests**
  - `nextFallback(31, 2026-11-20)` is `2026-11`, since November has 30 days. `nextFallback(30, 2026-11-20)` is `2027-02`. `nextFallback(29, 2027-03-01)` is `2029-02`, since 2028-02 has 29 days and is not shorter. `nextFallback(15, …)` is null.
  - `periodPreview(15, 2026-11-20)` is 15/11..14/12, and `periodPreview(31, 2026-11-30)` is 30/11..30/12.
  - The sheet: tapping 15 enables Save, and Save calls `onSave(15)`. The chip selects 31. With 30 selected, the note shows the fallback text.
  - The screen: the foot row is shown on an empty month and on a full one, and opens the sheet. The editor row closes the editor and opens the sheet.
  - The view model: `setStartDay` PUTs `{"start_day":15}` and then reloads with no `month`.
  - Goldens: the sheet with 15 selected, and with 31 selected; light and dark.
- [ ] **Step 2: See them fail.**
- [ ] **Step 3: Implement.** Reuse the platform's sheet scaffolding, grids and chips (look at `CategoriesSheet.kt`, `GoalSheet.kt` and platform `ui/`). Never hand-roll a bottom sheet (memory: prefer standard libraries).
- [ ] **Step 4: Run** the touched test classes, then record and verify the goldens the way the repo does.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses-android): set the day the month starts"`

**Plan review rulings (Fable, binding; they override the text above):**
- **Fallback string:** pass the locale's standalone month name (`LLLL`: "Tháng 2" / "February"). The strings are vi `"%1$s sẽ bắt đầu ngày %2$d."` and en `"%1$s will start on day %2$d."`. There is no ordinal branch.
- **No goldens** for `MonthStartSheet`. Goldens cover only `:platform-sdk` previews, recorded on blocked Linux Actions. Task 15 captures the sheet in light and dark, with 15 and with 31 selected, into `.superpowers/screens/pay-period/`. This is a recorded deviation from spec §8.
- **More tests:**
  - the Undo case: the snackbar action PUTs `previous_start_day`;
  - the `budgets_from` snackbar text.
- **After adding strings,** rerun `uv run python tools/codegen/generate.py` and commit the generated `web/src/generated/strings/{en,vi}.json`, or the drift gate fails.

---

### Task 13: Android, cards and assets wording

**Files:**
- Modify: `ExpensesChatCard.kt` (`monthLine`, the budget card daily line and "from" label), `ExpensesAppEntry.kt` (`IncomeTarget`/`editMonth` from `periodFrom`), `AssetsView.kt` and `AssetsLogic.kt` (the change line), strings
- Test: `ExpensesChatCardTest.kt`, `ExpensesAppEntryTest.kt`, `AssetsLogicTest.kt`

**Interfaces:**
- `fun cardMonth(params: Map<String, String>, day: LocalDate): YearMonth`: the `YearMonth` of `periodFrom` when present, else `YearMonth.from(day)`. It is used for every card's open target.
- `fun inPeriod(params, today): Boolean?`: true or false when `periodFrom`/`periodTo` are present, null otherwise (the caller then uses the old logic).
- Assets: when `startDay != 1` (the screen passes it from `ExpensesContent`, or the Assets VM reads `GET /settings` once; pick the lighter one and record the ruling), the change line uses `MonthNet.day` of the previous point: "so với 14 thg 11" / "vs Nov 14". Add string `expenses_assets_change_day` = "%1$s so với %2$s" / "%1$s vs %2$s".

**Steps:**
- [ ] **Step 1: Failing tests**
  - Expense card with `spentOn` 2026-11-14 and `periodFrom` 2026-10-15 / `periodTo` 2026-11-14, seen on 2026-11-10: "this month". Seen on 2026-11-20: the month label.
  - Budget card: the daily line shows only when today is in its period.
  - An income card with `periodFrom` 2026-10-15 opens `2026-10`. Without it, it opens `YearMonth.from(day)`.
  - Assets: with start 15, the change line names 14/11.
- [ ] **Step 2: See them fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the touched test classes.
- [ ] **Step 5: Commit.** `git commit -m "feat(expenses-android): cards and net worth speak the user's month"`

**Plan review rulings (Fable, binding; they override the text above):**
- **Assets reads `AssetsOut.start_day`** (Task 3). There is no extra request and no `GET /settings` from the Assets view model.
- **The old-build card decoder:** confirm that an old `ExpensesChatCard` reads params as a string map (`card.params.orEmpty()`), so new keys are ignored. Note the check in the report.

---

### Task 14: web, everything in Tasks 11–13

**Files:**
- Modify:
  - `web/src/apps/expenses/expensesApi.ts`: `month(month | null, today)`, `settings()`, `putSettings()`.
  - `ExpensesController.ts`: the same seeding rules as Android Task 11.
  - `ExpensesScreen.tsx`: the label, the foot group, the sheet host, the snackbar.
  - `BudgetEditorSheet.tsx`: the row and "Applies from".
  - `expensesLogic.ts`: `periodLabel`, `periodPreview`, `nextFallback`, `cardMonth`, `inPeriod`, `newExpenseDay`/`incomeDraftNew` with `toDay`.
  - `ExpensesChatCard.tsx`, `BudgetChatCard.tsx`, `IncomeChatCard.tsx`: targets and lines.
  - `ExpensesAppEntry.ts`
  - `AssetsView.tsx`: the change line.
  - `web/src/platform/ui/MonthSwitcher.tsx`: optional `label` and `onLabelClick`.
  - The message tables (vi/en): the same keys and texts as Task 12's table.
- Create: `web/src/apps/expenses/MonthStartSheet.tsx`
- Test: `ExpensesController.test.ts`, `expensesLogic.test.ts`, a `MonthStartSheet` test following the repo's component-test setup.

**Interfaces:**
- The same pure functions as Android, with the same names in camelCase and the same test vectors.
- `periodLabel` uses `Intl.DateTimeFormat(locale, { day: "numeric", month: "short" })`, adding `year: "numeric"` under the same year rule.

**Steps:**
- [ ] **Step 1: Port every test case** from Tasks 11–13 to vitest. Run them and see them fail: `cd web && npx vitest run src/apps/expenses`.
- [ ] **Step 2: Implement.**
  - Reuse the web's sheet, chip and grid primitives.
  - Animate as the screen already does: `FadeSwap`/`AnimatedRow`.
  - The fading copies stay `inert`.
- [ ] **Step 3: Run** `npx vitest run src/apps/expenses src/platform` and `npx tsc --noEmit`, plus the repo's lint (`npm run lint` or as in gate.sh).
- [ ] **Step 4: Commit.** `git commit -m "feat(expenses-web): the user's month, its label and setting"`

**Plan review rulings (Fable, binding; they override the text above):**
- **Strings:** use the generated keys (`web/src/generated/strings`) and add nothing by hand.
- **No component test for the sheet.** Vitest runs in `node` and includes only `*.test.ts`. Put the sheet's state in pure functions in `expensesLogic.ts` (selection, `canSave`, note text, chip-selected) and test those. Do not add jsdom. This is a recorded deviation.
- **Offline snapshot key:** `expenses:current` while no month was asked for, and `expenses:<key>` otherwise. The constructor's `initialMonth` is used unclamped until a response gives `current_month`. A test covers both.
- **Stale offline copies:** after a start-day change, the offline copies of other months are stale until reloaded. That is accepted.

---

### Task 15: full gate, device check, docs

**Steps:**
- [ ] **Step 1: Run the full gate** as AGENTS.md defines it: `bash tools/local/gate.sh all`.
  - The backend runs on a private Mongo, the Android gate is CI's exact command, and the web gate runs too.
  - Close any emulator first.
  - Fix what fails. A failure the change did not cause is recorded with its evidence, not "fixed" around.
- [ ] **Step 2: Check on the device or emulator** (memory `superin-on-device-app-testing`).
  1. Start a local server against the private Mongo with premium granted, then set the day to 15 through the new row.
  2. See the range label, the hero's daily line, the sheet (15, Last day, 30 with the fallback note) and Undo.
  3. Save the screenshots to `.superpowers/screens/pay-period/` and list their paths.
  4. Do the same on the web dev server with the browser pane.
- [ ] **Step 3: Docs.**
  - Update the privacy page if data handling changed (memory `superin-legal-pages`). A start-day setting is not personal data beyond preferences, so the expected answer is no change; record the ruling.
  - Update the memory files after merge.
- [ ] **Step 4: Commit any fixes.**
