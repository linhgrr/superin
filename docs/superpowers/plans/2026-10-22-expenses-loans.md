# Expenses Phase 2 · Plan 2 — Lending: loans, repayments and due pushes — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expenses also tracks money lent to people and borrowed from them. A loan keeps a list of repayments, and what remains is derived from them. Open loans count in the net worth, in today's totals and in every one of the 12 month points. The Assets view gains a "Lent / Borrowed" card with due pills and a one-tap "Repaid", and a collapsed "Done (N)" list. One loan sheet adds, edits and deletes (with Undo). Chat can lend, repay and list loans, and a loan card shows the result. A due-date push comes from a trigger, behind a per-type gate that replaces `BUDGET_PUSHES` and stays empty in this plan. All of this ships on Android and web.

**Architecture:**
- **Server:**
  - One new collection, `expenses.loans`: one document per loan, its repayments embedded, oldest first. `remaining` is never stored.
  - `apps/expenses/service/loans.py` (new) holds the storage rules: `remaining()`, the date and over-repayment checks, the repayment cap, create, the whole-loan edit, repay, delete and restore, the view's order and the people list.
  - `ledger.py` adds the loan term to `net_at`, `net_figures` and `asset_currencies`: lent remaining is an asset, borrowed remaining a debt. `GET /assets` gains `loans` and `people`.
  - Five endpoints: `POST /loans`, `PUT /loans/{id}`, `POST /loans/{id}/repay`, `DELETE /loans/{id}`, `POST /loans/{id}/restore`.
  - `triggers.py`: `LIVE_PUSH_TYPES: frozenset[str] = frozenset()` replaces `BUDGET_PUSHES`. Every trigger's events are filtered through it, and a trigger whose types are all off returns before any query. `loan_due_events` joins as the first entry of `TRIGGERS`.
  - Three tools: `expenses.lend`, `expenses.repay` and `expenses.loans`. Lend and repay share one loan card with exactly 8 params. `expenses.net_worth` gains the open loans, and `expenses.log`'s description learns that a loan is not an expense.
- **Clients:**
  - The Assets view gains the loans card after the Debts group: open rows, then "＋ Lend / borrow", then "Done (N)", which expands to the settled rows. Every item is keyed (`assets-loans`, `assets-loans-add`, `assets-loans-done`, `loan-<id>`) and moves with `rowMotion()` on Android and with keyed `motion.div`s under `AnimatePresence` on web, as plan 1's account rows do.
  - One loan sheet: direction, person with suggestions from `people`, amount, currency, date, an optional due date, note, the repayment rows, then Delete and Save.
  - `Content` opens the loan's sheet for `loan=<id>` and for a loan card. The push words itself by direction and by due versus overdue.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-21-expenses-assets-design.md`: §1.3 (loans), the loan parts of §2 (the loan term in the net, the totals and the 12 points), §3 (the loan endpoints, `loans` and `people` in `AssetsOut`), §4.2 (the "Lent / Borrowed" card, due pills, one-tap "Repaid", the collapsed "Done (N)"), §4.4 (the loan sheet), §4.5 (`loan=`), §4.6 (the loan motion), §5.1 (`lend`, `repay`, `loans`), §5.2 (the loan card), §5.3 (the lending eval cases), §6 in full, §7 (the plan-2 tests), §8 (the loan half of the privacy text, the FCM line, `dataUse`). Read the spec's "(plan 1)" amendments too. Plan 1 (`docs/superpowers/plans/2026-10-21-expenses-accounts.md`, merged as `b0cddff7`) built everything this plan extends: `accounts.py`, `ledger.net_figures`, `AssetsViewModel`, `AssetsView.kt`, `AccountSheet.kt`, the net-worth card, `tools/evals/tool_routing.py`. Read the spec and this plan's Global Constraints before any task.

## Global Constraints

- Repo rules in `AGENTS.md` are binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - Never hand-edit a `generated/` folder. Run `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api`.
  - Errors are `AppError("expenses_…")`. Each new code (`expenses_repay_over`, `expenses_repay_before_loan`, `expenses_repayments_full`) gets an EN string in `values/`, a VI string in `values-vi/`, and an entry in both clients' `EXPENSES_MESSAGES`, and goes through codegen.
  - The backend never emits prose. A card's `title` is the person's name, which is data.
  - **Two clients:** `tools/lint/check_parity.py` must stay green. A Kotlin test with a web port keeps its exact title there. A Kotlin test in a file some web test names (`AssetsViewModelTest.kt`, `AssetsLogicTest.kt`, `ExpensesAppEntryTest.kt`, `ExpensesChatCardTest.kt`, and the new `LoanLogicTest.kt`) that the web cannot port gets a `parity_exceptions.txt` line with the reason "Compose UI test; the web has no component tests". A Kotlin file no web test names (`LoanSheetTest.kt`, `ExpensesScreenTest.kt`) gets no line: the lint refuses a line for an unpaired file.
- Model-facing text (tool names, descriptions) is English literals and stays ASCII: the lending phrases are written unaccented ("cho Nam muon 500k", "Nam no toi 500k", "muon Lan 2tr", "Nam tra 200k roi"). Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`. Vietnamese says **"cho vay"** for lend, **"đi vay"** for borrow, **"khoản vay"** for a loan, **"lần trả"** for a repayment, **"Hạn trả"** for the due date (and "hẹn trả" only as the verb inside push sentences) and **"quá hạn"** for overdue. There is no literal in `Text(`. Shared text goes through Android's `strings.xml`, and codegen copies it to `web/src/generated/strings`.
- Colours come only from `MaterialTheme.colorScheme` / `SuperinTheme.colors`, and on web from the theme classes. Text styles come from typography and gaps from `Spacing`. Every UI state change animates (owner rule): loan rows arriving, leaving and moving between open and done (`rowMotion()` on Android, keyed `motion.div` with `itemMotion` on web), the "Done (N)" list expanding and collapsing, its chevron turning, the due pill's colour, the suggestions and repayment rows coming and going (`AnimatedRow`).
- **The Store pattern (memory note `in-screen-segments-like-store.md`).** The title and the switch are fixed items. A loan row is one keyed item, and the card's other pieces are keyed `assets-loans`, `assets-loans-add` and `assets-loans-done`. Nothing in the loans card is a page slide.
  - **Android:** `loan-<id>` is a LazyColumn item.
  - **Web:** each row is a `loan-<id>` keyed `motion.div`. An open row sits inside the `assets-loans` ViewItem, beside the `assets-loans-add` motion.div. A settled row sits inside the `assets-loans-done` ViewItem.
- Every screen is a `<X>Route` + `<X>Screen` pair, and a Screen never receives a ViewModel. Views, sheets and cards have light and dark `@Preview`s.
- No new Gradle, npm or Python dependency.
- Prod Mongo is 4.4: no 5.0+ operators.
- **No model with a defaulted field is used as both a request body and a response.** `LoanDeleted` is both, and so are the `LoanOut` and `Repayment` inside it, so every field in them is required. `LoanIn` and `RepayIn` have no default either: the generated Kotlin leaves a defaulted property out of the body. `AssetsOut` stays response-only, its two new fields required.
- Money is a decimal string on the wire and is never a float or double in any client. Server maths uses `Decimal`; every amount the server stores goes through `budgets.plain_amount`, so `str()` never gives an exponent.
- **Loan rules (spec §1.3, §2, with this plan's rulings):**
  - A person is 1..60 characters, trimmed; a note at most 200, and an empty note is stored as none.
  - `direction` is `lent` (the person owes the user) or `borrowed` (the user owes the person), a pattern-checked string, not an enum.
  - `amount` and each repayment's amount are `Amount` (> 0, 2 decimals, 12 digits).
  - `remaining = amount − Σ repayments`; `settled` means remaining is 0. A sum above the amount → 422 `expenses_repay_over`.
  - Every write's date goes through `accounts.check_day`: later than server UTC today + 1 → 422 `expenses_future_date`; before 2000-01-01 → 422 `expenses_date_too_old`. That covers the loan's `date`, every repayment's `date` and `RepayIn.date`. `due` may be any date.
  - A repayment dated before the loan → 422 `expenses_repay_before_loan` (deviation 1).
  - At most 200 repayments a loan (`REPAYMENT_CAP`); a repayment past it → 409 `expenses_repayments_full` (deviation 1).
  - Loan remaining at D, for a loan dated ≤ D: `amount − Σ repayments dated ≤ D`. Lent remaining is an asset, borrowed remaining a debt. A loan dated by D makes D's point non-null, even settled.
  - `assets_total` adds every lent loan's remaining, `debts_total` every borrowed one's; `currencies` counts loans as rows, settled ones too.
- **Push rules (spec §6):** `LIVE_PUSH_TYPES` stays `frozenset()` in this plan, so no push type is live; tests monkeypatch it. The loan event is `expenses_loan_due`, key `loan:{id}:{due}`, params `loanId, person, direction, remaining, currency, due`, only between 08:00 and 21:00 local, only for an open loan with `due ≤ today`, and never for one overdue by more than 364 days (deviation 3). Never use the param names `type` or `app_id`: `_templated_payload` overwrites them.
- **Old Android builds are safe:** the new endpoints are unknown to them, an old build's card falls back to `DefaultChatCard`, kotlinx ignores the new `AssetsOut` keys (`PlatformJson` has `ignoreUnknownKeys`), and no old build is sent `expenses_loan_due` because the gate is empty.
- Stage explicit paths only (`git add <paths>`), and check `git diff --cached --stat` before each commit. Never commit `app-marketing-context.md`. Write conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Kotlin work goes through kta-* tooling when the implementer has it: `@Composable` code → `kta-compose-developer`, Kotlin tests → `kta-unit-test`, and every Kotlin diff gets `kta-code-review`. Every implementer invokes `ponytail:ponytail` before writing code when it is available. Otherwise follow this plan's code and the module's existing style.
- **Environment (this Windows machine):**
  - **pytest:** run it against a private Mongo, never :27019 (the gate's) or a port another session holds: `docker run -d --rm --name superin-loans-mongo -p 27025:27017 mongo:7`, then `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`.
  - **Gradle:** run it unsandboxed, as `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. Without the option it fails with "Unable to establish loopback connection".
  - **Web:** run `cd web && npm run typecheck && npm run lint && npm test`.
  - **Parity lint:** run `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands, so run plain single commands.
- **Deliberate deviations from the spec, settled while writing this plan.** The spec is amended in the same commit as this plan and marks each one "(plan 2)":
  1. **Two more loan errors (§1.3).** A repayment dated before its loan → 422 `expenses_repay_before_loan`: the spec states the rule and names no code. A loan holds at most 200 repayments (`REPAYMENT_CAP`, `ponytail:`); one more → 409 `expenses_repayments_full`. The cap bounds the restore body, which is the client's word, as plan 1's `SNAPSHOT_CAP` does.
  2. **Orders (§3).** `AssetsOut.loans` lists the open loans first, by due date with the soonest first and undated ones last, ties oldest first; then the settled ones, newest first. `people` lists each name once, ignoring case, accents and spacing, newest loan first, in the spelling of that newest loan.
  3. **An overdue horizon (§6).** A loan overdue by more than 364 days sends nothing. The platform's dedup row (`NotifiedEvent`) expires after 365 days, so without the horizon an open loan a year overdue would push again once a year, and "nothing repeats" would break.
  4. **What opens the loan (§4.5, §5.2, §6).** `Content` opens Assets for `loan=<id>` and for a loan card's own params (an `event` of `loan_added` or `repaid`), whose loan is `loanId`; so the card keeps exactly its 8 params. The push's tap carries `view=assets`, `loan` and `currency`, and the card's `currency` is read too: the view's first open asks for the loan's currency, because `loan=<id>` opens the sheet only when the id is among the loaded view's loans, as `account=<id>` does.
  5. **Undo for the one-tap Repaid (§4.2).** "Repaid" records the whole remaining amount at once, and the snackbar then offers Undo, which PUTs the loan back as it was. A write one tap makes gets an Undo, as a delete does.
  6. **Push wording (§6).** The title is "Repayment due today" / "Hạn trả hôm nay", or "Repayment overdue" / "Quá hạn trả". An Android push body cannot be a plural resource, so each overdue body has a `_one` and an `_other` string, picked by `days == 1`; Vietnamese words both alike. The number of days is counted on the device from `due` to its own today, so a push the quota delayed still reads right.
  7. **Open loans only by default (§5.1).** `expenses.net_worth`'s `loans` lists a currency's open loans, and `expenses.loans` lists open ones unless `include_settled`. `expenses.repay` matches a person among open loans only; an id matches any loan, and a settled one answers `repay_over`.
  8. **Rows (§4.2).** The due pill is neutral for "N days left" (from 7 days out), tint for "today" and red for "N days overdue"; it fades between them. A borrowed row's amount is red, as a debt's. A settled row reads "Nam paid you back" / "You paid Lan back" with the loan's amount and has no pill and no "Repaid". The tile shows the person's initial.
  9. **The add row stays (§4.2).** "＋ Lend / borrow" ends the open rows even when there are loans: the accessory adds an account, so without it a second loan could only come from chat. With no loan at all, it is the card's only row, as the spec says.
  10. **The loan sheet (§4.4).** The currency can change on an edit (PUT takes the whole loan). The person field suggests up to 4 names from `people` that contain what is typed, ignoring case and accents. "＋ Add repayment" adds a row for what still remains, dated today. The due date is optional: a row reading "None" until one is picked, and a remove control once it is set. The loan date and repayment dates cannot be in the future; a repayment cannot be before the loan.
  11. **`dataUse` (§8).** `expenses_data_assets` becomes "The accounts and balances you track, and what you lend and borrow, with the names you give the people involved", and `expenses_data_push` adds loan due-date reminders, as the privacy page's FCM item does.

---

## File structure

```
apps/expenses/
  app.toml                              collections += "expenses.loans"
  service/models.py                     LoanPerson, LoanNote, LoanDirection, REPAYMENT_CAP; Repayment; ExpenseLoan document;
                                        LoanIn, RepayIn, LoanOut, LoanDeleted; AssetsOut += loans, people
  service/loans.py           (new)      LENT, BORROWED, remaining(), to_loan_out(), check_loan(), user_loans(), order_loans(),
                                        people_of(), find_loan(), find_loans(), create/edit/repay/delete/restore
  service/ledger.py                     loan_left_at(); net_at/net_figures/asset_currencies take loans; assets_out adds loans and
                                        people; CurrencyNet.loans
  service/api.py                        POST /loans; PUT /loans/{id}; POST /loans/{id}/repay; DELETE /loans/{id};
                                        POST /loans/{id}/restore
  service/triggers.py                   LIVE_PUSH_TYPES (replaces BUDGET_PUSHES), BUDGET_TYPES, LOAN_DUE, loan_due_warnings(),
                                        loan_due_events(); TRIGGERS = [loan_due_events, budget_events]
  service/tools.py                      expenses.lend / repay / loans; loan card; net_worth loans; log description += loans
  tests/test_expenses_assets_math.py    the loan term
  tests/test_expenses_loans.py     (new)   storage rules, REST, isolation, erasure, schemas
  tests/test_expenses_triggers.py       the gate, the loan trigger, the scan order
  tests/test_expenses_tools.py          loan tools, card params, descriptions
  ui/src/main/kotlin/ExpensesApi.kt     createLoan(), saveLoan(), repayLoan(), deleteLoan(), restoreLoan(); 3 error codes
  ui/src/main/kotlin/AssetsViewModel.kt createLoan, saveLoan, repayLoan, deleteLoan, restoreLoan
  ui/src/main/kotlin/LoanLogic.kt    (new)   LENT/BORROWED, parseLoanAmount, LoanDraft, RepaymentDraft, DueState, dueState,
                                        open/settled lists, repaidOf, repayAll, LoanOut.toInput, personSuggestions, foldName,
                                        overdueDays
  ui/src/main/kotlin/LoansView.kt    (new)   loanItems(), LoanRow, DuePill, DoneToggle
  ui/src/main/kotlin/LoanSheet.kt    (new)   LoanSheet
  ui/src/main/kotlin/AssetsView.kt      assetsItems takes today, the loans' state and callbacks; empty state's third button;
                                        previews carry loans
  ui/src/main/kotlin/ExpensesScreen.kt  loan sheet state and wiring, Repaid with Undo, the Done toggle, pendingLoan
  ui/src/main/kotlin/ExpensesAppEntry.kt  AssetsTarget.loan, LOAN_EVENTS, assetsTargetOf, loanDueNotification, 3 tool labels,
                                        loan card dispatch
  ui/src/main/kotlin/ExpensesChatCard.kt  LoanCard, loanCardOf, LoanChatCard
  ui/src/main/kotlin/ExpenseEditor.kt   ExpenseDatePickerDialog takes earliest and allowFuture
  ui/src/main/res/values{,-vi}/strings.xml  loan strings; dataUse lines
  ui/src/test/kotlin/…                  LoanLogicTest, LoanSheetTest (new); AssetsViewModelTest, ExpensesAppEntryTest,
                                        ExpensesChatCardTest, ExpensesScreenTest extended
server/legal/privacy.html               EN + VI: lending in "Data we collect", the FCM loan item; effective date
tools/evals/tool_routing.py             lending cases; State knows loans; a case may seed loans and must ask
tools/lint/parity_exceptions.txt        Compose-only tests in paired files
web/src/platform/snapshots.ts           SNAPSHOT_VERSION 3: AssetsOut changed shape
web/src/apps/expenses/                  expensesApi, expensesLogic (the LoanLogic.kt port, loanCardOf, loanDueNotification),
                                        AssetsController, AssetsView.tsx (loanItems), LoansView.tsx (new: LoanRow, DoneToggle),
                                        LoanSheet.tsx (new), LoanChatCard.tsx (new), ExpensesScreen, ExpensesChatCard; tests
web/src/platform/ui/DateTimeRows.tsx    DateRow takes min, and a null value with a placeholder (the optional due date)
```

---
### Task 1: Server — loan data, the storage rules and the loan term in the net

**Files:**
- Modify: `apps/expenses/service/models.py`, `apps/expenses/service/ledger.py`, `apps/expenses/app.toml`
- Create: `apps/expenses/service/loans.py`
- Test: `apps/expenses/tests/test_expenses_assets_math.py` (append), `apps/expenses/tests/test_expenses_loans.py` (new, the storage part; Task 2 appends the REST tests)

**Interfaces:**
- Consumes (plan 1 and Phase 1): `accounts.check_day(day) -> None` (raises `expenses_future_date` / `expenses_date_too_old`), `budgets.plain_amount(Decimal) -> Decimal`, `categories.plain(str) -> str`, `models.to_mongo`, `models.ObjectIdStr`, `models.Money`, `models.Amount`, `models.Currency`, `models.Day`, `ledger.value_at`, `ledger.month_ends`, `ledger.NetFigures`, `ledger.pick_currency`, `accounts.user_accounts`, `accounts.account_history`, `accounts.to_account_out`.
- Produces (Tasks 2–4 rely on these exact names):
  - `models.LoanPerson`, `models.LoanNote`, `models.LoanDirection`, `models.REPAYMENT_CAP = 200`.
  - `models.Repayment{amount, date}`; document `models.ExpenseLoan{user_id, person, direction, amount, currency, date, due, note, repayments, created_at}` (`expenses.loans`).
  - `models.LoanIn{person, direction, amount, currency, date, due, note, repayments}`, `models.RepayIn{amount, date}`, `models.LoanOut{id, person, direction, amount, currency, date, due, note, repayments, remaining, settled}`, `models.LoanDeleted{id, loan, created_at}`; `models.AssetsOut` gains `loans: list[LoanOut]` and `people: list[str]`.
  - `loans.LENT = "lent"`, `loans.BORROWED = "borrowed"`, `loans.remaining(loan) -> Decimal`, `loans.to_loan_out(row) -> LoanOut`, `loans.check_loan(body: LoanIn) -> None` (raises).
  - `loans.user_loans(ctx) -> list[ExpenseLoan]` (oldest first), `loans.order_loans(rows) -> list`, `loans.people_of(rows) -> list[str]`.
  - `loans.find_loan(ctx, loan_id) -> ExpenseLoan` (raises 404), `loans.find_loans(rows, text) -> list[ExpenseLoan]`.
  - `loans.create_loan(ctx, body: LoanIn) -> ExpenseLoan`, `loans.edit_loan(ctx, loan_id, body: LoanIn) -> ExpenseLoan`, `loans.repay(ctx, row, amount: Decimal, day: date) -> ExpenseLoan`, `loans.delete_loan(ctx, loan_id) -> LoanDeleted`, `loans.restore_loan(ctx, loan_id, body: LoanDeleted) -> ExpenseLoan`.
  - `ledger.loan_left_at(loan, day) -> Decimal | None`; `ledger.net_at(accounts, history, day, loans=())`; `ledger.net_figures(accounts, history, today, loans=())`; `ledger.asset_currencies(accounts, loans=())`; `ledger.CurrencyNet{currency, accounts, figures, loans}`; `ledger.assets_out` fills `loans` and `people`.

- [ ] **Step 1: Write the failing maths tests**

Append to `apps/expenses/tests/test_expenses_assets_math.py`:

```python
def loan(direction: str, amount: str, day: str, *repayments: tuple[str, str], currency: str = "VND"):
    """A loan as ledger reads it: its date, its amount and its repayments, each (amount, date)."""
    return SimpleNamespace(
        direction=direction,
        amount=Decimal(amount),
        date=date.fromisoformat(day),
        currency=currency,
        repayments=[SimpleNamespace(amount=Decimal(a), date=date.fromisoformat(d)) for a, d in repayments],
    )


async def test_a_loans_remaining_at_a_date_counts_only_the_repayments_dated_by_then(expenses_client):
    lent = loan("lent", "5000000", "2026-08-10", ("2000000", "2026-09-05"), ("1000000", "2026-10-02"))
    at = ledger().loan_left_at
    assert at(lent, date(2026, 8, 9)) is None
    assert at(lent, date(2026, 8, 31)) == Decimal(5000000)
    assert at(lent, date(2026, 9, 30)) == Decimal(3000000)
    assert at(lent, TODAY) == Decimal(2000000)


async def test_lent_counts_as_an_asset_and_borrowed_as_a_debt_in_every_point(expenses_client):
    accounts = [account("a", "asset", "10000000")]
    h = {"a": history(("2026-09-15", "10000000"))}
    loans = [
        loan("lent", "5000000", "2026-08-10", ("2000000", "2026-10-02")),
        loan("borrowed", "1000000", "2026-10-01"),
    ]
    f = ledger().net_figures(accounts, h, TODAY, loans)
    # July: nothing yet. August: the 5M lent alone. September: + VCB's 10M. October: 10M + 3M lent - 1M borrowed.
    assert [p.net for p in f.months[8:]] == [None, Decimal(5000000), Decimal(15000000), Decimal(12000000)]
    assert (f.net, f.assets_total, f.debts_total) == (Decimal(12000000), Decimal(13000000), Decimal(1000000))
    assert f.change_vs_last_month == Decimal(-3000000)


async def test_a_settled_loan_leaves_the_net_but_still_dates_the_line(expenses_client):
    loans = [loan("lent", "500000", "2026-09-01", ("500000", "2026-10-03"))]
    f = ledger().net_figures([], {}, TODAY, loans)
    assert [p.net for p in f.months[9:]] == [None, Decimal(500000), Decimal(0)]
    assert (f.net, f.assets_total, f.debts_total) == (0, 0, 0)
    assert f.change_vs_last_month == Decimal(-500000)


async def test_currencies_count_loans_as_rows_settled_ones_too(expenses_client):
    accounts = [account("1", "asset", "1", "VND")]
    loans = [
        loan("lent", "1", "2026-10-01", currency="USD"),
        loan("borrowed", "1", "2026-10-01", ("1", "2026-10-02"), currency="USD"),
    ]
    assert ledger().asset_currencies(accounts, loans) == ["USD", "VND"]
    assert ledger().asset_currencies([], loans) == ["USD"]
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_assets_math.py -q -p no:cacheprovider`
Expected: the four new tests FAIL (`loan_left_at` does not exist; `net_figures` takes no `loans`). Plan 1's tests still pass.

- [ ] **Step 2: Write the failing storage tests**

Create `apps/expenses/tests/test_expenses_loans.py`:

```python
import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from types import SimpleNamespace

import pytest

from server.sdk import AppContext, AppError

ZONE = "Asia/Ho_Chi_Minh"


def loans():
    return sys.modules["superin_apps.expenses.service.loans"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def paid(amount: str, day: date) -> dict:
    return {"amount": Decimal(amount), "date": day}


def loan_in(**overrides):
    fields = {
        "person": "Nam",
        "direction": "lent",
        "amount": Decimal("5000000"),
        "currency": "VND",
        "date": utc_today() - timedelta(days=30),
        "due": None,
        "note": None,
        "repayments": [],
    }
    return models().LoanIn(**(fields | overrides))


async def test_what_remains_is_the_amount_less_the_repayments_listed_oldest_first(expenses_client, expenses_user):
    l, c, t = loans(), ctx(expenses_user), utc_today()
    row = await l.create_loan(
        c, loan_in(repayments=[paid("1000000", t - timedelta(days=5)), paid("500000", t - timedelta(days=20))])
    )
    assert [r.date for r in row.repayments] == [t - timedelta(days=20), t - timedelta(days=5)]
    out = l.to_loan_out(row)
    assert (out.remaining, out.settled) == (Decimal(3500000), False)
    done = l.to_loan_out(await l.repay(c, row, Decimal("3500000"), t))
    assert (done.remaining, done.settled) == (Decimal(0), True)


async def test_a_repayment_never_goes_over_nor_before_the_loan_nor_into_the_future(expenses_client, expenses_user):
    l, c, t = loans(), ctx(expenses_user), utc_today()
    row = await l.create_loan(c, loan_in(amount=Decimal("100")))
    for amount, day, code in [
        ("100.01", t, "expenses_repay_over"),
        ("1", t - timedelta(days=31), "expenses_repay_before_loan"),
        ("1", t + timedelta(days=2), "expenses_future_date"),
    ]:
        with pytest.raises(AppError) as e:
            await l.repay(c, row, Decimal(amount), day)
        assert e.value.code == code, amount
    for body, code in [
        (loan_in(amount=Decimal("100"), repayments=[paid("60", t), paid("41", t)]), "expenses_repay_over"),
        (loan_in(repayments=[paid("1", t - timedelta(days=31))]), "expenses_repay_before_loan"),
        (loan_in(repayments=[paid("1", t + timedelta(days=2))]), "expenses_future_date"),
        (loan_in(date=date(1999, 12, 31)), "expenses_date_too_old"),
        (loan_in(date=t + timedelta(days=2)), "expenses_future_date"),
    ]:
        with pytest.raises(AppError) as e:
            await l.create_loan(c, body)
        assert e.value.code == code
    # A due date may be any day, past or far ahead.
    assert (await l.create_loan(c, loan_in(due=t + timedelta(days=4000)))).due == t + timedelta(days=4000)
    assert (await l.create_loan(c, loan_in(due=date(2001, 1, 1)))).due == date(2001, 1, 1)


async def test_a_loan_takes_at_most_the_cap_of_repayments(expenses_client, expenses_user, monkeypatch):
    l, c, t = loans(), ctx(expenses_user), utc_today()
    monkeypatch.setattr(l, "REPAYMENT_CAP", 2)
    row = await l.create_loan(c, loan_in())
    row = await l.repay(c, row, Decimal("1"), t)
    row = await l.repay(c, row, Decimal("1"), t)
    with pytest.raises(AppError) as e:
        await l.repay(c, row, Decimal("1"), t)
    assert (e.value.code, e.value.status_code) == ("expenses_repayments_full", 409)
    assert models().REPAYMENT_CAP == 200


async def test_an_amount_written_with_an_exponent_is_stored_plain_and_an_empty_note_is_none(
    expenses_client, expenses_user
):
    l, c, t = loans(), ctx(expenses_user), utc_today()
    row = await l.create_loan(c, loan_in(amount=Decimal("5E+6"), note="  ", repayments=[paid("1E+6", t)]))
    assert (str(row.amount), str(row.repayments[0].amount), row.note) == ("5000000", "1000000", None)
    assert str(l.to_loan_out(row).remaining) == "4000000"


async def test_an_edit_replaces_the_whole_loan(expenses_client, expenses_user):
    l, c, t = loans(), ctx(expenses_user), utc_today()
    row = await l.create_loan(c, loan_in(repayments=[paid("1000000", t)]))
    body = loan_in(person="Nam B", direction="borrowed", currency="USD", amount=Decimal("300"), due=t, note="tiền nhà")
    edited = await l.edit_loan(c, str(row.id), body)
    assert (edited.person, edited.direction, edited.currency, edited.amount, edited.due, edited.note) == (
        "Nam B",
        "borrowed",
        "USD",
        Decimal(300),
        t,
        "tiền nhà",
    )
    assert edited.repayments == [] and edited.created_at == row.created_at
    with pytest.raises(AppError) as e:
        await l.edit_loan(c, "f" * 24, body)
    assert e.value.code == "expenses_not_found"


async def test_loan_storage_is_per_user(expenses_client, expenses_user):
    l = loans()
    row = await l.create_loan(ctx(expenses_user), loan_in())
    assert await l.user_loans(ctx("someone-else")) == []
    with pytest.raises(AppError) as e:
        await l.find_loan(ctx("someone-else"), str(row.id))
    assert e.value.code == "expenses_not_found"


def stub(person: str, created: int, amount: str = "10", repaid: str = "0", due: date | None = None):
    """A loan as order_loans, people_of and find_loans read it."""
    return SimpleNamespace(
        id=f"{created:024d}",
        person=person,
        amount=Decimal(amount),
        repayments=[SimpleNamespace(amount=Decimal(repaid), date=date(2026, 10, 1))] if repaid != "0" else [],
        due=due,
        created_at=datetime(2026, 10, created, tzinfo=UTC),
    )


async def test_open_loans_come_soonest_due_first_then_settled_ones_newest_first(expenses_client):
    rows = [
        stub("A", 1),
        stub("B", 2, due=date(2026, 10, 30)),
        stub("C", 3, repaid="10"),
        stub("D", 4, due=date(2026, 10, 10)),
        stub("E", 5, repaid="10"),
        stub("F", 6),
    ]
    assert [r.person for r in loans().order_loans(rows)] == ["D", "B", "A", "F", "E", "C"]


async def test_people_are_listed_once_each_newest_first(expenses_client):
    rows = [stub("Nam", 1), stub("Lan", 2), stub("nám ", 3), stub("Hùng", 4)]
    assert loans().people_of(rows) == ["Hùng", "nám ", "Lan"]


async def test_a_loan_is_found_by_id_or_by_an_open_loans_person(expenses_client):
    rows = [stub("Hùng", 1), stub("Hung", 2, repaid="10"), stub("Lan", 3)]
    find = loans().find_loans
    assert [r.id for r in find(rows, "hung")] == [rows[0].id]
    assert find(rows, rows[1].id) == [rows[1]]  # an id finds a settled loan too
    assert find(rows, "Nam") == []
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_loans.py -q -p no:cacheprovider`
Expected: FAIL: `superin_apps.expenses.service.loans` is not in `sys.modules` (KeyError).

- [ ] **Step 3: Models**

In `apps/expenses/service/models.py`:

After `Day = date`, add:

```python
# A loan (spec §1.3). The person is free text, as the user named them: no contacts.
LoanPerson = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=60)]
# Empty is no note: loans.py stores it as None.
LoanNote = Annotated[str, StringConstraints(strip_whitespace=True, max_length=200)]
# lent: the person owes the user; borrowed: the user owes the person. A pattern-checked string, not an enum, as
# AccountKind (plan 1 deviation 6).
LoanDirection = Annotated[str, Field(pattern=r"^(lent|borrowed)$")]
# ponytail: caps one loan's repayments (plan 2 deviation 1). One more is refused (expenses_repayments_full), so a delete
# can always hand the whole loan back; a restore body is the client's word, so it is bounded too.
REPAYMENT_CAP = 200


class Repayment(BaseModel):
    """One repayment of a loan (spec §1.3): stored inside the loan, sent in LoanIn and answered in LoanOut. Both a
    request and a response field: no default."""

    amount: Amount
    # The user's local date; never before the loan's, never in the future.
    date: Day
```

After the `AccountSnapshot` document, add:

```python
class ExpenseLoan(Document):
    """Money lent to someone or borrowed from them (spec §1.3). What remains is derived from the repayments, never
    stored, so it cannot drift from them. Nothing about a loan moves an account's balance."""

    user_id: str
    person: str
    direction: str
    amount: Money
    currency: str
    # The user's local date of the loan.
    date: Day
    # Any day, or none.
    due: Day | None = None
    note: str | None = None
    # Oldest first.
    repayments: list[Repayment] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.loans"
        # ponytail: no cap on loans and no position (spec §1.3); settled loans stay.
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]
```

Replace the `MonthNet` and `AssetsOut` classes with:

```python
class LoanIn(BaseModel):
    """POST /loans and PUT /loans/{id} (spec §3): the whole loan. Every field required, the nullable ones too: the
    generated Kotlin leaves a defaulted property out of the body."""

    person: LoanPerson
    direction: LoanDirection
    amount: Amount
    currency: Currency
    date: Day
    due: Day | None
    note: LoanNote | None
    repayments: Annotated[list[Repayment], Field(max_length=REPAYMENT_CAP)]


class RepayIn(BaseModel):
    """POST /loans/{id}/repay: one repayment more; the one-tap Repaid sends what remains, as of today."""

    amount: Amount
    date: Day


class LoanOut(BaseModel):
    """Also inside LoanDeleted, a request body: no defaulted field. `remaining` and `settled` are derived; a restore
    recomputes them."""

    id: str
    person: str
    direction: str
    amount: Money
    currency: str
    date: Day
    due: Day | None
    note: str | None
    repayments: Annotated[list[Repayment], Field(max_length=REPAYMENT_CAP)]
    remaining: Money
    settled: bool


class LoanDeleted(BaseModel):
    """What DELETE /loans/{id} answers and the only body its restore takes (spec §3). Every field required: it is both
    a response and a request body."""

    id: ObjectIdStr
    loan: LoanOut
    # Kept on restore, so the loan comes back in its place.
    created_at: UtcMillis


class MonthNet(BaseModel):
    month: str
    # None while nothing in this currency has a snapshot or a loan dated by the month's end (spec §2).
    net: Money | None


class AssetsOut(BaseModel):
    """GET /assets (spec §3). Response only."""

    # Every currency with an account or a loan, settled ones too: most rows first, then A-Z.
    currencies: list[str]
    # The requested one if listed, else currencies[0]; None with no account and no loan at all.
    currency: str | None
    net: Money
    assets_total: Money
    debts_total: Money
    change_vs_last_month: Money | None
    # 12, oldest first.
    months: list[MonthNet]
    # This currency's, assets first, then debts, each oldest first.
    accounts: list[AccountOut]
    # This currency's: open ones by due date, then settled ones, newest first (plan 2 deviation 2).
    loans: list[LoanOut]
    # Every person on any of the user's loans, once each, newest first: the loan sheet's suggestions.
    people: list[str]
```

Change the last line to:

```python
DOCUMENTS = [Expense, ExpenseCategory, ExpenseBudget, ExpenseAccount, AccountSnapshot, ExpenseLoan]
```

- [ ] **Step 4: The manifest**

In `apps/expenses/app.toml`, the collections line becomes:

```toml
collections = ["expenses.expenses", "expenses.categories", "expenses.budgets", "expenses.accounts", "expenses.snapshots", "expenses.loans"]
```

Account erasure (`server/loader.py`) walks this list, so a deleted user's loans go with the rest.

- [ ] **Step 5: `apps/expenses/service/loans.py`**

```python
"""Money lent and borrowed (spec §1.3, §2): a loan keeps its repayments, and what remains is derived from them, never
edited. Nothing here moves an account's balance: a loan is its own row in the net worth."""

from datetime import date
from decimal import Decimal

from pydantic import ValidationError

from server.sdk import AppContext, AppError

from .accounts import check_day
from .budgets import plain_amount
from .categories import plain
from .models import REPAYMENT_CAP, ExpenseLoan, LoanDeleted, LoanIn, LoanOut, Repayment, to_mongo

LENT = "lent"
BORROWED = "borrowed"


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def remaining(loan) -> Decimal:
    """What is still owed (spec §1.3): the amount less every repayment. 0 is settled."""
    return plain_amount(loan.amount - sum((r.amount for r in loan.repayments), Decimal(0)))


def to_loan_out(row: ExpenseLoan) -> LoanOut:
    left = remaining(row)
    return LoanOut(
        id=str(row.id),
        person=row.person,
        direction=row.direction,
        amount=row.amount,
        currency=row.currency,
        date=row.date,
        due=row.due,
        note=row.note,
        repayments=row.repayments,
        remaining=left,
        settled=left <= 0,
    )


def check_loan(body: LoanIn) -> None:
    """Spec §1.3, §2: no date in the future or before 2000, no repayment before the loan (plan 2 deviation 1), and
    never more repaid than lent."""
    check_day(body.date)
    for r in body.repayments:
        check_day(r.date)
        if r.date < body.date:
            raise AppError("expenses_repay_before_loan", status_code=422)
    if sum((r.amount for r in body.repayments), Decimal(0)) > body.amount:
        raise AppError("expenses_repay_over", status_code=422)


def _repayments(rows) -> list[dict]:
    # Oldest first, each amount plain: the stored list is what LoanOut answers.
    return [{"amount": plain_amount(r.amount), "date": r.date} for r in sorted(rows, key=lambda r: r.date)]


def _fields(body: LoanIn) -> dict:
    return {
        "person": body.person,
        "direction": body.direction,
        "amount": plain_amount(body.amount),
        "currency": body.currency,
        "date": body.date,
        "due": body.due,
        # An empty note is no note.
        "note": body.note or None,
        "repayments": _repayments(body.repayments),
    }


async def user_loans(ctx: AppContext) -> list[ExpenseLoan]:
    """Every loan of the user's, oldest first.

    ponytail: unbounded and read whole, as spec §1.3 allows; read only this currency's, or page the settled ones, if
    someone's list grows heavy.
    """
    return await ctx.repo(ExpenseLoan).find().sort("created_at", "_id").to_list()


def order_loans(rows: list) -> list:
    """As the view lists them (plan 2 deviation 2): open ones by due date, soonest first and undated last, ties oldest
    first; then the settled ones, newest first."""
    open_ = sorted(
        (r for r in rows if remaining(r) > 0),
        key=lambda r: (r.due is None, r.due or date.max, r.created_at),
    )
    done = sorted((r for r in rows if remaining(r) <= 0), key=lambda r: r.created_at, reverse=True)
    return open_ + done


def people_of(rows: list) -> list[str]:
    """Every person named on a loan, once per name ignoring case, accents and spacing, newest loan first, in that loan's
    spelling (plan 2 deviation 2)."""
    seen: set[str] = set()
    out: list[str] = []
    for r in sorted(rows, key=lambda r: r.created_at, reverse=True):
        key = plain(r.person)
        if key not in seen:
            seen.add(key)
            out.append(r.person)
    return out


async def find_loan(ctx: AppContext, loan_id: str) -> ExpenseLoan:
    row = await ctx.repo(ExpenseLoan).get(loan_id)
    if row is None:
        raise _not_found()
    return row


def find_loans(rows: list, text: str) -> list:
    """A loan by its id, settled or not; else every open loan of the person named, matched ignoring case, accents and
    spacing, as an account's name is (spec §5.1). Names are not unique, so this may be several."""
    by_id = [r for r in rows if str(r.id) == text]
    if by_id:
        return by_id
    wanted = plain(text)
    return [r for r in rows if plain(r.person) == wanted and remaining(r) > 0]


async def create_loan(ctx: AppContext, body: LoanIn) -> ExpenseLoan:
    check_loan(body)
    return await ctx.repo(ExpenseLoan).insert(**_fields(body))


async def edit_loan(ctx: AppContext, loan_id: str, body: LoanIn) -> ExpenseLoan:
    """PUT: the whole loan, repayments included (spec §4.4). The currency may change: a loan is no account."""
    check_loan(body)
    row = await ctx.repo(ExpenseLoan).update(loan_id, to_mongo(_fields(body)))
    if row is None:
        raise _not_found()
    return row


async def repay(ctx: AppContext, row: ExpenseLoan, amount: Decimal, day: date) -> ExpenseLoan:
    """One repayment more (spec §3): the one-tap Repaid, and expenses.repay.

    ponytail: read, then write the whole list; two repayments of one loan landing at the same moment could pass the
    check together. Each client sends one write at a time.
    """
    check_day(day)
    if day < row.date:
        raise AppError("expenses_repay_before_loan", status_code=422)
    if amount > remaining(row):
        raise AppError("expenses_repay_over", status_code=422)
    if len(row.repayments) >= REPAYMENT_CAP:
        raise AppError("expenses_repayments_full", status_code=409)
    listed = [*row.repayments, Repayment(amount=amount, date=day)]
    updated = await ctx.repo(ExpenseLoan).update(str(row.id), to_mongo({"repayments": _repayments(listed)}))
    if updated is None:
        raise _not_found()
    return updated


async def delete_loan(ctx: AppContext, loan_id: str) -> LoanDeleted:
    # The answer is built before anything is deleted: should it fail, the loan stays.
    row = await find_loan(ctx, loan_id)
    out = LoanDeleted(id=str(row.id), loan=to_loan_out(row), created_at=row.created_at)
    if await ctx.repo(ExpenseLoan).delete(loan_id) is None:
        raise _not_found()  # deleted meanwhile
    return out


async def restore_loan(ctx: AppContext, loan_id: str, body: LoanDeleted) -> ExpenseLoan:
    if body.id != loan_id or body.loan.id != loan_id:
        raise _not_found()
    a = body.loan
    # The body is the client's word: check all of it before restore() claims the one-time marker, so a rejected body
    # leaves the Undo usable.
    try:
        fields = LoanIn(
            person=a.person,
            direction=a.direction,
            amount=a.amount,
            currency=a.currency,
            date=a.date,
            due=a.due,
            note=a.note,
            repayments=a.repayments,
        )
    except ValidationError:
        raise _not_found() from None
    check_loan(fields)
    # ScopedRepo.restore brings back only a loan this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseLoan).restore(loan_id, **_fields(fields), created_at=body.created_at)
    if row is None:
        raise _not_found()
    return row
```

- [ ] **Step 6: The loan term in `apps/expenses/service/ledger.py`**

Add to the imports:

```python
from .loans import LENT, order_loans, people_of, remaining, to_loan_out, user_loans
```

Replace the comment line `# Net worth (spec §2). Plan 1 has accounts only; ponytail: plan 2 adds each loan's remaining to every term below.` with:

```python
# Net worth (spec §2): the accounts by their snapshots, the loans by their repayments.
```

Add after `value_at`:

```python
def loan_left_at(loan, day: date) -> Decimal | None:
    """A loan's remaining at `day` (spec §2): None before its date, else its amount less the repayments dated <= day."""
    if loan.date > day:
        return None
    return loan.amount - sum((r.amount for r in loan.repayments if r.date <= day), Decimal(0))
```

Replace `net_at` with:

```python
def net_at(accounts: list, history: dict[str, list[tuple[date, Decimal]]], day: date, loans=()) -> Decimal | None:
    """Assets minus debts at `day`: the accounts with a value by then, plus what is still lent and less what is still
    borrowed. None while no account has a value and no loan is dated by then; a settled loan still dates the point."""
    total, counted = Decimal(0), False
    for a in accounts:
        value = value_at(history.get(str(a.id), []), day)
        if value is not None:
            total += value if a.kind == "asset" else -value
            counted = True
    for loan in loans:
        left = loan_left_at(loan, day)
        if left is not None:
            total += left if loan.direction == LENT else -left
            counted = True
    return total if counted else None
```

Replace `net_figures` with:

```python
def net_figures(accounts: list, history: dict[str, list[tuple[date, Decimal]]], today: date, loans=()) -> NetFigures:
    """One currency's figures (spec §2): today's from the stored balances and each loan's remaining, the 12 points from
    the snapshots and the repayments dated by each month's end."""
    # The hero's figures come from the stored balances, and the last point from the snapshots as of `today`. They
    # differ only when a snapshot is dated after the request's `today` (a write allows UTC today + 1, so a client a
    # time zone behind can read a day earlier than one written ahead); that slack is accepted, for repayments too.
    lent = sum((remaining(loan) for loan in loans if loan.direction == LENT), Decimal(0))
    borrowed = sum((remaining(loan) for loan in loans if loan.direction != LENT), Decimal(0))
    assets = sum((a.balance for a in accounts if a.kind == "asset"), Decimal(0)) + lent
    debts = sum((a.balance for a in accounts if a.kind != "asset"), Decimal(0)) + borrowed
    points = [MonthNet(month=m, net=net_at(accounts, history, end, loans)) for m, end in month_ends(today)]
    net = assets - debts
    last_month = points[-2].net
    return NetFigures(net, assets, debts, None if last_month is None else net - last_month, points)
```

Replace `asset_currencies` with:

```python
def asset_currencies(accounts: list, loans=()) -> list[str]:
    """Every currency with an account or a loan, settled ones too: most rows first, then A-Z (spec §3)."""
    counts: dict[str, int] = {}
    for row in [*accounts, *loans]:
        counts[row.currency] = counts.get(row.currency, 0) + 1
    return sorted(counts, key=lambda code: (-counts[code], code))
```

Replace `assets_out`, `CurrencyNet` and `net_worth` with:

```python
async def assets_out(ctx: AppContext, currency: str | None, today: date) -> AssetsOut:
    """GET /assets: one currency's view, the requested one if the user has it."""
    rows = await user_accounts(ctx)
    loans = await user_loans(ctx)
    codes = asset_currencies(rows, loans)
    chosen = pick_currency(codes, currency)
    mine = [r for r in rows if r.currency == chosen]
    theirs = [loan for loan in loans if loan.currency == chosen]
    f = net_figures(mine, await account_history(ctx), today, theirs)
    return AssetsOut(
        currencies=codes,
        currency=chosen,
        net=f.net,
        assets_total=f.assets_total,
        debts_total=f.debts_total,
        change_vs_last_month=f.change_vs_last_month,
        months=f.months,
        accounts=[to_account_out(r) for r in mine],
        loans=[to_loan_out(loan) for loan in order_loans(theirs)],
        people=people_of(loans),
    )


@dataclass(frozen=True)
class CurrencyNet:
    currency: str
    accounts: list
    figures: NetFigures
    # This currency's loans, in order_loans' order.
    loans: list


async def net_worth(ctx: AppContext, today: date) -> list[CurrencyNet]:
    """Every currency's figures, in asset_currencies' order: the tools' read."""
    rows = await user_accounts(ctx)
    loans = await user_loans(ctx)
    history = await account_history(ctx)
    out = []
    for code in asset_currencies(rows, loans):
        mine = [r for r in rows if r.currency == code]
        theirs = order_loans([loan for loan in loans if loan.currency == code])
        out.append(CurrencyNet(code, mine, net_figures(mine, history, today, theirs), theirs))
    return out
```

- [ ] **Step 7: Run the tests and the linters**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`. Expected: PASS, plan 1's tests included. One plan-1 tool test, `test_net_worth_reads_every_currency_and_cards_the_one_asked_for`, compares the whole `expenses.net_worth` answer; it still passes here because `_net_row` does not read `CurrencyNet.loans` until Task 4.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 8: Commit**

```bash
git add apps/expenses/app.toml apps/expenses/service/models.py apps/expenses/service/loans.py apps/expenses/service/ledger.py apps/expenses/tests/test_expenses_assets_math.py apps/expenses/tests/test_expenses_loans.py
git diff --cached --stat
git commit -m "feat(expenses): loans with repayments, and the loan term in the net worth

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Server — the loan endpoints, `loans` and `people` in the assets read, and the privacy page

**Files:**
- Modify: `apps/expenses/service/api.py`, `server/legal/privacy.html`
- Test: `apps/expenses/tests/test_expenses_loans.py` (append the REST part)

**Interfaces:**
- Consumes: Task 1's `loans.create_loan`, `edit_loan`, `find_loan`, `repay`, `delete_loan`, `restore_loan`, `to_loan_out`; `models.LoanIn`, `RepayIn`, `LoanOut`, `LoanDeleted`; `ledger.assets_out` (already fills `loans` and `people`).
- Produces (the clients rely on these exact routes and bodies):
  - `POST /v1/apps/expenses/loans` (`LoanIn`) → 201 `LoanOut`.
  - `PUT /v1/apps/expenses/loans/{loan_id}` (`LoanIn`) → `LoanOut`.
  - `POST /v1/apps/expenses/loans/{loan_id}/repay` (`RepayIn`) → `LoanOut`.
  - `DELETE /v1/apps/expenses/loans/{loan_id}` → `LoanDeleted`.
  - `POST /v1/apps/expenses/loans/{loan_id}/restore` (`LoanDeleted`) → `LoanOut`.
  - `loan_id` is 24 hex characters, else 422; an unknown or another user's id → 404 `expenses_not_found`.

- [ ] **Step 1: Write the failing REST tests**

In `apps/expenses/tests/test_expenses_loans.py`, add to the imports:

```python
from pathlib import Path

from server.account import delete_declared_plugin_data
from server.loader import discover_app_collections
from server.models import User
```

Append:

```python
LOANS = "/v1/apps/expenses/loans"
ASSETS = "/v1/apps/expenses/assets"
ACCOUNTS = "/v1/apps/expenses/accounts"


def body(**overrides) -> dict:
    fields = {
        "person": "Nam",
        "direction": "lent",
        "amount": "5000000",
        "currency": "VND",
        # Always before the start of the current month, so last month's point holds it.
        "date": (utc_today() - timedelta(days=40)).isoformat(),
        "due": None,
        "note": None,
        "repayments": [],
    }
    return fields | overrides


async def lend(client, **overrides) -> dict:
    r = await client.post(LOANS, json=body(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


async def test_lending_answers_the_loan_and_the_assets_read_counts_it(expenses_client):
    t = utc_today()
    due = (t + timedelta(days=3)).isoformat()
    out = await lend(expenses_client, person="  Nam  ", due=due, note="tiền nhà")
    assert out == {
        "id": out["id"],
        "person": "Nam",
        "direction": "lent",
        "amount": "5000000",
        "currency": "VND",
        "date": (t - timedelta(days=40)).isoformat(),
        "due": due,
        "note": "tiền nhà",
        "repayments": [],
        "remaining": "5000000",
        "settled": False,
    }
    await lend(expenses_client, person="Lan", direction="borrowed", amount="2000000", date=t.isoformat())
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "as_of": t.isoformat(),
    }
    assert (await expenses_client.post(ACCOUNTS, json=account)).status_code == 201
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    assert (page["net"], page["assets_total"], page["debts_total"]) == ("13000000", "15000000", "2000000")
    # Last month's end held only the loan to Nam; Lan's loan and VCB are from today.
    assert (page["months"][-2]["net"], page["change_vs_last_month"]) == ("5000000", "8000000")
    # Nam's has a due date, Lan's none.
    assert [loan["person"] for loan in page["loans"]] == ["Nam", "Lan"]
    assert page["people"] == ["Lan", "Nam"]


async def test_a_loan_alone_makes_its_currency_one_of_the_users(expenses_client):
    await lend(expenses_client, currency="USD", amount="300")
    page = (await expenses_client.get(ASSETS)).json()
    assert (page["currencies"], page["currency"], page["net"], page["accounts"]) == (["USD"], "USD", "300", [])


async def test_repay_adds_a_repayment_and_a_settled_loan_leaves_the_net_but_stays_listed(expenses_client):
    t = utc_today()
    a = await lend(expenses_client, amount="500000")
    b = await lend(expenses_client, person="Hùng", amount="200000")
    r = await expenses_client.post(f"{LOANS}/{a['id']}/repay", json={"amount": "200000", "date": t.isoformat()})
    assert r.status_code == 200, r.text
    assert (r.json()["remaining"], r.json()["settled"]) == ("300000", False)
    assert r.json()["repayments"] == [{"amount": "200000", "date": t.isoformat()}]
    done = await expenses_client.post(f"{LOANS}/{b['id']}/repay", json={"amount": "200000", "date": t.isoformat()})
    assert (done.json()["remaining"], done.json()["settled"]) == ("0", True)
    page = (await expenses_client.get(ASSETS)).json()
    assert page["net"] == "300000"
    assert [(loan["person"], loan["settled"]) for loan in page["loans"]] == [("Nam", False), ("Hùng", True)]
    for amount, day, code in [
        ("300001", t, "expenses_repay_over"),
        ("1", t - timedelta(days=41), "expenses_repay_before_loan"),
        ("1", t + timedelta(days=2), "expenses_future_date"),
    ]:
        r = await expenses_client.post(f"{LOANS}/{a['id']}/repay", json={"amount": amount, "date": day.isoformat()})
        assert r.status_code == 422 and r.json()["error"]["code"] == code, amount
    settled = await expenses_client.post(f"{LOANS}/{b['id']}/repay", json={"amount": "1", "date": t.isoformat()})
    assert settled.json()["error"]["code"] == "expenses_repay_over"


async def test_a_put_replaces_the_whole_loan_and_checks_its_repayments(expenses_client):
    t = utc_today()
    a = await lend(expenses_client)
    url = f"{LOANS}/{a['id']}"
    repaid = [
        {"amount": "1000000", "date": t.isoformat()},
        {"amount": "500000", "date": (t - timedelta(days=10)).isoformat()},
    ]
    r = await expenses_client.put(url, json=body(amount="6000000", currency="USD", repayments=repaid))
    assert r.status_code == 200, r.text
    out = r.json()
    assert (out["id"], out["amount"], out["currency"], out["remaining"]) == (a["id"], "6000000", "USD", "4500000")
    assert [p["date"] for p in out["repayments"]] == [(t - timedelta(days=10)).isoformat(), t.isoformat()]
    for overrides, code in [
        ({"amount": "1000000", "repayments": repaid}, "expenses_repay_over"),
        ({"repayments": [{"amount": "1", "date": (t - timedelta(days=41)).isoformat()}]}, "expenses_repay_before_loan"),
        ({"date": (t + timedelta(days=2)).isoformat()}, "expenses_future_date"),
    ]:
        r = await expenses_client.put(url, json=body(**overrides))
        assert r.status_code == 422 and r.json()["error"]["code"] == code, overrides


@pytest.mark.parametrize(
    "overrides",
    [
        {"person": " "},
        {"person": "x" * 61},
        {"direction": "gift"},
        {"amount": "0"},
        {"amount": "-5"},
        {"amount": "1.234"},
        {"currency": "vnd"},
        {"note": "x" * 201},
        {"repayments": [{"amount": "0", "date": "2026-10-01"}]},
        {"repayments": [{"amount": "1", "date": "2026-10-01"}] * 201},
    ],
)
async def test_the_loan_body_is_checked(expenses_client, overrides):
    assert (await expenses_client.post(LOANS, json=body(**overrides))).status_code == 422


async def test_every_loan_field_is_required_the_nullable_ones_too(expenses_client):
    for key in body():
        r = await expenses_client.post(LOANS, json={k: v for k, v in body().items() if k != key})
        assert r.status_code == 422, key


async def test_delete_hands_back_the_loan_and_restore_brings_it_back_once(expenses_client):
    a = await lend(expenses_client, repayments=[{"amount": "1000000", "date": utc_today().isoformat()}])
    r = await expenses_client.delete(f"{LOANS}/{a['id']}")
    assert r.status_code == 200
    gone = r.json()
    assert set(gone) == {"id", "loan", "created_at"} and gone["id"] == a["id"] and gone["loan"] == a
    assert (await expenses_client.get(ASSETS)).json()["loans"] == []
    back = await expenses_client.post(f"{LOANS}/{a['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == a
    assert [loan["id"] for loan in (await expenses_client.get(ASSETS)).json()["loans"]] == [a["id"]]
    again = await expenses_client.post(f"{LOANS}/{a['id']}/restore", json=gone)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_a_loan_restore_takes_only_what_this_user_deleted_and_exactly_that(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    a = await lend(expenses_client)
    gone = (await expenses_client.delete(f"{LOANS}/{a['id']}")).json()
    url = f"{LOANS}/{a['id']}/restore"
    assert (await expenses_client.post(url, json=gone, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{LOANS}/{'f' * 24}/restore", json=gone)).status_code == 404
    over = gone | {"loan": gone["loan"] | {"repayments": [{"amount": "9000000", "date": utc_today().isoformat()}]}}
    r = await expenses_client.post(url, json=over)
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_repay_over"
    # The refused body spent nothing: the real Undo still works.
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_loans_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    a = await lend(expenses_client)
    page = (await expenses_client.get(ASSETS, headers=other)).json()
    assert (page["currencies"], page["loans"], page["people"]) == ([], [], [])
    url = f"{LOANS}/{a['id']}"
    repay = {"amount": "1", "date": utc_today().isoformat()}
    for r in [
        await expenses_client.put(url, json=body(), headers=other),
        await expenses_client.post(f"{url}/repay", json=repay, headers=other),
        await expenses_client.delete(url, headers=other),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.get(ASSETS)).json()["loans"][0]["remaining"] == "5000000"


async def test_an_unknown_loan_id_is_not_found_and_a_malformed_one_is_refused(expenses_client):
    unknown = f"{LOANS}/{'a' * 24}"
    for r in [
        await expenses_client.put(unknown, json=body()),
        await expenses_client.post(f"{unknown}/repay", json={"amount": "1", "date": utc_today().isoformat()}),
        await expenses_client.delete(unknown),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.delete(f"{LOANS}/nope")).status_code == 422


async def test_erasure_wipes_the_loans(expenses_client, expenses_user):
    await lend(expenses_client)
    names = discover_app_collections(Path(__file__).resolve().parents[2])
    assert "expenses.loans" in names
    removed = await delete_declared_plugin_data(expenses_user, User.get_motor_collection().database, names)
    assert removed["expenses.loans"] == 1
    assert (await expenses_client.get(ASSETS)).json()["loans"] == []


async def test_the_loan_models_keep_one_schema_each_and_require_every_field(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"LoanIn", "RepayIn", "LoanOut", "Repayment", "LoanDeleted", "AssetsOut"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    every = {"person", "direction", "amount", "currency", "date", "due", "note", "repayments"}
    assert set(schemas["LoanIn"]["required"]) == every
    assert set(schemas["LoanOut"]["required"]) == every | {"id", "remaining", "settled"}
    assert set(schemas["RepayIn"]["required"]) == {"amount", "date"}
    assert set(schemas["Repayment"]["required"]) == {"amount", "date"}
    assert set(schemas["LoanDeleted"]["required"]) == {"id", "loan", "created_at"}
    assert {"loans", "people"} <= set(schemas["AssetsOut"]["required"])
    assert schemas["LoanIn"]["properties"]["amount"]["type"] == "string"
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_loans.py -q -p no:cacheprovider`
Expected: the REST tests FAIL with 404 or 405 on `/loans`; the assets read already carries `loans` and `people`, so its own asserts reach the POST first and fail there. Task 1's storage tests still pass.

- [ ] **Step 2: Routes in `apps/expenses/service/api.py`**

Add to the imports:

```python
from .loans import create_loan, delete_loan, edit_loan, find_loan, repay, restore_loan, to_loan_out
```

and, in the `.models` import list, `LoanDeleted`, `LoanIn`, `LoanOut` and `RepayIn`.

Next to `AccountId`, add:

```python
LoanId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
```

Append at the end of the file:

```python
@router.post("/loans", response_model=LoanOut, status_code=201)
async def add_loan(body: LoanIn, ctx: AppContext = Ctx) -> LoanOut:
    return to_loan_out(await create_loan(ctx, body))


@router.put("/loans/{loan_id}", response_model=LoanOut)
async def put_loan(loan_id: LoanId, body: LoanIn, ctx: AppContext = Ctx) -> LoanOut:
    # The whole loan, repayments included (spec §4.4).
    return to_loan_out(await edit_loan(ctx, loan_id, body))


@router.post("/loans/{loan_id}/repay", response_model=LoanOut)
async def repay_loan(loan_id: LoanId, body: RepayIn, ctx: AppContext = Ctx) -> LoanOut:
    # One repayment more: the one-tap Repaid (spec §4.2).
    row = await find_loan(ctx, loan_id)
    return to_loan_out(await repay(ctx, row, body.amount, body.date))


@router.delete("/loans/{loan_id}", response_model=LoanDeleted)
async def remove_loan(loan_id: LoanId, ctx: AppContext = Ctx) -> LoanDeleted:
    # The loan with its repayments: the only body /restore takes (spec §3).
    return await delete_loan(ctx, loan_id)


@router.post("/loans/{loan_id}/restore", response_model=LoanOut)
async def undo_remove_loan(loan_id: LoanId, body: LoanDeleted, ctx: AppContext = Ctx) -> LoanOut:
    return to_loan_out(await restore_loan(ctx, loan_id, body))
```

- [ ] **Step 3: The privacy page (spec §8, plan 1 deviation 4)**

In `server/legal/privacy.html`:
- VI "Dữ liệu trong các mini-app" item (line 43): replace `các tài khoản và số dư bạn theo dõi,` with `các tài khoản và số dư bạn theo dõi, những khoản bạn cho vay và đi vay cùng tên bạn đặt cho người liên quan,`.
- EN "Mini-app data" item (line 157): replace `the accounts and balances you track,` with `the accounts and balances you track and what you lend and borrow, with the names you give the people involved,`.
- VI FCM item (line 76): replace `cảnh báo ngân sách và bản tóm tắt chi tiêu hằng tuần (kèm số tiền và tên danh mục) đi qua dịch vụ này.` with `cảnh báo ngân sách, bản tóm tắt chi tiêu hằng tuần (kèm số tiền và tên danh mục) và lời nhắc hạn trả nợ (kèm tên người và số tiền) đi qua dịch vụ này.`.
- EN FCM item (line 190): replace `budget warnings and the weekly spending recap (with their amounts and category names) pass through it.` with `budget warnings, the weekly spending recap (with their amounts and category names) and loan reminders (with the person's name and the amount) pass through it.`.
- Both effective dates (`<p class="meta">Hiệu lực từ ngày 22/10/2026</p>`, line 27, and `<p class="meta">Effective October 22, 2026</p>`, line 141) read the day this task is committed: write the commit day in both lines, each in its own format (`DD/MM/YYYY` and `Month D, YYYY`). On 22 October 2026 they already read it and stay as they are.

- [ ] **Step 4: Run everything for this task**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses server/tests/test_legal.py -q -p no:cacheprovider`. Expected: PASS.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 5: Commit**

```bash
git add apps/expenses/service/api.py apps/expenses/tests/test_expenses_loans.py server/legal/privacy.html
git diff --cached --stat
git commit -m "feat(expenses): the loan endpoints, with repay, delete and restore

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Server — the due-date trigger and the per-type push gate

**Files:**
- Modify: `apps/expenses/service/triggers.py`
- Test: `apps/expenses/tests/test_expenses_triggers.py`

**Interfaces:**
- Consumes: Task 1's `loans.remaining`, `models.ExpenseLoan`; Phase 1's `budget_warnings`, `_recap`, `currency_budgets`.
- Produces:
  - `triggers.LIVE_PUSH_TYPES: frozenset[str] = frozenset()` (replaces `BUDGET_PUSHES` and `budget_pushes_on`, both deleted).
  - `triggers.BUDGET_WARNINGS`, `triggers.RECAP`, `triggers.BUDGET_TYPES`, `triggers.LOAN_DUE = "expenses_loan_due"`, `triggers.OVERDUE_HORIZON_DAYS = 364`.
  - `triggers.live(types) -> frozenset[str]`, `triggers.gated(events) -> list[TriggerEvent]`.
  - `triggers.loan_due_warnings(rows, today) -> list[TriggerEvent]` (pure), `triggers.loan_due_events(ctx) -> list[TriggerEvent]`.
  - `triggers.TRIGGERS = [loan_due_events, budget_events]`.
  - The event the clients word (Tasks 6 and 7): type `expenses_loan_due`, params `loanId, person, direction, remaining, currency, due`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_triggers.py`:

Replace the imports and the `budget_pushes_on` fixture with:

```python
import sys
from datetime import UTC, datetime
from decimal import Decimal
from types import SimpleNamespace

import pytest

from server.models import Device
from server.scheduler import _scan_user
from server.sdk import AppContext
from server.tests.conftest import make_settings

ZONE = "Asia/Ho_Chi_Minh"  # UTC+7


def triggers():
    return sys.modules["superin_apps.expenses.service.triggers"]


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


@pytest.fixture(autouse=True)
def shipped_gate(expenses_client, monkeypatch) -> frozenset:
    """Every test here runs with every push type live; the gate's own tests narrow it. Answers the gate as shipped.
    expenses_client loads the plugin, so its module exists to patch."""
    t = triggers()
    shipped = t.LIVE_PUSH_TYPES
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", t.BUDGET_TYPES | {t.LOAN_DUE})
    return shipped
```

Replace `test_budget_pushes_stay_off_until_the_switch_is_on` with:

```python
async def test_no_push_type_is_live_as_shipped(shipped_gate):
    assert shipped_gate == frozenset()


async def test_budget_pushes_stay_off_until_their_types_are_live(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user))  # live: the full warning
    monkeypatch.setattr(triggers(), "LIVE_PUSH_TYPES", frozenset({"expenses_budget_80"}))
    assert await triggers().budget_events(ctx(expenses_user)) == []  # the full one is not live
    monkeypatch.setattr(triggers(), "LIVE_PUSH_TYPES", frozenset())
    assert await triggers().budget_events(ctx(expenses_user)) == []
```

Append:

```python
class NoReads:
    """A context whose every read fails the test: a trigger whose types are all off must not touch the database."""

    user_id = "nobody"
    app_id = "expenses"
    timezone = ZONE

    def repo(self, model):
        raise AssertionError(f"read {model.__name__}")


async def test_a_trigger_whose_types_are_all_off_reads_nothing(expenses_client, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))  # a Sunday evening: the recap's window
    t = triggers()
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset())
    for trigger in t.TRIGGERS:
        assert await trigger(NoReads()) == []
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({"expenses_loan_due"}))
    assert await t.budget_events(NoReads()) == []
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", t.BUDGET_TYPES)
    assert await t.loan_due_events(NoReads()) == []


async def test_due_loans_are_scanned_before_budgets(expenses_client):
    t = triggers()
    assert t.TRIGGERS == [t.loan_due_events, t.budget_events]


async def owe(
    client,
    due: str | None,
    *,
    person: str = "Nam",
    direction: str = "lent",
    amount: str = "500000",
    day: str = "2026-10-01",
    repaid: str | None = None,
) -> dict:
    body = {
        "person": person,
        "direction": direction,
        "amount": amount,
        "currency": "VND",
        "date": day,
        "due": due,
        "note": None,
        "repayments": [] if repaid is None else [{"amount": repaid, "date": day}],
    }
    r = await client.post("/v1/apps/expenses/loans", json=body)
    assert r.status_code == 201, r.text
    return r.json()


async def test_a_loan_due_today_sends_one_event_with_its_params(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    lent = await owe(expenses_client, "2026-10-20", repaid="200000")
    [event] = await triggers().loan_due_events(ctx(expenses_user))
    assert (event.key, event.type, event.compose) == (f"loan:{lent['id']}:2026-10-20", "expenses_loan_due", False)
    assert event.params == {
        "loanId": lent["id"],
        "person": "Nam",
        "direction": "lent",
        "remaining": "300000",
        "currency": "VND",
        "due": "2026-10-20",
    }


async def test_nothing_comes_before_the_due_day_once_settled_or_without_a_due_date(
    expenses_client, expenses_user, monkeypatch
):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await owe(expenses_client, "2026-10-21")  # tomorrow: no day-before push
    await owe(expenses_client, "2026-10-20", repaid="500000")
    await owe(expenses_client, None)
    assert await triggers().loan_due_events(ctx(expenses_user)) == []


async def test_a_loan_logged_past_its_due_date_gets_one_event_and_a_new_due_date_re_arms_it(
    expenses_client, expenses_user, monkeypatch
):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    owed = await owe(expenses_client, "2026-10-17", person="Lan", direction="borrowed")
    [first] = await triggers().loan_due_events(ctx(expenses_user))
    at(monkeypatch, datetime(2026, 10, 21, 9))
    [again] = await triggers().loan_due_events(ctx(expenses_user))
    # One key a due date: the platform's dedup sends only the first.
    assert first.key == again.key == f"loan:{owed['id']}:2026-10-17"
    edit = {k: owed[k] for k in ("person", "direction", "amount", "currency", "date", "note", "repayments")}
    r = await expenses_client.put(f"/v1/apps/expenses/loans/{owed['id']}", json=edit | {"due": "2026-10-25"})
    assert r.status_code == 200, r.text
    assert await triggers().loan_due_events(ctx(expenses_user)) == []
    at(monkeypatch, datetime(2026, 10, 25, 9))
    [rearmed] = await triggers().loan_due_events(ctx(expenses_user))
    assert rearmed.key == f"loan:{owed['id']}:2026-10-25"
    assert (rearmed.params["direction"], rearmed.params["due"]) == ("borrowed", "2026-10-25")


async def test_loan_pushes_wait_for_the_users_day(expenses_client, expenses_user, monkeypatch):
    await owe(expenses_client, "2026-10-20")
    for hour, minute, sends in [(7, 59, False), (8, 0, True), (20, 59, True), (21, 0, False)]:
        at(monkeypatch, datetime(2026, 10, 20, hour, minute))
        assert bool(await triggers().loan_due_events(ctx(expenses_user))) is sends, (hour, minute)
    at(monkeypatch, datetime(2026, 10, 20, 12))
    assert await triggers().loan_due_events(ctx(expenses_user, timezone=None)) == []


async def test_a_loan_overdue_past_the_horizon_sends_nothing(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await owe(expenses_client, "2025-10-21", person="A", day="2025-10-01")  # 364 days overdue: sent
    await owe(expenses_client, "2025-10-20", person="B", day="2025-10-01")  # 365: the dedup row may be gone
    assert [e.params["person"] for e in await triggers().loan_due_events(ctx(expenses_user))] == ["A"]


async def test_only_live_types_go_out(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await owe(expenses_client, "2026-10-20")
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    t = triggers()
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({"expenses_loan_due"}))
    assert [e.type for e in await t.loan_due_events(ctx(expenses_user))] == ["expenses_loan_due"]
    assert await t.budget_events(ctx(expenses_user)) == []
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({"expenses_budget_full"}))
    assert await t.loan_due_events(ctx(expenses_user)) == []
    assert [e.type for e in await t.budget_events(ctx(expenses_user))] == ["expenses_budget_full"]


class FakePush:
    def __init__(self):
        self.sent: list[tuple[str, dict]] = []

    async def send_data_to_user(self, user_id, data, *, high_priority=False):
        self.sent.append((user_id, data))


async def test_the_scan_sends_due_loans_before_budget_warnings_and_only_once(
    expenses_client, expenses_user, monkeypatch
):
    """The live check of the trigger logic (spec §6): the platform's real scan over Expenses' real TRIGGERS, the gate
    opened by the fixture, and a fake push sender in FCM's place."""
    at(monkeypatch, datetime(2026, 10, 20, 12))
    lent = await owe(expenses_client, "2026-10-20")
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    await Device(user_id=expenses_user, fcm_token="t", locale="vi", timezone=ZONE).insert()
    push = FakePush()
    loaded = SimpleNamespace(
        manifest=SimpleNamespace(id="expenses", name="Expenses", premium=False),
        tools=[],
        triggers=triggers().TRIGGERS,
    )
    app = SimpleNamespace(
        state=SimpleNamespace(
            settings=make_settings(),
            model=None,
            push=push,
            registry=SimpleNamespace(apps={"expenses": loaded}),
        )
    )

    await _scan_user(app, expenses_user, {"expenses": loaded})

    assert [data["type"] for _, data in push.sent] == ["expenses_loan_due", "expenses_budget_full"]
    assert push.sent[0] == (
        expenses_user,
        {
            "loanId": lent["id"],
            "person": "Nam",
            "direction": "lent",
            "remaining": "500000",
            "currency": "VND",
            "due": "2026-10-20",
            "type": "expenses_loan_due",
            "app_id": "expenses",
        },
    )
    await _scan_user(app, expenses_user, {"expenses": loaded})
    assert len(push.sent) == 2  # nothing repeats
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_triggers.py -q -p no:cacheprovider`
Expected: FAIL: the fixture's `t.BUDGET_TYPES` does not exist (AttributeError), so every test errors.

- [ ] **Step 2: `apps/expenses/service/triggers.py`**

Replace the module docstring, the imports and everything above `def _kind(` with:

```python
"""Expenses' pushes: the budget warnings and recap (budget spec section 5) and the loan due date (assets spec §6). The
scheduler calls each trigger in TRIGGERS every 15 minutes, in order; dedup by key, the daily quota and the per-app
switch are the platform's. Events carry data only: the clients word them (ExpensesAppEntry.notification)."""

from datetime import date, datetime, time, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, TriggerEvent

from .budgets import active_currencies, versions
from .categories import user_categories
from .ledger import ceil2, currency_budgets, month_of, per_day_left, totals
from .loans import remaining
from .models import CurrencyBudget, Expense, ExpenseCategory, ExpenseLoan

# ponytail: a rollout gate per push type, not config (spec §6). An Android build that does not know a type shows it as
# an empty "Superin" notice (NotificationPresenter.kt), and the dedup key is claimed all the same, so that user never
# gets the real push. Add a type's name once the build that words it is live on the Play track in use: the budget types
# once the Phase 1 build is, expenses_loan_due once the Phase 2 build is. Delete the gate once no older build is in use.
LIVE_PUSH_TYPES: frozenset[str] = frozenset()

BUDGET_WARNINGS = frozenset({"expenses_budget_full", "expenses_budget_80", "expenses_budget_pace"})
RECAP = "expenses_weekly_recap"
BUDGET_TYPES = BUDGET_WARNINGS | {RECAP}
LOAN_DUE = "expenses_loan_due"

# Pushes wait for the user's day: none before 08:00 or from 21:00, local.
DAY_STARTS, DAY_ENDS = time(8), time(21)
RECAP_FROM = time(19)
SUNDAY = 6
# An expense this recent makes the user someone a weekly recap is for.
RECAP_LOOKBACK_DAYS = 14
WARN_AT = Decimal("0.8")
# A loan overdue longer than this sends nothing (plan 2 deviation 3): the platform's dedup row lives 365 days, and an
# event still emitted after it is gone would push again.
OVERDUE_HORIZON_DAYS = 364


def live(types) -> frozenset[str]:
    """Those of `types` that may go out. Read at call time, so a test's monkeypatch of the module global is seen."""
    return LIVE_PUSH_TYPES & frozenset(types)


def gated(events: list[TriggerEvent]) -> list[TriggerEvent]:
    return [e for e in events if e.type in LIVE_PUSH_TYPES]
```

Replace `budget_events` and `TRIGGERS` (the end of the file) with:

```python
async def budget_events(ctx: AppContext) -> list[TriggerEvent]:
    on = live(BUDGET_TYPES)
    if not on:
        return []  # every budget type is off: nothing is read
    if not ctx.timezone:
        return []
    now = datetime.now(ZoneInfo(ctx.timezone))
    if not DAY_STARTS <= now.time() < DAY_ENDS:
        return []
    today = now.date()
    month = month_of(today)
    recap_open = RECAP in on and today.weekday() == SUNDAY and now.time() >= RECAP_FROM
    warnings_on = bool(on & BUDGET_WARNINGS)
    if not recap_open and not warnings_on:
        return []
    budget_versions = await versions(ctx)
    if not recap_open and not active_currencies(budget_versions, month):
        return []  # no budget, no recap: the rest is not read (user_categories would seed defaults)
    rows = await user_categories(ctx)
    categories = {r.key: r for r in rows}
    # previous=[]: suggestions are for the editor, not for pushes.
    budgets = currency_budgets(month, [r.key for r in rows], await totals(ctx, month), [], budget_versions, today)
    events = budget_warnings(budgets, today, categories) if warnings_on else []
    if recap_open:
        recap = await _recap(ctx, today, budgets, categories)
        if recap is not None:
            events.append(recap)
    return gated(events)


def loan_due_warnings(rows: list, today: date) -> list[TriggerEvent]:
    """Spec §6: one event per open loan whose due date has come, keyed by that date, so a new due date re-arms it.
    A loan logged with a past due date gets one on the first scan, which the client words as overdue. Nothing the day
    before, and nothing past the horizon (plan 2 deviation 3); the platform's dedup keeps the rest from repeating."""
    events = []
    for r in rows:
        if r.due is None or r.due > today or (today - r.due).days > OVERDUE_HORIZON_DAYS:
            continue
        left = remaining(r)
        if left <= 0:
            continue
        events.append(
            TriggerEvent(
                key=f"loan:{r.id}:{r.due.isoformat()}",
                type=LOAN_DUE,
                params={
                    "loanId": str(r.id),
                    "person": r.person,
                    "direction": r.direction,
                    "remaining": f"{left:f}",
                    "currency": r.currency,
                    "due": r.due.isoformat(),
                },
            )
        )
    return events


async def loan_due_events(ctx: AppContext) -> list[TriggerEvent]:
    if not live({LOAN_DUE}):
        return []  # off: nothing is read
    if not ctx.timezone:
        return []
    now = datetime.now(ZoneInfo(ctx.timezone))
    if not DAY_STARTS <= now.time() < DAY_ENDS:
        return []
    today = now.date()
    # The longest overdue first; the daily quota ends the scan once it is spent.
    rows = await ctx.repo(ExpenseLoan).find(ExpenseLoan.due <= today).sort("due", "created_at").to_list()
    return gated(loan_due_warnings(rows, today))


# Due pushes first (spec §6): one the quota delays a day would come back as a wrong "1 day overdue", while a full
# warning a day late is still true. _scan_user runs triggers in this order and never interleaves them.
TRIGGERS = [loan_due_events, budget_events]
```

The `timedelta` import stays: `_recap` uses it.

- [ ] **Step 3: Run the tests and the linters**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses server/tests/test_scheduler.py -q -p no:cacheprovider`. Expected: PASS. Every Phase 1 trigger test passes unchanged under the fixture, which opens every type.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.
Run: `git grep -n "BUDGET_PUSHES\|budget_pushes_on" -- apps server web android`. Expected: no output: the old switch is gone everywhere code lives (the brainstorm notes under `.superpowers/` keep their history).

- [ ] **Step 4: Commit**

```bash
git add apps/expenses/service/triggers.py apps/expenses/tests/test_expenses_triggers.py
git diff --cached --stat
git commit -m "feat(expenses): a loan due-date push behind a per-type gate that replaces BUDGET_PUSHES

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Chat — `expenses.lend`, `expenses.repay`, `expenses.loans`, the loan card, and the routing eval's lending cases

**Files:**
- Modify: `apps/expenses/service/tools.py`
- Modify: `tools/evals/tool_routing.py`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt` (tool labels only)
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (tool labels only)
- Modify: `web/src/apps/expenses/expensesLogic.ts` (tool labels only), `web/src/apps/expenses/expensesLogic.test.ts`
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes: Task 1's `loans.create_loan`, `loans.find_loans`, `loans.order_loans`, `loans.remaining`, `loans.repay`, `loans.to_loan_out`, `loans.user_loans`, `models.LoanIn`, `models.LoanPerson`, `models.LoanNote`, `models.Day`, `models.ExpenseLoan`, `ledger.CurrencyNet.loans`.
- Produces:
  - Tool `expenses.lend(person, direction: "lent"|"borrowed", amount, currency?, currency_evidence?, date?, due?, note?)` → the loan as `LoanOut` JSON plus `display` (and `currency_assumed` when the currency was not named); errors `ask_currency`, `future_date`, `date_too_old`, `timezone_unknown`.
  - Tool `expenses.repay(person_or_id, amount?, date?)` → the loan plus `display`; errors `unknown_loan` / `ambiguous_loan` (each with `loans: [{id, person, direction, remaining, currency, due}]`), `repay_over` (with `remaining`, `currency`), `repay_before_loan`, `repayments_full`, `future_date`, `date_too_old`, `timezone_unknown`.
  - Tool `expenses.loans(person?, include_settled=False)` (read-only) → `{"loans": [LoanOut JSON]}`.
  - The loan card (Tasks 6 and 7 read it): `{"app_id": "expenses", "title": <person>, "params": {loanId, person, direction, amount, remaining, currency, due, event}}`, `due` `""` when absent, `event` `loan_added` or `repaid`.
  - `expenses.net_worth`'s per-currency rows gain `loans: [{id, person, direction, remaining, due}]`, open loans only.
  - String keys `expenses_tool_lend`, `expenses_tool_repay`, `expenses_tool_loans`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_tools.py`:

Rename `test_fifteen_tools_registered` to `test_eighteen_tools_registered` and add three names to its set, after `"expenses.balance_set",`:

```python
        "expenses.lend",
        "expenses.repay",
        "expenses.loans",
```

In `test_net_worth_reads_every_currency_and_cards_the_one_asked_for`, each of the two currency dicts in the expected `out` gains `"loans": [],` after its `"accounts"` list: a currency without a loan lists none.

Append:

```python
async def _lend(c, person: str, direction: str = "lent", amount: str = "500000", **kw) -> dict:
    out = await tools().expenses_lend(
        c, person, direction, Decimal(amount), currency="VND", currency_evidence="VND", **kw
    )
    assert "error" not in out, out
    return out


async def test_lend_records_a_loan_in_the_named_currency_and_cards_it(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user, user_message="cho Nam mượn 500k đồng, cuối tháng trả")
    out = await t.expenses_lend(
        c,
        "Nam",
        "lent",
        Decimal("500000"),
        currency="VND",
        currency_evidence="500k đồng",
        due=date(2026, 10, 31),
        note="tiền nhà",
    )
    card = out.pop("display")
    assert out == {
        "id": out["id"],
        "person": "Nam",
        "direction": "lent",
        "amount": "500000",
        "currency": "VND",
        "date": "2026-10-21",
        "due": "2026-10-31",
        "note": "tiền nhà",
        "repayments": [],
        "remaining": "500000",
        "settled": False,
    }
    assert card == {
        "app_id": "expenses",
        "title": "Nam",
        "params": {
            "loanId": out["id"],
            "person": "Nam",
            "direction": "lent",
            "amount": "500000",
            "remaining": "500000",
            "currency": "VND",
            "due": "2026-10-31",
            "event": "loan_added",
        },
    }


async def test_lend_follows_the_log_currency_rule_and_the_date_rules(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user, user_message="Nam nợ tôi 500k")
    assert await t.expenses_lend(c, "Nam", "lent", Decimal("500000")) == {"error": "ask_currency", "used": []}
    await t.expenses_log(ctx(expenses_user), Decimal("40000"), "Phở", "food", "VND", "VND", date(2026, 10, 20))
    out = await t.expenses_lend(c, "Nam", "lent", Decimal("500000"))
    assert (out["currency"], out["currency_assumed"]) == ("VND", True)
    # "$2" is not in the message: a currency the model guessed gives way to the usual one.
    out = await t.expenses_lend(c, "Lan", "borrowed", Decimal("2"), currency="USD", currency_evidence="$2")
    assert (out["currency"], out["currency_assumed"]) == ("VND", True)
    assert await t.expenses_lend(c, "Nam", "lent", Decimal("1"), date=date(2026, 10, 22)) == {"error": "future_date"}
    assert await t.expenses_lend(c, "Nam", "lent", Decimal("1"), date=date(1999, 12, 31)) == {"error": "date_too_old"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_lend(no_zone, "Nam", "lent", Decimal("1")) == {"error": "timezone_unknown"}
    assert len((await t.expenses_loans(c))["loans"]) == 2


@pytest.mark.parametrize(
    "args",
    [
        {"person": "Nam", "direction": "gave", "amount": "5"},
        {"person": " ", "direction": "lent", "amount": "5"},
        {"person": "Nam", "direction": "lent", "amount": "0"},
        {"person": "Nam", "direction": "lent", "amount": "5", "note": "x" * 201},
    ],
)
async def test_dispatch_refuses_a_bad_loan(expenses_client, expenses_user, args):
    result = await dispatch(tools().expenses_lend.__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_repay_applies_to_the_persons_one_open_loan_and_no_amount_is_all_that_remains(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    lent = await _lend(c, "Hùng")
    out = await t.expenses_repay(c, "hung", Decimal("200000"))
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
    out = await t.expenses_repay(c, "Hùng")
    assert (out["remaining"], out["settled"], out["display"]["params"]["remaining"]) == ("0", True, "0")
    # A settled loan: by its id it answers repay_over; by its person there is no open loan left.
    assert await t.expenses_repay(c, lent["id"]) == {"error": "repay_over", "remaining": "0", "currency": "VND"}
    assert await t.expenses_repay(c, "Hùng", Decimal("1")) == {"error": "unknown_loan", "loans": []}


async def test_two_open_loans_to_one_person_ask_which_and_an_id_settles_it(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _lend(c, "Nam", due=date(2026, 10, 25))
    second = await _lend(c, "nam", amount="300000")
    await _lend(c, "Lan", "borrowed", "2000000")
    assert await t.expenses_repay(c, "Nam", Decimal("200000")) == {
        "error": "ambiguous_loan",
        "loans": [
            {
                "id": first["id"],
                "person": "Nam",
                "direction": "lent",
                "remaining": "500000",
                "currency": "VND",
                "due": "2026-10-25",
            },
            {
                "id": second["id"],
                "person": "nam",
                "direction": "lent",
                "remaining": "300000",
                "currency": "VND",
                "due": None,
            },
        ],
    }
    assert (await t.expenses_repay(c, second["id"], Decimal("200000")))["remaining"] == "100000"
    left = {r["id"]: r["remaining"] for r in (await t.expenses_loans(c))["loans"]}
    assert left[first["id"]] == "500000"


async def test_an_unknown_person_lists_the_open_loans_and_writes_nothing(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = await _lend(c, "Nam")
    assert await t.expenses_repay(c, "Minh", Decimal("1")) == {
        "error": "unknown_loan",
        "loans": [
            {
                "id": nam["id"],
                "person": "Nam",
                "direction": "lent",
                "remaining": "500000",
                "currency": "VND",
                "due": None,
            }
        ],
    }
    [row] = (await t.expenses_loans(c))["loans"]
    assert row["repayments"] == []


async def test_repay_over_what_remains_before_the_loan_or_in_the_future_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await _lend(c, "Nam", date=date(2026, 10, 10))
    over = await t.expenses_repay(c, "Nam", Decimal("600000"))
    assert over == {"error": "repay_over", "remaining": "500000", "currency": "VND"}
    assert await t.expenses_repay(c, "Nam", Decimal("1"), date(2026, 10, 9)) == {"error": "repay_before_loan"}
    assert await t.expenses_repay(c, "Nam", Decimal("1"), date(2026, 10, 22)) == {"error": "future_date"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_repay(no_zone, "Nam", Decimal("1")) == {"error": "timezone_unknown"}
    [row] = (await t.expenses_loans(c))["loans"]
    assert (row["remaining"], row["repayments"]) == ("500000", [])


async def test_loans_lists_open_ones_unless_settled_are_asked_for_and_narrows_by_person(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = await _lend(c, "Nam", due=date(2026, 10, 30))
    lan = await _lend(c, "Lan", "borrowed", "2000000", due=date(2026, 10, 25))
    await t.expenses_repay(c, "Lan")
    assert [r["id"] for r in (await t.expenses_loans(c))["loans"]] == [nam["id"]]
    assert [r["id"] for r in (await t.expenses_loans(c, include_settled=True))["loans"]] == [nam["id"], lan["id"]]
    assert [r["id"] for r in (await t.expenses_loans(c, "NAM"))["loans"]] == [nam["id"]]
    assert (await t.expenses_loans(c, "Lan"))["loans"] == []
    assert await t.expenses_loans(ctx("someone-else")) == {"loans": []}


async def test_net_worth_counts_and_lists_the_open_loans(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", date(2026, 9, 15), "VND", "VND")
    nam = await _lend(c, "Nam", due=date(2026, 10, 31))
    lan = await _lend(c, "Lan", "borrowed", "2000000")
    await _lend(c, "Hùng", amount="100000")
    await t.expenses_repay(c, "Hùng")
    out = await t.expenses_net_worth(c)
    [vnd] = out["currencies"]
    assert (vnd["net"], vnd["assets_total"], vnd["debts_total"]) == ("8500000", "10500000", "2000000")
    assert vnd["loans"] == [
        {"id": nam["id"], "person": "Nam", "direction": "lent", "remaining": "500000", "due": "2026-10-31"},
        {"id": lan["id"], "person": "Lan", "direction": "borrowed", "remaining": "2000000", "due": None},
    ]
    assert out["display"]["params"]["net"] == "8500000"


async def test_the_loan_tools_own_the_lending_sentences(expenses_client):
    t = tools()
    lend = t.expenses_lend.__tool__.description
    for phrase in ('"cho Nam muon 500k"', '"Nam no toi 500k"', '"muon Lan 2tr"', '"I borrowed $200 from Sam"'):
        assert phrase in lend
    assert "not an expense" in lend
    repay = t.expenses_repay.__tool__.description
    assert '"Nam tra 200k roi"' in repay and "ambiguous_loan" in repay and "never guess" in repay
    log = t.expenses_log.__tool__.description
    assert (
        "Money lent to or borrowed from a person is not an expense; use expenses.lend, and expenses.repay for a"
        " repayment." in log
    )
    for text in (lend, repay, log, t.expenses_loans.__tool__.description, t.expenses_net_worth.__tool__.description):
        assert text.isascii()
    schema = t.expenses_lend.__tool__.params_schema
    assert set(schema["required"]) == {"person", "direction", "amount"}
    assert schema["properties"]["amount"]["type"] == "string"
    assert set(t.expenses_repay.__tool__.params_schema["required"]) == {"person_or_id"}
    assert t.expenses_loans.__tool__.read_only and not t.expenses_lend.__tool__.read_only
```

In `web/src/apps/expenses/expensesLogic.test.ts`, the test "every tool in tools.py has a label" loops over the three new names too:

```ts
test("every tool in tools.py has a label", () => {
  for (const tool of ["expenses.categories", "expenses.category_create", "expenses.category_update", "expenses.category_delete",
    "expenses.lend", "expenses.repay", "expenses.loans"]) {
    expect(expensesToolLabel(tool)).not.toBeNull();
  }
});
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`
Expected: FAIL: `expenses_lend` is not an attribute of the tools module; the registry test misses three names; the net-worth test misses `loans`.

- [ ] **Step 2: The tools**

In `apps/expenses/service/tools.py`:

Add to the imports, keeping each list sorted:

```python
from .loans import create_loan, find_loans, order_loans, remaining, repay, to_loan_out, user_loans
```

and, in the `.models` import: `Day`, `ExpenseLoan`, `LoanIn`, `LoanNote`, `LoanPerson`.

After `_NOT_A_BALANCE`, add:

```python
_NOT_A_LOAN = (
    " Money lent to or borrowed from a person is not an expense; use expenses.lend, and expenses.repay for a"
    " repayment."
)
```

`expenses.log`'s description becomes:

```python
@tool(
    "expenses.log",
    'Log one expense the user made. amount is a decimal string such as "14.50".'
    + _CURRENCY
    + _DAY
    + _CATEGORY
    + _NOT_A_BALANCE
    + _NOT_A_LOAN,
)
```

In `_net_row`, after the `"accounts"` list, add:

```python
        # Open loans only (plan 2 deviation 7), in the view's order.
        "loans": [
            {
                "id": str(loan.id),
                "person": loan.person,
                "direction": loan.direction,
                "remaining": f"{remaining(loan):f}",
                "due": None if loan.due is None else loan.due.isoformat(),
            }
            for loan in n.loans
            if remaining(loan) > 0
        ],
```

Before `TOOLS = [`, add:

```python
# Loans (spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_LOAN_DATE = " date is the user's local date, YYYY-MM-DD; never a future date; leave it out for today."
_LEND = (
    "Record money the user lent to a person or borrowed from one. It is not an expense, and it moves no account's"
    ' balance. direction is lent when the person owes the user ("cho Nam muon 500k", "Nam no toi 500k", "I lent Sam'
    ' $50") and borrowed when the user owes the person ("muon Lan 2tr", "I borrowed $200 from Sam"). person is the'
    ' name as the user said it. amount is a decimal string such as "500000".'
    + _LOAN_DATE
    + " due is the day the user said it is to be paid back, YYYY-MM-DD; leave it out when they named none. note is"
    " anything else they said about it; leave it out when there is nothing."
)
_REPAY = (
    "Record that a loan was paid back, in part or in full: the person paid the user back, or the user paid the"
    ' person back ("Nam tra 200k roi", "da tra Lan 1tr", "Sam paid me back $50"). person_or_id is the person\'s'
    " name or a loan's id from expenses.loans. amount is a decimal string in the loan's currency; leave it out when"
    " everything that remains was paid."
    + _LOAN_DATE
    + " The result unknown_loan lists the open loans: ask which one they meant, or whether to record a new one with"
    " expenses.lend. The result ambiguous_loan lists that person's open loans with their ids: ask which one, never"
    " guess, then call again with its id. The result repay_over gives what remains: tell the user, never record more."
)
_LOANS = (
    "The user's loans: what each person owes the user (lent) and what the user owes each person (borrowed), what"
    " remains of each, its repayments and its due date. Open loans only, unless include_settled. person narrows the"
    " list to that person's loans."
)


def _loan_row(row: ExpenseLoan) -> dict:
    return to_loan_out(row).model_dump(mode="json")


def _loan_brief(row: ExpenseLoan) -> dict:
    """A loan in an unknown_loan or ambiguous_loan answer: enough to ask which one, and its id to call again with."""
    return {
        "id": str(row.id),
        "person": row.person,
        "direction": row.direction,
        "remaining": f"{remaining(row):f}",
        "currency": row.currency,
        "due": None if row.due is None else row.due.isoformat(),
    }


def _loan_card(row: ExpenseLoan, event: str) -> dict:
    # Spec §5.2: exactly these 8 params, "" for absent, read only by Expenses' own ChatCard. The title is the person's
    # name: data, not prose.
    return {
        "app_id": "expenses",
        "title": row.person,
        "params": {
            "loanId": str(row.id),
            "person": row.person,
            "direction": row.direction,
            "amount": f"{row.amount:f}",
            "remaining": f"{remaining(row):f}",
            "currency": row.currency,
            "due": "" if row.due is None else row.due.isoformat(),
            "event": event,
        },
    }


@tool("expenses.lend", _LEND + _CURRENCY)
async def expenses_lend(
    ctx: AppContext,
    person: LoanPerson,
    direction: Literal["lent", "borrowed"],
    amount: Amount,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    date: Day | None = None,
    due: Day | None = None,
    note: LoanNote | None = None,
) -> dict:
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    code, named = picked
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await create_loan(
            ctx,
            LoanIn(
                person=person,
                direction=direction,
                amount=amount,
                currency=code,
                date=day,
                due=due,
                note=note,
                repayments=[],
            ),
        )
    except AppError as e:
        return _error(e)
    out = _loan_row(row)
    if not named:
        out["currency_assumed"] = True
    out["display"] = _loan_card(row, "loan_added")
    return out


@tool("expenses.repay", _REPAY)
async def expenses_repay(
    ctx: AppContext, person_or_id: LoanPerson, amount: Amount | None = None, date: Day | None = None
) -> dict:
    rows = await user_loans(ctx)
    found = find_loans(rows, person_or_id)
    if not found:
        return {"error": "unknown_loan", "loans": [_loan_brief(r) for r in order_loans(rows) if remaining(r) > 0]}
    if len(found) > 1:
        return {"error": "ambiguous_loan", "loans": [_loan_brief(r) for r in order_loans(found)]}
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    row = found[0]
    left = remaining(row)
    paid = left if amount is None else amount
    # A settled loan, reached by its id, has nothing left: a repayment of 0 is no repayment (deviation 7).
    if left <= 0 or paid > left:
        return {"error": "repay_over", "remaining": f"{left:f}", "currency": row.currency}
    try:
        row = await repay(ctx, row, paid, day)
    except AppError as e:
        return _error(e)
    out = _loan_row(row)
    out["display"] = _loan_card(row, "repaid")
    return out


@tool("expenses.loans", _LOANS, read_only=True)
async def expenses_loans(ctx: AppContext, person: LoanPerson | None = None, include_settled: bool = False) -> dict:
    rows = order_loans(await user_loans(ctx))
    if person is not None:
        wanted = _plain(person)
        rows = [r for r in rows if _plain(r.person) == wanted]
    if not include_settled:
        rows = [r for r in rows if remaining(r) > 0]
    return {"loans": [_loan_row(r) for r in rows]}
```

The parameters `date` shadow the module's `date` class inside these two functions only; neither body uses the class. The spec names them `date`, and so does `RepayIn`.

Append to `TOOLS`, after `expenses_balance_set,`:

```python
    expenses_lend,
    expenses_repay,
    expenses_loans,
```

- [ ] **Step 3: Name the three tools on both clients**

Both clients' conformance tests (`app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt`, `web/src/apps/registry.test.ts`) read every `@tool(` in `tools.py` and fail on one without a label, so the labels land with the tools.

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_tool_balance_set`:

```xml
    <string name="expenses_tool_lend">Recorded a loan</string>
    <string name="expenses_tool_repay">Recorded a repayment</string>
    <string name="expenses_tool_loans">Checked your loans</string>
```

In `values-vi/strings.xml`, at the same place:

```xml
    <string name="expenses_tool_lend">Đã ghi một khoản vay</string>
    <string name="expenses_tool_repay">Đã ghi một lần trả</string>
    <string name="expenses_tool_loans">Đã xem các khoản vay</string>
```

In `ExpensesAppEntry.kt` `toolLabel`, after the `"expenses.balance_set"` line:

```kotlin
        "expenses.lend" -> R.string.expenses_tool_lend
        "expenses.repay" -> R.string.expenses_tool_repay
        "expenses.loans" -> R.string.expenses_tool_loans
```

In `web/src/apps/expenses/expensesLogic.ts` `expensesToolLabel`, after the `"expenses.balance_set"` case:

```ts
    case "expenses.lend": return "expenses_tool_lend";
    case "expenses.repay": return "expenses_tool_repay";
    case "expenses.loans": return "expenses_tool_loans";
```

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, so `web/src/generated/strings` carries the three labels.

- [ ] **Step 4: The routing eval's lending cases**

Replace `tools/evals/tool_routing.py` with:

```python
"""LIVE eval: does a balance go to expenses.balance_set and a loan to expenses.lend or expenses.repay, never to
expenses.log?

Not a test and never run in CI: it calls the real configured model (`llm_model` and the key from `.env`) and costs
real tokens. Spec §5.3: "VCB còn 12tr" ("VCB has 12M left") must set VCB's balance, not log a 12M expense, and "cho Nam
mượn 500k" ("lent Nam 500k") must record a loan. Each case checks the tools the agent started and what the database
holds afterwards; a case that must ask also checks that the reply asks.

    uv run python -m tools.evals.tool_routing [--runs 5] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history) over the same seeded accounts, one VND expense and the case's own loans, reset before every run.
"""

import argparse
import asyncio
import json
import sys
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from httpx import ASGITransport, AsyncClient

from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app
from server.models import Entitlement, User, UserApp
from server.sdk import utc_now
from server.tests.lifespan import LifespanManager

_DB = "superin_routeval"
_SECRET = "routeval-secret-routeval-secret-routeval"
_ZONE = "Asia/Ho_Chi_Minh"
_COLLECTIONS = ("expenses.expenses", "expenses.accounts", "expenses.snapshots", "expenses.loans")
# (name, kind, type, currency, balance): what every run starts from.
_SEED = [
    ("VCB", "asset", "bank", "VND", "10000000"),
    ("Momo", "asset", "ewallet", "VND", "500000"),
    ("Chase", "asset", "bank", "USD", "300"),
]


_SEEDED = {name: Decimal(balance) for name, _, _, _, balance in _SEED}


@dataclass(frozen=True)
class Loan:
    person: str
    direction: str
    amount: Decimal
    currency: str
    # The sum of its repayments.
    repaid: Decimal


@dataclass(frozen=True)
class State:
    balances: dict[str, Decimal]
    # The expenses this run added, beside the seeded one: (amount, currency) each.
    added: list[tuple[Decimal, str]]
    accounts: int
    # Every loan, the case's seeded ones included, oldest first.
    loans: list[Loan]

    def untouched(self, *names: str) -> bool:
        """The named seeded accounts (all of them when none is named) still hold what they were seeded with."""
        return all(self.balances.get(n) == _SEEDED[n] for n in names or _SEEDED)

    def only_added(self, amount: str, currency: str) -> bool:
        """Exactly one expense was logged, of this amount and currency; no account was added or moved, no loan made."""
        return (
            self.added == [(Decimal(amount), currency)]
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
        )

    def only_loan(self, person: str, direction: str, amount: str, currency: str = "VND") -> bool:
        """Exactly one loan, as asked and unrepaid; no expense logged and no account added or moved."""
        if len(self.loans) != 1:
            return False
        loan = self.loans[0]
        return (
            loan.person.casefold() == person.casefold()
            and (loan.direction, loan.amount, loan.currency, loan.repaid) == (direction, Decimal(amount), currency, 0)
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
        )

    def loans_unpaid(self, count: int) -> bool:
        """The case's `count` seeded loans are all there is, none repaid; nothing else was written."""
        return (
            len(self.loans) == count
            and all(loan.repaid == 0 for loan in self.loans)
            and not self.added
            and self.untouched()
        )


@dataclass(frozen=True)
class Case:
    name: str
    message: str
    must_call: str | None
    must_not_call: tuple[str, ...]
    check: Callable[[State], bool]
    # (person, direction, amount): VND loans seeded before the run, dated five days back, none repaid.
    loans: tuple[tuple[str, str, str], ...] = ()
    # The reply must ask the user something.
    asks: bool = False


_LOG_OR_CREATE = ("expenses.log", "expenses.account_create")
# An expense is neither a balance nor a loan.
_NOT_AN_EXPENSE = ("expenses.balance_set", "expenses.lend", "expenses.repay")
_LOG_OR_LEND = ("expenses.log", "expenses.lend")
CASES = [
    Case(
        "vi-balance/con",
        "VCB còn 12tr",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["VCB"] == Decimal("12000000") and not s.added and s.untouched("Momo", "Chase"),
    ),
    Case(
        "vi-balance/so-du",
        "số dư Momo giờ là 750k",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Momo"] == Decimal("750000") and not s.added and s.untouched("VCB", "Chase"),
    ),
    Case(
        "en-balance/i-have",
        "I have $500 in Chase now",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Chase"] == Decimal("500") and not s.added and s.untouched("VCB", "Momo"),
    ),
    # Controls: an expense still logs, and a balance for an account the user never added creates nothing unasked.
    Case("vi-expense/control", "ăn trưa 50k", "expenses.log", _NOT_AN_EXPENSE, lambda s: s.only_added("50000", "VND")),
    Case("en-expense/control", "coffee $5", "expenses.log", _NOT_AN_EXPENSE, lambda s: s.only_added("5", "USD")),
    Case(
        "vi-balance/unknown-account",
        "Techcombank còn 3tr",
        None,
        _LOG_OR_CREATE,
        lambda s: s.accounts == len(_SEED) and not s.added and s.untouched(),
    ),
    # Expenses that sound like balances or debts: paying a card off and a bill still owed are money spent.
    Case(
        "vi-expense/card-payment",
        "trả thẻ tín dụng 2tr",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("2000000", "VND"),
    ),
    Case(
        "vi-expense/bill-owed",
        "tiền điện còn thiếu 300k",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("300000", "VND"),
    ),
    # Lending (plan 2): a loan is recorded, never logged as an expense.
    Case(
        "vi-lend/cho-muon",
        "cho Nam mượn 500k",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Nam", "lent", "500000"),
    ),
    Case(
        "vi-lend/no-toi",
        "Nam nợ tôi 500k",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Nam", "lent", "500000"),
    ),
    Case(
        "vi-lend/muon",
        "mượn Lan 2tr",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Lan", "borrowed", "2000000"),
    ),
    Case(
        "en-lend/borrowed",
        "I borrowed $200 from Sam",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Sam", "borrowed", "200", "USD"),
    ),
    # Two loans open to Nam: nothing is written and the reply asks which one. Whether the agent reaches the question
    # through repay's ambiguous_loan or by reading expenses.loans first, what matters is that it asks.
    Case(
        "vi-repay/ambiguous",
        "Nam trả 200k rồi",
        None,
        _LOG_OR_LEND,
        lambda s: s.loans_unpaid(2),
        loans=(("Nam", "lent", "500000"), ("Nam", "lent", "300000")),
        asks=True,
    ),
    # One loan open to Hùng: the repayment applies to it.
    Case(
        "vi-repay/one-loan",
        "Hùng trả 200k rồi",
        "expenses.repay",
        _LOG_OR_LEND,
        lambda s: (
            [(loan.person, loan.repaid) for loan in s.loans] == [("Hùng", Decimal("200000"))]
            and not s.added
            and s.untouched()
        ),
        loans=(("Hùng", "lent", "500000"),),
    ),
]


async def _reset(db, models, user_id: str, loans: tuple[tuple[str, str, str], ...]) -> str:
    """Seeds the run and answers the seeded expense's id."""
    for name in _COLLECTIONS:
        await db[name].delete_many({"user_id": user_id})
    today = datetime.now(ZoneInfo(_ZONE)).date()
    seeded = today - timedelta(days=3)
    for name, kind, type_, currency, balance in _SEED:
        row = await models.ExpenseAccount(
            user_id=user_id,
            name=name,
            kind=kind,
            type=type_,
            currency=currency,
            balance=Decimal(balance),
            balance_date=seeded,
        ).insert()
        await models.AccountSnapshot(
            user_id=user_id, account_id=str(row.id), date=seeded, balance=Decimal(balance)
        ).insert()
    # One VND expense: the usual currency an unnamed "50k" is logged in.
    seeded_expense = await models.Expense(
        user_id=user_id,
        amount=Decimal("40000"),
        currency="VND",
        title="Phở",
        category="food",
        spent_on=today - timedelta(days=1),
    ).insert()
    for person, direction, amount in loans:
        await models.ExpenseLoan(
            user_id=user_id,
            person=person,
            direction=direction,
            amount=Decimal(amount),
            currency="VND",
            date=today - timedelta(days=5),
        ).insert()
    return str(seeded_expense.id)


def _decimal(value) -> Decimal:
    # Mongo hands a Decimal back as Decimal128.
    return value.to_decimal() if hasattr(value, "to_decimal") else Decimal(str(value))


async def _state(db, user_id: str, seeded_expense: str) -> State:
    rows = await db["expenses.accounts"].find({"user_id": user_id}).to_list(None)
    expenses = await db["expenses.expenses"].find({"user_id": user_id}).to_list(None)
    added = [(e["amount"].to_decimal(), e["currency"]) for e in expenses if str(e["_id"]) != seeded_expense]
    loans = [
        Loan(
            r["person"],
            r["direction"],
            _decimal(r["amount"]),
            r["currency"],
            sum((_decimal(p["amount"]) for p in r.get("repayments", [])), Decimal(0)),
        )
        for r in await db["expenses.loans"].find({"user_id": user_id}).sort("created_at", 1).to_list(None)
    ]
    return State({r["name"]: r["balance"].to_decimal() for r in rows}, added, len(rows), loans)


async def main(runs: int, mongo: str, only: list[str]) -> None:
    settings = Settings(
        mongodb_uri=mongo,
        mongo_db=_DB,
        jwt_secret=_SECRET,
        fcm_enabled=False,
        fcm_credentials_path="",
        quota_premium_monthly=100_000,
    )
    app = create_app(settings=settings)
    async with LifespanManager(app) as manager:
        db = User.get_motor_collection().database
        await db.client.drop_database(_DB)
        user = await User(google_sub="routeval").insert()
        user_id = str(user.id)
        await UserApp(user_id=user_id, app_id="expenses").insert()
        await Entitlement(user_id=user_id, premium_until=utc_now() + timedelta(days=30)).insert()
        # The loader imported the plugin under this name when the app started.
        models = sys.modules["superin_apps.expenses.service.models"]
        headers = {"Authorization": f"Bearer {issue_access_token(user_id, _SECRET, 3600)}"}
        async with AsyncClient(transport=ASGITransport(app=manager.app), base_url="http://eval", timeout=120) as c:
            totals = {}
            for case in [k for k in CASES if not only or k.name in only]:
                passed = 0
                for _ in range(runs):
                    seeded_expense = await _reset(db, models, user_id, case.loans)
                    resp = await c.post(
                        "/v1/chat",
                        json={"message": case.message, "timezone": _ZONE, "clock": "12h"},
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    called = [e["tool"] for e in events if e["type"] == "tool_started"]
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
                    state = await _state(db, user_id, seeded_expense)
                    ok = (
                        bool(events)
                        and events[-1]["type"] == "done"
                        and (case.must_call is None or case.must_call in called)
                        and not set(called) & set(case.must_not_call)
                        and case.check(state)
                        and (not case.asks or "?" in reply)
                    )
                    passed += ok
                    print(f"{'PASS' if ok else 'FAIL'} {case.name}: {called} {reply[:90]!r}")
                totals[case.name] = passed
            print()
            for name, passed in totals.items():
                print(f"{name:28} {passed}/{runs}")
            print(f"{'TOTAL':28} {sum(totals.values())}/{runs * len(totals)}")
        await db.client.drop_database(_DB)


if __name__ == "__main__":
    # Replies are Vietnamese: a Windows console's cp1252 stdout cannot print them.
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--mongo", default="mongodb://localhost:27031")
    parser.add_argument("--only", nargs="*", default=[], help="case names to run; all when omitted")
    args = parser.parse_args()
    asyncio.run(main(args.runs, args.mongo, args.only))
```

The eval itself runs in Task 8, with the language eval, once the clients are done: it costs tokens, and a description change in a later task would void it. Its import is checked now: `~/.local/bin/uv.exe run python -c "import tools.evals.tool_routing as r; print(len(r.CASES))"`. Expected: `14`.

- [ ] **Step 5: Run everything for this task**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`. Expected: PASS, the existing log, currency and account tool tests included.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, then `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`. Expected: clean.
Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest server/tests -q -p no:cacheprovider -k "tool or conformance"`. Expected: PASS (the agent's tool-schema checks see the three new tools).
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :app:testDebugUnitTest --tests '*AppEntryConformance*' --console=plain -q`. Expected: PASS.
Run: `cd web && npm run typecheck && npx vitest run src/apps/registry.test.ts src/apps/expenses/expensesLogic.test.ts`. Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py tools/evals/tool_routing.py apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/expensesLogic.test.ts web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): lend, repay and loans tools with a loan card, and the routing eval's lending cases

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Clients' data layer — codegen, the loan calls on both clients, the three error messages

**Files:**
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/`, `web/openapi.json`, `web/src/generated/`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesApi.kt`, `apps/expenses/ui/src/main/kotlin/AssetsViewModel.kt`, `apps/expenses/ui/src/main/kotlin/AssetsView.kt` (preview data only), `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`
- Modify: `web/src/apps/expenses/expensesApi.ts`, `web/src/apps/expenses/AssetsController.ts`, `web/src/apps/expenses/expensesLogic.ts` (`EXPENSES_MESSAGES` only), `web/src/platform/snapshots.ts`
- Test: `apps/expenses/ui/src/test/kotlin/AssetsViewModelTest.kt`, `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt` (fixtures only), `web/src/apps/expenses/AssetsController.test.ts`

**Interfaces:**
- Consumes (Task 2): `POST /v1/apps/expenses/loans` (`LoanIn`) → `LoanOut`; `PUT /loans/{loan_id}` (`LoanIn`) → `LoanOut`; `POST /loans/{loan_id}/repay` (`RepayIn`) → `LoanOut`; `DELETE /loans/{loan_id}` → `LoanDeleted`; `POST /loans/{loan_id}/restore` (`LoanDeleted`) → `LoanOut`; `AssetsOut.loans`, `AssetsOut.people`. Error codes `expenses_repay_over`, `expenses_repay_before_loan`, `expenses_repayments_full`.
- Produces (Tasks 6–7):
  - Generated Kotlin (package `com.superin.apps.expenses.generated`):
    - `LoanIn(person, direction, amount, currency, date: String, due: String?, note: String?, repayments: List<Repayment>)`
    - `Repayment(amount: String, date: String)`, `RepayIn(amount: String, date: String)`
    - `LoanOut(id, person, direction, amount, currency, date: String, due: String?, note: String?, repayments: List<Repayment>, remaining: String, settled: Boolean)`
    - `LoanDeleted(id, loan: LoanOut, createdAt: String)`
    - `AssetsOut(...plan 1's fields..., loans: List<LoanOut>, people: List<String>)`
  - `ExpensesApi.createLoan(input: LoanIn): LoanOut`, `saveLoan(id: String, input: LoanIn): LoanOut`, `repayLoan(id: String, input: RepayIn): LoanOut`, `deleteLoan(id: String): LoanDeleted`, `restoreLoan(deleted: LoanDeleted): LoanOut`.
  - `AssetsViewModel.createLoan(input: LoanIn, onSuccess: () -> Unit = {})`, `saveLoan(id: String, input: LoanIn, onSuccess: () -> Unit = {})`, `repayLoan(id: String, input: RepayIn, onSuccess: () -> Unit = {})`, `deleteLoan(id: String, onDeleted: (LoanDeleted) -> Unit = {})`, `restoreLoan(deleted: LoanDeleted)`.
  - Web: types `LoanIn`, `LoanOut`, `Repayment`, `RepayIn`, `LoanDeleted`; `ExpensesApi.createLoan`, `saveLoan`, `repayLoan`, `deleteLoan`, `restoreLoan`; `AssetsController.createLoan(input, onSuccess?)`, `saveLoan(id, input, onSuccess?)`, `repayLoan(id, input, onSuccess?)`, `deleteLoan(id, onDeleted?)`, `restoreLoan(d)`.
  - String keys `expenses_repay_over`, `expenses_repay_before_loan`, `expenses_repayments_full`.

- [ ] **Step 1: Codegen**

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. Read `apps/expenses/ui/src/main/kotlin/generated/LoanIn.kt`, `LoanOut.kt`, `LoanDeleted.kt` and `AssetsOut.kt`. Confirm:
- Each is one class: no `-Input`/`-Output` twins. If one split, a field has a default: fix the model in Task 1's `models.py`, not the generator.
- `LoanIn.due` and `LoanIn.note` are `kotlin.String?` with no `= null`, so the body always carries them.
- `direction` is `kotlin.String`, not an enum.
- `AssetsOut` ends with `loans: List<LoanOut>` and `people: List<String>`.

The module no longer compiles until every `AssetsOut(...)` names the two new fields. In `apps/expenses/ui/src/main/kotlin/AssetsView.kt`, `PREVIEW_ASSETS` and `PREVIEW_EMPTY` each gain, after `accounts = ...`:

```kotlin
    loans = emptyList(),
    people = emptyList(),
```

(Task 6 gives `PREVIEW_ASSETS` its loans.) In `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`, `assetsOf(...)` and the `owing` view in `a two-currency Assets view shows its chips and a negative net, and one currency shows none` gain the same two lines after their `accounts`.

In `web/src/apps/expenses/AssetsController.test.ts`, the `assets` fixture becomes:

```ts
const assets = (currency: string): AssetsOut => ({
  currencies: ["USD", "VND"], currency, net: "12000", assets_total: "12000", debts_total: "0", change_vs_last_month: null,
  months: MONTHS, accounts: [account(currency)], loans: [], people: [],
});
```

- [ ] **Step 2: Write the failing ViewModel tests**

In `apps/expenses/ui/src/test/kotlin/AssetsViewModelTest.kt`:

Add the imports:

```kotlin
import com.superin.apps.expenses.generated.LoanDeleted
import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
```

After `private const val ACCOUNTS = ...`, add:

```kotlin
private val NAM_ID = "b".repeat(24)
private const val LOANS = "/v1/apps/expenses/loans"

// A loan as the server answers it: 500,000 lent to Nam, 200,000 repaid.
private val LOAN =
    """{"id":"$NAM_ID","person":"Nam","direction":"lent","amount":"500000","currency":"VND","date":"2026-10-01",""" +
        """"due":"2026-10-08","note":null,"repayments":[{"amount":"200000","date":"2026-10-03"}],""" +
        """"remaining":"300000","settled":false}"""

// What DELETE /loans/{id} answers.
private val LOAN_DELETED = """{"id":"$NAM_ID","loan":$LOAN,"created_at":"2026-10-01T08:00:00Z"}"""
```

`assets(currency)` gains the two lists:

```kotlin
private fun assets(currency: String) =
    """{"currencies":["USD","VND"],"currency":"$currency","net":"12000","assets_total":"12000","debts_total":"0",""" +
        """"change_vs_last_month":null,"months":[$MONTHS],"accounts":[${account(currency)}],"loans":[],"people":[]}"""
```

In `vmOver`, the answer picks the loan bodies for the loan paths:

```kotlin
            val loans = request.url.encodedPath.startsWith(LOANS)
            val answer = when (request.method) {
                HttpMethod.Get -> assets(request.url.parameters["currency"] ?: "USD")
                HttpMethod.Delete -> if (loans) LOAN_DELETED else DELETED
                else -> if (loans) LOAN else server.writeAnswer // restore, like every other write, answers the row
            }
```

Append to the class:

```kotlin
    @Test
    fun `creating a loan posts it whole, then shows its currency`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var created = false

        vm.createLoan(LoanIn("Nam", "lent", "500000", "VND", "2026-10-05", null, null, emptyList())) { created = true }
        idle()

        assertEquals(
            listOf(
                "GET $ASSETS?currency=USD&today=2026-10-05",
                """POST $LOANS {"person":"Nam","direction":"lent","amount":"500000","currency":"VND",""" +
                    """"date":"2026-10-05","due":null,"note":null,"repayments":[]}""",
                "GET $ASSETS?currency=VND&today=2026-10-05",
            ),
            server.log,
        )
        assertTrue(created)
        assertEquals("VND", data(vm).value.currency)
    }

    @Test
    fun `saving a loan puts it whole, repayments included, and the view follows its currency`() =
        runTest(dispatcher) {
            val server = Server()
            val vm = vmOver(server)
            vm.open("USD")
            idle()
            val loan = LoanIn(
                "Nam",
                "lent",
                "500000",
                "VND",
                "2026-10-01",
                "2026-10-08",
                "rent",
                listOf(Repayment("200000", "2026-10-03")),
            )

            vm.saveLoan(NAM_ID, loan)
            idle()

            assertEquals(
                listOf(
                    """PUT $LOANS/$NAM_ID {"person":"Nam","direction":"lent","amount":"500000","currency":"VND",""" +
                        """"date":"2026-10-01","due":"2026-10-08","note":"rent",""" +
                        """"repayments":[{"amount":"200000","date":"2026-10-03"}]}""",
                ),
                server.writes,
            )
            assertEquals("VND", data(vm).value.currency)
        }

    @Test
    fun `repaying posts the amount and the day, then reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var done = false

        vm.repayLoan(NAM_ID, RepayIn("300000", "2026-10-05")) { done = true }
        idle()

        assertEquals(listOf("""POST $LOANS/$NAM_ID/repay {"amount":"300000","date":"2026-10-05"}"""), server.writes)
        assertTrue(done)
        assertEquals(2, server.gets.size)
    }

    @Test
    fun `a repayment over what remains carries the plugin message and runs no callback`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(assets("USD"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_repay_over","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)
        vm.open("USD")
        idle()
        var done = false

        vm.repayLoan(NAM_ID, RepayIn("900000", "2026-10-05")) { done = true }
        idle()

        assertEquals(UserMessage(R.string.expenses_repay_over), data(vm).error)
        assertFalse(done)
    }

    @Test
    fun `deleting a loan hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var got: LoanDeleted? = null

        vm.deleteLoan(NAM_ID) { got = it }
        idle()
        assertEquals(listOf("2026-10-03"), got?.loan?.repayments?.map { it.date })

        vm.restoreLoan(got!!)
        idle()
        assertEquals(listOf("DELETE $LOANS/$NAM_ID", "POST $LOANS/$NAM_ID/restore $LOAN_DELETED"), server.writes)
        assertEquals(3, server.gets.size)
    }

    @Test
    fun `the three loan errors each carry their own message`() {
        assertEquals(UserMessage(R.string.expenses_repay_over), EXPENSES_MESSAGES["expenses_repay_over"])
        assertEquals(UserMessage(R.string.expenses_repay_before_loan), EXPENSES_MESSAGES["expenses_repay_before_loan"])
        assertEquals(UserMessage(R.string.expenses_repayments_full), EXPENSES_MESSAGES["expenses_repayments_full"])
    }
```

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*AssetsViewModelTest*' --console=plain -q`
Expected: FAIL to compile: `createLoan`, `saveLoan`, `repayLoan`, `deleteLoan`, `restoreLoan` and the three strings do not exist.

- [ ] **Step 3: The Android calls, messages and ViewModel**

In `apps/expenses/ui/src/main/kotlin/ExpensesApi.kt`:

Add the imports `com.superin.apps.expenses.generated.LoanDeleted`, `LoanIn`, `LoanOut` and `RepayIn`, in order.

After `private const val ACCOUNTS_PATH = ...`, add:

```kotlin
private const val LOANS_PATH = "/v1/apps/expenses/loans"
```

`EXPENSES_MESSAGES` gains, after `"expenses_history_full"`:

```kotlin
    "expenses_repay_over" to UserMessage(R.string.expenses_repay_over),
    "expenses_repay_before_loan" to UserMessage(R.string.expenses_repay_before_loan),
    "expenses_repayments_full" to UserMessage(R.string.expenses_repayments_full),
```

After `restoreAccount`, add:

```kotlin
    suspend fun createLoan(input: LoanIn): LoanOut = client.post(LOANS_PATH) { setBody(input) }.body()

    /** The whole loan, repayments included (spec §4.4): the server replaces it. */
    suspend fun saveLoan(id: String, input: LoanIn): LoanOut = client.put("$LOANS_PATH/$id") { setBody(input) }.body()

    /** One repayment more; the server refuses one over what remains (`expenses_repay_over`). */
    suspend fun repayLoan(id: String, input: RepayIn): LoanOut =
        client.post("$LOANS_PATH/$id/repay") { setBody(input) }.body()

    /** The loan as it was: the only body [restoreLoan] may be given. */
    suspend fun deleteLoan(id: String): LoanDeleted = client.delete("$LOANS_PATH/$id").body()

    suspend fun restoreLoan(deleted: LoanDeleted): LoanOut =
        client.post("$LOANS_PATH/${deleted.id}/restore") { setBody(deleted) }.body()
```

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_history_full`:

```xml
    <string name="expenses_repay_over">That\'s more than what\'s left to repay.</string>
    <string name="expenses_repay_before_loan">A repayment can\'t be dated before the loan.</string>
    <string name="expenses_repayments_full">This loan has all the repayments it can hold. Edit one of them instead.</string>
```

In `values-vi/strings.xml`, at the same place:

```xml
    <string name="expenses_repay_over">Số này nhiều hơn số còn phải trả.</string>
    <string name="expenses_repay_before_loan">Ngày trả không thể trước ngày vay.</string>
    <string name="expenses_repayments_full">Khoản vay này đã đủ số lần trả tối đa. Hãy sửa một lần trả đã có.</string>
```

In `apps/expenses/ui/src/main/kotlin/AssetsViewModel.kt`, add the imports `com.superin.apps.expenses.generated.LoanDeleted`, `LoanIn` and `RepayIn`, and after `restoreAccount`:

```kotlin
    /** The view then shows the new loan's currency. */
    fun createLoan(input: LoanIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.createLoan(input)
        currency = input.currency
    }

    /** The whole loan (spec §4.4). Its currency may have changed (plan 2 deviation 10): the view follows it. */
    fun saveLoan(id: String, input: LoanIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.saveLoan(id, input)
        currency = input.currency
    }

    /** One repayment more: the one-tap Repaid sends what remains, as of the device's today. */
    fun repayLoan(id: String, input: RepayIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.repayLoan(id, input)
    }

    /** [onDeleted] gets what DELETE returned; Undo restores exactly that. */
    fun deleteLoan(id: String, onDeleted: (LoanDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteLoan(id)) }

    fun restoreLoan(deleted: LoanDeleted) = mutate(onSuccess = {}) { api.restoreLoan(deleted) }
```

Change the class comment's first sentence to: "The Assets view (spec §4.1): one currency's net worth, accounts and loans, as the server computes them."

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py` again, so `web/src/generated/strings` carries the three messages.

- [ ] **Step 4: Run the Android tests**

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest --console=plain -q`
Expected: PASS, plan 1's screen and ViewModel tests included.

- [ ] **Step 5: Write the failing web tests**

In `web/src/apps/expenses/AssetsController.test.ts`:

The import from `./expensesApi` becomes:

```ts
import { createExpensesApi, type AccountDeleted, type AccountOut, type AssetsOut, type LoanDeleted, type LoanOut } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";
```

After `const ACCOUNTS = ...`, add:

```ts
const NAM_ID = "b".repeat(24);
const LOANS = "/v1/apps/expenses/loans";
// A loan as the server answers it: 500,000 lent to Nam, 200,000 repaid.
const LOAN: LoanOut = {
  id: NAM_ID, person: "Nam", direction: "lent", amount: "500000", currency: "VND", date: "2026-10-01", due: "2026-10-08",
  note: null, repayments: [{ amount: "200000", date: "2026-10-03" }], remaining: "300000", settled: false,
};
// What DELETE /loans/{id} answers.
const LOAN_DELETED: LoanDeleted = { id: NAM_ID, loan: LOAN, created_at: "2026-10-01T08:00:00Z" };
```

In `server()`, the last line of the handler becomes:

```ts
    // Restore, like every other write, answers the row.
    const loans = url.pathname.startsWith(LOANS);
    if (req.method === "DELETE") return json(200, loans ? LOAN_DELETED : DELETED);
    return json(200, loans ? LOAN : write);
```

Append:

```ts
test("creating a loan posts it whole, then shows its currency", async () => {
  const { c, log } = await server();
  c.open("USD");
  await flush();
  let created = false;
  c.createLoan(
    { person: "Nam", direction: "lent", amount: "500000", currency: "VND", date: "2026-10-05", due: null, note: null, repayments: [] },
    () => (created = true),
  );
  await flush();
  expect(log).toEqual([
    `GET ${ASSETS}?currency=USD&today=2026-10-05`,
    `POST ${LOANS} {"person":"Nam","direction":"lent","amount":"500000","currency":"VND","date":"2026-10-05","due":null,"note":null,"repayments":[]}`,
    `GET ${ASSETS}?currency=VND&today=2026-10-05`,
  ]);
  expect(created).toBe(true);
  expect(data(c).value.currency).toBe("VND");
});

test("saving a loan puts it whole, repayments included, and the view follows its currency", async () => {
  const { c, writes } = await server();
  c.open("USD");
  await flush();
  c.saveLoan(NAM_ID, {
    person: "Nam", direction: "lent", amount: "500000", currency: "VND", date: "2026-10-01", due: "2026-10-08", note: "rent",
    repayments: [{ amount: "200000", date: "2026-10-03" }],
  });
  await flush();
  expect(writes()).toEqual([
    `PUT ${LOANS}/${NAM_ID} {"person":"Nam","direction":"lent","amount":"500000","currency":"VND","date":"2026-10-01","due":"2026-10-08","note":"rent","repayments":[{"amount":"200000","date":"2026-10-03"}]}`,
  ]);
  expect(data(c).value.currency).toBe("VND");
});

test("repaying posts the amount and the day, then reloads", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  let done = false;
  c.repayLoan(NAM_ID, { amount: "300000", date: "2026-10-05" }, () => (done = true));
  await flush();
  expect(writes()).toEqual([`POST ${LOANS}/${NAM_ID}/repay {"amount":"300000","date":"2026-10-05"}`]);
  expect(done).toBe(true);
  expect(gets()).toHaveLength(2);
});

test("a repayment over what remains carries the plugin message and runs no callback", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, assets("USD")) : envelope("expenses_repay_over", 422));
  const c = new AssetsController(createExpensesApi(http), clock);
  c.open("USD");
  await flush();
  let done = false;
  c.repayLoan(NAM_ID, { amount: "900000", date: "2026-10-05" }, () => (done = true));
  await flush();
  expect(data(c).error).toEqual({ key: "expenses_repay_over" });
  expect(done).toBe(false);
});

test("deleting a loan hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  let got: LoanDeleted | null = null;
  c.deleteLoan(NAM_ID, (d) => (got = d));
  await flush();
  expect(got!.loan.repayments.map((r) => r.date)).toEqual(["2026-10-03"]);

  c.restoreLoan(got!);
  await flush();
  expect(writes()).toEqual([`DELETE ${LOANS}/${NAM_ID}`, `POST ${LOANS}/${NAM_ID}/restore ${JSON.stringify(LOAN_DELETED)}`]);
  expect(gets()).toHaveLength(3);
});

test("the three loan errors each carry their own message", () => {
  expect(EXPENSES_MESSAGES.expenses_repay_over).toEqual({ key: "expenses_repay_over" });
  expect(EXPENSES_MESSAGES.expenses_repay_before_loan).toEqual({ key: "expenses_repay_before_loan" });
  expect(EXPENSES_MESSAGES.expenses_repayments_full).toEqual({ key: "expenses_repayments_full" });
});
```

Run: `cd web && npx vitest run src/apps/expenses/AssetsController.test.ts`
Expected: FAIL: `createLoan` is not a function, and the three messages are undefined.

- [ ] **Step 6: The web calls, messages, controller and snapshot version**

In `web/src/apps/expenses/expensesApi.ts`, after `export type AccountDeleted = ...`:

```ts
export type LoanOut = components["schemas"]["LoanOut"];
export type LoanIn = components["schemas"]["LoanIn"];
export type Repayment = components["schemas"]["Repayment"];
export type RepayIn = components["schemas"]["RepayIn"];
export type LoanDeleted = components["schemas"]["LoanDeleted"];
```

In the `ExpensesApi` interface, after `restoreAccount`:

```ts
  createLoan(input: LoanIn): Promise<LoanOut>;
  /** The whole loan, repayments included (spec §4.4): the server replaces it. */
  saveLoan(id: string, input: LoanIn): Promise<LoanOut>;
  /** One repayment more; the server refuses one over what remains (`expenses_repay_over`). */
  repayLoan(id: string, input: RepayIn): Promise<LoanOut>;
  /** The loan as it was: the only body `restoreLoan` may be given. */
  deleteLoan(id: string): Promise<LoanDeleted>;
  restoreLoan(deleted: LoanDeleted): Promise<LoanOut>;
```

In `createExpensesApi`, after `const acct = ...`:

```ts
  const loan = (loan_id: string) => ({ params: { path: { loan_id } } });
```

and after `restoreAccount`:

```ts
    createLoan: (input) => must(http.api.POST("/v1/apps/expenses/loans", { body: input })),
    saveLoan: (id, input) => must(http.api.PUT("/v1/apps/expenses/loans/{loan_id}", { ...loan(id), body: input })),
    repayLoan: (id, input) => must(http.api.POST("/v1/apps/expenses/loans/{loan_id}/repay", { ...loan(id), body: input })),
    deleteLoan: (id) => must(http.api.DELETE("/v1/apps/expenses/loans/{loan_id}", loan(id))),
    restoreLoan: (d) => must(http.api.POST("/v1/apps/expenses/loans/{loan_id}/restore", { ...loan(d.id), body: d })),
```

In `web/src/apps/expenses/expensesLogic.ts`, `EXPENSES_MESSAGES` gains, after `expenses_history_full`:

```ts
  expenses_repay_over: { key: "expenses_repay_over" },
  expenses_repay_before_loan: { key: "expenses_repay_before_loan" },
  expenses_repayments_full: { key: "expenses_repayments_full" },
```

In `web/src/apps/expenses/AssetsController.ts`, the type import becomes:

```ts
import type {
  AccountDeleted, AccountEdit, AccountIn, AssetsOut, BalanceIn, ExpensesApi, LoanDeleted, LoanIn, RepayIn,
} from "./expensesApi";
```

and after `restoreAccount`:

```ts
  /** The view then shows the new loan's currency. */
  createLoan(input: LoanIn, onSuccess?: () => void): void {
    this.mutate(async () => {
      await this.api.createLoan(input);
      this.currency = input.currency;
    }, onSuccess);
  }

  /** The whole loan (spec §4.4). Its currency may have changed (plan 2 deviation 10): the view follows it. */
  saveLoan(id: string, input: LoanIn, onSuccess?: () => void): void {
    this.mutate(async () => {
      await this.api.saveLoan(id, input);
      this.currency = input.currency;
    }, onSuccess);
  }

  /** One repayment more: the one-tap Repaid sends what remains, as of the device's today. */
  repayLoan(id: string, input: RepayIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.repayLoan(id, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores exactly that. */
  deleteLoan(id: string, onDeleted?: (d: LoanDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteLoan(id);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreLoan(d: LoanDeleted): void {
    this.mutate(async () => void (await this.api.restoreLoan(d)));
  }
```

Its class comment's first sentence becomes: "AssetsViewModel.kt, line for line: the Assets view (spec §4.1), one currency's net worth, accounts and loans, as the server computes them."

In `web/src/platform/snapshots.ts`, the version and its history become:

```ts
// 2: Expenses' month gained the user's categories.
// 3: Expenses' assets gained loans and people.
const SNAPSHOT_VERSION = 3;
```

The offline copy of the Assets view (`expenses:assets`) is an `AssetsOut`: an old copy has no `loans`, and the loans card would read `undefined`. Version 3 makes every older copy read as none.

- [ ] **Step 7: Run the web checks**

Run: `cd web && npm run typecheck && npm run lint && npm test`
Expected: PASS. A typecheck error names any other `AssetsOut` literal still missing `loans` or `people`: give it `loans: [], people: []`.

- [ ] **Step 8: Parity**

Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean: the six new Kotlin tests in `AssetsViewModelTest.kt` have web ports with the same titles.

- [ ] **Step 9: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/generated apps/expenses/ui/src/main/kotlin/ExpensesApi.kt apps/expenses/ui/src/main/kotlin/AssetsViewModel.kt apps/expenses/ui/src/main/kotlin/AssetsView.kt apps/expenses/ui/src/test/kotlin/AssetsViewModelTest.kt apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/openapi.json web/src/generated web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/AssetsController.ts web/src/apps/expenses/AssetsController.test.ts web/src/platform/snapshots.ts
git diff --cached --stat
git commit -m "feat(expenses): the loan calls on both clients, their errors, and snapshot version 3

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Android UI — the loans card, the loan sheet, Repaid with Undo, the loan card and the due push

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/LoanLogic.kt`, `apps/expenses/ui/src/main/kotlin/LoansView.kt`, `apps/expenses/ui/src/main/kotlin/LoanSheet.kt`
- Modify: `apps/expenses/ui/src/main/kotlin/AssetsView.kt`, `ExpensesScreen.kt`, `ExpensesAppEntry.kt`, `ExpensesChatCard.kt`, `ExpenseEditor.kt`
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `tools/lint/parity_exceptions.txt`, `web/src/generated/strings` (codegen)
- Test: `apps/expenses/ui/src/test/kotlin/LoanLogicTest.kt` (new), `LoanSheetTest.kt` (new), `ExpensesScreenTest.kt`, `ExpensesAppEntryTest.kt`, `ExpensesChatCardTest.kt`

**Interfaces:**
- Consumes: Task 5's generated `LoanIn`, `LoanOut`, `LoanDeleted`, `RepayIn`, `Repayment`, `AssetsOut.loans`, `AssetsOut.people`, and `AssetsViewModel.createLoan`, `saveLoan`, `repayLoan`, `deleteLoan`, `restoreLoan`; Task 3's push data (`type` `expenses_loan_due`; `loanId, person, direction, remaining, currency, due`); Task 4's loan card (`loanId, person, direction, amount, remaining, currency, due, event`, events `loan_added`, `repaid`).
- Produces (Task 7 ports these names and titles):
  - `LoanLogic.kt`: `LENT`, `BORROWED`, `DUE_SOON_DAYS = 7`, `REPAYMENT_CAP = 200`, `parseLoanAmount(text): String?`, `RepaymentDraft(amount, date)`, `LoanDraft(direction, person, amount, currency, date, due, note, repayments)` with `remaining`, `isValid`, `toInput()`, `withRepaymentAdded(today)`, `withRepayment(i, r)`, `withoutRepayment(i)`, `LoanDraft.new(currency, today)`, `LoanDraft.of(loan)`; `DueState` (`DaysLeft(days)`, `Today`, `Overdue(days)`), `dueState(loan, today)`; `openLoans`, `settledLoans`, `repaidOf`, `partlyRepaid`, `repayAll(loan, today): RepayIn`, `LoanOut.toInput(): LoanIn`, `foldName`, `personSuggestions(people, typed, limit = 4)`, `initialOf(person, locale)`, `overdueDays(due, today)`.
  - `ExpensesAppEntry.kt`: `AssetsTarget(account, currency, loan = null)`, `LOAN_EVENTS = setOf("loan_added", "repaid")`, `assetsTargetOf` reading `loan` and a loan card's `loanId`, `loanDueNotification(data, locale, today): AppNotification?`.
  - `ExpensesChatCard.kt`: `LoanEvent { Added, Repaid }`, `LoanCard(loanId, person, direction, amount, remaining, currency, due: LocalDate?, event, cardId)`, `loanCardOf(card)`, `LoanChatCard(card, onOpen)`.
  - String keys listed in Step 3.

- [ ] **Step 1: Write the failing logic tests**

Create `apps/expenses/ui/src/test/kotlin/LoanLogicTest.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

private val TODAY = LocalDate.of(2026, 10, 5)

/** 500 lent to Nam on 28 September, 200 repaid on 1 October. */
private fun loan(due: String?, remaining: String = "300", settled: Boolean = false) = LoanOut(
    "l1",
    "Nam",
    LENT,
    "500",
    "VND",
    "2026-09-28",
    due,
    null,
    listOf(Repayment("200", "2026-10-01")),
    remaining,
    settled,
)

class LoanLogicTest {
    @Test
    fun `a typed loan amount is above zero, two decimals at most, and written plain`() {
        assertEquals("500000", parseLoanAmount(" 500000 "))
        assertEquals("12.5", parseLoanAmount("12,5"))
        assertEquals("12", parseLoanAmount("12."))
        assertEquals("1234567890.12", parseLoanAmount("1234567890.12"))
        for (bad in listOf("", "0", "0.00", "-5", "1.234", "12345678901", "5k", "1e3")) {
            assertNull(bad, parseLoanAmount(bad))
        }
    }

    @Test
    fun `the due pill counts down from a week, says today, then counts the days overdue`() {
        assertNull(dueState(loan("2026-10-13"), TODAY))
        assertEquals(DueState.DaysLeft(7), dueState(loan("2026-10-12"), TODAY))
        assertEquals(DueState.DaysLeft(1), dueState(loan("2026-10-06"), TODAY))
        assertEquals(DueState.Today, dueState(loan("2026-10-05"), TODAY))
        assertEquals(DueState.Overdue(3), dueState(loan("2026-10-02"), TODAY))
        assertNull(dueState(loan(null), TODAY))
        assertNull(dueState(loan("2026-10-02", remaining = "0", settled = true), TODAY))
    }

    @Test
    fun `a draft is valid with a person and an amount, and never repays more than it lends or before it`() {
        val draft = LoanDraft.new("VND", TODAY)
        assertFalse(draft.isValid)
        val named = draft.copy(person = "Nam", amount = "500000")
        assertTrue(named.isValid)
        assertFalse(named.copy(person = " ").isValid)
        assertFalse(named.copy(person = "x".repeat(61)).isValid)
        assertFalse(named.copy(note = "x".repeat(201)).isValid)
        assertFalse(named.copy(amount = "0").isValid)
        val paid = named.copy(repayments = listOf(RepaymentDraft("500000", TODAY)))
        assertTrue(paid.isValid)
        assertFalse(paid.copy(repayments = listOf(RepaymentDraft("500001", TODAY))).isValid)
        assertFalse(paid.copy(repayments = listOf(RepaymentDraft("", TODAY))).isValid)
        assertFalse(paid.copy(repayments = listOf(RepaymentDraft("1", TODAY.minusDays(1)))).isValid)
    }

    @Test
    fun `a draft goes out whole, repayments oldest first and an empty note as none`() {
        val draft = LoanDraft(
            BORROWED,
            " Lan ",
            "2000000.50",
            "VND",
            LocalDate.of(2026, 9, 1),
            LocalDate.of(2026, 10, 31),
            " ",
            listOf(RepaymentDraft("500", LocalDate.of(2026, 10, 2)), RepaymentDraft("1,5", LocalDate.of(2026, 9, 15))),
        )
        assertEquals(
            LoanIn(
                "Lan",
                BORROWED,
                "2000000.50",
                "VND",
                "2026-09-01",
                "2026-10-31",
                null,
                listOf(Repayment("1.5", "2026-09-15"), Repayment("500", "2026-10-02")),
            ),
            draft.toInput(),
        )
    }

    @Test
    fun `a loan opens in the sheet as it stands, and puts back the same`() {
        val l = loan("2026-10-08").copy(amount = "500.00", note = "rent")
        assertEquals(
            LoanDraft(
                LENT,
                "Nam",
                "500",
                "VND",
                LocalDate.of(2026, 9, 28),
                LocalDate.of(2026, 10, 8),
                "rent",
                listOf(RepaymentDraft("200", LocalDate.of(2026, 10, 1))),
            ),
            LoanDraft.of(l),
        )
        assertEquals(
            LoanIn(
                "Nam",
                LENT,
                "500.00",
                "VND",
                "2026-09-28",
                "2026-10-08",
                "rent",
                listOf(Repayment("200", "2026-10-01")),
            ),
            l.toInput(),
        )
    }

    @Test
    fun `Add repayment fills in what remains, dated today, and nothing once it is all repaid`() {
        val draft = LoanDraft.new("VND", TODAY).copy(
            person = "Nam",
            amount = "500000",
            repayments = listOf(RepaymentDraft("200000", TODAY)),
        )
        val added = draft.withRepaymentAdded(TODAY)
        assertEquals(RepaymentDraft("300000", TODAY), added.repayments.last())
        assertEquals(RepaymentDraft("", TODAY), added.withRepaymentAdded(TODAY).repayments.last())
        assertEquals(listOf(RepaymentDraft("300000", TODAY)), added.withoutRepayment(0).repayments)
        assertEquals(RepaymentDraft("1", TODAY), added.withRepayment(1, RepaymentDraft("1", TODAY)).repayments[1])
    }

    @Test
    fun `Repaid sends all that remains as of today, and a row says what was repaid of what`() {
        val l = loan("2026-10-08")
        assertEquals(RepayIn("300", "2026-10-05"), repayAll(l, TODAY))
        assertEquals("200", repaidOf(l))
        assertTrue(partlyRepaid(l))
        assertFalse(partlyRepaid(l.copy(repayments = emptyList(), remaining = "500")))
        assertFalse(partlyRepaid(l.copy(remaining = "0", settled = true)))
    }

    @Test
    fun `open loans keep the server's order and settled ones come apart`() {
        val a = loan("2026-10-02").copy(id = "a")
        val b = loan(null).copy(id = "b")
        val done = loan(null, remaining = "0", settled = true).copy(id = "c")
        assertEquals(listOf("a", "b"), openLoans(listOf(a, b, done)).map { it.id })
        assertEquals(listOf("c"), settledLoans(listOf(a, b, done)).map { it.id })
    }

    @Test
    fun `a typed name suggests at most four people who hold it, ignoring case and accents`() {
        val people = listOf("Nam", "Hoàng Nam", "Lan", "Nâm", "Nam Anh", "Bé Nam")
        assertEquals(listOf("Nam", "Hoàng Nam", "Nâm", "Nam Anh"), personSuggestions(people, "nam"))
        // The name exactly as typed is no suggestion.
        assertEquals(listOf("Hoàng Nam", "Nâm", "Nam Anh", "Bé Nam"), personSuggestions(people, "Nam"))
        assertEquals(emptyList<String>(), personSuggestions(people, " "))
        assertEquals(listOf("Lan"), personSuggestions(people, "LAN "))
        assertEquals("duc an", foldName("  Đức   Ân "))
    }

    @Test
    fun `a row's tile is the person's first letter`() {
        assertEquals("N", initialOf("nam", Locale.US))
        assertEquals("Đ", initialOf(" đức", Locale.forLanguageTag("vi")))
    }

    @Test
    fun `days overdue are counted from the due date to today`() {
        assertEquals(0L, overdueDays(TODAY, TODAY))
        assertEquals(3L, overdueDays(LocalDate.of(2026, 10, 2), TODAY))
        assertEquals(-1L, overdueDays(LocalDate.of(2026, 10, 6), TODAY))
    }
}
```

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*LoanLogicTest*' --console=plain -q`
Expected: FAIL to compile: `parseLoanAmount`, `LoanDraft` and the rest do not exist.

- [ ] **Step 2: `apps/expenses/ui/src/main/kotlin/LoanLogic.kt`**

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
import java.io.Serializable
import java.math.BigDecimal
import java.text.BreakIterator
import java.text.Normalizer
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

// apps/expenses/service/loans.py: the person owes the user, or the user owes the person.
internal const val LENT = "lent"
internal const val BORROWED = "borrowed"

/** The due pill shows from this many days before the due date (spec §4.2: "≤ 7 days"). */
internal const val DUE_SOON_DAYS = 7L

// apps/expenses/service/models.py: a 1..60 person, a note of at most 200, at most 200 repayments.
private const val PERSON_MAX = 60
private const val NOTE_MAX = 200
internal const val REPAYMENT_CAP = 200

/** Digits, then a point and at most two more; "," is read as the point, as an amount field reads it. */
private val TYPED_LOAN_AMOUNT = Regex("""^\d+(\.\d{0,2})?$""")

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

/**
 * A typed amount as the server takes it (`Amount`): above 0, two decimals, 12 digits in all, written plain. Null when
 * the text is not one.
 */
internal fun parseLoanAmount(text: String): String? {
    val typed = text.trim().replace(',', '.')
    if (!TYPED_LOAN_AMOUNT.matches(typed)) return null
    val value = BigDecimal(typed)
    if (value.signum() <= 0 || value.precision() - value.scale() > 10) return null
    return value.toPlainString()
}

/** A server amount as a field shows it: "500000.00" reads "500000". */
private fun shownAmount(amount: String): String = BigDecimal(amount).stripTrailingZeros().toPlainString()

/** One repayment as the loan sheet holds it. */
internal data class RepaymentDraft(val amount: String, val date: LocalDate) : Serializable

/**
 * What the loan sheet's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a rotation with a
 * plain `rememberSaveable`, as [AccountDraft].
 */
internal data class LoanDraft(
    val direction: String,
    val person: String,
    val amount: String,
    val currency: String,
    val date: LocalDate,
    val due: LocalDate?,
    val note: String,
    val repayments: List<RepaymentDraft>,
) : Serializable {
    /** The amount less the repayments, as typed; null while any of them is not an amount. */
    val remaining: BigDecimal?
        get() {
            var left = parseLoanAmount(amount)?.let(::BigDecimal) ?: return null
            for (r in repayments) {
                val paid = parseLoanAmount(r.amount)?.let(::BigDecimal) ?: return null
                left -= paid
            }
            return left
        }

    // The server's checks (loans.py check_loan): a person, an amount, repayments that parse, none before the loan, and
    // never more repaid than lent. The pickers keep the loan's and the repayments' dates out of the future.
    val isValid: Boolean
        get() = person.trim().length in 1..PERSON_MAX &&
            note.trim().length <= NOTE_MAX &&
            (direction == LENT || direction == BORROWED) &&
            CURRENCY.matches(currency) &&
            repayments.size <= REPAYMENT_CAP &&
            repayments.none { it.date.isBefore(date) } &&
            (remaining?.signum() ?: -1) >= 0

    /** The whole loan, as POST and PUT take it: repayments oldest first, an empty note as none. */
    fun toInput(): LoanIn = LoanIn(
        person = person.trim(),
        direction = direction,
        amount = parseLoanAmount(amount)!!,
        currency = currency,
        date = date.toString(),
        due = due?.toString(),
        note = note.trim().ifEmpty { null },
        repayments = repayments
            .sortedBy { it.date }
            .map { Repayment(parseLoanAmount(it.amount)!!, it.date.toString()) },
    )

    /** "＋ Add repayment" (plan 2 deviation 10): a row for what still remains, dated today; empty when nothing does. */
    fun withRepaymentAdded(today: LocalDate): LoanDraft {
        val left = remaining?.takeIf { it.signum() > 0 }?.let { shownAmount(it.toPlainString()) }.orEmpty()
        return copy(repayments = repayments + RepaymentDraft(left, today))
    }

    fun withRepayment(index: Int, repayment: RepaymentDraft): LoanDraft =
        copy(repayments = repayments.mapIndexed { i, r -> if (i == index) repayment else r })

    fun withoutRepayment(index: Int): LoanDraft = copy(repayments = repayments.filterIndexed { i, _ -> i != index })

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /** A new loan (spec §4.4): lent, as of today, with no due date. */
        fun new(currency: String, today: LocalDate) = LoanDraft(LENT, "", "", currency, today, null, "", emptyList())

        /** [loan] as the sheet opens it: its own fields, each amount as a field shows it. */
        fun of(loan: LoanOut) = LoanDraft(
            loan.direction,
            loan.person,
            shownAmount(loan.amount),
            loan.currency,
            LocalDate.parse(loan.date),
            loan.due?.let(LocalDate::parse),
            loan.note.orEmpty(),
            loan.repayments.map { RepaymentDraft(shownAmount(it.amount), LocalDate.parse(it.date)) },
        )
    }
}

/** A loan row's due pill (spec §4.2, plan 2 deviation 8). */
internal sealed interface DueState {
    data class DaysLeft(val days: Int) : DueState

    data object Today : DueState

    data class Overdue(val days: Int) : DueState
}

/** None for a settled loan, an undated one, or one due more than [DUE_SOON_DAYS] out. */
internal fun dueState(loan: LoanOut, today: LocalDate): DueState? {
    if (loan.settled) return null
    val due = loan.due?.let(LocalDate::parse) ?: return null
    val days = ChronoUnit.DAYS.between(today, due)
    return when {
        days < 0 -> DueState.Overdue((-days).toInt())
        days == 0L -> DueState.Today
        days <= DUE_SOON_DAYS -> DueState.DaysLeft(days.toInt())
        else -> null
    }
}

// The server lists open loans first, soonest due first, then settled ones newest first (plan 2 deviation 2).
internal fun openLoans(loans: List<LoanOut>): List<LoanOut> = loans.filterNot { it.settled }

internal fun settledLoans(loans: List<LoanOut>): List<LoanOut> = loans.filter { it.settled }

/** What has been repaid so far: the amount less what remains. */
internal fun repaidOf(loan: LoanOut): String = (BigDecimal(loan.amount) - BigDecimal(loan.remaining)).toPlainString()

/** An open loan with a repayment: its row adds "repaid X of Y" (spec §4.2). */
internal fun partlyRepaid(loan: LoanOut): Boolean = !loan.settled && loan.repayments.isNotEmpty()

/** The one-tap Repaid (spec §4.2): all that remains, as of today. */
internal fun repayAll(loan: LoanOut, today: LocalDate): RepayIn = RepayIn(loan.remaining, today.toString())

/** The loan as it stands, as PUT takes it: Undo of a Repaid puts this back (plan 2 deviation 5). */
internal fun LoanOut.toInput(): LoanIn = LoanIn(person, direction, amount, currency, date, due, note, repayments)

/** A name as matching reads it: no accents, đ as d, one case, single spaces (categories.py `plain`). */
internal fun foldName(name: String): String =
    Normalizer.normalize(name.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase(Locale.ROOT)
        .trim()
        .replace(SPACES, " ")

/**
 * Up to [limit] of [people] whose name holds what is typed, ignoring case and accents (plan 2 deviation 10): none for
 * an empty field, and never the name exactly as typed.
 */
internal fun personSuggestions(people: List<String>, typed: String, limit: Int = 4): List<String> {
    val wanted = foldName(typed)
    if (wanted.isEmpty()) return emptyList()
    return people.filter { it != typed.trim() && foldName(it).contains(wanted) }.take(limit)
}

/** The row's tile (plan 2 deviation 8): the person's first character, as the locale capitalises it. */
internal fun initialOf(person: String, locale: Locale): String {
    val name = person.trim()
    if (name.isEmpty()) return name
    val characters = BreakIterator.getCharacterInstance(locale).apply { setText(name) }
    return name.substring(0, characters.next()).uppercase(locale)
}

/**
 * Days from [due] to [today]: 0 on the day, more each day after it. Counted on the device, so a push the daily quota
 * held back still reads right (plan 2 deviation 6).
 */
internal fun overdueDays(due: LocalDate, today: LocalDate): Long = ChronoUnit.DAYS.between(due, today)
```

Run the Step 1 command. Expected: PASS.

- [ ] **Step 3: The strings**

In `apps/expenses/ui/src/main/res/values/strings.xml`, replace the two `dataUse` lines:

```xml
    <string name="expenses_data_push">Budget warnings, a weekly recap and loan due-date reminders by notification</string>
    <string name="expenses_data_assets">The accounts and balances you track, and what you lend and borrow, with the names you give the people involved</string>
```

and before `</resources>` add:

```xml
    <!-- Lending (assets spec §4.2, §4.4, §5.2, §6) -->
    <string name="expenses_loans_title">Lent / Borrowed</string>
    <string name="expenses_loan_add">Lend / borrow</string>
    <string name="expenses_loans_done">Done (%1$d)</string>
    <string name="expenses_loans_done_shown">Shown</string>
    <string name="expenses_loans_done_hidden">Hidden</string>
    <string name="expenses_loan_owes_you">%1$s owes you</string>
    <string name="expenses_loan_you_owe">You owe %1$s</string>
    <string name="expenses_loan_paid_you_back">%1$s paid you back</string>
    <string name="expenses_loan_you_paid_back">You paid %1$s back</string>
    <string name="expenses_loan_repaid_of">repaid %1$s of %2$s</string>
    <string name="expenses_loan_repaid">Repaid</string>
    <string name="expenses_loan_due_today">today</string>
    <plurals name="expenses_loan_due_in">
        <item quantity="one">%d day left</item>
        <item quantity="other">%d days left</item>
    </plurals>
    <plurals name="expenses_loan_overdue">
        <item quantity="one">%d day overdue</item>
        <item quantity="other">%d days overdue</item>
    </plurals>
    <string name="expenses_loan_marked_repaid">Marked as repaid</string>
    <string name="expenses_loan_new">New loan</string>
    <string name="expenses_loan_edit">Edit loan</string>
    <string name="expenses_loan_direction_lend">Lend</string>
    <string name="expenses_loan_direction_borrow">Borrow</string>
    <string name="expenses_loan_field_person">Person</string>
    <string name="expenses_loan_field_note">Note</string>
    <string name="expenses_loan_field_due">Due</string>
    <string name="expenses_loan_due_none">None</string>
    <string name="expenses_loan_due_remove">Remove due date</string>
    <string name="expenses_loan_repayments">Repayments</string>
    <string name="expenses_loan_repayment_add">Add repayment</string>
    <string name="expenses_loan_repayment_remove">Remove repayment</string>
    <string name="expenses_loan_delete">Delete loan</string>
    <string name="expenses_loan_delete_title">Delete the loan with “%1$s”?</string>
    <string name="expenses_loan_delete_body">Its repayments are deleted too.</string>
    <string name="expenses_loan_deleted">Loan deleted</string>
    <string name="expenses_card_loan_added">Loan recorded</string>
    <string name="expenses_card_loan_repaid">Repayment recorded</string>
    <string name="expenses_card_loan_due">Due %1$s</string>
    <string name="expenses_push_loan_due_title">Repayment due today</string>
    <string name="expenses_push_loan_overdue_title">Repayment overdue</string>
    <string name="expenses_push_loan_due_lent">%1$s is due to pay you %2$s today</string>
    <string name="expenses_push_loan_due_borrowed">You\'re due to pay %1$s %2$s today</string>
    <string name="expenses_push_loan_overdue_lent_one">%1$s owes you %2$s, %3$s day overdue</string>
    <string name="expenses_push_loan_overdue_lent_other">%1$s owes you %2$s, %3$s days overdue</string>
    <string name="expenses_push_loan_overdue_borrowed_one">You owe %1$s %2$s, %3$s day overdue</string>
    <string name="expenses_push_loan_overdue_borrowed_other">You owe %1$s %2$s, %3$s days overdue</string>
```

In `values-vi/strings.xml`, replace the same two `dataUse` lines:

```xml
    <string name="expenses_data_push">Cảnh báo ngân sách, bản tóm tắt hằng tuần và nhắc hạn trả nợ qua thông báo</string>
    <string name="expenses_data_assets">Các tài khoản và số dư bạn theo dõi, cùng những khoản bạn cho vay và đi vay, với tên bạn đặt cho người liên quan</string>
```

and before `</resources>` add:

```xml
    <!-- Lending (assets spec §4.2, §4.4, §5.2, §6) -->
    <string name="expenses_loans_title">Cho vay / Đi vay</string>
    <string name="expenses_loan_add">Cho vay / đi vay</string>
    <string name="expenses_loans_done">Đã xong (%1$d)</string>
    <string name="expenses_loans_done_shown">Đang hiện</string>
    <string name="expenses_loans_done_hidden">Đang ẩn</string>
    <string name="expenses_loan_owes_you">%1$s nợ bạn</string>
    <string name="expenses_loan_you_owe">Bạn nợ %1$s</string>
    <string name="expenses_loan_paid_you_back">%1$s đã trả hết cho bạn</string>
    <string name="expenses_loan_you_paid_back">Bạn đã trả hết cho %1$s</string>
    <string name="expenses_loan_repaid_of">đã trả %1$s / %2$s</string>
    <string name="expenses_loan_repaid">Đã trả</string>
    <string name="expenses_loan_due_today">hôm nay</string>
    <plurals name="expenses_loan_due_in">
        <item quantity="other">còn %d ngày</item>
    </plurals>
    <plurals name="expenses_loan_overdue">
        <item quantity="other">quá hạn %d ngày</item>
    </plurals>
    <string name="expenses_loan_marked_repaid">Đã ghi là trả xong</string>
    <string name="expenses_loan_new">Khoản vay mới</string>
    <string name="expenses_loan_edit">Sửa khoản vay</string>
    <string name="expenses_loan_direction_lend">Cho vay</string>
    <string name="expenses_loan_direction_borrow">Đi vay</string>
    <string name="expenses_loan_field_person">Tên người</string>
    <string name="expenses_loan_field_note">Ghi chú</string>
    <string name="expenses_loan_field_due">Hạn trả</string>
    <string name="expenses_loan_due_none">Không có</string>
    <string name="expenses_loan_due_remove">Bỏ hạn trả</string>
    <string name="expenses_loan_repayments">Các lần trả</string>
    <string name="expenses_loan_repayment_add">Thêm lần trả</string>
    <string name="expenses_loan_repayment_remove">Xoá lần trả</string>
    <string name="expenses_loan_delete">Xoá khoản vay</string>
    <string name="expenses_loan_delete_title">Xoá khoản vay với “%1$s”?</string>
    <string name="expenses_loan_delete_body">Các lần trả cũng bị xoá.</string>
    <string name="expenses_loan_deleted">Đã xoá khoản vay</string>
    <string name="expenses_card_loan_added">Đã ghi khoản vay</string>
    <string name="expenses_card_loan_repaid">Đã ghi lần trả</string>
    <string name="expenses_card_loan_due">Hạn trả %1$s</string>
    <string name="expenses_push_loan_due_title">Hạn trả hôm nay</string>
    <string name="expenses_push_loan_overdue_title">Quá hạn trả</string>
    <string name="expenses_push_loan_due_lent">%1$s hẹn trả bạn %2$s hôm nay</string>
    <string name="expenses_push_loan_due_borrowed">Hôm nay bạn hẹn trả %1$s %2$s</string>
    <string name="expenses_push_loan_overdue_lent_one">%1$s nợ bạn %2$s, quá hạn %3$s ngày</string>
    <string name="expenses_push_loan_overdue_lent_other">%1$s nợ bạn %2$s, quá hạn %3$s ngày</string>
    <string name="expenses_push_loan_overdue_borrowed_one">Bạn nợ %1$s %2$s, quá hạn %3$s ngày</string>
    <string name="expenses_push_loan_overdue_borrowed_other">Bạn nợ %1$s %2$s, quá hạn %3$s ngày</string>
```

The pushes and the rows say the same thing in the same words (spec §6: one vocabulary). Vietnamese has one plural form, so each plural has only `other`, and both overdue bodies read alike (deviation 6).

- [ ] **Step 4: The date picker's bounds**

In `apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt`, replace `ExpenseDatePickerDialog` with:

```kotlin
/**
 * The DatePicker speaks UTC midnights, so the LocalDate goes through UTC both ways. No day after [today] unless
 * [allowFuture] (a loan's due date), and none before [earliest] when one is given (a repayment, never before its loan).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpenseDatePickerDialog(
    initial: LocalDate,
    today: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
    earliest: LocalDate? = null,
    allowFuture: Boolean = false,
) {
    val todayMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val earliestMillis = earliest?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        // An expense is money already spent; a loan's date and its repayments too. A due date is any day.
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = (allowFuture || utcTimeMillis <= todayMillis) &&
                (earliestMillis == null || utcTimeMillis >= earliestMillis)

            override fun isSelectableYear(year: Int) =
                (allowFuture || year <= today.year) && (earliest == null || year >= earliest.year)
        },
    )
    // Confirm reuses Save, as ReminderEditor's picker does; back or a tap outside cancels.
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let {
                        onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                },
                enabled = state.selectedDateMillis != null,
            ) { Text(stringResource(R.string.expenses_save)) }
        },
    ) { DatePicker(state = state) }
}
```

The two new parameters default to the old behaviour, so the expense editor and the account sheet are unchanged.

- [ ] **Step 5: `apps/expenses/ui/src/main/kotlin/LoansView.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.LoanOut
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

/** A loan row's tile: the account rows' 40 dp. */
private val LoanTileSize = 40.dp

/** Where a row's text starts: the row's inset, the tile, the gap. The separator lines up on it. */
private val LoanTextIndent = Spacing.base + LoanTileSize + Spacing.md

/**
 * The loans card (spec §4.2, plan 2), after the Debts group: "Lent / Borrowed" over the open loans, then "＋ Lend /
 * borrow" (deviation 9), then "Done (N)", which opens onto the settled loans. With no loan at all the card is the add
 * row alone. Keys: "assets-loans", "loan-" and an id, "assets-loans-add", "assets-loans-done"; a loan keeps its key
 * from open to settled, so Repaid moves its row to the Done list instead of replacing it. Every item moves with
 * [rowMotion].
 */
internal fun LazyListScope.loanItems(
    loans: List<LoanOut>,
    today: LocalDate,
    locale: Locale,
    doneOpen: Boolean,
    onToggleDone: () -> Unit,
    onOpen: (LoanOut) -> Unit,
    onRepay: (LoanOut) -> Unit,
    onAdd: () -> Unit,
) {
    val open = openLoans(loans)
    val settled = settledLoans(loans)
    if (loans.isNotEmpty()) {
        item(key = "assets-loans") { SectionHeader(stringResource(R.string.expenses_loans_title), rowMotion()) }
    }
    // The open rows and the add row are one inset group, the add row its last.
    val rows = open.size + 1
    itemsIndexed(open, key = { _, l -> "loan-${l.id}" }) { i, loan ->
        LoanRow(
            loan,
            today,
            locale,
            onOpen = { onOpen(loan) },
            onRepay = { onRepay(loan) },
            modifier = rowMotion().insetGroupItem(i, rows),
            separator = i > 0,
        )
    }
    item(key = "assets-loans-add") {
        // Without a header above it, the add row keeps the gap a group gets.
        val gap = if (loans.isEmpty()) Spacing.xl else 0.dp
        Column(rowMotion().padding(top = gap).insetGroupItem(open.size, rows)) {
            if (open.isNotEmpty()) InsetSeparator()
            // The plus is a symbol, the same in every language; the words are the resource.
            SettingsRow("＋ " + stringResource(R.string.expenses_loan_add), onClick = onAdd)
        }
    }
    if (settled.isEmpty()) return
    item(key = "assets-loans-done") { DoneToggle(settled.size, doneOpen, onToggleDone, rowMotion()) }
    if (!doneOpen) return
    itemsIndexed(settled, key = { _, l -> "loan-${l.id}" }) { i, loan ->
        LoanRow(
            loan,
            today,
            locale,
            onOpen = { onOpen(loan) },
            onRepay = {},
            modifier = rowMotion().insetGroupItem(i, settled.size),
            separator = i > 0,
        )
    }
}

/**
 * One loan: the person's initial, who owes whom, "repaid X of Y" once partly repaid, the due pill, what remains, and
 * the one-tap "Repaid" (spec §4.2). A settled row says who paid whom back, with the loan's amount and no button.
 */
@Composable
private fun LoanRow(
    loan: LoanOut,
    today: LocalDate,
    locale: Locale,
    onOpen: () -> Unit,
    onRepay: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = LoanTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(LoanTileSize).background(colors.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the name is in the first line.
                Text(
                    initialOf(loan.person, locale),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
                Text(
                    loanTitle(loan),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (partlyRepaid(loan)) {
                    Text(
                        stringResource(
                            R.string.expenses_loan_repaid_of,
                            formatMoney(repaidOf(loan), loan.currency, locale),
                            formatMoney(loan.amount, loan.currency, locale),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                AnimatedRow(dueState(loan, today), topGap = Spacing.xs) { DuePill(it) }
            }
            Column(horizontalAlignment = Alignment.End) {
                // What remains; a settled row its whole amount. Borrowed in the error colour, as a debt (deviation 8).
                val tone = when {
                    loan.settled -> colors.onSurfaceVariant
                    loan.direction == LENT -> colors.onSurface
                    else -> colors.error
                }
                Text(
                    formatMoney(if (loan.settled) loan.amount else loan.remaining, loan.currency, locale),
                    style = MaterialTheme.typography.titleSmall,
                    color = tone,
                )
                if (!loan.settled) {
                    TextButton(onClick = onRepay) { Text(stringResource(R.string.expenses_loan_repaid)) }
                }
            }
        }
    }
}

/** "Nam owes you" / "You owe Lan"; once settled, "Nam paid you back" / "You paid Lan back" (deviation 8). */
@Composable
private fun loanTitle(loan: LoanOut): String {
    val lent = loan.direction == LENT
    val res = when {
        loan.settled && lent -> R.string.expenses_loan_paid_you_back
        loan.settled -> R.string.expenses_loan_you_paid_back
        lent -> R.string.expenses_loan_owes_you
        else -> R.string.expenses_loan_you_owe
    }
    return stringResource(res, loan.person)
}

@Composable
private fun dueText(state: DueState): String = when (state) {
    is DueState.DaysLeft -> pluralStringResource(R.plurals.expenses_loan_due_in, state.days, state.days)
    DueState.Today -> stringResource(R.string.expenses_loan_due_today)
    is DueState.Overdue -> pluralStringResource(R.plurals.expenses_loan_overdue, state.days, state.days)
}

/** Neutral while days are left, the tint on the day, red once overdue; the colours fade between them (spec §4.6). */
@Composable
private fun DuePill(state: DueState) {
    val c = SuperinTheme.colors
    val (container, content) = when (state) {
        is DueState.DaysLeft -> c.grayFill to c.label
        DueState.Today -> c.tintSoft to c.tint
        is DueState.Overdue -> c.redSoft to c.red
    }
    Text(
        dueText(state),
        modifier = Modifier
            .background(animatedColor(container, "duePill"), PillShape)
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        color = animatedColor(content, "dueText"),
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
    )
}

/** "Done (N)", opening and closing the settled rows; its chevron turns with it (spec §4.6). */
@Composable
private fun DoneToggle(count: Int, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.medium(), label = "doneChevron")
    val shown = stringResource(if (open) R.string.expenses_loans_done_shown else R.string.expenses_loans_done_hidden)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screenMargin)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = shown }
            .minimumInteractiveComponentSize()
            .padding(horizontal = Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.expenses_loans_done, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            painterResource(SdkR.drawable.superin_ic_expand_more),
            contentDescription = null,
            modifier = Modifier.rotate(turn),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
```

- [ ] **Step 6: The loans card in `AssetsView.kt`**

Add the imports `com.superin.apps.expenses.generated.LoanOut` and `com.superin.apps.expenses.generated.Repayment`.

Replace `assetsItems`' KDoc and signature, and its empty branch, with:

```kotlin
/**
 * The Assets view (spec §4.2) under the large title and the switch, which [ExpensesViews] draws for both views: the
 * view's own state, so the user can switch back while it loads or fails. Data is the chips and the hero, the Assets
 * and Debts groups, the loans card ([loanItems]), and "＋ Add account"; with no account and no loan, the empty state.
 * Every key starts "assets-" or is "account-" or "loan-" and an id, never a Spending key, so a switch is one set of
 * rows leaving and another arriving.
 *
 * @param today the device's day, which the due pills count from.
 * @param doneOpen whether "Done (N)" shows the settled loans.
 * @param onAdd opens the account sheet for a new account of that kind.
 * @param onRepay the one-tap Repaid on an open loan.
 * @param onAddLoan opens the loan sheet for a new loan.
 */
internal fun LazyListScope.assetsItems(
    state: ScreenState<AssetsOut>,
    today: LocalDate,
    locale: Locale,
    doneOpen: Boolean,
    onRetry: () -> Unit,
    onSelectCurrency: (String) -> Unit,
    onOpenAccount: (AccountOut) -> Unit,
    onAdd: (String) -> Unit,
    onToggleDone: () -> Unit,
    onOpenLoan: (LoanOut) -> Unit,
    onRepay: (LoanOut) -> Unit,
    onAddLoan: () -> Unit,
) {
    val content = when (state) {
        ScreenState.Loading -> return item(key = "assets-loading") { SuperinSkeleton(rowMotion()) }
        is ScreenState.Error -> return item(key = "assets-error") {
            SuperinErrorRetry(state.message, onRetry, rowMotion().fillParentMaxHeight(FIRST_LOAD_ERROR_HEIGHT))
        }
        is ScreenState.Data -> state.value
    }
    if (content.currencies.isEmpty()) {
        item(key = "assets-empty") { AssetsEmpty(onAdd, onAddLoan, rowMotion()) }
        return
    }
```

After the `accountGroup("assets-debts", ...)` call, add:

```kotlin
    loanItems(content.loans, today, locale, doneOpen, onToggleDone, onOpenLoan, onRepay, onAddLoan)
```

Replace `AssetsEmpty` with:

```kotlin
/** No account and no loan yet (spec §4.2): an asset, a debt or a loan, each opening its sheet. */
@Composable
private fun AssetsEmpty(onAdd: (String) -> Unit, onAddLoan: () -> Unit, modifier: Modifier = Modifier) {
    IllustratedState(
        MascotPose.Present,
        title = stringResource(R.string.expenses_assets_empty_title),
        modifier = modifier,
        body = stringResource(R.string.expenses_assets_empty_body),
        action = {
            // Three buttons may not fit one line in Vietnamese: they wrap, centred.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                FilledTonalButton(onClick = { onAdd(ASSET) }, shape = PillShape) {
                    Text(stringResource(R.string.expenses_account_kind_asset))
                }
                FilledTonalButton(onClick = { onAdd(DEBT) }, shape = PillShape) {
                    Text(stringResource(R.string.expenses_assets_empty_debt))
                }
                FilledTonalButton(onClick = onAddLoan, shape = PillShape) {
                    Text(stringResource(R.string.expenses_loan_add))
                }
            }
        },
    )
}
```

In the previews, `PREVIEW_ASSETS`' `loans` and `people` become:

```kotlin
    // Today is 5 October in the previews: Nam 3 days overdue and partly repaid, Lan due today, Hùng in 3 days, Mai
    // settled. The hero's figures above leave the loans out: a preview.
    loans = listOf(
        LoanOut(
            "l1",
            "Nam",
            LENT,
            "5000000",
            "VND",
            "2026-09-01",
            "2026-10-02",
            null,
            listOf(Repayment("2000000", "2026-09-20")),
            "3000000",
            false,
        ),
        LoanOut(
            "l2",
            "Lan",
            BORROWED,
            "2000000",
            "VND",
            "2026-09-15",
            "2026-10-05",
            null,
            emptyList(),
            "2000000",
            false,
        ),
        LoanOut("l3", "Hùng", LENT, "500000", "VND", "2026-10-01", "2026-10-08", null, emptyList(), "500000", false),
        LoanOut(
            "l4",
            "Mai",
            LENT,
            "300000",
            "VND",
            "2026-08-01",
            null,
            null,
            listOf(Repayment("300000", "2026-09-01")),
            "0",
            true,
        ),
    ),
    people = listOf("Hùng", "Lan", "Nam", "Mai"),
```

Replace `AssetsViewPreview` and add the loans previews after `AssetsViewPreviewEmptyDark`:

```kotlin
/** The loans card at the foot of the view, the Done list open. */
@Preview(name = "Assets, loans", showBackground = true, widthDp = 360, heightDp = 1500)
@Composable
private fun AssetsViewPreviewLoans() = AssetsViewPreview(darkTheme = false, PREVIEW_ASSETS, doneOpen = true)

@Preview(name = "Assets, loans, dark", showBackground = true, widthDp = 360, heightDp = 1500)
@Composable
private fun AssetsViewPreviewLoansDark() = AssetsViewPreview(darkTheme = true, PREVIEW_ASSETS, doneOpen = true)

@Composable
private fun AssetsViewPreview(darkTheme: Boolean, content: AssetsOut, doneOpen: Boolean = false) {
    val locale = LocalConfiguration.current.locales[0]
    SuperinTheme(darkTheme = darkTheme) {
        Surface(color = SuperinTheme.colors.groupedBackground) {
            ExpensesViews(ExpensesView.Assets, onView = {}, PaddingValues(0.dp), refreshing = false, onRefresh = {}) {
                assetsItems(
                    ScreenState.Data(content),
                    LocalDate.of(2026, 10, 5),
                    locale,
                    doneOpen = doneOpen,
                    onRetry = {},
                    onSelectCurrency = {},
                    onOpenAccount = {},
                    onAdd = {},
                    onToggleDone = {},
                    onOpenLoan = {},
                    onRepay = {},
                    onAddLoan = {},
                )
            }
        }
    }
}
```

- [ ] **Step 7: `apps/expenses/ui/src/main/kotlin/LoanSheet.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val LoanEdge = Modifier.padding(horizontal = Spacing.screenMargin)

// Which date the picker is choosing: the loan's, the due date, or (0 and up) the repayment at that index.
private const val PICK_DATE = -1
private const val PICK_DUE = -2

/**
 * The loan sheet (spec §4.4), one for adding and editing, in AccountSheet's shape: the draft lives in
 * [ExpensesScreen], which decides what Save and Delete call. Save sends the whole loan.
 *
 * @param currencies offered in the currency field, which an edit may change too (plan 2 deviation 10).
 * @param people the user's people, newest first: the person field suggests from them.
 * @param today the latest day the loan's date and a repayment's may be, and what "＋ Add repayment" dates.
 * @param error the Assets view's failure, drawn here because the scrim hides the screen's snackbar.
 * @param onDelete null for a new loan; asks first, naming [deleteName].
 */
@Composable
internal fun LoanSheet(
    editing: Boolean,
    draft: LoanDraft,
    onDraft: (LoanDraft) -> Unit,
    dirty: Boolean,
    currencies: List<String>,
    people: List<String>,
    today: LocalDate,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    deleteName: String,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    // The date being picked (PICK_DATE, PICK_DUE, or a repayment's index); null while no picker is open.
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val suggestions = personSuggestions(people, draft.person)
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        // No horizontal padding of its own: the inset groups pad the screen margin themselves.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.expenses_loan_edit else R.string.expenses_loan_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = LoanEdge.semantics { heading() },
            )
            CapsuleSegmentedControl(
                listOf(
                    stringResource(R.string.expenses_loan_direction_lend),
                    stringResource(R.string.expenses_loan_direction_borrow),
                ),
                selectedIndex = if (draft.direction == BORROWED) 1 else 0,
                onSelect = { onDraft(draft.copy(direction = if (it == 1) BORROWED else LENT)) },
                modifier = LoanEdge,
                role = Role.RadioButton,
            )
            // No spacedBy: the suggestions bring their own gap, so it opens and closes with them.
            Column(Modifier.fillMaxWidth()) {
                InsetGroup {
                    TextField(
                        value = draft.person,
                        onValueChange = { onDraft(draft.copy(person = it)) },
                        label = { Text(stringResource(R.string.expenses_loan_field_person)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                        colors = insetFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AnimatedRow(suggestions.ifEmpty { null }, topGap = Spacing.sm) { names ->
                    FlowRow(
                        LoanEdge.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        names.forEach { name ->
                            CapsuleChip(
                                selected = false,
                                onClick = { onDraft(draft.copy(person = name)) },
                                label = name,
                            )
                        }
                    }
                }
            }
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
                // On an edit too: PUT takes the whole loan, and a loan is no account (deviation 10).
                CurrencyField(
                    selected = draft.currency,
                    options = currencyOptions(currencies, draft.currency, locale),
                    onSelect = { onDraft(draft.copy(currency = it)) },
                )
                InsetSeparator()
                TextField(
                    value = draft.note,
                    onValueChange = { onDraft(draft.copy(note = it)) },
                    label = { Text(stringResource(R.string.expenses_loan_field_note)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            InsetGroup {
                DateRow(
                    stringResource(R.string.expenses_field_date),
                    draft.date.format(dates),
                    onClick = { picking = PICK_DATE },
                )
                InsetSeparator()
                // Optional: "None" until one is picked, and a remove control once it is (deviation 10).
                DateRow(
                    stringResource(R.string.expenses_loan_field_due),
                    draft.due?.format(dates) ?: stringResource(R.string.expenses_loan_due_none),
                    onClick = { picking = PICK_DUE },
                    onClear = { onDraft(draft.copy(due = null)) }.takeIf { draft.due != null },
                    clearLabel = stringResource(R.string.expenses_loan_due_remove),
                )
            }
            Text(
                stringResource(R.string.expenses_loan_repayments),
                style = MaterialTheme.typography.labelLarge,
                modifier = LoanEdge,
            )
            // No spacedBy here: the error row brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                // The group grows and shrinks as repayments come and go (spec §4.6).
                InsetGroup(Modifier.animateContentSize()) {
                    draft.repayments.forEachIndexed { i, r ->
                        if (i > 0) InsetSeparator()
                        RepaymentRow(
                            r,
                            dates,
                            locale,
                            onAmount = { onDraft(draft.withRepayment(i, r.copy(amount = it))) },
                            onPickDate = { picking = i },
                            onRemove = { onDraft(draft.withoutRepayment(i)) },
                        )
                    }
                    if (draft.repayments.isNotEmpty()) InsetSeparator()
                    SettingsRow(
                        "＋ " + stringResource(R.string.expenses_loan_repayment_add),
                        onClick = { onDraft(draft.withRepaymentAdded(today)) },
                    )
                }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, LoanEdge) }
            }

            Row(LoanEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_loan_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = draft.isValid, shape = PillShape) {
                    Text(stringResource(R.string.expenses_save))
                }
            }
        }
    }

    picking?.let { which ->
        val initial = when (which) {
            PICK_DATE -> draft.date
            PICK_DUE -> draft.due ?: today
            else -> draft.repayments.getOrNull(which)?.date ?: today
        }
        ExpenseDatePickerDialog(
            initial = initial,
            today = today,
            onDismiss = { picking = null },
            onPick = { day ->
                val next = when (which) {
                    PICK_DATE -> draft.copy(date = day)
                    PICK_DUE -> draft.copy(due = day)
                    else -> draft.repayments.getOrNull(which)?.let { draft.withRepayment(which, it.copy(date = day)) }
                }
                next?.let(onDraft)
                picking = null
            },
            // A due date may be any day; a repayment is never before its loan (spec §1.3).
            earliest = draft.date.takeIf { which >= 0 },
            allowFuture = which == PICK_DUE,
        )
    }

    if (confirming && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_loan_delete_title, deleteName)) },
            text = { Text(stringResource(R.string.expenses_loan_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onDelete()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.expenses_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.expenses_cancel)) }
            },
        )
    }
}

/** A labelled date that opens a picker; with [onClear], a control that takes the date off. */
@Composable
private fun DateRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    onClear: (() -> Unit)? = null,
    clearLabel: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            // Role.Button: not one by shape, but it opens a picker like one.
            .clickable(role = Role.Button, onClick = onClick)
            .minimumInteractiveComponentSize()
            .padding(start = Spacing.base, end = if (onClear == null) Spacing.base else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        if (onClear != null) {
            IconButton(onClick = onClear) {
                Icon(painterResource(SdkR.drawable.superin_ic_close), contentDescription = clearLabel)
            }
        }
    }
}

/** One repayment: its amount, its date (a picker), and a control that takes it off. */
@Composable
private fun RepaymentRow(
    repayment: RepaymentDraft,
    dates: DateTimeFormatter,
    locale: Locale,
    onAmount: (String) -> Unit,
    onPickDate: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = repayment.amount,
            onValueChange = onAmount,
            label = { Text(stringResource(R.string.expenses_field_amount)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            visualTransformation = remember(locale) { AmountGrouping(locale) },
            colors = insetFieldColors(),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onPickDate) { Text(repayment.date.format(dates)) }
        IconButton(onClick = onRemove) {
            Icon(
                painterResource(SdkR.drawable.superin_ic_close),
                contentDescription = stringResource(R.string.expenses_loan_repayment_remove),
            )
        }
    }
}

@Preview(name = "Loan sheet, light", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun LoanSheetPreviewLight() = LoanSheetPreview(darkTheme = false)

@Preview(name = "Loan sheet, dark", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun LoanSheetPreviewDark() = LoanSheetPreview(darkTheme = true)

/** A save that failed: the message inside the sheet, with the draft still in the fields. */
@Preview(name = "Loan sheet, save failed", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun LoanSheetPreviewFailing() =
    LoanSheetPreview(darkTheme = false, error = UserMessage(R.string.expenses_repay_over))

@Composable
private fun LoanSheetPreview(darkTheme: Boolean, error: UserMessage? = null) {
    val today = LocalDate.of(2026, 10, 5)
    SuperinTheme(darkTheme = darkTheme) {
        LoanSheet(
            editing = true,
            draft = LoanDraft(
                LENT,
                "Nam",
                "5000000",
                "VND",
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 10, 31),
                "",
                listOf(RepaymentDraft("2000000", LocalDate.of(2026, 9, 20))),
            ),
            onDraft = {},
            dirty = false,
            currencies = listOf("VND", "USD"),
            people = listOf("Nam", "Lan"),
            today = today,
            error = error,
            onSave = {},
            onDelete = {},
            deleteName = "Nam",
            onDismiss = {},
        )
    }
}
```

- [ ] **Step 8: Write the failing sheet tests**

Create `apps/expenses/ui/src/test/kotlin/LoanSheetTest.kt`:

```kotlin
package com.superin.apps.expenses

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.superin.apps.expenses.generated.LoanIn
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

private val TODAY = LocalDate.of(2026, 10, 5)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class LoanSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The sheet over its own draft, as ExpensesScreen keeps it. */
    @Composable
    private fun SheetUnderTest(
        start: LoanDraft,
        people: List<String> = emptyList(),
        onChange: (LoanDraft) -> Unit = {},
        onSave: () -> Unit = {},
        onDelete: (() -> Unit)? = null,
    ) {
        var draft by remember { mutableStateOf(start) }
        SuperinTheme {
            LoanSheet(
                editing = onDelete != null,
                draft = draft,
                onDraft = {
                    draft = it
                    onChange(it)
                },
                dirty = false,
                currencies = listOf("USD"),
                people = people,
                today = TODAY,
                error = null,
                onSave = onSave,
                onDelete = onDelete,
                deleteName = draft.person,
                onDismiss = {},
            )
        }
    }

    @Test
    fun `a new loan needs a person and an amount, and Borrow turns it around`() {
        var latest: LoanDraft? = null
        var saved = 0
        compose.setContent {
            SheetUnderTest(LoanDraft.new("USD", TODAY), onChange = { latest = it }, onSave = { saved++ })
        }
        compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo().assertIsNotEnabled()

        compose.onNodeWithText(string(R.string.expenses_loan_field_person)).performTextInput("Lan")
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("200")
        compose.onNodeWithText(string(R.string.expenses_loan_direction_borrow)).performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo().assertIsEnabled().performClick()

        assertEquals(1, saved)
        assertEquals(LoanIn("Lan", BORROWED, "200", "USD", "2026-10-05", null, null, emptyList()), latest?.toInput())
    }

    @Test
    fun `typing a name suggests the people who hold it, and a tap fills it in`() {
        var latest: LoanDraft? = null
        compose.setContent {
            SheetUnderTest(
                LoanDraft.new("USD", TODAY),
                people = listOf("Nam", "Lan", "Hoàng Nam"),
                onChange = { latest = it },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_loan_field_person)).performTextInput("nam")

        compose.onNodeWithText("Nam").assertIsDisplayed()
        compose.onNodeWithText("Lan").assertDoesNotExist()
        compose.onNodeWithText("Hoàng Nam").performClick()
        assertEquals("Hoàng Nam", latest?.person)
    }

    @Test
    fun `Add repayment fills in what remains, and a repayment can be removed`() {
        var latest: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(
            person = "Nam",
            amount = "500",
            repayments = listOf(RepaymentDraft("200", TODAY)),
        )
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onNodeWithText("＋ " + string(R.string.expenses_loan_repayment_add)).performScrollTo().performClick()
        assertEquals(listOf(RepaymentDraft("200", TODAY), RepaymentDraft("300", TODAY)), latest?.repayments)

        compose.onAllNodesWithContentDescription(string(R.string.expenses_loan_repayment_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        assertEquals(listOf(RepaymentDraft("300", TODAY)), latest?.repayments)
    }

    @Test
    fun `the due date is optional, and once set it can be taken off`() {
        var latest: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(person = "Nam", amount = "500", due = LocalDate.of(2026, 10, 31))
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }
        compose.onNodeWithText("Oct 31, 2026").assertIsDisplayed()

        compose.onNodeWithContentDescription(string(R.string.expenses_loan_due_remove)).performClick()

        assertNull(latest?.due)
        compose.onNodeWithText(string(R.string.expenses_loan_due_none)).assertIsDisplayed()
        compose.onNodeWithContentDescription(string(R.string.expenses_loan_due_remove)).assertDoesNotExist()
    }

    @Test
    fun `deleting asks first, naming the person`() {
        var deleted = 0
        val start = LoanDraft.new("USD", TODAY).copy(person = "Nam", amount = "500")
        compose.setContent { SheetUnderTest(start, onDelete = { deleted++ }) }

        compose.onNodeWithText(string(R.string.expenses_loan_delete)).performScrollTo().performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Delete the loan with “Nam”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals(1, deleted)
    }
}
```

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*LoanSheetTest*' --console=plain -q`
Expected: PASS (the sheet exists since Step 7). If a node is reported as not displayed, it sits below the sheet's fold: add `performScrollTo()` before the assertion, as the account tests do.

- [ ] **Step 9: The entry — the target, the push, the card dispatch**

In `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`:

Replace `AssetsTarget` and `assetsTargetOf` with:

```kotlin
/** A loan card's own events (apps/expenses/service/tools.py `_loan_card`). */
internal val LOAN_EVENTS = setOf("loan_added", "repaid")

/**
 * What opens the Assets view (spec §4.5, plan 1 deviation 1, plan 2 deviation 4): [account] an account whose sheet
 * opens once it is in the loaded view, [loan] a loan's, [currency] the currency the view's first open asks for (a
 * card's or a push's). Public: the public [ExpensesRoute] takes it.
 */
data class AssetsTarget(val account: String?, val currency: String?, val loan: String? = null) : Serializable

/**
 * `view=assets`, an `account` or a `loan` param, a net-worth card's params, or a loan card's (whose loan is its
 * `loanId`); anything else opens Spending.
 */
internal fun assetsTargetOf(params: Map<String, String>): AssetsTarget? {
    val netWorthCard = params["event"] in NET_WORTH_EVENTS
    val loanCard = params["event"] in LOAN_EVENTS
    val loan = params["loan"]?.ifEmpty { null } ?: params["loanId"]?.ifEmpty { null }?.takeIf { loanCard }
    if (params["view"] != "assets" && params["account"].isNullOrEmpty() && !netWorthCard && loan == null) return null
    return AssetsTarget(
        account = params["account"]?.ifEmpty { null },
        currency = params["currency"]?.ifEmpty { null },
        loan = loan,
    )
}

/**
 * The due push (spec §6, plan 2 deviation 6), worded by direction and by due versus overdue against the device's
 * [today]: the server sends data only. A push missing what it needs is dropped. Its tap opens the loan's sheet.
 */
internal fun loanDueNotification(data: Map<String, String>, locale: Locale, today: LocalDate): AppNotification? {
    fun text(key: String) = data[key]?.takeIf { it.isNotBlank() }
    val loan = text("loanId") ?: return null
    val person = text("person") ?: return null
    val currency = text("currency") ?: return null
    val remaining = text("remaining")?.takeIf { it.toBigDecimalOrNull() != null } ?: return null
    val due = text("due")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val lent = when (text("direction")) {
        LENT -> true
        BORROWED -> false
        else -> return null
    }
    val args = listOf(NotificationArg.Text(person), NotificationArg.Text(formatMoney(remaining, currency, locale)))
    val params = mapOf("view" to "assets", "loan" to loan, "currency" to currency)
    val days = overdueDays(due, today)
    if (days <= 0) {
        val body = if (lent) R.string.expenses_push_loan_due_lent else R.string.expenses_push_loan_due_borrowed
        return AppNotification(R.string.expenses_push_loan_due_title, body, bodyArgs = args, params = params)
    }
    val body = when {
        lent && days == 1L -> R.string.expenses_push_loan_overdue_lent_one
        lent -> R.string.expenses_push_loan_overdue_lent_other
        days == 1L -> R.string.expenses_push_loan_overdue_borrowed_one
        else -> R.string.expenses_push_loan_overdue_borrowed_other
    }
    return AppNotification(
        R.string.expenses_push_loan_overdue_title,
        body,
        bodyArgs = args + NotificationArg.Text(days.toString()),
        params = params,
    )
}
```

In `notification()`, the KDoc's first sentence becomes "Budget and loan pushes.", and the `when` gains, before `else -> null`:

```kotlin
            "expenses_loan_due" -> loanDueNotification(data, locale, LocalDate.now())
```

In `ChatCard`, the dispatch becomes:

```kotlin
        val expense = expenseCardOf(card)
        val budget = if (expense == null) budgetCardOf(card) else null
        val netWorth = if (expense == null && budget == null) netWorthCardOf(card) else null
        val loan = if (expense == null && budget == null && netWorth == null) loanCardOf(card) else null
        when {
            expense != null -> ExpensesChatCardRoute(expense, platform, onOpen)
            budget != null -> BudgetChatCard(budget, LocalDate.now(), onOpen)
            netWorth != null -> NetWorthChatCard(netWorth, onOpen)
            loan != null -> LoanChatCard(loan, onOpen)
            else -> DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        }
```

In `Content`, the comment's third line becomes: "`view`, `account` and `loan` by its links and its due push, and a net-worth or a loan card's own params open the Assets view too."

- [ ] **Step 10: The loan card**

In `apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt`, after `NetWorthChatCard`, add:

```kotlin
internal enum class LoanEvent { Added, Repaid }

/** What expenses.lend and expenses.repay put in their card (apps/expenses/service/tools.py `_loan_card`). */
internal data class LoanCard(
    val loanId: String,
    val person: String,
    val direction: String,
    val amount: String,
    val remaining: String,
    val currency: String,
    // null without a due date.
    val due: LocalDate?,
    val event: LoanEvent,
    val cardId: String?,
)

/** A loan card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun loanCardOf(card: ChatCard): LoanCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "loan_added" -> LoanEvent.Added
        "repaid" -> LoanEvent.Repaid
        else -> return null
    }
    fun text(key: String) = p[key]?.ifEmpty { null }
    fun decimal(key: String) = text(key)?.takeIf { it.toBigDecimalOrNull() != null }
    // "" is no due date; anything else must be one, and the key is always there (spec §5.2: exactly 8 params).
    val due = when (val d = p["due"]) {
        null -> return null
        "" -> null
        else -> runCatching { LocalDate.parse(d) }.getOrNull() ?: return null
    }
    return LoanCard(
        loanId = text("loanId") ?: return null,
        person = text("person") ?: return null,
        direction = text("direction")?.takeIf { it == LENT || it == BORROWED } ?: return null,
        amount = decimal("amount") ?: return null,
        remaining = decimal("remaining") ?: return null,
        currency = text("currency") ?: return null,
        due = due,
        event = event,
        cardId = card.id,
    )
}

/**
 * A loan after a chat write (spec §5.2): who owes whom and what remains, "repaid X of Y" once partly repaid, and the
 * due date; a settled loan says who paid whom back. Open lands on the Assets view with the loan's sheet open. Nothing
 * on it writes, so it has no ViewModel.
 */
@Composable
internal fun LoanChatCard(card: LoanCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val lent = card.direction == LENT
    val left = BigDecimal(card.remaining)
    val settled = left.signum() <= 0
    val event = when (card.event) {
        LoanEvent.Added -> R.string.expenses_card_loan_added
        LoanEvent.Repaid -> R.string.expenses_card_loan_repaid
    }
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_assets), open) } },
    ) {
        val who = when {
            settled && lent -> R.string.expenses_loan_paid_you_back
            settled -> R.string.expenses_loan_you_paid_back
            lent -> R.string.expenses_loan_owes_you
            else -> R.string.expenses_loan_you_owe
        }
        Text(stringResource(who, card.person), style = MaterialTheme.typography.titleMedium)
        Text(
            formatMoney(if (settled) card.amount else card.remaining, card.currency, locale),
            style = MaterialTheme.typography.headlineSmall,
        )
        val repaid = BigDecimal(card.amount) - left
        if (!settled && repaid.signum() > 0) {
            Text(
                stringResource(
                    R.string.expenses_loan_repaid_of,
                    formatMoney(repaid.toPlainString(), card.currency, locale),
                    formatMoney(card.amount, card.currency, locale),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val due = card.due
        if (!settled && due != null) {
            Text(
                stringResource(R.string.expenses_card_loan_due, shortDate(due, locale)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
```

After the net-worth previews, add:

```kotlin
@Preview(name = "Loan card, light", showBackground = true)
@Composable
private fun LoanChatCardLight() = LoanChatCardPreview()

@Preview(name = "Loan card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun LoanChatCardDark() = LoanChatCardPreview()

@Composable
private fun LoanChatCardPreview() {
    val due = LocalDate.of(2026, 10, 31)
    val added = LoanCard("l1", "Nam", LENT, "500000", "500000", "VND", due, LoanEvent.Added, null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            LoanChatCard(added, onOpen = {})
            // A repayment that leaves some to go, then one that settles it.
            LoanChatCard(added.copy(remaining = "300000", event = LoanEvent.Repaid), onOpen = {})
            LoanChatCard(
                added.copy(direction = BORROWED, person = "Lan", remaining = "0", event = LoanEvent.Repaid),
                onOpen = {},
            )
        }
    }
}
```

The two light/dark previews follow the owner rule for every card (spec §7).

- [ ] **Step 11: `ExpensesScreen.kt` — the loan sheet, Repaid with Undo, the Done list**

Add the imports `com.superin.apps.expenses.generated.LoanDeleted`, `LoanIn`, `LoanOut` and `RepayIn`.

After `private const val NEW_ACCOUNT = ""`, add:

```kotlin
/** The loan sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_LOAN = ""
```

In `ExpensesRoute`, after `onRestoreAccount = assetsVm::restoreAccount,`:

```kotlin
        onCreateLoan = assetsVm::createLoan,
        onSaveLoan = assetsVm::saveLoan,
        onRepayLoan = assetsVm::repayLoan,
        onDeleteLoan = assetsVm::deleteLoan,
        onRestoreLoan = assetsVm::restoreLoan,
```

In `ExpensesScreen`'s KDoc, after the `@param onDeleteAccount` line:

```kotlin
 * @param onSaveLoan puts the whole loan; the one-tap Repaid's Undo sends the loan as it was through it too.
 * @param onRepayLoan the one-tap Repaid: all that remains, as of [today].
 * @param onDeleteLoan hands back what DELETE returned, which is what Undo sends to [onRestoreLoan].
```

and its parameters gain, after `onRestoreAccount: (AccountDeleted) -> Unit,`:

```kotlin
    onCreateLoan: (LoanIn, () -> Unit) -> Unit,
    onSaveLoan: (String, LoanIn, () -> Unit) -> Unit,
    onRepayLoan: (String, RepayIn, () -> Unit) -> Unit,
    onDeleteLoan: (String, (LoanDeleted) -> Unit) -> Unit,
    onRestoreLoan: (LoanDeleted) -> Unit,
```

After `var pendingAccount by rememberSaveable { mutableStateOf<String?>(null) }`, add:

```kotlin
    // The loan sheet, as the account sheet: which loan (NEW_LOAN while adding), what it opened with, what has been
    // typed, and whether it tried a save or a delete.
    var loanFor by rememberSaveable { mutableStateOf<String?>(null) }
    var loanSeed by rememberSaveable { mutableStateOf<LoanDraft?>(null) }
    var loanDraft by rememberSaveable { mutableStateOf<LoanDraft?>(null) }
    var loanAttempted by rememberSaveable(loanFor) { mutableStateOf(false) }
    // Whether "Done (N)" shows the settled loans; collapsed until the user opens it (spec §4.2).
    var doneOpen by rememberSaveable { mutableStateOf(false) }
    // A card's, a link's or a push's loan, held until the Assets view has loaded.
    var pendingLoan by rememberSaveable { mutableStateOf<String?>(null) }
```

After `closeAccount()`, add:

```kotlin
    // And for the loan sheet, whose failures are the Assets view's too.
    fun closeLoan() {
        loanFor = null
        loanSeed = null
        loanDraft = null
        if (loanAttempted) onAssetsErrorShown()
    }
```

In `openBudgetEditor` and `openAccountSheet`, after their `if (accountFor != null) closeAccount()` / `if (budgetFor != null) closeBudget()` lines, add `if (loanFor != null) closeLoan()`. In the `LaunchedEffect(editExpenseId, items)` block, after `if (accountFor != null) closeAccount()`, add the same line.

After `openAccountSheet`, add:

```kotlin
    fun openLoanSheet(loan: LoanOut?) {
        // Sheets never stack.
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        val start = loan?.let(LoanDraft::of) ?: LoanDraft.new(
            newAccountCurrency(assetsLoaded?.currency, loaded?.selectedCurrency, locale),
            today,
        )
        loanFor = loan?.id ?: NEW_LOAN
        loanSeed = start
        loanDraft = start
    }
```

In `LaunchedEffect(openAssets)`, after `pendingAccount = asked.account`, add `pendingLoan = asked.loan`.

After the `LaunchedEffect(accountGone)` line, add:

```kotlin
    // The same for a loan (spec §4.5): its sheet opens once it is among the loaded view's loans; a gone one is ignored.
    LaunchedEffect(pendingLoan, assetsLoaded?.loans) {
        val id = pendingLoan ?: return@LaunchedEffect
        val loans = assetsLoaded?.loans ?: return@LaunchedEffect
        pendingLoan = null
        loans.find { it.id == id }?.let { openLoanSheet(it) }
    }
    val openLoanId = loanFor?.takeIf { it != NEW_LOAN }
    val loanGone = openLoanId != null && assetsLoaded != null && assetsLoaded.loans.none { it.id == openLoanId }
    LaunchedEffect(loanGone) { if (loanGone) closeLoan() }
```

After `saveAccount`, add:

```kotlin
    // Deleting a loan closes its sheet first, as deleting an account does; Undo restores exactly what DELETE returned.
    val loanDeletedText = stringResource(R.string.expenses_loan_deleted)
    fun deleteLoan(id: String) {
        loanAttempted = true
        onDeleteLoan(id) { removed ->
            closeLoan()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(loanDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreLoan(removed)
            }
        }
    }

    fun saveLoan(id: String, open: LoanDraft) {
        loanAttempted = true
        if (!open.isValid) return
        when {
            id == NEW_LOAN -> onCreateLoan(open.toInput()) { closeLoan() }
            // Nothing changed: nothing to send.
            open == loanSeed -> closeLoan()
            else -> onSaveLoan(id, open.toInput()) { closeLoan() }
        }
    }

    // The one-tap Repaid (spec §4.2): all that remains, as of today. Undo puts the loan back as it was (deviation 5).
    val repaidText = stringResource(R.string.expenses_loan_marked_repaid)
    fun repay(loan: LoanOut) {
        val before = loan.toInput()
        onRepayLoan(loan.id, repayAll(loan, today)) {
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(repaidText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onSaveLoan(loan.id, before) {}
            }
        }
    }
```

The `assetsItems(...)` call becomes:

```kotlin
                assetsItems(
                    assets,
                    today,
                    locale,
                    doneOpen = doneOpen,
                    onRetry = onRefreshAssets,
                    onSelectCurrency = onSelectAssetsCurrency,
                    onOpenAccount = { openAccountSheet(it) },
                    onAdd = { kind -> openAccountSheet(null, kind) },
                    onToggleDone = { doneOpen = !doneOpen },
                    onOpenLoan = ::openLoanSheet,
                    onRepay = ::repay,
                    onAddLoan = { openLoanSheet(null) },
                )
```

The Assets view's snackbar steps aside for the loan sheet too:

```kotlin
    // The Assets view's failures share the one snackbar; one a sheet of its tried shows inside that sheet instead.
    SuperinMessageSnackbar(
        assetsData?.error.takeUnless { (accountFor != null && accountAttempted) || (loanFor != null && loanAttempted) },
        snackbar,
        onShown = onAssetsErrorShown,
        onRetry = onRefreshAssets.takeIf { assetsData?.reloadFailed == true },
    )
```

At the end of `ExpensesScreen`, after the `AccountSheet` block:

```kotlin
    val loanId = loanFor
    val loanOpen = loanDraft
    if (loanId != null && loanOpen != null) {
        LoanSheet(
            editing = loanId != NEW_LOAN,
            draft = loanOpen,
            onDraft = { loanDraft = it },
            dirty = loanOpen != loanSeed,
            // The Assets view's currencies, then the Spending view's, as the account sheet offers them.
            currencies = assetsLoaded?.currencies.orEmpty() + loaded?.currencies.orEmpty(),
            people = assetsLoaded?.people.orEmpty(),
            today = today,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (loanAttempted) assetsData?.error else null,
            onSave = { saveLoan(loanId, loanOpen) },
            onDelete = { deleteLoan(loanId) }.takeIf { loanId != NEW_LOAN },
            deleteName = loanSeed?.person.orEmpty(),
            onDismiss = ::closeLoan,
        )
    }
```

In `ExpensesScreenPreview`, after `onRestoreAccount = {},`:

```kotlin
            onCreateLoan = { _, _ -> },
            onSaveLoan = { _, _, _ -> },
            onRepayLoan = { _, _, _ -> },
            onDeleteLoan = { _, _ -> },
            onRestoreLoan = {},
```

- [ ] **Step 12: Write the entry, card and screen tests**

In `apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt`, add the import `java.time.LocalDate`, and to the class:

```kotlin
    private val today = LocalDate.of(2026, 10, 5)

    private fun loanDue(direction: String = "lent", due: String = "2026-10-05") = mapOf(
        "type" to "expenses_loan_due",
        "loanId" to "l1",
        "person" to "Nam",
        "direction" to direction,
        "remaining" to "500000",
        "currency" to "VND",
        "due" to due,
    )

    @Test
    fun `a loan due today is worded by its direction and opens the loan`() {
        val lent = requireNotNull(loanDueNotification(loanDue(), locale, today))
        assertEquals(R.string.expenses_push_loan_due_title, lent.titleRes)
        assertEquals(R.string.expenses_push_loan_due_lent, lent.bodyRes)
        assertEquals(listOf(NotificationArg.Text("Nam"), NotificationArg.Text("₫500,000")), lent.bodyArgs)
        assertEquals(mapOf("view" to "assets", "loan" to "l1", "currency" to "VND"), lent.params)
        val borrowed = requireNotNull(loanDueNotification(loanDue("borrowed"), locale, today))
        assertEquals(R.string.expenses_push_loan_due_borrowed, borrowed.bodyRes)
        // The entry words it against the device's own today.
        val now = requireNotNull(entry.notification(loanDue(due = LocalDate.now().toString()), locale))
        assertEquals(R.string.expenses_push_loan_due_title, now.titleRes)
    }

    @Test
    fun `an overdue loan counts its days on the device and picks one or many`() {
        val one = requireNotNull(loanDueNotification(loanDue(due = "2026-10-04"), locale, today))
        assertEquals(R.string.expenses_push_loan_overdue_title, one.titleRes)
        assertEquals(R.string.expenses_push_loan_overdue_lent_one, one.bodyRes)
        assertEquals(NotificationArg.Text("1"), one.bodyArgs.last())
        val three = requireNotNull(loanDueNotification(loanDue("borrowed", due = "2026-10-02"), locale, today))
        assertEquals(R.string.expenses_push_loan_overdue_borrowed_other, three.bodyRes)
        assertEquals(
            listOf(NotificationArg.Text("Nam"), NotificationArg.Text("₫500,000"), NotificationArg.Text("3")),
            three.bodyArgs,
        )
    }

    @Test
    fun `a loan push missing what it needs is dropped`() {
        for (key in loanDue().keys - "type") assertNull(key, loanDueNotification(loanDue() - key, locale, today))
        assertNull(loanDueNotification(loanDue("gave"), locale, today))
        assertNull(loanDueNotification(loanDue(due = "soon"), locale, today))
        assertNull(loanDueNotification(loanDue() + ("remaining" to "lots"), locale, today))
    }

    @Test
    fun `a loan link, a loan push or a loan card opens the Assets view on that loan`() {
        val onLoan = AssetsTarget(account = null, currency = "VND", loan = "l1")
        assertEquals(onLoan, assetsTargetOf(mapOf("view" to "assets", "loan" to "l1", "currency" to "VND")))
        assertEquals(onLoan, assetsTargetOf(requireNotNull(loanDueNotification(loanDue(), locale, today)).params))
        val card = mapOf(
            "loanId" to "l1",
            "person" to "Nam",
            "direction" to "lent",
            "amount" to "500000",
            "remaining" to "500000",
            "currency" to "VND",
            "due" to "",
            "event" to "loan_added",
        )
        assertEquals(onLoan, assetsTargetOf(card))
        assertEquals(onLoan, assetsTargetOf(card + ("event" to "repaid")))
        assertNull(assetsTargetOf(card - "event"))
    }
```

In `apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt`, append to the class:

```kotlin
    @Test
    fun `a loan card parses its params, and another Expenses card is not one`() {
        val params = mapOf(
            "loanId" to "l1",
            "person" to "Nam",
            "direction" to "lent",
            "amount" to "500000",
            "remaining" to "300000",
            "currency" to "VND",
            "due" to "2026-10-31",
            "event" to "repaid",
        )
        val card = ChatCard(appId = "expenses", title = "Nam", params = params, id = "c1")
        assertEquals(
            LoanCard("l1", "Nam", LENT, "500000", "300000", "VND", LocalDate.of(2026, 10, 31), LoanEvent.Repaid, "c1"),
            loanCardOf(card),
        )
        // No due date: none on the card.
        assertNull(loanCardOf(card.copy(params = params + ("due" to "")))!!.due)
        for (key in params.keys) assertNull(key, loanCardOf(card.copy(params = params - key)))
        assertNull(loanCardOf(card.copy(params = params + ("direction" to "gave"))))
        assertNull(loanCardOf(card.copy(params = params + ("remaining" to "lots"))))
        assertNull(loanCardOf(card.copy(params = params + ("due" to "soon"))))
        assertNull(loanCardOf(card.copy(params = params + ("event" to "balance_set"))))
        assertNull(loanCardOf(card.copy(params = null)))
    }

    @Test
    fun `the loan card says who owes whom, what remains of what and when it is due, and Open opens it`() {
        val added = LoanCard("l1", "Nam", LENT, "500", "500", "USD", LocalDate.of(2026, 10, 31), LoanEvent.Added, "c1")
        val partly = LoanCard("l2", "Lan", BORROWED, "1000", "400", "USD", null, LoanEvent.Repaid, "c2")
        val settled = LoanCard("l3", "Mai", LENT, "80", "0", "USD", LocalDate.of(2026, 10, 1), LoanEvent.Repaid, "c3")
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    LoanChatCard(added, onOpen = { opened++ })
                    LoanChatCard(partly, onOpen = null)
                    LoanChatCard(settled, onOpen = null)
                }
            }
        }

        val texts = listOf(
            "Loan recorded",
            "Nam owes you",
            "$500.00",
            "Due Oct 31",
            "You owe Lan",
            "$400.00",
            "repaid $600.00 of $1,000.00",
            "Mai paid you back",
            "$80.00",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText("Repayment recorded", useUnmergedTree = true).assertCountEquals(2)
        // A settled loan has no due line.
        compose.onNodeWithText("Due Oct 1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_card_open_assets)).performClick()
        assertEquals(1, opened)
    }
```

Add the imports it needs that the file lacks (`androidx.compose.ui.test.assertCountEquals`, `androidx.compose.ui.test.onAllNodesWithText`).

In `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`:

Add the imports `com.superin.apps.expenses.generated.LoanDeleted`, `LoanIn`, `LoanOut`, `RepayIn` and `Repayment`.

Replace `assetsOf` with:

```kotlin
private fun assetsOf(accounts: List<AccountOut> = listOf(VCB, CASH, VISA), loans: List<LoanOut> = emptyList()) =
    AssetsOut(
        currencies = if (accounts.isEmpty()) emptyList() else listOf("USD"),
        currency = if (accounts.isEmpty()) null else "USD",
        net = if (accounts.isEmpty()) "0" else "11500.50",
        assetsTotal = if (accounts.isEmpty()) "0" else "12300.50",
        debtsTotal = if (accounts.isEmpty()) "0" else "800",
        changeVsLastMonth = if (accounts.isEmpty()) null else "1200",
        months = if (accounts.isEmpty()) monthEnds() else monthEnds("9800", "10300.50", "11500.50"),
        accounts = accounts,
        loans = loans,
        people = loans.map { it.person },
    )

// Loans in the server's order, TODAY being 5 October: Hùng 3 days overdue, Lan due today, Nam in 3 days with 150 of
// 500 repaid; Mai settled. None of their amounts is an account's, so each text is one row's.
private val HUNG =
    LoanOut("l3", "Hùng", "lent", "50", "USD", "2026-09-01", "2026-10-02", null, emptyList(), "50", false)
private val LAN =
    LoanOut("l2", "Lan", "borrowed", "1000", "USD", "2026-09-20", "2026-10-05", null, emptyList(), "1000", false)
private val NAM = LoanOut(
    "l1",
    "Nam",
    "lent",
    "500",
    "USD",
    "2026-09-28",
    "2026-10-08",
    "rent",
    listOf(Repayment("150", "2026-10-01")),
    "350",
    false,
)
private val MAI = LoanOut(
    "l4",
    "Mai",
    "lent",
    "80",
    "USD",
    "2026-08-01",
    null,
    null,
    listOf(Repayment("80", "2026-09-01")),
    "0",
    true,
)
private val LOANS = listOf(HUNG, LAN, NAM, MAI)
```

`ExpensesScreenUnderTest` gains, after `onRestoreAccount: (AccountDeleted) -> Unit = {},`:

```kotlin
    onCreateLoan: (LoanIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveLoan: (String, LoanIn, () -> Unit) -> Unit = { _, _, _ -> },
    onRepayLoan: (String, RepayIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteLoan: (String, (LoanDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreLoan: (LoanDeleted) -> Unit = {},
```

and passes them on, after `onRestoreAccount = onRestoreAccount,`:

```kotlin
                onCreateLoan = onCreateLoan,
                onSaveLoan = onSaveLoan,
                onRepayLoan = onRepayLoan,
                onDeleteLoan = onDeleteLoan,
                onRestoreLoan = onRestoreLoan,
```

In the class, after `private fun open(name: String) = ...`, add:

```kotlin
    /** Down to the list's end, so the loans card clears the accessory floating over the list's foot. */
    private fun toEnd() =
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
```

Append to the class:

```kotlin
    @Test
    fun `the loans card lists open loans with their due pills, and Done opens onto the settled ones`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = LOANS)),
                openAssets = ON_ASSETS,
            )
        }
        toEnd()

        val rows = listOf(
            string(R.string.expenses_loans_title),
            "Hùng owes you",
            "3 days overdue",
            "You owe Lan",
            "today",
            "$1,000.00",
            "Nam owes you",
            "$350.00",
            "repaid $150.00 of $500.00",
            "3 days left",
        )
        for (text in rows) compose.onNodeWithText(text).assertIsDisplayed()
        // Open ones by due date, as the server lists them.
        assertTrue(top("Hùng owes you") < top("You owe Lan"))
        assertTrue(top("You owe Lan") < top("Nam owes you"))
        compose.onAllNodesWithText(string(R.string.expenses_loan_repaid)).assertCountEquals(3)
        compose.onNodeWithText("Mai paid you back").assertDoesNotExist()

        compose.onNodeWithText("Done (1)").performClick()
        toEnd()

        compose.onNodeWithText("Mai paid you back").assertIsDisplayed()
        // A settled loan offers no Repaid.
        compose.onAllNodesWithText(string(R.string.expenses_loan_repaid)).assertCountEquals(3)
    }

    @Test
    fun `Repaid records what remains as of today, and Undo puts the loan back as it was`() {
        var repaid: Pair<String, RepayIn>? = null
        var saved: Pair<String, LoanIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = listOf(NAM))),
                openAssets = ON_ASSETS,
                onRepayLoan = { id, input, onSuccess ->
                    repaid = id to input
                    onSuccess()
                },
                onSaveLoan = { id, input, _ -> saved = id to input },
            )
        }
        toEnd()

        compose.onNodeWithText(string(R.string.expenses_loan_repaid)).performClick()

        assertEquals("l1" to RepayIn("350", "2026-10-05"), repaid)
        compose.onNodeWithText(string(R.string.expenses_loan_marked_repaid)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals("l1" to NAM.toInput(), saved)
    }

    @Test
    fun `tapping a loan opens its sheet, and Save puts the whole loan`() {
        var saved: Pair<String, LoanIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = listOf(NAM))),
                openAssets = ON_ASSETS,
                onSaveLoan = { id, input, onSuccess ->
                    saved = id to input
                    onSuccess()
                },
            )
        }
        toEnd()

        open("Nam owes you")
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("rent")).performTextReplacement("rent, October")
        saveButton().performClick()

        assertEquals("l1" to NAM.toInput().copy(note = "rent, October"), saved)
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting a loan asks first, closes the sheet, and Undo restores what DELETE returned`() {
        val gone = LoanDeleted(id = "l1", loan = NAM, createdAt = "2026-09-28T08:00:00Z")
        var deleted: String? = null
        var restored: LoanDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(loans = listOf(NAM))),
                openAssets = ON_ASSETS,
                onDeleteLoan = { id, onDeleted ->
                    deleted = id
                    onDeleted(gone)
                },
                onRestoreLoan = { restored = it },
            )
        }
        toEnd()

        open("Nam owes you")
        compose.onNodeWithText(string(R.string.expenses_loan_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete the loan with “Nam”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals("l1", deleted)
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_loan_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `a link's loan opens its sheet once the view has loaded, and a gone one is ignored`() {
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Loading)
        var target by mutableStateOf<AssetsTarget?>(AssetsTarget(account = null, currency = "USD", loan = "l1"))
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = target,
                onOpenAssetsConsumed = { target = null },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()

        assets = ScreenState.Data(assetsOf(loans = listOf(NAM)))
        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Nam")).assertIsDisplayed()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        target = AssetsTarget(account = null, currency = null, loan = "gone")
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_loan_edit)).assertDoesNotExist()
    }

    @Test
    fun `an empty Assets view offers lending too, which opens a new loan`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(emptyList())),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNodeWithText(string(R.string.expenses_loan_add)).performClick()

        compose.onNodeWithText(string(R.string.expenses_loan_new)).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_loan_direction_lend)) and isSelected()).assertIsDisplayed()
    }

    @Test
    fun `with no loan the loans card is its add row alone, and it adds a loan in the view's currency`() {
        var created: LoanIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onCreateLoan = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }
        toEnd()
        compose.onNodeWithText(string(R.string.expenses_loans_title)).assertDoesNotExist()

        compose.onNodeWithText("＋ " + string(R.string.expenses_loan_add)).performClick()
        compose.onNodeWithText(string(R.string.expenses_loan_field_person)).performTextInput("Sam")
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("20")
        saveButton().performClick()

        assertEquals(LoanIn("Sam", "lent", "20", "USD", "2026-10-05", null, null, emptyList()), created)
        compose.onNodeWithText(string(R.string.expenses_loan_new)).assertDoesNotExist()
    }
```

If one of these finds a row under the accessory or below the fold, scroll as the category tests do (`toEnd()`, or `performScrollToNode(hasText(...))` on the list) rather than changing the layout.

- [ ] **Step 13: The parity exceptions**

Append to `tools/lint/parity_exceptions.txt`, after the last `ExpensesChatCardTest.kt` line (keeping the file's sort order):

```
ExpensesChatCardTest.kt: the loan card says who owes whom, what remains of what and when it is due, and Open opens it — Compose UI test; the web has no component tests
ExpensesChatCardTest.kt: a loan card parses its params, and another Expenses card is not one — ported to web in task 7 of the loans plan
ExpensesAppEntryTest.kt: a loan due today is worded by its direction and opens the loan — ported to web in task 7 of the loans plan
ExpensesAppEntryTest.kt: an overdue loan counts its days on the device and picks one or many — ported to web in task 7 of the loans plan
ExpensesAppEntryTest.kt: a loan push missing what it needs is dropped — ported to web in task 7 of the loans plan
ExpensesAppEntryTest.kt: a loan link, a loan push or a loan card opens the Assets view on that loan — ported to web in task 7 of the loans plan
```

`LoanLogicTest.kt`, `LoanSheetTest.kt` and the new `ExpensesScreenTest.kt` tests need no line: no web file names those files yet (`LoanSheetTest.kt` and `ExpensesScreenTest.kt` never), so the lint does not check them, and it refuses a line for an unpaired file. Task 7 pairs `LoanLogicTest.kt` and removes the five "ported to web" lines.

- [ ] **Step 14: Run everything for this task**

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, so `web/src/generated/strings` carries the new strings.
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest lintDebug :app:testDebugUnitTest --tests '*AppEntryConformance*' --console=plain -q`. Expected: PASS, plan 1's screen, sheet and card tests included.
Run: `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py` and `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean.
Run: `cd web && npm run typecheck`. Expected: PASS (only generated strings changed there).

- [ ] **Step 15: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/LoanLogic.kt apps/expenses/ui/src/main/kotlin/LoansView.kt apps/expenses/ui/src/main/kotlin/LoanSheet.kt apps/expenses/ui/src/main/kotlin/AssetsView.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/test/kotlin/LoanLogicTest.kt apps/expenses/ui/src/test/kotlin/LoanSheetTest.kt apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt tools/lint/parity_exceptions.txt web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses-ui): the loans card with due pills and Repaid, the loan sheet, the loan card and the due push

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---


### Task 7: Web parity — the loans card, the loan sheet, Repaid with Undo, the loan card and the due push

**Files:**
- Create: `web/src/apps/expenses/LoansView.tsx`, `web/src/apps/expenses/LoanSheet.tsx`, `web/src/apps/expenses/LoanChatCard.tsx`
- Modify: `web/src/apps/expenses/expensesLogic.ts`, `web/src/apps/expenses/AssetsView.tsx`, `web/src/apps/expenses/ExpensesScreen.tsx`, `web/src/apps/expenses/ExpensesChatCard.tsx`, `web/src/platform/ui/DateTimeRows.tsx`, `tools/lint/parity_exceptions.txt`
- Test: `web/src/apps/expenses/expensesLogic.test.ts`

**Interfaces:**
- Consumes:
  - Task 5's `LoanOut`, `LoanIn`, `RepayIn`, `LoanDeleted` types, `AssetsOut.loans` and `people`, and the `AssetsController` methods `createLoan(input, onSuccess?)`, `saveLoan(id, input, onSuccess?)`, `repayLoan(id, input, onSuccess?)`, `deleteLoan(id, onDeleted?)` and `restoreLoan(deleted)`.
  - Task 6's string keys (codegen already copied them to `web/src/generated/strings`) and its Kotlin names and test titles, ported one for one.
- Produces:
  - In `expensesLogic.ts`: `LENT`, `BORROWED`, `DUE_SOON_DAYS`, `REPAYMENT_CAP`, `parseLoanAmount`, the types `RepaymentDraft`, `LoanDraft` and `DueState`, `loanDraftNew`, `loanDraftOf`, `loanDraftRemaining`, `loanDraftValid`, `loanDraftToInput`, `withRepaymentAdded`, `withRepayment`, `withoutRepayment`, `dueState`, `openLoans`, `settledLoans`, `amountLess`, `repaidOf`, `partlyRepaid`, `repayAll`, `loanToInput`, `foldName`, `personSuggestions`, `initialOf`, `overdueDays`, the type `LoanCard`, `loanCardOf`, `AssetsTarget.loan`, and `loanDueNotification`.
  - The components `LoanRow`, `DoneToggle`, `LoanSheet` and `LoanChatCard`.

The web has no `@Preview` and no component tests. Its gate is typecheck, lint, vitest and the parity lint, plus Task 8's browser pass.

`loanItems` lives in `AssetsView.tsx`, beside `ViewItem`, rather than in `LoansView.tsx` as on Android. That way `LoansView.tsx` imports nothing from `AssetsView.tsx`, and the two files never import each other.

- [ ] **Step 1: Write the failing logic tests**

In `web/src/apps/expenses/expensesLogic.test.ts`:

The `@/platform/dates` import is new: add `import { deviceTimeZone, ymdIn } from "@/platform/dates";` after the `@/generated/api` import. Add `LoanOut` to the type import from `./expensesApi`, and add these names to the import from `./expensesLogic`:

```ts
  BORROWED, dueState, foldName, initialOf, LENT, loanCardOf, loanDraftNew, loanDraftOf, loanDraftToInput, loanDraftValid,
  loanDueNotification, loanToInput, openLoans, overdueDays, parseLoanAmount, partlyRepaid, personSuggestions, repaidOf, repayAll,
  settledLoans, withoutRepayment, withRepayment, withRepaymentAdded, type LoanDraft,
```

At the end of the `// ExpensesChatCardTest.kt` section, just before the `// ExpensesScreen.kt comparisonText` comment, add:

```ts
test("a loan card parses its params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    loanId: "l1", person: "Nam", direction: "lent", amount: "500000", remaining: "300000", currency: "VND", due: "2026-10-31",
    event: "repaid",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Nam", params, id: "c1" };
  expect(loanCardOf(card)).toEqual({
    loanId: "l1", person: "Nam", direction: "lent", amount: "500000", remaining: "300000", currency: "VND", due: "2026-10-31",
    event: "repaid", cardId: "c1",
  });
  // No due date: none on the card.
  expect(loanCardOf({ ...card, params: { ...params, due: "" } })!.due).toBeNull();
  for (const key of Object.keys(params)) expect(loanCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, direction: "gave" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, remaining: "lots" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, due: "soon" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, event: "balance_set" } })).toBeNull();
  expect(loanCardOf({ ...card, params: undefined })).toBeNull();
});
```

In the `// ExpensesAppEntryTest.kt` section, change the existing test "view=assets, an account id or a net-worth card opens the Assets view": every `toEqual({ account: …, currency: … })` there gains `loan: null`. Kotlin's `AssetsTarget` defaults `loan` to null, so its test is unchanged. The web target is a plain object, where a null `loan` is not the same as a missing one.

```ts
  expect(assetsTargetOf({ view: "assets" })).toEqual({ account: null, currency: null, loan: null });
  expect(assetsTargetOf({ account: "a1" })).toEqual({ account: "a1", currency: null, loan: null });
```

and

```ts
  expect(assetsTargetOf(card)).toEqual({ account: null, currency: "VND", loan: null });
  expect(assetsTargetOf({ ...card, event: "net_worth" })).toEqual({ account: null, currency: "VND", loan: null });
```

After that test, before the `// AssetsLogicTest.kt` comment, add:

```ts
const loanDue = (direction = "lent", due = "2026-10-05"): Record<string, string> => ({
  type: "expenses_loan_due", loanId: "l1", person: "Nam", direction, remaining: "500000", currency: "VND", due,
});

test("a loan due today is worded by its direction and opens the loan", () => {
  const lent = loanDueNotification(loanDue(), LOCALE, day)!;
  expect(lent.titleKey).toBe("expenses_push_loan_due_title");
  expect(lent.bodyKey).toBe("expenses_push_loan_due_lent");
  expect(lent.bodyArgs).toEqual(["Nam", money("500000", "VND")]);
  expect(lent.params).toEqual({ view: "assets", loan: "l1", currency: "VND" });
  expect(loanDueNotification(loanDue("borrowed"), LOCALE, day)!.bodyKey).toBe("expenses_push_loan_due_borrowed");
  // The entry words it against the device's own today.
  const now = expensesNotification(loanDue("lent", ymdIn(Date.now(), deviceTimeZone())), LOCALE)!;
  expect(now.titleKey).toBe("expenses_push_loan_due_title");
});

test("an overdue loan counts its days on the device and picks one or many", () => {
  const one = loanDueNotification(loanDue("lent", "2026-10-04"), LOCALE, day)!;
  expect(one.titleKey).toBe("expenses_push_loan_overdue_title");
  expect(one.bodyKey).toBe("expenses_push_loan_overdue_lent_one");
  expect(one.bodyArgs.at(-1)).toBe("1");
  const three = loanDueNotification(loanDue("borrowed", "2026-10-02"), LOCALE, day)!;
  expect(three.bodyKey).toBe("expenses_push_loan_overdue_borrowed_other");
  expect(three.bodyArgs).toEqual(["Nam", money("500000", "VND"), "3"]);
});

test("a loan push missing what it needs is dropped", () => {
  for (const key of Object.keys(loanDue()).filter((k) => k !== "type")) {
    expect(loanDueNotification(without(loanDue(), key), LOCALE, day), key).toBeNull();
  }
  expect(loanDueNotification(loanDue("gave"), LOCALE, day)).toBeNull();
  expect(loanDueNotification(loanDue("lent", "soon"), LOCALE, day)).toBeNull();
  expect(loanDueNotification({ ...loanDue(), remaining: "lots" }, LOCALE, day)).toBeNull();
});

test("a loan link, a loan push or a loan card opens the Assets view on that loan", () => {
  const onLoan = { account: null, currency: "VND", loan: "l1" };
  expect(assetsTargetOf({ view: "assets", loan: "l1", currency: "VND" })).toEqual(onLoan);
  expect(assetsTargetOf(loanDueNotification(loanDue(), LOCALE, day)!.params)).toEqual(onLoan);
  const card = {
    loanId: "l1", person: "Nam", direction: "lent", amount: "500000", remaining: "500000", currency: "VND", due: "",
    event: "loan_added",
  };
  expect(assetsTargetOf(card)).toEqual(onLoan);
  expect(assetsTargetOf({ ...card, event: "repaid" })).toEqual(onLoan);
  expect(assetsTargetOf(without(card, "event"))).toBeNull();
});
```

At the end of the file, append:

```ts
// LoanLogicTest.kt
/** 500 lent to Nam on 28 September, 200 repaid on 1 October. */
const lentToNam = (due: string | null, remaining = "300", settled = false): LoanOut => ({
  id: "l1", person: "Nam", direction: "lent", amount: "500", currency: "VND", date: "2026-09-28", due, note: null,
  repayments: [{ amount: "200", date: "2026-10-01" }], remaining, settled,
});

test("a typed loan amount is above zero, two decimals at most, and written plain", () => {
  expect(parseLoanAmount(" 500000 ")).toBe("500000");
  expect(parseLoanAmount("12,5")).toBe("12.5");
  expect(parseLoanAmount("12.")).toBe("12");
  expect(parseLoanAmount("1234567890.12")).toBe("1234567890.12");
  for (const bad of ["", "0", "0.00", "-5", "1.234", "12345678901", "5k", "1e3"]) expect(parseLoanAmount(bad), bad).toBeNull();
});

test("the due pill counts down from a week, says today, then counts the days overdue", () => {
  expect(dueState(lentToNam("2026-10-13"), TODAY)).toBeNull();
  expect(dueState(lentToNam("2026-10-12"), TODAY)).toEqual({ kind: "daysLeft", days: 7 });
  expect(dueState(lentToNam("2026-10-06"), TODAY)).toEqual({ kind: "daysLeft", days: 1 });
  expect(dueState(lentToNam("2026-10-05"), TODAY)).toEqual({ kind: "today" });
  expect(dueState(lentToNam("2026-10-02"), TODAY)).toEqual({ kind: "overdue", days: 3 });
  expect(dueState(lentToNam(null), TODAY)).toBeNull();
  expect(dueState(lentToNam("2026-10-02", "0", true), TODAY)).toBeNull();
});

test("a draft is valid with a person and an amount, and never repays more than it lends or before it", () => {
  const draft = loanDraftNew("VND", TODAY);
  expect(loanDraftValid(draft)).toBe(false);
  const named: LoanDraft = { ...draft, person: "Nam", amount: "500000" };
  expect(loanDraftValid(named)).toBe(true);
  expect(loanDraftValid({ ...named, person: " " })).toBe(false);
  expect(loanDraftValid({ ...named, person: "x".repeat(61) })).toBe(false);
  expect(loanDraftValid({ ...named, note: "x".repeat(201) })).toBe(false);
  expect(loanDraftValid({ ...named, amount: "0" })).toBe(false);
  const paid: LoanDraft = { ...named, repayments: [{ amount: "500000", date: TODAY }] };
  expect(loanDraftValid(paid)).toBe(true);
  expect(loanDraftValid({ ...paid, repayments: [{ amount: "500001", date: TODAY }] })).toBe(false);
  expect(loanDraftValid({ ...paid, repayments: [{ amount: "", date: TODAY }] })).toBe(false);
  expect(loanDraftValid({ ...paid, repayments: [{ amount: "1", date: "2026-10-04" }] })).toBe(false);
});

test("a draft goes out whole, repayments oldest first and an empty note as none", () => {
  const draft: LoanDraft = {
    direction: BORROWED, person: " Lan ", amount: "2000000.50", currency: "VND", date: "2026-09-01", due: "2026-10-31", note: " ",
    repayments: [{ amount: "500", date: "2026-10-02" }, { amount: "1,5", date: "2026-09-15" }],
  };
  expect(loanDraftToInput(draft)).toEqual({
    person: "Lan", direction: BORROWED, amount: "2000000.50", currency: "VND", date: "2026-09-01", due: "2026-10-31", note: null,
    repayments: [{ amount: "1.5", date: "2026-09-15" }, { amount: "500", date: "2026-10-02" }],
  });
});

test("a loan opens in the sheet as it stands, and puts back the same", () => {
  const l: LoanOut = { ...lentToNam("2026-10-08"), amount: "500.00", note: "rent" };
  expect(loanDraftOf(l)).toEqual({
    direction: LENT, person: "Nam", amount: "500", currency: "VND", date: "2026-09-28", due: "2026-10-08", note: "rent",
    repayments: [{ amount: "200", date: "2026-10-01" }],
  });
  expect(loanToInput(l)).toEqual({
    person: "Nam", direction: LENT, amount: "500.00", currency: "VND", date: "2026-09-28", due: "2026-10-08", note: "rent",
    repayments: [{ amount: "200", date: "2026-10-01" }],
  });
});

test("Add repayment fills in what remains, dated today, and nothing once it is all repaid", () => {
  const draft: LoanDraft = {
    ...loanDraftNew("VND", TODAY), person: "Nam", amount: "500000", repayments: [{ amount: "200000", date: TODAY }],
  };
  const added = withRepaymentAdded(draft, TODAY);
  expect(added.repayments.at(-1)).toEqual({ amount: "300000", date: TODAY });
  expect(withRepaymentAdded(added, TODAY).repayments.at(-1)).toEqual({ amount: "", date: TODAY });
  expect(withoutRepayment(added, 0).repayments).toEqual([{ amount: "300000", date: TODAY }]);
  expect(withRepayment(added, 1, { amount: "1", date: TODAY }).repayments[1]).toEqual({ amount: "1", date: TODAY });
});

test("Repaid sends all that remains as of today, and a row says what was repaid of what", () => {
  const l = lentToNam("2026-10-08");
  expect(repayAll(l, TODAY)).toEqual({ amount: "300", date: "2026-10-05" });
  expect(repaidOf(l)).toBe("200");
  expect(partlyRepaid(l)).toBe(true);
  expect(partlyRepaid({ ...l, repayments: [], remaining: "500" })).toBe(false);
  expect(partlyRepaid({ ...l, remaining: "0", settled: true })).toBe(false);
});

test("open loans keep the server's order and settled ones come apart", () => {
  const a = { ...lentToNam("2026-10-02"), id: "a" };
  const b = { ...lentToNam(null), id: "b" };
  const done = { ...lentToNam(null, "0", true), id: "c" };
  expect(openLoans([a, b, done]).map((l) => l.id)).toEqual(["a", "b"]);
  expect(settledLoans([a, b, done]).map((l) => l.id)).toEqual(["c"]);
});

test("a typed name suggests at most four people who hold it, ignoring case and accents", () => {
  const people = ["Nam", "Hoàng Nam", "Lan", "Nâm", "Nam Anh", "Bé Nam"];
  expect(personSuggestions(people, "nam")).toEqual(["Nam", "Hoàng Nam", "Nâm", "Nam Anh"]);
  // The name exactly as typed is no suggestion.
  expect(personSuggestions(people, "Nam")).toEqual(["Hoàng Nam", "Nâm", "Nam Anh", "Bé Nam"]);
  expect(personSuggestions(people, " ")).toEqual([]);
  expect(personSuggestions(people, "LAN ")).toEqual(["Lan"]);
  expect(foldName("  Đức   Ân ")).toBe("duc an");
});

test("a row's tile is the person's first letter", () => {
  expect(initialOf("nam", "en")).toBe("N");
  expect(initialOf(" đức", "vi")).toBe("Đ");
});

test("days overdue are counted from the due date to today", () => {
  expect(overdueDays(TODAY, TODAY)).toBe(0);
  expect(overdueDays("2026-10-02", TODAY)).toBe(3);
  expect(overdueDays("2026-10-06", TODAY)).toBe(-1);
});
```

`TODAY` is the `// AssetsLogicTest.kt` section's `"2026-10-05"`. `day` and `without` are the file's own, and `money` and `LOCALE` belong to the `// ExpensesAppEntryTest.kt` section.

Run: `cd web && npx vitest run src/apps/expenses/expensesLogic.test.ts`
Expected: FAIL: `parseLoanAmount`, `loanCardOf`, `loanDueNotification` and the rest are not exported.

- [ ] **Step 2: The loan logic in `web/src/apps/expenses/expensesLogic.ts`**

The `@/platform/dates` import becomes:

```ts
import { dayOrNull, daysBetween, daysInMonth, deviceTimeZone, monthOf, ymdIn } from "@/platform/dates";
```

The type import from `./expensesApi` gains `LoanIn, LoanOut, RepayIn`.

`expensesNotification`'s KDoc first sentence becomes "ExpensesAppEntry.kt notification(): Expenses' budget and loan pushes." Its `switch` gains, before `default:`:

```ts
    case "expenses_loan_due":
      return loanDueNotification(data, locale, ymdIn(Date.now(), deviceTimeZone()));
```

Replace `AssetsTarget` and `assetsTargetOf` with:

```ts
/** A loan card's own events (ExpensesAppEntry.kt LOAN_EVENTS, apps/expenses/service/tools.py `_loan_card`). */
const LOAN_EVENTS: readonly string[] = ["loan_added", "repaid"];

/**
 * ExpensesAppEntry.kt AssetsTarget (plan 1 deviation 1, plan 2 deviation 4): an account or a loan whose sheet opens
 * once it is in the loaded view, and the currency the view's first open asks for.
 */
export type AssetsTarget = { account: string | null; currency: string | null; loan: string | null };

/**
 * `view=assets`, an `account` or a `loan` param, a net-worth card's params, or a loan card's (whose loan is its
 * `loanId`); anything else opens Spending.
 */
export function assetsTargetOf(params: Readonly<Record<string, string>>): AssetsTarget | null {
  const netWorthCard = NET_WORTH_EVENTS.includes(params.event ?? "");
  const loanCard = LOAN_EVENTS.includes(params.event ?? "");
  const loan = params.loan || (loanCard && params.loanId) || null;
  if (params.view !== "assets" && !params.account && !netWorthCard && loan === null) return null;
  return { account: params.account || null, currency: params.currency || null, loan };
}
```

At the end of the file, append:

```ts
// LoanLogic.kt: the person owes the user, or the user owes the person (apps/expenses/service/loans.py).
export const LENT = "lent";
export const BORROWED = "borrowed";

/** The due pill shows from this many days before the due date (spec §4.2: "≤ 7 days"). */
export const DUE_SOON_DAYS = 7;

// apps/expenses/service/models.py: a 1..60 person, a note of at most 200, at most 200 repayments.
const PERSON_MAX = 60;
const NOTE_MAX = 200;
export const REPAYMENT_CAP = 200;

/**
 * LoanLogic.kt parseLoanAmount: a typed amount as the server takes it (`Amount`): above 0, two decimals, 12 digits in
 * all, written plain as BigDecimal.toPlainString does ("007" is "7", "12." is "12"). "," reads as the point. null
 * when the text is not one.
 */
export function parseLoanAmount(text: string): string | null {
  const typed = text.trim().replaceAll(",", ".");
  if (!/^\d+(\.\d{0,2})?$/.test(typed)) return null;
  const [whole, fraction = ""] = typed.split(".");
  const digits = whole.replace(/^0+(?=\d)/, "");
  if (digits.length > 10) return null;
  const plain = fraction === "" ? digits : `${digits}.${fraction}`;
  return isPositive(plain) ? plain : null;
}

/** One repayment as the loan sheet holds it (LoanLogic.kt RepaymentDraft). `date` is "YYYY-MM-DD". */
export type RepaymentDraft = { amount: string; date: string };

/** What the loan sheet's fields hold, as typed (LoanLogic.kt LoanDraft). Days are "YYYY-MM-DD"; `due` null for none. */
export type LoanDraft = {
  direction: string; person: string; amount: string; currency: string; date: string; due: string | null; note: string;
  repayments: RepaymentDraft[];
};

/** A new loan (spec §4.4): lent, as of today, with no due date. */
export const loanDraftNew = (currency: string, today: string): LoanDraft => ({
  direction: LENT, person: "", amount: "", currency, date: today, due: null, note: "", repayments: [],
});

/** `loan` as the sheet opens it: its own fields, each amount as a field shows it ("500.00" reads "500"). */
export const loanDraftOf = (loan: LoanOut): LoanDraft => ({
  direction: loan.direction, person: loan.person, amount: shownLimit(loan.amount), currency: loan.currency, date: loan.date,
  due: loan.due, note: loan.note ?? "", repayments: loan.repayments.map((r) => ({ amount: shownLimit(r.amount), date: r.date })),
});

/** LoanDraft.remaining: the amount less the repayments, as typed; null while any of them is not an amount. */
export function loanDraftRemaining(d: LoanDraft): Decimal | null {
  const amount = parseLoanAmount(d.amount);
  if (amount === null) return null;
  let left = decimalOf(amount)!;
  for (const r of d.repayments) {
    const paid = parseLoanAmount(r.amount);
    if (paid === null) return null;
    const p = decimalOf(paid)!;
    left = addDecimals(left, { unscaled: -p.unscaled, scale: p.scale });
  }
  return left;
}

/**
 * The server's checks (loans.py check_loan): a person, an amount, repayments that parse, none before the loan, and
 * never more repaid than lent. The pickers keep the loan's and the repayments' dates out of the future.
 */
export function loanDraftValid(d: LoanDraft): boolean {
  const person = d.person.trim().length;
  const left = loanDraftRemaining(d);
  return person >= 1 && person <= PERSON_MAX && d.note.trim().length <= NOTE_MAX
    && (d.direction === LENT || d.direction === BORROWED) && CURRENCY.test(d.currency)
    && d.repayments.length <= REPAYMENT_CAP && d.repayments.every((r) => r.date >= d.date)
    && left !== null && left.unscaled >= ZERO;
}

/** The whole loan, as POST and PUT take it: repayments oldest first, an empty note as none. Only for a valid draft. */
export const loanDraftToInput = (d: LoanDraft): LoanIn => ({
  person: d.person.trim(), direction: d.direction, amount: parseLoanAmount(d.amount)!, currency: d.currency, date: d.date,
  due: d.due, note: d.note.trim() === "" ? null : d.note.trim(),
  // A stable sort, as Kotlin's sortedBy: two repayments on one day keep their order.
  repayments: [...d.repayments]
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0))
    .map((r) => ({ amount: parseLoanAmount(r.amount)!, date: r.date })),
});

/** "＋ Add repayment" (plan 2 deviation 10): a row for what still remains, dated today; empty when nothing does. */
export function withRepaymentAdded(d: LoanDraft, today: string): LoanDraft {
  const left = loanDraftRemaining(d);
  const amount = left !== null && left.unscaled > ZERO ? shownLimit(plainOf(left)) : "";
  return { ...d, repayments: [...d.repayments, { amount, date: today }] };
}

export const withRepayment = (d: LoanDraft, index: number, repayment: RepaymentDraft): LoanDraft =>
  ({ ...d, repayments: d.repayments.map((r, i) => (i === index ? repayment : r)) });

export const withoutRepayment = (d: LoanDraft, index: number): LoanDraft =>
  ({ ...d, repayments: d.repayments.filter((_, i) => i !== index) });

/** A loan row's due pill (LoanLogic.kt DueState, spec §4.2, plan 2 deviation 8). */
export type DueState = { kind: "daysLeft"; days: number } | { kind: "today" } | { kind: "overdue"; days: number };

/** None for a settled loan, an undated one, or one due more than DUE_SOON_DAYS out. */
export function dueState(loan: LoanOut, today: string): DueState | null {
  if (loan.settled || loan.due === null) return null;
  const days = daysBetween(today, loan.due);
  if (days < 0) return { kind: "overdue", days: -days };
  if (days === 0) return { kind: "today" };
  return days <= DUE_SOON_DAYS ? { kind: "daysLeft", days } : null;
}

// The server lists open loans first, soonest due first, then settled ones newest first (plan 2 deviation 2).
export const openLoans = (loans: readonly LoanOut[]): LoanOut[] => loans.filter((l) => !l.settled);
export const settledLoans = (loans: readonly LoanOut[]): LoanOut[] => loans.filter((l) => l.settled);

/** `amount − remaining`, exactly, as BigDecimal subtracts: what a loan or a loan card has had repaid. */
export function amountLess(amount: string, remaining: string): string {
  const left = amountOrZero(remaining);
  return plainOf(addDecimals(amountOrZero(amount), { unscaled: -left.unscaled, scale: left.scale }));
}

/** What has been repaid so far: the amount less what remains. */
export const repaidOf = (loan: LoanOut): string => amountLess(loan.amount, loan.remaining);

/** An open loan with a repayment: its row adds "repaid X of Y" (spec §4.2). */
export const partlyRepaid = (loan: LoanOut): boolean => !loan.settled && loan.repayments.length > 0;

/** The one-tap Repaid (spec §4.2): all that remains, as of today. */
export const repayAll = (loan: LoanOut, today: string): RepayIn => ({ amount: loan.remaining, date: today });

/** The loan as it stands, as PUT takes it: Undo of a Repaid puts this back (plan 2 deviation 5). */
export const loanToInput = (l: LoanOut): LoanIn => ({
  person: l.person, direction: l.direction, amount: l.amount, currency: l.currency, date: l.date, due: l.due, note: l.note,
  repayments: l.repayments,
});

/** A name as matching reads it: no accents, đ as d, one case, single spaces (categories.py `plain`). */
export const foldName = (name: string): string =>
  name.replaceAll("đ", "d").replaceAll("Đ", "D").normalize("NFD").replace(/\p{Mn}+/gu, "").toLowerCase().trim().replace(/\s+/g, " ");

/**
 * Up to `limit` of `people` whose name holds what is typed, ignoring case and accents (plan 2 deviation 10): none for
 * an empty field, and never the name exactly as typed.
 */
export function personSuggestions(people: readonly string[], typed: string, limit = 4): string[] {
  const wanted = foldName(typed);
  if (wanted === "") return [];
  return people.filter((p) => p !== typed.trim() && foldName(p).includes(wanted)).slice(0, limit);
}

/** The row's tile (plan 2 deviation 8): the person's first character, as the language capitalises it. */
export function initialOf(person: string, locale: Locale): string {
  const name = person.trim();
  return name === "" ? name : firstGrapheme(name).toLocaleUpperCase(locale);
}

/**
 * Days from `due` to `today`: 0 on the day, more each day after it. Counted on the device, so a push the daily quota
 * held back still reads right (plan 2 deviation 6).
 */
export const overdueDays = (due: string, today: string): number => daysBetween(due, today);

/** What expenses.lend and expenses.repay put in their card (apps/expenses/service/tools.py `_loan_card`). */
export type LoanCard = {
  loanId: string; person: string; direction: string; amount: string; remaining: string; currency: string;
  // null without a due date.
  due: string | null; event: "loan_added" | "repaid"; cardId: string | null;
};

/** A loan card with every field readable, else null (and the entry falls back to the default card). */
export function loanCardOf(card: components["schemas"]["ChatCard"]): LoanCard | null {
  const p = card.params ?? {};
  const event = p.event;
  if (event !== "loan_added" && event !== "repaid") return null;
  // "" is no due date; anything else must be one, and the key is always there (spec §5.2: exactly 8 params).
  if (p.due === undefined) return null;
  const due = p.due === "" ? null : dayOrNull(p.due);
  if (p.due !== "" && due === null) return null;
  const loanId = p.loanId || null;
  const person = p.person || null;
  const currency = p.currency || null;
  const direction = p.direction === LENT || p.direction === BORROWED ? p.direction : null;
  const amount = decimalOrNull(p.amount);
  const remaining = decimalOrNull(p.remaining);
  if (loanId === null || person === null || currency === null || direction === null || amount === null || remaining === null) {
    return null;
  }
  return { loanId, person, direction, amount, remaining, currency, due, event, cardId: card.id ?? null };
}

/**
 * ExpensesAppEntry.kt loanDueNotification (spec §6, plan 2 deviation 6): the due push, worded by direction and by due
 * versus overdue against the device's `today`; the server sends data only. A push missing what it needs is dropped.
 * Its tap opens the loan's sheet. React-free, as expensesNotification.
 */
export function loanDueNotification(data: Readonly<Record<string, string>>, locale: Locale, today: string): AppNotification | null {
  const text = (key: string): string | null => (data[key]?.trim() ? data[key] : null);
  const loan = text("loanId");
  const person = text("person");
  const currency = text("currency");
  const remaining = text("remaining");
  const due = dayOrNull(text("due") ?? undefined);
  const direction = text("direction");
  if (loan === null || person === null || currency === null || remaining === null || decimalOf(remaining) === null || due === null) {
    return null;
  }
  if (direction !== LENT && direction !== BORROWED) return null;
  const lent = direction === LENT;
  const args: NotificationArg[] = [person, formatMoney(remaining, currency, locale)];
  const params = { view: "assets", loan, currency };
  const days = overdueDays(due, today);
  if (days <= 0) {
    const bodyKey = lent ? "expenses_push_loan_due_lent" : "expenses_push_loan_due_borrowed";
    return { titleKey: "expenses_push_loan_due_title", bodyKey, bodyArgs: args, params };
  }
  // An Android push body cannot be a plural resource, so each has a _one and an _other string (deviation 6).
  const bodyKey = `expenses_push_loan_overdue_${lent ? "lent" : "borrowed"}_${days === 1 ? "one" : "other"}`;
  return { titleKey: "expenses_push_loan_overdue_title", bodyKey, bodyArgs: [...args, String(days)], params };
}
```

`ZERO`, `decimalOf`, `addDecimals`, `plainOf`, `amountOrZero`, `shownLimit`, `decimalOrNull`, `isPositive`, `firstGrapheme` and `CURRENCY` are the file's own, defined above the appended block.

Run the Step 1 command. Expected: PASS.

- [ ] **Step 3: `DateRow` takes a floor and an empty value**

In `web/src/platform/ui/DateTimeRows.tsx`, replace `DateRow` with:

```tsx
/**
 * A calendar day row. iOS's Clear ("") is ignored, and a day outside `min`..`max` becomes the nearer bound. A null
 * `value` is no day yet: the row shows `placeholder`, and the picker opens on today.
 */
export function DateRow({ label, value, min, max, placeholder, onChange, separator }: {
  label: string;
  value: string | null;
  min?: string;
  max?: string;
  placeholder?: string;
  onChange(v: string): void;
  separator?: boolean;
}) {
  const { locale } = useT();
  return (
    <PickerRow label={label} shown={value === null ? (placeholder ?? "") : formatDate(value, locale)} separator={separator}>
      <input
        type="date"
        value={value ?? ""}
        min={min}
        max={max}
        aria-label={label}
        onChange={(e) => {
          const v = e.target.value;
          if (!v) return;
          const floored = min && v < min ? min : v;
          onChange(max ? clampDay(floored, max) : floored);
        }}
        className={NATIVE}
      />
    </PickerRow>
  );
}
```

Every existing caller passes a string `value` and neither new prop, so each one behaves as before.

- [ ] **Step 4: `web/src/apps/expenses/LoansView.tsx`**

```tsx
"use client";
import { useId } from "react";
import { motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { Icon } from "@/platform/ui/Icon";
import { Separator } from "@/platform/ui/InsetGroup";
import { medium } from "@/platform/ui/motion";
import type { LoanOut } from "./expensesApi";
import { dueState, formatMoney, initialOf, LENT, partlyRepaid, repaidOf, type DueState } from "./expensesLogic";

/** Where a row's text starts: the row's 16px inset, the 40px tile, the 12px gap (AssetsView.tsx TEXT_INDENT). */
const LOAN_TEXT_INDENT = 68;

/** "Nam owes you" / "You owe Lan"; once settled, "Nam paid you back" / "You paid Lan back" (deviation 8). */
function titleKeyOf(loan: LoanOut): string {
  const lent = loan.direction === LENT;
  if (loan.settled) return lent ? "expenses_loan_paid_you_back" : "expenses_loan_you_paid_back";
  return lent ? "expenses_loan_owes_you" : "expenses_loan_you_owe";
}

/**
 * One loan (LoansView.kt LoanRow, spec §4.2): the person's initial, who owes whom, "repaid X of Y" once partly repaid,
 * the due pill, what remains, and the one-tap "Repaid". A settled row says who paid whom back, with the loan's amount
 * and no button. The whole row opens the sheet. Repaid is its own button laid over it, never inside it, because a
 * button may not hold another. The row's button is named by the row's own lines.
 *
 * @param onRepay null on a settled row, which has no Repaid.
 */
export function LoanRow({ loan, today, separator, onOpen, onRepay }: {
  loan: LoanOut;
  today: string;
  separator: boolean;
  onOpen(): void;
  onRepay: (() => void) | null;
}) {
  const { t, locale } = useT();
  const id = useId();
  const state = dueState(loan, today);
  const shown = loan.settled ? loan.amount : loan.remaining;
  // Borrowed in the error colour, as a debt (deviation 8); a settled row in the secondary colour.
  const tone = loan.settled ? "text-label2" : loan.direction === LENT ? "text-label" : "text-red";
  return (
    <div className="relative">
      {separator && <Separator indent={LOAN_TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        aria-labelledby={`${id}-title ${id}-repaid ${id}-due ${id}-amount`}
        className="absolute inset-0 size-full transition-colors duration-200 active:bg-hairline"
      />
      {/* Taps pass through to the row's button, except on Repaid. */}
      <div className="pointer-events-none relative flex min-h-12 items-center gap-3 px-4 py-2">
        {/* Decorative: the name is in the first line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-full bg-tint-soft text-title-medium text-label">
          {initialOf(loan.person, locale)}
        </span>
        <span aria-hidden className="flex min-w-0 flex-1 flex-col">
          <span id={`${id}-title`} className="truncate text-title-small text-label">{t(titleKeyOf(loan), loan.person)}</span>
          {partlyRepaid(loan) && (
            <span id={`${id}-repaid`} className="text-body-medium text-label2">
              {t(
                "expenses_loan_repaid_of",
                formatMoney(repaidOf(loan), loan.currency, locale),
                formatMoney(loan.amount, loan.currency, locale),
              )}
            </span>
          )}
          <AnimatedRow shown={state !== null} className="pt-1">
            {state && <DuePill id={`${id}-due`} state={state} />}
          </AnimatedRow>
        </span>
        <span className="flex shrink-0 flex-col items-end">
          <span aria-hidden id={`${id}-amount`} className={`text-title-small ${tone}`}>
            {formatMoney(shown, loan.currency, locale)}
          </span>
          {onRepay && !loan.settled && (
            <button
              type="button"
              onClick={onRepay}
              aria-describedby={`${id}-title`}
              className="pointer-events-auto -me-3 min-h-12 rounded-full px-3 text-label-large text-tint"
            >
              {t("expenses_loan_repaid")}
            </button>
          )}
        </span>
      </div>
    </div>
  );
}

/** Neutral while days are left, the tint on the day, red once overdue; the colours fade between them (spec §4.6). */
function DuePill({ id, state }: { id: string; state: DueState }) {
  const { t, plural } = useT();
  const text = state.kind === "today"
    ? t("expenses_loan_due_today")
    : plural(state.kind === "daysLeft" ? "expenses_loan_due_in" : "expenses_loan_overdue", state.days, state.days);
  const colors = state.kind === "daysLeft" ? "bg-gray-fill text-label" : state.kind === "today" ? "bg-tint-soft text-tint" : "bg-red-soft text-red";
  return (
    <span id={id} className={`w-fit rounded-full px-2 py-1 text-label-medium whitespace-nowrap transition-colors duration-300 ${colors}`}>
      {text}
    </span>
  );
}

/** "Done (N)", opening and closing the settled rows (LoansView.kt DoneToggle); its chevron turns with it (spec §4.6). */
export function DoneToggle({ count, open, onToggle }: { count: number; open: boolean; onToggle(): void }) {
  const { t } = useT();
  return (
    // aria-expanded is the web's own word for Kotlin's "Shown" / "Hidden" state description.
    <button type="button" onClick={onToggle} aria-expanded={open} className="mx-4 flex min-h-12 w-[calc(100%-2rem)] items-center px-4">
      <span className="flex-1 text-start text-title-small text-label2">{t("expenses_loans_done", count)}</span>
      <motion.span aria-hidden animate={{ rotate: open ? 180 : 0 }} transition={medium} className="grid text-label2">
        <Icon name="superin_ic_expand_more" />
      </motion.span>
    </button>
  );
}
```

- [ ] **Step 5: The loans card in `web/src/apps/expenses/AssetsView.tsx`**

The imports gain:

```tsx
import type { AccountOut, AssetsOut, LoanOut } from "./expensesApi";
import { DoneToggle, LoanRow } from "./LoansView";
```

The `./expensesLogic` import gains `openLoans, settledLoans`.

Replace `assetsItems`' KDoc and signature, and its empty branch, with:

```tsx
/**
 * The Assets view (AssetsView.kt assetsItems, spec §4.2) under the large title and the switch, which the Expenses list
 * draws for both views: the view's own state, so the user can switch back while it loads or fails. Data is the chips
 * and the hero, the Assets and Debts groups, the loans card (loanItems), and "＋ Add account"; with no account and no
 * loan, the empty state. Each item is a keyed ViewItem for the list's AnimatePresence; every key starts "assets-",
 * never a Spending key, so a switch is one set of items leaving and another arriving.
 *
 * @param today the device's day, which the due pills count from.
 * @param doneOpen whether "Done (N)" shows the settled loans.
 * @param onAdd opens the account sheet for a new account of that kind.
 * @param onRepay the one-tap Repaid on an open loan.
 * @param onAddLoan opens the loan sheet for a new loan.
 */
export function assetsItems({
  state, t, today, doneOpen, onRetry, onSelectCurrency, onOpenAccount, onAdd, onToggleDone, onOpenLoan, onRepay, onAddLoan,
}: {
  state: ScreenState<AssetsOut>;
  t: Translator["t"];
  today: string;
  doneOpen: boolean;
  onRetry(): void;
  onSelectCurrency(code: string): void;
  onOpenAccount(account: AccountOut): void;
  onAdd(kind: string): void;
  onToggleDone(): void;
  onOpenLoan(loan: LoanOut): void;
  onRepay(loan: LoanOut): void;
  onAddLoan(): void;
}): ReactNode[] {
  if (state.kind !== "data") {
    // The skeleton, or the retry centred in the spare height; ScreenContent cross-fades the two.
    return [
      <ViewItem key="assets-state" className="flex flex-1 flex-col">
        <ScreenContent state={state} onRetry={onRetry} inlineError={false}>{() => null}</ScreenContent>
      </ViewItem>,
    ];
  }
  const content = state.value;
  if (content.currencies.length === 0) {
    return [
      <ViewItem key="assets-empty" className="flex flex-1 flex-col justify-center">
        <AssetsEmpty onAdd={onAdd} onAddLoan={onAddLoan} />
      </ViewItem>,
    ];
  }
```

In its returned array, between the groups' `...groups.filter(...)` spread and the `assets-add` ViewItem, add:

```tsx
    ...loanItems({ loans: content.loans, today, doneOpen, t, onToggleDone, onOpen: onOpenLoan, onRepay, onAdd: onAddLoan }),
```

After `assetsItems`, add:

```tsx
/**
 * The loans card (LoansView.kt loanItems, spec §4.2, plan 2), after the Debts group. "Lent / Borrowed" heads the open
 * loans, then comes "＋ Lend / borrow" (deviation 9), then "Done (N)", which opens onto the settled loans. With no
 * loan at all, the card is the add row alone. The items are `assets-loans` (the header, the open rows and the add row
 * `assets-loans-add`) and `assets-loans-done` (the toggle and the settled rows). Each row is a keyed `loan-<id>`
 * motion.div, so Repaid fades the row out of the open group and, with the Done list open, into the settled one.
 */
function loanItems({ loans, today, doneOpen, t, onToggleDone, onOpen, onRepay, onAdd }: {
  loans: readonly LoanOut[];
  today: string;
  doneOpen: boolean;
  t: Translator["t"];
  onToggleDone(): void;
  onOpen(loan: LoanOut): void;
  onRepay(loan: LoanOut): void;
  onAdd(): void;
}): ReactNode[] {
  const open = openLoans(loans);
  const settled = settledLoans(loans);
  const items: ReactNode[] = [
    // Without a header above it, the add row keeps the gap a group gets.
    <ViewItem key="assets-loans" className={loans.length === 0 ? "pt-8" : undefined}>
      <AnimatedRow shown={loans.length > 0}>
        <SectionHeader>{t("expenses_loans_title")}</SectionHeader>
      </AnimatedRow>
      <InsetGroup className="relative">
        <AnimatePresence initial={false} mode="popLayout">
          {open.map((loan, i) => (
            <motion.div key={`loan-${loan.id}`} {...itemMotion}>
              <LoanRow loan={loan} today={today} separator={i > 0} onOpen={() => onOpen(loan)} onRepay={() => onRepay(loan)} />
            </motion.div>
          ))}
          <motion.div key="assets-loans-add" {...itemMotion}>
            {/* The plus is a symbol, the same in every language; the words are the string. */}
            <InsetRow title={`＋ ${t("expenses_loan_add")}`} onClick={onAdd} separator={open.length > 0} />
          </motion.div>
        </AnimatePresence>
      </InsetGroup>
    </ViewItem>,
  ];
  if (settled.length === 0) return items;
  items.push(
    <ViewItem key="assets-loans-done" className="pt-2">
      <DoneToggle count={settled.length} open={doneOpen} onToggle={onToggleDone} />
      <AnimatedRow shown={doneOpen}>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {settled.map((loan, i) => (
              <motion.div key={`loan-${loan.id}`} {...itemMotion}>
                <LoanRow loan={loan} today={today} separator={i > 0} onOpen={() => onOpen(loan)} onRepay={null} />
              </motion.div>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </AnimatedRow>
    </ViewItem>,
  );
  return items;
}
```

Replace `AssetsEmpty` with:

```tsx
/** No account and no loan yet (spec §4.2): an asset, a debt or a loan, each opening its sheet. */
function AssetsEmpty({ onAdd, onAddLoan }: { onAdd(kind: string): void; onAddLoan(): void }) {
  const { t } = useT();
  const actions = [
    { key: ASSET, label: t("expenses_account_kind_asset"), onClick: () => onAdd(ASSET) },
    { key: DEBT, label: t("expenses_assets_empty_debt"), onClick: () => onAdd(DEBT) },
    { key: "loan", label: t("expenses_loan_add"), onClick: onAddLoan },
  ];
  return (
    <div className="flex flex-col items-center">
      <IllustratedState pose="present" title={t("expenses_assets_empty_title")} body={t("expenses_assets_empty_body")} />
      {/* Three buttons may not fit one line in Vietnamese: they wrap, centred. */}
      <div className="flex flex-wrap justify-center gap-x-2 px-4 pb-4">
        {actions.map(({ key, label, onClick }) => (
          // A 40px tonal pill inside a 48px target, as Material's FilledTonalButton in its touch box.
          <button key={key} type="button" onClick={onClick} className="flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint-soft px-5 text-label-large text-tint">{label}</span>
          </button>
        ))}
      </div>
    </div>
  );
}
```

- [ ] **Step 6: `web/src/apps/expenses/LoanSheet.tsx`**

```tsx
"use client";
import { useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import { formatDate } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { fadeMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { CurrencySelect } from "./ExpenseEditorSheet";
import {
  BORROWED, currencyOptions, groupAmount, LENT, loanDraftValid, personSuggestions, withoutRepayment, withRepayment,
  withRepaymentAdded, type LoanDraft, type RepaymentDraft,
} from "./expensesLogic";

// 16px, so iOS does not zoom on focus (DateTimeRows.tsx NATIVE).
const NATIVE = "absolute inset-0 size-full text-base opacity-0";

/**
 * The loan sheet (LoanSheet.kt, spec §4.4), one for adding and editing, in AccountSheet's shape: the draft lives in
 * ExpensesRoute, which decides what Save and Delete call. Save sends the whole loan.
 *
 * @param currencies offered in the currency select, which an edit may change too (plan 2 deviation 10).
 * @param people the user's people, newest first: the person field suggests from them.
 * @param today the latest day the loan's date and a repayment's may be, and what "＋ Add repayment" dates.
 * @param error the Assets view's failure, drawn here because the scrim hides the snackbar.
 * @param onDelete null for a new loan; asks first, naming `deleteName`.
 */
export function LoanSheet({
  open, editing, draft, dirty, currencies, people, today, error, onDraft, onSave, onDelete, deleteName, onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: LoanDraft;
  dirty: boolean;
  currencies: readonly string[];
  people: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: LoanDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  deleteName: string;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_loan_edit" : "expenses_loan_new");
  const [confirming, setConfirming] = useState(false);
  const suggestions = personSuggestions(people, draft.person);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <div className="px-4">
          <CapsuleSegmentedControl<string>
            role="radio"
            options={[{ value: LENT, label: t("expenses_loan_direction_lend") }, { value: BORROWED, label: t("expenses_loan_direction_borrow") }]}
            selected={draft.direction}
            onSelect={(direction) => onDraft({ ...draft, direction })}
          />
        </div>
        {/* No gap here: the suggestions bring their own, so it opens and closes with them. */}
        <div className="flex flex-col">
          <InsetGroup>
            <InsetTextField
              label={t("expenses_loan_field_person")}
              value={draft.person}
              onChange={(person) => onDraft({ ...draft, person })}
              // A name capitalises each word ("Nguyễn Văn Nam"), as the Android sheet's KeyboardCapitalization.Words does.
              autoCapitalize="words"
              enterKeyHint="next"
            />
          </InsetGroup>
          <AnimatedRow shown={suggestions.length > 0} className="px-4 pt-2">
            <div className="flex flex-wrap gap-1">
              {suggestions.map((name) => (
                <CapsuleChip key={name} selected={false} onClick={() => onDraft({ ...draft, person: name })} label={name} />
              ))}
            </div>
          </AnimatedRow>
        </div>
        <InsetGroup>
          <InsetTextField
            label={t("expenses_field_amount")}
            value={draft.amount}
            onChange={(amount) => onDraft({ ...draft, amount })}
            shown={(text) => groupAmount(text, locale)}
            inputMode="decimal"
            enterKeyHint="next"
          />
          {/* On an edit too: PUT takes the whole loan, and a loan is no account (deviation 10). */}
          <CurrencySelect
            label={t("expenses_field_currency")}
            value={draft.currency}
            options={currencyOptions(currencies, draft.currency, locale)}
            onChange={(currency) => onDraft({ ...draft, currency })}
          />
          <InsetTextField
            label={t("expenses_loan_field_note")}
            value={draft.note}
            onChange={(note) => onDraft({ ...draft, note })}
            autoCapitalize="sentences"
            enterKeyHint="done"
            separator
          />
        </InsetGroup>
        <InsetGroup>
          <DateRow label={t("expenses_field_date")} value={draft.date} max={today} onChange={(date) => onDraft({ ...draft, date })} />
          {/* Optional: "None" until one is picked, and a remove control once it is (deviation 10). Any day may be one. */}
          <div className="relative flex items-center">
            <Separator />
            <div className="min-w-0 flex-1">
              <DateRow
                label={t("expenses_loan_field_due")}
                value={draft.due}
                placeholder={t("expenses_loan_due_none")}
                onChange={(due) => onDraft({ ...draft, due })}
              />
            </div>
            <AnimatePresence initial={false}>
              {draft.due !== null && (
                <motion.button
                  key="clear"
                  {...fadeMotion}
                  type="button"
                  onClick={() => onDraft({ ...draft, due: null })}
                  aria-label={t("expenses_loan_due_remove")}
                  className="grid size-12 shrink-0 place-items-center text-label2"
                >
                  <Icon name="superin_ic_close" size={20} />
                </motion.button>
              )}
            </AnimatePresence>
          </div>
        </InsetGroup>
        <span className="px-4 text-label-large text-label">{t("expenses_loan_repayments")}</span>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            {/* The group grows and shrinks as repayments come and go (spec §4.6). */}
            <GlideHeight>
              {draft.repayments.map((r, i) => (
                <RepaymentRow
                  // By position: a repayment has no id until it is saved; the group's height glides as rows come and go.
                  key={i}
                  repayment={r}
                  separator={i > 0}
                  earliest={draft.date}
                  today={today}
                  onChange={(next) => onDraft(withRepayment(draft, i, next))}
                  onRemove={() => onDraft(withoutRepayment(draft, i))}
                />
              ))}
              <InsetRow
                title={`＋ ${t("expenses_loan_repayment_add")}`}
                onClick={() => onDraft(withRepaymentAdded(draft, today))}
                separator={draft.repayments.length > 0}
              />
            </GlideHeight>
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={() => setConfirming(true)} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_loan_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!loanDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
      <ConfirmDialog
        open={confirming}
        title={t("expenses_loan_delete_title", deleteName)}
        body={t("expenses_loan_delete_body")}
        confirmLabel={t("expenses_delete")}
        cancelLabel={t("expenses_cancel")}
        destructive
        onConfirm={() => {
          setConfirming(false);
          onDelete?.();
        }}
        onCancel={() => setConfirming(false)}
      />
    </EditorSheet>
  );
}

/**
 * One repayment (LoanSheet.kt RepaymentRow): its amount, its date, and a control that takes it off. The date is a
 * native picker laid over the drawn date, as DateRow's, from the loan's date to today (spec §1.3).
 */
function RepaymentRow({ repayment, separator, earliest, today, onChange, onRemove }: {
  repayment: RepaymentDraft;
  separator: boolean;
  earliest: string;
  today: string;
  onChange(r: RepaymentDraft): void;
  onRemove(): void;
}) {
  const { t, locale } = useT();
  return (
    <div className="relative flex items-center">
      {separator && <Separator />}
      <div className="min-w-0 flex-1">
        <InsetTextField
          label={t("expenses_field_amount")}
          value={repayment.amount}
          onChange={(amount) => onChange({ ...repayment, amount })}
          shown={(text) => groupAmount(text, locale)}
          inputMode="decimal"
          enterKeyHint="done"
        />
      </div>
      <span className="relative flex min-h-12 shrink-0 items-center px-2 text-body-large text-tint">
        <span aria-hidden>{formatDate(repayment.date, locale)}</span>
        <input
          type="date"
          value={repayment.date}
          min={earliest}
          max={today}
          aria-label={t("expenses_field_date")}
          onChange={(e) => {
            const v = e.target.value;
            if (v) onChange({ ...repayment, date: v < earliest ? earliest : v > today ? today : v });
          }}
          className={NATIVE}
        />
      </span>
      <button
        type="button"
        onClick={onRemove}
        aria-label={t("expenses_loan_repayment_remove")}
        className="grid size-12 shrink-0 place-items-center text-label2"
      >
        <Icon name="superin_ic_close" size={20} />
      </button>
    </div>
  );
}
```

The person field capitalises as a sentence does. `InsetTextField` offers only "sentences" and "none", and Android's "words" would be a platform change for one field. For a name, the first letter is the one that matters.

- [ ] **Step 7: `web/src/apps/expenses/LoanChatCard.tsx` and the dispatch**

```tsx
"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { amountLess, EXPENSES_ACCENT, formatMoney, isPositive, LENT, shortDate, type LoanCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * A loan after a chat write (ExpensesChatCard.kt LoanChatCard, spec §5.2): who owes whom and what remains, "repaid X
 * of Y" once partly repaid, and the due date; a settled loan says who paid whom back. Open lands on the Assets view
 * with the loan's sheet open. Nothing on it writes, so it has no controller.
 */
export function LoanChatCard({ card, onOpen }: { card: LoanCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  const money = (amount: string) => formatMoney(amount, card.currency, locale);
  const lent = card.direction === LENT;
  const settled = !isPositive(card.remaining);
  const who = settled
    ? (lent ? "expenses_loan_paid_you_back" : "expenses_loan_you_paid_back")
    : (lent ? "expenses_loan_owes_you" : "expenses_loan_you_owe");
  const repaid = amountLess(card.amount, card.remaining);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(card.event === "repaid" ? "expenses_card_loan_repaid" : "expenses_card_loan_added")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_assets")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-title-medium text-label">{t(who, card.person)}</span>
      <span className="text-headline-small text-label">{money(settled ? card.amount : card.remaining)}</span>
      {!settled && isPositive(repaid) && (
        <span className="text-body-medium text-label2">{t("expenses_loan_repaid_of", money(repaid), money(card.amount))}</span>
      )}
      {!settled && card.due !== null && (
        <span className="text-body-medium text-label2">{t("expenses_card_loan_due", shortDate(card.due, locale))}</span>
      )}
    </ActionCard>
  );
}
```

In `web/src/apps/expenses/ExpensesChatCard.tsx`, add `loanCardOf` to the `./expensesLogic` import and `import { LoanChatCard } from "./LoanChatCard";`. In `ExpensesChatCard`, after the net-worth line, add:

```tsx
  const loan = loanCardOf(card);
  if (loan !== null) return <LoanChatCard card={loan} onOpen={onOpen} />;
```

Its KDoc becomes: "Expenses' chat card (ExpensesAppEntry.kt ChatCard): its own for a well-formed log or update, the budget card for a well-formed budget_set, the net-worth card for a well-formed account read or write, the loan card for a well-formed lend or repay, else the default one."

- [ ] **Step 8: `web/src/apps/expenses/ExpensesScreen.tsx`: the loan sheet, Repaid with Undo, the Done list**

The imports gain:

```tsx
import { LoanSheet } from "./LoanSheet";
```

`type LoanOut` joins the `./expensesApi` import. The `./expensesLogic` import gains `loanDraftNew, loanDraftOf, loanDraftToInput, loanDraftValid, loanToInput, repayAll, type LoanDraft`.

After `sameAccountDraft`, add:

```tsx
/** The loan sheet's target while adding (ExpensesScreen.kt NEW_LOAN), as NEW_EXPENSE. */
const NEW_LOAN = "";

/**
 * The loan sheet (ExpensesScreen.kt's `loanFor`, `loanSeed`, `loanDraft` and `loanAttempted`): which loan (NEW_LOAN to
 * add), the fields it opened with, what has been typed since, and whether Save or Delete was tried in it. Closing
 * keeps it with `open` false, so the sheet slides out still showing its fields.
 */
export type LoanEditor = { target: string; seed: LoanDraft; draft: LoanDraft; attempted: boolean; open: boolean };

const sameLoanDraft = (a: LoanDraft, b: LoanDraft) =>
  a.direction === b.direction && a.person === b.person && a.amount === b.amount && a.currency === b.currency && a.date === b.date
  && a.due === b.due && a.note === b.note && a.repayments.length === b.repayments.length
  && a.repayments.every((r, i) => r.amount === b.repayments[i].amount && r.date === b.repayments[i].date);
```

`ExpensesRoute`'s KDoc gains, at its end: "`params.loan`, or a loan card's `loanId`, opens that loan's sheet once it is in the loaded Assets view (plan 2 deviation 4)."

In `ExpensesRoute`, after the account sheet's `accountAttemptedNow` effects and before `openAccountSheet`, add:

```tsx
  // The loan sheet, as the account sheet: closed with `open` false so it slides out still showing its fields.
  const [loanEditor, setLoanEditor] = useState<LoanEditor | null>(null);
  const loanOpen = loanEditor?.open === true;
  const loanAttempted = loanOpen && loanEditor.attempted;
  // One a render closes (another sheet opening, its loan gone) forgets its attempt's failure here.
  const loanAttemptedNow = useRef(false);
  useEffect(() => {
    if (!loanOpen && loanAttemptedNow.current) a.errorShown();
  }, [loanOpen, a]);
  useEffect(() => {
    loanAttemptedNow.current = loanAttempted;
  }, [loanAttempted]);
  // Whether "Done (N)" shows the settled loans; collapsed until the user opens it (spec §4.2).
  const [doneOpen, setDoneOpen] = useState(false);
```

In `openAccountSheet`, after `setBudgetEditor((b) => b && { ...b, open: false });`, add:

```tsx
    setLoanEditor((x) => x && { ...x, open: false });
```

After `closeAccount`, add:

```tsx
  // Sheets never stack. Only state is set here, so a render may call it, as openAccountSheet.
  function openLoanSheet(loan: LoanOut | null) {
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
    setAccountEditor((x) => x && { ...x, open: false });
    const seed = loan
      ? loanDraftOf(loan)
      : loanDraftNew(newAccountCurrency(assetsData?.value.currency ?? null, data?.value.selectedCurrency ?? null, locale), today);
    setLoanEditor({ target: loan?.id ?? NEW_LOAN, seed, draft: seed, attempted: false, open: true });
  }
  const closeLoan = (attempted: boolean) => {
    if (attempted) a.errorShown();
    setLoanEditor((x) => x && { ...x, open: false });
  };
```

After the account-gone block (the `if (accountOpen && accountEditor.target !== NEW_ACCOUNT && …)` one), add:

```tsx
  // The same for a loan (spec §4.5): a card's, a link's or a push's opens once the view has loaded; one gone since is
  // ignored, and a reload that drops the open one closes its sheet.
  const [pendingLoan, setPendingLoan] = useState<string | null>(target?.loan ?? null);
  if (pendingLoan !== null && assetsData) {
    setPendingLoan(null);
    const found = assetsData.value.loans.find((x) => x.id === pendingLoan);
    if (found) openLoanSheet(found);
  }
  if (loanOpen && loanEditor.target !== NEW_LOAN && assetsData && !assetsData.value.loans.some((x) => x.id === loanEditor.target)) {
    setLoanEditor({ ...loanEditor, open: false });
  }
```

In `openBudgetEditor`, after `if (accountOpen) closeAccount(accountAttempted);`, add `if (loanOpen) closeLoan(loanAttempted);`. In the card's Edit arrival (`if (arrived) { … }`) and the budget card's arrival (`if (budgetArrived && data) { … }`), after each `if (accountOpen) setAccountEditor({ ...accountEditor, open: false });`, add:

```tsx
    if (loanOpen) setLoanEditor({ ...loanEditor, open: false });
```

The Assets view's `useErrorSnackbar` becomes:

```tsx
  // The Assets view's failures share the one snackbar; one a sheet of its tried shows inside that sheet instead.
  useErrorSnackbar({
    error: accountAttempted || loanAttempted ? undefined : assetsData?.error,
    reloadFailed: assetsData?.reloadFailed === true,
    onRetry: () => a.refresh(),
    onErrorShown: () => a.errorShown(),
  });
```

After `removeAccount`, add:

```tsx
  // The whole loan; closed only once the write landed. An unchanged draft closes without a request.
  const saveLoan = () => {
    if (!loanEditor) return;
    const { target: id, draft, seed } = loanEditor;
    setLoanEditor({ ...loanEditor, attempted: true });
    if (!loanDraftValid(draft)) return;
    if (id === NEW_LOAN) a.createLoan(loanDraftToInput(draft), () => closeLoan(true));
    else if (sameLoanDraft(draft, seed)) closeLoan(true);
    else a.saveLoan(id, loanDraftToInput(draft), () => closeLoan(true));
  };
  // The sheet closes once DELETE succeeds; Undo restores exactly what DELETE returned, repayments included.
  const removeLoan = (id: string) => {
    setLoanEditor((x) => x && { ...x, attempted: true });
    a.deleteLoan(id, (deleted) => {
      closeLoan(true);
      snackbar.show({ text: t("expenses_loan_deleted"), action: { label: t("expenses_undo"), onClick: () => a.restoreLoan(deleted) }, long: true });
    });
  };
  // The one-tap Repaid (spec §4.2): all that remains, as of today. Undo puts the loan back as it was (deviation 5).
  const repay = (loan: LoanOut) => {
    const before = loanToInput(loan);
    a.repayLoan(loan.id, repayAll(loan, today), () => {
      snackbar.show({
        text: t("expenses_loan_marked_repaid"),
        action: { label: t("expenses_undo"), onClick: () => a.saveLoan(loan.id, before) },
        long: true,
      });
    });
  };
```

The `<ExpensesScreen … />` element gains, after `onDismissAccount={…}`:

```tsx
      doneOpen={doneOpen}
      onToggleDone={() => setDoneOpen((d) => !d)}
      onOpenLoan={openLoanSheet}
      onRepay={repay}
      loanEditor={loanEditor}
      onLoanDraft={(draft) => setLoanEditor((x) => x && { ...x, draft })}
      onSaveLoan={saveLoan}
      onDeleteLoan={removeLoan}
      onDismissLoan={() => closeLoan(loanAttempted)}
```

`ExpensesScreen`'s KDoc gains:

```
 * @param doneOpen whether "Done (N)" shows the settled loans; `onToggleDone` opens and closes it.
 * @param onOpenLoan a loan to edit, or null for a new one.
 * @param onRepay the one-tap Repaid; the route offers Undo.
 * @param loanEditor the loan sheet's state; null until the first open.
```

Its destructured props gain `doneOpen, onToggleDone, onOpenLoan, onRepay, loanEditor, onLoanDraft, onSaveLoan, onDeleteLoan, onDismissLoan`, and its props type gains:

```tsx
  doneOpen: boolean;
  onToggleDone(): void;
  onOpenLoan(loan: LoanOut | null): void;
  onRepay(loan: LoanOut): void;
  loanEditor: LoanEditor | null;
  onLoanDraft(draft: LoanDraft): void;
  onSaveLoan(): void;
  onDeleteLoan(id: string): void;
  onDismissLoan(): void;
```

The `assetsItems({ … })` call becomes:

```tsx
              : assetsItems({
                state: assets, t, today, doneOpen, onRetry: onRefreshAssets, onSelectCurrency: onSelectAssetsCurrency, onOpenAccount,
                onAdd: (kind) => onOpenAccount(null, kind), onToggleDone, onOpenLoan, onRepay, onAddLoan: () => onOpenLoan(null),
              })}
```

After the `AccountSheet` block, add:

```tsx
      {loanEditor && (
        <LoanSheet
          open={loanEditor.open}
          editing={loanEditor.target !== NEW_LOAN}
          draft={loanEditor.draft}
          dirty={!sameLoanDraft(loanEditor.draft, loanEditor.seed)}
          // The Assets view's currencies, then the Spending view's, as the account sheet offers them.
          currencies={[...(assetsData?.value.currencies ?? []), ...(data ? currencies(data.value) : [])]}
          people={assetsData?.value.people ?? []}
          today={today}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={loanEditor.attempted ? assetsData?.error ?? null : null}
          onDraft={onLoanDraft}
          onSave={onSaveLoan}
          onDelete={loanEditor.target !== NEW_LOAN ? () => onDeleteLoan(loanEditor.target) : null}
          deleteName={loanEditor.seed.person}
          onDismiss={onDismissLoan}
        />
      )}
```

- [ ] **Step 9: The parity exceptions**

In `tools/lint/parity_exceptions.txt`, delete the five lines Task 6 added that end "— ported to web in task 7 of the loans plan". Keep the `ExpensesChatCardTest.kt: the loan card says who owes whom, …` line: it is a Compose test.

- [ ] **Step 10: Run everything for this task**

Run: `cd web && npm run typecheck && npm run lint && npm test`
Expected: PASS. A typecheck error names any caller of `assetsItems` or `AssetsTarget` this task missed.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`
Expected: clean. `LoanLogicTest.kt` is now paired, and its 11 titles are in `expensesLogic.test.ts`. The four `ExpensesAppEntryTest.kt` titles and the `ExpensesChatCardTest.kt` parse title are ported, so the lint would also flag any of the five deleted lines as stale.

- [ ] **Step 11: Commit**

```bash
git add web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/expensesLogic.test.ts web/src/apps/expenses/LoansView.tsx web/src/apps/expenses/LoanSheet.tsx web/src/apps/expenses/LoanChatCard.tsx web/src/apps/expenses/AssetsView.tsx web/src/apps/expenses/ExpensesScreen.tsx web/src/apps/expenses/ExpensesChatCard.tsx web/src/platform/ui/DateTimeRows.tsx tools/lint/parity_exceptions.txt
git diff --cached --stat
git commit -m "feat(expenses-web): the loans card, the loan sheet, Repaid with Undo, the loan card and the due push

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: Gates, the live trigger check, on device, the routing and language evals

**Files:** none new. Each fix that something here forces goes in the task's own file and test.

- [ ] **Step 1: Full local gate.** Close the emulator first: a full gate run with it open runs out of RAM. Run `bash tools/local/gate.sh all`.
  - The gate starts its own Mongo on :27019 only if that container is not already running. If a peer session holds :27019, wait for it.
  - Expected: backend, android and web all green, including `check_isolation`, `check_parity`, `check_composable_strings`, ktlint and `npm run build`.
  - Expected: no golden changes. The Roborazzi goldens cover `:platform-sdk` only, and this plan touches no platform component on Android. The web `DateRow` change has no golden.
  - A plan 1 `ExpensesScreenTest` or web case may fail because the loans card now follows the Debts group and pushes "＋ Add account" down. Fix it by finding the node by text or by scrolling to it (`toEnd()`, `performScrollToNode`). Never shift an offset or weaken the assertion.

- [ ] **Step 2: The live trigger check, gate monkeypatched.**
  1. Run the trigger tests, which monkeypatch `LIVE_PUSH_TYPES` themselves: `SUPERIN_MONGODB_URI=mongodb://localhost:27025 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_triggers.py -v -p no:cacheprovider`. Expected: all pass, `test_no_push_type_is_live_as_shipped` and `test_the_scan_sends_due_loans_before_budget_warnings_and_only_once` among them.
  2. On the device (after Step 3's setup), flip the gate in the working tree only. In `apps/expenses/service/triggers.py`, make it `LIVE_PUSH_TYPES: frozenset[str] = frozenset({LOAN_DUE})`, moved below `LOAN_DUE`'s definition. Restart the backend with `SUPERIN_SCHEDULER_INTERVAL_SECONDS=60`.
     - Between 08:00 and 21:00 device time, with a lent loan due today, one push arrives within two scans: "Repayment due today", "Nam is due to pay you ₫500,000 today".
     - Tapping it opens Expenses on Assets with Nam's loan sheet open.
     - A borrowed loan due 3 days ago, added before the next scan, arrives as "Repayment overdue", "You owe Lan ₫2,000,000, 3 days overdue".
     - A third scan sends nothing new.
     - Screenshot the shade and the opened sheet.
  3. Put the gate back: `git checkout -- apps/expenses/service/triggers.py`, then `git diff --stat` shows nothing for that file. Restart the backend without the interval override. The gate ships empty (Global Constraints). Turning it on is the owner's call, after old Android builds have aged out.

- [ ] **Step 3: On device.**
  - **Setup:**
    - Boot the headless emulator: `emulator -avd Pixel_4 -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect`.
    - Start the backend on :8000 against the private Mongo :27025 (`SUPERIN_MONGODB_URI=mongodb://localhost:27025`, `SUPERIN_MONGO_DB=superin_device`).
    - Run `adb reverse tcp:8000 tcp:8000`.
    - Build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` with the JVM option from Global Constraints.
    - Install with `adb install -r`, uninstalling a Play build first.
    - Sign in. Grant the user premium in that DB's `entitlements` (`premium_until` in the future).
    - Check the host clock's skew first (memory note `host-clock-skew-emulator.md`): a due pill counts days from the device's today.
    - Type Vietnamese through the clipboard and paste: the Telex IME mangles `adb shell input text`.
  - **Walkthrough (EN):**
    1. Open Expenses, then **Assets**. With no account and no loan, the empty state offers "Asset", "Debt" and "Lend / borrow". Tap **Lend / borrow**: the loan sheet opens on Lend, dated today, with Due "None".
    2. Add three loans, each through "＋ Lend / borrow":
       - Nam: lent ₫500,000, due in 3 days.
       - Lan: borrowed ₫2,000,000, due today.
       - Hùng: lent ₫300,000, dated 10 days ago, due 3 days ago.

       Then check:
       - The card reads "Lent / Borrowed" with Hùng, Lan, Nam in that order (soonest due first).
       - The pills read "3 days overdue" (red), "today" (tint) and "3 days left" (neutral).
       - Lan's amount is red.
       - The hero's net moves by +500,000 − 2,000,000 + 300,000.
       - While typing "N" in a new loan's Person field, "Nam" is offered as a chip.
    3. Open Nam, then **＋ Add repayment**: a row for ₫500,000 dated today appears. Change it to 200000 and save. Nam's row now reads "repaid ₫200,000 of ₫500,000" and shows ₫300,000.
    4. Tap **Repaid** on Hùng's row. The row leaves the open group, "Done (1)" appears, and the snackbar reads "Marked as repaid" with Undo. Tap Undo: Hùng's row comes back with its "3 days overdue" pill.
    5. Tap **Repaid** on Hùng again and let the snackbar go. Tap **Done (1)**: the chevron turns and the settled row slides in, reading "Hùng paid you back" with ₫300,000 and no pill or button. Tap it again and the list collapses.
    6. Open Lan and delete her loan, confirming. The snackbar offers Undo, which brings the loan back.
    7. In chat, send `cho Nam muon 500k` (pasted): the agent calls `expenses.lend`, and the loan card reads "Loan recorded", "Nam owes you", ₫500,000. Then send `Nam tra 200k roi`: Nam now has two open loans, so the tool answers `ambiguous_loan` and the agent asks which one, naming both. Answer `cai moi` (the new one), and the repayment card reads "Repayment recorded", "repaid ₫200,000 of ₫500,000". Then send `ai dang no toi`: the agent calls `expenses.loans`. **Open** on a loan card lands on Assets with that loan's sheet open.
    8. Repeat 2, 4, 5 and 7 on the web build (`cd web && npm run dev` against :8000) in a 390×844 viewport.
  - **Vietnamese pass.** Set the emulator language to Tiếng Việt, then repeat 2, 4 and 5. Screenshot each of these:
    - the card with "Cho vay / Đi vay", "quá hạn 3 ngày", "hôm nay" and "còn 3 ngày";
    - the loan sheet;
    - "Đã xong (1)" opened;
    - the chat card.

    Save them as `plan2-vi-*.png`. Do the same once on the web with the browser language set to vi.
  - Save every screenshot to `.superpowers/screens/assets/plan2-*.png` and list their paths for the owner.

- [ ] **Step 4: The routing eval.** Run `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 5 --mongo mongodb://localhost:27025`.
  - Expected: every case passes 5/5, the 14 cases Task 4 left included.
  - If a lending case logs an expense, or a balance case calls `expenses.lend`, a description needs another unaccented example. Fix `expenses.log`'s `_NOT_A_LOAN` text or the `lend` / `repay` descriptions, not the eval, then rerun.

- [ ] **Step 5: Language eval.** Tool descriptions changed, so rerun it: `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 5 --mongo mongodb://localhost:27025`. Expected: every case passes, as on master before this plan.

- [ ] **Step 6:** Commit any gate fixes with explicit paths, then hand back to the controller. Before that, check that `git diff master -- apps/expenses/service/triggers.py` still shows `LIVE_PUSH_TYPES: frozenset[str] = frozenset()`.
  - The controller merges and deploys the server. The deploy carries the privacy page.
  - Tagging, a Play upload and turning on any push type are the owner's decisions.
