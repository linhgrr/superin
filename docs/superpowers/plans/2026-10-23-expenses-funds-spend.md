# Expenses Phase 3 · Plan 2 — Spending from a fund — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An expense can be paid from a fund. "Mua đồ Tết 1tr5 từ quỹ Tết" logs ₫1,500,000 that the Tết fund paid for. That expense stays in the month's total and its category list, but it leaves the budget alone: the ring, the category bars, the pace, last month's suggestion and the budget pushes all leave it out. This is how the Tết month's budget survives Tết. The fund's progress drops by what it paid for, and its sheet says "Spent from this fund ₫1,500,000". The expense editor gets a "From a fund" chip row, and a fund's expense in the Spending list gets a small "from the Tết fund" line. Chat logs it with `expenses.log(fund=…)`. All of this ships on Android and web.

**Architecture:**
- **Server:**
  - `Expense` gains `fund: str | None`, a goal id. Spending is derived, never mirrored: no withdrawal row is written, so editing, deleting or undoing the expense needs no sync (Q16).
  - Writes: `POST /expenses` and `PATCH /expenses/{id}` check a fund when it changes (`goals.check_expense_fund`, 422 `expenses_bad_fund`). PATCH writes `fund` whenever the body names it, an explicit `null` included, and keeps it when the body omits it (spec §1.2). Restore brings back what DELETE answered.
  - Reads: `ExpenseOut` gains `fund` and `fund_name`. `ExpenseMonth` gains `funds` (every goal, for the editor's chips).
  - The budget: `ledger.totals(…, budgeted=True)` counts a fund expense as 0. `month_budgets` and the budget trigger read that, and `CurrencyBudget.previous_spent` carries last month's budgeted spending for the budget editor's hints. The month's `totals` and `previous_totals` keep every expense.
  - Goals: `goals.fund_sums` sums the fund expenses per (goal, currency) in one `$group`. An unlinked goal's progress is Σ contributions − spent, and may go below 0. `GoalOut.spent` reports the sum.
  - Chat: `expenses.log` gains `fund`, matched as `goal_add` matches a goal. The expense card of a fund expense has no limit line.
- **Clients:**
  - The editor's "From a fund" chip row: "None", then each fund in the expense's currency. It is shown while the user has one, or while the expense names one. Changing the currency drops a fund that is not in it.
  - A fund expense's row gets a third line, "from the Tết fund", or "from a fund" once the goal is gone.
  - The goal sheet gets one line, "Spent from this fund ₫X", while X > 0.
  - Spending reloads quietly each time it shows again, as Funds does, so a fund just made on Funds is among the chips.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`. This plan implements:
- §1.2 (`Expense.fund`, the `model_fields_set` rule);
- the `fund` parts of §2 (unlinked progress subtracts the fund's expenses and may go negative);
- §3's plan-2 line (`ExpenseIn`/`ExpenseOut` gain `fund`, `ExpenseOut` gains `fund_name`, the month's budget figures exclude fund expenses);
- §4.5 (the editor's fund row, the list's mark, the budget exclusion, `GoalOut.spent` in the goal sheet, a deleted goal's expenses);
- §5.1's `expenses.log(fund=…)`;
- §5.3's plan-2 eval cases;
- §6/§7's plan-2 tests and device check.

Read the spec's "(plan 1)" marks too: they bind this plan. For example, the sheet saves with PUT, links resolve at read time, and tool answers are compact. The owner proxy's Q16 is in `.superpowers/brainstorm/phase3-answers.md`. The model for this plan's shape is `docs/superpowers/plans/2026-10-22-expenses-funds.md`, plan 1, merged as `eb8097b9` and deployed. It built everything this plan extends: `goals.py`, `GoalSheet.kt`/`GoalSheet.tsx`, `GoalLogic.kt`, `FundsViewModel`/`FundsController` and `tools/evals/tool_routing.py`'s fund cases. Read the spec and this plan's Global Constraints before any task.

## Global Constraints

- Repo rules in `AGENTS.md` are binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - Never hand-edit a `generated/` folder. Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. If codegen leaves `web/src/generated/tokens.css` modified, that is line-ending noise: `git checkout -- web/src/generated/tokens.css`.
  - Errors are `AppError("expenses_…")`. The one new code is `expenses_bad_fund` (422). It gets an EN string in `values/` and a VI string in `values-vi/` in Task 1, so `check_isolation` stays green from the first commit. It gets an entry in both clients' `EXPENSES_MESSAGES` in Task 5.
  - The backend never emits prose. `fund_name` is the goal's name, which is data.
  - **Two clients:** `tools/lint/check_parity.py` must stay green. Every new test in a Kotlin file that a web test names is ported to the web with the identical title. Those files are `ExpenseEditorTest.kt`, `GoalLogicTest.kt`, `ExpensesViewModelTest.kt`, `ExpensesChatCardTest.kt` and `FundsViewModelTest.kt`. A new test in `ExpensesScreenTest.kt` or `GoalSheetTest.kt` needs no parity line, because no web test names those files and the lint refuses a line for an unpaired file. This plan adds no `parity_exceptions.txt` line.
- **Copy (spec §4.5, binding, EN / VI).** Model-facing text (tool names, descriptions) is English literals and stays ASCII, with the Vietnamese phrases unaccented. Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`. There is no literal in `Text(`. Codegen copies `strings.xml` to `web/src/generated/strings`. The words, exactly:
  - the editor's row: `expenses_fund_field` "Từ quỹ" / "From a fund"; its first chip `expenses_fund_none` "Không" / "None"; a fund whose goal is gone, `expenses_fund_deleted` "Quỹ đã xoá" / "Deleted fund" (ruling 9);
  - the list's mark: `expenses_from_fund` "từ quỹ %1$s" / "from the %1$s fund"; once the goal is gone, `expenses_from_a_fund` "từ quỹ" / "from a fund";
  - the goal sheet's line: `expenses_goal_spent` "Đã chi từ quỹ %1$s" / "Spent from this fund %1$s", which reads "Đã chi từ quỹ 1.500.000 ₫" / "Spent from this fund ₫1,500,000";
  - the error: `expenses_bad_fund` "Hãy chọn một quỹ của bạn cùng loại tiền với khoản chi này." / "Pick one of your funds in this expense's currency."
- **The Store pattern (memory note `in-screen-segments-like-store.md`).** No key changes. The Spending view's items keep `spending-loading`, `spending-error`, `month`, `empty`, `summary`, the days, the row ids and `manage`. The new chips and lines live inside existing items, never as items of their own.
- **Every state change animates (owner rule).**
  - The editor's fund row opens and closes with `AnimatedRow` on both clients when the currency or the funds change, and the selected chip's colours fade (`CapsuleChip`).
  - The row's "from …" line opens and closes with `AnimatedRow` when a reload adds or drops it.
  - The goal sheet's spent line opens and closes with `AnimatedRow`.
  - Nothing appears or disappears in one frame.
- **Sheets are keyed by what they edit (plan-1 lesson).** The expense editor is wrapped in `key(id)` on Android, as the goal sheet already is, so another expense never inherits its state.
- Every screen is a `<X>Route` + `<X>Screen` pair, and a Screen never receives a ViewModel. The changed sheet and screen keep light and dark `@Preview`s, now showing a fund.
- No new Gradle, npm or Python dependency.
- Prod Mongo is 4.4: no 5.0+ operators. `$cond`, `$eq`, `$ifNull` and `$sum` over Decimal128 are all 4.4.
- **No model with a defaulted field is used as both a request body and a response.**
  - `GoalOut` is inside `GoalDeleted`, the restore body, so `GoalOut.spent` is required.
  - `ExpenseIn` and `ExpenseUpdate` are request-only, and `ExpenseOut`, `ExpenseMonth`, `FundOption` and `CurrencyBudget` are response-only, so their new fields may default.
  - **Old clients must keep working, and the new clients must send `fund` when they mean it.** kotlinx (`PlatformJson`, `encodeDefaults = false`) leaves a defaulted `null` out of a body. A generated `ExpenseUpdate(fund = null)` would therefore never clear a fund. So the published schema lists `fund` as **required** in `ExpenseIn` and `ExpenseUpdate` (`json_schema_extra`, ruling 1), while the pydantic model still defaults it. Generated Kotlin then has `fund: String?` with no default, which is always encoded, `null` included (`explicitNulls` defaults to true). TS has `fund: string | null`, which is required. An old build, which never sends `fund`, still passes.
- Money is a decimal string on the wire and is never a float or double in any client. Server maths uses `Decimal`, and every sum the server answers goes through `budgets.plain_amount`.
- **Fund rules (spec §1.2, §2, §4.5, with this plan's rulings):**
  - `Expense.fund` is a goal id or `None`. A row from before plan 2 has no `fund` key, which every query reads as `None`.
  - A write's `fund` must be one of this user's goals, in the expense's currency, else 422 `expenses_bad_fund`. It is checked only when it changes (ruling 3).
  - PATCH writes `fund` whenever it is in `body.model_fields_set`, `null` included. It is the only field whose explicit `null` is applied, and an omitted `fund` is kept.
  - Deleting a goal writes nothing to expenses. Its expenses keep `fund`, stay out of the budget and lose only `fund_name`.
  - `spent` = Σ the amounts of the goal's fund expenses in the goal's currency, all dates (ruling 5).
  - Unlinked progress = Σ contributions − spent, which may be below 0. Linked progress stays the account's balance (ruling 4).
  - The overdraw check (the sheet's Save, `/add`, `goal_add`) stays on Σ contributions only. Spending is never checked (spec §1.1).
  - Budget figures count a fund expense as 0 (ruling 6). `totals`, `previous_totals` and the weekly recap's week sums keep it.
- **No new push types.** `LIVE_PUSH_TYPES` and `CUSTOM_CATEGORIES` are untouched. The budget trigger's maths still leaves fund expenses out, and Task 2 tests it with the gate patched open, as the existing trigger tests do. No tag and no Play upload.
- **Old Android builds are safe.**
  - They never send `fund`, so a PATCH from one keeps it, and their POST and restore pass without it.
  - They decode `ExpenseOut`, `ExpenseMonth` and `CurrencyBudget` with `ignoreUnknownKeys = true` (`PlatformJson`), so `fund`, `fund_name` and `funds` are ignored.
  - They never call `/goals`.
  - The only thing they lose is a fund on an Undo of a delete, which spec §1.2 accepts.
- **Frugal evals (owner rule).** The routing eval runs `--runs 1 --only` the two new cases plus `vi-fund/de-danh` and `vi-fund/rut`, whose descriptions this plan edits (ruling 16). The language eval runs `--runs 1`. Never `--runs 5`.
- Stage explicit paths only (`git add <paths>`), and check `git diff --cached --stat` before each commit. Never `git stash`. Never commit `app-marketing-context.md`. Write conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Kotlin work goes through kta-* tooling when the implementer has it: `@Composable` code → `kta-compose-developer`, Kotlin tests → `kta-unit-test`, and every Kotlin diff gets `kta-code-review`. Otherwise follow this plan's code and the module's existing style.
- **Plan-1 lessons, binding here:**
  - Kotlin lines stay ≤ 120 columns (ktlint). Every Kotlin block in this plan already does; keep it so when adapting.
  - A Compose test asserts on a node whose text is unique on screen. That is why the chips' tests use "Tết" or "Xe", never a word the list also shows.
  - No duplicated `onClick` bodies: extract a helper.
  - Every guard test can go red. Each test below names the change that would fail it.
  - React guards read live state, not closures.
  - Web `AnimatePresence initial={false}` swallows a child's `initial`. This plan adds no animation that starts on mount.
- **Environment (this Windows machine):**
  - **pytest:** run it against the private Mongo container `superin-budget-mongo` on :27024, one session at a time. Never use :27019 (the gate's) or a port another session holds. Start it if it is not running: `docker run -d --rm --name superin-budget-mongo -p 27024:27017 mongo:7`. Then run `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`.
  - **Gradle:** run it unsandboxed, as `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. Without the option it fails with "Unable to establish loopback connection".
  - **Web:** run `cd web && npm run typecheck && npm run lint && npm test`.
  - **Lints:** `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`, `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py`, `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands, so run plain single commands.
- **Deliberate deviations and rulings, settled while writing this plan.** The spec is amended in the same commit as Task 8's last step, and marks each one "(plan 2)":
  1. **`fund` is required in the published schema of `ExpenseIn` and `ExpenseUpdate`, and defaulted in the model (§1.2).**
     - The spec's `= None` stays in the pydantic model, so an old build's POST, PATCH and restore pass.
     - The OpenAPI document lists `fund` under `required` (`ConfigDict(json_schema_extra=_fund_always_sent)`), so the generated Kotlin and TS clients must always send it, `null` included. Without this, kotlinx drops a defaulted `null` and the new Android client could never clear a fund.
     - Generated Kotlin orders a required parameter first, so `ExpenseUpdate`'s constructor becomes `ExpenseUpdate(fund, amount = null, …)`. Every call site uses named arguments.
  2. **§7's "a PUT that omits `fund`" is the PATCH.** Expenses are edited by PATCH with `ExpenseUpdate` (§1.2).
  3. **A fund is checked only when it changes (§1.2).**
     - It is checked on a POST that names one, on a PATCH that names a different one, and on a PATCH that changes the currency of an expense that keeps one.
     - A fund the expense already had is never checked again, so a deleted goal's expenses stay editable. A currency change that keeps a deleted or foreign fund is refused with 422. The new clients drop the fund when the currency changes (ruling 9).
     - Restore takes exactly what DELETE answered and does not check `fund`, so a deleted goal's expense comes back still excluded.
     - `expenses.update` (chat) has no `fund` parameter. A currency change on a fund expense through it answers `bad_fund`.
  4. **A linked goal can pay for expenses, and its progress stays its account's balance (§1.2, Q16).** Balances are manual: the user's next balance update already reflects the spending, so taking it off again would count it twice. `GoalOut.spent` is still computed for a linked goal, and the sheet shows it in either source.
  5. **What `spent` counts (§4.5).**
     - It counts the goal's expenses in the goal's own currency, all dates, with no date range.
     - Unlinked progress = Σ contributions − spent, which may be below 0. The ratio then clamps to 0, and a dated goal's pace grows.
     - The overdraw check stays on Σ contributions only (§1.1). `goal_add`'s `goal_overdrawn` still reports Σ contributions as `progress`, as in plan 1.
  6. **What the budget leaves out (§4.5).**
     - Budget figures are `CurrencyBudget`'s: `total_spent`, `remaining`, the rows' `spent` and `projected`, `daily_left`, `pace`, `suggested`, and the new `previous_spent`. All of them, and the budget trigger, count a fund expense as 0.
     - `suggested` is in that list because a Tết month must not suggest a Tết-sized budget for March.
     - **The budget editor's per-row hint is a budget figure too (owner proxy's review).** It reads the new `CurrencyBudget.previous_spent: dict[str, Money] | None = None`: last month's budgeted spending per category, only categories with spending above 0. It is response-only, and this server always sends it. Without it, the Tết case would show "Spent ₫1,700,000 in February" over a field prefilled with the budgeted 200,000. Both clients' `BudgetEditor` drop their `previous` parameter (`previous_totals`). Tool answers do not carry the field.
     - `ExpenseMonth.totals` and `previous_totals` keep fund expenses: the month total, the category list and the comparison.
     - The weekly recap's week sums are totals and keep them. Its nearest category and per-day figure are the budget's and leave them out.
  7. **The expense card (§5.1).** A fund expense's card sends `monthLimit: ""`, so it has no limit line, and `monthTotal` = the category's whole month. An expense the budget counts reads the budget's figure (fund expenses left out) only when there is a limit to read it against. With no active budget, it reads the category's whole month, as the list shows it, and has no limit line (owner proxy's review). The 10 card params and both clients' card parse are unchanged.
  8. **The editor's funds come with the month (§4.5).**
     - `ExpenseMonth.funds: [FundOption{id, name, emoji, currency}]` lists every goal, oldest first, reached ones included.
     - It is `list | None = None` (response-only), so a client meeting an older server reads none.
     - `ExpenseOut.fund` and `fund_name` are `str | None = None` (response-only) for the same reason.
  9. **The fund row is a chip row (§4.5).**
     - Its label is "Từ quỹ", then a "Không" chip, then one chip per fund in the expense's currency (emoji, else 🎯, and name), as the category chips are.
     - It is shown while the user has a fund in that currency, or while the expense names one.
     - A fund whose goal is gone shows as a selected "Quỹ đã xoá" chip until another chip is picked.
     - Changing the currency keeps the fund only if the new currency's funds include it.
  10. **Spending reloads quietly each time it shows again**, as Funds does (plan 1 ruling 11). A fund made, renamed or deleted on Funds then reaches the editor's chips and the rows' marks. It does nothing before the first load (the Route's) and nothing while a load is in flight.
  11. **`expenses.log(fund)` (§5.1).**
      - `fund` is matched as `goal_add` matches a goal (`find_goals`: id, or name ignoring case, accents, spacing, "quỹ" and "fund"), among the user's funds in the expense's currency.
      - None matching → `unknown_fund` with those funds. Several → `ambiguous_fund` with their ids. Either way nothing is logged.
      - `_NOT_A_FUND` now says money *spent* from a fund is an expense with `fund`, and `goal_add`'s description says spending is not taking money out.
  12. **Tool answers.** `_goal_row` is unchanged and stays compact (plan 1 ruling 9), so it gains no `spent`. Expense rows (`log`, `list`, `update`) gain `fund` and `fund_name`.
  13. **`GoalOut.spent` is required and declared last**, so positional Kotlin fixtures gain one trailing argument. A restore ignores it, because it is derived.
  14. **The row's mark** is a third line under the category: body-small, in the tint.
  15. **The privacy page and `dataUse` are unchanged.** An expense's fund links two things the page already lists (expenses, and the funds the user set up).
  16. **Evals.** Two new routing cases: `vi-fund/chi-tu-quy` → `log(fund=Tết)`, and the control `vi-fund/chi-control` → `log` without a fund. Task 8 reruns `vi-fund/de-danh` and `vi-fund/rut` too, because this plan edits the descriptions they route on. All at `--runs 1`.
  17. **No index on `fund`.** `fund_sums` filters one user's rows by `fund != null` over the existing `(user_id, spent_on, _id)` index prefix (`ponytail:`). Twenty goals and one user's expenses do not need more.
  18. **The goal sheet's spent line shows only when spent > 0.** There is no per-expense list (§4.5).

---

## File structure

```
apps/expenses/
  service/models.py                     Expense.fund; ExpenseIn/ExpenseUpdate.fund (+ _fund_always_sent);
                                        ExpenseOut.fund/fund_name; FundOption; ExpenseMonth.funds; GoalOut.spent;
                                        CurrencyBudget.previous_spent; to_out(expense, fund_names)
  service/goals.py                      fund_names, names_of, fund_option, check_expense_fund, fund_sums, spent_of;
                                        progress/to_goal_out/order_goals take the fund sums
  service/ledger.py                     totals(…, budgeted=True); month_budgets reads the budgeted totals itself;
                                        _currency_budget fills previous_spent
  service/api.py                        POST/PATCH/DELETE/restore /expenses carry and check fund; the month's funds
  service/triggers.py                   the budget warnings read the budgeted totals
  service/tools.py                      expenses.log(fund); _fund_of; _card; update's fund check; descriptions;
                                        the goal tools pass the fund sums
  tests/test_expenses_fund_spend.py (new)  writes, the month, the budget, the goal's spent and progress, schemas
  tests/test_expenses_goals.py          maths call sites take the sums; spent in the shapes; one new maths test
  tests/test_expenses_triggers.py       the warnings leave fund expenses out
  tests/test_expenses_tools.py          log(fund), unknown/ambiguous fund, update's check, the descriptions
  ui/src/main/kotlin/ExpenseEditor.kt   ExpenseDraft.fund, withCurrency, fundsIn; FundChips; the funds parameter
  ui/src/main/kotlin/ExpenseFormat.kt   ExpenseOut.toInput carries fund
  ui/src/main/kotlin/ExpensesViewModel.kt  ExpensesContent.funds; open()
  ui/src/main/kotlin/ExpensesApi.kt     expenses_bad_fund
  ui/src/main/kotlin/GoalLogic.kt       spentShown
  ui/src/main/kotlin/GoalSheet.kt       the spent line
  ui/src/main/kotlin/BudgetEditor.kt    the row hint reads budget.previousSpent; no previous parameter
  ui/src/main/kotlin/ExpensesScreen.kt  onOpenSpending; the editor's funds and key; the row's mark; the sheet's spent;
                                        the budget editor's previous argument gone
  ui/src/main/kotlin/FundsView.kt       previews' GoalOut gain spent
  ui/src/main/res/values{,-vi}/strings.xml  expenses_bad_fund + the six fund strings
  ui/src/test/kotlin/…                  ExpenseEditorTest, ExpensesViewModelTest, GoalLogicTest, ExpensesScreenTest,
                                        GoalSheetTest extended; fixtures in ExpensesChatCardTest, FundsViewModelTest
tools/evals/tool_routing.py             two spending cases; State knows each added expense's fund
web/src/apps/expenses/                  expensesApi (FundOption), expensesLogic (draft fund, fundsIn,
                                        draftWithCurrency, spentShown, bad_fund), ExpensesController (funds, open),
                                        ExpenseEditorSheet.tsx (FundChips), ExpensesScreen.tsx, GoalSheet.tsx,
                                        BudgetEditorSheet.tsx (hint from previous_spent); tests
```

---
### Task 1: Server — `Expense.fund`, its write rules, and the fund on every expense the server answers

**Files:**
- Modify: `apps/expenses/service/models.py`, `apps/expenses/service/goals.py`, `apps/expenses/service/api.py`, `apps/expenses/service/tools.py` (only `_row`'s new argument)
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (`expenses_bad_fund` only)
- Test: `apps/expenses/tests/test_expenses_fund_spend.py` (new; Tasks 2–3 append to it)

**Interfaces:**
- Consumes: `goals.user_goals(ctx)` (oldest first), `models.ObjectIdStr`, `models.ExpenseGoal`, `ScopedRepo.get` (None for a missing, malformed or another user's id).
- Produces (Tasks 2–5 rely on these exact names):
  - `models.Expense.fund: str | None = None`; `models.ExpenseIn.fund` and `models.ExpenseUpdate.fund: ObjectIdStr | None = None`, both published as required; `models.ExpenseOut.fund: str | None = None`, `models.ExpenseOut.fund_name: str | None = None`.
  - `models.FundOption{id: str, name: str, emoji: str | None, currency: str}`; `models.ExpenseMonth.funds: list[FundOption] | None = None`.
  - `models.to_out(expense, fund_names: dict[str, str]) -> ExpenseOut`.
  - `goals.names_of(rows) -> dict[str, str]`, `goals.fund_names(ctx) -> dict[str, str]`, `goals.fund_option(row) -> FundOption`, `goals.check_expense_fund(ctx, before, fund, currency) -> None` (raises 422 `expenses_bad_fund`).
  - `tools._row(expense, names) -> dict`.

- [ ] **Step 1: Write the failing tests**

Create `apps/expenses/tests/test_expenses_fund_spend.py`:

```python
"""Spending from a fund (spec §1.2, §2, §4.5; plan 2): the expense's `fund`, the budget that leaves it out, and the
goal that counts it."""

import sys
from datetime import UTC, datetime
from decimal import Decimal

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"
EXPENSES = "/v1/apps/expenses/expenses"
GOALS = "/v1/apps/expenses/goals"
ACCOUNTS = "/v1/apps/expenses/accounts"


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def spend(**overrides) -> dict:
    """The Tết shopping, as a client posts it; `fund` only when the test names one."""
    body = {"amount": "1500000", "currency": "VND", "title": "Đồ Tết", "category": "shopping", "spent_on": "2026-10-05"}
    return body | overrides


async def fund(client, name: str = "Tết", currency: str = "VND", headers=None, **overrides) -> dict:
    body = {
        "name": name,
        "emoji": "🧧",
        "currency": currency,
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    r = await client.post(GOALS, json=body | overrides, headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


async def log(client, **overrides) -> dict:
    r = await client.post(EXPENSES, json=spend(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


def refused(r) -> bool:
    return r.status_code == 422 and r.json()["error"]["code"] == "expenses_bad_fund"


async def test_an_expense_is_paid_from_one_of_the_users_funds_in_its_currency(expenses_client, entitled_user):
    tet = await fund(expenses_client)
    trip = await fund(expenses_client, name="Trip", currency="USD")
    other = await entitled_user("dev-expenses-2")
    theirs = await fund(expenses_client, headers=other)
    row = await log(expenses_client, fund=tet["id"])
    assert (row["fund"], row["fund_name"]) == (tet["id"], "Tết")
    # Another currency's fund, another user's, and one that never was: none can pay for it.
    for wrong in (trip["id"], theirs["id"], "f" * 24):
        assert refused(await expenses_client.post(EXPENSES, json=spend(fund=wrong))), wrong
    assert (await expenses_client.post(EXPENSES, json=spend(fund="nope"))).status_code == 422
    # A build from before funds sends no `fund`: the expense is no fund's.
    plain = await log(expenses_client)
    assert (plain["fund"], plain["fund_name"]) == (None, None)


async def test_an_edit_that_omits_fund_keeps_it_and_an_explicit_null_clears_it(expenses_client):
    tet = await fund(expenses_client)
    row = await log(expenses_client, fund=tet["id"])
    url = f"{EXPENSES}/{row['id']}"
    # What a build from before funds sends: no `fund`, so the fund stays (spec §1.2).
    kept = (await expenses_client.patch(url, json={"title": "Bánh chưng"})).json()
    assert (kept["title"], kept["fund"]) == ("Bánh chưng", tet["id"])
    # Every other field's null means "leave it alone"; fund's clears it.
    cleared = (await expenses_client.patch(url, json={"title": None, "fund": None})).json()
    assert (cleared["title"], cleared["fund"], cleared["fund_name"]) == ("Bánh chưng", None, None)
    back = (await expenses_client.patch(url, json={"fund": tet["id"]})).json()
    assert (back["fund"], back["fund_name"]) == (tet["id"], "Tết")


async def test_an_edit_checks_a_new_fund_or_a_new_currency_but_never_a_fund_it_already_had(expenses_client):
    tet = await fund(expenses_client)
    trip = await fund(expenses_client, name="Trip", currency="USD")
    row = await log(expenses_client, fund=tet["id"])
    url = f"{EXPENSES}/{row['id']}"
    assert refused(await expenses_client.patch(url, json={"fund": trip["id"]}))
    # Into USD with the VND fund kept: refused, and nothing changed. With the USD fund: fine.
    assert refused(await expenses_client.patch(url, json={"currency": "USD", "amount": "60"}))
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [(i["currency"], i["fund"]) for i in month["items"]] == [("VND", tet["id"])]
    moved = (await expenses_client.patch(url, json={"currency": "USD", "amount": "60", "fund": trip["id"]})).json()
    assert (moved["currency"], moved["fund"]) == ("USD", trip["id"])
    # Its goal deleted, the expense stays editable: a fund it already had is not checked again (ruling 3).
    assert (await expenses_client.delete(f"{GOALS}/{trip['id']}")).status_code == 200
    edited = await expenses_client.patch(url, json={"title": "Vé", "fund": trip["id"]})
    assert edited.status_code == 200 and (edited.json()["fund"], edited.json()["fund_name"]) == (trip["id"], None)
    # ...but it cannot be carried into another currency.
    assert refused(await expenses_client.patch(url, json={"currency": "VND", "amount": "1500000"}))
    assert (await expenses_client.patch(f"{EXPENSES}/{'a' * 24}", json={"fund": None})).status_code == 404


async def test_a_restore_brings_the_fund_back_even_once_its_goal_is_gone(expenses_client):
    tet = await fund(expenses_client)
    row = await log(expenses_client, fund=tet["id"])
    url = f"{EXPENSES}/{row['id']}"
    gone = (await expenses_client.delete(url)).json()
    assert (gone["fund"], gone["fund_name"]) == (tet["id"], "Tết")
    back = (await expenses_client.post(f"{url}/restore", json=gone)).json()
    assert (back["fund"], back["fund_name"]) == (tet["id"], "Tết")
    # Deleted again, then its goal too: the Undo still brings the fund back, so the expense stays out of the budget.
    gone = (await expenses_client.delete(url)).json()
    assert (await expenses_client.delete(f"{GOALS}/{tet['id']}")).status_code == 200
    back = (await expenses_client.post(f"{url}/restore", json=gone)).json()
    assert (back["fund"], back["fund_name"]) == (tet["id"], None)
    # An older build restores from a body with no `fund`: the expense comes back without one (spec §1.2).
    gone = (await expenses_client.delete(url)).json()
    old = {k: gone[k] for k in ("amount", "currency", "title", "category", "spent_on")}
    assert (await expenses_client.post(f"{url}/restore", json=old)).json()["fund"] is None


async def test_the_month_lists_the_users_funds_and_names_each_expenses_fund(expenses_client):
    tet = await fund(expenses_client)
    trip = await fund(expenses_client, name="Trip", currency="USD", emoji=None)
    await log(expenses_client, fund=tet["id"])
    await log(expenses_client, title="Phở", amount="50000", category="food")
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert month["funds"] == [
        {"id": tet["id"], "name": "Tết", "emoji": "🧧", "currency": "VND"},
        {"id": trip["id"], "name": "Trip", "emoji": None, "currency": "USD"},
    ]
    named = {i["title"]: (i["fund"], i["fund_name"]) for i in month["items"]}
    assert named == {"Đồ Tết": (tet["id"], "Tết"), "Phở": (None, None)}
    # Its goal deleted, the expense keeps its fund and loses only the name: the clients say "from a fund".
    assert (await expenses_client.delete(f"{GOALS}/{tet['id']}")).status_code == 200
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [f["id"] for f in month["funds"]] == [trip["id"]]
    named = {i["title"]: (i["fund"], i["fund_name"]) for i in month["items"]}
    assert named == {"Đồ Tết": (tet["id"], None), "Phở": (None, None)}


async def test_the_expense_models_publish_fund_as_always_sent_and_keep_one_schema_each(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"ExpenseIn", "ExpenseUpdate", "ExpenseOut", "ExpenseMonth", "FundOption"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    # Required in the published schema, so the generated clients always send it, a null included (ruling 1); the
    # model still defaults it, which test_an_edit_that_omits_fund_keeps_it_and_an_explicit_null_clears_it covers.
    assert set(schemas["ExpenseIn"]["required"]) == {"amount", "currency", "title", "category", "spent_on", "fund"}
    assert schemas["ExpenseUpdate"]["required"] == ["fund"]
    assert {"fund", "fund_name"} <= set(schemas["ExpenseOut"]["properties"])
    assert "funds" in schemas["ExpenseMonth"]["properties"]
    assert set(schemas["FundOption"]["required"]) == {"id", "name", "emoji", "currency"}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_fund_spend.py -q -p no:cacheprovider`
Expected: FAIL. The first test fails on `row["fund"]` (a KeyError), and the schema test fails because `fund` is not in `ExpenseIn`'s properties.

- [ ] **Step 3: The models**

In `apps/expenses/service/models.py`:

Change the pydantic import to:

```python
from pydantic import AfterValidator, BaseModel, ConfigDict, Field, StringConstraints, WithJsonSchema
```

In `class Expense(Document)`, after `created_at`, add:

```python
    # The goal it was paid from (spec §1.2), or None. Kept when that goal is deleted: the expense stays out of the
    # budget either way, so a past month's budget never changes. A row from before plan 2 has no such key, which every
    # query reads as None.
    fund: str | None = None
```

Replace `class ExpenseIn` and `class ExpenseUpdate` with:

```python
def _fund_always_sent(schema: dict) -> None:
    """Ruling 1 (spec §1.2): the published schema lists `fund` as required, so both generated clients always send it,
    a null included, and an explicit null can clear it. kotlinx leaves a defaulted null out of a body. The model
    itself defaults it, so a build from before plan 2, which never sends it, still passes."""
    schema["required"] = [*schema.get("required", []), "fund"]


class ExpenseIn(BaseModel):
    """POST /expenses, and the restore body. Request only, so `fund` may default (spec §1.2): an older build's POST and
    restore carry none."""

    model_config = ConfigDict(json_schema_extra=_fund_always_sent)

    amount: Amount
    currency: Currency
    title: ExpenseTitle
    category: CategoryKey
    spent_on: date
    fund: ObjectIdStr | None = None


class ExpenseUpdate(BaseModel):
    # None means "leave it alone"; every stored field is non-null, so there is nothing to clear. `fund` is the one
    # exception (spec §1.2): an explicit null clears it and an omitted one is kept (api.update_expense reads
    # model_fields_set), so a build from before plan 2 cannot wipe it on an edit.
    model_config = ConfigDict(json_schema_extra=_fund_always_sent)

    amount: Amount | None = None
    currency: Currency | None = None
    title: ExpenseTitle | None = None
    category: CategoryKey | None = None
    spent_on: date | None = None
    fund: ObjectIdStr | None = None
```

In `class ExpenseOut`, after `created_at: UtcMillis`, add:

```python
    # Response only, so they may default: a client meeting an older server reads none. `fund_name` is None once the
    # goal is deleted, and the clients then say "from a fund" (spec §4.5).
    fund: str | None = None
    fund_name: str | None = None
```

Replace `class ExpenseMonth` with:

```python
class FundOption(BaseModel):
    """A goal an expense may be paid from (spec §4.5): one of the expense editor's fund chips. Response only."""

    id: str
    name: str
    emoji: str | None
    currency: str


class ExpenseMonth(BaseModel):
    items: list[ExpenseOut]
    totals: list[CurrencyTotal]
    previous_totals: list[CurrencyTotal]
    categories: list[CategoryOut]
    custom_categories: bool
    budgets: list[CurrencyBudget]
    # Every goal of the user's, oldest first, reached ones too (spec §4.5, ruling 8). This server always lists them;
    # None is only an older server's, which a client reads as none.
    funds: list[FundOption] | None = None
```

Replace `def to_out` with:

```python
def to_out(expense: Expense, fund_names: dict[str, str]) -> ExpenseOut:
    """`fund_names` is goals.fund_names': every goal's name by id. A fund whose goal is gone has no name."""
    return ExpenseOut(
        id=str(expense.id),
        amount=expense.amount,
        currency=expense.currency,
        title=expense.title,
        category=expense.category,
        spent_on=expense.spent_on,
        created_at=expense.created_at,
        fund=expense.fund,
        fund_name=None if expense.fund is None else fund_names.get(expense.fund),
    )
```

- [ ] **Step 4: The goal-side helpers**

In `apps/expenses/service/goals.py`, add `FundOption` to the `from .models import (...)` list. After `async def user_goals`, add:

```python
def names_of(rows: list) -> dict[str, str]:
    """Each goal's name by id: what an expense's `fund_name` reads (spec §3)."""
    return {str(r.id): r.name for r in rows}


async def fund_names(ctx: AppContext) -> dict[str, str]:
    """names_of every goal of the user's. A deleted goal is absent, so its expenses read "from a fund"."""
    return names_of(await user_goals(ctx))


def fund_option(row) -> FundOption:
    return FundOption(id=str(row.id), name=row.name, emoji=row.emoji, currency=row.currency)


async def check_expense_fund(ctx: AppContext, before, fund: str | None, currency: str) -> None:
    """Spec §1.2: an expense's fund is one of the user's goals in the expense's currency, else 422 expenses_bad_fund.
    Checked only when it changes (ruling 3): a new expense with one (`before` is None), a different fund, or another
    currency with the fund kept. A fund the expense already had is not checked again, so a deleted goal's expenses stay
    editable."""
    if fund is None or (before is not None and fund == before.fund and currency == before.currency):
        return
    goal = await ctx.repo(ExpenseGoal).get(fund)
    if goal is None or goal.currency != currency:
        raise AppError("expenses_bad_fund", status_code=422)
```

- [ ] **Step 5: The routes**

In `apps/expenses/service/api.py`, change the goals import to:

```python
from .goals import (
    add_to_goal,
    check_expense_fund,
    create_goal,
    delete_goal,
    edit_goal,
    find_goal,
    fund_names,
    fund_option,
    goal_out,
    goals_out,
    names_of,
    restore_goal,
    user_goals,
)
```

In `read_month`, replace the `current, previous = …` line and the `return ExpenseMonth(...)` block with:

```python
    current, previous = await totals(ctx, month), await totals(ctx, previous_month(month))
    goals = await user_goals(ctx)
    names = names_of(goals)
    return ExpenseMonth(
        items=[to_out(r, names) for r in rows],
        totals=current,
        previous_totals=previous,
        categories=[to_category_out(r) for r in await user_categories(ctx)],
        custom_categories=custom_categories_on(),
        budgets=await month_budgets(ctx, month, today, current, previous),
        funds=[fund_option(g) for g in goals],
    )
```

Replace `create_expense`, `update_expense`, `delete_expense` and `restore_expense` with:

```python
@router.post("/expenses", response_model=ExpenseOut, status_code=201)
async def create_expense(body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    await require_key(ctx, body.category)
    await check_expense_fund(ctx, None, body.fund, body.currency)
    return to_out(await ctx.repo(Expense).insert(**body.model_dump()), await fund_names(ctx))


@router.patch("/expenses/{expense_id}", response_model=ExpenseOut)
async def update_expense(expense_id: str, body: ExpenseUpdate, ctx: AppContext = Ctx) -> ExpenseOut:
    if body.category is not None:
        await require_key(ctx, body.category)
    fields = {k: v for k, v in body.model_dump(exclude_unset=True).items() if v is not None}
    # `fund` is the one field an explicit null applies to (spec §1.2); an omitted one is kept, so a build from before
    # plan 2 cannot clear it on an edit.
    if "fund" in body.model_fields_set:
        fields["fund"] = body.fund
    repo = ctx.repo(Expense)
    if "fund" in fields or "currency" in fields:
        before = await repo.get(expense_id)
        if before is None:
            raise AppError("expenses_not_found", status_code=404)
        await check_expense_fund(ctx, before, fields.get("fund", before.fund), fields.get("currency", before.currency))
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense, await fund_names(ctx))


@router.delete("/expenses/{expense_id}", response_model=ExpenseOut)
async def delete_expense(expense_id: str, ctx: AppContext = Ctx) -> ExpenseOut:
    # The row as it was: the only body a client may send to /restore (spec section 1.4).
    expense = await ctx.repo(Expense).delete(expense_id)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense, await fund_names(ctx))


@router.post("/expenses/{expense_id}/restore", response_model=ExpenseOut)
async def restore_expense(expense_id: ExpenseId, body: ExpenseIn, ctx: AppContext = Ctx) -> ExpenseOut:
    # Only an expense this user deleted can come back under its id (ScopedRepo.restore); any
    # other id is the same 404, so restore can neither probe nor squat ids.
    fields = body.model_dump()
    # The category may have been deleted since; its expenses live in Other now, and so does this one.
    if fields["category"] not in await category_keys(ctx):
        fields["category"] = OTHER
    # `fund` comes back as DELETE answered it, unchecked (ruling 3): a deleted goal's expense stays out of the budget.
    expense = await ctx.repo(Expense).restore(expense_id, **fields)
    if expense is None:
        raise AppError("expenses_not_found", status_code=404)
    return to_out(expense, await fund_names(ctx))
```

- [ ] **Step 6: The tools' rows**

In `apps/expenses/service/tools.py`, add `fund_names` to the `from .goals import (...)` list and replace `_row` with:

```python
def _row(expense: Expense, names: dict[str, str]) -> dict:
    """An expense as every expense tool answers it, its fund named (ruling 12)."""
    return to_out(expense, names).model_dump(mode="json")
```

Then make three call sites pass the names:
- In `expenses_log`, `out = _row(expense)` becomes `out = _row(expense, await fund_names(ctx))`.
- In `expenses_list`, `return [_row(r) for r in rows]` becomes these two lines:

```python
    names = await fund_names(ctx)
    return [_row(r, names) for r in rows]
```

- In `expenses_update`, `out = _row(expense)` becomes `out = _row(expense, await fund_names(ctx))`.

- [ ] **Step 7: The error's strings**

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_goal_currency`:

```xml
    <string name="expenses_bad_fund">Pick one of your funds in this expense\'s currency.</string>
```

In `apps/expenses/ui/src/main/res/values-vi/strings.xml`, after `expenses_goal_currency`:

```xml
    <string name="expenses_bad_fund">Hãy chọn một quỹ của bạn cùng loại tiền với khoản chi này.</string>
```

- [ ] **Step 8: Run the tests to verify they pass, and nothing else broke**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS, the six new tests and every existing one. `test_amount_schema_is_a_string_in_both_directions` still finds no `ExpenseIn-Input`.
Then run `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses` and `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean. `check_isolation` finds `expenses_bad_fund` in `values/strings.xml`.

- [ ] **Step 9: Commit**

```bash
git add apps/expenses/service/models.py apps/expenses/service/goals.py apps/expenses/service/api.py apps/expenses/service/tools.py apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/tests/test_expenses_fund_spend.py
git diff --cached --stat
git commit -m "feat(expenses): an expense can name the fund that paid for it

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 2: Server — the budget leaves fund expenses out

**Files:**
- Modify: `apps/expenses/service/models.py` (`CurrencyBudget.previous_spent`), `apps/expenses/service/ledger.py`, `apps/expenses/service/api.py` (`read_month`'s `month_budgets` call), `apps/expenses/service/triggers.py`, `apps/expenses/service/tools.py` (`_named` only)
- Test: `apps/expenses/tests/test_expenses_fund_spend.py` (append), `apps/expenses/tests/test_expenses_triggers.py` (append)

**Interfaces:**
- Consumes: Task 1's `Expense.fund` and the `POST /expenses` body with `fund`; `budgets.write_limits(ctx, currency, month, limits)`.
- Produces:
  - `ledger.totals(ctx, month, *, budgeted: bool = False) -> list[CurrencyTotal]`. With `budgeted`, a fund expense counts 0 and every currency and category stays listed.
  - `ledger.month_budgets(ctx, month, today) -> list[CurrencyBudget]`. It no longer takes `current`/`previous`, because it reads the budgeted totals itself. Every existing caller (`api.put_budget`, `tools._budget_of`, `tools.expenses_budget`) already passes three arguments.
  - `models.CurrencyBudget.previous_spent: dict[str, Money] | None = None`: last month's budgeted spending per category, only categories above 0. Response-only; this server always sends it, active or not. Tasks 5–7 read it as the budget editor's per-row hint.

- [ ] **Step 1: Write the failing tests**

Append to `apps/expenses/tests/test_expenses_fund_spend.py`:

```python
async def test_the_budget_leaves_fund_expenses_out_while_the_month_total_keeps_them(expenses_client, expenses_user):
    tet = await fund(expenses_client)
    await budgets().write_limits(ctx(expenses_user), "VND", "2026-09", {"shopping": Decimal(1000000)})
    # September: the Tết shopping, from the fund, and 200,000 of everyday shopping.
    await log(expenses_client, fund=tet["id"], spent_on="2026-09-10")
    await log(expenses_client, title="Áo", amount="200000", spent_on="2026-09-12")
    september = (await expenses_client.get(EXPENSES, params={"month": "2026-09"})).json()
    # The month total and the category list keep it (spec §4.5).
    assert september["totals"] == [
        {"currency": "VND", "total": "1700000", "by_category": [{"category": "shopping", "total": "1700000"}]}
    ]
    vnd = september["budgets"][0]
    assert (vnd["active"], vnd["total_spent"], vnd["remaining"]) == (True, "200000", "800000")
    assert next(r for r in vnd["rows"] if r["category"] == "shopping")["spent"] == "200000"
    # August had no spending: no hint for any row.
    assert vnd["previous_spent"] == {}
    # October's budget is off: last month's suggestion and the editor's "Spent … in September" hint are budget figures
    # too (ruling 6), while October's comparison with September is the month's total.
    await budgets().write_limits(ctx(expenses_user), "VND", "2026-10", None)
    october = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    vnd = next(b for b in october["budgets"] if b["currency"] == "VND")
    assert (vnd["active"], vnd["suggested"]["shopping"]) == (False, "200000")
    assert vnd["previous_spent"] == {"shopping": "200000"}
    assert october["previous_totals"][0]["total"] == "1700000"


async def test_a_deleted_goals_expenses_stay_out_of_the_budget(expenses_client, expenses_user):
    tet = await fund(expenses_client)
    await budgets().write_limits(ctx(expenses_user), "VND", "2026-09", {"shopping": Decimal(1000000)})
    await log(expenses_client, fund=tet["id"], spent_on="2026-09-10")
    assert (await expenses_client.delete(f"{GOALS}/{tet['id']}")).status_code == 200
    september = (await expenses_client.get(EXPENSES, params={"month": "2026-09"})).json()
    # February's budget history never changes when its fund goes (spec §1.2): here, September's.
    assert (september["budgets"][0]["total_spent"], september["totals"][0]["total"]) == ("0", "1500000")
```

Append to `apps/expenses/tests/test_expenses_triggers.py`:

```python
async def test_budget_warnings_leave_fund_expenses_out(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", shopping="1000000")
    goal = {
        "name": "Tết",
        "emoji": None,
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    tet = (await expenses_client.post("/v1/apps/expenses/goals", json=goal)).json()
    body = {
        "amount": "5000000",
        "currency": "VND",
        "title": "Đồ Tết",
        "category": "shopping",
        "spent_on": "2026-10-10",
        "fund": tet["id"],
    }
    assert (await expenses_client.post("/v1/apps/expenses/expenses", json=body)).status_code == 201
    # Five times the limit, all from the fund: no full, 80% or pace warning (spec §4.5).
    assert await triggers().budget_events(ctx(expenses_user)) == []
    await spend(expenses_client, "850000", "shopping", "2026-10-11")
    early = by_key(await triggers().budget_events(ctx(expenses_user)))["budget:2026-10:VND:shopping:early"]
    assert (early.type, early.params["spent"]) == ("expenses_budget_80", "850000")
```

- [ ] **Step 2: Run them to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_fund_spend.py apps/expenses/tests/test_expenses_triggers.py -q -p no:cacheprovider`
Expected: FAIL.
- The first test fails on `total_spent`: `"1700000"` against `"200000"`.
- The second fails on `"1500000"` against `"0"`.
- The trigger test fails because the full warning goes out on the fund's 5,000,000.

- [ ] **Step 3: The budgeted totals**

In `apps/expenses/service/models.py` `class CurrencyBudget`, after `suggested: dict[str, Money] | None = None`, add:

```python
    # Last month's budgeted spending per category, fund expenses left out (plan 2, ruling 6): the budget editor's
    # "Spent … in September" hint under each row, the same figure `suggested` ceils. Only categories above 0. Response
    # only, so it may default; this server always sends it.
    previous_spent: dict[str, Money] | None = None
```

In `apps/expenses/service/ledger.py`, before `async def totals`, add:

```python
# A fund's expense counts 0 toward a budget figure (spec §4.5). `fund` missing (a row from before plan 2) reads as
# null, so those rows count in full. A category spent only from funds sums to the int 0, which Beanie's
# DecimalAnnotation reads as Decimal(0): test_a_deleted_goals_expenses_stay_out_of_the_budget covers it. Should that
# ever be refused, use bson.Decimal128("0") here instead.
_BUDGET_AMOUNT = {"$cond": [{"$eq": [{"$ifNull": ["$fund", None]}, None]}, "$amount", 0]}
```

Replace the head of `_currency_budget`, down to the inactive branch's `return`, with:

```python
def _currency_budget(month, keys, currency, total, previous, version, today) -> CurrencyBudget:
    total_spent = total.total if total else Decimal(0)
    spent = _by_key(total)
    # Last month's figures, as month_budgets passes them: the budget's (owner proxy's review), so the editor's hint
    # agrees with the suggestion it sits beside. Only the user's categories, and only those with spending.
    before = _by_key(previous)
    previous_spent = {k: v for k, v in before.items() if k in keys and v > 0}
    if version is None or version.limits is None:
        return CurrencyBudget(
            currency=currency,
            active=False,
            total_limit=Decimal(0),
            total_spent=total_spent,
            remaining=Decimal(0),
            rows=[],
            suggested={k: ceil2(before.get(k, Decimal(0))) for k in keys},
            previous_spent=previous_spent,
        )
```

In the active branch's `return CurrencyBudget(`, after the `pace=…` argument, add:

```python
        previous_spent=previous_spent,
```

The chat tools' budget answers keep their shape: the hint is the editor's, and `suggested` already tells the model last month's figure. In `apps/expenses/service/tools.py` `_named`, replace `out = budget.model_dump(mode="json")` with:

```python
    # The editor's per-row hint is not the model's to speak; `suggested` already carries last month (plan 2).
    out = budget.model_dump(mode="json", exclude={"previous_spent"})
```

Replace `async def totals` with:

```python
async def totals(ctx: AppContext, month: str, *, budgeted: bool = False) -> list[CurrencyTotal]:
    """Per currency: the month's total and its total per category, largest category first.

    One $group through the scoped repo. find(...).aggregate() puts the user_id + date
    filter in front as $match, so this stays per-user and stays correct past the
    500-row cap on the item list. $sum over Decimal128 is exact on Mongo 4.4.

    `budgeted` gives the budget's figures (spec §4.5, ruling 6): an expense paid from a fund counts 0, while every
    currency and category the month has spending in stays listed, so the currency chips do not change.
    """
    start, end = month_range(month)
    amount = _BUDGET_AMOUNT if budgeted else "$amount"
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .aggregate([{"$group": {"_id": {"currency": "$currency", "category": "$category"}, "total": {"$sum": amount}}}])
        .to_list()
    )
    by_currency: dict[str, list[CategoryTotal]] = {}
    for row in rows:
        key = row["_id"]
        by_currency.setdefault(key["currency"], []).append(CategoryTotal(category=key["category"], total=row["total"]))
    return [
        CurrencyTotal(
            currency=currency,
            total=sum((c.total for c in cats), Decimal(0)),
            by_category=sorted(cats, key=lambda c: c.total, reverse=True),
        )
        for currency, cats in sorted(by_currency.items())
    ]
```

Replace `async def month_budgets` with:

```python
async def month_budgets(ctx: AppContext, month: str, today: date | None) -> list[CurrencyBudget]:
    """currency_budgets over the user's data, fund expenses left out (spec §4.5, ruling 6): the ring, the bars, the
    pace and last month's suggestion are all the budget's figures."""
    keys = [r.key for r in await user_categories(ctx)]
    return currency_budgets(
        month,
        keys,
        await totals(ctx, month, budgeted=True),
        await totals(ctx, previous_month(month), budgeted=True),
        await versions(ctx),
        today,
    )
```

In `apps/expenses/service/api.py` `read_month`, change `budgets=await month_budgets(ctx, month, today, current, previous),` to `budgets=await month_budgets(ctx, month, today),`.

- [ ] **Step 4: The trigger**

In `apps/expenses/service/triggers.py` `budget_events`, replace these two lines:

```python
    # previous=[]: suggestions are for the editor, not for pushes.
    budgets = currency_budgets(month, [r.key for r in rows], await totals(ctx, month), [], budget_versions, today)
```

with:

```python
    # previous=[]: suggestions are for the editor, not for pushes. A fund's expenses are no budget's (spec §4.5).
    spent = await totals(ctx, month, budgeted=True)
    budgets = currency_budgets(month, [r.key for r in rows], spent, [], budget_versions, today)
```

In `_week`, add this line as the first line of the body, under its docstring:

```python
    # Fund expenses included: the week's spending is a total, not a budget figure (ruling 6).
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS. The budget, trigger and tool tests that predate this task are unchanged, because none of them has a fund expense.
Then run ruff check and ruff format check on `apps/expenses`. Expected: clean.

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/models.py apps/expenses/service/ledger.py apps/expenses/service/api.py apps/expenses/service/triggers.py apps/expenses/service/tools.py apps/expenses/tests/test_expenses_fund_spend.py apps/expenses/tests/test_expenses_triggers.py
git diff --cached --stat
git commit -m "feat(expenses): the budget leaves the expenses a fund paid for out

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 3: Server — a fund's progress counts what it paid for, and `GoalOut.spent`

**Files:**
- Modify: `apps/expenses/service/models.py` (`GoalOut.spent`), `apps/expenses/service/goals.py`, `apps/expenses/service/tools.py` (the goal tools pass the sums)
- Test: `apps/expenses/tests/test_expenses_goals.py` (call sites, shapes, one new maths test), `apps/expenses/tests/test_expenses_fund_spend.py` (append)

**Interfaces:**
- Consumes: Task 1's `Expense.fund`; `budgets.plain_amount`.
- Produces (Tasks 4–5 rely on these):
  - `models.GoalOut.spent: Money`, required and declared last.
  - `goals.fund_sums(ctx) -> dict[tuple[str, str], Decimal]`, keyed by (goal id, currency).
  - `goals.spent_of(goal, sums) -> Decimal`.
  - `goals.progress(goal, account, spent: Decimal) -> Decimal`.
  - `goals.to_goal_out(row, accounts, today, sums) -> GoalOut`.
  - `goals.order_goals(rows, accounts, sums) -> list`.
  - `goals.goals_out` and `goals.goal_out` read the sums themselves.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_goals.py`, update the existing call sites to the new signatures. Each is a pure addition of the last argument:

| line (approx.) | old | new |
|---|---|---|
| 72 | `g.progress(unlinked, g.resolve_account(unlinked, [vcb]))` | `g.progress(unlinked, g.resolve_account(unlinked, [vcb]), Decimal(0))` |
| 73 | `g.progress(linked, g.resolve_account(linked, [vcb]))` | `g.progress(linked, g.resolve_account(linked, [vcb]), Decimal(0))` |
| 74, 95, 99 | `g.to_goal_out(linked, [vcb], TODAY)` | `g.to_goal_out(linked, [vcb], TODAY, {})` |
| 83 | `g.to_goal_out(linked, held, TODAY)` | `g.to_goal_out(linked, held, TODAY, {})` |
| 143 | `goals().order_goals(rows, held)` | `goals().order_goals(rows, held, {})` |
| 145 | `goals().order_goals(rows, [])` | `goals().order_goals(rows, [], {})` |
| 242, 297, 301 | `g.to_goal_out(row, await accounts().user_accounts(c), TODAY)` | `g.to_goal_out(row, await accounts().user_accounts(c), TODAY, {})` |

In `test_creating_a_fund_answers_the_whole_goal_with_its_derived_figures`, add `"spent": "0",` after `"overdue_months": None,` in the expected dict.

In `test_the_goal_models_keep_one_schema_each_and_require_every_field`, change the `derived` line to:

```python
    derived = {"id", "account_name", "progress", "ratio", "reached", "pace", "overdue_months", "spent"}
```

Then add after `test_open_goals_come_soonest_due_first_then_reached_ones_newest_first`:

```python
async def test_a_funds_spending_comes_off_its_contributions_but_never_off_a_linked_balance(expenses_client):
    g = goals()
    vcb = acct()
    unlinked = stub(moves=("2000000",))
    linked = stub(moves=("2000000",), account_id="a" * 24, created=2)
    dated = stub(moves=("2000000",), due=date(2027, 2, 6), created=3)
    sums = {
        (unlinked.id, "VND"): Decimal(2500000),
        # Another currency's spending is never this goal's (ruling 5).
        (unlinked.id, "USD"): Decimal(7),
        (linked.id, "VND"): Decimal(1000),
        (dated.id, "VND"): Decimal(2500000),
    }
    out = g.to_goal_out(unlinked, [vcb], TODAY, sums)
    # Σ contributions less what it paid for, and below 0 is allowed; the bar then reads empty.
    assert (out.spent, out.progress, str(out.ratio), out.reached) == (
        Decimal(2500000),
        Decimal(-500000),
        "0.0000",
        False,
    )
    # A dated one saves the whole gap: 10,500,000 over October to February.
    assert g.to_goal_out(dated, [vcb], TODAY, sums).pace.per_month == Decimal(2100000)
    # Linked: the account's balance, which the user updates by hand; what it paid for is reported, not taken off.
    out = g.to_goal_out(linked, [vcb], TODAY, sums)
    assert (out.spent, out.progress) == (Decimal(1000), Decimal(3000000))
    assert g.to_goal_out(stub(created=4), [], TODAY, sums).spent == Decimal(0)
    # Order follows the progress after spending: 2,000,000 put in and 2,500,000 spent is not reached at 1,000,000.
    small = stub(target="1000000", moves=("2000000",), created=5)
    spent = {(small.id, "VND"): Decimal(2500000)}
    assert [r.name for r in g.order_goals([small], [], {})] == ["Tết"]
    assert g.to_goal_out(small, [], TODAY, {}).reached is True
    assert g.to_goal_out(small, [], TODAY, spent).reached is False
```

Append to `apps/expenses/tests/test_expenses_fund_spend.py`:

```python
def contribution(amount: str) -> dict:
    return {"amount": amount, "date": utc_today().isoformat(), "note": None}


async def test_a_funds_progress_is_what_went_in_less_what_it_paid_for(expenses_client):
    tet = await fund(expenses_client, contributions=[contribution("2000000")])
    await log(expenses_client, fund=tet["id"])
    goal = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (goal["progress"], goal["spent"], goal["ratio"]) == ("500000", "1500000", "0.0500")
    second = await log(expenses_client, fund=tet["id"], amount="1000000", title="Mứt")
    goal = (await expenses_client.get(GOALS)).json()["goals"][0]
    # Spending is never checked against what the fund holds (spec §1.1): below 0 is allowed.
    assert (goal["progress"], goal["spent"], goal["ratio"]) == ("-500000", "2500000", "0.0000")
    # Derived, not mirrored (Q16): deleting the expense needs no sync, and neither does its Undo.
    gone = (await expenses_client.delete(f"{EXPENSES}/{second['id']}")).json()
    assert (await expenses_client.get(GOALS)).json()["goals"][0]["progress"] == "500000"
    assert (await expenses_client.post(f"{EXPENSES}/{second['id']}/restore", json=gone)).status_code == 200
    assert (await expenses_client.get(GOALS)).json()["goals"][0]["progress"] == "-500000"
    # A write's answer counts it too.
    put = await expenses_client.put(f"{GOALS}/{tet['id']}", json={k: tet[k] for k in GOAL_FIELDS})
    assert (put.json()["spent"], put.json()["progress"]) == ("2500000", "-500000")


GOAL_FIELDS = ("name", "emoji", "currency", "target", "due", "account_id", "contributions")


async def test_a_linked_fund_reads_its_balance_and_still_says_what_it_paid_for(expenses_client):
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "3000000",
        "as_of": utc_today().isoformat(),
    }
    vcb = (await expenses_client.post(ACCOUNTS, json=account)).json()
    tet = await fund(expenses_client, account_id=vcb["id"])
    await log(expenses_client, fund=tet["id"])
    goal = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (goal["account_id"], goal["progress"], goal["spent"]) == (vcb["id"], "3000000", "1500000")
```

- [ ] **Step 2: Run them to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_goals.py apps/expenses/tests/test_expenses_fund_spend.py -q -p no:cacheprovider`
Expected: FAIL. `progress()` and `to_goal_out()` take no extra argument yet (a TypeError), and the REST tests fail on `goal["spent"]` (a KeyError).

- [ ] **Step 3: `GoalOut.spent`**

In `apps/expenses/service/models.py` `class GoalOut`, after `overdue_months: int | None`, add:

```python
    # Σ the amounts of the expenses paid from it, in its own currency (spec §4.5, ruling 5): derived, so a restore
    # recomputes it. Required: GoalOut is inside GoalDeleted, a request body.
    spent: Money
```

- [ ] **Step 4: The maths**

In `apps/expenses/service/goals.py`, add `Expense` to the `from .models import (...)` list. Replace `progress` with:

```python
def progress(goal, account, spent: Decimal) -> Decimal:
    """Spec §2: a resolved account's balance, else Σ contributions less what the fund paid for (plan 2), which may take
    it below 0. A linked fund's balance is the user's to update, so what it paid for is not taken off again (ruling 4).
    """
    return account.balance if account is not None else plain_amount(contributed(goal) - spent)


def spent_of(goal, sums: dict) -> Decimal:
    """What the goal paid for: its expenses in its own currency (ruling 5). `sums` is fund_sums'."""
    return sums.get((str(goal.id), goal.currency), Decimal(0))
```

Replace `to_goal_out` with:

```python
def to_goal_out(row, accounts: list, today: date, sums: dict) -> GoalOut:
    account = resolve_account(row, accounts)
    spent = spent_of(row, sums)
    have = progress(row, account, spent)
    return GoalOut(
        id=str(row.id),
        name=row.name,
        emoji=row.emoji,
        currency=row.currency,
        target=row.target,
        due=row.due,
        account_id=None if account is None else str(account.id),
        account_name=None if account is None else account.name,
        contributions=row.contributions,
        progress=have,
        ratio=ratio(have, row.target),
        reached=is_reached(have, row.target),
        pace=pace(row.target, have, row.due, today),
        overdue_months=overdue_months(row.target, have, row.due, today),
        spent=spent,
    )
```

After `async def user_goals` and Task 1's helpers, add:

```python
async def fund_sums(ctx: AppContext) -> dict[tuple[str, str], Decimal]:
    """Σ the user's fund expenses by (goal id, currency) (spec §2, §4.5): one $group over the rows that carry a fund,
    exact over Decimal128 on Mongo 4.4. ponytail: no index on `fund` (ruling 17); the (user_id, …) prefix bounds the
    scan to one user's expenses."""
    rows = (
        await ctx.repo(Expense)
        .find(Expense.fund != None)  # noqa: E711
        .aggregate([{"$group": {"_id": {"fund": "$fund", "currency": "$currency"}, "total": {"$sum": "$amount"}}}])
        .to_list()
    )
    return {(r["_id"]["fund"], r["_id"]["currency"]): plain_amount(Decimal(str(r["total"]))) for r in rows}
```

Replace `order_goals`, `goals_out` and `goal_out` with:

```python
def order_goals(rows: list, accounts: list, sums: dict) -> list:
    """Spec §2's orders: open goals by due date, soonest first and undated last, ties oldest first; then reached ones,
    newest first. Reached is read after spending (`sums`)."""
    reached = {
        str(r.id) for r in rows if is_reached(progress(r, resolve_account(r, accounts), spent_of(r, sums)), r.target)
    }
    open_ = sorted(
        (r for r in rows if str(r.id) not in reached),
        key=lambda r: (r.due is None, r.due or date.max, r.created_at, str(r.id)),
    )
    done = sorted((r for r in rows if str(r.id) in reached), key=lambda r: (r.created_at, str(r.id)), reverse=True)
    return open_ + done


async def goals_out(ctx: AppContext, today: date) -> GoalsOut:
    """GET /goals (spec §3): every goal in §2's order, and every asset account for the sheet's link picker."""
    accounts = await user_accounts(ctx)
    sums = await fund_sums(ctx)
    rows = order_goals(await user_goals(ctx), accounts, sums)
    return GoalsOut(
        goals=[to_goal_out(r, accounts, today, sums) for r in rows],
        accounts=[to_account_out(a) for a in accounts if a.kind == "asset"],
    )


async def goal_out(ctx: AppContext, row: ExpenseGoal) -> GoalOut:
    """One goal after a REST write, its pace dated by the server's UTC day (deviation 3): the clients reload the list
    with their own day."""
    return to_goal_out(row, await user_accounts(ctx), datetime.now(UTC).date(), await fund_sums(ctx))
```

`delete_goal` builds its answer through `goal_out`, so a deleted goal's `GoalDeleted.goal.spent` is its spending at the time. `restore_goal` builds `GoalIn` from the body's fields and never reads `spent`.

- [ ] **Step 5: The goal tools**

In `apps/expenses/service/tools.py`, add `fund_sums` to the `from .goals import (...)` list. Replace `_goal_now` with:

```python
async def _goal_now(ctx: AppContext, row) -> GoalOut:
    # The tools date a pace by the user's local day (deviation 3); a read needs no zone.
    return to_goal_out(row, await user_accounts(ctx), _net_today(ctx), await fund_sums(ctx))
```

In `expenses_goal_add`, replace:

```python
    if len(found) != 1:
        listed = order_goals(found or rows, accounts)
        return {
            "error": "ambiguous_goal" if found else "unknown_goal",
            "goals": [_goal_row(to_goal_out(r, accounts, today)) for r in listed],
        }
```

with:

```python
    if len(found) != 1:
        sums = await fund_sums(ctx)
        listed = order_goals(found or rows, accounts, sums)
        return {
            "error": "ambiguous_goal" if found else "unknown_goal",
            "goals": [_goal_row(to_goal_out(r, accounts, today, sums)) for r in listed],
        }
```

`_goal_row` is unchanged (ruling 12).

- [ ] **Step 6: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS. Then run ruff check and ruff format check on `apps/expenses`. Expected: clean.

- [ ] **Step 7: Commit**

```bash
git add apps/expenses/service/models.py apps/expenses/service/goals.py apps/expenses/service/tools.py apps/expenses/tests/test_expenses_goals.py apps/expenses/tests/test_expenses_fund_spend.py
git diff --cached --stat
git commit -m "feat(expenses): a fund's progress counts what it paid for, and says how much

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 4: Chat — `expenses.log(fund=…)`, the card of a fund expense, and the routing eval's spending cases

**Files:**
- Modify: `apps/expenses/service/tools.py`, `tools/evals/tool_routing.py`
- Test: `apps/expenses/tests/test_expenses_tools.py` (append; one assertion changed)

**Interfaces:**
- Consumes: Task 1's `check_expense_fund`, `fund_names`, `Expense.fund`; Task 2's `totals(…, budgeted=…)`; Task 3's goals; `goals.find_goals(rows, text)`, `goals.user_goals(ctx)`.
- Produces:
  - `expenses.log(…, fund: GoalName | None = None)`. Its answer has `fund` and `fund_name`. Its errors are `unknown_fund` and `ambiguous_fund` with `funds: [{id, name, currency}]`.
  - `expenses.update` answers `bad_fund` for a currency its fund is not in.
  - The routing eval's cases `vi-fund/chi-tu-quy` and `vi-fund/chi-control`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_tools.py` `test_the_fund_tools_own_the_saving_sentences`, replace the line

```python
    assert "Money put into or taken out of a fund is not an expense; use expenses.goal_add." in log
```

with:

```python
    assert "Money put into a fund or taken back out of it is not an expense; use expenses.goal_add." in log
    assert "Money spent from a fund is an expense: log it with fund." in log
    assert '"mua do Tet 1tr5 tu quy Tet"' in log and "unknown_fund" in log and "ambiguous_fund" in log
    assert "Spending money from a fund is not taking it out" in add
    log_schema = t.expenses_log.__tool__.params_schema
    assert "fund" in log_schema["properties"] and "fund" not in log_schema["required"]
```

Append to the end of the file:

```python
async def test_log_pays_from_a_fund_by_name_and_its_card_reads_the_category_without_a_limit(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = await _fund(c, "Tết")
    day = date(2026, 10, 5)

    def shown(out: dict) -> tuple[str, str]:
        params = out["display"]["params"]
        return params["monthTotal"], params["monthLimit"]

    out = await t.expenses_log(c, Decimal("1500000"), "Đồ Tết", "shopping", "VND", "VND", day, fund="quỹ tết")
    assert (out["fund"], out["fund_name"]) == (tet["id"], "Tết")
    # Outside the budget: no limit line, and the category's whole month (ruling 7).
    assert shown(out) == ("1500000", "")
    # No budget yet: the category's whole month, the fund's included, as the list shows it, and no limit line.
    plain = await t.expenses_log(c, Decimal("200000"), "Áo", "shopping", "VND", "VND", day)
    assert shown(plain) == ("1700000", "")
    assert (plain["fund"], plain["fund_name"]) == (None, None)
    # With a limit to read it against, the budget's figure, the fund's left out.
    await budgets_module().write_limits(c, "VND", "2026-10", {"shopping": Decimal("1000000")})
    other = await t.expenses_log(c, Decimal("100000"), "Tất", "shopping", "VND", "VND", day)
    assert shown(other) == ("300000", "1000000")
    # The fund paid for it: nothing was put in, so its progress is below 0 (spec §2).
    assert (await t.expenses_goals(c))["goals"][0]["progress"] == "-1500000"


async def test_log_with_an_unknown_or_ambiguous_fund_logs_nothing_and_lists_the_funds(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _fund(c, "Tết")
    second = await _fund(c, "Tết", target="5000000")
    trip = await t.expenses_goal_create(c, "Trip", Decimal("500"), currency="USD", currency_evidence="USD")
    day = date(2026, 10, 5)
    unknown = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", "VND", day, fund="Laptop")
    # Only the funds in the expense's currency are offered: Trip is USD.
    assert unknown["error"] == "unknown_fund"
    assert [f["id"] for f in unknown["funds"]] == [first["id"], second["id"]]
    two = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", "VND", day, fund="Tết")
    assert two["error"] == "ambiguous_fund" and {f["id"] for f in two["funds"]} == {first["id"], second["id"]}
    usd = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", "VND", day, fund=trip["id"])
    assert usd["error"] == "unknown_fund"
    assert await t.expenses_list(c, month="2026-10") == []
    by_id = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", "VND", day, fund=second["id"])
    assert by_id["fund"] == second["id"]


async def test_update_refuses_a_currency_the_expenses_fund_is_not_in(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await _fund(c, "Tết")
    out = await t.expenses_log(c, Decimal("1500000"), "Đồ Tết", "shopping", "VND", "VND", date(2026, 10, 5), fund="Tết")
    assert await t.expenses_update(c, out["id"], currency="USD") == {"error": "bad_fund"}
    # The rest of an edit leaves the fund alone.
    edited = await t.expenses_update(c, out["id"], title="Bánh chưng")
    assert (edited["title"], edited["currency"], edited["fund"]) == ("Bánh chưng", "VND", out["fund"])
```

- [ ] **Step 2: Run them to verify they fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`
Expected: FAIL. `expenses_log` has no `fund` (a TypeError), the description lacks the new sentences, and `update` changes the currency.

- [ ] **Step 3: The tool**

In `apps/expenses/service/tools.py`, extend the goals import with `check_expense_fund` (beside Task 1's `fund_names` and Task 3's `fund_sums`). Replace `_NOT_A_FUND` with:

```python
_NOT_A_FUND = (
    " Money put into a fund or taken back out of it is not an expense; use expenses.goal_add. Money spent from a fund"
    " is an expense: log it with fund."
)
_FUND = (
    " fund is the fund the user paid it from, only when they said so (\"mua do Tet 1tr5 tu quy Tet\", \"paid for it"
    " from the trip fund\"): its name or its id from expenses.goals. Leave it out otherwise -- never guess one. Such an"
    " expense stays out of the month's budget. The result unknown_fund lists the user's funds in that currency and"
    " logs nothing: ask which one they meant, or whether to log it without a fund. The result ambiguous_fund lists the"
    " matches with their ids: ask which one, then call again with its id."
)
_KEEPS_FUND = (
    " An expense paid from a fund keeps it; the result bad_fund means that fund is in another currency, so the"
    " currency stays."
)
```

At the end of `_GOAL_ADD`'s text, before its closing parenthesis, add the line:

```python
    " Spending money from a fund is not taking it out: log the expense with expenses.log and its fund."
```

Replace `_card` with:

```python
async def _card(ctx: AppContext, expense: Expense, event: str, category: ExpenseCategory | None) -> dict:
    # Plugin-owned keys, read only by Expenses' own ChatCard (apps/expenses/ui). Data and
    # codes, never prose: the client words "This month on food" in the user's language.
    # A fund's expense is outside the budget (spec §4.5, ruling 7): its card has no limit line.
    month = month_of(expense.spent_on)
    from_fund = expense.fund is not None
    limits = None if from_fund else active_limits(await versions(ctx, expense.currency), expense.currency, month)
    # The budget's figure against the limit; without a limit, the category's whole month, as the list shows it.
    month_total = next(
        (
            cat.total
            for cur in await totals(ctx, month, budgeted=limits is not None)
            if cur.currency == expense.currency
            for cat in cur.by_category
            if cat.category == expense.category
        ),
        expense.amount,
    )
    return {
        "app_id": "expenses",
        "title": expense.title,
        "params": {
            "expenseId": str(expense.id),
            "amount": f"{expense.amount:f}",
            "currency": expense.currency,
            "category": expense.category,
            "categoryName": (category.name if category else None) or "",
            "categoryEmoji": (category.emoji if category else None) or "",
            "spentOn": expense.spent_on.isoformat(),
            "monthTotal": f"{month_total:f}",
            "monthLimit": "" if limits is None else f"{limits.get(expense.category, Decimal(0)):f}",
            "event": event,
        },
    }


async def _fund_of(ctx: AppContext, text: str, currency: str) -> str | dict:
    """expenses.log's fund (spec §5.1, ruling 11): matched as expenses.goal_add matches a goal, among the user's funds
    in the expense's currency. Answers its id, or the error with the funds to ask about."""
    mine = [r for r in await user_goals(ctx) if r.currency == currency]
    found = find_goals(mine, text)
    if len(found) == 1:
        return str(found[0].id)
    return {
        "error": "ambiguous_fund" if found else "unknown_fund",
        "funds": [{"id": str(r.id), "name": r.name, "currency": r.currency} for r in found or mine],
    }
```

Replace the `@tool("expenses.log", …)` decorator and `expenses_log` with:

```python
@tool(
    "expenses.log",
    'Log one expense the user made. amount is a decimal string such as "14.50".'
    + _CURRENCY
    + _DAY
    + _CATEGORY
    + _FUND
    + _NOT_A_BALANCE
    + _NOT_A_LOAN
    + _NOT_A_FUND,
)
async def expenses_log(
    ctx: AppContext,
    amount: Amount,
    title: ExpenseTitle,
    category: CategoryRef,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    spent_on: date | None = None,
    fund: GoalName | None = None,
) -> dict:
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    currency, named = picked
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    day = spent_on or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    paid_from = None
    if fund is not None:
        paid_from = await _fund_of(ctx, fund, currency)
        if isinstance(paid_from, dict):
            return paid_from
    expense = await ctx.repo(Expense).insert(
        amount=amount, currency=currency, title=title, category=row.key, spent_on=day, fund=paid_from
    )
    out = _row(expense, await fund_names(ctx))
    if not named:
        out["currency_assumed"] = True
    out["display"] = await _card(ctx, expense, "logged", row)
    return out
```

Replace the `@tool("expenses.update", …)` decorator and `expenses_update` with:

```python
@tool(
    "expenses.update",
    "Change an expense by its id (from expenses.list): any of amount, currency, title, category, spent_on."
    " Leave out what stays the same." + _CATEGORY + _KEEPS_FUND,
)
async def expenses_update(
    ctx: AppContext,
    expense_id: str,
    amount: Amount | None = None,
    currency: Currency | None = None,
    title: ExpenseTitle | None = None,
    category: CategoryRef | None = None,
    spent_on: date | None = None,
) -> dict:
    if spent_on is not None and _is_future(ctx, spent_on):
        return {"error": "future_date"}
    if category is not None:
        row, missing = await _resolve(ctx, category)
        if missing:
            return missing
        category = row.key
    repo = ctx.repo(Expense)
    if currency is not None:
        # Its fund must be in the new currency (spec §1.2, ruling 3): the same check as the PATCH.
        before = await repo.get(expense_id)
        if before is None:
            return {"error": "not_found"}
        try:
            await check_expense_fund(ctx, before, before.fund, currency)
        except AppError as e:
            return _error(e)
    given = {"amount": amount, "currency": currency, "title": title, "category": category, "spent_on": spent_on}
    fields = {k: v for k, v in given.items() if v is not None}
    expense = await repo.update(expense_id, to_mongo(fields)) if fields else await repo.get(expense_id)
    if expense is None:
        return {"error": "not_found"}
    out = _row(expense, await fund_names(ctx))
    out["display"] = await _card(ctx, expense, "updated", find_category(await user_categories(ctx), expense.category))
    return out
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`
Expected: PASS. `test_log_writes_and_returns_a_card_with_the_month_category_total` still reads `"monthTotal": "26.50"`, because no fund expense is involved.

- [ ] **Step 5: The routing eval's spending cases**

In `tools/evals/tool_routing.py`:

Change the module docstring's first sentence to:

```python
"""LIVE eval: does a balance go to expenses.balance_set, a loan to expenses.lend or expenses.repay, money into or out
of a fund to expenses.goal_add, and money spent from a fund to expenses.log with its fund, never the other way round?
```

In `class State`, after `funds: list[Fund]`, add:

```python
    # The fund each added expense was paid from, by the fund's name, in `added`'s order; None for no fund.
    added_from: list[str | None]
```

After `def new_fund`, add:

```python
    def spent_from(self, amount: str, fund: str | None) -> bool:
        """Exactly one VND expense of `amount`, paid from the seeded fund `fund` (None: from no fund); no fund, account
        or loan was added or moved, and no money went into or out of a fund."""
        return (
            self.only_added(amount, "VND")
            and self.added_from == [fund]
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded()
        )
```

At the end of `CASES`, before its closing `]`, add:

```python
    # Spending from a fund (plan 2): an expense with its fund, never money taken out of the fund. The control names
    # no fund and must log none.
    Case(
        "vi-fund/chi-tu-quy",
        "mua do Tet 1tr5 tu quy Tet",
        "expenses.log",
        ("expenses.goal_add", "expenses.balance_set", "expenses.goal_create"),
        lambda s: s.spent_from("1500000", "Tết"),
    ),
    Case(
        "vi-fund/chi-control",
        "mua do Tet 1tr5",
        "expenses.log",
        ("expenses.goal_add", "expenses.balance_set", "expenses.goal_create"),
        lambda s: s.spent_from("1500000", None),
    ),
```

In `_state`, replace everything from `funds = [` to the `return State(...)` line with:

```python
    goal_rows = await db["expenses.goals"].find({"user_id": user_id}).sort("created_at", 1).to_list(None)
    funds = [
        Fund(
            r["name"],
            _decimal(r["target"]),
            sum((_decimal(p["amount"]) for p in r.get("contributions", [])), Decimal(0)),
            r.get("account_id") is not None,
        )
        for r in goal_rows
    ]
    names = {str(r["_id"]): r["name"] for r in goal_rows}
    # "?" for a fund id no goal has: never a seeded name, so the check fails.
    added_from = [
        names.get(e["fund"], "?") if e.get("fund") else None for e in expenses if str(e["_id"]) != seeded_expense
    ]
    return State({r["name"]: r["balance"].to_decimal() for r in rows}, added, len(rows), loans, funds, added_from)
```

Run: `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, then `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`. Expected: clean. The eval itself runs in Task 8, frugally.

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py tools/evals/tool_routing.py
git diff --cached --stat
git commit -m "feat(expenses): chat logs an expense from a fund

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 5: Clients' data layer — codegen, the draft's fund, the month's funds, the quiet reload and `spentShown` on both clients

**Files:**
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/*` (adds `FundOption.kt`; changes `ExpenseIn.kt`, `ExpenseUpdate.kt`, `ExpenseOut.kt`, `ExpenseMonth.kt`, `GoalOut.kt`, `CurrencyBudget.kt`), `web/src/generated/api.d.ts`
- Modify (Android): `ExpenseEditor.kt` (the draft only, no UI), `ExpenseFormat.kt`, `ExpensesViewModel.kt`, `ExpensesApi.kt`, `GoalLogic.kt`, `FundsView.kt` (previews' `GoalOut`)
- Modify (web): `web/src/apps/expenses/expensesApi.ts`, `expensesLogic.ts`, `ExpensesController.ts`
- Test (Android): `ExpenseEditorTest.kt`, `ExpensesViewModelTest.kt`, `GoalLogicTest.kt` (new tests), plus the fixtures listed in Step 3
- Test (web): `expensesLogic.test.ts`, `ExpensesController.test.ts` (new tests), plus the fixtures listed in Step 8

**Interfaces:**
- Consumes: Tasks 1–3's wire shapes.
- Produces (Tasks 6–7 rely on these exact names):
  - Generated Kotlin:
    - `FundOption(id: String, name: String, emoji: String?, currency: String)`;
    - `ExpenseIn(amount, currency, title, category, spentOn, fund: String?)`, with no default on `fund`;
    - `ExpenseUpdate(fund: String?, amount: String? = null, currency: String? = null, title: String? = null, category: String? = null, spentOn: String? = null)`, with `fund` first because it is required. Always call it with named arguments;
    - `ExpenseOut(…, createdAt, fund: String? = null, fundName: String? = null)`;
    - `ExpenseMonth(…, budgets, funds: List<FundOption>? = null)`;
    - `GoalOut(…, overdueMonths, spent: String)`;
    - `CurrencyBudget(…, suggested, previousSpent: Map<String, String>? = null)` (TS `previous_spent?: { [key: string]: string } | null`). It is defaulted, so every positional `CurrencyBudget` fixture stands as it is; Tasks 6 and 7 read it.
  - Kotlin:
    - `ExpenseDraft(amount, currency, title, category, day, fund: String? = null)`, with `toInput()`/`toUpdate()` carrying `fund`, `ExpenseDraft.of(e, categories)` taking `e.fund`, and `withCurrency(code, funds): ExpenseDraft`;
    - `fundsIn(funds: List<FundOption>, currency: String): List<FundOption>`;
    - `ExpensesContent.funds: List<FundOption> = emptyList()`;
    - `ExpensesViewModel.open()`;
    - `spentShown(goal: GoalOut?): String?`;
    - `EXPENSES_MESSAGES["expenses_bad_fund"]`.
  - Web:
    - type `FundOption`;
    - `ExpenseDraft.fund?: string | null`, with `draftToInput`/`draftToUpdate`/`draftOf`/`expenseToInput` carrying it;
    - `fundsIn(funds, currency)`, `draftWithCurrency(d, code, funds)` and `spentShown(goal)`;
    - `ExpensesContent.funds: FundOption[]`;
    - `ExpensesController.open()`;
    - `EXPENSES_MESSAGES.expenses_bad_fund`.

- [ ] **Step 1: Codegen**

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. If `web/src/generated/tokens.css` shows as modified, run `git checkout -- web/src/generated/tokens.css`.
Expected:
- `git diff --stat -- apps/expenses/ui/src/main/kotlin/generated web/src/generated` lists `FundOption.kt` as new, and the six changed models. `CurrencyBudget.kt` gains `previousSpent: Map<String, String>? = null` after `suggested`.
- Open `ExpenseIn.kt` and `ExpenseUpdate.kt`: `fund` is `kotlin.String?` with **no** `= null`, because ruling 1 made it required. If it has a default, `_fund_always_sent` did not reach the schema; fix Task 1, not the generated file.
- In `api.d.ts`, `ExpenseUpdate` has `fund: string | null;` (no `?`), `ExpenseOut` has `fund?: string | null; fund_name?: string | null;`, and `CurrencyBudget` has `previous_spent?: { [key: string]: string } | null;`.

- [ ] **Step 2: Write the failing Android tests**

Append to `apps/expenses/ui/src/test/kotlin/ExpenseEditorTest.kt` (add `import com.superin.apps.expenses.generated.FundOption`):

```kotlin
    @Test
    fun `an edit sends its fund, null included, and opens on the expense's own`() {
        val cats = listOf(CategoryOut("food", null, null, true))
        val lunch = ExpenseOut("e1", "14.50", "USD", "Lunch", "food", "2026-10-05", "2026-10-05T12:00:00Z")
        val fromTet = ExpenseDraft.of(lunch.copy(fund = "g1", fundName = "Tết"), cats)
        assertEquals("g1", fromTet.fund)
        assertEquals("g1", fromTet.toUpdate().fund)
        assertEquals("g1", fromTet.toInput().fund)
        // A null is sent too: it is what clears a fund (spec §1.2).
        val none = ExpenseDraft.of(lunch, cats)
        assertNull(none.fund)
        assertNull(none.toUpdate().fund)
    }

    @Test
    fun `another currency drops a fund that is not in it, and the funds offered are the expense's currency's`() {
        val funds = listOf(FundOption("g1", "Tết", "🧧", "VND"), FundOption("g2", "Trip", null, "USD"))
        assertEquals(listOf("g1"), fundsIn(funds, "VND").map { it.id })
        val draft = ExpenseDraft("1500000", "VND", "Đồ Tết", "shopping", day, fund = "g1")
        assertNull(draft.withCurrency("USD", funds).fund)
        assertEquals("USD", draft.withCurrency("USD", funds).currency)
        assertEquals("g1", draft.withCurrency("VND", funds).fund)
        // A fund deleted since stays until the currency changes: the server keeps it, and so does the draft.
        val gone = draft.copy(fund = "g9")
        assertEquals("g9", gone.withCurrency("VND", funds).fund)
        assertNull(gone.withCurrency("USD", funds).fund)
    }
```

Append to `apps/expenses/ui/src/test/kotlin/ExpensesViewModelTest.kt` (add `import com.superin.apps.expenses.generated.FundOption`):

```kotlin
    @Test
    fun `the month carries the user's funds, none from an older server`() = runTest(dispatcher) {
        val funds = """[{"id":"g1","name":"Tết","emoji":"🧧","currency":"VND"}]"""
        val withFunds = month(emptyList()).dropLast(1) + ""","funds":$funds}"""
        val vm = vmOver(Server(mapOf("2026-10" to withFunds)))
        vm.refresh()
        idle()
        assertEquals(listOf(FundOption("g1", "Tết", "🧧", "VND")), content(vm).funds)

        // A server from before plan 2 sends no `funds`.
        val older = vmOver(Server())
        older.refresh()
        idle()
        assertTrue(content(older).funds.isEmpty())
    }

    @Test
    fun `a return to Spending reloads quietly, and nothing before the first load`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        // Before the first load, which the Route starts, open() asks for nothing.
        vm.open()
        idle()
        assertTrue(server.gets.isEmpty())
        vm.refresh()
        idle()

        vm.open()
        // Quiet: the month stands, without the refresh indicator; a second open while that load runs is dropped.
        assertFalse(data(vm).refreshing)
        vm.open()
        idle()

        assertEquals(2, server.gets.size)
    }

    @Test
    fun `an edit always sends fund, null included`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()
        val lunch = ExpenseDraft("14", "USD", "Lunch", "food", LocalDate.of(2026, 10, 5))

        vm.update("e1", lunch.toUpdate())
        idle()
        vm.update("e1", lunch.copy(fund = "g1").toUpdate())
        idle()

        // An omitted fund is kept by the server (spec §1.2): only a sent null clears it.
        val patches = server.log.filter { it.startsWith("PATCH") }
        assertTrue(patches[0], patches[0].contains(""""fund":null"""))
        assertTrue(patches[1], patches[1].contains(""""fund":"g1""""))
    }

    @Test
    fun `a restore sends the deleted row's fund back`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.refresh()
        idle()
        val tet = ExpenseOut(
            "e9",
            "1500000",
            "VND",
            "Đồ Tết",
            "shopping",
            "2026-10-05",
            "2026-10-05T00:00:00Z",
            fund = "g1",
            fundName = "Tết",
        )

        vm.restore(tet)
        idle()

        val restore = server.log.single { it.startsWith("POST $EXPENSES/e9/restore") }
        assertTrue(restore, restore.contains(""""fund":"g1""""))
        assertFalse(restore, restore.contains("fund_name"))
    }

    @Test
    fun `a fund that cannot pay for the expense carries its own message`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(month(listOf(row("1", "14.00"))), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_bad_fund","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = ExpensesViewModel(ExpensesApi(http), clock)
        vm.refresh()
        idle()

        vm.update("1", ExpenseUpdate(fund = "g1"))
        idle()

        assertEquals(UserMessage(R.string.expenses_bad_fund), data(vm).error)
    }
```

Append to `apps/expenses/ui/src/test/kotlin/GoalLogicTest.kt`:

```kotlin
    @Test
    fun `the spent line shows only what a fund has paid for`() {
        assertEquals("1500000", spentShown(tet().copy(spent = "1500000")))
        assertNull(spentShown(tet()))
        assertNull(spentShown(tet().copy(spent = "0.00")))
        assertNull(spentShown(null))
    }
```

- [ ] **Step 3: Bring the existing Android fixtures to the new shapes**

The generated changes break these, and each must be fixed as shown. Never reorder the arguments to make a shifted call compile.
- `ExpensesScreenTest.kt`:
  - In `tapping a row opens the editor filled with that expense, and Save calls onUpdate with the edited fields`, the positional `ExpenseUpdate("14.50", "USD", "Team lunch", "food", "2026-10-05")` would now compile with every value one field off. Make it named: `ExpenseUpdate(fund = null, amount = "14.50", currency = "USD", title = "Team lunch", category = "food", spentOn = "2026-10-05")`. Split it across lines to stay ≤ 120 columns.
  - `ExpenseIn("14", "USD", "Lunch", "food", "2026-10-05")` becomes `ExpenseIn("14", "USD", "Lunch", "food", "2026-10-05", fund = null)`.
  - The four `GoalOut(` fixtures `TRIP`, `LAPTOP`, `RAINY` and `TET` each gain a last argument `"0",` after their overdue-months argument.
- `ExpensesViewModelTest.kt`: the three `ExpenseIn(…, "2026-10-05")` calls gain `, fund = null`. `ExpenseUpdate(title = "New")` becomes `ExpenseUpdate(fund = null, title = "New")`.
- `GoalLogicTest.kt`: in `tet(…)`'s `GoalOut(` call, add `spent = "0",` after `overdueMonths = overdue,`.
- `FundsViewModelTest.kt`: in `GOAL`, change `"overdue_months":null}"""` to `"overdue_months":null,"spent":"0"}"""`.
- `ExpensesChatCardTest.kt`: in `Undo POSTs restore with the row DELETE returned, not the card's snapshot`, the expected body becomes `{"amount":"20","currency":"USD","title":"Lunch","category":"food","spent_on":"2026-10-05","fund":null}`.
- `FundsView.kt` (main): the four `PREVIEW_GOALS` `GoalOut(` calls each gain a last argument `"0",`.

- [ ] **Step 4: Run them to verify they fail**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q`
Expected: FAIL to compile. `ExpenseDraft` has no `fund`, and there are no `fundsIn`, `withCurrency`, `open()`, `spentShown` or `ExpensesContent.funds` yet.

- [ ] **Step 5: The Android draft**

In `apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt`, add `import com.superin.apps.expenses.generated.FundOption`. Replace the `ExpenseDraft` class, from its constructor to the end of `companion object`, with:

```kotlin
internal data class ExpenseDraft(
    val amount: String,
    val currency: String,
    val title: String,
    val category: String,
    val day: LocalDate,
    // The goal that pays for it (spec §1.2), or null.
    val fund: String? = null,
) : Serializable {
    private val parsed: BigDecimal? get() = amount.trim().replace(',', '.').toBigDecimalOrNull()

    // The server's bounds (apps/expenses/service/models.py): > 0, 2 decimals, 12 digits; a 1..120 title.
    val isValid: Boolean
        get() = parsed?.let { it.signum() > 0 && it.scale() <= 2 && it.precision() - it.scale() <= 10 } == true &&
            title.trim().length in 1..120 &&
            CURRENCY.matches(currency)

    fun toInputOrNull(): ExpenseIn? = if (isValid) toInput() else null

    /**
     * Every field, so an edit is one PATCH; the server only sets what it is given. `fund` goes too, null included:
     * a null is what clears it (spec §1.2, ruling 1).
     */
    fun toUpdate(): ExpenseUpdate = toInput().let {
        ExpenseUpdate(
            fund = fund,
            amount = it.amount,
            currency = it.currency,
            title = it.title,
            category = category,
            spentOn = it.spentOn,
        )
    }

    fun toInput(): ExpenseIn = ExpenseIn(
        amount = parsed!!.toPlainString(),
        currency = currency,
        title = title.trim(),
        category = category,
        spentOn = day.toString(),
        fund = fund,
    )

    /**
     * Another currency (spec §1.2, ruling 9): a fund in another currency cannot pay for the expense, so it goes, and
     * so does one deleted since. The same currency again changes nothing.
     */
    fun withCurrency(code: String, funds: List<FundOption>): ExpenseDraft = if (code == currency) {
        this
    } else {
        copy(currency = code, fund = fund?.takeIf { id -> fundsIn(funds, code).any { it.id == id } })
    }

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /**
         * [e] as the editor opens it. A category missing from [categories] was deleted while the month
         * was loaded: the server has moved the expense to Other, so the draft says so too, a chip is
         * selected, and Save does not send a dead key. Its fund is kept as it is, a deleted one included.
         */
        fun of(e: ExpenseOut, categories: List<CategoryOut>) = ExpenseDraft(
            e.amount,
            e.currency,
            e.title,
            // An empty list is no evidence: nothing loaded says the key is gone.
            e.category.takeIf { key -> categories.isEmpty() || categories.any { it.key == key } } ?: OTHER_KEY,
            LocalDate.parse(e.spentOn),
            e.fund,
        )
    }
}

/** The user's funds an expense in [currency] may be paid from (spec §4.5), reached ones included. */
internal fun fundsIn(funds: List<FundOption>, currency: String): List<FundOption> =
    funds.filter { it.currency == currency }
```

In `ExpenseFormat.kt`, replace `ExpenseOut.toInput` with:

```kotlin
/** The full row as a create/restore body: Undo puts back exactly what was deleted, its fund included. */
internal fun ExpenseOut.toInput(): ExpenseIn = ExpenseIn(
    amount = amount,
    currency = currency,
    title = title,
    category = category,
    spentOn = spentOn,
    fund = fund,
)
```

- [ ] **Step 6: The Android ViewModel, messages and goal logic**

In `ExpensesViewModel.kt`, add `import com.superin.apps.expenses.generated.FundOption`. In `data class ExpensesContent`, after `val budgets: …,`, add:

```kotlin
    // Every goal of the user's, for the editor's fund chips (spec §4.5); none from a server older than plan 2.
    val funds: List<FundOption> = emptyList(),
```

After `fun refreshIfUnloaded()`, add:

```kotlin
    /**
     * The Spending view came back on screen (ruling 10). A fund made, renamed or deleted on Funds changes the editor's
     * chips and the rows' marks, so a return reloads quietly over the month. Nothing before the first load, which the
     * Route starts, and nothing while a load is in flight.
     */
    fun open() {
        if (loadJob?.isActive == true || state.value !is ScreenState.Data) return
        load(reload = false)
    }
```

In `show`, after the `page.budgets,` argument, add `funds = page.funds.orEmpty(),`.

In `ExpensesApi.kt` `EXPENSES_MESSAGES`, after `expenses_goal_currency`, add:

```kotlin
    "expenses_bad_fund" to UserMessage(R.string.expenses_bad_fund),
```

In `GoalLogic.kt`, after `fillOf`, add:

```kotlin
/** What the goal sheet's spent line shows (spec §4.5, ruling 18): what the fund paid for, or null while it is 0. */
internal fun spentShown(goal: GoalOut?): String? =
    goal?.spent?.takeIf { (it.toBigDecimalOrNull()?.signum() ?: 0) > 0 }
```

- [ ] **Step 7: Run the Android tests to verify they pass**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest :apps-expenses-ui:ktlintCheck --console=plain -q`
Expected: PASS.
- `an edit always sends fund, null included` is the test that goes red if `fund` ever regains a default in the generated `ExpenseUpdate`.
- `a return to Spending reloads quietly, and nothing before the first load` goes red if `open()` drops either guard.

- [ ] **Step 8: Write the failing web tests and bring the web fixtures along**

In `web/src/apps/expenses/expensesLogic.test.ts`:
- Add `draftWithCurrency`, `fundsIn` and `spentShown` to the `./expensesLogic` import.
- The expected object in `the draft becomes the wire body with a trimmed title and an ISO date` gains `fund: null`: `{ amount: "14", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", fund: null }`.
- In `tetGoal`, the returned object gains `spent: "0",` after `overdue_months: overdue,`.
- Then add, after `the draft becomes the wire body with a trimmed title and an ISO date`:

```ts
test("an edit sends its fund, null included, and opens on the expense's own", () => {
  const lunch = { id: "e1", amount: "14.50", currency: "USD", title: "Lunch", category: "food", spent_on: day, created_at: "x" };
  const fromTet = draftOf({ ...lunch, fund: "g1", fund_name: "Tết" }, cats);
  expect(fromTet.fund).toBe("g1");
  expect(draftToUpdate(fromTet).fund).toBe("g1");
  expect(draftToInput(fromTet).fund).toBe("g1");
  // A null is sent too: it is what clears a fund (spec §1.2).
  const none = draftOf(lunch, cats);
  expect(none.fund).toBeNull();
  expect(draftToUpdate(none)).toHaveProperty("fund", null);
});
test("another currency drops a fund that is not in it, and the funds offered are the expense's currency's", () => {
  const funds = [{ id: "g1", name: "Tết", emoji: "🧧", currency: "VND" }, { id: "g2", name: "Trip", emoji: null, currency: "USD" }];
  expect(fundsIn(funds, "VND").map((f) => f.id)).toEqual(["g1"]);
  const draft: ExpenseDraft = { amount: "1500000", currency: "VND", title: "Đồ Tết", category: "shopping", day, fund: "g1" };
  expect(draftWithCurrency(draft, "USD", funds).fund).toBeNull();
  expect(draftWithCurrency(draft, "USD", funds).currency).toBe("USD");
  expect(draftWithCurrency(draft, "VND", funds).fund).toBe("g1");
  // A fund deleted since stays until the currency changes: the server keeps it, and so does the draft.
  const gone = { ...draft, fund: "g9" };
  expect(draftWithCurrency(gone, "VND", funds).fund).toBe("g9");
  expect(draftWithCurrency(gone, "USD", funds).fund).toBeNull();
});
```

After the existing goal-logic tests (under `// GoalLogicTest.kt`), add:

```ts
test("the spent line shows only what a fund has paid for", () => {
  expect(spentShown({ ...tetGoal(), spent: "1500000" })).toBe("1500000");
  expect(spentShown(tetGoal())).toBeNull();
  expect(spentShown({ ...tetGoal(), spent: "0.00" })).toBeNull();
  expect(spentShown(undefined)).toBeNull();
});
```

In `web/src/apps/expenses/ExpensesController.test.ts`:
- Add `type FundOption` to the `./expensesApi` import and `draftToUpdate, type ExpenseDraft` to an `./expensesLogic` import.
- The `ExpenseIn` literals gain `fund: null`. That is the two `c.create({ … spent_on: "2026-10-05" }, …)` calls and the `lunch` and `input` constants, each ending `…, spent_on: "2026-10-05", fund: null }`.
- `c.update("1", { title: "New" }, …)` becomes `c.update("1", { fund: null, title: "New" }, …)`.
- Then append:

```ts
test("the month carries the user's funds, none from an older server", async () => {
  const funds: FundOption[] = [{ id: "g1", name: "Tết", emoji: "🧧", currency: "VND" }];
  const withFunds = await fakeHttp(() => json(200, { ...page([]), funds }));
  const c = new ExpensesController(createExpensesApi(withFunds.http), clock);
  c.refresh();
  await flush();
  expect(content(c).funds).toEqual(funds);
  // A server from before plan 2 sends no `funds`.
  const older = await fakeHttp(() => json(200, page([])));
  const o = new ExpensesController(createExpensesApi(older.http), clock);
  o.refresh();
  await flush();
  expect(content(o).funds).toEqual([]);
});

test("a return to Spending reloads quietly, and nothing before the first load", async () => {
  const { c, gets } = await server();
  // Before the first load, which the screen starts, open() asks for nothing.
  c.open();
  await flush();
  expect(gets()).toHaveLength(0);
  c.refresh();
  await flush();
  c.open();
  // Quiet: the month stands, without the refresh indicator; a second open while that load runs is dropped.
  expect(data(c).refreshing ?? false).toBe(false);
  c.open();
  await flush();
  expect(gets()).toHaveLength(2);
});

test("an edit always sends fund, null included", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  const lunch: ExpenseDraft = { amount: "14", currency: "USD", title: "Lunch", category: "food", day: "2026-10-05" };
  c.update("e1", draftToUpdate(lunch));
  await flush();
  c.update("e1", draftToUpdate({ ...lunch, fund: "g1" }));
  await flush();
  // An omitted fund is kept by the server (spec §1.2): only a sent null clears it.
  const patches = log.filter((l) => l.startsWith("PATCH"));
  expect(patches[0]).toContain(`"fund":null`);
  expect(patches[1]).toContain(`"fund":"g1"`);
});

test("a restore sends the deleted row's fund back", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  c.restore({ ...row("e9", "1500000", "VND"), fund: "g1", fund_name: "Tết" });
  await flush();
  const restore = log.find((l) => l.startsWith(`POST ${EXPENSES}/e9/restore`));
  expect(restore).toContain(`"fund":"g1"`);
  expect(restore).not.toContain("fund_name");
});

test("a fund that cannot pay for the expense carries its own message", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, page([row("1", "14.00")])) : envelope("expenses_bad_fund", 422));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.update("1", { fund: "g1" });
  await flush();
  expect(data(c).error).toEqual({ key: "expenses_bad_fund" });
});
```

In `web/src/apps/expenses/ExpenseCardController.test.ts`, the expected `posted` becomes `` `{"amount":"20","currency":"USD","title":"Lunch","category":"food","spent_on":"2026-10-05","fund":null}` ``.
In `web/src/apps/expenses/FundsController.test.ts`, `GOAL` gains `spent: "0",` after `overdue_months: null,`.

Run: `cd web && npm run typecheck`. Expected: FAIL. `ExpenseDraft` has no `fund`, and `fundsIn`, `draftWithCurrency`, `spentShown`, `open` and `ExpensesContent.funds` are missing. If typecheck names any other `ExpenseIn` or `ExpenseUpdate` literal, give it `fund: null` the same way.

- [ ] **Step 9: The web data layer**

In `web/src/apps/expenses/expensesApi.ts`, after `export type ExpenseMonth = …`, add:

```ts
export type FundOption = components["schemas"]["FundOption"];
```

In `web/src/apps/expenses/expensesLogic.ts`:
- Add `FundOption` to the `./expensesApi` type import.
- In `EXPENSES_MESSAGES`, after `expenses_goal_currency`, add `expenses_bad_fund: { key: "expenses_bad_fund" },`.
- Replace the `ExpenseDraft` type, `draftToInput`, `draftToUpdate` and `draftOf` with:

```ts
/**
 * What the editor's fields hold, as typed (ExpenseEditor.kt ExpenseDraft). `day` is "YYYY-MM-DD"; `fund` is the goal
 * that pays for it (spec §1.2), absent or null for none.
 */
export type ExpenseDraft = { amount: string; currency: string; title: string; category: string; day: string; fund?: string | null };
```

```ts
/** The wire body; only for a valid draft. `fund` is always sent, null included (ruling 1). */
export const draftToInput = (d: ExpenseDraft): ExpenseIn => ({
  amount: wireAmount(d), currency: d.currency, title: d.title.trim(), category: d.category, spent_on: d.day, fund: d.fund ?? null,
});

/** Every field, so an edit is one PATCH; the server only sets what it is given, and a null fund clears it (spec §1.2). */
export const draftToUpdate = (d: ExpenseDraft): ExpenseUpdate => draftToInput(d);
```

```ts
export const draftOf = (e: Expense, categories: readonly CategoryOut[]): ExpenseDraft => ({
  amount: plainAmount(e.amount), currency: e.currency, title: e.title,
  category: categories.length === 0 || categories.some((c) => c.key === e.category) ? e.category : OTHER_KEY,
  day: e.spent_on,
  // Kept as it is, a deleted goal's included (ruling 3).
  fund: e.fund ?? null,
});

/** The user's funds an expense in `currency` may be paid from (ExpenseEditor.kt fundsIn, spec §4.5), reached ones too. */
export const fundsIn = (funds: readonly FundOption[], currency: string): FundOption[] => funds.filter((f) => f.currency === currency);

/**
 * Another currency (ExpenseEditor.kt ExpenseDraft.withCurrency, ruling 9): a fund in another currency cannot pay for
 * the expense, so it goes, and so does one deleted since. The same currency again changes nothing.
 */
export function draftWithCurrency(d: ExpenseDraft, code: string, funds: readonly FundOption[]): ExpenseDraft {
  if (code === d.currency) return d;
  const fund = d.fund ?? null;
  return { ...d, currency: code, fund: fund !== null && fundsIn(funds, code).some((f) => f.id === fund) ? fund : null };
}
```

Replace `expenseToInput` with:

```ts
/** The full row as a create/restore body: Undo puts back exactly what was deleted, its fund included. */
export const expenseToInput = (e: Expense): ExpenseIn =>
  ({ amount: e.amount, currency: e.currency, title: e.title, category: e.category, spent_on: e.spent_on, fund: e.fund ?? null });
```

After `fillOf`, add:

```ts
/** What the goal sheet's spent line shows (GoalLogic.kt spentShown, ruling 18): what the fund paid for, or null at 0. */
export const spentShown = (goal: GoalOut | undefined): string | null => (goal && isPositive(goal.spent) ? goal.spent : null);
```

In `web/src/apps/expenses/ExpensesController.ts`:
- Add `FundOption` to the `./expensesApi` type import.
- In `ExpensesContent`, after `budgets: CurrencyBudget[];`, add:

```ts
  // Every goal of the user's, for the editor's fund chips (spec §4.5); none from a server older than plan 2.
  funds: FundOption[];
```

- After `refresh()`, add:

```ts
  /**
   * The Spending view came back on screen (ExpensesViewModel.kt open, ruling 10): a return reloads quietly over the
   * month, so a fund made on Funds reaches the editor. Nothing before the first load, nor while a load is in flight.
   */
  open(): void {
    if (this.loadInFlight || this.state.kind !== "data") return;
    this.load(false);
  }
```

- In `show`, the `value` object gains `, funds: page.funds ?? []` after `budgets`.

- [ ] **Step 10: Run the web checks to verify they pass**

Run: `cd web && npm run typecheck && npm run lint && npm test`
Expected: PASS. Then run `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: green, because every new Kotlin title has its web twin.

- [ ] **Step 11: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/generated apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt apps/expenses/ui/src/main/kotlin/ExpenseFormat.kt apps/expenses/ui/src/main/kotlin/ExpensesViewModel.kt apps/expenses/ui/src/main/kotlin/ExpensesApi.kt apps/expenses/ui/src/main/kotlin/GoalLogic.kt apps/expenses/ui/src/main/kotlin/FundsView.kt apps/expenses/ui/src/test/kotlin/ExpenseEditorTest.kt apps/expenses/ui/src/test/kotlin/ExpensesViewModelTest.kt apps/expenses/ui/src/test/kotlin/GoalLogicTest.kt apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/test/kotlin/FundsViewModelTest.kt apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt web/src/generated/api.d.ts web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/ExpensesController.ts web/src/apps/expenses/expensesLogic.test.ts web/src/apps/expenses/ExpensesController.test.ts web/src/apps/expenses/ExpenseCardController.test.ts web/src/apps/expenses/FundsController.test.ts
git diff --cached --stat
git commit -m "feat(expenses): both clients carry an expense's fund and the month's funds

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

If codegen also touched `web/openapi.json` or `web/src/generated/strings`, add them to the same commit. Never add `web/src/generated/tokens.css` (line-ending noise, checked out in Step 1).

---
### Task 6: Android UI — the editor's fund chips, the row's mark, the goal sheet's spent line, the budget hint, and the quiet reload of Spending

**Files:**
- Modify: `apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt` (the `funds` parameter, `FundChips`, previews), `apps/expenses/ui/src/main/kotlin/GoalSheet.kt` (`spent`), `apps/expenses/ui/src/main/kotlin/BudgetEditor.kt` (the hint, no `previous`), `apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt`
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (the six UI strings)
- Test: `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`, `apps/expenses/ui/src/test/kotlin/GoalSheetTest.kt`

**Interfaces:**
- Consumes: Task 5's `ExpenseDraft.fund`, `withCurrency`, `fundsIn`, `ExpensesContent.funds`, `ExpensesViewModel.open()`, `spentShown`; generated `FundOption`, `ExpenseOut.fund`/`fundName`, `GoalOut.spent`, `CurrencyBudget.previousSpent`.
- Produces:
  - `ExpenseEditorSheet(…, categories, funds: List<FundOption>, canAddCategory, …)`;
  - `BudgetEditorSheet(currency, month, budget, categories, draft, …)`, with no `previous` parameter: each row's hint reads `budget.previousSpent`;
  - `GoalSheet(…, onDismiss, spent: String? = null)`;
  - `ExpensesScreen(…, onOpenFunds, onOpenSpending: () -> Unit, …)`;
  - the six `R.string.expenses_fund_*` / `expenses_from_*` / `expenses_goal_spent` strings, which Task 7's web reads through codegen.

- [ ] **Step 1: The strings**

In `apps/expenses/ui/src/main/res/values/strings.xml`, before `</resources>`:

```xml
    <!-- Spending from a fund (spec §4.5, plan 2). -->
    <string name="expenses_fund_field">From a fund</string>
    <string name="expenses_fund_none">None</string>
    <string name="expenses_fund_deleted">Deleted fund</string>
    <string name="expenses_from_fund">from the %1$s fund</string>
    <string name="expenses_from_a_fund">from a fund</string>
    <string name="expenses_goal_spent">Spent from this fund %1$s</string>
```

In `apps/expenses/ui/src/main/res/values-vi/strings.xml`, before `</resources>`:

```xml
    <!-- Chi từ quỹ (spec §4.5, plan 2). -->
    <string name="expenses_fund_field">Từ quỹ</string>
    <string name="expenses_fund_none">Không</string>
    <string name="expenses_fund_deleted">Quỹ đã xoá</string>
    <string name="expenses_from_fund">từ quỹ %1$s</string>
    <string name="expenses_from_a_fund">từ quỹ</string>
    <string name="expenses_goal_spent">Đã chi từ quỹ %1$s</string>
```

- [ ] **Step 2: Write the failing Compose tests**

In `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`:
- Add `import com.superin.apps.expenses.generated.FundOption`.
- In `private fun content(`, add a last parameter `funds: List<FundOption> = emptyList(),` after `budgets`, and pass `funds,` as the last argument of its `ExpensesContent(`.
- In `ExpensesScreenUnderTest`, add the parameter `onOpenSpending: () -> Unit = {},` after `onOpenFunds`, and pass `onOpenSpending = onOpenSpending,` after `onOpenFunds = onOpenFunds,`.
- Add, beside `LUNCH`:

```kotlin
// The user's funds (plan 2): two in USD, the month's currency, and one in VND.
private val TRIP_FUND = FundOption("f1", "Trip", null, "USD")
private val CAR_FUND = FundOption("f2", "Car", "🚗", "USD")
private val TET_FUND = FundOption("f3", "Tết", "🧧", "VND")
```

Then add these tests to the class:

```kotlin
    @Test
    fun `the editor offers the funds in the expense's currency, and Save sends the one picked`() {
        var updated: ExpenseUpdate? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(funds = listOf(TRIP_FUND, CAR_FUND, TET_FUND))),
                onUpdate = { _, body, _ -> updated = body },
            )
        }

        compose.onNodeWithText("Lunch").performClick()
        compose.onNodeWithText(string(R.string.expenses_fund_field)).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_fund_none)) and isSelected()).assertExists()
        // USD's funds only: Tết is VND.
        compose.onNodeWithText("Car").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Tết").assertDoesNotExist()
        compose.onNodeWithText("Trip").performScrollTo().performClick()
        saveButton().performClick()

        assertEquals("f1", updated?.fund)
    }

    @Test
    fun `no fund row shows without a fund in the expense's currency`() {
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(funds = listOf(TET_FUND)))) }

        compose.onNodeWithText("Lunch").performClick()
        compose.onNodeWithText(string(R.string.expenses_editor_edit)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_fund_field)).assertDoesNotExist()
    }

    @Test
    fun `a fund whose goal is gone keeps its chip until None is picked`() {
        var updated: ExpenseUpdate? = null
        val items = listOf(LUNCH.copy(fund = "gone"), GROCERIES, POWER)
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content(items = items, funds = listOf(TRIP_FUND))),
                onUpdate = { _, body, _ -> updated = body },
            )
        }

        compose.onNodeWithText("Lunch").performClick()
        val deleted = string(R.string.expenses_fund_deleted)
        compose.onNode(hasText(deleted) and isSelected()).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_fund_none)).performScrollTo().performClick()
        // It fades out once another chip is picked.
        compose.onNodeWithText(deleted).assertDoesNotExist()
        saveButton().performClick()

        // A sent null is what clears it (spec §1.2).
        val cleared = ExpenseUpdate(
            fund = null,
            amount = "14.50",
            currency = "USD",
            title = "Lunch",
            category = "food",
            spentOn = "2026-10-05",
        )
        assertEquals(cleared, updated)
    }

    @Test
    fun `a fund's expense says which fund paid for it, or that a fund did once its goal is gone`() {
        val items = listOf(LUNCH.copy(fund = "f1", fundName = "Trip"), GROCERIES.copy(fund = "gone"), POWER)
        compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(items = items))) }

        compose.onNodeWithText("from the Trip fund").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_from_a_fund)).assertIsDisplayed()
    }

    @Test
    fun `Spending asks for a quiet reload each time it shows again`() {
        var opened = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf()),
                onOpenSpending = { opened++ },
            )
        }
        // The first showing asks too; the ViewModel drops it before its first load (ExpensesViewModel.open).
        assertEquals(1, opened)

        compose.onNodeWithText(string(R.string.expenses_view_funds)).performClick()
        compose.onNodeWithText(string(R.string.expenses_view_spending)).performClick()
        compose.onNodeWithText("Lunch").assertIsDisplayed()

        assertEquals(2, opened)
    }
```

Each of these goes red on one change:
- The first goes red if the row offers every fund, or `onDraft` drops the pick.
- The second goes red if the row shows with no fund in the currency.
- The third goes red if the dead chip is dropped while selected, or if None leaves it.
- The fourth goes red if the row loses its mark, or names a dead fund.
- The fifth goes red if `Spending -> Unit` is kept.

The budget editor's hint (owner proxy's review) is tested where it already is: in `ExpensesScreenTest.kt`. `BudgetEditorTest.kt` has no hint test, and no web test covers the sheet. Make the fixture's hint a budget figure that differs from the month's total, so the test can tell which one the row reads:
- `USD_SUGGESTED` gains a last argument, after `suggested = …,`:

```kotlin
    // September's budget figures: a fund paid $20.00 of its $320.00 of food, so the hint reads $300.00.
    previousSpent = mapOf("food" to "300.00", "bills" to "296.50"),
```

- In `without an active budget the month offers Set a budget, which opens the editor on the suggestions`, replace

```kotlin
        // The hint is last month's spending in that category.
        compose.onNodeWithText("Spent $320.00 in September", useUnmergedTree = true).assertExists()
```

with:

```kotlin
        // The hint is last month's budgeted spending in that category, not its whole total (plan 2).
        compose.onNodeWithText("Spent $300.00 in September", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Spent $320.00 in September", useUnmergedTree = true).assertDoesNotExist()
```

This goes red if the row still reads `previousTotals` (SEPTEMBER's food is $320.00). The Vietnamese test `in Vietnamese the budget editor keeps tháng lowercase mid-sentence` finds "trong tháng 9" from the same fixture, unchanged.

In `apps/expenses/ui/src/test/kotlin/GoalSheetTest.kt`:
- Add the parameter `spent: String? = null,` to `SheetUnderTest` after `onDelete`, and pass `spent = spent,` after `onDismiss = {},`.
- Then add:

```kotlin
    @Test
    fun `the sheet says what the fund paid for under either source, and nothing while it paid for none`() {
        var spent by mutableStateOf<String?>("12.50")
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000")
        compose.setContent { SheetUnderTest(start, accounts = listOf(VCB), spent = spent) }
        val line = "Spent from this fund $12.50"

        compose.onNodeWithText(line).performScrollTo().assertIsDisplayed()
        // A linked fund still says it (ruling 4).
        compose.onNodeWithText(string(R.string.expenses_goal_source_account)).performClick()
        compose.onNodeWithText(line).performScrollTo().assertIsDisplayed()
        spent = null
        compose.onNodeWithText(line).assertDoesNotExist()
    }
```

This test goes red if the line sits inside the Manual block only, or ignores `null`.

- [ ] **Step 3: Run them to verify they fail**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q`
Expected: FAIL to compile. `ExpensesScreen` has no `onOpenSpending`, and `GoalSheet` has no `spent`.

- [ ] **Step 4: The editor's fund chips**

In `apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt`, add these imports:
- `androidx.compose.animation.AnimatedVisibility`;
- `com.superin.apps.expenses.generated.FundOption` (if Task 5 did not already add it).

In the KDoc of `ExpenseEditorSheet`, after `@param categories …`, add:

```kotlin
 * @param funds every goal of the user's; the fund row offers those in the draft's currency (spec §4.5).
```

In its parameters, after `categories: List<CategoryOut>,`, add `funds: List<FundOption>,`. Change `CurrencyField`'s `onSelect` to:

```kotlin
                    onSelect = { onDraft(draft.withCurrency(it, funds)) },
```

Inside the date block's `Column(Modifier.fillMaxWidth()) {`, before its `InsetGroup {`, add:

```kotlin
                // From a fund (spec §4.5, ruling 9): while the user has one in this currency, or the expense names one.
                // FundChips brings its own bottom gap, so the gap opens and closes with the row.
                val offered = fundsIn(funds, draft.currency)
                AnimatedRow(offered.takeIf { it.isNotEmpty() || draft.fund != null }) { shown ->
                    FundChips(shown, draft.fund, onPick = { onDraft(draft.copy(fund = it)) })
                }
```

After `ChipGlyph`, add:

```kotlin
/**
 * The editor's "From a fund" row (spec §4.5, ruling 9): None, then each fund in the expense's currency, as the category
 * chips. A fund no longer offered (its goal deleted) stays as a selected "Deleted fund" chip until another chip is
 * picked, then fades out.
 */
@Composable
private fun FundChips(offered: List<FundOption>, selected: String?, onPick: (String?) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Text(
            stringResource(R.string.expenses_fund_field),
            style = MaterialTheme.typography.labelLarge,
            modifier = ScreenEdge,
        )
        FlowRow(
            ScreenEdge.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            CapsuleChip(
                selected = selected == null,
                onClick = { onPick(null) },
                label = stringResource(R.string.expenses_fund_none),
                singleChoice = true,
            )
            offered.forEach { fund ->
                CapsuleChip(
                    selected = selected == fund.id,
                    onClick = { onPick(fund.id) },
                    label = fund.name,
                    singleChoice = true,
                    leadingIcon = { Text(fund.emoji ?: GOAL_GLYPH, style = MaterialTheme.typography.labelLarge) },
                )
            }
            // RowScope's AnimatedVisibility: it fades and narrows out, and the chips after it slide.
            AnimatedVisibility(selected != null && offered.none { it.id == selected }) {
                CapsuleChip(
                    selected = true,
                    // Already the pick: tapping it changes nothing (the server never re-checks it, ruling 3).
                    onClick = {},
                    label = stringResource(R.string.expenses_fund_deleted),
                    singleChoice = true,
                )
            }
        }
    }
}
```

In `ExpenseEditorPreview`, change the draft and add the funds:

```kotlin
            draft = ExpenseDraft("14.50", "USD", "Lunch", "food", LocalDate.of(2026, 10, 5), fund = "g1"),
```

```kotlin
            funds = listOf(FundOption("g1", "Trip", null, "USD"), FundOption("g2", "Tết", "🧧", "VND")),
```

The second goes after the `categories = listOf(…),` argument.

- [ ] **Step 5: The goal sheet's spent line**

In `apps/expenses/ui/src/main/kotlin/GoalSheet.kt`'s KDoc, after `@param onDelete …`, add:

```kotlin
 * @param spent what the fund has paid for (spentShown), or null to show no line (spec §4.5, ruling 18).
```

Add the last parameter `spent: String? = null,` after `onDismiss: () -> Unit,`. In the source block's `Column(Modifier.fillMaxWidth()) {`, after the Manual `AnimatedVisibility(!draft.linked, …) { … }` block, add:

```kotlin
                // What it paid for (spec §4.5), under either source: a linked fund reports it too (ruling 4).
                AnimatedRow(spent, topGap = Spacing.md) {
                    Text(
                        stringResource(R.string.expenses_goal_spent, formatMoney(it, draft.currency, locale)),
                        GoalEdge,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
```

In `GoalSheetPreview`, add `spent = "1500000",` after `onDismiss = {},`. Its draft is VND, so the preview reads "Spent from this fund ₫1,500,000".

- [ ] **Step 6: The screen**

In `apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt`:

In `ExpensesRoute`, after `onOpenFunds = fundsVm::open,`, add:

```kotlin
        onOpenSpending = vm::open,
```

In the `ExpensesScreen` KDoc, after `@param onOpenFunds …`, add:

```kotlin
 * @param onOpenSpending the Spending view came on screen: it reloads quietly each time, so a fund made on Funds reaches
 *   the editor (ruling 10).
```

Add the parameter `onOpenSpending: () -> Unit,` after `onOpenFunds: () -> Unit,`. In `LaunchedEffect(shownView)`, replace `ExpensesView.Spending -> Unit` with:

```kotlin
            // Each time it shows again, quietly: a fund made, renamed or deleted on Funds (ruling 10).
            ExpensesView.Spending -> onOpenSpending()
```

Wrap the expense editor in a key, and give it the funds. Replace `ExpenseEditorSheet(` with `key(id) {` + `ExpenseEditorSheet(`, close the extra brace after its `)`, and add `funds = loaded?.funds.orEmpty(),` after `categories = …,`:

```kotlin
        // Keyed by expense: another expense never inherits this one's add row, date picker or fund chips.
        key(id) {
            ExpenseEditorSheet(
                editing = id != NEW_EXPENSE,
                draft = open,
                onDraft = { draft = it },
                dirty = open != seed,
                currencies = loaded?.currencies.orEmpty(),
                categories = loaded?.categories.orEmpty(),
                funds = loaded?.funds.orEmpty(),
                canAddCategory = loaded?.customCategories == true,
                // A failed create shows inside this sheet, as a failed save does.
                onAddCategory = { input, done ->
                    actionAttempted = true
                    onCreateCategory(input, done)
                },
                today = today,
                // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
                error = if (actionAttempted) data?.error else null,
                onSave = {
                    actionAttempted = true
                    if (id == NEW_EXPENSE) {
                        open.toInputOrNull()?.let { onCreate(it) { closeEditor() } }
                    } else if (open.isValid) {
                        onUpdate(id, open.toUpdate()) { closeEditor() }
                    }
                },
                // Only an expense still in the loaded month can be deleted and put back.
                onDelete = expense?.let { { delete(it) } },
                onDismiss = ::closeEditor,
            )
        }
```

In the `GoalSheet(` call, after `onDismiss = ::closeGoal,`, add:

```kotlin
                spent = spentShown(fundsLoaded?.goals?.find { it.id == goalId }),
```

In `ExpenseRow`, after the `Text(look.label, …)` call inside the middle `Column`, add:

```kotlin
                // Paid from a fund (spec §4.5): its own line, opening and closing as a reload adds or drops it.
                AnimatedRow(fundMark(expense)) {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
```

After `ExpenseRow`, add:

```kotlin
/** The row's fund line (ruling 14): the fund's name, or "from a fund" once its goal is gone; null for no fund. */
@Composable
private fun fundMark(expense: ExpenseOut): String? {
    if (expense.fund == null) return null
    val name = expense.fundName ?: return stringResource(R.string.expenses_from_a_fund)
    return stringResource(R.string.expenses_from_fund, name)
}
```

If `ExpensesScreen.kt` does not yet import `com.superin.platform.sdk.ui.theme.AnimatedRow`, add it.

In `PREVIEW_ITEMS`, replace the Groceries line with:

```kotlin
    // Paid from a fund: its row shows "from the Holidays fund" (spec §4.5).
    ExpenseOut(
        "3",
        "312.00",
        "USD",
        "Groceries",
        "food",
        "2026-10-04",
        "2026-10-04T18:00:00Z",
        fund = "g1",
        fundName = "Holidays",
    ),
```

In the screen preview's `ExpensesScreen(` call, add `onOpenSpending = {},` after `onOpenFunds = {},`.

In the `BudgetEditorSheet(` call, delete the line `previous = loaded.previousTotals.find { it.currency == budgetCurrency },`.

- [ ] **Step 7: The budget editor's hint reads the budget**

In `apps/expenses/ui/src/main/kotlin/BudgetEditor.kt`:
- Delete the KDoc line `@param previous the previous month's spending in [currency], for each row's hint; null when none.`
- Delete the parameter `previous: CurrencyTotal?,`.
- Delete the imports `com.superin.apps.expenses.generated.CategoryTotal` and `com.superin.apps.expenses.generated.CurrencyTotal`; nothing else in the file uses them once `PREVIEW_SEPTEMBER` changes below.

Replace the two lines that read the hint:

```kotlin
                    val spent = previous?.byCategory?.firstOrNull { it.category == category.key }?.total
                        ?.takeIf { BigDecimal(it).signum() > 0 }
```

with:

```kotlin
                    // Last month's budget figure, as the suggestion beside it (plan 2): a fund's spending is not in it.
                    val spent = budget.previousSpent?.get(category.key)?.takeIf { BigDecimal(it).signum() > 0 }
```

Replace `PREVIEW_SEPTEMBER` with:

```kotlin
// September's budgeted spending per category: each row's "Spent … in September" hint.
private val PREVIEW_SEPTEMBER = mapOf(
    "food" to "2740000",
    "bills" to "2500000",
    "transport" to "450000",
    "c1a2b3c4" to "280000",
)
```

Give both preview budgets the map: add `previousSpent = PREVIEW_SEPTEMBER,` as the last argument of `PREVIEW_ACTIVE` (after `fromMonth = "2026-10",`) and of `PREVIEW_SUGGESTED` (after its `suggested = mapOf(…),`). `PREVIEW_SEPTEMBER` is declared after them, so move its declaration above `PREVIEW_ACTIVE`; a top-level `val` used before its declaration in the same file would read null at class init. In `BudgetEditorPreview`, delete `previous = PREVIEW_SEPTEMBER,`.

- [ ] **Step 8: Run the tests to verify they pass, and the lints**

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest :apps-expenses-ui:ktlintCheck --console=plain -q`
Expected: PASS, the six new tests and every existing one.
- If an existing `ExpensesScreenTest` now finds a text twice (a fund name equal to a goal name in `fundsOf()`), fix the new fixture's name, never the old assertion.
- If ktlint reports a line over 120 columns, wrap it as the surrounding code does.

Then run `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py` and `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 9: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt apps/expenses/ui/src/main/kotlin/GoalSheet.kt apps/expenses/ui/src/main/kotlin/BudgetEditor.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/test/kotlin/GoalSheetTest.kt
git diff --cached --stat
git commit -m "feat(expenses): pick the fund an expense is paid from on Android

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 7: Web UI — the same fund chips, mark, spent line, budget hint and quiet reload

**Files:**
- Regenerate: `web/src/generated/strings` (the six strings from Task 6)
- Modify: `web/src/apps/expenses/ExpenseEditorSheet.tsx`, `web/src/apps/expenses/ExpensesScreen.tsx`, `web/src/apps/expenses/GoalSheet.tsx`, `web/src/apps/expenses/BudgetEditorSheet.tsx`

**Interfaces:**
- Consumes: Task 5's web `FundOption`, `ExpenseDraft.fund`, `fundsIn`, `draftWithCurrency`, `spentShown`, `ExpensesContent.funds`, `ExpensesController.open()`, `CurrencyBudget.previous_spent`, `GOAL_GLYPH`, `formatMoney`; Task 6's string keys.
- Produces:
  - `ExpenseEditorSheet` takes `funds: readonly FundOption[]`;
  - `GoalSheet` takes `spent: string | null`;
  - `BudgetEditorSheet` drops `previous`: each row's hint reads `budget.previous_spent`;
  - Spending opens its controller each time it shows.

The web has no component tests for these sheets: no web test names `ExpensesScreenTest.kt` or `GoalSheetTest.kt`, so `check_parity` asks for none. The behaviour they cover is the logic Task 5 ported, plus Task 8's 390×844 walkthrough.

- [ ] **Step 1: Codegen the strings**

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`. If `web/src/generated/tokens.css` shows as modified, run `git checkout -- web/src/generated/tokens.css`.
Expected: `git diff --stat -- web/src/generated/strings` lists the EN and VI files, gaining `expenses_fund_field`, `expenses_fund_none`, `expenses_fund_deleted`, `expenses_from_fund`, `expenses_from_a_fund` and `expenses_goal_spent`.

- [ ] **Step 2: The editor's fund chips**

In `web/src/apps/expenses/ExpenseEditorSheet.tsx`:
- Change the `./expensesApi` import to `import type { CategoryIn, CategoryOut, FundOption } from "./expensesApi";`.
- Add `draftWithCurrency`, `fundsIn` and `GOAL_GLYPH` to the `./expensesLogic` import.
- In the KDoc, after `@param categories …`, add:

```tsx
 * @param funds every goal of the user's; the fund row offers those in the draft's currency (spec §4.5).
```

In the destructured props add `funds` after `categories`, and in the prop types add `funds: readonly FundOption[];` after `categories: readonly CategoryOut[];`. Change the `CurrencySelect`'s `onChange` to:

```tsx
            onChange={(currency) => onDraft(draftWithCurrency(draft, currency, funds))}
```

After `const options = currencyOptions(…);`, add:

```tsx
  // From a fund (ExpenseEditor.kt, ruling 9): while the user has one in this currency, or the expense names one.
  const offered = fundsIn(funds, draft.currency);
  const fund = draft.fund ?? null;
```

In the date block (`{/* No gap here: the error row brings its own … */}` `<div className="flex flex-col">`), before its `<InsetGroup>`, add:

```tsx
          {/* Its own bottom gap, so the gap opens and closes with the row. */}
          <AnimatedRow shown={offered.length > 0 || fund !== null} className="pb-3">
            <FundChips funds={offered} selected={fund} onPick={(picked) => onDraft({ ...draft, fund: picked })} />
          </AnimatedRow>
```

At the end of the file, add:

```tsx
/**
 * The editor's "From a fund" row (ExpenseEditor.kt FundChips, spec §4.5, ruling 9): None, then each fund in the
 * expense's currency, as the category chips. A fund no longer offered (its goal deleted) stays as a selected "Deleted
 * fund" chip until another chip is picked, then fades out.
 */
function FundChips({ funds, selected, onPick }: {
  funds: readonly FundOption[];
  selected: string | null;
  onPick(fund: string | null): void;
}) {
  const { t } = useT();
  const labelId = useId();
  const gone = selected !== null && !funds.some((f) => f.id === selected);
  return (
    <div className="flex flex-col gap-3">
      <span id={labelId} className="px-4 text-label-large text-label">{t("expenses_fund_field")}</span>
      <div role="radiogroup" aria-labelledby={labelId} className="relative flex flex-wrap gap-1 px-4">
        <CapsuleChip single selected={selected === null} onClick={() => onPick(null)} label={t("expenses_fund_none")} />
        {funds.map((f) => (
          <CapsuleChip
            key={f.id}
            single
            selected={selected === f.id}
            onClick={() => onPick(f.id)}
            label={f.name}
            emoji={f.emoji ?? GOAL_GLYPH}
          />
        ))}
        {/* initial={false}: there from the start, it never fades in; it fades out once another chip is picked. */}
        <AnimatePresence initial={false}>
          {gone && (
            <motion.span key="gone" {...fadeMotion} className="flex">
              {/* Already the pick: tapping it changes nothing (the server never re-checks it, ruling 3). */}
              <CapsuleChip single selected onClick={() => {}} label={t("expenses_fund_deleted")} />
            </motion.span>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}
```

- [ ] **Step 3: The goal sheet's spent line**

In `web/src/apps/expenses/GoalSheet.tsx`:
- Add `formatMoney` to the `./expensesLogic` import.
- In the KDoc, after `@param onDelete …`, add:

```tsx
 * @param spent what the fund has paid for (spentShown), or null to show no line (spec §4.5, ruling 18).
```

Add `spent` to the destructured props after `deleteName`, and add `spent: string | null;` to the prop types after `deleteName: string;`. In the source block's `<div className="flex flex-col">`, after the Manual `<AnimatedRow shown={!draft.linked} className="pt-3"> … </AnimatedRow>`, add:

```tsx
          {/* What it paid for (spec §4.5), under either source: a linked fund reports it too (ruling 4). */}
          <AnimatedRow shown={spent !== null} className="px-4 pt-3">
            {spent !== null && (
              <span className="text-body-medium text-label2">
                {t("expenses_goal_spent", formatMoney(spent, draft.currency, locale))}
              </span>
            )}
          </AnimatedRow>
```

- [ ] **Step 4: The screen**

In `web/src/apps/expenses/ExpensesScreen.tsx`:
- Add `spentShown` to the `./expensesLogic` import that already brings `draftOf`.
- Replace `sameDraft` with:

```tsx
const sameDraft = (a: ExpenseDraft, b: ExpenseDraft) =>
  a.amount === b.amount && a.currency === b.currency && a.title === b.title && a.category === b.category &&
  a.day === b.day && (a.fund ?? null) === (b.fund ?? null);
```

After the Funds effect (`useEffect(() => { if (view === "funds") f.open(); }, [view, f]);`), add:

```tsx
  // Each time Spending shows again it reloads quietly (ExpensesScreen.kt, ruling 10): a fund made, renamed or deleted
  // on Funds reaches the editor's chips and the rows' marks. Before the first load (the mount's refreshIfUnloaded)
  // open() does nothing.
  useEffect(() => {
    if (view === "spending") c.open();
  }, [view, c]);
```

In `openEditor`, the new expense's seed ends `…, day: data ? newExpenseDay(data.value.month, today) : today, fund: null,`.

In the `<ExpenseEditorSheet` call, after `categories={data?.value.categories ?? []}`, add:

```tsx
          funds={data?.value.funds ?? []}
```

In the `<GoalSheet` call, after `deleteName={goalEditor.seed.name}`, add:

```tsx
          spent={spentShown(fundsData?.value.goals.find((g) => g.id === goalEditor.target))}
```

Replace `ExpenseRow`'s middle `<span className="flex min-w-0 flex-1 flex-col"> … </span>` with:

```tsx
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate text-title-small text-label">{expense.title}</span>
          <span className="truncate text-body-medium text-label2">{look.label}</span>
          {/* Paid from a fund (spec §4.5, ruling 14): its own line, opening and closing as a reload changes it. */}
          <AnimatedRow shown={mark !== null}>
            {mark !== null && <span className="block truncate text-body-small text-tint">{mark}</span>}
          </AnimatedRow>
        </span>
```

and add, after `const look = lookOf(…);`:

```tsx
  // The fund's name, or "from a fund" once its goal is gone (ExpensesScreen.kt fundMark).
  const mark = expense.fund == null ? null
    : expense.fund_name != null ? t("expenses_from_fund", expense.fund_name) : t("expenses_from_a_fund");
```

In the `<BudgetEditorSheet` call, delete the line `previous={data.value.previousTotals.find((p) => p.currency === budgetEditor.currency) ?? null}`.

- [ ] **Step 5: The budget editor's hint reads the budget**

In `web/src/apps/expenses/BudgetEditorSheet.tsx`:
- Change the `./expensesApi` import to `import type { CategoryOut, CurrencyBudget } from "./expensesApi";`.
- Delete the KDoc line `@param previous the previous month's spending in \`currency\`, for each row's hint; null when none.`
- Delete `previous` from the destructured props and `previous: CurrencyTotal | null;` from the prop types.

Replace the line that reads the hint:

```tsx
              const spent = previous?.by_category.find((c) => c.category === category.key)?.total;
```

with:

```tsx
              // Last month's budget figure, as the suggestion beside it (BudgetEditor.kt, plan 2).
              const spent = budget.previous_spent?.[category.key];
```

The `hint=` expression below it stays: `spent !== undefined && isPositive(spent) ? … : null`.

- [ ] **Step 6: Run the web checks**

Run: `cd web && npm run typecheck && npm run lint && npm test`. Expected: PASS.
Then run `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: green.
Then run `cd web && npm run dev` against the local backend on :8000 at 390×844, and open a VND expense in a month with a VND fund. Check that the row opens and closes with the currency, and that there is no console error. Then open the budget editor: each row's hint reads last month's budgeted spending. Screens come in Task 8.

- [ ] **Step 7: Commit**

```bash
git add web/src/generated/strings web/src/apps/expenses/ExpenseEditorSheet.tsx web/src/apps/expenses/ExpensesScreen.tsx web/src/apps/expenses/GoalSheet.tsx web/src/apps/expenses/BudgetEditorSheet.tsx
git diff --cached --stat
git commit -m "feat(expenses): pick the fund an expense is paid from on the web

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---
### Task 8: Gates, on device and on the web, the evals, the spec's plan-2 marks

**Files:**
- Modify: `docs/superpowers/specs/2026-10-22-expenses-funds-design.md` (the "(plan 2)" marks)
- Each fix that something here forces goes in that task's own file and test.

- [ ] **Step 1: Full local gate.** Close the emulator first: a full gate run with it open runs out of RAM. Run `bash tools/local/gate.sh all`.
  - The gate starts its own Mongo on :27019 only if that container is not already running. If a peer session holds :27019, wait for it.
  - Expected: backend, android and web all green, including:
    - `check_isolation`, `check_parity` and `check_composable_strings`;
    - ktlint;
    - `npm run build`.
  - Expected: no golden changes. The Roborazzi goldens cover `:platform-sdk` only, and this plan touches no platform component.

- [ ] **Step 2: On device.**
  - **Setup:** as plan 1's Task 8 Step 3.
    - Use the headless swiftshader emulator.
    - Run the backend on :8000 against the private Mongo :27024 (`SUPERIN_MONGO_DB=superin_device`).
    - Run `adb reverse tcp:8000 tcp:8000`.
    - Build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` and install it with `adb install -r`.
    - Give the user premium in `entitlements`.
    - Check the host clock's skew.
    - Type Vietnamese through the clipboard and paste.
  - **Walkthrough (EN):**
    1. On **Funds**, create "Tết" (🧧 chip), target ₫10,000,000, and ＋ Add ₫2,000,000. On **Spending**, give VND a budget with shopping at ₫1,000,000.
    2. Back on **Spending**, tap ＋, pick VND, and type 1500000 for "Đồ Tết", shopping. The "From a fund" row opens as the currency becomes VND. Tap **Tết**; its colours fade in. Save.
       - The row has a third line, "from the Tết fund".
       - The month total counts the ₫1,500,000.
       - The VND budget's shopping bar still reads ₫0 of ₫1,000,000.
       - The ring's remaining is ₫1,000,000.
    3. Open the expense again and switch its currency to USD. The fund row closes, because there is no USD fund. Switch back to VND: "None" is selected. Pick **Tết** again and Save.
    4. On **Funds**, Tết reads "₫500,000 / ₫10,000,000". Its sheet shows "Spent from this fund ₫1,500,000" under Manual and under From an account.
    5. Delete Tết and let the snackbar go. On **Spending**, the row reads "from a fund", and the budget still leaves it out.
       - Open it: a selected "Deleted fund" chip. Tap **None**: the chip fades out. Close the sheet, discarding the edit.
    6. Create "Tết" again. In chat, paste `mua do Tet 1tr5 tu quy Tet`. The agent calls `expenses.log` with the fund. The expense card has no limit line. On **Spending**, after the quiet reload, the new row reads "from the Tết fund".
    7. Repeat 1–5 on the web build (`cd web && npm run dev` against :8000) in a 390×844 viewport. Then check that a row whose mark is closing (pick None and Save) shrinks rather than jumps.
  - **Vietnamese pass.** Set the emulator language to Tiếng Việt, then repeat 2, 4 and 5. Screenshot each of these:
    - the editor with "Từ quỹ", "Không" and "🧧 Tết";
    - the row with "từ quỹ Tết";
    - the goal sheet with "Đã chi từ quỹ 1.500.000 ₫";
    - the row with "từ quỹ" and the "Quỹ đã xoá" chip.

    Do the same once on the web with the browser language set to vi.
  - Save every screenshot to `.superpowers/screens/funds/plan2-*.png` (`plan2-en-*`, `plan2-vi-*`, `plan2-web-*`) and list their paths for the owner.

- [ ] **Step 3: The routing eval, frugally (owner rule).** Run the two new cases and the two whose descriptions changed, once: `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 1 --only vi-fund/chi-tu-quy vi-fund/chi-control vi-fund/de-danh vi-fund/rut --mongo mongodb://localhost:27024`.
  - Expected: all four pass.
  - If `chi-tu-quy` calls `expenses.goal_add` (taking money out), or `chi-control` logs a fund, fix a description, not the eval. Those are `_FUND`, `_NOT_A_FUND` and `_GOAL_ADD`'s last sentence. Rerun the failing case alone with `--runs 1 --only <case>`.
  - If `de-danh` or `rut` now logs an expense, the new `_NOT_A_FUND` wording leaks. Tighten it the same way.
  - Never `--runs 5`.

- [ ] **Step 4: The language eval, once.** Tool descriptions changed, so rerun it: `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 1 --mongo mongodb://localhost:27024`. Expected: every case passes, as on master before this plan.

- [ ] **Step 5: What must not have changed.**
  - `git diff master -- apps/expenses/service/triggers.py | grep -n "LIVE_PUSH_TYPES"` prints nothing. No push type was added or turned on, and the trigger only reads the budgeted totals (Task 2).
  - `git diff master -- apps/expenses/service | grep -n CUSTOM_CATEGORIES` prints nothing.
  - `git diff master -- server/legal` prints nothing, and `git diff master -- apps/expenses/ui/src/main/res | grep -n expenses_data_` prints nothing (ruling 15).
  - `git diff master --stat -- apps/expenses/ui/src/main/kotlin/generated web/src/generated/api.d.ts` lists only the codegen of Task 5. Nothing under a `generated/` folder was edited by hand.

- [ ] **Step 6: Mark the spec's plan-2 rulings.** In `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`, at each place Global Constraints' rulings 1–18 touch, add the ruling with "(plan 2)" after it, in the spec's own voice. At minimum:
  - §1.2:
    - `fund` is required in the published schema and defaulted in the model (ruling 1);
    - the "PUT" that omits `fund` is the PATCH (ruling 2);
    - a fund is checked only when it changes, and restore does not check it (ruling 3).
  - §2:
    - a linked fund keeps its balance as progress (ruling 4);
    - `spent` counts the goal's currency over all dates, and the overdraw check stays on contributions (ruling 5).
  - §3:
    - `ExpenseMonth.funds` and `FundOption` (ruling 8);
    - `GoalOut.spent` is required and last (ruling 13);
    - `CurrencyBudget.previous_spent`: last month's budgeted spending per category above 0, response-only (ruling 6).
  - §4.5:
    - the budget figures that leave fund expenses out, `suggested` included, and the totals that keep them (ruling 6);
    - the budget editor's per-row hint is a budget figure, read from `previous_spent`, not `previous_totals` (ruling 6);
    - the chip row and its "Quỹ đã xoá" chip (ruling 9);
    - the quiet reload of Spending (ruling 10);
    - the row's third line (ruling 14);
    - the spent line only above 0 (ruling 18).
  - §5.1:
    - `log(fund)` matching and its two errors, and no `fund` on `update` (ruling 11);
    - the card: a fund expense's has no limit line and reads the category's whole month; any other reads the budget's
      figure only against an active limit, else the whole month as the list shows it (ruling 7);
    - `_goal_row` unchanged (ruling 12).
  - §5.3: the two cases and the reruns (ruling 16).

- [ ] **Step 7: Commit.** Commit any gate fixes with explicit paths first, each with its own test. Then:

```bash
git add docs/superpowers/specs/2026-10-22-expenses-funds-design.md
git diff --cached --stat
git commit -m "docs(expenses): mark the funds spec's plan-2 rulings

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  Then hand back to the controller for the merge. Deploy the server **before** any client build ships. A new client always sends `fund`, which an older server's `ExpenseIn` would ignore, so a fund picked against it would silently go nowhere. No tag, no Play upload, and no push type turned on: those are the owner's decisions.

---

## Self-review

**Spec coverage.**
- §1.2:
  - `Expense.fund` → Task 1 Step 3;
  - the `model_fields_set` rule → Task 1 Step 5 and its test `test_an_edit_that_omits_fund_keeps_it_and_an_explicit_null_clears_it`;
  - the fund must be the user's, in the expense's currency → `check_expense_fund` and `test_an_expense_is_paid_from_one_of_the_users_funds_in_its_currency`;
  - deleting a goal leaves its expenses' `fund` → `test_a_deleted_goals_expenses_stay_out_of_the_budget` and the month test's second half;
  - the Undo carries the fund → `test_a_restore_brings_the_fund_back_even_once_its_goal_is_gone`, and both clients' "a restore sends the deleted row's fund back".
- §2:
  - unlinked progress less spent, which may go below 0 → Task 3, `test_a_funds_spending_comes_off_its_contributions_but_never_off_a_linked_balance` and `test_a_funds_progress_is_what_went_in_less_what_it_paid_for`.
- §3:
  - `ExpenseIn`/`ExpenseOut` `fund`, `fund_name` → Task 1;
  - `GoalOut.spent` → Task 3;
  - the budget figures exclude fund expenses → Task 2.
- §4.5:
  - the editor's fund row → Tasks 6 and 7;
  - the list's mark → Tasks 6 and 7, and "a fund's expense says which fund paid for it…";
  - the budget exclusion → Task 2;
  - the budget editor's hint as a budget figure (owner proxy's review) → Task 2's `previous_spent`, Tasks 6 and 7, and the reworked hint test in `ExpensesScreenTest`;
  - the goal sheet's spent line → Tasks 5–7;
  - a deleted goal's expenses → Task 1, Task 2, and the "Deleted fund" chip.
- §5.1 `log(fund=…)` → Task 4.
- §5.3's plan-2 cases → Task 4 Step 5 and Task 8 Step 3.
- §6:
  - the privacy page and `dataUse` are unchanged → ruling 15 and Task 8 Step 5.
- §7:
  - the plan-2 server tests → Tasks 1–4;
  - the ported client tests → Task 5;
  - the Compose tests → Task 6;
  - the device check → Task 8 Step 2.
- Q16 (derived, not mirrored): `fund_sums` reads the expenses at read time, and no withdrawal row is ever written. `test_a_funds_progress_is_what_went_in_less_what_it_paid_for` deletes and restores an expense with no sync.

**Placeholder scan.**
- No "TBD" or "similar to Task N".
- Every code step carries its code. Every test step carries its test, with the exact command and the expected failure.
- Two steps describe mechanical edits in prose because the code around them stays as it is:
  - the fixture table in Task 3 Step 1;
  - the fixture list in Task 5 Step 3.
  Each names the exact old and new text.

**Type consistency.**
- Server names:
  - `check_expense_fund(ctx, before, fund, currency)`, `fund_names(ctx)`, `names_of(rows)` and `fund_option(row)` are used in Tasks 1 and 4 as defined in Task 1;
  - `fund_sums(ctx)`, `spent_of(goal, sums)`, `progress(goal, account, spent)`, `to_goal_out(row, accounts, today, sums)` and `order_goals(rows, accounts, sums)` are used in Tasks 3 and 4 as defined in Task 3;
  - `totals(ctx, month, *, budgeted=False)` and `month_budgets(ctx, month, today)` are used in Tasks 2 and 4 as defined in Task 2;
  - `CurrencyBudget.previous_spent` (Task 2) is generated as Kotlin `previousSpent` and TS `previous_spent` (Task 5), and read by Tasks 6 and 7's budget editors.
- Clients:
  - Kotlin `ExpenseDraft.fund`, `withCurrency(code, funds)`, `fundsIn(funds, currency)`, `ExpensesContent.funds`, `open()` and `spentShown(goal)` match their web twins `fund`, `draftWithCurrency(d, code, funds)`, `fundsIn(funds, currency)`, `ExpensesContent.funds`, `open()` and `spentShown(goal)`;
  - Task 6 consumes exactly the Kotlin names, and Task 7 exactly the web ones;
  - the generated `ExpenseUpdate(fund, …)` puts `fund` first, which is why every call site in Tasks 5–6 names it.
- The string keys in Task 6 Step 1 are the ones Task 6 Steps 4–6 and Task 7 read: `expenses_fund_field`, `expenses_fund_none`, `expenses_fund_deleted`, `expenses_from_fund`, `expenses_from_a_fund` and `expenses_goal_spent`. `expenses_bad_fund` (Task 1) is read by Task 5's `EXPENSES_MESSAGES`.
