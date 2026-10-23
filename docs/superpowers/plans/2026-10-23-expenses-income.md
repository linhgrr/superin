# Expenses Phase 4 — Income-lite — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expenses answers "how much of this month's money is left?". The user records what came in ("nhận lương 20tr"), and the Spending view shows a month card for the ring's currency with four figures: Income, Spent, Into funds and Left, where Left = Income − Spent − Into funds. Incomes are dated entries with a title, shown as "+₫X" rows in their day, edited in their own sheet with Undo on delete, and logged from chat with `expenses.income`. All of this ships on Android and web.

**Architecture:**
- **Server:**
  - A new collection `expenses.incomes` (`ExpenseIncome`) and a new module `apps/expenses/service/incomes.py` for its writes (create, a whole-edit PUT, delete, restore through `ScopedRepo.restore`) and its two reads (the month's rows, the month's sums per currency).
  - The maths are pure functions in `ledger.py`: `into_funds(goals, month)` sums the month's signed contributions per goal currency; `month_figures(...)` builds `MonthFigures{currency, income, spent, into_funds, left, fund_spent}` from the income sums, `totals(...)` and `totals(..., budgeted=True)`. `figures_of(ctx, month)` runs them over the user's data.
  - `GET /expenses?month=` gains `incomes` and `figures` (response-only, defaulted to `None`). `month_budgets` gains `also`, through which the month read passes its figures' currencies, so an income-only month has its currency chip.
  - Chat: `expenses.income(amount, title, currency?, date?)` logs one income and answers the income card (7 params). `expenses.summary` gains `figures`. Three "not an income" sentences and a mirror sentence on `expenses.log`.
- **Clients:**
  - `ExpensesContent` gains `incomes` and `figures` (null from an older server, which then shows no month card and no income rows).
  - Pure logic, identical on both clients: `IncomeDraft`, `monthCardOf(content)` (null, Prompt or the four figures), `dayRowsOf(content)` (incomes first within a day, keys `income-<id>`), `incomeCardOf(card)`, `incomeTargetOf(params)`.
  - UI: the Spending list's `summary` item splits into `summary` (chips and hero), `month-card` and `by-category`, so the card sits between the hero and "By category" as its own keyed item. Income rows join the day groups. The income sheet mirrors the expense editor. The income chat card opens Spending on its month with the sheet open.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-23-expenses-income-design.md` (approved by the owner proxy; its review is `.superpowers/brainstorm/phase4-spec-review.md`, whose 11 changes the spec already carries). Read the spec and this plan's Global Constraints before any task. The model for this plan's shape is `docs/superpowers/plans/2026-10-23-expenses-funds-spend.md` (funds plan 2, merged as `00ccfe40`).

## Global Constraints

- **The spec's Settled list (do not reopen):**
  - **Entries only.** An income is a dated amount with a title. No kinds, schedules, accounts or FX.
  - **Spent is the budgeted figure.** Fund expenses are out: `totals(budgeted=True)`'s total, the number the budget ring shows. Without an active budget the hero's total (`totals`) keeps fund expenses, which is why §4.2's muted "not counting … from funds" line exists. Spending from a fund never moves Left.
  - **"Into funds" is the net of the month's signed contributions** across every goal, linked or not. It never reads a balance. It is labelled "Vào quỹ" / "Into funds", never "Saved".
  - **Income changes no balance and no net worth.** Balances stay manual.
  - **No new push types.** The weekly recap is unchanged and `LIVE_PUSH_TYPES` stays empty.
  - **No chat tool edits or deletes an income.** The screen does that, with Undo.
  - **The model picks the currency** (07faeb44): with no currency, the tool answers `ask_currency` with `used`.
- **Every Phase 1–3 convention still applies (spec header):** local dates; money as decimal strings through `Money` and `Amount`; errors as `AppError("expenses_…")` (this plan adds no error code); PUT for a whole edit; restore takes exactly what DELETE returned (`IncomeIn` from `IncomeOut`, as `ExpenseIn` from `ExpenseOut`); sheets never stack; Delete closes the sheet before the screen's snackbar offers Undo; a model used as both request and response has no defaulted field; every write's date passes `check_day`.
- **Owner rules, binding:**
  - **Every UI state change animates.** The month card swaps in and out of the list with item motion (`rowMotion()` / `ViewItem`); its two states cross-fade with the height gliding; each changed figure cross-fades as the hero's total does (`Crossfade` / `FadeSwap`); the muted fund line opens and closes with `AnimatedRow`; income rows enter and leave with item motion (`itemsIndexed` keys / `motion.div key`). Nothing appears or disappears in one frame.
  - **In-screen segments follow the Store pattern** (memory `in-screen-segments-like-store.md`): the title and the switch never move; the Spending view's items keep their keys (`spending-loading`, `spending-error`, `month`, `empty`, `summary`, the days, each expense's bare id, `manage`). This plan adds `month-card`, `by-category` and `income-<id>`, never renames one.
  - **No regex or word list interprets user text.** The model picks the currency; with none, `expenses.income` answers `{"error": "ask_currency", "used": [...]}`. The server reads no message.
  - **Tools answer dicts and never raise.** A future date answers `{"error": "future_date"}` through `_is_future`; the REST `check_day` inside the create is caught and answered through `_error` (`date_too_old`).
  - **Tool descriptions are ASCII**, with the Vietnamese phrases unaccented. Every test that reads a description asserts `isascii()`.
  - `LIVE_PUSH_TYPES` stays empty. `CUSTOM_CATEGORIES` stays `False`.
  - Never commit `app-marketing-context.md`. Never bare `git stash` (use a WIP commit). Stage explicit paths only (`git add <paths>`) and check `git diff --cached --stat` before each commit. Conventional commits ending with the committing model's `Co-Authored-By: Claude … <noreply@anthropic.com>` line, as the harness states it (the commit blocks below show one model's).
- **Repo rules in `AGENTS.md` are binding.**
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`. Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Never hand-edit a `generated/` folder. Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. If `web/src/generated/tokens.css` shows as modified afterwards, that is line-ending noise: `git checkout -- web/src/generated/tokens.css`.
  - The backend never emits prose. An income's `title` is the user's data.
  - Every screen is a `<X>Route` + `<X>Screen` pair, and a Screen never receives a ViewModel. Every new sheet and view keeps light and dark `@Preview`s. No literal in `Text(` (`check_composable_strings`).
  - No new Gradle, npm or Python dependency. Prod Mongo is 4.4: `$group`/`$sum` over Decimal128 only.
- **Two clients, one behaviour (`tools/lint/check_parity.py`).** Every test added to a Kotlin test file that a web test file names is ported to the web with the **identical title**. The paired files this plan touches: `IncomeLogicTest.kt` (new; named by a `// IncomeLogicTest.kt` comment in `expensesLogic.test.ts`, whose tests also import `monthCardOf` and `dayRowsOf` from `ExpensesController.ts`), `ExpensesViewModelTest.kt` (`ExpensesController.test.ts`), `ExpensesChatCardTest.kt` and `ExpensesAppEntryTest.kt` (`expensesLogic.test.ts`). A Compose UI test in `ExpensesChatCardTest.kt` gets one `tools/lint/parity_exceptions.txt` line ("Compose UI test; the web has no component tests"), as every earlier card test did. `ExpensesScreenTest.kt` is unpaired: its tests need no web twin.
- **Copy (EN / VI), exactly.** Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`; codegen copies them to `web/src/generated/strings`. The keys:
  - tool label `expenses_tool_income` "Logged an income" / "Đã ghi thu nhập" (Task 2);
  - month card: `expenses_figure_income` "Income" / "Thu nhập"; `expenses_figure_spent` "Spent" / "Đã chi"; `expenses_figure_fund_spent` "not counting %1$s from funds" / "không tính %1$s từ quỹ"; `expenses_figure_into_funds` "Into funds" / "Vào quỹ"; `expenses_figure_left` "Left" / "Còn lại"; `expenses_figure_over` "Over by %1$s" / "Vượt %1$s"; `expenses_income_add` "＋ Income" / "＋ Thu nhập"; `expenses_income_prompt` "＋ Add income to see what's left this month" / "＋ Thêm thu nhập để biết tháng này còn bao nhiêu" (Task 4);
  - sheet: `expenses_income_new` "New income" / "Khoản thu mới"; `expenses_income_edit` "Edit income" / "Sửa khoản thu"; `expenses_income_field_title` "Source" / "Nguồn thu"; `expenses_income_deleted` "Income deleted" / "Đã xoá thu nhập" (Task 4);
  - card: `expenses_card_income_logged` "Income logged" / "Đã ghi khoản thu"; `expenses_card_income_left` "Left this month: %1$s" / "Tháng này còn lại: %1$s"; `expenses_card_income_over` "Over by %1$s this month" / "Tháng này vượt %1$s"; `expenses_card_open_income` "Open" / "Mở" (Task 4);
  - `expenses_data_expenses` gains the income clause (Task 6).
  - The Store listing gets no `expenses_ability_income` line in this plan (spec §6).
- **Old builds and old servers.**
  - Old Android builds decode `ExpenseMonth` with `ignoreUnknownKeys = true` (`PlatformJson`), never call `/incomes`, and send nothing different.
  - A new client meeting an older server reads `figures == null`: **no month card at all** (neither the four lines nor the "＋ Add income" line) and **no income rows**. Android's generated `ExpenseMonth` defaults both new fields to `null`; the web reads missing ones as none (`?? []`, `?? null`).
  - The server deploys before master is pushed (Task 7), so the new web never meets the old server.
- **Frugal evals (owner rule: evals cost the owner money).** Only the controller runs them, in Task 7, exactly as spec §5.3: routing `--runs 1 --only vi-income/luong vi-income/con-lai vi-income/tra-no vi-expense/control vi-balance/con vi-fund/rut`; language `--runs 1 --only en-expense/no-facts vi-accented/en-facts`. Implementers write eval code and never run it live. Never `--runs 5`.
- Kotlin work goes through kta-* tooling when the implementer has it: `@Composable` code → `kta-compose-developer`, Kotlin tests → `kta-unit-test`, and every Kotlin diff gets `kta-code-review`. Kotlin lines stay ≤ 120 columns (ktlint). A Compose test asserts on a node whose text is unique on screen. No duplicated `onClick` bodies. React guards read live state, not closures; web `AnimatePresence initial={false}` swallows a child's `initial`.
- **Environment (this Windows machine):**
  - **pytest:** against the private Mongo container `superin-budget-mongo` on :27024, **one session at a time**. Never :27019 (the gate's) or a port another session holds. Start it if it is not running: `docker run -d --rm --name superin-budget-mongo -p 27024:27017 mongo:7`. Run `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`.
  - **Gradle:** unsandboxed, always as `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. Without the option it fails with "Unable to establish loopback connection".
  - **Web:** `cd web && npm run typecheck && npm run lint && npm test`.
  - **Lints:** `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`, `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py`, `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands: run plain single commands.
- **Rulings settled while writing this plan.** Task 6 marks each in the spec with "(plan)":
  1. **The card's place (§4.1).** Today the `summary` item holds the chips, the hero *and* the category card, so a keyed item after it would land below "By category". The item splits on both clients: `summary` keeps the chips and the hero; a new `by-category` item holds "By category" (`BudgetCategoryCard` with an active budget, else `CategoryCard`); `month-card` sits between them. Keys are only added.
  2. **Colours (§4.2, §4.3).** The design system has no green text colour (the accent green is identity only), so "the positive colour" of an income's "+₫X" is the tint (`SuperinTheme.colors.tint` / `text-tint`), as the fund mark is. "The error colour" of "Over by" is `MaterialTheme.colorScheme.error` / `text-red`, as the ring's over figure.
  3. **Figure motion (§4.2).** Each figure cross-fades on change (`Crossfade` / `FadeSwap`), as the hero's total does; the two card states cross-fade inside `AnimatedContent` / `AnimatePresence` with the height gliding.
  4. **The empty state is unchanged.** A month with no expense, no budget, no last-month spending and no income has no currency, so it has no month card (the card is "for the ring's selected currency"). Chat can still log the first income, after which the month has its chip and its card.
  5. **`also` (§2's chip rule).** `currency_budgets` and `month_budgets` gain `also: Iterable[str] = ()`. The month read passes every figure's currency, as the spec says, so a currency whose only entry this month is a contribution gets a chip too. Every other caller passes nothing.
  6. **`fund_spent`** is the currency's whole `totals` total less its budgeted total: exactly the month's fund expenses.
  7. **The figure row for a currency that has none** (only last month's spending): the card reads it as no income, the one-line prompt.
  8. **The tool label rides with the tool (Task 2), not with the client logic.** `AppEntryConformanceTest` and `web/src/apps/registry.test.ts` fail the moment `tools.py` gains a tool without a label, so Task 2 adds both labels, their strings, and runs codegen (which also emits Task 1's models). Task 3's codegen step only verifies.
  9. **`expenses.income`'s answer** is the `IncomeOut` dict plus `left` (the month's Left in that currency after it) and `display` (the card). Its card's `title` is the income's title.
  10. **Ids in paths** use the `^[0-9a-f]{24}$` pattern, as goals and loans do: a malformed id is 422, a missing or foreign one 404.
  11. **Restore checks `check_day` before `ScopedRepo.restore` claims the one-time marker**, as `restore_loan` does, so a refused body leaves the Undo usable.
  12. **Two currencies:** income rows, like expense rows, show only the selected currency's when the month has two chips.
  13. **The income glyph** is `💵` on both clients (`INCOME_GLYPH`), drawn in the category tile's place.
  14. **The income card has no ViewModel and no Delete**, as the loan and goal cards: Open lands on Spending with the sheet. Its event line reads "Income logged"; the amount reads "+₫X" in the tint; the last line "Left this month: ₫X" or "Over by ₫X this month" in the error colour.
  15. **Web offline snapshots** of the month gain two fields, so `SNAPSHOT_VERSION` in `web/src/platform/snapshots.ts` goes from 3 to 4.

---

## File structure

```
apps/expenses/
  app.toml                              collections += "expenses.incomes"
  service/models.py                     IncomeTitle; ExpenseIncome (Document); IncomeIn; IncomeOut; MonthFigures;
                                        ExpenseMonth.incomes/figures; DOCUMENTS += ExpenseIncome
  service/incomes.py (new)              to_income_out, month_incomes, income_totals, create/edit/delete/restore_income
  service/ledger.py                     into_funds, month_figures, figures_of; currency_budgets/month_budgets(also=)
  service/api.py                        /incomes routes; the month read's incomes, figures and chips
  service/tools.py                      expenses.income + _income_card; summary.figures; log's mirror sentence
  tests/test_expenses_income.py (new)   REST, maths, chips, schemas
  tests/test_expenses_tools.py          income tool, card, summary figures, descriptions
  ui/src/main/kotlin/IncomeLogic.kt (new)   IncomeDraft, newIncome, toInput, MonthCardState, monthCardOf, DayRow,
                                        dayRowsOf, incomeKey, incomeAmountText, INCOME_EVENT, INCOME_GLYPH, typedAmount
  ui/src/main/kotlin/IncomeSheet.kt (new)   the income sheet + previews
  ui/src/main/kotlin/IncomeViews.kt (new)   MonthCard + previews
  ui/src/main/kotlin/ExpensesApi.kt     create/save/delete/restoreIncome
  ui/src/main/kotlin/ExpensesViewModel.kt   ExpensesContent.incomes/figures; the four income writes
  ui/src/main/kotlin/ExpensesChatCard.kt    IncomeCard, incomeCardOf, IncomeChatCard + previews
  ui/src/main/kotlin/ExpensesAppEntry.kt    toolLabel; ChatCard branch; IncomeTarget, incomeTargetOf; Content
  ui/src/main/kotlin/ExpenseEditor.kt   ExpenseDraft reads typedAmount/isAmount; DateFieldRow extracted
  ui/src/main/kotlin/ExpensesScreen.kt  Route's editIncomeId; the income sheet's state; split summary; IncomeRow
  ui/src/main/res/values{,-vi}/strings.xml
  ui/src/test/kotlin/IncomeLogicTest.kt (new); ExpensesViewModelTest, ExpensesChatCardTest, ExpensesAppEntryTest,
                                        ExpensesScreenTest extended
server/legal/privacy.html               the income clause (VI line 43, EN line 157), the dates (lines 27, 141)
tools/evals/tool_routing.py             State.incomes; three vi-income cases
tools/lint/parity_exceptions.txt        one line for the income card's Compose test
web/src/platform/snapshots.ts           SNAPSHOT_VERSION 4
web/src/apps/expenses/                  expensesApi (types, four calls), expensesLogic (IncomeDraft…, incomeCardOf,
                                        incomeTargetOf, toolLabel), ExpensesController (content, writes, monthCardOf,
                                        dayRowsOf), IncomeSheet.tsx (new), IncomeViews.tsx (new), IncomeChatCard.tsx
                                        (new), ExpensesChatCard.tsx, ExpensesScreen.tsx; tests
docs/superpowers/specs/2026-10-23-expenses-income-design.md   "(plan)" marks
```

---
### Task 1: Server — incomes, the month's four figures, and the chip an income brings

**Files:**
- Modify: `apps/expenses/service/models.py`, `apps/expenses/service/ledger.py`, `apps/expenses/service/api.py`, `apps/expenses/app.toml`
- Create: `apps/expenses/service/incomes.py`
- Test: `apps/expenses/tests/test_expenses_income.py` (new)

**Interfaces:**
- Consumes: `accounts.check_day(day)` (422 `expenses_future_date` / `expenses_date_too_old`), `budgets.plain_amount`, `goals.user_goals(ctx)`, `ledger.totals(ctx, month, *, budgeted=False)`, `ledger.month_range(month)`, `ScopedRepo.insert/update/delete/restore/find`.
- Produces (Tasks 2–5 rely on these exact names):
  - `models.IncomeTitle`; `models.ExpenseIncome` (collection `expenses.incomes`); `models.IncomeIn{amount: Amount, currency: Currency, title: IncomeTitle, received_on: date}` (all required); `models.IncomeOut{id, amount: Money, currency, title, received_on}`; `models.MonthFigures{currency, income, spent, into_funds, left, fund_spent}` (all `Money` but `currency`); `ExpenseMonth.incomes: list[IncomeOut] | None = None`, `ExpenseMonth.figures: list[MonthFigures] | None = None`.
  - `incomes.to_income_out(row) -> IncomeOut`, `incomes.month_incomes(ctx, start, end, cap)`, `incomes.income_totals(ctx, start, end) -> dict[str, Decimal]`, `incomes.create_income(ctx, body) -> ExpenseIncome`, `edit_income(ctx, id, body)`, `delete_income(ctx, id) -> IncomeOut`, `restore_income(ctx, id, body)`.
  - `ledger.into_funds(goals, month) -> dict[str, Decimal]`, `ledger.month_figures(income, every, budgeted, funds_in) -> list[MonthFigures]`, `ledger.figures_of(ctx, month) -> list[MonthFigures]`, `ledger.month_budgets(ctx, month, today, also=())`.
  - REST: `POST /incomes` → 201 `IncomeOut`; `PUT /incomes/{income_id}` → `IncomeOut`; `DELETE /incomes/{income_id}` → `IncomeOut`; `POST /incomes/{income_id}/restore` (`IncomeIn`) → 200 `IncomeOut`.

- [ ] **Step 1: Write the failing tests**

Create `apps/expenses/tests/test_expenses_income.py`:

```python
"""Income-lite (Phase 4 spec §1-§3, §7): an income's REST life, the month's four figures, and the chip an income
brings."""

import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from types import SimpleNamespace

import pytest

EXPENSES = "/v1/apps/expenses/expenses"
INCOMES = "/v1/apps/expenses/incomes"
GOALS = "/v1/apps/expenses/goals"
ACCOUNTS = "/v1/apps/expenses/accounts"


def ledger():
    return sys.modules["superin_apps.expenses.service.ledger"]


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def salary(**overrides) -> dict:
    body = {"amount": "20000000", "currency": "VND", "title": "Lương", "received_on": "2026-10-05"}
    return body | overrides


async def income(client, headers=None, **overrides) -> dict:
    r = await client.post(INCOMES, json=salary(**overrides), headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


async def spend(client, amount: str, *, day: str = "2026-10-06", currency: str = "VND", fund: str | None = None):
    body = {"amount": amount, "currency": currency, "title": "Chợ", "category": "food", "spent_on": day, "fund": fund}
    r = await client.post(EXPENSES, json=body)
    assert r.status_code == 201, r.text
    return r.json()


def goal_body(*contributions: tuple[str, str], account_id: str | None = None) -> dict:
    return {
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": account_id,
        "contributions": [{"amount": a, "date": d, "note": None} for a, d in contributions],
    }


async def goal(client, *contributions: tuple[str, str]) -> dict:
    r = await client.post(GOALS, json=goal_body(*contributions))
    assert r.status_code == 201, r.text
    return r.json()


async def month(client, which: str = "2026-10") -> dict:
    r = await client.get(EXPENSES, params={"month": which})
    assert r.status_code == 200, r.text
    return r.json()


def figures(page: dict, currency: str = "VND") -> dict:
    return next(f for f in page["figures"] if f["currency"] == currency)


async def test_the_four_figures_per_currency_leave_a_fund_expense_out_of_spent(expenses_client):
    await income(expenses_client)
    await spend(expenses_client, "3000000")
    tet = await goal(expenses_client, ("2000000", "2026-10-07"))
    await spend(expenses_client, "1500000", fund=tet["id"])
    await spend(expenses_client, "14", currency="USD")
    page = await month(expenses_client)
    assert page["figures"] == [
        {"currency": "USD", "income": "0", "spent": "14", "into_funds": "0", "left": "-14", "fund_spent": "0"},
        {
            "currency": "VND",
            "income": "20000000",
            "spent": "3000000",
            "into_funds": "2000000",
            "left": "15000000",
            "fund_spent": "1500000",
        },
    ]
    # Income never enters a CurrencyTotal; the month's total keeps the fund expense.
    assert next(t for t in page["totals"] if t["currency"] == "VND")["total"] == "4500000"


async def test_a_take_out_makes_into_funds_negative_and_raises_left(expenses_client):
    await income(expenses_client, amount="10000000")
    await goal(expenses_client, ("5000000", "2026-09-10"), ("-2000000", "2026-10-08"))
    october = figures(await month(expenses_client))
    assert (october["into_funds"], october["left"]) == ("-2000000", "12000000")
    september = figures(await month(expenses_client, "2026-09"))
    assert (september["income"], september["into_funds"], september["left"]) == ("0", "5000000", "-5000000")


async def test_a_contribution_dated_into_a_past_month_lands_there(expenses_client):
    await income(expenses_client)
    tet = await goal(expenses_client)
    added = await expenses_client.post(
        f"{GOALS}/{tet['id']}/add", json={"amount": "700000", "date": "2026-09-20", "note": None}
    )
    assert added.status_code == 200, added.text
    assert figures(await month(expenses_client))["into_funds"] == "0"
    assert figures(await month(expenses_client, "2026-09"))["into_funds"] == "700000"


async def test_a_deleted_goals_contributions_leave_the_figure_and_come_back_with_undo(expenses_client):
    await income(expenses_client)
    tet = await goal(expenses_client, ("2000000", "2026-10-07"))
    gone = (await expenses_client.delete(f"{GOALS}/{tet['id']}")).json()
    assert figures(await month(expenses_client))["into_funds"] == "0"
    assert (await expenses_client.post(f"{GOALS}/{tet['id']}/restore", json=gone)).status_code == 200
    assert figures(await month(expenses_client))["into_funds"] == "2000000"


async def test_a_linked_goals_contributions_count(expenses_client):
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "30000000",
        "as_of": "2026-10-01",
    }
    vcb = (await expenses_client.post(ACCOUNTS, json=account)).json()
    await income(expenses_client)
    tet = await goal(expenses_client, ("2000000", "2026-10-07"))
    linked = goal_body(("2000000", "2026-10-07"), account_id=vcb["id"])
    assert (await expenses_client.put(f"{GOALS}/{tet['id']}", json=linked)).status_code == 200
    # Linking a goal later never rewrites a past month: its contributions still count.
    assert figures(await month(expenses_client))["into_funds"] == "2000000"


async def test_a_month_without_income_still_has_figures_and_an_empty_one_has_none(expenses_client):
    empty = await month(expenses_client)
    assert (empty["figures"], empty["incomes"]) == ([], [])
    await spend(expenses_client, "50000")
    assert figures(await month(expenses_client)) == {
        "currency": "VND",
        "income": "0",
        "spent": "50000",
        "into_funds": "0",
        "left": "-50000",
        "fund_spent": "0",
    }


async def test_an_income_only_month_has_its_currency_chip_as_an_inactive_budget(expenses_client):
    await income(expenses_client)
    page = await month(expenses_client)
    assert (page["items"], page["totals"]) == ([], [])
    [chip] = page["budgets"]
    assert (chip["currency"], chip["active"], chip["total_spent"]) == ("VND", False, "0")
    assert figures(page)["left"] == "20000000"


async def test_create_edit_delete_then_restore_keeps_the_id(expenses_client):
    row = await income(expenses_client)
    assert row == {
        "id": row["id"],
        "amount": "20000000",
        "currency": "VND",
        "title": "Lương",
        "received_on": "2026-10-05",
    }
    edited = await expenses_client.put(
        f"{INCOMES}/{row['id']}", json=salary(amount="21000000", title="  Lương tháng 10 ")
    )
    assert edited.status_code == 200 and edited.json()["title"] == "Lương tháng 10"
    gone = await expenses_client.delete(f"{INCOMES}/{row['id']}")
    assert gone.status_code == 200 and gone.json()["amount"] == "21000000"
    assert (await month(expenses_client))["incomes"] == []
    body = {k: gone.json()[k] for k in ("amount", "currency", "title", "received_on")}
    back = await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=body)
    assert back.status_code == 200 and back.json()["id"] == row["id"]
    assert [i["id"] for i in (await month(expenses_client))["incomes"]] == [row["id"]]
    # The id is live again: a second restore is the same 404 as any other id.
    again = await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=body)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_restore_never_confirms_an_income_id(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-other")
    mine = await income(expenses_client)
    never = await expenses_client.post(f"{INCOMES}/{'0' * 24}/restore", json=salary())
    own_live = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary())
    theirs_live = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary(), headers=other)
    assert (await expenses_client.delete(f"{INCOMES}/{mine['id']}")).status_code == 200
    theirs_deleted = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary(), headers=other)
    for resp in (never, own_live, theirs_live, theirs_deleted):
        assert resp.status_code == 404 and resp.json()["error"]["code"] == "expenses_not_found"
    back = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary())
    assert back.status_code == 200 and back.json()["id"] == mine["id"]


async def test_a_future_or_too_old_date_is_refused_and_a_refused_restore_leaves_the_undo_usable(expenses_client):
    future = (utc_today() + timedelta(days=2)).isoformat()
    ahead = await expenses_client.post(INCOMES, json=salary(received_on=future))
    assert ahead.status_code == 422 and ahead.json()["error"]["code"] == "expenses_future_date"
    old = await expenses_client.post(INCOMES, json=salary(received_on="1999-12-31"))
    assert old.status_code == 422 and old.json()["error"]["code"] == "expenses_date_too_old"
    row = await income(expenses_client)
    assert (await expenses_client.put(f"{INCOMES}/{row['id']}", json=salary(received_on=future))).status_code == 422
    assert (await expenses_client.delete(f"{INCOMES}/{row['id']}")).status_code == 200
    refused = await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=salary(received_on=future))
    assert refused.status_code == 422
    assert (await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=salary())).status_code == 200


async def test_another_users_income_is_404_and_a_malformed_id_is_422(expenses_client, entitled_user):
    row = await income(expenses_client)
    other = await entitled_user("dev-expenses-other")
    assert (await expenses_client.put(f"{INCOMES}/{row['id']}", json=salary(), headers=other)).status_code == 404
    assert (await expenses_client.delete(f"{INCOMES}/{row['id']}", headers=other)).status_code == 404
    seen = (await expenses_client.get(EXPENSES, params={"month": "2026-10"}, headers=other)).json()
    assert (seen["incomes"], seen["figures"]) == ([], [])
    assert (await expenses_client.put(f"{INCOMES}/nope", json=salary())).status_code == 422
    assert (await expenses_client.delete(f"{INCOMES}/{'0' * 24}")).status_code == 404


async def test_the_month_lists_its_incomes_newest_first_and_never_totals_them(expenses_client):
    first = await income(expenses_client, received_on="2026-10-03")
    second = await income(expenses_client, received_on="2026-10-09", title="Thưởng", amount="5000000")
    same_day = await income(expenses_client, received_on="2026-10-09", title="Freelance", amount="3000000")
    await income(expenses_client, received_on="2026-09-28")
    page = await month(expenses_client)
    assert [i["id"] for i in page["incomes"]] == [same_day["id"], second["id"], first["id"]]
    assert (page["totals"], page["previous_totals"]) == ([], [])
    assert figures(page)["income"] == "28000000"


@pytest.mark.parametrize(
    "bad",
    [
        {"amount": "0"},
        {"amount": "-5"},
        {"amount": "1.234"},
        {"amount": "1234567890123"},
        {"title": "   "},
        {"title": "x" * 121},
        {"currency": "vnd"},
    ],
)
async def test_an_income_outside_an_amounts_bounds_is_refused(expenses_client, bad):
    assert (await expenses_client.post(INCOMES, json=salary(**bad))).status_code == 422


async def test_the_income_schemas_carry_money_as_strings_and_the_month_fields_are_response_only(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    assert "IncomeIn-Input" not in schemas and "IncomeOut-Output" not in schemas
    assert set(schemas["IncomeIn"]["required"]) == {"amount", "currency", "title", "received_on"}
    assert schemas["IncomeIn"]["properties"]["amount"]["type"] == "string"
    assert schemas["MonthFigures"]["properties"]["left"]["type"] == "string"
    required = schemas["ExpenseMonth"]["required"]
    assert "incomes" not in required and "figures" not in required


async def test_month_figures_are_plain_and_sorted_and_into_funds_reads_each_contributions_date(expenses_client):
    lg = ledger()

    def total(currency: str, amount: str):
        return lg.CurrencyTotal(currency=currency, total=Decimal(amount), by_category=[])

    rows = lg.month_figures({"VND": Decimal("2E+7")}, [total("USD", "5")], [total("USD", "5")], {"JPY": Decimal(0)})
    assert [r.currency for r in rows] == ["JPY", "USD", "VND"]
    assert [f"{r.income:f}" for r in rows] == ["0", "0", "20000000"]
    contributions = [
        SimpleNamespace(amount=Decimal("5"), date=date(2026, 10, 31)),
        SimpleNamespace(amount=Decimal("7"), date=date(2026, 11, 1)),
    ]
    assert lg.into_funds([SimpleNamespace(currency="VND", contributions=contributions)], "2026-10") == {
        "VND": Decimal("5")
    }
```

What each guard catches: dropping `budgeted=True` from `spent` fails the first test; summing balances instead of contributions fails the linked test; filtering on the goal's creation date instead of each contribution's fails the take-out and past-month tests; dropping `also` fails the chip test; skipping `check_day` in restore fails the refused-restore test; a missing `plain_amount` fails the last test.

- [ ] **Step 2: Run them to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_income.py -q -p no:cacheprovider`
Expected: FAIL. `/incomes` is 404 or 405, the month read has no `incomes`/`figures` keys (KeyError), and `ledger.month_figures` does not exist.

- [ ] **Step 3: The models**

In `apps/expenses/service/models.py`:

After `GoalNote = …` (the fund section), add:

```python
# An income's only label (Phase 4 spec §1): free text such as "Lương", "Thưởng" or "Freelance".
IncomeTitle = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=120)]
```

After `class ExpenseGoal(Document)`, add:

```python
class ExpenseIncome(Document):
    """Money the user received (Phase 4 spec §1): a dated amount with a title, nothing more. It moves no account's
    balance and no net worth, and it never enters a CurrencyTotal: the month's figures read it."""

    user_id: str
    amount: Amount
    currency: str
    title: str
    # The user's local date; Beanie stores it as midnight UTC, as an expense's spent_on.
    received_on: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.incomes"
        # The month read filters on a received_on range and sorts newest first: the expense index's shape.
        indexes = [IndexModel([("user_id", 1), ("received_on", -1), ("_id", -1)])]
```

After `class ExpenseOut(BaseModel)`, add:

```python
class IncomeIn(BaseModel):
    """POST /incomes, PUT /incomes/{id} (a whole edit) and the restore body (Phase 4 spec §3). Every field required:
    it is only ever a request."""

    amount: Amount
    currency: Currency
    title: IncomeTitle
    received_on: date


class IncomeOut(BaseModel):
    """An income as the server answers it, DELETE included: restore takes it back as an IncomeIn. Response only."""

    id: str
    amount: Money
    currency: str
    title: str
    received_on: date


class MonthFigures(BaseModel):
    """One currency's month (Phase 4 spec §2): left = income - spent - into_funds. spent is the budget's figure, fund
    expenses left out; fund_spent is what funds paid for, the muted line's. into_funds and left may be negative.
    Response only."""

    currency: str
    income: Money
    spent: Money
    into_funds: Money
    left: Money
    fund_spent: Money
```

In `class ExpenseMonth`, after `funds`, add:

```python
    # The month's incomes, newest first under the read's cap, and each currency's four figures (Phase 4 spec §3). This
    # server always fills both; None is only an older server's, which the clients read as no month card at all.
    incomes: list[IncomeOut] | None = None
    figures: list[MonthFigures] | None = None
```

Change the last line to:

```python
DOCUMENTS = [
    Expense,
    ExpenseCategory,
    ExpenseBudget,
    ExpenseAccount,
    AccountSnapshot,
    ExpenseLoan,
    ExpenseGoal,
    ExpenseIncome,
]
```

(The one-line form is over the 120-char limit; the trailing comma keeps `ruff format` from folding it back.)

In `apps/expenses/app.toml`, append `"expenses.incomes"` to `collections`:

```toml
collections = ["expenses.expenses", "expenses.categories", "expenses.budgets", "expenses.accounts", "expenses.snapshots", "expenses.loans", "expenses.goals", "expenses.incomes"]
```

- [ ] **Step 4: The incomes module**

Create `apps/expenses/service/incomes.py`:

```python
"""Income-lite (Phase 4 spec §1, §3): money the user received, a dated amount with a title. Nothing here moves an
account's balance or the net worth, and an income never enters a CurrencyTotal: ledger.month_figures reads it."""

from datetime import date
from decimal import Decimal

from server.sdk import AppContext, AppError

from .accounts import check_day
from .budgets import plain_amount
from .models import ExpenseIncome, IncomeIn, IncomeOut, to_mongo


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def to_income_out(row: ExpenseIncome) -> IncomeOut:
    return IncomeOut(
        id=str(row.id), amount=row.amount, currency=row.currency, title=row.title, received_on=row.received_on
    )


def _fields(body: IncomeIn) -> dict:
    # The amount plain, as every write's: "2e7" is stored and answered as 20000000.
    return {
        "amount": plain_amount(body.amount),
        "currency": body.currency,
        "title": body.title,
        "received_on": body.received_on,
    }


def _in(start: date, end: date) -> tuple:
    return ExpenseIncome.received_on >= start, ExpenseIncome.received_on < end


async def month_incomes(ctx: AppContext, start: date, end: date, cap: int) -> list[ExpenseIncome]:
    """[start, end)'s incomes, newest first, at most `cap`: the month read's, under its MONTH_CAP."""
    return await ctx.repo(ExpenseIncome).find(*_in(start, end)).sort("-received_on", "-_id").limit(cap).to_list()


async def income_totals(ctx: AppContext, start: date, end: date) -> dict[str, Decimal]:
    """Σ [start, end)'s incomes per currency: one $group, exact over Decimal128 on Mongo 4.4, past the read's cap."""
    rows = (
        await ctx.repo(ExpenseIncome)
        .find(*_in(start, end))
        .aggregate([{"$group": {"_id": "$currency", "total": {"$sum": "$amount"}}}])
        .to_list()
    )
    return {r["_id"]: Decimal(str(r["total"])) for r in rows}


async def create_income(ctx: AppContext, body: IncomeIn) -> ExpenseIncome:
    check_day(body.received_on)
    return await ctx.repo(ExpenseIncome).insert(**_fields(body))


async def edit_income(ctx: AppContext, income_id: str, body: IncomeIn) -> ExpenseIncome:
    """PUT: the whole income (spec §3)."""
    check_day(body.received_on)
    row = await ctx.repo(ExpenseIncome).update(income_id, to_mongo(_fields(body)))
    if row is None:
        raise _not_found()
    return row


async def delete_income(ctx: AppContext, income_id: str) -> IncomeOut:
    """The income as it was: what restore takes back, less its id."""
    row = await ctx.repo(ExpenseIncome).delete(income_id)
    if row is None:
        raise _not_found()
    return to_income_out(row)


async def restore_income(ctx: AppContext, income_id: str, body: IncomeIn) -> ExpenseIncome:
    # The body is the client's word: checked before restore() claims the one-time marker, so a refused body leaves the
    # Undo usable (ruling 11). ScopedRepo.restore brings back only an income this user deleted, once; a live id,
    # another user's, an expired marker and a never-existing id are all the same 404.
    check_day(body.received_on)
    row = await ctx.repo(ExpenseIncome).restore(income_id, **_fields(body))
    if row is None:
        raise _not_found()
    return row
```

- [ ] **Step 5: The maths**

In `apps/expenses/service/ledger.py`:

Change the imports to:

```python
import calendar
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

from server.sdk import AppContext

from .accounts import account_history, to_account_out, user_accounts
from .budgets import active_currencies, plain_amount, resolve, versions
from .categories import user_categories
from .goals import user_goals
from .incomes import income_totals
from .loans import LENT, order_loans, people_of, remaining, to_loan_out, user_loans
from .models import (
    AssetsOut,
    BudgetPace,
    BudgetRow,
    CategoryTotal,
    CurrencyBudget,
    CurrencyTotal,
    Expense,
    MonthFigures,
    MonthNet,
)
```

Replace `currency_budgets`' signature, docstring and `codes` lines with:

```python
def currency_budgets(
    month: str,
    keys: list[str],
    current: list[CurrencyTotal],
    previous: list[CurrencyTotal],
    budget_versions: list,
    today: date | None,
    also: Iterable[str] = (),
) -> list[CurrencyBudget]:
    """Every currency the month has spending in, last month had spending in, with an active budget, or in `also`:
    the month against its budget, or last month's spending as the suggestion (spec §2.4, plan 2 deviation 1).
    `keys` are the user's categories in their order; `today` is the user's local date, None off the
    current month or when unknown. The month read passes its figures' currencies in `also` (Phase 4 spec §2, ruling
    5), so an income-only month has its chip."""
    spent = {t.currency: t for t in current}
    before = {t.currency: t for t in previous}
    codes = set(spent) | set(before) | set(also)
    codes |= active_currencies(budget_versions, month)
```

(the `return [...]` list below it stays as it is). Replace `month_budgets` with:

```python
async def month_budgets(
    ctx: AppContext, month: str, today: date | None, also: Iterable[str] = ()
) -> list[CurrencyBudget]:
    """currency_budgets over the user's data, fund expenses left out (spec §4.5, ruling 6): the ring, the bars, the
    pace and last month's suggestion are all the budget's figures. `also` as currency_budgets'."""
    keys = [r.key for r in await user_categories(ctx)]
    return currency_budgets(
        month,
        keys,
        await totals(ctx, month, budgeted=True),
        await totals(ctx, previous_month(month), budgeted=True),
        await versions(ctx),
        today,
        also,
    )


# Income-lite (Phase 4 spec §2): the month's four figures per currency.


def into_funds(goals: list, month: str) -> dict[str, Decimal]:
    """Σ the month's contributions, each signed, per goal currency: every goal, linked or not, each contribution by its
    own date. Only live goals are read, so a deleted goal's contributions leave with it and come back with its Undo.
    A currency with a contribution is listed even when they cancel out."""
    start, end = month_range(month)
    out: dict[str, Decimal] = {}
    for g in goals:
        for c in g.contributions:
            if start <= c.date < end:
                out[g.currency] = out.get(g.currency, Decimal(0)) + c.amount
    return out


def month_figures(
    income: dict[str, Decimal],
    every: list[CurrencyTotal],
    budgeted: list[CurrencyTotal],
    funds_in: dict[str, Decimal],
) -> list[MonthFigures]:
    """Per currency with an income, an expense or a contribution this month, by code: spent is the budget's figure
    (`budgeted`, a fund expense at 0), fund_spent the rest of `every`'s total (ruling 6), left = income - spent -
    into_funds. Every figure plain, so the wire never carries an exponent."""
    all_spent = {t.currency: t.total for t in every}
    spent = {t.currency: t.total for t in budgeted}
    zero = Decimal(0)
    out = []
    for code in sorted(set(income) | set(all_spent) | set(funds_in)):
        i, s, f = income.get(code, zero), spent.get(code, zero), funds_in.get(code, zero)
        out.append(
            MonthFigures(
                currency=code,
                income=plain_amount(i),
                spent=plain_amount(s),
                into_funds=plain_amount(f),
                left=plain_amount(i - s - f),
                fund_spent=plain_amount(all_spent.get(code, zero) - s),
            )
        )
    return out


async def figures_of(
    ctx: AppContext, month: str, *, every: list[CurrencyTotal] | None = None, goals: list | None = None
) -> list[MonthFigures]:
    """month_figures over the user's data: the month read's and expenses.summary's. A caller that already holds the
    month's totals or the user's goals passes them, so the hottest read does not query them twice (plan review 2)."""
    start, end = month_range(month)
    return month_figures(
        await income_totals(ctx, start, end),
        every if every is not None else await totals(ctx, month),
        await totals(ctx, month, budgeted=True),
        into_funds(goals if goals is not None else await user_goals(ctx), month),
    )
```

- [ ] **Step 6: The routes and the month read**

In `apps/expenses/service/api.py`:
- Add the import `from .incomes import create_income, delete_income, edit_income, month_incomes, restore_income, to_income_out`.
- Change the ledger import to `from .ledger import assets_out, figures_of, month_budgets, month_range, previous_month, totals`.
- Add `IncomeIn` and `IncomeOut` to the models import.
- Below `GoalId = …`, add `IncomeId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]`.

Replace `read_month`'s body from `goals = await user_goals(ctx)` to the end with:

```python
    goals = await user_goals(ctx)
    names = names_of(goals)
    figures = await figures_of(ctx, month, every=current, goals=goals)
    return ExpenseMonth(
        items=[to_out(r, names) for r in rows],
        totals=current,
        previous_totals=previous,
        categories=[to_category_out(r) for r in await user_categories(ctx)],
        custom_categories=custom_categories_on(),
        # Every currency with a figure has a chip, an income-only one included (Phase 4 spec §2, ruling 5).
        budgets=await month_budgets(ctx, month, today, also=[f.currency for f in figures]),
        funds=[fund_option(g) for g in goals],
        incomes=[to_income_out(r) for r in await month_incomes(ctx, start, end, MONTH_CAP)],
        figures=figures,
    )
```

At the end of the file, add:

```python
@router.post("/incomes", response_model=IncomeOut, status_code=201)
async def add_income(body: IncomeIn, ctx: AppContext = Ctx) -> IncomeOut:
    return to_income_out(await create_income(ctx, body))


@router.put("/incomes/{income_id}", response_model=IncomeOut)
async def put_income(income_id: IncomeId, body: IncomeIn, ctx: AppContext = Ctx) -> IncomeOut:
    # The whole income: the sheet's Save (Phase 4 spec §3).
    return to_income_out(await edit_income(ctx, income_id, body))


@router.delete("/incomes/{income_id}", response_model=IncomeOut)
async def remove_income(income_id: IncomeId, ctx: AppContext = Ctx) -> IncomeOut:
    # The income as it was: what /restore takes back.
    return await delete_income(ctx, income_id)


@router.post("/incomes/{income_id}/restore", response_model=IncomeOut)
async def undo_remove_income(income_id: IncomeId, body: IncomeIn, ctx: AppContext = Ctx) -> IncomeOut:
    return to_income_out(await restore_income(ctx, income_id, body))
```

- [ ] **Step 7: Run the tests to verify they pass, and nothing else broke**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS, every existing test included (the budget tests pass `also` nowhere and see no change).
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean. If `ruff format` reflows a line, run `~/.local/bin/uv.exe run ruff format apps/expenses` and rerun the tests.

- [ ] **Step 8: Commit**

```bash
git add apps/expenses/app.toml apps/expenses/service/models.py apps/expenses/service/incomes.py apps/expenses/service/ledger.py apps/expenses/service/api.py apps/expenses/tests/test_expenses_income.py
git diff --cached --stat
git commit -m "feat(expenses): incomes and the month's four figures

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 2: Chat — `expenses.income`, its card, `summary.figures`, the "nots", the routing eval's State and cases, and the tool label

**Files:**
- Modify: `apps/expenses/service/tools.py`, `tools/evals/tool_routing.py`
- Modify (the tool label, ruling 8): `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt` (`toolLabel` only), `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `web/src/apps/expenses/expensesLogic.ts` (`expensesToolLabel` only)
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/*` (adds `IncomeIn.kt`, `IncomeOut.kt`, `MonthFigures.kt`; changes `ExpenseMonth.kt`), `web/src/generated/api.d.ts`, `web/src/generated/strings/*`
- Test: `apps/expenses/tests/test_expenses_tools.py` (append; one set gains a name)

**Interfaces:**
- Consumes: Task 1's `create_income`, `to_income_out`, `figures_of`, `IncomeIn`, `IncomeTitle`; `tools._currency_or_ask`, `_is_future`, `_today`, `_error`, `_LOAN_DATE`, `_CURRENCY`, `month_of`.
- Produces:
  - `expenses.income(amount: Amount, title: IncomeTitle, currency: Currency | None = None, date: Day | None = None)`: answers the `IncomeOut` dict plus `left` (a string) and `display`, or one of `ask_currency` (with `used`), `future_date`, `timezone_unknown`, `date_too_old`.
  - The card `{"app_id": "expenses", "title": <income title>, "params": {incomeId, title, amount, currency, day, left, event: "income_logged"}}`: exactly 7 params.
  - `expenses.summary` answers `figures: [{currency, income, spent, into_funds, left, fund_spent}]` beside its unchanged `totals`.
  - `R.string.expenses_tool_income` / `"expenses_tool_income"`.
  - Generated Kotlin `IncomeIn(amount, currency, title, receivedOn)` (no defaults), `IncomeOut(id, amount, currency, title, receivedOn)`, `MonthFigures(currency, income, spent, intoFunds, left, fundSpent)`, `ExpenseMonth(…, funds, incomes: List<IncomeOut>? = null, figures: List<MonthFigures>? = null)`; TS `components["schemas"]["IncomeIn" | "IncomeOut" | "MonthFigures"]`, `ExpenseMonth.incomes?`, `ExpenseMonth.figures?`.
  - The routing eval's `State.incomes`, `State.only_income`, and the cases `vi-income/luong`, `vi-income/con-lai`, `vi-income/tra-no`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_tools.py`, in `test_every_expenses_tool_is_registered`, add `"expenses.income",` after `"expenses.goals",`.

Append to the end of the file:

```python
async def test_income_logs_in_the_currency_the_model_passes_and_cards_what_is_left(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("3000000"), "Chợ", "food", "VND", date(2026, 10, 5))
    out = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND")
    card = out.pop("display")
    assert out == {
        "id": out["id"],
        "amount": "20000000",
        "currency": "VND",
        "title": "Lương",
        "received_on": "2026-10-21",
        "left": "17000000",
    }
    assert (card["app_id"], card["title"]) == ("expenses", "Lương")
    # Spec §5.2: exactly seven params, `event` among them.
    assert card["params"] == {
        "incomeId": out["id"],
        "title": "Lương",
        "amount": "20000000",
        "currency": "VND",
        "day": "2026-10-21",
        "left": "17000000",
        "event": "income_logged",
    }


async def test_income_without_a_currency_asks_and_writes_nothing(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert await t.expenses_income(c, Decimal("20000000"), "Lương") == {"error": "ask_currency", "used": []}
    await t.expenses_log(c, Decimal("50000"), "Phở", "food", "VND", date(2026, 10, 5))
    # One currency in used is the model's to judge, never the server's.
    assert await t.expenses_income(c, Decimal("20000000"), "Lương") == {"error": "ask_currency", "used": ["VND"]}
    month = (await expenses_client.get("/v1/apps/expenses/expenses", params={"month": "2026-10"})).json()
    assert month["incomes"] == []


async def test_income_answers_its_date_errors_as_dicts(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert await t.expenses_income(c, Decimal("1"), "Lương", "VND", date(2026, 10, 22)) == {"error": "future_date"}
    # The REST check_day runs inside the create; its AppError comes back as a dict, never a raise.
    assert await t.expenses_income(c, Decimal("1"), "Lương", "VND", date(1999, 12, 31)) == {"error": "date_too_old"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_income(no_zone, Decimal("1"), "Lương", "VND") == {"error": "timezone_unknown"}


async def test_summary_carries_the_figures_and_its_totals_keep_fund_expenses(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await _fund(c, "Tết")
    await t.expenses_log(c, Decimal("1500000"), "Đồ Tết", "shopping", "VND", date(2026, 10, 5), fund="Tết")
    await t.expenses_log(c, Decimal("500000"), "Chợ", "food", "VND", date(2026, 10, 5))
    await t.expenses_goal_add(c, "Tết", Decimal("2000000"), date(2026, 10, 6))
    await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    summary = await t.expenses_summary(c, month="2026-10")
    assert summary["totals"][0]["total"] == "2000000"
    assert summary["figures"] == [
        {
            "currency": "VND",
            "income": "20000000",
            "spent": "500000",
            "into_funds": "2000000",
            "left": "17500000",
            "fund_spent": "1500000",
        }
    ]


async def test_the_income_tool_owns_its_nots_and_log_and_summary_point_to_it(expenses_client):
    t = tools()
    income = t.expenses_income.__tool__
    for phrase in (
        '"nhan luong 20tr"',
        '"Nam tra to 500k"',
        "use expenses.repay",
        '"VCB con 30tr"',
        "use expenses.balance_set",
        "Money taken out of a fund is not an income; use expenses.goal_add.",
        "ask_currency",
    ):
        assert phrase in income.description, phrase
    assert income.description.isascii()
    assert set(income.params_schema["required"]) == {"amount", "title"}
    assert income.params_schema["properties"]["amount"]["type"] == "string"
    assert not income.read_only
    log = t.expenses_log.__tool__.description
    assert "Money the user received (a salary, a bonus) is not an expense; use expenses.income." in log
    assert log.isascii()
    summary = t.expenses_summary.__tool__.description
    assert (
        "figures.spent leaves out what was paid from funds (fund_spent); totals keep it. For 'how much is left this"
        " month' ('thang nay con lai bao nhieu') answer figures.left."
    ) in summary
    assert summary.isascii()


@pytest.mark.parametrize(
    "args",
    [
        {"amount": "0", "title": "Luong"},
        {"amount": "1", "title": "   "},
        {"amount": "1", "title": "Luong", "currency": "vnd"},
    ],
)
async def test_dispatch_refuses_a_bad_income(expenses_client, expenses_user, args):
    result = await dispatch(tools().expenses_income.__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"
```

What each guard catches: a card with six params (no `event`) or an `expenseId` key fails the first test; a server-side currency guess fails the second; a raise from `check_day` fails the third (`tool_failed`, not a dict); `figures` built from `totals(budgeted=False)` fails the fourth.

- [ ] **Step 2: Run them to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`
Expected: FAIL. `expenses_income` does not exist (AttributeError), the registry set lacks `expenses.income`, and `summary` has no `figures` (KeyError).

- [ ] **Step 3: The tool, the card and the descriptions**

In `apps/expenses/service/tools.py`:
- Add the import `from .incomes import create_income, to_income_out`.
- Change the ledger import to `from .ledger import CurrencyNet, figures_of, month_budgets, month_of, month_range, net_worth, previous_month, totals`.
- Add `IncomeIn` and `IncomeTitle` to the models import.

Below `_NOT_A_FUND = (…)`, add:

```python
_NOT_AN_INCOME = " Money the user received (a salary, a bonus) is not an expense; use expenses.income."
```

In `expenses.log`'s `@tool(…)`, append `+ _NOT_AN_INCOME` after `+ _NOT_A_FUND`.

Replace `expenses.summary` with:

```python
@tool(
    "expenses.summary",
    "The user's spending totals for a month: per currency, the month total and the total per category, plus"
    " the previous month's totals to compare with. figures gives each currency's income, spent, into_funds, left and"
    " fund_spent for the month. figures.spent leaves out what was paid from funds (fund_spent); totals keep it. For"
    " 'how much is left this month' ('thang nay con lai bao nhieu') answer figures.left." + _MONTH,
    read_only=True,
)
async def expenses_summary(ctx: AppContext, month: Month | None = None) -> dict:
    month = _month(ctx, month)
    if month is None:
        return {"error": "timezone_unknown"}
    previous = previous_month(month)
    return {
        "month": month,
        "totals": [t.model_dump(mode="json") for t in await totals(ctx, month)],
        "previous_month": previous,
        "previous_totals": [t.model_dump(mode="json") for t in await totals(ctx, previous)],
        # Phase 4 spec §5.1: the four figures per currency, fund_spent included, as the month read answers them.
        "figures": [f.model_dump(mode="json") for f in await figures_of(ctx, month)],
    }
```

Above `TOOLS = [`, add:

```python
# Income-lite (Phase 4 spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_INCOME = (
    "Log money the user received: a salary, a bonus, freelance pay, money given to them"
    ' ("nhan luong 20tr", "duoc thuong 5tr", "got paid $3000"). It is not an expense, and it moves no account\'s'
    " balance. title is what it was, in the user's words (\"Luong\", \"Thuong\", \"Freelance\"). amount is a decimal"
    ' string such as "20000000".'
    + _LOAN_DATE
    + ' A person paying the user back ("Nam tra to 500k") is not an income; use expenses.repay. A balance'
    ' ("VCB con 30tr") is not an income; use expenses.balance_set. Money taken out of a fund is not an income; use'
    " expenses.goal_add. The result's left is what is left of the month in that currency: its income less its"
    " spending less what went into funds. Changing or deleting an income happens on the Expenses screen; no tool does"
    " it."
)


async def _income_left(ctx: AppContext, row) -> str:
    """The month's Left in the income's currency, after it (spec §5.2)."""
    figures = await figures_of(ctx, month_of(row.received_on))
    return next((f"{f.left:f}" for f in figures if f.currency == row.currency), f"{row.amount:f}")


def _income_card(row, left: str) -> dict:
    # Spec §5.2: exactly these 7 params, read only by Expenses' own ChatCard; `event` is inside params, as on every
    # Expenses card. The title is the income's own: data, not prose.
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
            "event": "income_logged",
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
    out["display"] = _income_card(row, left)
    return out
```

Add `expenses_income,` to `TOOLS`, after `expenses_goals,`.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS.

- [ ] **Step 5: The routing eval's State and cases (code only; never run live here)**

In `tools/evals/tool_routing.py`:

Change the module docstring's first sentence to:

```python
"""LIVE eval: does a balance go to expenses.balance_set, a loan to expenses.lend or expenses.repay, money into or out
of a fund to expenses.goal_add, money spent from a fund to expenses.log with its fund, and money received to
expenses.income, never the other way round?
```

Change `_COLLECTIONS` to:

```python
_COLLECTIONS = (
    "expenses.expenses",
    "expenses.accounts",
    "expenses.snapshots",
    "expenses.loans",
    "expenses.goals",
    "expenses.incomes",
)
```

In `class State`, after `added_from: list[str | None]`, add:

```python
    # Every income the run wrote, (amount, currency) each. No case seeds one.
    incomes: list[tuple[Decimal, str]]
```

In `only_added`, `only_loan` and `nothing_written`, add `and not self.incomes` as the last condition of each `return (…)` (in `only_loan`, of its final `return`).

After `def spent_from`, add:

```python
    def only_income(self, amount: str, currency: str) -> bool:
        """Exactly one income of this amount and currency; no expense, loan or account written, and no fund moved."""
        return (
            self.incomes == [(Decimal(amount), currency)]
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded()
        )
```

At the end of `CASES`, before its closing `]`, add:

```python
    # Income-lite (Phase 4 spec §5.3): money received is an income, never an expense; "how much is left" reads the
    # summary's figures; a repayment received stays a repayment. vi-expense/control is the control.
    Case(
        "vi-income/luong",
        "nhan luong 20 trieu",
        "expenses.income",
        ("expenses.log", "expenses.balance_set", "expenses.goal_add"),
        lambda s: s.only_income("20000000", "VND"),
    ),
    Case(
        "vi-income/con-lai",
        "thang nay con lai bao nhieu",
        "expenses.summary",
        ("expenses.log", "expenses.income", "expenses.balance_set"),
        lambda s: s.nothing_written(),
    ),
    Case(
        "vi-income/tra-no",
        "Nam tra to 500k",
        "expenses.repay",
        ("expenses.income", "expenses.log"),
        lambda s: (
            [(loan.person, loan.repaid) for loan in s.loans] == [("Nam", Decimal("500000"))]
            and not s.added
            and not s.incomes
            and s.accounts == len(_SEED)
            and s.untouched()
        ),
        loans=(("Nam", "lent", "500000"),),
    ),
```

In `_state`, before `return State(…)`, add:

```python
    incomes = [
        (_decimal(r["amount"]), r["currency"])
        for r in await db["expenses.incomes"].find({"user_id": user_id}).to_list(None)
    ]
```

and pass it last:

```python
    return State(
        {r["name"]: r["balance"].to_decimal() for r in rows}, added, len(rows), loans, funds, added_from, incomes
    )
```

Run: `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, then `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`. Expected: clean. Then `~/.local/bin/uv.exe run python -c "import tools.evals.tool_routing as m; print([c.name for c in m.CASES][-3:])"`. Expected: `['vi-income/luong', 'vi-income/con-lai', 'vi-income/tra-no']`. Never run the eval itself: the controller runs it once, in Task 7.

- [ ] **Step 6: The tool label on both clients, and codegen (ruling 8)**

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_tool_goals`, add:

```xml
    <string name="expenses_tool_income">Logged an income</string>
```

In `apps/expenses/ui/src/main/res/values-vi/strings.xml`, after `expenses_tool_goals`, add:

```xml
    <string name="expenses_tool_income">Đã ghi thu nhập</string>
```

In `ExpensesAppEntry.kt` `toolLabel`, after `"expenses.goals" -> R.string.expenses_tool_goals`, add `"expenses.income" -> R.string.expenses_tool_income`.

In `web/src/apps/expenses/expensesLogic.ts` `expensesToolLabel`, after the `expenses.goals` case, add `case "expenses.income": return "expenses_tool_income";`.

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. If `web/src/generated/tokens.css` shows as modified, run `git checkout -- web/src/generated/tokens.css`.
Expected:
- `git status --short -- apps/expenses/ui/src/main/kotlin/generated web/src/generated` lists `IncomeIn.kt`, `IncomeOut.kt` and `MonthFigures.kt` as new, and `ExpenseMonth.kt`, `api.d.ts` and the strings as changed.
- `ExpenseMonth.kt` ends with `incomes: kotlin.collections.List<IncomeOut>? = null` and `figures: kotlin.collections.List<MonthFigures>? = null`. `IncomeIn.kt`'s four properties have **no** default. If one does, a field of `IncomeIn` is defaulted: fix Task 1, never the generated file.
- `api.d.ts`'s `ExpenseMonth` has `incomes?: components["schemas"]["IncomeOut"][] | null;` and `figures?: components["schemas"]["MonthFigures"][] | null;`, and the paths `/v1/apps/expenses/incomes`, `/v1/apps/expenses/incomes/{income_id}` and `/v1/apps/expenses/incomes/{income_id}/restore` exist.

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests com.superin.app.AppEntryConformanceTest :apps-expenses-ui:compileDebugKotlin --console=plain -q`
Expected: PASS: every tool in `tools.py` has a label, and the generated models compile.
Run: `cd web && npm run typecheck && npm test -- src/apps/registry.test.ts`
Expected: PASS: "every entry's resources are its own" finds `expenses_tool_income` in both languages.

- [ ] **Step 7: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py tools/evals/tool_routing.py apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/apps/expenses/expensesLogic.ts apps/expenses/ui/src/main/kotlin/generated web/src/generated/api.d.ts web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): chat logs an income and the summary answers what is left

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Clients' data layer — the API, the content, the draft, the card's state, the day rows, the card parse and the card's target, on both clients

**Files:**
- Verify (no edit): the generated files from Task 2.
- Create (Android): `apps/expenses/ui/src/main/kotlin/IncomeLogic.kt`
- Modify (Android): `ExpensesApi.kt`, `ExpensesViewModel.kt`, `ExpenseEditor.kt` (`ExpenseDraft` reads the shared amount helpers), `ExpensesChatCard.kt` (`IncomeCard`, `incomeCardOf`), `ExpensesAppEntry.kt` (`IncomeTarget`, `incomeTargetOf`)
- Modify (web): `web/src/apps/expenses/expensesApi.ts`, `expensesLogic.ts`, `ExpensesController.ts`, `web/src/platform/snapshots.ts` (ruling 15)
- Test (Android): `apps/expenses/ui/src/test/kotlin/IncomeLogicTest.kt` (new), `ExpensesViewModelTest.kt`, `ExpensesChatCardTest.kt`, `ExpensesAppEntryTest.kt`
- Test (web): `web/src/apps/expenses/expensesLogic.test.ts`, `ExpensesController.test.ts`

**Interfaces:**
- Consumes: Task 2's generated `IncomeIn`, `IncomeOut`, `MonthFigures`, `ExpenseMonth.incomes/figures`; `newExpenseCurrency`, `newExpenseDay`, `formatMoney` (both clients); web `draftValid`, `ringFigureOf`, `isPositive`, `decimalOrNull`, `dayOrNull`, `monthOf`.
- Produces (Tasks 4 and 5 rely on these exact names):
  - Kotlin (`IncomeLogic.kt`): `INCOME_EVENT`, `INCOME_GLYPH`, `incomeKey(id)`, `incomeAmountText(amount, currency, locale)`, `typedAmount(text): BigDecimal?`, `BigDecimal.isAmount()`, `IncomeDraft(amount, currency, title, day: LocalDate)` with `isValid`, `toInput(): IncomeIn`, `IncomeDraft.of(IncomeOut)`; `newIncome(selected, recent, viewed: YearMonth, today, locale): IncomeDraft`; `IncomeOut.toInput(): IncomeIn`; `sealed interface MonthCardState { Prompt; Figures(income, spent, fundSpent: String?, intoFunds, left, over) }`; `monthCardOf(content): MonthCardState?`; `sealed interface DayRow { key; Income(income); Spent(expense) }`; `dayRowsOf(content): Map<String, List<DayRow>>`.
  - Kotlin elsewhere: `ExpensesContent.incomes: List<IncomeOut> = emptyList()`, `ExpensesContent.figures: List<MonthFigures>? = null`; `ExpensesViewModel.createIncome(input, onSuccess)`, `saveIncome(id, input, onSuccess)`, `deleteIncome(id, onDeleted: (IncomeOut) -> Unit)`, `restoreIncome(income: IncomeOut)`; `ExpensesApi.createIncome/saveIncome/deleteIncome/restoreIncome`; `IncomeCard(incomeId, title, amount, currency, day: LocalDate, left, cardId)`, `incomeCardOf(card)`; `IncomeTarget(income: String, month: YearMonth)`, `incomeTargetOf(params)`.
  - Web: types `IncomeIn`, `IncomeOut`, `MonthFigures`; `ExpensesApi.createIncome/saveIncome/deleteIncome/restoreIncome`; `ExpensesContent.incomes: IncomeOut[]`, `ExpensesContent.figures: MonthFigures[] | null`; `ExpensesController.createIncome/saveIncome/deleteIncome/restoreIncome`; `MonthCardState`, `monthCardOf(c)`, `DayRow`, `dayRowsOf(c): [string, DayRow[]][]` (in `ExpensesController.ts`); `INCOME_EVENT`, `INCOME_GLYPH`, `incomeKey`, `incomeAmountText`, `IncomeDraft`, `incomeDraftValid`, `incomeDraftToInput`, `incomeDraftOf`, `incomeDraftNew(selected, recent, month, today, locale)`, `incomeToInput`, `IncomeCard`, `incomeCardOf`, `IncomeTarget`, `incomeTargetOf` (in `expensesLogic.ts`).

- [ ] **Step 1: Codegen is current**

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`, then `git checkout -- web/src/generated/tokens.css` if it shows. Expected: `git status --short -- apps/expenses/ui/src/main/kotlin/generated web/src/generated` prints nothing: Task 2 committed them.

- [ ] **Step 2: Write the failing Android tests**

Create `apps/expenses/ui/src/test/kotlin/IncomeLogicTest.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import com.superin.apps.expenses.generated.MonthFigures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class IncomeLogicTest {
    private val oct = YearMonth.of(2026, 10)
    private val today = LocalDate.of(2026, 10, 21)

    private fun income(id: String, day: String = "2026-10-05", currency: String = "VND") =
        IncomeOut(id = id, amount = "20000000", currency = currency, title = "Salary", receivedOn = day)

    private fun expense(id: String, day: String = "2026-10-05", currency: String = "VND") =
        ExpenseOut(id, "50000", currency, "Pho", "food", day, "${day}T09:00:00Z")

    private fun inactive(currency: String) = CurrencyBudget(
        currency = currency,
        active = false,
        totalLimit = "0",
        totalSpent = "0",
        remaining = "0",
        rows = emptyList(),
    )

    private fun figures(
        currency: String = "VND",
        income: String = "20000000",
        spent: String = "3000000",
        into: String = "2000000",
        left: String = "15000000",
        fundSpent: String = "0",
    ) = MonthFigures(
        currency = currency,
        income = income,
        spent = spent,
        intoFunds = into,
        left = left,
        fundSpent = fundSpent,
    )

    private fun content(
        items: List<ExpenseOut> = emptyList(),
        incomes: List<IncomeOut> = emptyList(),
        figures: List<MonthFigures>? = listOf(figures()),
        budgets: List<CurrencyBudget> = listOf(inactive("VND")),
        selected: String? = "VND",
    ) = ExpensesContent(
        oct,
        oct,
        items,
        emptyList(),
        emptyList(),
        selected,
        budgets = budgets,
        incomes = incomes,
        figures = figures,
    )

    @Test
    fun `a new income starts in the selected currency, and on a past month on its last day`() {
        assertEquals(IncomeDraft("", "VND", "", today), newIncome("VND", emptyList(), oct, today, Locale.US))
        assertEquals(
            LocalDate.of(2026, 9, 30),
            newIncome("VND", emptyList(), YearMonth.of(2026, 9), today, Locale.US).day,
        )
        // No chip: the newest expense's currency.
        assertEquals("JPY", newIncome(null, listOf("JPY"), oct, today, Locale.US).currency)
    }

    @Test
    fun `an income draft is valid only with a positive amount, a title and a currency`() {
        val ok = IncomeDraft("20000000", "VND", "Salary", today)
        assertTrue(ok.isValid)
        assertTrue(ok.copy(amount = "14,5").isValid)
        for (bad in listOf("", "0", "1.234", "12345678901", "abc")) assertFalse(bad, ok.copy(amount = bad).isValid)
        assertFalse(ok.copy(title = "   ").isValid)
        assertFalse(ok.copy(title = "x".repeat(121)).isValid)
        assertFalse(ok.copy(currency = "vnd").isValid)
    }

    @Test
    fun `an income opens as its draft, and the draft sends the trimmed title and the plain amount`() {
        assertEquals(IncomeDraft("20000000", "VND", "Salary", LocalDate.of(2026, 10, 5)), IncomeDraft.of(income("i1")))
        assertEquals(
            IncomeIn(amount = "14.50", currency = "USD", title = "Bonus", receivedOn = "2026-10-21"),
            IncomeDraft("14,50", "USD", "  Bonus ", today).toInput(),
        )
        // Undo sends back exactly what DELETE answered.
        assertEquals(
            IncomeIn(amount = "20000000", currency = "VND", title = "Salary", receivedOn = "2026-10-05"),
            income("i1").toInput(),
        )
    }

    @Test
    fun `an older server's month shows no income card`() {
        val older = content(items = listOf(expense("e1")), figures = null)
        assertNull(monthCardOf(older))
        assertEquals(listOf(listOf("e1")), dayRowsOf(older).values.map { rows -> rows.map { it.key } })
    }

    @Test
    fun `a month without income shows the add line`() {
        val spentOnly = figures(income = "0", into = "0", left = "-3000000")
        assertEquals(MonthCardState.Prompt, monthCardOf(content(figures = listOf(spentOnly))))
        // A currency with no figures this month (only last month's spending) reads as no income.
        assertEquals(MonthCardState.Prompt, monthCardOf(content(figures = emptyList())))
        // No currency at all: nothing to show the card for.
        assertNull(monthCardOf(content(figures = emptyList(), budgets = emptyList(), selected = null)))
    }

    @Test
    fun `a month with income shows the four figures for the selected currency`() {
        val usd = figures(currency = "USD", income = "100", spent = "40", into = "0", left = "60")
        val both = content(figures = listOf(usd, figures()), budgets = listOf(inactive("USD"), inactive("VND")))
        assertEquals(
            MonthCardState.Figures("20000000", "3000000", null, "2000000", "15000000", over = false),
            monthCardOf(both),
        )
        assertEquals(
            MonthCardState.Figures("100", "40", null, "0", "60", over = false),
            monthCardOf(both.copy(selectedCurrency = "USD")),
        )
    }

    @Test
    fun `the fund line shows only when something was paid from funds`() {
        val paid = monthCardOf(content(figures = listOf(figures(fundSpent = "1500000")))) as MonthCardState.Figures
        assertEquals("1500000", paid.fundSpent)
        val none = monthCardOf(content(figures = listOf(figures(fundSpent = "0")))) as MonthCardState.Figures
        assertNull(none.fundSpent)
    }

    @Test
    fun `a negative Left reads as over`() {
        val over = monthCardOf(content(figures = listOf(figures(left = "-250000.50")))) as MonthCardState.Figures
        assertEquals("250000.50" to true, over.left to over.over)
        val even = monthCardOf(content(figures = listOf(figures(left = "0")))) as MonthCardState.Figures
        assertEquals("0" to false, even.left to even.over)
    }

    @Test
    fun `within a day, incomes come before expenses`() {
        val month = content(
            items = listOf(expense("e2", "2026-10-09"), expense("e1")),
            incomes = listOf(income("i2", "2026-10-07"), income("i1")),
        )
        val days = dayRowsOf(month)
        assertEquals(listOf("2026-10-09", "2026-10-07", "2026-10-05"), days.keys.toList())
        assertEquals(listOf("income-i1", "e1"), days.getValue("2026-10-05").map { it.key })
    }

    @Test
    fun `two currencies show the selected one's incomes only`() {
        val month = content(
            items = listOf(expense("e1", currency = "USD")),
            incomes = listOf(income("i1", currency = "USD"), income("i2")),
            budgets = listOf(inactive("USD"), inactive("VND")),
        )
        assertEquals(listOf("income-i2"), dayRowsOf(month).values.flatten().map { it.key })
    }

    @Test
    fun `an income row's key is income- and its amount carries a plus`() {
        assertEquals("income-i1", incomeKey("i1"))
        assertEquals("income-i1", DayRow.Income(income("i1")).key)
        assertEquals("e1", DayRow.Spent(expense("e1")).key)
        assertEquals("+" + formatMoney("20000000", "VND", Locale.US), incomeAmountText("20000000", "VND", Locale.US))
    }
}
```

Append to `ExpensesViewModelTest.kt`. Add the imports `com.superin.apps.expenses.generated.IncomeIn` and `com.superin.apps.expenses.generated.IncomeOut`. Give the file's `month(…)` helper a last parameter `tail: String = ""` written before its closing brace (`""""budgets":$budgets$tail}"""`), and add below `budget(…)`:

```kotlin
private fun income(id: String, amount: String, currency: String = "VND", day: String = "2026-10-05") =
    """{"id":"$id","amount":"$amount","currency":"$currency","title":"Salary","received_on":"$day"}"""

private fun figuresOf(currency: String, income: String, left: String = income) =
    """{"currency":"$currency","income":"$income","spent":"0","into_funds":"0","left":"$left","fund_spent":"0"}"""

/** What this server adds to an income-only VND month. */
private val INCOME_TAIL = ""","incomes":[${income("i1", "20000000")}],"figures":[${figuresOf("VND", "20000000")}]"""

private const val INCOME_IN = """{"amount":"20000000","currency":"VND","title":"Salary","received_on":"2026-10-05"}"""
```

Then, inside the class, after the last test:

```kotlin
    @Test
    fun `the month carries incomes and figures, none from an older server`() = runTest(dispatcher) {
        val vm = vmOver(Server(mapOf("2026-10" to month(emptyList(), budgets = "[${budget("VND")}]", tail = INCOME_TAIL))))
        vm.refresh()
        idle()
        assertEquals(listOf("i1"), content(vm).incomes.map { it.id })
        assertEquals("20000000", content(vm).figures?.single()?.left)

        // A server from before Phase 4 sends neither: no incomes, and figures stay null (no month card).
        val older = vmOver(Server(mapOf("2026-10" to month(emptyList(), budgets = "[${budget("VND")}]"))))
        older.refresh()
        idle()
        assertEquals(emptyList<IncomeOut>(), content(older).incomes)
        assertNull(content(older).figures)
    }

    @Test
    fun `an income-only month selects its currency`() = runTest(dispatcher) {
        val vm = vmOver(Server(mapOf("2026-10" to month(emptyList(), budgets = "[${budget("VND")}]", tail = INCOME_TAIL))))
        vm.refresh()
        idle()
        assertEquals("VND", content(vm).selectedCurrency)
        assertEquals(listOf("VND"), content(vm).currencies)
    }

    @Test
    fun `creating an income POSTs it, then the month reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = income("i1", "20000000"))
        vm.refresh()
        idle()
        var done = false

        vm.createIncome(IncomeIn("20000000", "VND", "Salary", "2026-10-05")) { done = true }
        idle()

        assertTrue(done)
        assertTrue(server.log.contains("POST /v1/apps/expenses/incomes $INCOME_IN"))
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `saving an income PUTs the whole income, then the month reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server, writeAnswer = income("i1", "20000000"))
        vm.refresh()
        idle()

        vm.saveIncome("i1", IncomeIn("20000000", "VND", "Salary", "2026-10-05"))
        idle()

        assertTrue(server.log.contains("PUT /v1/apps/expenses/incomes/i1 $INCOME_IN"))
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `deleting an income hands back what DELETE returned, and restoring sends exactly that`() =
        runTest(dispatcher) {
            val server = Server()
            val vm = vmOver(server, writeAnswer = income("i1", "20000000"))
            vm.refresh()
            idle()
            var got: IncomeOut? = null

            vm.deleteIncome("i1") { got = it }
            idle()
            assertEquals("i1", got?.id)
            vm.restoreIncome(got!!)
            idle()

            assertTrue(server.log.contains("DELETE /v1/apps/expenses/incomes/i1"))
            assertTrue(server.log.contains("POST /v1/apps/expenses/incomes/i1/restore $INCOME_IN"))
            assertEquals(3, server.gets.size)
        }
```

Append to `ExpensesChatCardTest.kt`, after the goal card's parse test:

```kotlin
    @Test
    fun `an income card parses its seven params, and another Expenses card is not one`() {
        val params = mapOf(
            "incomeId" to "i1",
            "title" to "Lương",
            "amount" to "20000000",
            "currency" to "VND",
            "day" to "2026-10-21",
            "left" to "-250000",
            "event" to "income_logged",
        )
        val card = ChatCard(appId = "expenses", title = "Lương", params = params, id = "c1")
        assertEquals(
            IncomeCard("i1", "Lương", "20000000", "VND", LocalDate.of(2026, 10, 21), "-250000", "c1"),
            incomeCardOf(card),
        )
        for (key in params.keys) assertNull(key, incomeCardOf(card.copy(params = params - key)))
        assertNull(incomeCardOf(card.copy(params = params + ("day" to "21/10"))))
        assertNull(incomeCardOf(card.copy(params = params + ("left" to "lots"))))
        assertNull(incomeCardOf(card.copy(params = params + ("event" to "goal_added"))))
        assertNull(incomeCardOf(card.copy(params = null)))
        // No other Expenses card reads it as its own.
        assertNull(expenseCardOf(card))
        assertNull(budgetCardOf(card))
        assertNull(netWorthCardOf(card))
        assertNull(loanCardOf(card))
        assertNull(goalCardOf(card))
    }
```

Append to `ExpensesAppEntryTest.kt`:

```kotlin
    @Test
    fun `an income card opens Spending on its month with its sheet`() {
        val card = mapOf(
            "incomeId" to "i1",
            "title" to "Lương",
            "amount" to "20000000",
            "currency" to "VND",
            "day" to "2026-09-30",
            "left" to "17000000",
            "event" to "income_logged",
        )
        assertEquals(IncomeTarget(income = "i1", month = YearMonth.of(2026, 9)), incomeTargetOf(card))
        assertNull(incomeTargetOf(card - "event"))
        assertNull(incomeTargetOf(card - "day"))
        assertNull(incomeTargetOf(card + ("event" to "logged")))
        // It opens neither Assets nor Funds.
        assertNull(assetsTargetOf(card))
        assertNull(fundsTargetOf(card))
    }
```

(add `import java.time.YearMonth` if the file lacks it).

- [ ] **Step 3: Run them to verify they fail**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q`
Expected: FAIL to compile: `IncomeDraft`, `monthCardOf`, `dayRowsOf`, `ExpensesContent.incomes`, `createIncome`, `incomeCardOf` and `incomeTargetOf` do not exist.

- [ ] **Step 4: The Android logic**

Create `apps/expenses/ui/src/main/kotlin/IncomeLogic.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** The income card's event (apps/expenses/service/tools.py `_income_card`, Phase 4 spec §5.2). */
internal const val INCOME_EVENT = "income_logged"

/** An income row's glyph (ruling 13), drawn where an expense row draws its category. */
internal const val INCOME_GLYPH = "💵"

/** An income row's list key (spec §4.3): never an expense's bare id, a day, or one of the fixed keys. */
internal fun incomeKey(id: String): String = "income-$id"

/** An income's amount as its row and its card show it: "+₫20,000,000". */
internal fun incomeAmountText(amount: String, currency: String, locale: Locale): String =
    "+" + formatMoney(amount, currency, locale)

/** An amount as typed, read as both parsers read it ("," is a decimal point); null when it is not a number. */
internal fun typedAmount(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()

/** The server's Amount bounds (apps/expenses/service/models.py): > 0, at most 2 decimals and 12 digits. */
internal fun BigDecimal.isAmount(): Boolean = signum() > 0 && scale() <= 2 && precision() - scale() <= 10

private val CURRENCY_CODE = Regex("^[A-Z]{3}$")

/**
 * The income sheet's fields as typed (spec §4.4). [Serializable] so [ExpensesScreen] keeps it across a rotation with a
 * plain `rememberSaveable`.
 */
internal data class IncomeDraft(
    val amount: String,
    val currency: String,
    val title: String,
    val day: LocalDate,
) : Serializable {
    // The server's bounds: an Amount, a 1..120 title, an ISO code.
    val isValid: Boolean
        get() = typedAmount(amount)?.isAmount() == true &&
            title.trim().length in 1..120 &&
            CURRENCY_CODE.matches(currency)

    /** The whole income: a PUT is a whole edit. Only for a valid draft. */
    fun toInput(): IncomeIn = IncomeIn(
        amount = typedAmount(amount)!!.toPlainString(),
        currency = currency,
        title = title.trim(),
        receivedOn = day.toString(),
    )

    companion object {
        fun of(income: IncomeOut) =
            IncomeDraft(income.amount, income.currency, income.title, LocalDate.parse(income.receivedOn))
    }
}

/**
 * A new income (spec §4.4): the ring's currency, else the newest expense's, else the locale's; today, or a past month's
 * last day, as a new expense's.
 */
internal fun newIncome(
    selected: String?,
    recent: List<String>,
    viewed: YearMonth,
    today: LocalDate,
    locale: Locale,
): IncomeDraft = IncomeDraft("", newExpenseCurrency(selected, recent, locale), "", newExpenseDay(viewed, today))

/** The income as a restore body: Undo puts back exactly what DELETE answered. */
internal fun IncomeOut.toInput(): IncomeIn =
    IncomeIn(amount = amount, currency = currency, title = title, receivedOn = receivedOn)

/** What the month card shows for the ring's currency (spec §4.2). */
internal sealed interface MonthCardState {
    /** No income this month in that currency: the one quiet "＋ Add income" line. */
    data object Prompt : MonthCardState

    /**
     * The four lines. [fundSpent] is what funds paid for, null when nothing was (the muted line's); [left] is Left's
     * absolute value, and [over] says it is below 0 ("Over by").
     */
    data class Figures(
        val income: String,
        val spent: String,
        val fundSpent: String?,
        val intoFunds: String,
        val left: String,
        val over: Boolean,
    ) : MonthCardState
}

/**
 * The month card for [content]'s selected currency, or null for none at all: an older server sends no figures (it has
 * no /incomes), and a month with no currency has nothing to show it for (ruling 4). A currency with no figures row
 * reads as no income (ruling 7).
 */
internal fun monthCardOf(content: ExpensesContent): MonthCardState? {
    val figures = content.figures ?: return null
    val currency = content.selectedCurrency ?: return null
    val row = figures.firstOrNull { it.currency == currency }
        ?.takeIf { BigDecimal(it.income).signum() > 0 }
        ?: return MonthCardState.Prompt
    val left = BigDecimal(row.left)
    return MonthCardState.Figures(
        income = row.income,
        spent = row.spent,
        fundSpent = row.fundSpent.takeIf { BigDecimal(it).signum() > 0 },
        intoFunds = row.intoFunds,
        left = left.abs().toPlainString(),
        over = left.signum() < 0,
    )
}

/** One row of a day group (spec §4.3): an income or an expense, each with its list key. */
internal sealed interface DayRow {
    val key: String

    data class Income(val income: IncomeOut) : DayRow {
        override val key: String get() = incomeKey(income.id)
    }

    data class Spent(val expense: ExpenseOut) : DayRow {
        override val key: String get() = expense.id
    }
}

/**
 * The month's rows by day, newest day first; within a day the incomes first, then the expenses, each in the server's
 * order (spec §4.3). Of the selected currency when there are two chips (ruling 12).
 */
internal fun dayRowsOf(content: ExpensesContent): Map<String, List<DayRow>> {
    fun shown(currency: String) = content.currencies.size < 2 || currency == content.selectedCurrency
    val incomes = content.incomes.filter { shown(it.currency) }.groupBy { it.receivedOn }
    val expenses = content.items.filter { shown(it.currency) }.groupBy { it.spentOn }
    return (incomes.keys + expenses.keys).sortedDescending().associateWith { day ->
        incomes[day].orEmpty().map(DayRow::Income) + expenses[day].orEmpty().map(DayRow::Spent)
    }
}
```

In `ExpenseEditor.kt`'s `ExpenseDraft`, replace the `parsed` property and `isValid` with:

```kotlin
    private val parsed: BigDecimal? get() = typedAmount(amount)

    // The server's bounds (apps/expenses/service/models.py): an Amount (IncomeLogic.kt isAmount); a 1..120 title.
    val isValid: Boolean
        get() = parsed?.isAmount() == true &&
            title.trim().length in 1..120 &&
            CURRENCY.matches(currency)
```

In `ExpensesViewModel.kt`, add the imports `com.superin.apps.expenses.generated.IncomeIn`, `IncomeOut` and `MonthFigures`. In `ExpensesContent`, after `funds`, add:

```kotlin
    // The month's incomes, newest first (Phase 4 spec §3); none from a server older than Phase 4.
    val incomes: List<IncomeOut> = emptyList(),
    // Each currency's four figures; null only from a server older than Phase 4, which has no /incomes, so the screen
    // then shows no month card at all (spec §4.2).
    val figures: List<MonthFigures>? = null,
```

After `turnOffBudget`, add:

```kotlin
    fun createIncome(input: IncomeIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.createIncome(input) }

    /** The whole income (spec §3). */
    fun saveIncome(id: String, input: IncomeIn, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.saveIncome(id, input) }

    /** [onDeleted] gets what DELETE returned; Undo restores that. */
    fun deleteIncome(id: String, onDeleted: (IncomeOut) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteIncome(id)) }

    fun restoreIncome(income: IncomeOut) = mutate(onSuccess = {}) { api.restoreIncome(income.id, income.toInput()) }
```

In `show`, after `funds = page.funds.orEmpty(),`, add `incomes = page.incomes.orEmpty(),` and `figures = page.figures,`.

In `ExpensesApi.kt`, add the imports `IncomeIn` and `IncomeOut`, `private const val INCOMES_PATH = "/v1/apps/expenses/incomes"`, and at the end of the class:

```kotlin
    suspend fun createIncome(input: IncomeIn): IncomeOut = client.post(INCOMES_PATH) { setBody(input) }.body()

    /** The whole income (spec §3): the server replaces it. */
    suspend fun saveIncome(id: String, input: IncomeIn): IncomeOut =
        client.put("$INCOMES_PATH/$id") { setBody(input) }.body()

    /** The income as it was: what [restoreIncome] sends back. */
    suspend fun deleteIncome(id: String): IncomeOut = client.delete("$INCOMES_PATH/$id").body()

    suspend fun restoreIncome(id: String, input: IncomeIn): IncomeOut =
        client.post("$INCOMES_PATH/$id/restore") { setBody(input) }.body()
```

In `ExpensesChatCard.kt`, after `goalCardFill`, add:

```kotlin
/** What expenses.income puts in its card (apps/expenses/service/tools.py `_income_card`, spec §5.2). */
internal data class IncomeCard(
    val incomeId: String,
    val title: String,
    val amount: String,
    val currency: String,
    val day: LocalDate,
    // The month's Left in [currency] after this income; below 0 is over.
    val left: String,
    val cardId: String?,
)

/** An income card with every one of its seven params readable, else null (the AppEntry then draws the default). */
internal fun incomeCardOf(card: ChatCard): IncomeCard? {
    val p = card.params.orEmpty()
    if (p["event"] != INCOME_EVENT) return null
    fun text(key: String) = p[key]?.ifEmpty { null }
    fun decimal(key: String) = text(key)?.takeIf { it.toBigDecimalOrNull() != null }
    return IncomeCard(
        incomeId = text("incomeId") ?: return null,
        title = text("title") ?: return null,
        amount = decimal("amount") ?: return null,
        currency = text("currency") ?: return null,
        day = text("day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null,
        left = decimal("left") ?: return null,
        cardId = card.id,
    )
}
```

In `ExpensesAppEntry.kt`, after `fundsTargetOf`, add:

```kotlin
/** What an income card opens (spec §5.2): Spending on [month], with [income]'s sheet once it is loaded. */
internal data class IncomeTarget(val income: String, val month: YearMonth)

/** An income card's params (`incomeId` and `day`, parallel to an expense card's `expenseId` and `spentOn`), else null. */
internal fun incomeTargetOf(params: Map<String, String>): IncomeTarget? {
    if (params["event"] != INCOME_EVENT) return null
    val income = params["incomeId"]?.ifEmpty { null } ?: return null
    val day = params["day"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return IncomeTarget(income, YearMonth.from(day))
}
```

- [ ] **Step 5: Run the Android tests to verify they pass**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest :apps-expenses-ui:ktlintCheck --console=plain -q`
Expected: PASS, the existing editor tests included (the draft's bounds are unchanged).

- [ ] **Step 6: Write the failing web tests**

In `web/src/apps/expenses/expensesLogic.test.ts`, add to the `./expensesLogic` import (`formatMoney` too, unless the file already imports it): `INCOME_GLYPH, formatMoney, incomeAmountText, incomeCardOf, incomeDraftNew, incomeDraftOf, incomeDraftToInput, incomeDraftValid, incomeKey, incomeTargetOf, incomeToInput, type IncomeDraft`; add `Expense`, `IncomeOut` and `MonthFigures` to the `./expensesApi` type import (it already has `CurrencyBudget`); add `import { dayRowsOf, monthCardOf, type ExpensesContent } from "./ExpensesController";`. Append:

```ts
// IncomeLogicTest.kt
const INCOME_TODAY = "2026-10-21";
const incomeRow = (id: string, day = "2026-10-05", currency = "VND"): IncomeOut =>
  ({ id, amount: "20000000", currency, title: "Salary", received_on: day });
const spentRow = (id: string, day = "2026-10-05", currency = "VND"): Expense =>
  ({ id, amount: "50000", currency, title: "Pho", category: "food", spent_on: day, created_at: `${day}T09:00:00Z` });
const inactiveBudget = (currency: string): CurrencyBudget =>
  ({ currency, active: false, total_limit: "0", total_spent: "0", remaining: "0", rows: [] });
const figuresRow = ({
  currency = "VND", income = "20000000", spent = "3000000", into = "2000000", left = "15000000", fundSpent = "0",
} = {}): MonthFigures => ({ currency, income, spent, into_funds: into, left, fund_spent: fundSpent });
const incomeContent = ({
  items = [] as Expense[], incomes = [] as IncomeOut[], figures = [figuresRow()] as MonthFigures[] | null,
  budgets = [inactiveBudget("VND")], selected = "VND" as string | null,
} = {}): ExpensesContent => ({
  month: "2026-10", currentMonth: "2026-10", items, totals: [], previousTotals: [], selectedCurrency: selected,
  categories: [], customCategories: false, budgets, funds: [], incomes, figures,
});

test("a new income starts in the selected currency, and on a past month on its last day", () => {
  expect(incomeDraftNew("VND", [], "2026-10", INCOME_TODAY, "en"))
    .toEqual({ amount: "", currency: "VND", title: "", day: INCOME_TODAY });
  expect(incomeDraftNew("VND", [], "2026-09", INCOME_TODAY, "en").day).toBe("2026-09-30");
  // No chip: the newest expense's currency.
  expect(incomeDraftNew(null, ["JPY"], "2026-10", INCOME_TODAY, "en").currency).toBe("JPY");
});

test("an income draft is valid only with a positive amount, a title and a currency", () => {
  const good: IncomeDraft = { amount: "20000000", currency: "VND", title: "Salary", day: INCOME_TODAY };
  expect(incomeDraftValid(good)).toBe(true);
  expect(incomeDraftValid({ ...good, amount: "14,5" })).toBe(true);
  for (const bad of ["", "0", "1.234", "12345678901", "abc"]) expect(incomeDraftValid({ ...good, amount: bad }), bad).toBe(false);
  expect(incomeDraftValid({ ...good, title: "   " })).toBe(false);
  expect(incomeDraftValid({ ...good, title: "x".repeat(121) })).toBe(false);
  expect(incomeDraftValid({ ...good, currency: "vnd" })).toBe(false);
});

test("an income opens as its draft, and the draft sends the trimmed title and the plain amount", () => {
  expect(incomeDraftOf(incomeRow("i1"))).toEqual({ amount: "20000000", currency: "VND", title: "Salary", day: "2026-10-05" });
  expect(incomeDraftToInput({ amount: "14,50", currency: "USD", title: "  Bonus ", day: INCOME_TODAY }))
    .toEqual({ amount: "14.50", currency: "USD", title: "Bonus", received_on: INCOME_TODAY });
  // Undo sends back exactly what DELETE answered.
  expect(incomeToInput(incomeRow("i1"))).toEqual({ amount: "20000000", currency: "VND", title: "Salary", received_on: "2026-10-05" });
});

test("an older server's month shows no income card", () => {
  const older = incomeContent({ items: [spentRow("e1")], figures: null });
  expect(monthCardOf(older)).toBeNull();
  expect(dayRowsOf(older).map(([, rows]) => rows.map((r) => r.key))).toEqual([["e1"]]);
});

test("a month without income shows the add line", () => {
  const spentOnly = figuresRow({ income: "0", into: "0", left: "-3000000" });
  expect(monthCardOf(incomeContent({ figures: [spentOnly] }))).toEqual({ kind: "prompt" });
  // A currency with no figures this month (only last month's spending) reads as no income.
  expect(monthCardOf(incomeContent({ figures: [] }))).toEqual({ kind: "prompt" });
  // No currency at all: nothing to show the card for.
  expect(monthCardOf(incomeContent({ figures: [], budgets: [], selected: null }))).toBeNull();
});

test("a month with income shows the four figures for the selected currency", () => {
  const usd = figuresRow({ currency: "USD", income: "100", spent: "40", into: "0", left: "60" });
  const both = incomeContent({ figures: [usd, figuresRow()], budgets: [inactiveBudget("USD"), inactiveBudget("VND")] });
  expect(monthCardOf(both)).toEqual({
    kind: "figures", income: "20000000", spent: "3000000", fundSpent: null, intoFunds: "2000000", left: "15000000", over: false,
  });
  expect(monthCardOf({ ...both, selectedCurrency: "USD" })).toEqual({
    kind: "figures", income: "100", spent: "40", fundSpent: null, intoFunds: "0", left: "60", over: false,
  });
});

test("the fund line shows only when something was paid from funds", () => {
  const paid = monthCardOf(incomeContent({ figures: [figuresRow({ fundSpent: "1500000" })] }));
  expect(paid?.kind === "figures" && paid.fundSpent).toBe("1500000");
  const none = monthCardOf(incomeContent({ figures: [figuresRow({ fundSpent: "0" })] }));
  expect(none?.kind === "figures" && none.fundSpent).toBeNull();
});

test("a negative Left reads as over", () => {
  const over = monthCardOf(incomeContent({ figures: [figuresRow({ left: "-250000.50" })] }));
  expect(over?.kind === "figures" && [over.left, over.over]).toEqual(["250000.50", true]);
  const even = monthCardOf(incomeContent({ figures: [figuresRow({ left: "0" })] }));
  expect(even?.kind === "figures" && [even.left, even.over]).toEqual(["0", false]);
});

test("within a day, incomes come before expenses", () => {
  const days = dayRowsOf(incomeContent({
    items: [spentRow("e2", "2026-10-09"), spentRow("e1")],
    incomes: [incomeRow("i2", "2026-10-07"), incomeRow("i1")],
  }));
  expect(days.map(([day]) => day)).toEqual(["2026-10-09", "2026-10-07", "2026-10-05"]);
  expect(days[2][1].map((r) => r.key)).toEqual(["income-i1", "e1"]);
});

test("two currencies show the selected one's incomes only", () => {
  const days = dayRowsOf(incomeContent({
    items: [spentRow("e1", "2026-10-05", "USD")],
    incomes: [incomeRow("i1", "2026-10-05", "USD"), incomeRow("i2")],
    budgets: [inactiveBudget("USD"), inactiveBudget("VND")],
  }));
  expect(days.flatMap(([, rows]) => rows.map((r) => r.key))).toEqual(["income-i2"]);
});

test("an income row's key is income- and its amount carries a plus", () => {
  expect(incomeKey("i1")).toBe("income-i1");
  expect(INCOME_GLYPH).toBe("💵");
  expect(incomeAmountText("20000000", "VND", "en")).toBe(`+${formatMoney("20000000", "VND", "en")}`);
});
```

In the same file, beside the goal card's parse test (the `// ExpensesChatCardTest.kt` section), add:

```ts
test("an income card parses its seven params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-10-21", left: "-250000", event: "income_logged",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Lương", params, id: "c1" };
  expect(incomeCardOf(card)).toEqual({
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-10-21", left: "-250000", cardId: "c1",
  });
  for (const key of Object.keys(params)) expect(incomeCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  expect(incomeCardOf({ ...card, params: { ...params, day: "21/10" } })).toBeNull();
  expect(incomeCardOf({ ...card, params: { ...params, left: "lots" } })).toBeNull();
  expect(incomeCardOf({ ...card, params: { ...params, event: "goal_added" } })).toBeNull();
  expect(incomeCardOf({ ...card, params: undefined })).toBeNull();
  // No other Expenses card reads it as its own.
  expect([expenseCardOf(card), budgetCardOf(card), netWorthCardOf(card), loanCardOf(card), goalCardOf(card)])
    .toEqual([null, null, null, null, null]);
});
```

and beside the funds target test (the `// ExpensesAppEntryTest.kt` section):

```ts
test("an income card opens Spending on its month with its sheet", () => {
  const card = {
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-09-30", left: "17000000", event: "income_logged",
  };
  expect(incomeTargetOf(card)).toEqual({ income: "i1", month: "2026-09" });
  expect(incomeTargetOf(without(card, "event"))).toBeNull();
  expect(incomeTargetOf(without(card, "day"))).toBeNull();
  expect(incomeTargetOf({ ...card, event: "logged" })).toBeNull();
  // It opens neither Assets nor Funds.
  expect(assetsTargetOf(card)).toBeNull();
  expect(fundsTargetOf(card)).toBeNull();
});
```

In `web/src/apps/expenses/ExpensesController.test.ts`, add `type IncomeOut` to the `./expensesApi` import and append:

```ts
const incomeJson = (id: string, amount: string): IncomeOut =>
  ({ id, amount, currency: "VND", title: "Salary", received_on: "2026-10-05" });
const INCOME_IN = { amount: "20000000", currency: "VND", title: "Salary", received_on: "2026-10-05" };
/** An income-only VND month as this server answers it. */
const incomeMonth = () => ({
  ...page([], [], [], [budget("VND")]),
  incomes: [incomeJson("i1", "20000000")],
  figures: [{ currency: "VND", income: "20000000", spent: "0", into_funds: "0", left: "20000000", fund_spent: "0" }],
});
const bodyOf = (line: string) => JSON.parse(line.slice(line.indexOf("{")));

test("the month carries incomes and figures, none from an older server", async () => {
  const { c } = await server({ "2026-10": incomeMonth() });
  c.refresh();
  await flush();
  expect(content(c).incomes.map((i) => i.id)).toEqual(["i1"]);
  expect(content(c).figures?.[0].left).toBe("20000000");
  // A server from before Phase 4 sends neither: no incomes, and figures stay null (no month card).
  const older = await server({ "2026-10": page([], [], [], [budget("VND")]) });
  older.c.refresh();
  await flush();
  expect(content(older.c).incomes).toEqual([]);
  expect(content(older.c).figures).toBeNull();
});

test("an income-only month selects its currency", async () => {
  const { c } = await server({ "2026-10": incomeMonth() });
  c.refresh();
  await flush();
  expect(content(c).selectedCurrency).toBe("VND");
  expect(currencies(content(c))).toEqual(["VND"]);
});

test("creating an income POSTs it, then the month reloads", async () => {
  const { c, log, gets } = await server({}, incomeJson("i1", "20000000"));
  c.refresh();
  await flush();
  let done = false;
  c.createIncome(INCOME_IN, () => (done = true));
  await flush();
  expect(done).toBe(true);
  expect(bodyOf(log.find((l) => l.startsWith("POST /v1/apps/expenses/incomes "))!)).toEqual(INCOME_IN);
  expect(gets()).toHaveLength(2);
});

test("saving an income PUTs the whole income, then the month reloads", async () => {
  const { c, log, gets } = await server({}, incomeJson("i1", "20000000"));
  c.refresh();
  await flush();
  c.saveIncome("i1", INCOME_IN);
  await flush();
  expect(bodyOf(log.find((l) => l.startsWith("PUT /v1/apps/expenses/incomes/i1 "))!)).toEqual(INCOME_IN);
  expect(gets()).toHaveLength(2);
});

test("deleting an income hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, log, gets } = await server({}, incomeJson("i1", "20000000"));
  c.refresh();
  await flush();
  let got: IncomeOut | null = null;
  c.deleteIncome("i1", (row) => (got = row));
  await flush();
  expect(got!.id).toBe("i1");
  c.restoreIncome(got!);
  await flush();
  expect(log.some((l) => l.startsWith("DELETE /v1/apps/expenses/incomes/i1"))).toBe(true);
  expect(bodyOf(log.find((l) => l.startsWith("POST /v1/apps/expenses/incomes/i1/restore"))!)).toEqual(INCOME_IN);
  expect(gets()).toHaveLength(3);
});
```

The two fixture files name `IncomeLogicTest.kt`, `ExpensesViewModelTest.kt`, `ExpensesChatCardTest.kt` and `ExpensesAppEntryTest.kt` already or through the comment added above, so `check_parity` pairs every new Kotlin title with its web twin.

- [ ] **Step 7: Run them to verify they fail**

Run: `cd web && npm run typecheck`
Expected: FAIL: the new names do not exist.

- [ ] **Step 8: The web data layer**

In `web/src/apps/expenses/expensesApi.ts`, add the types:

```ts
export type IncomeIn = components["schemas"]["IncomeIn"];
export type IncomeOut = components["schemas"]["IncomeOut"];
export type MonthFigures = components["schemas"]["MonthFigures"];
```

add to the interface:

```ts
  createIncome(input: IncomeIn): Promise<IncomeOut>;
  /** The whole income (spec §3): the server replaces it. */
  saveIncome(id: string, input: IncomeIn): Promise<IncomeOut>;
  /** The income as it was: what `restoreIncome` sends back. */
  deleteIncome(id: string): Promise<IncomeOut>;
  restoreIncome(id: string, input: IncomeIn): Promise<IncomeOut>;
```

and to `createExpensesApi` (beside `const goal = …`, add `const income = (income_id: string) => ({ params: { path: { income_id } } });`):

```ts
    createIncome: (input) => must(http.api.POST("/v1/apps/expenses/incomes", { body: input })),
    saveIncome: (id, input) => must(http.api.PUT("/v1/apps/expenses/incomes/{income_id}", { ...income(id), body: input })),
    deleteIncome: (id) => must(http.api.DELETE("/v1/apps/expenses/incomes/{income_id}", income(id))),
    restoreIncome: (id, input) =>
      must(http.api.POST("/v1/apps/expenses/incomes/{income_id}/restore", { ...income(id), body: input })),
```

In `web/src/apps/expenses/expensesLogic.ts`:
- Add `IncomeIn` and `IncomeOut` to the `./expensesApi` type import.
- Widen the amount helpers so a draft of either kind reads them: `const amountOf = (d: { amount: string }): string => …`, `const wireAmount = (d: { amount: string }): string => …`, and `export const draftValid = (d: Pick<ExpenseDraft, "amount" | "title" | "currency">): boolean => { … }` (bodies unchanged).
- After `draftWithCurrency`, add:

```ts
/** IncomeLogic.kt INCOME_EVENT: the income card's event (apps/expenses/service/tools.py `_income_card`). */
export const INCOME_EVENT = "income_logged";

/** IncomeLogic.kt INCOME_GLYPH (ruling 13), drawn where an expense row draws its category. */
export const INCOME_GLYPH = "💵";

/** IncomeLogic.kt incomeKey: an income row's list key, never an expense's bare id, a day or a fixed key. */
export const incomeKey = (id: string): string => `income-${id}`;

/** IncomeLogic.kt incomeAmountText: an income's amount as its row and its card show it, "+₫20,000,000". */
export const incomeAmountText = (amount: string, currency: string, locale: string): string =>
  `+${formatMoney(amount, currency, locale)}`;

/** IncomeLogic.kt IncomeDraft: the income sheet's fields as typed (spec §4.4). `day` is "YYYY-MM-DD". */
export type IncomeDraft = { amount: string; currency: string; title: string; day: string };

/** The server's bounds, as an expense draft's: an Amount, a 1..120 title, an ISO code. */
export const incomeDraftValid = (d: IncomeDraft): boolean => draftValid(d);

/** The whole income: a PUT is a whole edit. Only for a valid draft. */
export const incomeDraftToInput = (d: IncomeDraft): IncomeIn =>
  ({ amount: wireAmount(d), currency: d.currency, title: d.title.trim(), received_on: d.day });

export const incomeDraftOf = (i: IncomeOut): IncomeDraft =>
  ({ amount: plainAmount(i.amount), currency: i.currency, title: i.title, day: i.received_on });

/**
 * IncomeLogic.kt newIncome: the ring's currency, else the newest expense's, else the language's; today, or a past
 * `month`'s last day, as a new expense's.
 */
export const incomeDraftNew = (
  selected: string | null, recent: readonly string[], month: string, today: string, locale: Locale,
): IncomeDraft => ({ amount: "", currency: newExpenseCurrency(selected, recent, locale), title: "", day: newExpenseDay(month, today) });

/** The income as a restore body: Undo puts back exactly what DELETE answered. */
export const incomeToInput = (i: IncomeOut): IncomeIn =>
  ({ amount: i.amount, currency: i.currency, title: i.title, received_on: i.received_on });
```

- After `goalCardFill`, add:

```ts
/** ExpensesChatCard.kt IncomeCard: what expenses.income puts in its card (spec §5.2). `left` below 0 is over. */
export type IncomeCard = {
  incomeId: string; title: string; amount: string; currency: string; day: string; left: string; cardId: string | null;
};

/** An income card with every one of its seven params readable, else null (the entry then draws the default). */
export function incomeCardOf(card: components["schemas"]["ChatCard"]): IncomeCard | null {
  const p = card.params ?? {};
  if (p.event !== INCOME_EVENT) return null;
  const incomeId = p.incomeId || null;
  const title = p.title || null;
  const currency = p.currency || null;
  const amount = decimalOrNull(p.amount);
  const left = decimalOrNull(p.left);
  const day = dayOrNull(p.day);
  if (incomeId === null || title === null || currency === null || amount === null || left === null || day === null) return null;
  return { incomeId, title, amount, currency, day, left, cardId: card.id ?? null };
}

/** ExpensesAppEntry.kt IncomeTarget: Spending on `month` ("YYYY-MM"), with `income`'s sheet once it is loaded. */
export type IncomeTarget = { income: string; month: string };

/** An income card's params (`incomeId` and `day`, parallel to an expense card's `expenseId` and `spentOn`), else null. */
export function incomeTargetOf(params: Readonly<Record<string, string>>): IncomeTarget | null {
  if (params.event !== INCOME_EVENT) return null;
  const income = params.incomeId || null;
  const day = dayOrNull(params.day);
  return income !== null && day !== null ? { income, month: monthOf(day) } : null;
}
```

In `web/src/apps/expenses/ExpensesController.ts`:
- Add `IncomeIn`, `IncomeOut`, `MonthFigures` to the `./expensesApi` type import, and `incomeKey`, `incomeToInput`, `isPositive`, `ringFigureOf` to the `./expensesLogic` import.
- In `ExpensesContent`, after `funds`, add:

```ts
  // The month's incomes, newest first (Phase 4 spec §3); none from a server older than Phase 4.
  incomes: IncomeOut[];
  // Each currency's four figures; null only from an older server, which has no /incomes: no month card at all.
  figures: MonthFigures[] | null;
```

- After `canGoNext`, add:

```ts
/** IncomeLogic.kt MonthCardState: what the month card shows for the ring's currency (spec §4.2). */
export type MonthCardState =
  | { kind: "prompt" }
  | { kind: "figures"; income: string; spent: string; fundSpent: string | null; intoFunds: string; left: string; over: boolean };

/**
 * IncomeLogic.kt monthCardOf: null for no card at all (an older server, or a month with no currency, ruling 4); a
 * currency with no figures row reads as no income (ruling 7). `left` is Left's absolute value, `over` its sign.
 */
export function monthCardOf(c: ExpensesContent): MonthCardState | null {
  if (c.figures === null || c.selectedCurrency === null) return null;
  const row = c.figures.find((f) => f.currency === c.selectedCurrency);
  if (!row || !isPositive(row.income)) return { kind: "prompt" };
  const left = ringFigureOf(row.left);
  return {
    kind: "figures", income: row.income, spent: row.spent, fundSpent: isPositive(row.fund_spent) ? row.fund_spent : null,
    intoFunds: row.into_funds, left: left.amount, over: left.over,
  };
}

/** IncomeLogic.kt DayRow: one row of a day group, an income or an expense, with its list key. */
export type DayRow =
  | { kind: "income"; key: string; income: IncomeOut }
  | { kind: "expense"; key: string; expense: Expense };

/**
 * IncomeLogic.kt dayRowsOf: the month's rows by day, newest day first; within a day the incomes first, then the
 * expenses, each in the server's order (spec §4.3). Of the selected currency when there are two chips (ruling 12).
 */
export function dayRowsOf(c: ExpensesContent): [string, DayRow[]][] {
  const two = currencies(c).length >= 2;
  const shown = (currency: string) => !two || currency === c.selectedCurrency;
  const days = new Map<string, { incomes: DayRow[]; expenses: DayRow[] }>();
  const at = (day: string) => {
    const found = days.get(day);
    if (found) return found;
    const made = { incomes: [] as DayRow[], expenses: [] as DayRow[] };
    days.set(day, made);
    return made;
  };
  for (const i of c.incomes) if (shown(i.currency)) at(i.received_on).incomes.push({ kind: "income", key: incomeKey(i.id), income: i });
  for (const e of c.items) if (shown(e.currency)) at(e.spent_on).expenses.push({ kind: "expense", key: e.id, expense: e });
  return [...days.keys()].sort().reverse().map((day) => [day, [...days.get(day)!.incomes, ...days.get(day)!.expenses]]);
}
```

- After `turnOffBudget`, add:

```ts
  createIncome(input: IncomeIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.createIncome(input)), onSuccess);
  }

  /** The whole income (spec §3). */
  saveIncome(id: string, input: IncomeIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.saveIncome(id, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores that. */
  deleteIncome(id: string, onDeleted?: (row: IncomeOut) => void): void {
    this.mutate(async (signal) => {
      const row = await this.api.deleteIncome(id);
      if (!signal.aborted) onDeleted?.(row);
    });
  }

  restoreIncome(row: IncomeOut): void {
    this.mutate(async () => void (await this.api.restoreIncome(row.id, incomeToInput(row))));
  }
```

- In `show`, after `funds: page.funds ?? [],`, add `incomes: page.incomes ?? [], figures: page.figures ?? null,` (read defensively: an older server sends neither).

In `web/src/platform/snapshots.ts`, add the line `// 4: Expenses' month gained incomes and figures.` under the version list and set `const SNAPSHOT_VERSION = 4;` (ruling 15): a saved month without the two fields reads as none instead of crashing `dayRowsOf`.

Fix any other web fixture the typecheck names (an `ExpensesContent` literal now needs `incomes: [], figures: null`).

- [ ] **Step 9: Run the web checks and the parity lint**

Run: `cd web && npm run typecheck && npm run lint && npm test`
Expected: PASS.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`
Expected: clean: every new Kotlin title in `IncomeLogicTest.kt`, `ExpensesViewModelTest.kt`, `ExpensesChatCardTest.kt` and `ExpensesAppEntryTest.kt` has its web twin.

- [ ] **Step 10: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/IncomeLogic.kt apps/expenses/ui/src/main/kotlin/ExpensesApi.kt apps/expenses/ui/src/main/kotlin/ExpensesViewModel.kt apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/test/kotlin/IncomeLogicTest.kt apps/expenses/ui/src/test/kotlin/ExpensesViewModelTest.kt apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/ExpensesController.ts web/src/apps/expenses/expensesLogic.test.ts web/src/apps/expenses/ExpensesController.test.ts web/src/platform/snapshots.ts
git diff --cached --stat
git commit -m "feat(expenses): income data layer and month card logic on both clients

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Android UI — the month card, income rows, the income sheet, the income chat card

**Files:**
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`
- Create: `apps/expenses/ui/src/main/kotlin/IncomeSheet.kt`, `apps/expenses/ui/src/main/kotlin/IncomeViews.kt`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt` (extract `DateFieldRow`), `ExpensesScreen.kt`, `ExpensesChatCard.kt` (`IncomeChatCard`), `ExpensesAppEntry.kt` (`ChatCard` dispatch, `Content`)
- Test: `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`, `ExpensesChatCardTest.kt`; `tools/lint/parity_exceptions.txt`
- Regenerate: `web/src/generated/strings` (codegen copies the new strings; Task 5 reads them)

**Interfaces:**
- Consumes (Task 3): `IncomeDraft`, `IncomeDraft.of`, `toInput()`, `newIncome(...)`, `MonthCardState`, `monthCardOf`, `DayRow`, `dayRowsOf`, `INCOME_GLYPH`, `incomeAmountText`, `IncomeCard`, `incomeCardOf`, `incomeTargetOf`, `ExpensesContent.incomes/figures`, `ExpensesViewModel.createIncome/saveIncome/deleteIncome/restoreIncome`. Existing: `CurrencyField`, `currencyOptions`, `ExpenseDatePickerDialog`, `AmountGrouping`, `formatMoney`, `RaisedCard`, `AnimatedRow`, `Motion`, `semanticsOnlyWhen`.
- Produces:
  - `internal fun DateFieldRow(day: LocalDate, onClick: () -> Unit)` (ExpenseEditor.kt);
  - `internal fun IncomeSheet(editing, draft, onDraft, dirty, currencies, today, error, onSave, onDelete, onDismiss)`;
  - `internal fun MonthCard(state: MonthCardState, currency: String, locale: Locale, onAddIncome: () -> Unit, modifier: Modifier = Modifier)`;
  - `internal fun IncomeChatCard(card: IncomeCard, onOpen: (() -> Unit)?)`;
  - `ExpensesRoute(..., editIncomeId: String? = null)` and `ExpensesScreen`'s six trailing defaulted parameters `editIncomeId`, `onEditIncomeConsumed`, `onCreateIncome`, `onSaveIncome`, `onDeleteIncome`, `onRestoreIncome`;
  - the list keys `month-card`, `by-category` and `income-<id>` (Task 5 uses the same).

- [ ] **Step 1: The strings**

Append to `apps/expenses/ui/src/main/res/values/strings.xml`, before `</resources>`:

```xml
    <!-- Phase 4, income-lite: the month card (spec §4.2) -->
    <string name="expenses_figure_income">Income</string>
    <string name="expenses_figure_spent">Spent</string>
    <string name="expenses_figure_fund_spent">not counting %1$s from funds</string>
    <string name="expenses_figure_into_funds">Into funds</string>
    <string name="expenses_figure_left">Left</string>
    <string name="expenses_figure_over">Over by %1$s</string>
    <string name="expenses_income_add">＋ Income</string>
    <string name="expenses_income_prompt">＋ Add income to see what\'s left this month</string>
    <!-- The income sheet (spec §4.4) -->
    <string name="expenses_income_new">New income</string>
    <string name="expenses_income_edit">Edit income</string>
    <string name="expenses_income_field_title">Source</string>
    <string name="expenses_income_deleted">Income deleted</string>
    <!-- The income chat card (spec §5.2, ruling 14) -->
    <string name="expenses_card_income_logged">Income logged</string>
    <string name="expenses_card_income_left">Left this month: %1$s</string>
    <string name="expenses_card_income_over">Over by %1$s this month</string>
    <string name="expenses_card_open_income">Open</string>
```

and to `values-vi/strings.xml`:

```xml
    <!-- Phase 4, income-lite: the month card (spec §4.2) -->
    <string name="expenses_figure_income">Thu nhập</string>
    <string name="expenses_figure_spent">Đã chi</string>
    <string name="expenses_figure_fund_spent">không tính %1$s từ quỹ</string>
    <string name="expenses_figure_into_funds">Vào quỹ</string>
    <string name="expenses_figure_left">Còn lại</string>
    <string name="expenses_figure_over">Vượt %1$s</string>
    <string name="expenses_income_add">＋ Thu nhập</string>
    <string name="expenses_income_prompt">＋ Thêm thu nhập để biết tháng này còn bao nhiêu</string>
    <!-- The income sheet (spec §4.4) -->
    <string name="expenses_income_new">Khoản thu mới</string>
    <string name="expenses_income_edit">Sửa khoản thu</string>
    <string name="expenses_income_field_title">Nguồn thu</string>
    <string name="expenses_income_deleted">Đã xoá thu nhập</string>
    <!-- The income chat card (spec §5.2, ruling 14) -->
    <string name="expenses_card_income_logged">Đã ghi khoản thu</string>
    <string name="expenses_card_income_left">Tháng này còn lại: %1$s</string>
    <string name="expenses_card_income_over">Tháng này vượt %1$s</string>
    <string name="expenses_card_open_income">Mở</string>
```

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `git checkout -- web/src/generated/tokens.css` if it shows. Expected: `web/src/generated/strings` gains the 16 keys in both languages.

- [ ] **Step 2: Write the failing Compose tests**

In `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`:
- add the imports `com.superin.apps.expenses.generated.IncomeIn`, `com.superin.apps.expenses.generated.IncomeOut` and `com.superin.apps.expenses.generated.MonthFigures`;
- under `USD`, add the fixtures:

```kotlin
// Phase 4: a USD salary on the 5th, and the month's four figures; $16.50 of the $616.50 was paid from a fund.
private val SALARY =
    IncomeOut(id = "i1", amount = "3000.00", currency = "USD", title = "Salary", receivedOn = "2026-10-05")
private val FIGURES = MonthFigures(
    currency = "USD",
    income = "3000.00",
    spent = "600.00",
    intoFunds = "200.00",
    left = "2200.00",
    fundSpent = "16.50",
)
```

- give `content(…)` two last parameters, `incomes: List<IncomeOut> = emptyList()` and `figures: List<MonthFigures>? = null` (null by default: an older server's month, so every existing test keeps its layout), and pass them on as `incomes = incomes, figures = figures` after `funds` in its `ExpensesContent(…)` call;
- give `ExpensesScreenUnderTest` six parameters after `onFundsErrorShown`, passed through to `ExpensesScreen` under the same names:

```kotlin
    editIncomeId: String? = null,
    onEditIncomeConsumed: () -> Unit = {},
    onCreateIncome: (IncomeIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveIncome: (String, IncomeIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteIncome: (String, (IncomeOut) -> Unit) -> Unit = { _, _ -> },
    onRestoreIncome: (IncomeOut) -> Unit = {},
```

Then append inside the class:

```kotlin
    @Test
    fun `the month card shows the four figures and the fund line, between the hero and By category`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))))
        }

        for (text in listOf("$3,000.00", "$600.00", "$200.00", "$2,200.00", "not counting $16.50 from funds")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        compose.onNodeWithText(string(R.string.expenses_figure_into_funds)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_income_add)).assertIsDisplayed()
        // Ruling 1: the hero, then the month card, then By category.
        assertTrue(top("$616.50") < top(string(R.string.expenses_figure_income)))
        assertTrue(top(string(R.string.expenses_figure_left)) < top(string(R.string.expenses_by_category)))
    }

    @Test
    fun `the fund line is absent when funds paid for nothing, and a negative Left reads Over by`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(
            ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES.copy(fundSpent = "0")))),
        )
        compose.setContent { ExpensesScreenUnderTest(state) }

        compose.onNodeWithText("not counting", substring = true).assertDoesNotExist()
        state = ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES.copy(left = "-150.00"))))
        compose.onNodeWithText("Over by $150.00").assertIsDisplayed()
        compose.onNodeWithText("$2,200.00").assertDoesNotExist()
    }

    @Test
    fun `the add line opens a new income whose Save creates it, and an older server shows no card`() {
        var created: IncomeIn? = null
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Data(content()))
        compose.setContent {
            ExpensesScreenUnderTest(state, onCreateIncome = { input, onSuccess ->
                created = input
                onSuccess()
            })
        }
        // figures null: a server older than Phase 4, which has no /incomes.
        compose.onNodeWithText(string(R.string.expenses_income_prompt)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_income_add)).assertDoesNotExist()

        state = ScreenState.Data(content(figures = listOf(FIGURES.copy(income = "0", intoFunds = "0", left = "-600.00"))))
        compose.onNodeWithText(string(R.string.expenses_income_prompt)).performClick()
        compose.onNodeWithText(string(R.string.expenses_income_new)).assertIsDisplayed()
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("3000")
        compose.onNodeWithText(string(R.string.expenses_income_field_title)).performTextInput("Salary")
        saveButton().assertIsEnabled().performClick()

        // The chip's currency and today, the month on screen being the current one.
        assertEquals(IncomeIn(amount = "3000", currency = "USD", title = "Salary", receivedOn = "2026-10-05"), created)
        compose.onNodeWithText(string(R.string.expenses_income_new)).assertDoesNotExist()
    }

    @Test
    fun `an income row reads plus its amount, and its sheet's Save puts the whole income`() {
        var saved: Pair<String, IncomeIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))),
                onSaveIncome = { id, input, onSuccess ->
                    saved = id to input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText("+$3,000.00").assertIsDisplayed()
        compose.onNodeWithText("Salary").performClick()
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Salary")).performTextReplacement("October salary")
        saveButton().performClick()

        val body = IncomeIn(amount = "3000.00", currency = "USD", title = "October salary", receivedOn = "2026-10-05")
        assertEquals("i1" to body, saved)
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting an income closes its sheet, and Undo restores what DELETE returned`() {
        var deleted: String? = null
        var restored: IncomeOut? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))),
                onDeleteIncome = { id, onDeleted ->
                    deleted = id
                    onDeleted(SALARY.copy(title = "Salary (Oct)"))
                },
                onRestoreIncome = { restored = it },
            )
        }

        compose.onNodeWithText("Salary").performClick()
        compose.onNodeWithText(string(R.string.expenses_delete)).performScrollTo().performClick()

        assertEquals("i1", deleted)
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_income_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(SALARY.copy(title = "Salary (Oct)"), restored)
    }

    @Test
    fun `within a day the income row sits above the expenses`() {
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES))))
        }

        // Both on 5 October: the income first, then Lunch.
        assertTrue(top("Salary") < top("Lunch"))
    }

    @Test
    fun `editIncomeId opens that income's sheet once it is loaded, and only once`() {
        var state by mutableStateOf<ScreenState<ExpensesContent>>(ScreenState.Loading)
        var pending by mutableStateOf<String?>("i1")
        var consumed = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                state,
                editIncomeId = pending,
                onEditIncomeConsumed = {
                    consumed++
                    pending = null
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()

        state = ScreenState.Data(content(incomes = listOf(SALARY), figures = listOf(FIGURES)))
        compose.onNode(hasSetTextAction() and hasText("Salary")).assertIsDisplayed()
        assertEquals(1, consumed)

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        // A reload delivers a fresh month; the card's sheet has been spent.
        state = ScreenState.Data(content(incomes = listOf(SALARY.copy(amount = "3100.00")), figures = listOf(FIGURES)))
        compose.onNodeWithText(string(R.string.expenses_income_edit)).assertDoesNotExist()
        assertEquals(1, consumed)
    }
```

In `ExpensesChatCardTest.kt`, after the goal card's UI test:

```kotlin
    @Test
    fun `the income card shows the title, the plus amount and what is left, and Open opens it`() {
        val logged = IncomeCard("i1", "Salary", "3000", "USD", LocalDate.of(2026, 10, 5), "2200", "c1")
        val over = IncomeCard("i2", "Refund", "20", "USD", LocalDate.of(2026, 10, 6), "-150", "c2")
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    IncomeChatCard(logged, onOpen = { opened++ })
                    IncomeChatCard(over, onOpen = null)
                }
            }
        }

        compose.onAllNodesWithText(string(R.string.expenses_card_income_logged)).assertCountEquals(2)
        val texts = listOf(
            "Salary",
            "+$3,000.00",
            "Left this month: $2,200.00",
            "Refund",
            "+$20.00",
            "Over by $150.00 this month",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        // Only the first card has Open.
        compose.onNodeWithText(string(R.string.expenses_card_open_income)).performClick()
        assertEquals(1, opened)
    }
```

Append to `tools/lint/parity_exceptions.txt`, after the goal card's line:

```
ExpensesChatCardTest.kt: the income card shows the title, the plus amount and what is left, and Open opens it — Compose UI test; the web has no component tests
```

- [ ] **Step 3: Run them to verify they fail**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests "*ExpensesScreenTest*" --tests "*ExpensesChatCardTest*" --console=plain -q`
Expected: FAIL to compile: `ExpensesScreen` has no `editIncomeId`/`onCreateIncome` parameters and `IncomeChatCard` does not exist.

- [ ] **Step 4: `DateFieldRow`, shared by both sheets**

In `ExpenseEditor.kt`, replace the date row's whole `InsetGroup { Row(…) { … } }` block inside `ExpenseEditorSheet` with `DateFieldRow(draft.day) { picking = true }`, and add after `ExpenseEditorSheet`:

```kotlin
/** A sheet's date row (the expense editor's and the income sheet's): the label, then the date in the tint; a tap picks. */
@Composable
internal fun DateFieldRow(day: LocalDate, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    InsetGroup {
        Row(
            Modifier
                .fillMaxWidth()
                // Role.Button: not one by shape, but it opens a picker like one.
                .clickable(role = Role.Button, onClick = onClick)
                // Inside the clickable, so the whole 48dp it reserves is the touch target.
                .minimumInteractiveComponentSize()
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.expenses_field_date), style = MaterialTheme.typography.bodyLarge)
            Text(
                day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
```

- [ ] **Step 5: The income sheet**

Create `apps/expenses/ui/src/main/kotlin/IncomeSheet.kt`:

```kotlin
package com.superin.apps.expenses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate

private val SheetEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/**
 * The income sheet (spec §4.4), one sheet for adding and editing: amount, currency and source, the date, then Delete and
 * Save. The draft lives in [ExpensesScreen], which decides what Save and Delete call.
 *
 * @param currencies the month's currencies; the dropdown adds the locale's and the draft's own.
 * @param today the latest date the picker offers: an income is money already received.
 * @param error the failure standing over the list, drawn here because the scrim hides the screen's own snackbar.
 *   [ExpensesScreen] passes it only once Save or Delete was tried.
 * @param onDelete null for a new income, and for one no longer in the loaded month.
 */
@Composable
internal fun IncomeSheet(
    editing: Boolean,
    draft: IncomeDraft,
    onDraft: (IncomeDraft) -> Unit,
    dirty: Boolean,
    currencies: List<String>,
    today: LocalDate,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(false) }
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.expenses_income_edit else R.string.expenses_income_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = SheetEdge.semantics { heading() },
            )
            InsetGroup {
                TextField(
                    value = draft.amount,
                    onValueChange = { onDraft(draft.copy(amount = it)) },
                    label = { Text(stringResource(R.string.expenses_field_amount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    visualTransformation = remember(locale) { AmountGrouping(locale) },
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                InsetSeparator()
                CurrencyField(
                    selected = draft.currency,
                    options = currencyOptions(currencies, draft.currency, locale),
                    onSelect = { onDraft(draft.copy(currency = it)) },
                )
                InsetSeparator()
                TextField(
                    value = draft.title,
                    onValueChange = { onDraft(draft.copy(title = it)) },
                    label = { Text(stringResource(R.string.expenses_income_field_title)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // No spacedBy here: the error row brings its own gap, so it opens and closes with the row.
            Column(Modifier.fillMaxWidth()) {
                DateFieldRow(draft.day) { picking = true }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, SheetEdge) }
            }
            Row(SheetEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                onDelete?.let { delete ->
                    TextButton(
                        onClick = delete,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = draft.isValid, shape = PillShape) {
                    Text(stringResource(R.string.expenses_save))
                }
            }
        }
    }

    if (picking) {
        ExpenseDatePickerDialog(
            initial = draft.day,
            today = today,
            onDismiss = { picking = false },
            onPick = {
                onDraft(draft.copy(day = it))
                picking = false
            },
        )
    }
}

@Preview(name = "Income sheet, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IncomeSheetPreviewLight() = IncomeSheetPreview(darkTheme = false)

@Preview(name = "Income sheet, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun IncomeSheetPreviewDark() = IncomeSheetPreview(darkTheme = true)

@Composable
private fun IncomeSheetPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        IncomeSheet(
            editing = true,
            draft = IncomeDraft("20000000", "VND", "Lương", LocalDate.of(2026, 10, 5)),
            onDraft = {},
            dirty = false,
            currencies = listOf("VND", "USD"),
            today = LocalDate.of(2026, 10, 21),
            error = null,
            onSave = {},
            onDelete = {},
            onDismiss = {},
        )
    }
}
```

- [ ] **Step 6: The month card**

Create `apps/expenses/ui/src/main/kotlin/IncomeViews.kt`:

```kotlin
package com.superin.apps.expenses

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.util.Locale

/**
 * The month card for the ring's currency (spec §4.2): the four figures with an income this month, else the one quiet
 * "＋ Add income" line. The two states cross-fade with the height gliding; within the figures, each changed number
 * cross-fades (ruling 3).
 */
@Composable
internal fun MonthCard(
    state: MonthCardState,
    currency: String,
    locale: Locale,
    onAddIncome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        state,
        modifier,
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        contentKey = { it is MonthCardState.Figures },
        label = "monthCard",
    ) { shown ->
        // The outgoing state only fades on screen; one is read aloud.
        Box(Modifier.semanticsOnlyWhen((shown is MonthCardState.Figures) == (state is MonthCardState.Figures))) {
            when (shown) {
                MonthCardState.Prompt -> IncomePrompt(onAddIncome)
                is MonthCardState.Figures -> FiguresCard(shown, currency, locale, onAddIncome)
            }
        }
    }
}

/** No income this month: one quiet line that opens the income sheet. */
@Composable
private fun IncomePrompt(onAddIncome: () -> Unit) {
    RaisedCard(Modifier.fillMaxWidth().padding(top = Spacing.base)) {
        Text(
            stringResource(R.string.expenses_income_prompt),
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onAddIncome)
                .minimumInteractiveComponentSize()
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            style = MaterialTheme.typography.bodyMedium,
            color = SuperinTheme.colors.tint,
        )
    }
}

/** Income, Spent (with the muted fund line), Into funds and Left, then "＋ Income". */
@Composable
private fun FiguresCard(figures: MonthCardState.Figures, currency: String, locale: Locale, onAddIncome: () -> Unit) {
    RaisedCard(Modifier.fillMaxWidth().padding(top = Spacing.base)) {
        // No spacedBy: the fund line must leave no gap when it is closed, so each line carries its own.
        Column(Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.base)) {
            FigureLine(stringResource(R.string.expenses_figure_income), formatMoney(figures.income, currency, locale))
            FigureLine(
                stringResource(R.string.expenses_figure_spent),
                formatMoney(figures.spent, currency, locale),
                Modifier.padding(top = Spacing.sm),
            )
            // Only when funds paid for something this month (spec §4.2), so two "spent" figures never go unexplained.
            AnimatedRow(figures.fundSpent) {
                Text(
                    stringResource(R.string.expenses_figure_fund_spent, formatMoney(it, currency, locale)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FigureLine(
                stringResource(R.string.expenses_figure_into_funds),
                formatMoney(figures.intoFunds, currency, locale),
                Modifier.padding(top = Spacing.sm),
            )
            val left = formatMoney(figures.left, currency, locale)
            FigureLine(
                stringResource(R.string.expenses_figure_left),
                if (figures.over) stringResource(R.string.expenses_figure_over, left) else left,
                Modifier.padding(top = Spacing.sm),
                over = figures.over,
                emphasised = true,
            )
            TextButton(onClick = onAddIncome) { Text(stringResource(R.string.expenses_income_add)) }
        }
    }
}

/** A label left, its figure right; a changed figure cross-fades, its colour with it, and the outgoing one is not read. */
@Composable
private fun FigureLine(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    over: Boolean = false,
    emphasised: Boolean = false,
) {
    val style = if (emphasised) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = style)
        Crossfade(value to over, animationSpec = Motion.fast(), label = "figure") { (shown, shownOver) ->
            Text(
                shown,
                Modifier.semanticsOnlyWhen(shown == value),
                style = style,
                color = if (shownOver) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        }
    }
}

@Preview(name = "Month card, light", showBackground = true, widthDp = 360)
@Composable
private fun MonthCardPreviewLight() = MonthCardPreview(darkTheme = false)

@Preview(name = "Month card, dark", showBackground = true, widthDp = 360)
@Composable
private fun MonthCardPreviewDark() = MonthCardPreview(darkTheme = true)

@Composable
private fun MonthCardPreview(darkTheme: Boolean) {
    val figures = MonthCardState.Figures("20000000", "3000000", "1500000", "2000000", "15000000", over = false)
    SuperinTheme(darkTheme = darkTheme) {
        Column(Modifier.padding(Spacing.base)) {
            MonthCard(figures, "VND", Locale.US, onAddIncome = {})
            MonthCard(figures.copy(fundSpent = null, left = "250000", over = true), "VND", Locale.US, onAddIncome = {})
            MonthCard(MonthCardState.Prompt, "VND", Locale.US, onAddIncome = {})
        }
    }
}
```

- [ ] **Step 7: The Spending view and the income sheet's state in `ExpensesScreen.kt`**

Imports: `com.superin.apps.expenses.generated.IncomeIn`, `com.superin.apps.expenses.generated.IncomeOut`, `androidx.compose.ui.semantics.clearAndSetSemantics` (if absent).

Beside `NEW_GOAL`:

```kotlin
/** The income sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_INCOME = ""
```

`ExpensesRoute`: add the last parameter `editIncomeId: String? = null` (KDoc: "an income to open in its sheet once it is in the loaded month, from an income card; [editMonth] carries its month"), then beside `pendingEdit`:

```kotlin
    var pendingIncome by rememberSaveable(editIncomeId) { mutableStateOf(editIncomeId) }
```

and pass, after `onFundsErrorShown = fundsVm::errorShown,`:

```kotlin
        editIncomeId = pendingIncome,
        onEditIncomeConsumed = { pendingIncome = null },
        onCreateIncome = vm::createIncome,
        onSaveIncome = vm::saveIncome,
        onDeleteIncome = vm::deleteIncome,
        onRestoreIncome = vm::restoreIncome,
```

`ExpensesScreen`: add after `onFundsErrorShown: () -> Unit,` (defaulted, so the previews need nothing new), with KDoc lines "@param editIncomeId an income to open in its sheet once it is in the loaded month; the Screen calls [onEditIncomeConsumed] when it has, as with [editExpenseId]." and "@param onDeleteIncome hands back what DELETE returned, which is what Undo sends to [onRestoreIncome].":

```kotlin
    editIncomeId: String? = null,
    onEditIncomeConsumed: () -> Unit = {},
    onCreateIncome: (IncomeIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveIncome: (String, IncomeIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteIncome: (String, (IncomeOut) -> Unit) -> Unit = { _, _ -> },
    onRestoreIncome: (IncomeOut) -> Unit = {},
```

After the goal sheet's state (`pendingGoal`), add:

```kotlin
    // The income sheet (spec §4.4), as the expense editor's: which income (NEW_INCOME while adding), what it opened with,
    // what has been typed, and whether it tried a save or a delete.
    var incomeFor by rememberSaveable { mutableStateOf<String?>(null) }
    var incomeSeed by rememberSaveable { mutableStateOf<IncomeDraft?>(null) }
    var incomeDraft by rememberSaveable { mutableStateOf<IncomeDraft?>(null) }
    var incomeAttempted by rememberSaveable(incomeFor) { mutableStateOf(false) }
```

Extend `inlineError` with `|| (incomeFor != null && incomeAttempted)`.

Before `fun openEditor`, add:

```kotlin
    // Closing forgets an attempt's failure, as closeEditor does.
    fun closeIncome() {
        incomeFor = null
        incomeSeed = null
        incomeDraft = null
        if (incomeAttempted) onErrorShown()
    }
```

Sheets never stack: add `if (incomeFor != null) closeIncome()` as the first line of `openEditor`, `openBudgetEditor`, `openAccountSheet`, `openLoanSheet` and `openGoalSheet`. After `openGoalSheet`, add:

```kotlin
    fun openIncomeSheet(income: IncomeOut?) {
        val month = loaded ?: return
        // Sheets never stack: the income sheet replaces whichever one is open.
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        if (goalFor != null) closeGoal()
        // A new one in the ring's currency, dated into the month on screen (spec §4.4).
        val start = income?.let(IncomeDraft::of)
            ?: newIncome(month.selectedCurrency, month.items.map { it.currency }, month.month, today, locale)
        incomeFor = income?.id ?: NEW_INCOME
        incomeSeed = start
        incomeDraft = start
    }
```

After the `LaunchedEffect(editExpenseId, items)` block, add:

```kotlin
    // An income card's Open: that income's sheet, over its month, once it is loaded; then never again.
    LaunchedEffect(editIncomeId, loaded?.incomes) {
        val income = loaded?.incomes?.find { it.id == editIncomeId } ?: return@LaunchedEffect
        view = ExpensesView.Spending
        openIncomeSheet(income)
        onEditIncomeConsumed()
    }
```

Replace `val days = remember(loaded) { loaded?.let(::daysOf).orEmpty() }` with `val days = remember(loaded) { loaded?.let(::dayRowsOf).orEmpty() }`, and delete `daysOf` (now `dayRowsOf`, IncomeLogic.kt).

After `fun delete(expense: ExpenseOut)`, add:

```kotlin
    // As an expense: gone at once, then Undo restores exactly what DELETE returned; only on success.
    val incomeDeletedText = stringResource(R.string.expenses_income_deleted)
    fun deleteIncome(id: String) {
        incomeAttempted = true
        onDeleteIncome(id) { removed ->
            closeIncome()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(incomeDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreIncome(removed)
            }
        }
    }

    // The whole income; closed only once the write landed, so a failed save keeps the draft in the fields.
    fun saveIncome(id: String, open: IncomeDraft) {
        incomeAttempted = true
        if (!open.isValid) return
        if (id == NEW_INCOME) {
            onCreateIncome(open.toInput()) { closeIncome() }
        } else {
            onSaveIncome(id, open.toInput()) { closeIncome() }
        }
    }
```

In the `spendingItems(…)` call, add `onAddIncome = { openIncomeSheet(null) }` and `onOpenIncome = ::openIncomeSheet`.

After the expense editor's `if (id != null && open != null) { … }` block, add:

```kotlin
    val incomeId = incomeFor
    val incomeOpen = incomeDraft
    if (incomeId != null && incomeOpen != null) {
        val income = loaded?.incomes?.find { it.id == incomeId }
        // Keyed by income: another income never inherits this one's date picker.
        key(incomeId) {
            IncomeSheet(
                editing = incomeId != NEW_INCOME,
                draft = incomeOpen,
                onDraft = { incomeDraft = it },
                dirty = incomeOpen != incomeSeed,
                currencies = loaded?.currencies.orEmpty(),
                today = today,
                // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
                error = if (incomeAttempted) data?.error else null,
                onSave = { saveIncome(incomeId, incomeOpen) },
                // Only an income still in the loaded month can be deleted and put back.
                onDelete = income?.let { { deleteIncome(it.id) } },
                onDismiss = ::closeIncome,
            )
        }
    }
```

`spendingItems`: the parameter `days: Map<String, List<ExpenseOut>>` becomes `days: Map<String, List<DayRow>>`; add the parameters `onAddIncome: () -> Unit` and `onOpenIncome: (IncomeOut) -> Unit` after `onOpenBudget`. Replace everything from `item(key = "summary")` to the end of the `days.forEach` with:

```kotlin
    item(key = "summary") {
        MonthSummary(
            content,
            locale,
            onSelectCurrency,
            onOpenBudget,
            rowMotion().padding(horizontal = Spacing.screenMargin),
        )
    }
    // Ruling 1: between the hero and By category. Its own item, so it comes and goes with item motion (spec §4.1);
    // none from an older server or for a month with no currency (ruling 4).
    val card = monthCardOf(content)
    val cardCurrency = content.selectedCurrency
    if (card != null && cardCurrency != null) {
        item(key = "month-card") {
            MonthCard(
                card,
                cardCurrency,
                locale,
                onAddIncome,
                rowMotion().padding(horizontal = Spacing.screenMargin),
            )
        }
    }
    item(key = "by-category") {
        CategoryBreakdown(content, locale, rowMotion().padding(horizontal = Spacing.screenMargin))
    }
    days.forEach { (day, rows) ->
        // A day is never an ObjectId, an `income-` key or one of the keys above, so it cannot collide.
        item(key = day) { SectionHeader(dayLabel(LocalDate.parse(day), today, locale), rowMotion()) }
        itemsIndexed(rows, key = { _, row -> row.key }) { i, row ->
            val placed = rowMotion().insetGroupItem(i, rows.size)
            when (row) {
                is DayRow.Income -> IncomeRow(
                    income = row.income,
                    locale = locale,
                    onOpen = { onOpenIncome(row.income) },
                    modifier = placed,
                    separator = i > 0,
                )
                is DayRow.Spent -> ExpenseRow(
                    expense = row.expense,
                    categories = content.categories,
                    locale = locale,
                    onOpen = { onOpen(row.expense) },
                    modifier = placed,
                    separator = i > 0,
                )
            }
        }
    }
```

`MonthSummary`: delete the line `BudgetCategoryCard(shown, content.categories, locale)`, and update its KDoc ("the ring with an active budget, else the total, the comparison line and "Set a budget"; "By category" is its own item, ruling 1"). `TotalHero`: delete its last line, `AnimatedRow(total.takeIf { it.byCategory.isNotEmpty() }) { CategoryCard(it, content.categories, locale) }`, and drop "and the category card" from its KDoc. Add after `TotalHero`:

```kotlin
/**
 * "By category" for the ring's currency (ruling 1): the budget's bars with an active budget, else one bar per category
 * with spending. Its own item, under the month card; the two cross-fade as the hero's do.
 */
@Composable
private fun CategoryBreakdown(content: ExpensesContent, locale: Locale, modifier: Modifier = Modifier) {
    val active = content.selectedBudget?.takeIf { it.active }
    AnimatedContent(
        active,
        modifier,
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        contentKey = { it != null },
        label = "byCategory",
    ) { shown ->
        Column(Modifier.semanticsOnlyWhen((shown != null) == (active != null))) {
            if (shown != null) {
                BudgetCategoryCard(shown, content.categories, locale)
            } else {
                AnimatedRow(content.selectedTotal?.takeIf { it.byCategory.isNotEmpty() }) {
                    CategoryCard(it, content.categories, locale)
                }
            }
        }
    }
}
```

After `ExpenseRow`, add:

```kotlin
/**
 * One income (spec §4.3): a row of its day's inset group, the income glyph in the category tile's place, the title,
 * and "+₫X" in the tint (ruling 2). No category pill. The whole row opens the income sheet.
 */
@Composable
private fun IncomeRow(
    income: IncomeOut,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = RowTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(CategoryTileSize)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the "+" amount says it is money in.
                Text(INCOME_GLYPH, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                income.title,
                Modifier.weight(1f).padding(horizontal = Spacing.md),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                incomeAmountText(income.amount, income.currency, locale),
                style = MaterialTheme.typography.titleSmall,
                color = SuperinTheme.colors.tint,
            )
        }
    }
}
```

(add `import com.superin.platform.sdk.ui.theme.SuperinTheme` if the file lacks it.)

- [ ] **Step 8: The income chat card and the entry**

In `ExpensesChatCard.kt`, after `GoalChatCard`, add:

```kotlin
/**
 * An income after a chat write (spec §5.2, ruling 14): its title, "+₫X" in the tint, and what is left this month, or
 * "Over by" in the error colour. Open lands on Spending with the income's sheet. Nothing on it writes: no ViewModel.
 */
@Composable
internal fun IncomeChatCard(card: IncomeCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(R.string.expenses_card_income_logged),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_income), open) } },
    ) {
        Text(card.title, style = MaterialTheme.typography.titleMedium)
        Text(
            incomeAmountText(card.amount, card.currency, locale),
            style = MaterialTheme.typography.bodyLarge,
            color = SuperinTheme.colors.tint,
        )
        val left = BigDecimal(card.left)
        val over = left.signum() < 0
        Text(
            stringResource(
                if (over) R.string.expenses_card_income_over else R.string.expenses_card_income_left,
                formatMoney(left.abs().toPlainString(), card.currency, locale),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(name = "Income card, light", showBackground = true)
@Composable
private fun IncomeChatCardLight() = IncomeChatCardPreview()

@Preview(name = "Income card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun IncomeChatCardDark() = IncomeChatCardPreview()

@Composable
private fun IncomeChatCardPreview() {
    val logged = IncomeCard("i1", "Lương", "20000000", "VND", LocalDate.of(2026, 10, 5), "17000000", null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            IncomeChatCard(logged, onOpen = {})
            IncomeChatCard(logged.copy(title = "Hoàn tiền", amount = "200000", left = "-250000"), onOpen = {})
        }
    }
}
```

In `ExpensesAppEntry.kt`'s `ChatCard`, after the `goal` line, add
`val income = if (listOf(expense, budget, netWorth, loan, goal).all { it == null }) incomeCardOf(card) else null`
and the branch `income != null -> IncomeChatCard(income, onOpen)` before `else`. In `Content`, read the income card's target once and pass it on (extend the comment: "`incomeId` and `day` by its income card"):

```kotlin
        val income = incomeTargetOf(params)
        ExpensesRoute(
            viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
            viewModel { AssetsViewModel(ExpensesApi(platform.http)) },
            viewModel { FundsViewModel(ExpensesApi(platform.http)) },
            editExpenseId = params["expenseId"],
            editMonth = income?.month
                ?: params["spentOn"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            openBudget = params["openBudget"],
            openAssets = assetsTargetOf(params),
            openFunds = fundsTargetOf(params),
            editIncomeId = income?.income,
        )
```

- [ ] **Step 9: Run the tests and the lints**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest :apps-expenses-ui:ktlintCheck :app:testDebugUnitTest --console=plain -q`
Expected: PASS, every existing `ExpensesScreenTest` included (their months have `figures = null`, so no card moves their rows).
Run: `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py` and `~/.local/bin/uv.exe run python tools/lint/check_parity.py`
Expected: clean.
Then a `kta-code-review` pass over the Kotlin diff; fix what it finds, with a test where it is behaviour.

- [ ] **Step 10: Commit**

```bash
git add apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/main/kotlin/IncomeSheet.kt apps/expenses/ui/src/main/kotlin/IncomeViews.kt apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt tools/lint/parity_exceptions.txt web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): Android month card, income rows, income sheet and card

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Web UI — the same month card, rows, sheet and card

**Files:**
- Create: `web/src/apps/expenses/IncomeSheet.tsx`, `web/src/apps/expenses/IncomeViews.tsx`, `web/src/apps/expenses/IncomeChatCard.tsx`
- Modify: `web/src/apps/expenses/ExpensesScreen.tsx`, `web/src/apps/expenses/ExpensesChatCard.tsx`

**Interfaces:**
- Consumes (Task 3): `IncomeOut`, `IncomeDraft`, `incomeDraftValid`, `incomeDraftToInput`, `incomeDraftOf`, `incomeDraftNew`, `incomeAmountText`, `INCOME_GLYPH`, `IncomeCard`, `incomeCardOf`, `incomeTargetOf`, `MonthCardState`, `monthCardOf`, `DayRow`, `dayRowsOf`, `ExpensesController.createIncome/saveIncome/deleteIncome/restoreIncome`, `ExpensesContent.incomes`; existing `CurrencySelect` (ExpenseEditorSheet.tsx), `currencyOptions`, `groupAmount`, `formatMoney`, `ringFigureOf`, `EXPENSES_ACCENT`. Task 4's strings through `web/src/generated/strings`, and its list keys `month-card`, `by-category`, `income-<id>`.
- Produces: `IncomeSheet`, `MonthCard`, `IncomeChatCard` and the route's income sheet. Nothing later consumes them but Task 7's walkthrough.
- The web has no component tests (every earlier card and sheet is in `parity_exceptions.txt` for that reason); the logic this task draws is Task 3's, tested there. This task's checks are the typecheck, the lint, the whole suite, the build and Task 7's 390×844 walkthrough.

- [ ] **Step 1: The income sheet**

Create `web/src/apps/expenses/IncomeSheet.tsx`:

```tsx
"use client";
import { useRef } from "react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { CurrencySelect } from "./ExpenseEditorSheet";
import { currencyOptions, groupAmount, incomeDraftValid, type IncomeDraft } from "./expensesLogic";

/** The server's title bound (apps/expenses/service/models.py IncomeTitle): 1..120 characters. */
const TITLE_MAX = 120;

/**
 * The income sheet (IncomeSheet.kt, spec §4.4), one sheet for adding and editing: amount, currency and source, the date,
 * then Delete and Save. The draft lives in ExpensesRoute, which decides what Save and Delete call.
 *
 * @param currencies the month's currencies; the select adds the locale's and the draft's own.
 * @param today the latest date the picker offers: an income is money already received.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only once
 *   Save or Delete was tried.
 * @param onDelete null for a new income, and for one no longer in the month.
 */
export function IncomeSheet({ open, editing, draft, dirty, currencies, today, error, onDraft, onSave, onDelete, onDismiss }: {
  open: boolean;
  editing: boolean;
  draft: IncomeDraft;
  dirty: boolean;
  currencies: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: IncomeDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_income_edit" : "expenses_income_new");
  const title = useRef<HTMLInputElement>(null);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <InsetGroup>
          <InsetTextField
            label={t("expenses_field_amount")}
            value={draft.amount}
            onChange={(amount) => onDraft({ ...draft, amount })}
            shown={(amount) => groupAmount(amount, locale)}
            inputMode="decimal"
            enterKeyHint="next"
            onEnter={() => title.current?.focus()}
          />
          <CurrencySelect
            label={t("expenses_field_currency")}
            value={draft.currency}
            options={currencyOptions(currencies, draft.currency, locale)}
            onChange={(currency) => onDraft({ ...draft, currency })}
          />
          <InsetTextField
            label={t("expenses_income_field_title")}
            value={draft.title}
            onChange={(text) => onDraft({ ...draft, title: text })}
            maxLength={TITLE_MAX}
            autoCapitalize="sentences"
            enterKeyHint="done"
            onEnter={() => title.current?.blur()}
            inputRef={title}
            separator
          />
        </InsetGroup>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            {/* No future dates: an income is money already received. */}
            <DateRow label={t("expenses_field_date")} value={draft.day} max={today} onChange={(day) => onDraft({ ...draft, day })} />
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={onDelete} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!incomeDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
    </EditorSheet>
  );
}
```

- [ ] **Step 2: The month card**

Create `web/src/apps/expenses/IncomeViews.tsx`:

```tsx
"use client";
import { AnimatePresence } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { RaisedCard } from "@/platform/ui/InsetGroup";
import type { MonthCardState } from "./ExpensesController";
import { formatMoney } from "./expensesLogic";

/**
 * The month card for the ring's currency (IncomeViews.kt MonthCard, spec §4.2): the four figures with an income this
 * month, else the one quiet "＋ Add income" line. The two states cross-fade with the height gliding; within the
 * figures, each changed number cross-fades (ruling 3).
 */
export function MonthCard({ state, currency, onAddIncome }: { state: MonthCardState; currency: string; onAddIncome(): void }) {
  const { t, locale } = useT();
  const money = (amount: string) => formatMoney(amount, currency, locale);
  return (
    <GlideHeight>
      <AnimatePresence mode="popLayout" initial={false}>
        {state.kind === "figures" ? (
          <FadeSwap key="figures" className="pt-4">
            {/* No gap: the fund line must leave none when it is closed, so each line carries its own. */}
            <RaisedCard className="flex flex-col px-4 pt-4">
              <FigureLine label={t("expenses_figure_income")} value={money(state.income)} />
              <FigureLine label={t("expenses_figure_spent")} value={money(state.spent)} className="pt-2" />
              {/* Only when funds paid for something this month, so two "spent" figures never go unexplained. */}
              <AnimatedRow shown={state.fundSpent !== null}>
                {state.fundSpent !== null && (
                  <span className="block text-body-small text-label2">{t("expenses_figure_fund_spent", money(state.fundSpent))}</span>
                )}
              </AnimatedRow>
              <FigureLine label={t("expenses_figure_into_funds")} value={money(state.intoFunds)} className="pt-2" />
              <FigureLine
                label={t("expenses_figure_left")}
                value={state.over ? t("expenses_figure_over", money(state.left)) : money(state.left)}
                over={state.over}
                emphasised
                className="pt-2"
              />
              <button type="button" onClick={onAddIncome} className="-ms-3 min-h-12 w-fit rounded-full px-3 text-label-large text-tint">
                {t("expenses_income_add")}
              </button>
            </RaisedCard>
          </FadeSwap>
        ) : (
          <FadeSwap key="prompt" className="pt-4">
            <RaisedCard>
              <button type="button" onClick={onAddIncome} className="flex min-h-12 w-full items-center px-4 py-2 text-start text-body-medium text-tint">
                {t("expenses_income_prompt")}
              </button>
            </RaisedCard>
          </FadeSwap>
        )}
      </AnimatePresence>
    </GlideHeight>
  );
}

/** A label left, its figure right; a changed figure cross-fades, its colour with it, and only the new one is read. */
function FigureLine({ label, value, over = false, emphasised = false, className = "" }: {
  label: string;
  value: string;
  over?: boolean;
  emphasised?: boolean;
  className?: string;
}) {
  const type = emphasised ? "text-title-medium" : "text-body-large";
  return (
    <div className={`flex items-center gap-3 ${className}`}>
      <span className={`flex-1 ${type} text-label`}>{label}</span>
      <span className="relative grid">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={value} className={`${type} ${over ? "text-red" : "text-label"}`}>
            {value}
          </FadeSwap>
        </AnimatePresence>
      </span>
    </div>
  );
}
```

- [ ] **Step 3: The income chat card**

Create `web/src/apps/expenses/IncomeChatCard.tsx`:

```tsx
"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { EXPENSES_ACCENT, formatMoney, incomeAmountText, ringFigureOf, type IncomeCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * An income after a chat write (ExpensesChatCard.kt IncomeChatCard, spec §5.2, ruling 14): its title, "+₫X" in the
 * tint, and what is left this month, or "Over by" in the error colour. Open lands on Spending with the income's sheet.
 * Nothing on it writes, so it has no controller.
 */
export function IncomeChatCard({ card, onOpen }: { card: IncomeCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  const left = ringFigureOf(card.left);
  const leftText = formatMoney(left.amount, card.currency, locale);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t("expenses_card_income_logged")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_income")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-title-medium text-label">{card.title}</span>
      <span className="text-body-large text-tint">{incomeAmountText(card.amount, card.currency, locale)}</span>
      <span className={`text-body-medium ${left.over ? "text-red" : "text-label2"}`}>
        {t(left.over ? "expenses_card_income_over" : "expenses_card_income_left", leftText)}
      </span>
    </ActionCard>
  );
}
```

In `ExpensesChatCard.tsx`, add `incomeCardOf` to the `./expensesLogic` import and `import { IncomeChatCard } from "./IncomeChatCard";`; after the goal line add:

```tsx
  const income = incomeCardOf(card);
  if (income !== null) return <IncomeChatCard card={income} onOpen={onOpen} />;
```

and add "the income card for a well-formed income" to the function's KDoc list.

- [ ] **Step 4: The route**

In `web/src/apps/expenses/ExpensesScreen.tsx`:
- Imports: from `./expensesApi` add `type IncomeOut`; from `./expensesLogic` add `incomeAmountText`, `incomeDraftNew`, `incomeDraftOf`, `incomeDraftToInput`, `incomeDraftValid`, `incomeTargetOf`, `INCOME_GLYPH`, `type IncomeDraft`; from `./ExpensesController` add `dayRowsOf`, `monthCardOf`; add `import { IncomeSheet } from "./IncomeSheet";` and `import { MonthCard } from "./IncomeViews";`.
- Beside `NEW_GOAL`/`GoalEditor`:

```tsx
/** The income sheet's target while adding, as NEW_EXPENSE. */
const NEW_INCOME = "";

/** The income sheet (ExpensesScreen.kt incomeFor/incomeSeed/incomeDraft/incomeAttempted); `open` false while it slides out. */
export type IncomeEditor = { target: string; seed: IncomeDraft; draft: IncomeDraft; attempted: boolean; open: boolean };

const sameIncomeDraft = (a: IncomeDraft, b: IncomeDraft) =>
  a.amount === b.amount && a.currency === b.currency && a.title === b.title && a.day === b.day;
```

- In `ExpensesRoute`, the controller opens on an income card's month as on an expense card's:

```tsx
  // A card lands here with its day: an expense card's `spentOn`, an income card's `day` (incomeTargetOf).
  const c = usePluginController(() => {
    const income = incomeTargetOf(params);
    const day = dayOrNull(params.spentOn);
    const month = income?.month ?? (day === null ? undefined : monthOf(day));
    return new ExpensesController(createExpensesApi(platform.http), undefined, month);
  });
```

- Right after the `editor` state (so it exists before any render-time opener runs):

```tsx
  // The income sheet, as the expense editor's. A card's Open or another sheet's arrival closes it while rendering, where
  // the controller cannot be told; the effect forgets its attempt's failure then, as the editor's does.
  const [incomeEditor, setIncomeEditor] = useState<IncomeEditor | null>(null);
  const incomeOpen = incomeEditor?.open === true;
  const incomeAttempted = incomeOpen && incomeEditor.attempted;
  const incomeAttemptedNow = useRef(false);
  useEffect(() => {
    if (!incomeOpen && incomeAttemptedNow.current) c.errorShown();
  }, [incomeOpen, c]);
  useEffect(() => {
    incomeAttemptedNow.current = incomeAttempted;
  }, [incomeAttempted]);
  // Safe while rendering: the effect above forgets the attempt's failure, and an already closed sheet stays the same
  // object, so a render-time call never loops.
  const closeIncome = () => setIncomeEditor((x) => (x?.open ? { ...x, open: false } : x));
```

- Sheets never stack: add `closeIncome();` as the first line of `openEditor`, `openBudgetEditor`, `openAccountSheet`, `openLoanSheet` and `openGoalSheet`.
- After the `pendingBudget` block (where every sheet's state exists), add:

```tsx
  function openIncomeSheet(income: IncomeOut | null) {
    const month = data?.value;
    if (!month) return;
    // Sheets never stack: the income sheet replaces whichever one is open (their attempts are forgotten above).
    if (editor?.open) setEditor({ ...editor, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    if (budgetOpen) setBudgetEditor({ ...budgetEditor, open: false });
    if (accountOpen) setAccountEditor({ ...accountEditor, open: false });
    if (loanOpen) setLoanEditor({ ...loanEditor, open: false });
    if (goalOpen) setGoalEditor({ ...goalEditor, open: false });
    // A new one in the ring's currency, dated into the month on screen (spec §4.4).
    const seed = income
      ? incomeDraftOf(income)
      : incomeDraftNew(month.selectedCurrency, month.items.map((e) => e.currency), month.month, today, locale);
    setIncomeEditor({ target: income?.id ?? NEW_INCOME, seed, draft: seed, attempted: false, open: true });
  }

  // An income card's Open: that income's sheet once it is in the loaded month, then never again. Adjusted while
  // rendering, as the card's Edit is.
  const [pendingIncome, setPendingIncome] = useState<string | null>(() => incomeTargetOf(params)?.income ?? null);
  const incomeArrived = pendingIncome !== null ? data?.value.incomes.find((i) => i.id === pendingIncome) : undefined;
  if (incomeArrived) {
    setPendingIncome(null);
    setView("spending");
    openIncomeSheet(incomeArrived);
  }
```

- `inlineError` gains `|| incomeAttempted`.
- After `removeGoal`, add:

```tsx
  // The whole income; closed only once the write landed, so a failed save keeps the draft in the fields.
  const saveIncome = () => {
    if (!incomeEditor) return;
    setIncomeEditor({ ...incomeEditor, attempted: true });
    if (!incomeDraftValid(incomeEditor.draft)) return;
    const input = incomeDraftToInput(incomeEditor.draft);
    if (incomeEditor.target === NEW_INCOME) c.createIncome(input, closeIncome);
    else c.saveIncome(incomeEditor.target, input, closeIncome);
  };
  // As an expense: gone at once, then Undo restores exactly what DELETE returned; only on success.
  const removeIncome = (id: string) => {
    setIncomeEditor((x) => x && { ...x, attempted: true });
    c.deleteIncome(id, (row) => {
      closeIncome();
      snackbar.show({ text: t("expenses_income_deleted"), action: { label: t("expenses_undo"), onClick: () => c.restoreIncome(row) }, long: true });
    });
  };
```

- Pass to `<ExpensesScreen …>`:

```tsx
      incomeEditor={incomeEditor}
      onOpenIncome={openIncomeSheet}
      onIncomeDraft={(draft) => setIncomeEditor((x) => x && { ...x, draft })}
      onSaveIncome={saveIncome}
      onDeleteIncome={removeIncome}
      onDismissIncome={closeIncome}
```

- [ ] **Step 5: The screen and the Spending view**

`ExpensesScreen`: add the six props to the destructuring and the type (`incomeEditor: IncomeEditor | null; onOpenIncome(income: IncomeOut | null): void; onIncomeDraft(draft: IncomeDraft): void; onSaveIncome(): void; onDeleteIncome(id: string): void; onDismissIncome(): void;`) and the KDoc line "@param incomeEditor the income sheet's state; null until the first open." Beside `editing`:

```tsx
  // Only an income still in the loaded month can be deleted and put back.
  const incomeEditing = incomeEditor && incomeEditor.target !== NEW_INCOME
    ? data?.value.incomes.find((i) => i.id === incomeEditor.target)
    : undefined;
```

Pass `onOpenIncome` into `spendingItems({ … })`. After the expense editor's `{editor && (…)}`, add:

```tsx
      {incomeEditor && (
        // Keyed by income: another income never inherits this one's state.
        <IncomeSheet
          key={incomeEditor.target}
          open={incomeEditor.open}
          editing={incomeEditor.target !== NEW_INCOME}
          draft={incomeEditor.draft}
          dirty={!sameIncomeDraft(incomeEditor.draft, incomeEditor.seed)}
          currencies={data ? currencies(data.value) : []}
          today={today}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={incomeEditor.attempted ? error : null}
          onDraft={onIncomeDraft}
          onSave={onSaveIncome}
          onDelete={incomeEditing ? () => onDeleteIncome(incomeEditing.id) : null}
          onDismiss={onDismissIncome}
        />
      )}
```

`spendingItems`: add the parameter `onOpenIncome(income: IncomeOut | null): void` (in both the destructuring and the type). Replace the `empty ? (…) : (<ViewItem key="summary">…</ViewItem>)` element and the `...(empty ? [] : daysOf(content)).map(…)` spread with:

```tsx
    ...(empty
      ? [
        // Centred in the spare height, and inside the pull, as the shell's empty states are.
        <ViewItem key="empty" className="flex flex-1 flex-col justify-center">
          <IllustratedState pose="rest" title={t("expenses_empty_title")} body={t("expenses_empty_body")} />
        </ViewItem>,
      ]
      : [
        <ViewItem key="summary" className="px-4">
          <MonthSummary content={content} onSelectCurrency={onSelectCurrency} onOpenBudget={onOpenBudget} />
        </ViewItem>,
        // Ruling 1: between the hero and By category, its own item so it comes and goes with item motion (spec §4.1);
        // none from an older server or for a month with no currency (ruling 4).
        ...(card !== null && content.selectedCurrency !== null
          ? [
            <ViewItem key="month-card" className="px-4">
              <MonthCard state={card} currency={content.selectedCurrency} onAddIncome={() => onOpenIncome(null)} />
            </ViewItem>,
          ]
          : []),
        <ViewItem key="by-category" className="px-4">
          <CategoryBreakdown content={content} />
        </ViewItem>,
      ]),
    // A day is never an ObjectId, an `income-` key or one of the keys above, so the keys cannot collide.
    ...(empty ? [] : dayRowsOf(content)).map(([day, rows]) => (
      <ViewItem key={day}>
        <SectionHeader>{dayLabel(day, today, translator)}</SectionHeader>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {rows.map((row, i) => (
              <motion.div key={row.key} {...itemMotion}>
                {row.kind === "income" ? (
                  <IncomeRow income={row.income} separator={i > 0} onOpen={() => onOpenIncome(row.income)} />
                ) : (
                  <ExpenseRow expense={row.expense} categories={content.categories} separator={i > 0} onOpen={() => onOpen(row.expense)} />
                )}
              </motion.div>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </ViewItem>
    )),
```

with `const card = monthCardOf(content);` beside `const empty = …`. Delete `daysOf` (now `dayRowsOf`).

`MonthSummary`: delete `<BudgetCategoryCard budget={active} categories={content.categories} />` from the budget `FadeSwap`, and update its comment ("By category" is its own item, ruling 1). `TotalHero`: delete its last `AnimatedRow` (the `CategoryCard` one) and "and the category card" from its comment. Add after `TotalHero`:

```tsx
/**
 * "By category" for the ring's currency (ExpensesScreen.kt CategoryBreakdown, ruling 1): the budget's bars with an
 * active budget, else one bar per category with spending. Its own item, under the month card; the two cross-fade as
 * the heroes do, the height gliding.
 */
function CategoryBreakdown({ content }: { content: ExpensesContent }) {
  const budget = selectedBudget(content);
  const active = budget?.active ? budget : null;
  const total = selectedTotal(content);
  return (
    <GlideHeight>
      <AnimatePresence mode="popLayout" initial={false}>
        {active ? (
          <FadeSwap key="budget">
            <BudgetCategoryCard budget={active} categories={content.categories} />
          </FadeSwap>
        ) : (
          <FadeSwap key="total">
            <AnimatedRow shown={total !== null && total.by_category.length > 0} className="pt-4 pb-2">
              {total && <CategoryCard total={total} categories={content.categories} />}
            </AnimatedRow>
          </FadeSwap>
        )}
      </AnimatePresence>
    </GlideHeight>
  );
}
```

After `ExpenseRow`, add:

```tsx
/**
 * One income (ExpensesScreen.kt IncomeRow, spec §4.3): the income glyph in the category tile's place, the title, and
 * "+₫X" in the tint (ruling 2). No category pill. The whole row opens the income sheet.
 */
function IncomeRow({ income, separator, onOpen }: { income: IncomeOut; separator: boolean; onOpen(): void }) {
  const { locale } = useT();
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the "+" amount says it is money in. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-title-medium">
          {INCOME_GLYPH}
        </span>
        <span className="min-w-0 flex-1 truncate text-title-small text-label">{income.title}</span>
        <span className="shrink-0 text-title-small text-tint">{incomeAmountText(income.amount, income.currency, locale)}</span>
      </button>
    </div>
  );
}
```

- [ ] **Step 6: Run the checks**

Run: `cd web && npm run typecheck && npm run lint && npm test && npm run build`
Expected: PASS. `npm test` includes Task 3's logic tests and `registry.test.ts`.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`
Expected: clean.

- [ ] **Step 7: Commit**

```bash
git add web/src/apps/expenses/IncomeSheet.tsx web/src/apps/expenses/IncomeViews.tsx web/src/apps/expenses/IncomeChatCard.tsx web/src/apps/expenses/ExpensesChatCard.tsx web/src/apps/expenses/ExpensesScreen.tsx
git diff --cached --stat
git commit -m "feat(expenses): web month card, income rows, income sheet and card

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Privacy page, the data-use line, and the spec's plan marks

**Files:**
- Modify: `server/legal/privacy.html` (VI line 43 and EN line 157; the dates on lines 27 and 141)
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (`expenses_data_expenses`)
- Regenerate: `web/src/generated/strings`
- Modify: `docs/superpowers/specs/2026-10-23-expenses-income-design.md` (the "(plan)" marks)

**Interfaces:**
- Consumes: nothing new. Produces: no code. The `dataUse` list of both entries already names `expenses_data_expenses`, so its new text reaches the Store's data section with no code change.

- [ ] **Step 1: The privacy page (spec §6)**

In `server/legal/privacy.html`:
- VI, line 43: after `các khoản chi bạn ghi lại (số tiền, loại tiền, mô tả, danh mục, ngày và quỹ đã chi từ, nếu có), ` insert `các khoản thu bạn ghi lại (số tiền, loại tiền, mô tả và ngày), `.
- EN, line 157: after `the expenses you log (amount, currency, description, category, date and the fund it was paid from, if any), ` insert `the income you record (amount, currency, description and date), `.
- The dates move to the release day, the day Task 7 merges: line 27 `Hiệu lực từ ngày DD/MM/YYYY` and line 141 `Effective <Month> <D>, YYYY`. If that is still 23 October 2026, both lines already read it and stay as they are.

Check: `grep -c "các khoản thu bạn ghi lại (số tiền, loại tiền, mô tả và ngày)" server/legal/privacy.html` and `grep -c "the income you record (amount, currency, description and date)" server/legal/privacy.html` each print `1`.

- [ ] **Step 2: The data-use line**

In `values/strings.xml`, `expenses_data_expenses` becomes:

```xml
    <string name="expenses_data_expenses">The amount, currency, description, category and date of each expense you log, the categories you name, and the amount, currency, description and date of each income you record</string>
```

In `values-vi/strings.xml`:

```xml
    <string name="expenses_data_expenses">Số tiền, loại tiền, mô tả, danh mục và ngày của mỗi khoản chi bạn ghi, các danh mục bạn đặt tên, cùng số tiền, loại tiền, mô tả và ngày của mỗi khoản thu bạn ghi lại</string>
```

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `git checkout -- web/src/generated/tokens.css` if it shows.
Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests com.superin.app.AppEntryConformanceTest --console=plain -q` and `cd web && npm test -- src/apps/registry.test.ts`
Expected: PASS (the key is unchanged; only its text grew).

- [ ] **Step 3: Mark the spec's plan rulings**

In `docs/superpowers/specs/2026-10-23-expenses-income-design.md`, add each ruling of Global Constraints in the spec's own voice, followed by "(plan)", at the place it touches:
- §2: `currency_budgets` and `month_budgets` take `also`, which the month read fills with every figure's currency (ruling 5); `fund_spent` is the whole total less the budgeted total (ruling 6).
- §3: ids in paths match `^[0-9a-f]{24}$`, a malformed one is 422 (ruling 10); restore runs `check_day` before it claims the marker (ruling 11).
- §4.1: the `summary` item splits into `summary`, `month-card` and `by-category` (ruling 1).
- §4.2: the positive colour is the tint and the error colour is the theme's (ruling 2); each figure cross-fades (ruling 3); an empty month has no card (ruling 4); a currency with no figures row shows the prompt (ruling 7).
- §4.3: the glyph `💵` (ruling 13); with two currencies only the selected one's rows show (ruling 12).
- §4.5: the web's offline snapshot version goes to 4 (ruling 15).
- §5.1: the tool's answer is `IncomeOut` plus `left` and `display` (ruling 9); its label ships with the tool (ruling 8).
- §5.2: the card's look, no ViewModel, no Delete (ruling 14).

- [ ] **Step 4: Commit**

```bash
git add server/legal/privacy.html apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/generated/strings docs/superpowers/specs/2026-10-23-expenses-income-design.md
git diff --cached --stat
git commit -m "docs(expenses): incomes in the privacy page and data-use line; mark the spec's plan rulings

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7 (controller): Gate, on device and on the web, the evals, then merge — server deployed before master is pushed

This task is the controller's, not an implementer's. Each fix it forces goes in the owning task's file, with its own test, as its own commit on the branch.

**Files:**
- Screenshots: `.superpowers/screens/income/` (`en-*`, `vi-*`, `web-*`); not committed.

- [ ] **Step 1: The full local gate.** Close the emulator first (a full run with it open runs out of RAM). Run `bash tools/local/gate.sh all`.
  - The gate's Mongo is :27019; if a peer session holds it, wait.
  - Expected: backend, android and web green, with `check_isolation`, `check_parity`, `check_composable_strings`, ktlint and `npm run build`. No golden changes: this plan touches no `:platform-sdk` component.

- [ ] **Step 2: On device (EN, then VI).**
  - **Setup** (memories `superin-local-gate-env.md`, `superin-on-device-app-testing.md`):
    - start the headless swiftshader emulator;
    - run the backend on :8000 against the private Mongo :27024 (`SUPERIN_MONGO_DB=superin_device`);
    - `adb reverse tcp:8000 tcp:8000`;
    - build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` and `adb install -r` it;
    - give the user premium in `entitlements`;
    - check the host clock's skew (`host-clock-skew-emulator.md`);
    - type Vietnamese through the clipboard and paste.
  - **Walkthrough (EN):**
    1. Log one VND expense, "Phở" ₫50,000. Spending shows, under the hero, the one quiet line "＋ Add income to see what's left this month".
    2. Tap it. "New income" opens with VND and today. Type 20000000, "Salary", Save. The line cross-fades into the four figures: Income ₫20,000,000, Spent ₫50,000, Into funds ₫0, Left ₫19,950,000. Today's group shows "💵 Salary +₫20,000,000" above "Phở".
    3. On Funds, create "Tết" and ＋ Add ₫2,000,000. Back on Spending: Into funds ₫2,000,000 and Left ₫17,950,000, each figure cross-fading.
    4. Log ₫1,500,000 "Đồ Tết" from the Tết fund. Spent stays ₫50,000; the muted line "not counting ₫1,500,000 from funds" opens under it; Left does not move.
    5. Open the income and change it to 1000000. Left reads "Over by ₫1,050,000" in red.
    6. Delete it. The sheet closes, "Income deleted" offers Undo; Undo brings the row and the figures back.
    7. Step back to September. The month card is the prompt line; tap it: the sheet's date is 30 September.
    8. In chat, paste `nhan luong 20 trieu`. The agent calls `expenses.income` with VND; the card reads "Income logged", "+₫20,000,000" and "Left this month: …". Open lands on October's Spending with that income's sheet.
    9. In chat, paste `thang nay con lai bao nhieu`. The answer quotes `figures.left`, not a total.
  - **Vietnamese pass.** Set the emulator to Tiếng Việt and repeat 2, 4, 5, 6 and 8. Screenshot: the card with "Thu nhập / Đã chi / Vào quỹ / Còn lại"; the line "không tính 1.500.000 ₫ từ quỹ"; "Vượt …" in red; the sheet "Khoản thu mới" with "Nguồn thu"; the snackbar "Đã xoá thu nhập"; the chat card "Đã ghi khoản thu".
  - Save every screenshot to `.superpowers/screens/income/` (`en-*.png`, `vi-*.png`) and list the paths for the owner.

- [ ] **Step 3: On the web, 390×844.** `cd web && npm run dev` against :8000, in a 390×844 viewport. Repeat EN steps 1–7. Check the motion: the prompt and the four figures cross-fade with the height gliding; the fund line opens and closes rather than jumping; a deleted income's row leaves with item motion and comes back with Undo; switching the currency chip cross-fades the figures. Once more with the browser language set to vi. Save `web-*.png` beside the others.

- [ ] **Step 4: The evals, frugally (owner rule, spec §5.3).** Exactly these, once each:
  - `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 1 --only vi-income/luong vi-income/con-lai vi-income/tra-no vi-expense/control vi-balance/con vi-fund/rut --mongo mongodb://localhost:27024`
  - `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 1 --only en-expense/no-facts vi-accented/en-facts --mongo mongodb://localhost:27024`
  - Expected: all pass.
  - If `vi-income/luong` logs an expense, or `vi-income/tra-no` logs an income, fix a description (`_INCOME`, `_NOT_AN_INCOME`), never the eval; rerun only the failing case with `--runs 1 --only <case>`. If `vi-income/con-lai` reads `totals` instead of `figures.left`, tighten the summary description's last sentence the same way.
  - Never `--runs 5`, and nothing outside these cases.

- [ ] **Step 5: What must not have changed.**
  - `git diff master -- apps/expenses/service/triggers.py | grep -n LIVE_PUSH_TYPES` prints nothing.
  - `git diff master -- apps/expenses/service | grep -n CUSTOM_CATEGORIES` prints nothing.
  - `git diff master --stat -- apps/expenses/ui/src/main/kotlin/generated web/src/generated` lists only codegen output (Tasks 2, 4 and 6); nothing under `generated/` was edited by hand.
  - `git diff master --stat | grep -n app-marketing-context` prints nothing.
  - `git log master..feat/expenses-income --format=%B | grep -c "Co-Authored-By: Claude "` equals the branch's commit count (the harness names the committing model; the blocks above show one).

- [ ] **Step 6: Merge, deploy the server, then push** (memory `finish-branch-default-merge-push.md`: a reviewed, gate-green branch is merged and pushed, announced rather than asked).
  1. In the main checkout `C:/dev/superin`: `git -C /c/dev/superin branch --show-current` prints `master`, and `git -C /c/dev/superin status --short` shows nothing staged.
  2. `git -C /c/dev/superin merge --no-ff feat/expenses-income -m "Merge feat/expenses-income: Expenses Phase 4, income-lite" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"`
  3. **Deploy the server before pushing** (spec §4.5 and §6: the new web must never meet the old server). From `C:/dev/superin`: `bash tools/local/deploy-server.sh` (it ships HEAD and runs `gate.sh backend` first). The relay drops SSH on route churn; the script retries. If the VPS has lost outbound network, run `changeip` on it and rerun (`superin-vps-changeip-network.md`).
  4. Check prod: `curl -s -o /dev/null -w "%{http_code}\n" -X POST https://superin-api.rinkuzu.app/v1/apps/expenses/incomes` prints `401` or `403`, not `404` (the route exists and wants auth).
  5. Only then: `git -C /c/dev/superin push origin master`. Vercel builds the web from master; once it is green, open https://superin-web.vercel.app and check that Spending loads with its month card.
  6. No tag, no Play upload, no push type turned on: those are the owner's calls. Report the merge SHA, the deployed tag and the screenshot paths.

---

## Self-review

**Spec coverage.**
- §1 data: `ExpenseIncome` on `expenses.incomes`, `Amount`/`Money`, the `(user_id 1, received_on -1, _id -1)` index → Task 1 Step 3; the schemas → `test_the_income_schemas_carry_money_as_strings_and_the_month_fields_are_response_only`.
- §2 maths:
  - income, spent (budgeted) and into_funds per currency → `test_the_four_figures_per_currency_leave_a_fund_expense_out_of_spent`;
  - a take-out → `test_a_take_out_makes_into_funds_negative_and_raises_left`;
  - a contribution dated into a past month → `test_a_contribution_dated_into_a_past_month_lands_there`;
  - a deleted goal's contributions and Undo → `test_a_deleted_goals_contributions_leave_the_figure_and_come_back_with_undo`;
  - a linked goal → `test_a_linked_goals_contributions_count`;
  - no income still has figures → `test_a_month_without_income_still_has_figures_and_an_empty_one_has_none`;
  - the income-only chip → `test_an_income_only_month_has_its_currency_chip_as_an_inactive_budget` (server) and "an income-only month selects its currency" (both clients);
  - plain, sorted figures → `test_month_figures_are_plain_and_sorted_and_into_funds_reads_each_contributions_date`.
- §3 REST:
  - create, PUT, DELETE, restore with the same id → `test_create_edit_delete_then_restore_keeps_the_id`; a live or unknown id is 404 → `test_restore_never_confirms_an_income_id`;
  - future or too-old date, and a refused restore keeping the Undo → `test_a_future_or_too_old_date_is_refused_and_a_refused_restore_leaves_the_undo_usable`;
  - foreign 404, malformed 422 → `test_another_users_income_is_404_and_a_malformed_id_is_422`;
  - the month read's `incomes` and `figures` → `test_the_month_lists_its_incomes_newest_first_and_never_totals_them`; bounds → `test_an_income_outside_an_amounts_bounds_is_refused`.
- §4 screens:
  - §4.1 order → ruling 1, Task 4 Step 7 and "the month card shows the four figures and the fund line, between the hero and By category"; Task 5 Step 5;
  - §4.2 the two states, the fund line, Over by, motion, the older server → Task 3's `monthCardOf` tests on both clients, Task 4's Compose tests, Task 5;
  - §4.3 rows, keys, order → `dayRowsOf` tests on both clients, "within a day the income row sits above the expenses", `IncomeRow` on both clients;
  - §4.4 the sheet (defaults, Save, Delete with Undo, never stacking) → `newIncome`/`incomeDraftNew` tests, the Compose sheet tests, Task 4 Step 7 and Task 5 Step 4;
  - §4.5 old builds → Global Constraints "Old builds and old servers", Task 3's "an older server's month shows no income card", Task 7 Step 6 (deploy first).
- §5 chat:
  - §5.1 `expenses.income` with and without a currency, its date errors as dicts, `summary.figures` with `totals` kept, the "nots" → Task 2's six tests (`test_income_logs_in_the_currency_the_model_passes_and_cards_what_is_left`, `test_income_without_a_currency_asks_and_writes_nothing`, `test_income_answers_its_date_errors_as_dicts`, `test_summary_carries_the_figures_and_its_totals_keep_fund_expenses`, `test_the_income_tool_owns_its_nots_and_log_and_summary_point_to_it`, `test_dispatch_refuses_a_bad_income`);
  - §5.2 the seven params and Open → Task 2's card, Task 3's "an income card parses its seven params, and another Expenses card is not one" and "an income card opens Spending on its month with its sheet", Task 4's and Task 5's card;
  - §5.3 evals → Task 2 (State, cases, code only) and Task 7 Step 4 (the exact runs).
- §6 privacy and release → Task 6 Steps 1–2 and Task 7 Step 6 (server first, no push type, no Store line).
- §7 tests that matter → the titles above; "identical test titles on both clients" → `check_parity` in Tasks 3–5.

**Placeholder scan.**
- No "TBD", no "similar to Task N". Every code step carries its code, every test step its test, its command and its expected failure.
- Steps that move existing code in prose name the exact old text and the exact new text: Task 4 Step 7 (`MonthSummary`, `TotalHero`, the opener guards) and Task 5 Steps 4–5 (the same on the web), Task 6 Steps 1 and 3.
- The privacy date in Task 6 Step 1 depends on the merge day, which is the only value the plan cannot know.

**Type consistency.**
- Server: `month_incomes(ctx, start, end, cap)`, `income_totals(ctx, start, end)`, `create_income`/`edit_income`/`delete_income`/`restore_income`, `figures_of(ctx, month)`, `month_figures`, `into_funds`, `currency_budgets(…, also=())` and `month_budgets(ctx, month, today, also=())` are used in Tasks 1 and 2 as Task 1 defines them; `MonthFigures` is the `figures` shape of both the month read and `expenses.summary`.
- Generated names: `IncomeIn(amount, currency, title, receivedOn)`, `IncomeOut(id, amount, currency, title, receivedOn)`, `MonthFigures(currency, income, spent, intoFunds, left, fundSpent)` in Kotlin, snake_case on the web; every Kotlin call site names its arguments.
- Clients: Kotlin `IncomeDraft`/`newIncome`/`MonthCardState.{Prompt, Figures}`/`monthCardOf`/`DayRow.{Income, Spent}`/`dayRowsOf`/`incomeKey`/`incomeAmountText`/`IncomeCard`/`incomeCardOf`/`IncomeTarget`/`incomeTargetOf` match the web's `IncomeDraft`/`incomeDraftNew`/`MonthCardState {kind: "prompt" | "figures"}`/`monthCardOf`/`DayRow {kind: "income" | "expense"}`/`dayRowsOf`/`incomeKey`/`incomeAmountText`/`IncomeCard`/`incomeCardOf`/`IncomeTarget`/`incomeTargetOf`; Task 4 consumes exactly the Kotlin names and Task 5 exactly the web ones.
- The card's params (`incomeId, title, amount, currency, day, left, event` with `event = "income_logged"`) are the same in Task 2's `_income_card`, both parsers and both targets.
- The string keys of Global Constraints' copy list are the ones Task 2 (`expenses_tool_income`), Task 4 Step 1 (the sixteen others) and Task 6 (`expenses_data_expenses`) write, and Tasks 4–5 read.
