# Expenses Phase 1 · Plan 2 — Budgets — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expenses becomes a budget. For each currency the user gives every category a monthly limit. The month screen shows what is left (layout A, a hero ring), how fast it goes and which category runs over. A budget editor sheet sets the limits, prefilled from last month's spending. Chat can read, set and turn off a budget, and the expense card shows the category's limit. All of this ships on Android and web.

**Architecture:**
- **Server:**
  - A new `expenses.budgets` collection holds one document per (currency, from_month) version.
  - `apps/expenses/service/budgets.py` stores and resolves the versions.
  - Every number lives in `apps/expenses/service/ledger.py` as pure functions over the month's totals and versions. REST, the tools, and plan 3's trigger use them; the clients only display them.
  - The month read gains `budgets: [CurrencyBudget]` and an optional `today`.
  - `PUT` / `DELETE /budgets/{currency}?month=` write a version.
  - Deleting a category folds its limits into Other; restoring it unfolds them.
  - Three tools are added: `budget`, `budget_set` and `budget_off`. The expense card gains `monthLimit`, and a new budget card covers `budget_set`.
- **Clients:**
  - With a budget active, the hero card is a ring of spent against limit; the by-category card shows "spent / limit" bars in primary, amber and red.
  - With no budget, today's hero stays, plus a "Set a budget" button.
  - One budget editor sheet holds a row per category with a live total, a suggestion banner, "Manage categories" and "Turn off".
  - The expense card gains a limit bar. A new budget card opens the editor (`openBudget`). Web mirrors Android line for line.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-20-expenses-budget-design.md` §2 (data and maths), §3 (screens), §4 (chat), §6 (tests), §7 (release). The wave-2 spec `docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md` §1 conventions still apply. Plan 1 (`docs/superpowers/plans/2026-10-20-expenses-categories.md`) is merged: categories, `lookOf`, `CategoriesSheet` and the `CUSTOM_CATEGORIES` switch all exist. Read the spec and this plan's Global Constraints before any task.

## Global Constraints

- Repo rules in `AGENTS.md` are binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - Never hand-edit a `generated/` folder. Run `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api`.
  - Errors are `AppError("expenses_…")`. Each needs a string of the same name in `values/` and `values-vi/`, and an entry in both clients' `EXPENSES_MESSAGES`.
  - The backend never emits prose.
  - **Two clients:** `tools/lint/check_parity.py` must stay green. A Kotlin test with a web port keeps its exact title there. A Kotlin test the web cannot port (Compose UI) gets a `parity_exceptions.txt` line with the reason "Compose UI test; the web has no component tests". A web test file names the Kotlin file it ports in a comment (`// ExpensesViewModelTest.kt`), and only a file it truly ports.
- Model-facing text (tool names, descriptions) is English literals. Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`. Vietnamese says **"ngân sách"** for budget, **"hạn mức"** for limit and **"danh mục"** for category. There is no literal in `Text(`. Shared text goes through Android's `strings.xml`, and codegen copies it to `web/src/generated/strings`.
- Colours come only from `MaterialTheme.colorScheme` / `SuperinTheme.colors`, and on web from the theme classes. Text styles come from typography and gaps from `Spacing`. Every UI state change animates (owner rule): ring sweep, bar widths and colours, the hero swap, rows, banners.
- Every screen is a `<X>Route` + `<X>Screen` pair, and a Screen never receives a ViewModel. Screens and sheets have light and dark `@Preview`s.
- No new Gradle, npm or Python dependency.
- Prod Mongo is 4.4: no 5.0+ operators.
- **No model with a defaulted field is used as both a request body and a response** (FastAPI would split it into `-Input`/`-Output` and break codegen). `BudgetIn` and `CategoryDeleted` are both, so every field in them is required. `CurrencyBudget`, `BudgetRow` and `BudgetPace` are response-only and may default to `None`.
- Money is a decimal string on the wire and is never a float or double in any client, except as a layout fraction for a bar or ring. Server maths uses `Decimal`; every amount the server returns is quantized, so `str()` never gives an exponent (`2.8E+6`).
- **Budget rules (spec §2):**
  - A version is `(currency, from_month YYYY-MM, limits {key: ≥0} | None)`, and `None` turns the budget off from that month on.
  - Month M reads the latest version with `from_month ≤ M`. A key missing from `limits` reads as 0.
  - A write at M upserts M and deletes every later version.
  - A PUT must name exactly the user's current keys.
  - Suggestions are last month's spent, ceiled to 2 significant digits.
  - `daily_left` is `max(0, remaining) / (days_in_M − day + 1)`, floored to the currency's minor unit, and only for the current month.
  - `projected` and `pace` appear only from day 7 of the current month.
- Stage explicit paths only (`git add <paths>`), and check `git diff --cached --stat` before each commit. Never commit `app-marketing-context.md`. Write conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Kotlin work goes through kta-* tooling when the implementer has it: `@Composable` code → `kta-compose-developer`, Kotlin tests → `kta-unit-test`, and every Kotlin diff gets `kta-code-review`. Every implementer invokes `ponytail:ponytail` before writing code when it is available. Otherwise follow this plan's code and the module's existing style.
- **Environment (this Windows machine):**
  - **pytest:** run it against a private Mongo, never :27019 (the gate's) or a port another session holds: `docker run -d --rm --name superin-budget-mongo -p 27024:27017 mongo:7`, then `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`.
  - **Gradle:** run it unsandboxed, as `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. Without the option it fails with "Unable to establish loopback connection".
  - **Web:** run `cd web && npm run typecheck && npm run lint && npm test`.
  - **Parity lint:** run `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands, so run plain single commands.
- **Deliberate deviations from the spec, settled while writing this plan.** The spec is amended in the same commit as this plan, so they are part of it:
  1. **Which currencies the month read covers (§2.4):** the month read also returns a `CurrencyBudget` for a currency that had spending only in the **previous** month. That is what lets the 1st of a month offer "Set a budget" before anything is spent.
  2. **Creating a category never writes a budget version (§2.3).** A key missing from `limits` already reads as 0, which is what that write would have stored. So `POST /categories` keeps its plan-1 body; there is no `month` and no `limits`.
  3. **`budget_set` suggestions when a budget is already active (§4.1):** if the call leaves a category out while a budget is active, `confirm_suggestions` suggests that category's *current* limit. Last month's spending is suggested only when no budget is active.
  4. **Manage categories from the budget editor (§3.3):** "Manage categories" in the budget editor closes the editor and opens the categories sheet, which is the same swap the chat card's Edit does, so sheets still never stack. It does not return to the editor afterwards.
  5. **The budget card carries `openBudget = currency`:** this is the `Content` key §3.4 names, so Open lands on the editor. It is a separate key because the expense card's `currency` must not open the editor.
  6. **Golden screenshots (§6):** only `:platform-sdk` has golden infrastructure, and recording needs Actions, which are blocked. Plan 2's screens get light and dark `@Preview`s and Robolectric tests instead.
  7. **New amber colour token:** the "warning from 80%" tone needs a theme colour that does not exist yet. `SuperinColors` gains `amber` (light `0xFFB45309`, dark `0xFFFBBF24`), and codegen carries it to `web/src/generated/tokens.css`.

---

## File structure

```
apps/expenses/
  app.toml                              collections += "expenses.budgets"
  service/models.py                     Limit; MovedLimit typed; ExpenseBudget document; BudgetIn, BudgetRow,
                                        BudgetPace, CurrencyBudget; ExpenseMonth += budgets
  service/budgets.py         (new)      versions(), resolve(), active_limits(), check_limits(), write_limits()
  service/ledger.py                     ceil2(), minor_unit(), days_in(), currency_budgets() (pure), month_budgets()
  service/categories.py                 delete folds the category's limits into Other; restore unfolds them
  service/api.py                        month read: today + budgets; PUT/DELETE /budgets/{currency}
  service/tools.py                      card += monthLimit; expenses.budget / budget_set / budget_off; budget card
  tests/test_expenses_budget_math.py (new)   ledger pure functions
  tests/test_expenses_budgets.py     (new)   versions, REST, fold/unfold, isolation
  tests/test_expenses_tools.py          card params, budget tools
  ui/src/main/kotlin/ExpensesApi.kt     month(month, today), putBudget(), deleteBudget(); 2 new error codes
  ui/src/main/kotlin/ExpensesViewModel.kt  content += budgets; saveBudget(), turnOffBudget()
  ui/src/main/kotlin/BudgetViews.kt  (new)   BudgetHero (ring), BudgetCategoryCard, barTone
  ui/src/main/kotlin/BudgetEditor.kt (new)   BudgetDraft, BudgetEditorSheet
  ui/src/main/kotlin/ExpensesScreen.kt  hero swap, Set a budget, editor wiring, turn-off Undo, openBudget
  ui/src/main/kotlin/ExpensesAppEntry.kt  openBudget param; budget card; 3 tool labels
  ui/src/main/kotlin/ExpensesChatCard.kt  monthLimit bar + line; BudgetCard parse + composable
  ui/src/main/res/values{,-vi}/strings.xml  budget strings
  ui/src/test/kotlin/…                  VM, BudgetDraft, BudgetViews, editor, screen, card tests
platform/android/sdk/…/theme/Color.kt   SuperinColors.amber
server/legal/privacy.html               EN + VI: "and the monthly budgets you set"
web/src/apps/expenses/                  expensesApi, ExpensesController, expensesLogic, BudgetViews.tsx (new),
                                        BudgetEditorSheet.tsx (new), ExpensesScreen, ExpensesChatCard, BudgetChatCard (new)
web/src/app/globals.css                 amber colour class, if red is mapped there
tools/lint/parity_exceptions.txt        Compose-only tests
```

---

### Task 1: Server — budget data and maths

**Files:**
- Modify: `apps/expenses/service/models.py`, `apps/expenses/service/ledger.py`, `apps/expenses/app.toml`
- Create: `apps/expenses/service/budgets.py`
- Test: `apps/expenses/tests/test_expenses_budget_math.py` (new), `apps/expenses/tests/test_expenses_budgets.py` (new, the version part)

**Interfaces:**
- Consumes (plan 1): `categories.user_categories(ctx) -> list[ExpenseCategory]`, `ledger.totals(ctx, month) -> list[CurrencyTotal]`, `ledger.month_of`, `ledger.previous_month`, `models.to_mongo`.
- Produces (Tasks 2–3 rely on these exact names):
  - `models.Limit`, `models.ExpenseBudget`, `models.BudgetIn{limits: dict[str, Limit]}`, `models.BudgetRow{category, limit, spent, projected?}`, `models.BudgetPace{category, over}`, `models.CurrencyBudget{currency, active, from_month?, total_limit, total_spent, remaining, rows, daily_left?, pace?, suggested?}`, and `ExpenseMonth.budgets: list[CurrencyBudget]`.
  - `budgets.versions(ctx, currency: str | None = None) -> list[ExpenseBudget]` (sorted by from_month).
  - `budgets.resolve(rows, currency, month) -> ExpenseBudget | None`.
  - `budgets.active_limits(rows, currency, month) -> dict[str, Decimal] | None`.
  - `budgets.check_limits(keys: list[str], limits: dict) -> None` (raises).
  - `budgets.write_limits(ctx, currency, month, limits: dict[str, Decimal] | None) -> None`.
  - `ledger.ceil2(Decimal) -> Decimal`, `ledger.minor_unit(currency) -> Decimal`, `ledger.days_in(month) -> int`.
  - `ledger.currency_budgets(month, keys, totals, previous, versions, today) -> list[CurrencyBudget]` (pure).
  - `ledger.month_budgets(ctx, month, today, current=None, previous=None) -> list[CurrencyBudget]`.

- [ ] **Step 1: Write the failing maths tests**

`apps/expenses/tests/test_expenses_budget_math.py`:

```python
import sys
from datetime import date
from decimal import Decimal
from types import SimpleNamespace

import pytest

KEYS = ["food", "transport", "other"]
OCT = "2026-10"


def ledger():
    # Through sys.modules, as apps/habits/tests/test_habits_streaks.py does: the loader imports the plugin as
    # superin_apps.expenses.service once the app (the expenses_client fixture) is up.
    return sys.modules["superin_apps.expenses.service.ledger"]


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def version(currency: str, from_month: str, limits: dict[str, str] | None):
    return SimpleNamespace(
        currency=currency,
        from_month=from_month,
        limits=None if limits is None else {k: Decimal(v) for k, v in limits.items()},
    )


def total(currency: str, **by_key: str):
    m = models()
    cats = [m.CategoryTotal(category=k, total=Decimal(v)) for k, v in by_key.items()]
    return m.CurrencyTotal(currency=currency, total=sum((c.total for c in cats), Decimal(0)), by_category=cats)


@pytest.mark.parametrize(
    ("spent", "suggested"),
    [("2740000", "2800000"), ("14.37", "15"), ("0", "0"), ("100", "100"), ("0.5", "0.50"), ("99.1", "100")],
)
async def test_suggestions_round_up_to_two_significant_digits(expenses_client, spent, suggested):
    got = ledger().ceil2(Decimal(spent))
    assert got == Decimal(suggested)
    assert "E" not in str(got)


async def test_a_month_reads_the_latest_version_at_or_before_it(expenses_client):
    rows = [version("VND", "2026-08", {"food": "1"}), version("VND", "2026-10", {"food": "2"})]
    resolve = budgets().resolve
    assert resolve(rows, "VND", "2026-07") is None
    assert resolve(rows, "VND", "2026-09").limits == {"food": Decimal(1)}
    assert resolve(rows, "VND", "2026-12").limits == {"food": Decimal(2)}
    assert resolve(rows, "USD", "2026-12") is None


async def test_a_tombstone_turns_the_budget_off_from_its_month(expenses_client):
    rows = [version("VND", "2026-08", {"food": "1"}), version("VND", "2026-10", None)]
    assert budgets().active_limits(rows, "VND", "2026-09") == {"food": Decimal(1)}
    assert budgets().active_limits(rows, "VND", "2026-11") is None


async def test_a_key_missing_from_the_limits_reads_as_zero(expenses_client):
    [b] = ledger().currency_budgets(OCT, KEYS, [total("VND", food="10")], [], [version("VND", OCT, {"food": "50"})], None)
    assert [(r.category, r.limit) for r in b.rows] == [("food", 50), ("transport", 0), ("other", 0)]
    assert b.active and b.total_limit == 50 and b.total_spent == 10 and b.remaining == 40


async def test_no_budget_suggests_last_months_spending_per_category(expenses_client):
    [b] = ledger().currency_budgets(
        OCT, KEYS, [total("VND", food="10")], [total("VND", food="2740000", other="14.37")], [], None
    )
    assert not b.active and b.rows == [] and b.from_month is None
    assert b.suggested == {"food": Decimal(2800000), "transport": Decimal(0), "other": Decimal(15)}


async def test_a_currency_spent_only_last_month_still_gets_a_budget_entry(expenses_client):
    # The 1st of a month can still offer "Set a budget" (plan 2 deviation 1).
    [b] = ledger().currency_budgets(OCT, KEYS, [], [total("VND", food="40000")], [], None)
    assert b.currency == "VND" and b.total_spent == 0 and b.suggested["food"] == 40000


async def test_daily_left_divides_by_the_days_left_including_today(expenses_client):
    v = [version("VND", OCT, {"food": "3100000"})]
    [b] = ledger().currency_budgets(OCT, KEYS, [total("VND", food="100000")], [], v, date(2026, 10, 1))
    assert b.daily_left == Decimal(96774)  # 3,000,000 / 31, floored to the dong
    [last] = ledger().currency_budgets(OCT, KEYS, [total("VND", food="100000")], [], v, date(2026, 10, 31))
    assert last.daily_left == 3000000


async def test_daily_left_is_zero_when_over_and_absent_in_a_past_month(expenses_client):
    v = [version("USD", OCT, {"food": "10"})]
    [over] = ledger().currency_budgets(OCT, KEYS, [total("USD", food="12.50")], [], v, date(2026, 10, 20))
    assert over.remaining == Decimal("-2.50") and over.daily_left == Decimal("0.00")
    [past] = ledger().currency_budgets(OCT, KEYS, [total("USD", food="5")], [], v, date(2026, 11, 3))
    assert past.daily_left is None and past.pace is None


async def test_projection_and_pace_start_on_day_seven_and_pick_the_largest_overshoot(expenses_client):
    v = [version("USD", OCT, {"food": "100", "transport": "50", "other": "0"})]
    spent = [total("USD", food="70", transport="20", other="5")]
    [early] = ledger().currency_budgets(OCT, KEYS, spent, [], v, date(2026, 10, 6))
    assert all(r.projected is None for r in early.rows) and early.pace is None
    [b] = ledger().currency_budgets(OCT, KEYS, spent, [], v, date(2026, 10, 10))
    # food 70/10*31 = 217 (117 over); transport 62 (12 over); other has a 0 limit, never the pace.
    assert {r.category: r.projected for r in b.rows} == {"food": 217, "transport": 62, "other": Decimal("15.50")}
    assert b.pace.category == "food" and b.pace.over == 117


async def test_currencies_come_sorted_and_two_currencies_never_mix(expenses_client):
    v = [version("VND", OCT, {"food": "10"})]
    out = ledger().currency_budgets(OCT, KEYS, [total("USD", food="1"), total("VND", food="2")], [], v, None)
    assert [(b.currency, b.active, b.total_spent) for b in out] == [("USD", False, 1), ("VND", True, 2)]
```

- [ ] **Step 2: Write the failing version tests**

`apps/expenses/tests/test_expenses_budgets.py` (Task 2 appends the REST tests to this file):

```python
import sys
from decimal import Decimal

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


async def test_a_write_replaces_its_month_and_drops_every_later_version(expenses_client, expenses_user):
    b, c = budgets(), ctx(expenses_user)
    await b.write_limits(c, "VND", "2026-08", {"food": Decimal(1)})
    await b.write_limits(c, "VND", "2026-11", {"food": Decimal(3)})
    await b.write_limits(c, "VND", "2026-10", {"food": Decimal(2)})
    await b.write_limits(c, "VND", "2026-10", {"food": Decimal(4)})  # twice in a month overwrites
    rows = await b.versions(c, "VND")
    assert [(r.from_month, r.limits) for r in rows] == [("2026-08", {"food": 1}), ("2026-10", {"food": 4})]


async def test_turning_off_writes_a_tombstone(expenses_client, expenses_user):
    b, c = budgets(), ctx(expenses_user)
    await b.write_limits(c, "VND", "2026-08", {"food": Decimal(1)})
    await b.write_limits(c, "VND", "2026-10", None)
    rows = await b.versions(c)
    assert b.active_limits(rows, "VND", "2026-09") == {"food": 1}
    assert b.active_limits(rows, "VND", "2026-10") is None


async def test_versions_are_per_user(expenses_client, expenses_user):
    b = budgets()
    await b.write_limits(ctx(expenses_user), "VND", "2026-10", {"food": Decimal(1)})
    assert await b.versions(ctx("someone-else")) == []


async def test_check_limits_names_the_missing_or_the_extra_key(expenses_client):
    b = budgets()
    b.check_limits(["food", "other"], {"food": 1, "other": 0})
    for limits, code in [({"food": 1}, "expenses_budget_incomplete"), ({"food": 1, "other": 0, "rent": 1}, "expenses_unknown_category")]:
        try:
            b.check_limits(["food", "other"], limits)
        except Exception as e:  # AppError
            assert e.code == code
        else:
            raise AssertionError(f"{limits} passed")
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_budget_math.py apps/expenses/tests/test_expenses_budgets.py -q -p no:cacheprovider`. Expected: FAIL (KeyError on `superin_apps.expenses.service.budgets`, missing attributes).

- [ ] **Step 3: Models**

In `apps/expenses/service/models.py`, below `Amount`:

```python
# A budget line (spec §2.1): >= 0, a 0 being a plan to spend nothing there; an amount's bounds otherwise.
Limit = Annotated[DecimalAnnotation, Field(ge=0, max_digits=12, decimal_places=2), *_STRING]
```

Give `MovedLimit` checked fields. It is the client's word on a restore, and a negative amount would lower Other below what was moved:

```python
class MovedLimit(BaseModel):
    currency: Currency
    from_month: Month
    amount: Limit
```

Below `ExpenseCategory`:

```python
class ExpenseBudget(Document):
    """One version of one currency's budget (spec §2.1): it applies from `from_month` until the next version."""

    user_id: str
    currency: str
    from_month: str
    # None: the budget is off from from_month on.
    limits: dict[str, Money] | None
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.budgets"
        indexes = [IndexModel([("user_id", 1), ("currency", 1), ("from_month", 1)], unique=True)]
```

Below `CategoryDeleted`:

```python
class BudgetIn(BaseModel):
    """PUT /budgets/{currency}'s body, and what DELETE answers so its Undo can PUT it back. Every
    category, exactly (spec §2.3). Both a request and a response: no defaulted field."""

    limits: dict[CategoryKey, Limit]


class BudgetRow(BaseModel):
    category: str
    limit: Money
    spent: Money
    # From day 7 of the current month: spent / day x days in the month.
    projected: Money | None = None


class BudgetPace(BaseModel):
    """The row projected furthest over its limit (spec §2.4)."""

    category: str
    over: Money


class CurrencyBudget(BaseModel):
    """One currency's month against its budget (spec §2.4). Response only. When not active, rows is
    empty and the totals are 0 except total_spent; `suggested` then holds last month's spending."""

    currency: str
    active: bool
    from_month: str | None = None
    total_limit: Money
    total_spent: Money
    # May be negative: over budget.
    remaining: Money
    rows: list[BudgetRow]
    daily_left: Money | None = None
    pace: BudgetPace | None = None
    suggested: dict[str, Money] | None = None
```

`ExpenseMonth` gains `budgets: list[CurrencyBudget]` (last field), and `DOCUMENTS = [Expense, ExpenseCategory, ExpenseBudget]`. `app.toml`: `collections = ["expenses.expenses", "expenses.categories", "expenses.budgets"]`.

`ExpenseMonth.budgets` is required, so `api.read_month` must pass it. Until Task 2, pass `budgets=[]` so the existing tests stay green.

- [ ] **Step 4: `budgets.py`**

```python
"""Budget versions (spec §2.1, §2.2): one document per (currency, from_month). Month M reads the latest
version at or before it; a write at M replaces M and drops every later one ("from this month onward")."""

from decimal import Decimal

from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError, utc_now

from .models import ExpenseBudget, to_mongo


async def versions(ctx: AppContext, currency: str | None = None) -> list[ExpenseBudget]:
    """The user's versions, oldest first; one currency's when `currency` is given. At most 12 a year each."""
    clauses = [ExpenseBudget.currency == currency] if currency is not None else []
    return await ctx.repo(ExpenseBudget).find(*clauses).sort("from_month").to_list()


def resolve(rows: list, currency: str, month: str):
    """The version (currency, month) reads: the latest from_month <= month, or None."""
    live = [r for r in rows if r.currency == currency and r.from_month <= month]
    return max(live, key=lambda r: r.from_month, default=None)


def active_limits(rows: list, currency: str, month: str) -> dict[str, Decimal] | None:
    """The limits in force for (currency, month); None when no budget is active."""
    version = resolve(rows, currency, month)
    return None if version is None else version.limits


def check_limits(keys: list[str], limits: dict) -> None:
    """A budget names every category, and only those (spec §2.3)."""
    if set(limits) - set(keys):
        raise AppError("expenses_unknown_category", status_code=422)
    if set(keys) - set(limits):
        raise AppError("expenses_budget_incomplete", status_code=422)


async def write_limits(ctx: AppContext, currency: str, month: str, limits: dict[str, Decimal] | None) -> None:
    """Upsert the version at `month` (None turns the budget off from there) and drop every later one."""
    repo = ctx.repo(ExpenseBudget)
    await repo.find(ExpenseBudget.currency == currency, ExpenseBudget.from_month > month).delete()
    fields = {"limits": limits, "updated_at": utc_now()}
    row = await repo.find_one(ExpenseBudget.currency == currency, ExpenseBudget.from_month == month)
    if row is None:
        try:
            await repo.insert(currency=currency, from_month=month, **fields)
            return
        except DuplicateKeyError:
            # A concurrent write inserted it first; this one, the later, overwrites it.
            row = await repo.find_one(ExpenseBudget.currency == currency, ExpenseBudget.from_month == month)
    await repo.update(str(row.id), to_mongo(fields))
```

`ScopedRepo.find(...)` returns Beanie's `FindMany`, whose `.delete()` deletes everything matching, still scoped to the user, and leaves no Undo marker. Check that `server.sdk` exports `utc_now`; `models.py` imports it from there.

- [ ] **Step 5: `ledger.py`**

Add the imports `import calendar`, `from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal`, `from .budgets import active_limits, resolve, versions`, `from .categories import user_categories`, and the models `BudgetPace, BudgetRow, CurrencyBudget`. Then:

```python
# ISO 4217 currencies with no minor unit. ponytail: a fixed list; one missing here only shows two decimals.
_ZERO_DECIMAL = frozenset("BIF CLP DJF GNF ISK JPY KMF KRW PYG RWF UGX UYI VND VUV XAF XOF XPF".split())
# Before this day of the month there is too little spending to project from (spec §2.4).
PACE_FROM_DAY = 7


def minor_unit(currency: str) -> Decimal:
    return Decimal(1) if currency in _ZERO_DECIMAL else Decimal("0.01")


def days_in(month: str) -> int:
    year, mon = map(int, month.split("-"))
    return calendar.monthrange(year, mon)[1]


def ceil2(amount: Decimal) -> Decimal:
    """Up to two significant digits (spec §2.4): 2,740,000 -> 2,800,000; 14.37 -> 15; 0 stays 0."""
    if amount <= 0:
        return Decimal(0)
    quantum = Decimal(1).scaleb(amount.adjusted() - 1)
    # quantize to at least units, so 2.8E+6 is written 2800000.
    return ((amount / quantum).to_integral_value(ROUND_CEILING) * quantum).quantize(min(quantum, Decimal(1)))


def currency_budgets(
    month: str,
    keys: list[str],
    current: list[CurrencyTotal],
    previous: list[CurrencyTotal],
    budget_versions: list,
    today: date | None,
) -> list[CurrencyBudget]:
    """Every currency the month has spending in, last month had spending in, or with an active budget:
    the month against its budget, or last month's spending as the suggestion (spec §2.4, plan 2 deviation 1).
    `keys` are the user's categories in their order; `today` is the user's local date, None off the
    current month or when unknown."""
    spent = {t.currency: t for t in current}
    before = {t.currency: t for t in previous}
    codes = set(spent) | set(before)
    codes |= {v.currency for v in budget_versions if active_limits(budget_versions, v.currency, month) is not None}
    return [
        _currency_budget(month, keys, code, spent.get(code), before.get(code), resolve(budget_versions, code, month), today)
        for code in sorted(codes)
    ]


def _by_key(total: CurrencyTotal | None) -> dict[str, Decimal]:
    return {c.category: c.total for c in total.by_category} if total else {}


def _currency_budget(month, keys, currency, total, previous, version, today) -> CurrencyBudget:
    total_spent = total.total if total else Decimal(0)
    spent = _by_key(total)
    if version is None or version.limits is None:
        before = _by_key(previous)
        return CurrencyBudget(
            currency=currency,
            active=False,
            total_limit=Decimal(0),
            total_spent=total_spent,
            remaining=Decimal(0),
            rows=[],
            suggested={k: ceil2(before.get(k, Decimal(0))) for k in keys},
        )
    unit = minor_unit(currency)
    limits = {k: version.limits.get(k, Decimal(0)) for k in keys}
    total_limit = sum(limits.values(), Decimal(0))
    remaining = total_limit - total_spent
    current = today is not None and month_of(today) == month
    days = days_in(month)
    projecting = current and today.day >= PACE_FROM_DAY
    rows = [
        BudgetRow(
            category=k,
            limit=limits[k],
            spent=spent.get(k, Decimal(0)),
            projected=(spent.get(k, Decimal(0)) / today.day * days).quantize(unit) if projecting else None,
        )
        for k in keys
    ]
    overs = [r for r in rows if r.projected is not None and r.limit > 0 and r.projected > r.limit]
    worst = max(overs, key=lambda r: r.projected - r.limit, default=None)
    return CurrencyBudget(
        currency=currency,
        active=True,
        from_month=version.from_month,
        total_limit=total_limit,
        total_spent=total_spent,
        remaining=remaining,
        rows=rows,
        daily_left=(max(remaining, Decimal(0)) / (days - today.day + 1)).quantize(unit, ROUND_FLOOR) if current else None,
        pace=BudgetPace(category=worst.category, over=worst.projected - worst.limit) if worst else None,
    )


async def month_budgets(
    ctx: AppContext,
    month: str,
    today: date | None,
    current: list[CurrencyTotal] | None = None,
    previous: list[CurrencyTotal] | None = None,
) -> list[CurrencyBudget]:
    """currency_budgets over the user's data. A caller that already summed the months passes them."""
    keys = [r.key for r in await user_categories(ctx)]
    return currency_budgets(
        month,
        keys,
        current if current is not None else await totals(ctx, month),
        previous if previous is not None else await totals(ctx, previous_month(month)),
        await versions(ctx),
        today,
    )
```

`categories.py` must not import `ledger`: `ledger` imports `categories`, and `categories` imports `budgets` (Task 2). Keep the order `models ← budgets ← categories ← ledger ← api/tools`.

- [ ] **Step 6: Run the tests**

Run the Step 2 command: PASS. Then run `pytest apps/expenses -q -p no:cacheprovider` on the same Mongo: all green. Also run `~/.local/bin/uv.exe run ruff check apps/expenses`, `ruff format --check apps/expenses` and `uv run python tools/lint/check_isolation.py`: clean.

- [ ] **Step 7: Commit**

```bash
git add apps/expenses/app.toml apps/expenses/service/models.py apps/expenses/service/budgets.py apps/expenses/service/ledger.py apps/expenses/service/api.py apps/expenses/tests/test_expenses_budget_math.py apps/expenses/tests/test_expenses_budgets.py
git commit -m "feat(expenses): budget versions per currency and the month's numbers against them"
```

---

### Task 2: Server — REST for budgets, and categories that carry their limits

**Files:**
- Modify: `apps/expenses/service/api.py`, `apps/expenses/service/categories.py`, `server/legal/privacy.html`
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `values-vi/strings.xml`, `apps/expenses/ui/src/main/kotlin/ExpensesApi.kt` (`EXPENSES_MESSAGES` only), `web/src/apps/expenses/expensesLogic.ts` (`EXPENSES_MESSAGES` only)
- Test: `apps/expenses/tests/test_expenses_budgets.py` (append), `apps/expenses/tests/test_expenses_categories.py` (append)

**Interfaces:**
- Consumes: Task 1's `budgets.*`, `ledger.month_budgets`, `models.BudgetIn` and `models.CurrencyBudget`.
- Produces:
  - `GET /expenses?month=M&today=YYYY-MM-DD` → `ExpenseMonth.budgets`. A `today` more than 1 day from server UTC → 422 `expenses_bad_day`.
  - `PUT /budgets/{currency}?month=M` with body `BudgetIn` → `CurrencyBudget` (computed with `today=None`).
  - `DELETE /budgets/{currency}?month=M` → `BudgetIn` of the limits that were active, with every current key, missing ones as 0. 404 `expenses_not_found` when none is active.
  - `CategoryDeleted.moved_limits` is filled on delete and reversed on restore.
  - New error codes `expenses_budget_incomplete` and `expenses_bad_day`.

- [ ] **Step 1: Write the failing REST tests**

Append to `apps/expenses/tests/test_expenses_budgets.py`:

```python
from datetime import UTC, date, datetime, timedelta

BUDGETS = "/v1/apps/expenses/budgets"
EXPENSES = "/v1/apps/expenses/expenses"
CATS = "/v1/apps/expenses/categories"
KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


def full(**overrides: str) -> dict:
    return {"limits": {k: "0" for k in KEYS} | overrides}


async def spend(client, amount: str, category: str, day: str, currency: str = "VND") -> dict:
    body = {"amount": amount, "currency": currency, "title": "x", "category": category, "spent_on": day}
    return (await client.post(EXPENSES, json=body)).json()


async def test_put_needs_every_category_and_only_those(expenses_client):
    assert (await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json={"limits": {"food": "1"}})).json()[
        "error"
    ]["code"] == "expenses_budget_incomplete"
    extra = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(rent="1"))
    assert extra.status_code == 422 and extra.json()["error"]["code"] == "expenses_unknown_category"
    negative = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="-1"))
    assert negative.status_code == 422


async def test_put_returns_the_currency_budget_for_that_month(expenses_client):
    await spend(expenses_client, "100000", "food", "2026-10-03")
    r = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="3000000", other="500000"))
    assert r.status_code == 200
    b = r.json()
    assert b["active"] and b["from_month"] == "2026-10" and b["total_limit"] == "3500000"
    assert b["total_spent"] == "100000" and b["remaining"] == "3400000" and b["daily_left"] is None
    assert [row["category"] for row in b["rows"]] == KEYS


async def test_the_month_read_carries_budgets_and_checks_today(expenses_client):
    today = datetime.now(UTC).date()
    month = f"{today:%Y-%m}"
    await spend(expenses_client, "100000", "food", today.isoformat())
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": month}, json=full(food="3000000"))
    page = (await expenses_client.get(EXPENSES, params={"month": month, "today": today.isoformat()})).json()
    [b] = page["budgets"]
    assert b["currency"] == "VND" and b["active"] and b["daily_left"] is not None
    far = await expenses_client.get(EXPENSES, params={"month": month, "today": (today + timedelta(days=3)).isoformat()})
    assert far.status_code == 422 and far.json()["error"]["code"] == "expenses_bad_day"
    no_day = (await expenses_client.get(EXPENSES, params={"month": month})).json()
    assert no_day["budgets"][0]["daily_left"] is None


async def test_an_edit_applies_from_its_month_on_and_earlier_months_keep_theirs(expenses_client):
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-08"}, json=full(food="1000"))
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="2000"))

    async def food_limit(month: str) -> str:
        [b] = (await expenses_client.get(EXPENSES, params={"month": month})).json()["budgets"]
        return next(r["limit"] for r in b["rows"] if r["category"] == "food")

    assert await food_limit("2026-09") == "1000"
    assert await food_limit("2026-10") == "2000"
    assert await food_limit("2026-12") == "2000"


async def test_delete_turns_it_off_and_returns_what_undo_puts_back(expenses_client):
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="3000000"))
    off = await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"})
    assert off.status_code == 200 and off.json() == full(food="3000000")
    page = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert page["budgets"] == [] or not page["budgets"][0]["active"]
    assert (await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"})).status_code == 404
    back = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=off.json())
    assert back.json()["active"]


async def test_budgets_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="1"))
    assert (await expenses_client.get(EXPENSES, params={"month": "2026-10"}, headers=other)).json()["budgets"] == []
    assert (await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"}, headers=other)).status_code == 404
```

Append to `apps/expenses/tests/test_expenses_categories.py` (it already has `custom_on`, `CATS`, `EXPENSES` and `lunch`):

```python
BUDGETS = "/v1/apps/expenses/budgets"


async def put_budget(client, month: str, **limits: str) -> None:
    keys = [c["key"] for c in (await client.get(CATS)).json()]
    body = {"limits": {k: limits.get(k, "0") for k in keys}}
    assert (await client.put(f"{BUDGETS}/VND", params={"month": month}, json=body)).status_code == 200


async def limits(client, month: str) -> dict[str, str]:
    [b] = (await client.get(EXPENSES, params={"month": month})).json()["budgets"]
    return {r["category"]: r["limit"] for r in b["rows"]}


async def test_deleting_a_category_folds_its_limit_into_other_in_every_version(expenses_client, custom_on):
    coffee = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()["key"]
    await put_budget(expenses_client, "2026-09", **{coffee: "100", "other": "50"})
    await put_budget(expenses_client, "2026-10", **{coffee: "200", "other": "50"})
    gone = (await expenses_client.delete(f"{CATS}/{coffee}")).json()
    assert sorted((m["from_month"], m["amount"]) for m in gone["moved_limits"]) == [("2026-09", "100"), ("2026-10", "200")]
    assert (await limits(expenses_client, "2026-09"))["other"] == "150"
    assert (await limits(expenses_client, "2026-10"))["other"] == "250"
    restored = await expenses_client.post(f"{CATS}/{coffee}/restore", json=gone)
    assert restored.status_code == 200
    october = await limits(expenses_client, "2026-10")
    assert october[coffee] == "200" and october["other"] == "50"


async def test_undo_never_drops_other_below_zero(expenses_client, custom_on):
    coffee = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()["key"]
    await put_budget(expenses_client, "2026-10", **{coffee: "200", "other": "50"})
    gone = (await expenses_client.delete(f"{CATS}/{coffee}")).json()
    await put_budget(expenses_client, "2026-10", other="100")  # Other lowered in between
    await expenses_client.post(f"{CATS}/{coffee}/restore", json=gone)
    october = await limits(expenses_client, "2026-10")
    assert october["other"] == "0" and october[coffee] == "200"


async def test_restore_refuses_a_negative_moved_limit(expenses_client, custom_on):
    coffee = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()["key"]
    await put_budget(expenses_client, "2026-10", **{coffee: "200"})
    gone = (await expenses_client.delete(f"{CATS}/{coffee}")).json()
    gone["moved_limits"][0]["amount"] = "-5"
    assert (await expenses_client.post(f"{CATS}/{coffee}/restore", json=gone)).status_code == 422
```

Run: `pytest apps/expenses/tests/test_expenses_budgets.py apps/expenses/tests/test_expenses_categories.py -q -p no:cacheprovider` → FAIL.

- [ ] **Step 2: Routes in `api.py`**

Imports: `from datetime import UTC, date, datetime`; `from .budgets import active_limits, check_limits, versions, write_limits`; `from .ledger import month_budgets, ...`; and models `BudgetIn, CurrencyBudget`.

```python
MonthQuery = Annotated[str, Query(pattern=MONTH_PATTERN)]
CurrencyPath = Annotated[str, Path(pattern=r"^[A-Z]{3}$")]


@router.get("/expenses", response_model=ExpenseMonth)
async def read_month(month: MonthQuery, ctx: AppContext = Ctx, today: date | None = None) -> ExpenseMonth:
    # The device's calendar day; it makes the current month's per-day and pace numbers. A day further than
    # one from the server's UTC date is a wrong clock, not a time zone.
    if today is not None and abs((today - datetime.now(UTC).date()).days) > 1:
        raise AppError("expenses_bad_day", status_code=422)
    start, end = month_range(month)
    rows = (...)  # unchanged
    current, previous = await totals(ctx, month), await totals(ctx, previous_month(month))
    return ExpenseMonth(
        items=[to_out(r) for r in rows],
        totals=current,
        previous_totals=previous,
        categories=[to_category_out(r) for r in await user_categories(ctx)],
        custom_categories=custom_categories_on(),
        budgets=await month_budgets(ctx, month, today, current, previous),
    )


@router.put("/budgets/{currency}", response_model=CurrencyBudget)
async def put_budget(currency: CurrencyPath, month: MonthQuery, body: BudgetIn, ctx: AppContext = Ctx) -> CurrencyBudget:
    keys = [r.key for r in await user_categories(ctx)]
    check_limits(keys, body.limits)
    await write_limits(ctx, currency, month, {k: body.limits[k] for k in keys})
    return next(b for b in await month_budgets(ctx, month, None) if b.currency == currency)


@router.delete("/budgets/{currency}", response_model=BudgetIn)
async def turn_off_budget(currency: CurrencyPath, month: MonthQuery, ctx: AppContext = Ctx) -> BudgetIn:
    limits = active_limits(await versions(ctx, currency), currency, month)
    if limits is None:
        raise AppError("expenses_not_found", status_code=404)
    keys = [r.key for r in await user_categories(ctx)]
    await write_limits(ctx, currency, month, None)
    # Every current category, so the Undo's PUT passes check_limits.
    return BudgetIn(limits={k: limits.get(k, Decimal(0)) for k in keys})
```

Add `from decimal import Decimal` to `api.py`.

- [ ] **Step 3: Categories carry their limits (`categories.py`)**

Add `from decimal import Decimal`, `from .budgets import versions` and the models `ExpenseBudget, MovedLimit, to_mongo`. Then:

```python
async def _fold_limits(ctx: AppContext, key: str) -> list[MovedLimit]:
    """A deleted category's limit joins Other's in every version that has it, past months included: their
    expenses moved to Other too, so every month's total stays what it was (spec §2.3)."""
    repo, moved = ctx.repo(ExpenseBudget), []
    for v in await versions(ctx):
        if v.limits is None or key not in v.limits:
            continue
        amount = v.limits.pop(key)
        v.limits[OTHER] = v.limits.get(OTHER, Decimal(0)) + amount
        await repo.update(str(v.id), to_mongo({"limits": v.limits}))
        moved.append(MovedLimit(currency=v.currency, from_month=v.from_month, amount=amount))
    return moved


async def _unfold_limits(ctx: AppContext, key: str, moved: list[MovedLimit]) -> None:
    """Undo of _fold_limits, for each version that still exists; Other never drops below 0."""
    repo = ctx.repo(ExpenseBudget)
    by_version = {(v.currency, v.from_month): v for v in await versions(ctx)}
    for m in moved:
        v = by_version.get((m.currency, m.from_month))
        if v is None or v.limits is None:
            continue
        v.limits[OTHER] = max(Decimal(0), v.limits.get(OTHER, Decimal(0)) - m.amount)
        v.limits[key] = m.amount
        await repo.update(str(v.id), to_mongo({"limits": v.limits}))
```

- In `delete_category`, after moving the expenses: `moved_limits=await _fold_limits(ctx, key)`, which replaces the `[]`. Update the `CategoryDeleted.moved_limits` comment in `models.py` from "Always empty until plan 2…" to "The limits folded into Other, per version".
- In `restore_category`, after the expenses move back: `await _unfold_limits(ctx, key, body.moved_limits)`.

- [ ] **Step 4: Strings, both clients' messages, the privacy page**

`values/strings.xml`:

```xml
    <string name="expenses_budget_incomplete">Give every category a limit, even if it is 0.</string>
    <string name="expenses_bad_day">This device\'s date looks wrong. Check it, then try again.</string>
```

`values-vi/strings.xml`:

```xml
    <string name="expenses_budget_incomplete">Hãy đặt hạn mức cho mọi danh mục, kể cả khi là 0.</string>
    <string name="expenses_bad_day">Ngày trên máy có vẻ sai. Kiểm tra lại rồi thử lại.</string>
```

- `ExpensesApi.kt` `EXPENSES_MESSAGES`: add `"expenses_budget_incomplete" to UserMessage(R.string.expenses_budget_incomplete)` and the same for `expenses_bad_day`.
- `web/src/apps/expenses/expensesLogic.ts` `EXPENSES_MESSAGES`: add the same two codes, with the shape the file already uses for the others.
- Run `uv run python tools/codegen/generate.py` so the web strings exist.
- `server/legal/privacy.html`: in the EN mini-app line (~157), after "and the expense categories you name", add ", and the monthly budgets you set". Make the matching VI change in the VI section (~43), in the same wording style as that line.

- [ ] **Step 5: Run the tests and lints**

Run, each as a single command:
- `pytest apps/expenses -q -p no:cacheprovider` → PASS.
- `uv run python tools/lint/check_isolation.py`, `uv run python tools/lint/check_composable_strings.py`, `ruff check`, `ruff format --check` → clean.
- `uv run python tools/codegen/generate.py`, then `git status --short` shows only the regenerated outputs you expect (Task 4 commits the Kotlin and TS types; commit the strings and openapi JSON here only if codegen drift would fail the gate).

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/api.py apps/expenses/service/categories.py apps/expenses/service/models.py apps/expenses/tests/test_expenses_budgets.py apps/expenses/tests/test_expenses_categories.py apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/main/kotlin/ExpensesApi.kt web/src/apps/expenses/expensesLogic.ts server/legal/privacy.html web/src/generated/strings
git commit -m "feat(expenses): set and turn off a budget per currency; a deleted category's limit moves to Other"
```

---

### Task 3: Server — budget tools, and cards that know the limit

**Files:**
- Modify: `apps/expenses/service/tools.py`
- Modify: `apps/expenses/ui/src/main/res/values{,-vi}/strings.xml` (3 tool labels), `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt` (`toolLabel`), `web/src/apps/expenses/expensesLogic.ts` (`expensesToolLabel`)
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes: `budgets.versions/active_limits/write_limits`, `ledger.month_budgets/ceil2`, and `models.Limit` / `CurrencyBudget`.
- Produces:
  - **Expense card params:** exactly 10: `expenseId, amount, currency, category, categoryName, categoryEmoji, spentOn, monthTotal, monthLimit, event`. `monthLimit` is "" when no budget is active.
  - **Budget card:** `{"app_id": "expenses", "title": <currency>, "params": {currency, totalLimit, totalSpent, dailyLeft, fromMonth, categoryCount, openBudget, event: "budget_set"}}`. `dailyLeft` is "" off the current month.
  - **Tools:**
    - `expenses.budget(currency?, month?)` → `{"month", "budgets": [CurrencyBudget + row/pace "name"]}`.
    - `expenses.budget_set(currency, limits, month?)` → `CurrencyBudget` + names + `display`. Otherwise it returns `{"error": "confirm_suggestions", "suggested": {key: amount}, "names": {key: name}}` or `unknown_category`.
    - `expenses.budget_off(currency, month?)` → `{"turned_off", "from_month"}`, or `{"error": "no_budget"}`.

- [ ] **Step 1: Write the failing tool tests**

In `test_expenses_tools.py`:
- Update `test_log_writes_and_returns_a_card_with_the_month_category_total`'s expected params with `"monthLimit": ""` (between `monthTotal` and `event`).
- Append:

```python
def budgets_module():
    return sys.modules["superin_apps.expenses.service.budgets"]


ALL = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


async def test_an_expense_card_carries_the_categorys_limit_when_a_budget_is_active(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await budgets_module().write_limits(c, "USD", "2026-10", {"food": Decimal("300")})
    out = await t.expenses_log(c, Decimal("14"), "USD", "USD", "Lunch", "food", date(2026, 10, 5))
    assert out["display"]["params"]["monthLimit"] == "300"
    other = await t.expenses_log(c, Decimal("2"), "USD", "USD", "Bus", "transport", date(2026, 10, 5))
    assert other["display"]["params"]["monthLimit"] == "0"


async def test_budget_set_with_a_missing_category_writes_nothing_and_suggests(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 10))
    await t.expenses_log(c, Decimal("2740000"), "VND", "VND", "Market", "food", date(2026, 9, 5))
    out = await t.expenses_budget_set(c, "VND", {"food": Decimal("3000000")}, "2026-10")
    assert out["error"] == "confirm_suggestions"
    assert out["suggested"] == {k: "0" for k in ALL if k != "food"}
    assert out["names"]["transport"] == "Transport"
    assert await budgets_module().versions(c) == []


async def test_budget_set_suggests_last_months_spending_for_what_is_missing(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await t.expenses_log(c, Decimal("2740000"), "VND", "VND", "Market", "food", date(2026, 9, 5))
    out = await t.expenses_budget_set(c, "VND", {"transport": Decimal("0")}, "2026-10")
    assert out["suggested"]["food"] == "2800000"


async def test_budget_set_suggests_the_current_limit_when_a_budget_is_active(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("5000000")})
    out = await t.expenses_budget_set(c, "VND", {"transport": Decimal("0")}, "2026-10")
    assert out["suggested"]["food"] == "5000000"


async def test_budget_set_takes_names_and_returns_the_budget_and_a_card(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 10))
    limits = {k: Decimal(0) for k in ALL} | {"Food": Decimal("3000000")}
    del limits["food"]
    out = await t.expenses_budget_set(c, "VND", limits, None)
    assert out["active"] and out["total_limit"] == "3000000" and out["from_month"] == "2026-10"
    assert next(r for r in out["rows"] if r["category"] == "food")["name"] == "Food"
    card = out["display"]
    assert card["app_id"] == "expenses" and card["title"] == "VND"
    assert card["params"] == {
        "currency": "VND",
        "totalLimit": "3000000",
        "totalSpent": "0",
        "dailyLeft": "136363",
        "fromMonth": "2026-10",
        "categoryCount": "7",
        "openBudget": "VND",
        "event": "budget_set",
    }


async def test_budget_set_with_an_unknown_category_lists_the_users(expenses_client, expenses_user):
    out = await tools().expenses_budget_set(ctx(expenses_user), "VND", {"rent": Decimal("1")}, "2026-10")
    assert out["error"] == "unknown_category" and [c["key"] for c in out["categories"]] == ALL


async def test_budget_reads_one_currency_with_names(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 3))  # before day 7: no projection yet
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("10")})
    await t.expenses_log(c, Decimal("3"), "USD", "USD", "x", "food", date(2026, 10, 5))
    out = await t.expenses_budget(c, "VND", "2026-10")
    assert out["month"] == "2026-10" and [b["currency"] for b in out["budgets"]] == ["VND"]
    assert out["budgets"][0]["rows"][0] == {"category": "food", "limit": "10", "spent": "0", "projected": None, "name": "Food"}


async def test_budget_off_writes_a_tombstone_and_says_when_there_is_none(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    assert (await t.expenses_budget_off(c, "VND", "2026-10")) == {"error": "no_budget"}
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("10")})
    assert await t.expenses_budget_off(c, "VND", "2026-10") == {"turned_off": "VND", "from_month": "2026-10"}
    assert budgets_module().active_limits(await budgets_module().versions(c), "VND", "2026-10") is None


async def test_budget_tools_without_a_zone_need_a_month(expenses_client, expenses_user):
    no_zone = ctx(expenses_user, timezone=None)
    assert await tools().expenses_budget(no_zone) == {"error": "timezone_unknown"}
```

`3,000,000 / (31 − 10 + 1)` floored is `136363`. Also update `test_five_tools_registered`, now `test_nine_tools_registered`: rename it `test_twelve_tools_registered` and add `expenses.budget`, `expenses.budget_set` and `expenses.budget_off`.

Run: `pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider` → FAIL.

- [ ] **Step 2: `tools.py`**

Imports: `from decimal import Decimal`; `from .budgets import active_limits, versions, write_limits`; `from .ledger import month_budgets, ...`; and models `CurrencyBudget, Limit`.

In `_card`, after `month_total`:

```python
    limits = active_limits(await versions(ctx, expense.currency), expense.currency, month_of(expense.spent_on))
```

Then add `"monthLimit": "" if limits is None else f"{limits.get(expense.category, Decimal(0)):f}",` before `"event"`.

New code, after `expenses_category_delete`:

```python
_BUDGET = (
    " A budget is per currency: a monthly limit for every one of the user's categories, 0 allowed."
    " It repeats every month; setting it for a month changes that month and the ones after, never earlier ones."
)


def _names(rows: list[ExpenseCategory]) -> dict[str, str]:
    return {r.key: _category_row(r)["name"] for r in rows}


def _named(budget: CurrencyBudget, names: dict[str, str]) -> dict:
    # Keys for the model to act on, names for it to speak.
    out = budget.model_dump(mode="json")
    for row in out["rows"]:
        row["name"] = names.get(row["category"], row["category"])
    if out["pace"]:
        out["pace"]["name"] = names.get(out["pace"]["category"], out["pace"]["category"])
    return out


def _budget_card(b: CurrencyBudget) -> dict:
    # Read only by Expenses' own ChatCard; openBudget is Content's key for landing on the editor.
    return {
        "app_id": "expenses",
        "title": b.currency,
        "params": {
            "currency": b.currency,
            "totalLimit": f"{b.total_limit:f}",
            "totalSpent": f"{b.total_spent:f}",
            "dailyLeft": "" if b.daily_left is None else f"{b.daily_left:f}",
            "fromMonth": b.from_month or "",
            "categoryCount": str(len(b.rows)),
            "openBudget": b.currency,
            "event": "budget_set",
        },
    }


async def _budget_of(ctx: AppContext, currency: str, month: str) -> CurrencyBudget | None:
    return next((b for b in await month_budgets(ctx, month, _today(ctx)) if b.currency == currency), None)


@tool(
    "expenses.budget",
    "The user's budgets for a month: per currency whether one is active, the total limit, spent and remaining,"
    " each category's limit, spending and projection, the amount left per day, and the category on pace to go"
    " over (pace). When none is active, suggested holds last month's spending per category. currency narrows"
    " it to one." + _MONTH,
    read_only=True,
)
async def expenses_budget(ctx: AppContext, currency: Currency | None = None, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    names = _names(await user_categories(ctx))
    found = [b for b in await month_budgets(ctx, month, _today(ctx)) if currency in (None, b.currency)]
    return {"month": month, "budgets": [_named(b, names) for b in found]}


@tool(
    "expenses.budget_set",
    "Set the user's budget in one currency. limits maps every category (key or name) to its monthly limit, a"
    ' decimal string such as "3000000".' + _BUDGET + " If any category is missing, nothing is saved and the"
    " result is confirm_suggestions with a suggested limit for each missing one: tell the user those numbers,"
    " apply what they change, then call again with every category. Never fill them in without the user." + _MONTH,
)
async def expenses_budget_set(
    ctx: AppContext, currency: Currency, limits: dict[CategoryRef, Limit], month: Month | None = None
) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    rows = await user_categories(ctx)
    chosen: dict[str, Decimal] = {}
    for text, amount in limits.items():
        row = find_category(rows, text)
        if row is None:
            return {"error": "unknown_category", "categories": [_category_row(r) for r in rows]}
        chosen[row.key] = amount
    missing = [r.key for r in rows if r.key not in chosen]
    if missing:
        # The server holds this line, not the description (wave-2 lesson): nothing half-set is ever saved.
        budget = await _budget_of(ctx, currency, month)
        if budget is None:
            known: dict = {}
        elif budget.active:
            known = {r.category: r.limit for r in budget.rows}
        else:
            known = budget.suggested or {}
        names = _names(rows)
        return {
            "error": "confirm_suggestions",
            "suggested": {k: f"{known.get(k, Decimal(0)):f}" for k in missing},
            "names": {k: names[k] for k in missing},
        }
    await write_limits(ctx, currency, month, chosen)
    budget = await _budget_of(ctx, currency, month)
    out = _named(budget, _names(rows))
    out["display"] = _budget_card(budget)
    return out


@tool(
    "expenses.budget_off",
    "Turn off the user's budget in one currency from a month on; earlier months keep theirs. Only when the"
    " user asked to." + _MONTH,
)
async def expenses_budget_off(ctx: AppContext, currency: Currency, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    if active_limits(await versions(ctx, currency), currency, month) is None:
        return {"error": "no_budget"}
    await write_limits(ctx, currency, month, None)
    return {"turned_off": currency, "from_month": month}
```

- Add the three tools to `TOOLS`.
- If the tool decorator cannot build a JSON schema for `dict[CategoryRef, Limit]`, use `dict[str, Limit]`; the name check happens in `find_category` anyway. Record that in the report.
- `{known.get(k, ...):f}` assumes `Decimal` values: `budget.suggested` and row limits are `Decimal` after model construction.

- [ ] **Step 3: Tool labels**

Add strings in `values/` and `values-vi/`, matching the existing `expenses_tool_*` style (read those first):

```xml
    <string name="expenses_tool_budget">Checked your budget</string>
    <string name="expenses_tool_budget_set">Set your budget</string>
    <string name="expenses_tool_budget_off">Turned off a budget</string>
```

```xml
    <string name="expenses_tool_budget">Đã xem ngân sách</string>
    <string name="expenses_tool_budget_set">Đã đặt ngân sách</string>
    <string name="expenses_tool_budget_off">Đã tắt một ngân sách</string>
```

- `ExpensesAppEntry.toolLabel`: add the three `when` branches.
- `expensesToolLabel` in `expensesLogic.ts`: add the same three.
- Run `uv run python tools/codegen/generate.py`.

- [ ] **Step 4: Run the tests, the lints and the language eval**

- `pytest apps/expenses -q -p no:cacheprovider` → PASS.
- `check_isolation`, `ruff check`, `ruff format --check` → clean.
- `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 3 --mongo mongodb://localhost:27024` → every case as before (110/110 on master since 6870eec6, so scaled to 3 runs it should be all passes). A regression → reword the new descriptions; never weaken the eval.

- [ ] **Step 5: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt web/src/apps/expenses/expensesLogic.ts web/src/generated/strings
git commit -m "feat(expenses): read, set and turn off a budget from chat; the expense card knows the limit"
```

---

### Task 4: Codegen and the Android data layer

**Files:**
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/**`, `web/openapi.json`, `web/src/generated/api.d.ts`, `web/src/generated/strings/*`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesApi.kt`, `ExpensesViewModel.kt`, `ExpensesScreen.kt` (compile fixes only), and web `expensesApi.ts`, `ExpensesController.ts` (compile and contract only)
- Test: `apps/expenses/ui/src/test/kotlin/ExpensesViewModelTest.kt`, `ExpensesRouteTest.kt`; `web/src/apps/expenses/ExpensesController.test.ts`

**Interfaces:**
- Produces (Tasks 5–6 rely on these):
  - **Kotlin generated types:** `BudgetIn(limits: Map<String, String>)`, `BudgetRow(category, limit, spent, projected: String? = null)`, `BudgetPace(category, over)`, `CurrencyBudget(currency, active, totalLimit, totalSpent, remaining, rows, fromMonth?, dailyLeft?, pace?, suggested: Map<String,String>?)`, and `ExpenseMonth.budgets: List<CurrencyBudget>`. Always construct them with **named arguments**.
  - **`ExpensesApi`:**
    - `month(month: YearMonth, today: LocalDate): ExpenseMonth` (query `month` and `today`).
    - `putBudget(currency: String, month: YearMonth, input: BudgetIn): CurrencyBudget`.
    - `deleteBudget(currency: String, month: YearMonth): BudgetIn`.
  - **`ExpensesContent`:**
    - `budgets: List<CurrencyBudget> = emptyList()`.
    - `currencies` now `= budgets.map { it.currency }`.
    - `selectedBudget: CurrencyBudget?`.
    - `isCurrentMonth: Boolean`.
  - **`ExpensesViewModel`:**
    - `saveBudget(currency: String, limits: Map<String, String>, onSuccess: () -> Unit = {})`.
    - `turnOffBudget(currency: String, onOff: (BudgetIn) -> Unit = {})`.
  - **Web:**
    - `ExpensesApi.month(month, today)`, `putBudget(currency, month, input)` and `deleteBudget(currency, month)`.
    - `ExpensesContent.budgets`, with `currencies()` from budgets and `selectedBudget(c)`.
    - `ExpensesController.saveBudget(currency, limits, onSuccess?)` and `turnOffBudget(currency, onOff?)`.

- [ ] **Step 1: Codegen**

Run `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. Read `apps/expenses/ui/src/main/kotlin/generated/CurrencyBudget.kt` and `BudgetIn.kt`. Confirm:
- `BudgetIn.limits` is `Map<String, String>` and required.
- `CurrencyBudget`'s optional fields are nullable.
- `ExpenseMonth.budgets` is required.

If `BudgetIn` came out as `BudgetIn-Input`/`-Output`, a field has a default: fix the model, not the generator.

- [ ] **Step 2: Write the failing ViewModel tests**

In `ExpensesViewModelTest.kt`:
- Extend the `month()` JSON fixture helper with `"budgets": []`, or a budget where a test needs one.
- Add these tests, in the file's existing MockEngine style (read it first):

```kotlin
    @Test
    fun `the month read sends the device's day and carries the budgets`() = runTest {
        // GET /expenses?month=2026-10&today=2026-10-05 → a VND budget, active
        // assert the request's url.parameters["today"] == "2026-10-05"
        // assert content.budgets.single().currency == "VND" && content.selectedCurrency == "VND"
    }

    @Test
    fun `saving a budget PUTs every limit for the viewed month, then the month reloads`() = runTest {
        // vm.previousMonth() first, so the viewed month is 2026-09
        // vm.saveBudget("VND", mapOf("food" to "3000000", "other" to "0")) { saved = true }
        // assert PUT /v1/apps/expenses/budgets/VND?month=2026-09 with body {"limits":{"food":"3000000","other":"0"}}
        // assert saved and that the month was GET again
    }

    @Test
    fun `turning a budget off hands back what DELETE returned, and saving that puts it back`() = runTest {
        // DELETE /budgets/VND?month=2026-10 → {"limits":{"food":"3000000"}}
        // vm.turnOffBudget("VND") { removed = it }; then vm.saveBudget("VND", removed.limits)
        // assert the second request is a PUT whose body equals the DELETE's response
    }

    @Test
    fun `currencies come from the budgets, so a currency spent only last month still has a chip`() = runTest {
        // budgets = [USD (spent), VND (inactive, suggested)] with items only in USD
        // assert content.currencies == listOf("USD", "VND") && content.selectedCurrency == "USD"
    }
```

Write the bodies against the file's real harness (`kta-unit-test` if available). Each test asserts what its title says. In `ExpensesRouteTest.kt`, the month JSON gains `"budgets": []`.

Run `bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q` with the JVM option (check the module's Gradle path in `settings.gradle.kts`) → FAIL (compile first).

- [ ] **Step 3: `ExpensesApi.kt`**

```kotlin
private const val BUDGETS_PATH = "/v1/apps/expenses/budgets"

    /** One month with its totals, the previous month's, the user's categories and every currency's budget.
     *  [today] is the device's day: it makes the current month's per-day and pace numbers. */
    suspend fun month(month: YearMonth, today: LocalDate): ExpenseMonth = client.get(EXPENSES_PATH) {
        url {
            parameters.append("month", month.toString())
            parameters.append("today", today.toString())
        }
    }.body()

    /** Every category's limit, for [month] onward. */
    suspend fun putBudget(currency: String, month: YearMonth, input: BudgetIn): CurrencyBudget =
        client.put("$BUDGETS_PATH/$currency") {
            url { parameters.append("month", month.toString()) }
            setBody(input)
        }.body()

    /** Off from [month] on; answers the limits that were in force, which Undo saves back. */
    suspend fun deleteBudget(currency: String, month: YearMonth): BudgetIn =
        client.delete("$BUDGETS_PATH/$currency") { url { parameters.append("month", month.toString()) } }.body()
```

- [ ] **Step 4: `ExpensesViewModel.kt`**

`ExpensesContent` gains `val budgets: List<CurrencyBudget> = emptyList()` (last), and:

```kotlin
    // A chip per currency the server budgets for: spent this month or last, or with an active budget.
    val currencies: List<String> get() = budgets.map { it.currency }
    val selectedBudget: CurrencyBudget? get() = budgets.firstOrNull { it.currency == selectedCurrency }
    val isCurrentMonth: Boolean get() = month == currentMonth
```

`load()` calls `api.month(target, today())`. `show()`:

```kotlin
        val currencies = page.budgets.map { it.currency }
        val selected = chosenCurrency?.takeIf { it in currencies }
            ?: page.items.groupingBy { it.currency }.eachCount().maxByOrNull { it.value }?.key
            ?: page.budgets.firstOrNull { it.active }?.currency
            ?: currencies.firstOrNull()
```

Then pass `page.budgets` into the content. New methods:

```kotlin
    /** Every category's limit for the viewed month onward (spec §2.3). */
    fun saveBudget(currency: String, limits: Map<String, String>, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.putBudget(currency, month, BudgetIn(limits = limits)) }

    /** [onOff] gets the limits DELETE returned; Undo saves exactly those back with [saveBudget]. */
    fun turnOffBudget(currency: String, onOff: (BudgetIn) -> Unit = {}) =
        mutate(onSuccess = {}) { onOff(api.deleteBudget(currency, month)) }
```

`ExpensesScreen.kt` keeps compiling: `content.currencies` already drives the chips and the list filter. Change nothing else there in this task.

- [ ] **Step 5: Web contract (compile only)**

`expensesApi.ts`:
- `CurrencyBudget`, `BudgetIn`, `BudgetRow` type aliases.
- `month(month, today)` sends both query params.
- `putBudget(currency, month, input)` → `PUT /v1/apps/expenses/budgets/{currency}` with `params: { path: { currency }, query: { month } }, body: input`.
- `deleteBudget(currency, month)`.

`ExpensesController.ts`:
- `ExpensesContent.budgets: CurrencyBudget[]`.
- `currencies = (c) => c.budgets.map((b) => b.currency)`.
- `selectedBudget(c)` and `isCurrentMonth(c)`.
- `load()` passes `this.today()`.
- `show()` reads `page.budgets ?? []` (defensive, as categories are) and picks `selectedCurrency` the same way as Kotlin.
- `saveBudget` / `turnOffBudget` mirror Kotlin through `mutate` (the `onOff` callback guarded by `signal.aborted`, as `deleteCategory` is).

Then `ExpensesController.test.ts`:
- Fixture `month()` gains `budgets: []`.
- Port the four Kotlin tests above **with the same titles**, in the file's style.

Run `cd web && npm run typecheck && npm run lint && npm test`.

- [ ] **Step 6: Run everything for this task**

- Gradle `ktlintCheck :apps-expenses-ui:testDebugUnitTest :app:testDebugUnitTest --tests '*AppEntryConformance*'` (with the JVM option) → green.
- Web: green.
- `check_parity.py` → green.

- [ ] **Step 7: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/generated apps/expenses/ui/src/main/kotlin/ExpensesApi.kt apps/expenses/ui/src/main/kotlin/ExpensesViewModel.kt apps/expenses/ui/src/test/kotlin/ExpensesViewModelTest.kt apps/expenses/ui/src/test/kotlin/ExpensesRouteTest.kt web/openapi.json web/src/generated web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/ExpensesController.ts web/src/apps/expenses/ExpensesController.test.ts
git commit -m "feat(expenses-ui): budgets reach both clients: the month's budgets, save and turn off"
```

---

### Task 5: Android UI — hero ring, budget bars, the budget editor, both cards

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/BudgetViews.kt`, `apps/expenses/ui/src/main/kotlin/BudgetEditor.kt`
- Modify: `ExpensesScreen.kt`, `ExpensesAppEntry.kt`, `ExpensesChatCard.kt`, `CategoriesSheet.kt` (delete-confirm text only), `strings.xml` (EN + VI), `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Color.kt` (amber)
- Test: `BudgetEditorTest.kt` (new), `BudgetViewsTest.kt` (new), `ExpensesScreenTest.kt`, `ExpensesChatCardTest.kt`, `tools/lint/parity_exceptions.txt`

**Interfaces:**
- Consumes (Task 4): `ExpensesContent.budgets/selectedBudget/isCurrentMonth`, the VM's `saveBudget`/`turnOffBudget`, and `CurrencyBudget`/`BudgetRow`/`BudgetIn`. Plan 1's `lookOf`, `CategoryGlyph`, `CategoriesSheet` and `formatMoney`.
- Produces (Task 6 mirrors these names on web):
  - **`BudgetDraft`:**
    - `BudgetDraft(limits: Map<String, String>) : Serializable`, with `isValid`, `total: BigDecimal` and `toLimits(): Map<String, String>`.
    - `BudgetDraft.parse(text): BigDecimal?`.
    - `BudgetDraft.of(budget, categories)`: active → each row's limit; not active → `suggested`; a category with neither → "".
  - **`BarTone`** (`Normal`, `Warning`, `Over`) and `barTone(spent: String, limit: String): BarTone`: Over when `spent > limit`, or spent > 0 with a 0 limit; Warning from 80%.
  - **Composables:**
    - `BudgetHero(budget, isCurrentMonth, categories, locale, onOpen)`.
    - `BudgetCategoryCard(budget, categories, locale)`.
    - `BudgetEditorSheet(...)`.
    - `BudgetChatCard(...)`.
  - **Parsers:**
    - `budgetCardOf(card: ChatCard): BudgetCard?`.
    - `ExpenseCard.monthLimit: String?`.
  - **Route:** `ExpensesRoute(vm, editExpenseId, editMonth, openBudget: String?)`.
- Strings (EN `values/`, VI `values-vi/`). Before choosing wording, read the existing Expenses strings; the VI forms below follow them:

| name | EN | VI |
|---|---|---|
| `expenses_budget_set` | Set a budget | Đặt ngân sách |
| `expenses_budget_title` | Budget %1$s | Ngân sách %1$s |
| `expenses_budget_applies` | Applies from %1$s onward · earlier months keep theirs | Áp dụng từ %1$s trở đi · các tháng trước giữ nguyên |
| `expenses_budget_total` | Total | Tổng |
| `expenses_budget_spent_hint` | Spent %1$s in %2$s | Đã chi %1$s trong %2$s |
| `expenses_budget_suggested` | Suggested from %1$s — review, then Save | Gợi ý từ %1$s — xem lại rồi Lưu |
| `expenses_budget_turn_off` | Turn off budget %1$s | Tắt ngân sách %1$s |
| `expenses_budget_turned_off` | Budget %1$s turned off | Đã tắt ngân sách %1$s |
| `expenses_budget_left` | left | còn lại |
| `expenses_budget_over` | over | vượt |
| `expenses_budget_spent_of` | %1$s / %2$s | %1$s / %2$s |
| `expenses_budget_daily` | %1$s a day left | Còn %1$s mỗi ngày |
| `expenses_budget_pace` | %1$s: on pace to go ~%2$s over | %1$s: theo đà này sẽ vượt ~%2$s |
| `expenses_budget_ring_left` | %1$s left of %2$s | Còn %1$s trên %2$s |
| `expenses_budget_ring_over` | %1$s over %2$s | Vượt %1$s so với %2$s |
| `expenses_budget_row_over` | Over %1$s | Vượt %1$s |
| `expenses_category_delete_body_budget` | Its expenses move to %1$s. Its limit is added to %1$s\'s, so the total stays the same. | Các khoản chi chuyển sang %1$s. Hạn mức của nó được cộng vào %1$s nên tổng không đổi. |
| `expenses_card_budget_left` | %1$s / %2$s · %3$s left | %1$s / %2$s · còn %3$s |
| `expenses_card_budget_over` | %1$s / %2$s · %3$s over | %1$s / %2$s · vượt %3$s |
| `expenses_card_budget_set` | Budget set | Đã đặt ngân sách |
| `expenses_card_budget_scope` (plurals one/other) | From %1$s · %2$d category / categories | Từ %1$s · %2$d danh mục |
| `expenses_card_budget_spent` | Spent %1$s · %2$s a day left | Đã chi %1$s · còn %2$s mỗi ngày |
| `expenses_card_budget_spent_only` | Spent %1$s | Đã chi %1$s |
| `expenses_card_open_budget` | Open | Mở |

- [ ] **Step 1: The amber token**

In `Color.kt`, `SuperinColors` gains `val amber: Color` (after `redSoft`). Set it to `amber = Color(0xFFB45309)` in Light and `amber = Color(0xFFFBBF24)` in Dark.

Then run `uv run python tools/codegen/generate.py`. `web/src/generated/tokens.css` gains `--c-amber`. If `globals.css` maps `--c-red` to a Tailwind colour, map `--c-amber` the same way (Task 6 uses it, but the token lands here so both clients share it).

Then run `:platform-sdk:testDebugUnitTest` (goldens verify). An unused field changes no preview, so they stay green.

- [ ] **Step 2: Write the failing tests**

`BudgetEditorTest.kt` (plain JUnit, like `ExpenseEditorTest.kt`'s draft tests):

```kotlin
    @Test fun `a limit is a number of at least 0 with up to two decimals`()
    // parse("0")==0, parse("3,000.5")==null (one separator only: "3000,5" → 3000.5), parse("-1")==null, parse("1.234")==null

    @Test fun `the total is the sum of every valid limit`()
    // BudgetDraft(mapOf("food" to "100", "other" to "0.5")).total == BigDecimal("100.5")

    @Test fun `an empty or bad limit makes the draft invalid`()

    @Test fun `an active budget opens on its limits, an inactive one on its suggestions`()
    // of(active budget rows food=3000000) → limits["food"]=="3000000"; of(inactive, suggested food=2800000) → "2800000";
    // a category in neither → ""; amounts are shown without trailing zeros ("15.00" → "15")

    @Test fun `bar tones are normal below 80 percent, warning from 80, over above the limit or on a 0 limit`()
    // barTone("79","100")==Normal, ("80","100")==Warning, ("101","100")==Over, ("1","0")==Over, ("0","0")==Normal
```

`BudgetViewsTest.kt` (Robolectric + compose rule, like `CategoriesSheetTest.kt`):

```kotlin
    @Test fun `the hero shows what is left with the ring's description, and opens the editor`()
    @Test fun `an over budget reads over in the ring`()
    @Test fun `the per-day line and the pace pill show only in the current month`()
    @Test fun `the category card shows spent over limit for every category and Over under an overspent one`()
```

`ExpensesScreenTest.kt` additions:

```kotlin
    @Test fun `without an active budget the month offers Set a budget, which opens the editor on the suggestions`()
    @Test fun `saving the budget editor calls onSaveBudget with every limit and closes it`()
    @Test fun `turning a budget off closes the editor and its Undo saves the returned limits back`()
    @Test fun `openBudget opens that currency's editor once the month is loaded, and only once`()
    @Test fun `Manage categories in the budget editor swaps it for the categories sheet`()
    @Test fun `a month with budgets but no expenses shows the summary, not the empty state`()
```

`ExpensesChatCardTest.kt` additions:

```kotlin
    @Test fun `a card with a month limit shows the limit line, left or over`()
    @Test fun `a card from before budgets has no limit line`()
    @Test fun `a budget card parses its params and an expense card is not a budget card`()
    @Test fun `the budget card shows the total, the scope and the per-day line, and Open opens the budget`()
```

Write the bodies (`kta-unit-test` when available) so each asserts its title. Use `onNodeWithText` against the EN strings and `onNodeWithContentDescription` for the ring.

Run Gradle `:apps-expenses-ui:testDebugUnitTest` → FAIL.

- [ ] **Step 3: `BudgetEditor.kt`: the draft and the sheet**

```kotlin
/** The budget editor's fields: one limit per category key, as typed. Strings only, so rememberSaveable keeps it. */
internal data class BudgetDraft(val limits: Map<String, String>) : Serializable {
    val isValid: Boolean get() = limits.isNotEmpty() && limits.values.all { parse(it) != null }

    /** The live Total: every limit that parses; a bad one counts as nothing until fixed. */
    val total: BigDecimal get() = limits.values.mapNotNull(::parse).fold(BigDecimal.ZERO, BigDecimal::add)

    /** The PUT's limits: plain decimal strings, never "3E+6". */
    fun toLimits(): Map<String, String> = limits.mapValues { parse(it.value)!!.toPlainString() }

    companion object {
        // The server's Limit (models.py): >= 0, 2 decimals, 12 digits.
        fun parse(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 && it.scale() <= 2 && it.precision() - it.scale() <= 10 }

        /** An active budget opens on its limits; an inactive one on last month's spending (spec §3.3). */
        fun of(budget: CurrencyBudget, categories: List<CategoryOut>): BudgetDraft {
            val known = if (budget.active) budget.rows.associate { it.category to it.limit } else budget.suggested.orEmpty()
            return BudgetDraft(categories.associate { it.key to known[it.key]?.let(::shown).orEmpty() })
        }

        private fun shown(amount: String) = BigDecimal(amount).stripTrailingZeros().toPlainString()
    }
}
```

`BudgetEditorSheet` follows `ExpenseEditorSheet`'s shape: `SuperinEditorSheet(dirty, onDismiss)` → a scrolling `Column` with `imePadding()`. Parameters:

```kotlin
@Composable
internal fun BudgetEditorSheet(
    currency: String,
    month: YearMonth,
    budget: CurrencyBudget,
    categories: List<CategoryOut>,
    previous: CurrencyTotal?,          // the previous month's spending per category, for the hints
    draft: BudgetDraft,
    onDraft: (BudgetDraft) -> Unit,
    dirty: Boolean,
    error: UserMessage?,
    onSave: () -> Unit,
    onTurnOff: (() -> Unit)?,          // null when no budget is active
    onManageCategories: () -> Unit,
    onDismiss: () -> Unit,
)
```

Top to bottom:
1. A header row: the `titleLarge` heading "Budget VND" with `semantics { heading() }`, then a `Button` Save (`enabled = draft.isValid`, `PillShape`).
2. The note `expenses_budget_applies` with the month name (`LLLL yyyy`, locale).
3. An `AnimatedRow` banner `expenses_budget_suggested`, shown when `!budget.active`, naming the previous month.
4. A Total row: the `expenses_budget_total` label and `formatMoney(draft.total.toPlainString(), currency, locale)`, cross-faded on change.
5. An `InsetGroup` with one row per category in order: `CategoryGlyph(lookOf(key))`, the label, the hint `expenses_budget_spent_hint` from `previous.byCategory` when that is > 0, and a `TextField` (`KeyboardType.Decimal`, `insetFieldColors()`, the row's label as content description) writing `draft.copy(limits = draft.limits + (key to it))`. Separators go between rows.
6. A `SettingsRow` "Manage categories" → `onManageCategories`.
7. `onTurnOff?.let`: a destructive text button `expenses_budget_turn_off`.
8. `error?.let { SuperinInlineError(it) }`.

Light and dark `@Preview`s: an active one, and an inactive one with suggestions.

- [ ] **Step 4: `BudgetViews.kt`: hero, ring, category card, tone**

```kotlin
internal enum class BarTone { Normal, Warning, Over }

/** Spec §3.1: primary under 80%, amber from 80%, red over; spending under a 0 limit is over. */
internal fun barTone(spent: String, limit: String): BarTone {
    val s = BigDecimal(spent)
    val l = BigDecimal(limit)
    return when {
        s > l -> BarTone.Over
        l.signum() > 0 && s.multiply(BigDecimal.TEN) >= l.multiply(BigDecimal(8)) -> BarTone.Warning
        else -> BarTone.Normal
    }
}

@Composable
internal fun BarTone.color(): Color = when (this) {
    BarTone.Normal -> MaterialTheme.colorScheme.primary
    BarTone.Warning -> SuperinTheme.colors.amber
    BarTone.Over -> MaterialTheme.colorScheme.error
}

/** spent / limit as a layout fraction in 0..1; the one place a float is right. */
internal fun fractionOf(spent: String, limit: String): Float {
    val l = BigDecimal(limit)
    if (l.signum() <= 0) return if (BigDecimal(spent).signum() > 0) 1f else 0f
    return BigDecimal(spent).divide(l, MathContext.DECIMAL32).toFloat().coerceIn(0f, 1f)
}
```

`BudgetRing(fraction, tone, contentDescription, content)`:
- A 112 dp `Box` that `drawBehind`s two arcs from −90°: a `SuperinTheme.colors.grayFill` track at 360°, and the tone colour at `360 × sweep`.
- Stroke 10 dp, `StrokeCap.Round`.
- `sweep` comes from `animateFloatAsState(fraction, Motion.medium())` and the colour from `animateColorAsState(tone.color())`.
- `Modifier.semantics { this.contentDescription = … }` on the ring, and the content centred inside.

`BudgetHero(budget, isCurrentMonth, categories, locale, onOpen)`:
- A `RaisedCard`, `clickable(role = Role.Button, onClick = onOpen)`.
- Inside, a `Row`: the ring (with the remaining amount in `titleLarge`, plus "left" in `labelMedium`, or the absolute over amount plus "over" in `colorScheme.error`) and a `Column` with:
  - `expenses_budget_spent_of(spent, limit)`.
  - The daily line, `AnimatedRow(budget.dailyLeft.takeIf { isCurrentMonth })`.
  - The pace pill, `AnimatedRow(budget.pace.takeIf { isCurrentMonth })`, on an amber-tinted pill with `expenses_budget_pace(label of pace.category, formatMoney(pace.over))`.
- The ring's description is `expenses_budget_ring_left` or `expenses_budget_ring_over`.

`BudgetCategoryCard(budget, categories, locale)`:
- The `CategoryCard` shape from `ExpensesScreen.kt`, with one row per `budget.rows` (already in the user's order).
- Each row shows the glyph, the label and `spent / limit`, and a bar with `fillMaxWidth(animated fraction)` in `animateColorAsState(tone.color())`.
- Under an Over row, `AnimatedRow` `expenses_budget_row_over(formatMoney(spent − limit))` in `colorScheme.error`.

- [ ] **Step 5: Screen wiring (`ExpensesScreen.kt`)**

- **Route:** `ExpensesRoute(vm, editExpenseId, editMonth, openBudget: String?)`. It keeps `pendingBudget` in `rememberSaveable(openBudget)` the way it keeps `pendingEdit`. It passes `openBudget = pendingBudget`, `onOpenBudgetConsumed`, `onSaveBudget = vm::saveBudget` and `onTurnOffBudget = vm::turnOffBudget` to the Screen.
- **Screen state:**
  - `budgetFor: String?`, `budgetSeed`/`budgetDraft: BudgetDraft?` and `budgetAttempted`, all `rememberSaveable`.
  - `inlineError` also covers `budgetFor != null && budgetAttempted`.
  - `openBudgetEditor(currency)`:
    - Sheets never stack, so close the expense editor and the categories sheet first.
    - Then set `budgetFor` and seed `BudgetDraft.of(budget, categories)`.
  - `closeBudget()` mirrors `closeEditor()`.
  - `LaunchedEffect(openBudget, loaded?.budgets)`: once the currency is in `budgets`, call `onSelectCurrency(it)`, open its editor and call `onOpenBudgetConsumed()`.
- **Turn off:** `onTurnOffBudget(currency) { removed -> closeBudget(); snackbar(expenses_budget_turned_off(currency), Undo) → onSaveBudget(currency, removed.limits) {} }`. Use the same `scope.launch` / dismiss-then-show pattern as `deleteCategory`.
- **Manage categories from the editor:** `closeBudget()`, then `managing = true` (plan 2 deviation 4).
- **`ExpensesList`:**
  - Show the empty state only when `content.items.isEmpty() && content.budgets.isEmpty()`.
  - With no items but budgets present, show the `"summary"` item and the manage row.
- **`MonthSummary`:**
  - Currency chips unchanged; they now come from budgets.
  - `val budget = content.selectedBudget`.
  - `AnimatedContent(budget?.active == true)` swaps the two heroes. Active: `BudgetHero(…, onOpen = { openBudget(budget.currency) })` and `BudgetCategoryCard`. Inactive: today's total, the comparison line and a `FilledTonalButton` "Set a budget" (shown when `budget != null`, opening the editor on the suggestions), plus today's `CategoryCard` when there is spending.
  - When there is no `selectedTotal` (no spending this month), the total shows `formatMoney("0", currency)`.
- **Category delete:** `CategoriesSheet`'s delete-confirm body is `expenses_category_delete_body_budget(otherName)` when any budget is active, otherwise the existing text. Pass a `budgetActive: Boolean` in.
- **`@Preview`s:** add active (light and dark), over budget, and no budget with Set a budget.

- [ ] **Step 6: Cards (`ExpensesChatCard.kt`, `ExpensesAppEntry.kt`)**

`ExpenseCard` gains `val monthLimit: String? = null`, parsed from `p["monthLimit"]?.takeIf { it.toBigDecimalOrNull() != null }`. That is `null` for "" and for old cards.

When it is set, under the month line, show:
- a bar of `fractionOf(monthTotal, monthLimit)` with `barTone`;
- `expenses_card_budget_left(total, limit, left)`, or `_over(…, over)` in `colorScheme.error`.

The card's month line stays as it is.

`BudgetCard(currency, totalLimit, totalSpent, dailyLeft: String?, fromMonth: YearMonth, categoryCount: Int, cardId: String?)`:
- `budgetCardOf(card)` returns non-null only for `params["event"] == "budget_set"` with every field parseable.
- `BudgetChatCard(card, today, onOpen)` is an `ActionCard`:
  - app icon, accent, `appName`, event `expenses_card_budget_set`;
  - body:
    - `headlineSmall` "Budget VND", then `formatMoney(totalLimit)`;
    - `expenses_card_budget_scope` (plural; month as `LLLL yyyy`);
    - a bar of spent over limit;
    - `expenses_card_budget_spent` when `dailyLeft != null`, else `_spent_only`;
  - action Open → `onOpen`.
- There is no Delete and no ViewModel: nothing on this card writes.

`ExpensesAppEntry.ChatCard` tries `expenseCardOf(card)`, then `budgetCardOf(card)`, then falls back to `DefaultChatCard`. `Content` passes `openBudget = params["openBudget"]`, and the comment names the key's source (`tools.py _budget_card`).

- [ ] **Step 7: Parity exceptions, run everything**

- Add `parity_exceptions.txt` lines for every new Compose-only test title in `BudgetViewsTest.kt`, `ExpensesScreenTest.kt` and `ExpensesChatCardTest.kt` that the web will not port.
- `BudgetEditorTest.kt`'s pure tests **are** ported in Task 6. Leave them out of the exceptions file, and expect `check_parity.py` to fail until Task 6 adds the web file that names `BudgetEditorTest.kt`. If you want this task's run green, run the lint after Task 6. Otherwise add the five exceptions now and delete them in Task 6.
- Gradle (JVM option, unsandboxed): `ktlintCheck :apps-expenses-ui:testDebugUnitTest lintDebug :platform-sdk:testDebugUnitTest` → green. Also run `uv run python tools/lint/check_composable_strings.py`.

- [ ] **Step 8: Commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Color.kt web/src/generated/tokens.css apps/expenses/ui/src/main/kotlin/BudgetViews.kt apps/expenses/ui/src/main/kotlin/BudgetEditor.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/kotlin/CategoriesSheet.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/test/kotlin web/src/generated/strings tools/lint/parity_exceptions.txt
git commit -m "feat(expenses-ui): the month against its budget: hero ring, budget bars, the budget editor and cards"
```

---

### Task 6: Web parity

**Files:**
- Create: `web/src/apps/expenses/BudgetViews.tsx`, `web/src/apps/expenses/BudgetEditorSheet.tsx`, `web/src/apps/expenses/BudgetChatCard.tsx`
- Modify: `expensesLogic.ts`, `ExpensesScreen.tsx`, `ExpensesChatCard.tsx`, `ExpensesAppEntry.ts` (if the card switch lives there), `CategoriesSheet.tsx` (delete body), `web/src/app/globals.css` (amber, if not already done)
- Test: `expensesLogic.test.ts`, `ExpensesController.test.ts`, `ExpenseCardController.test.ts` as needed; `tools/lint/parity_exceptions.txt`

**Interfaces:**
- Consumes: Task 4's controller and API, Task 5's names and behaviour. Android is the reference, read side by side: `BudgetEditor.kt`, `BudgetViews.kt`, `ExpensesScreen.kt`, `ExpensesChatCard.kt`.
- Produces, in `expensesLogic.ts`:
  - `type BudgetDraft = { limits: Record<string, string> }`, `parseLimit(text): Decimal | null` (with the file's existing decimal helper, never `Number` for money), `budgetDraftOf(budget, categories)`, `budgetDraftValid(d)`, `budgetDraftTotal(d): string`, `budgetDraftToLimits(d)`;
  - `type BarTone = "normal" | "warning" | "over"`, `barTone(spent, limit)`, `fractionOf(spent, limit): number`;
  - `ExpenseCard.monthLimit: string | null`;
  - `type BudgetCard`, `budgetCardOf(card)`.

- [ ] **Step 1: Port the pure tests first**

Port `BudgetEditorTest.kt`'s five tests into `expensesLogic.test.ts` with **identical titles**, under a `// BudgetEditorTest.kt` comment, so `check_parity` pairs them. Port the new pure card-parse tests from `ExpensesChatCardTest.kt` with their titles where the web has the same logic. That covers "a budget card parses its params and an expense card is not a budget card", and the limit-line text choice if it is pure on web. Run `npm test -- expenses` → FAIL.

- [ ] **Step 2: Logic**

Implement the `expensesLogic.ts` functions so they behave exactly like the Kotlin ones:
- `"3000,5"` reads as `3000.5`; `"3,000.5"` is invalid.
- Trailing zeros are stripped when a draft is built from a budget.
- `barTone` has the same thresholds as Kotlin.

The decimal helper the file already uses for `comparisonOf` decides the arithmetic.

- [ ] **Step 3: Views**

`BudgetViews.tsx`:
- **`BudgetRing`:** an SVG `<circle>` track plus progress with `strokeDasharray`. It animates `strokeDashoffset` and colour through `motion`, carries `role="img"` with an `aria-label` from `expenses_budget_ring_left`/`_over`, and its centre holds the amount and label.
- **`BudgetHero`:** a `RaisedCard` button containing the ring, the spent-of line, and the daily line and pace pill (each in `AnimatedRow`, current month only).
- **`BudgetCategoryCard`:** bars with width and colour animated (`bg-tint` / `bg-amber` / `bg-red` per tone), and "Over X" in an `AnimatedRow`.

`BudgetEditorSheet.tsx`:
- Built on `EditorSheet`, in the `ExpenseEditorSheet.tsx` shape: title, Save, the applies note, the suggested banner, a live Total (`FadeSwap`), one `InsetTextField` per category (`inputMode="decimal"`, `aria-label` the label, the spent hint as its secondary text), "Manage categories" and "Turn off budget X".
- An inline error, and `dirty` passed through.

- [ ] **Step 4: Screen**

`ExpensesRoute` in `ExpensesScreen.tsx`:
- **State:** add the budget editor state (`{ currency, seed, draft, attempted, open }`, closed with `open: false` as the expense editor is) and the `openBudget` param (pending until the currency is in `budgets`, then `selectCurrency` + open, once).
- **Turn off:** the snackbar with Undo calls `c.saveBudget(currency, removed.limits)`.
- **Manage categories:** this swap closes the budget sheet and opens the categories sheet.
- **`inlineError`:** also covers an attempted budget save.

`ExpensesList` / `MonthSummary` mirror Kotlin:
- the empty state only with no items and no budgets;
- a hero swap (`AnimatePresence` / `FadeSwap`) between `BudgetHero` + `BudgetCategoryCard` and today's total + comparison + "Set a budget" + `CategoryCard`.

`CategoriesSheet.tsx`: the delete body becomes `expenses_category_delete_body_budget` when a budget is active.

- [ ] **Step 5: Cards**

`ExpensesChatCard.tsx` adds the limit bar and line when `monthLimit` is set. `BudgetChatCard.tsx` is a read-only `ActionCard` with Open. The app entry's `ChatCard` tries `expenseCardOf`, then `budgetCardOf`, then the default card, and `Content` reads `params.openBudget`.

- [ ] **Step 6: Parity, run everything**

- Remove any temporary `BudgetEditorTest.kt` exceptions Task 5 added. Every remaining Kotlin title has either a web test with the same title or an exception with the reason.
- Run `uv run python tools/lint/check_parity.py` → exit 0.
- Run `cd web && npm run typecheck && npm run lint && npm test && npm run build` → green.

- [ ] **Step 7: Commit**

```bash
git add web/src/apps/expenses web/src/app/globals.css tools/lint/parity_exceptions.txt
git commit -m "feat(web): budgets on the web: hero ring, budget bars, the editor and both cards"
```

---

### Task 7: Gates, on device, language eval

**Files:** none new (fixes only, if something fails).

- [ ] **Step 1: Full local gate.** Close the emulator first. Run `bash tools/local/gate.sh all` (it starts its own Mongo on :27019 only if that container is not already running; if a peer session holds :27019, wait for it). Expected: backend, android and web all green.

- [ ] **Step 2: On device.**
  - **Setup:**
    - Boot the headless emulator: `emulator -avd Pixel_4 -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect`.
    - Start the backend on :8000 against the private Mongo :27024 (`SUPERIN_MONGODB_URI`, `SUPERIN_MONGO_DB=superin_device`).
    - Run `adb reverse tcp:8000 tcp:8000`.
    - Build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` with the JVM option.
    - Install with `adb install -r`, uninstalling a Play build first.
    - Sign in. Grant the user premium in that DB's `entitlements` (`premium_until` in the future).
  - **Walkthrough:**
    1. Log two VND expenses last month and one this month. The month shows a "Set a budget" button. The editor opens prefilled from last month with the "Suggested from …" banner. Change Food, and the Total follows. Save. The hero ring appears with "left", "a day left" and the bars.
    2. Spend past 80% and then past 100% in one category: the bar turns amber, then red with "Over X". The hero reads "over" when the total is past.
    3. In chat, send "đặt ngân sách VND: ăn uống 3 triệu". The agent asks about the other categories with suggested numbers; confirm. The budget card appears, and Open lands on the editor.
    4. In chat, send "cà phê 60k". The expense card shows the limit bar and the "… left" line.
    5. Turn the budget off from the editor. A snackbar appears; Undo brings the hero back.
    6. Step to the previous month. It keeps its own limits, with no per-day line and no pace pill.
  - Save screenshots to `.superpowers/screens/budget/plan2-*.png` and list their paths for the owner.

- [ ] **Step 3: Language eval.** Run `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 5 --mongo mongodb://localhost:27024`. Expected: every case passes, as on master before this plan.

- [ ] **Step 4:** Commit any gate fixes with explicit paths, then hand back to the controller.
