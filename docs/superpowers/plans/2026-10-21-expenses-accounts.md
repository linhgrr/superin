# Expenses Phase 2 · Plan 1 — Accounts, balances and the Assets view — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expenses also answers "what do I have and what do I owe". The user keeps their accounts' balances by hand, one snapshot per account per local day. A segmented switch under the title swaps the Spending view for a new Assets view: the net worth with the change since last month, a 12-month sparkline, and the asset and debt accounts. One account sheet adds, edits and deletes (with Undo). Chat can read the net worth, add an account and set a balance, and a net-worth card shows the result. All of this ships on Android and web.

**Architecture:**
- **Server:**
  - Two new collections: `expenses.accounts` (one document per account, its `balance` always the latest-dated snapshot's) and `expenses.snapshots` (one per account per local day, unique).
  - `apps/expenses/service/accounts.py` (new) holds the storage rules: the type lists, the cap of 30, the as-of rule, the future-date bound, delete with the whole history, and restore.
  - Every number lives in `apps/expenses/service/ledger.py` as pure functions: a value at a date, the 12 month-end points, the net, the totals and the change since last month. REST, the tools and the card use them; the clients only draw.
  - `GET /assets` answers the whole view in one request. `POST /accounts`, `PUT /accounts/{id}`, `PUT /accounts/{id}/balance`, `DELETE /accounts/{id}` and `POST /accounts/{id}/restore` write.
  - Three tools: `expenses.net_worth`, `expenses.account_create` and `expenses.balance_set`. They share one net-worth card with exactly 8 params. `expenses.log`'s description learns that a balance is not an expense, and a new live eval checks the routing.
- **Clients:**
  - `ExpensesScreen` gains a `CapsuleSegmentedControl` (Spending | Assets) under the large title. The two views swap with a slide and a fade. Spending is Phase 1's screen, unchanged.
  - The Assets view has its own ViewModel/controller and its own currency chips. It shows the hero (title, the net counting to its new value, the change line, the sparkline drawing in, the split), then the Assets and Debts inset groups, then "＋ Add account". With no account, an empty state offers an asset or a debt.
  - One account sheet: kind toggle, type chips, emoji, name, currency (only when creating), balance and as-of date, Delete with a confirm, then Undo on the screen's snackbar.
  - `Content` opens Assets for `view=assets`, an `account` param, or a net-worth card. Web mirrors Android line for line.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-21-expenses-assets-design.md`: §1.1–§1.2 (data), §2 without loans (maths), §3 the account endpoints and `GET /assets` without `loans`/`people`, §4.1–§4.3, §4.5 (`view`, `account`), §4.6 (motion), §5.1–§5.2 the account tools and the net-worth card, §5.3 the balance eval cases, §7 the plan-1 tests, §8 (privacy line, `dataUse`). Not loans, not the loan push, not the push gate: those are plan 2. Phase 1 (categories, budgets, budget pushes) is merged; `CUSTOM_CATEGORIES`, `BUDGET_PUSHES`, `lookOf`, `CategoriesSheet`, `BudgetEditorSheet` and the budget card all exist. Read the spec and this plan's Global Constraints before any task.

## Global Constraints

- Repo rules in `AGENTS.md` are binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - Never hand-edit a `generated/` folder. Run `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api`.
  - Errors are `AppError("expenses_…")`. Each needs a string of the same name in `values/` and `values-vi/`, and an entry in both clients' `EXPENSES_MESSAGES`.
  - The backend never emits prose.
  - **Two clients:** `tools/lint/check_parity.py` must stay green. A Kotlin test with a web port keeps its exact title there. A Kotlin test the web cannot port (Compose UI) gets a `parity_exceptions.txt` line with the reason "Compose UI test; the web has no component tests". A web test file names the Kotlin file it ports in a comment (`// ExpensesViewModelTest.kt`), and only a file it truly ports.
- Model-facing text (tool names, descriptions) is English literals, and stays ASCII (deviation 3). Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`. Vietnamese says **"tài khoản"** for account, **"tài sản"** for asset, **"nợ"** for debt, **"số dư"** for balance and **"tài sản ròng"** for net worth. There is no literal in `Text(`. Shared text goes through Android's `strings.xml`, and codegen copies it to `web/src/generated/strings`.
- Colours come only from `MaterialTheme.colorScheme` / `SuperinTheme.colors`, and on web from the theme classes. Text styles come from typography and gaps from `Spacing`. Every UI state change animates (owner rule): the segment swap, the net counting to its new value, the sparkline drawing in, rows (`rowMotion()` on Android, `itemMotion` on web), the type chips swapping with the kind, the accessory's label.
- Every screen is a `<X>Route` + `<X>Screen` pair, and a Screen never receives a ViewModel. Screens, views, sheets and cards have light and dark `@Preview`s.
- No new Gradle, npm or Python dependency.
- Prod Mongo is 4.4: no 5.0+ operators.
- **No model with a defaulted field is used as both a request body and a response** (FastAPI would split it into `-Input`/`-Output` and break codegen). `AccountDeleted` is both, and so are the `AccountOut` and `SnapshotRow` inside it, so every field in them is required. `AccountIn`, `AccountEdit` and `BalanceIn` have no default either: the generated Kotlin leaves a defaulted property out of the body (spec §3). `AssetsOut` and `MonthNet` are response-only; they have no default anyway.
- Money is a decimal string on the wire and is never a float or double in any client, except as a layout fraction (the sparkline) or an animation's progress. Server maths uses `Decimal`; every balance the server stores goes through `budgets.plain_amount`, so `str()` never gives an exponent (`1.2E+7`).
- **Account rules (spec §1–§2):**
  - Types: an asset is one of `cash, bank, ewallet, savings, investment, property, other`; a debt one of `credit_card, loan, other`. A mismatch → 422 `expenses_bad_account_type`.
  - At most 30 accounts per user → 409 `expenses_account_limit`, on create and on restore.
  - One snapshot per (user, account, local date); a write for the same day replaces it.
  - A write dated later than the server's UTC today + 1 day → 422 `expenses_future_date`. Writes carry no `today`.
  - The as-of rule: a balance write at A upserts the snapshot at A; only if A ≥ `balance_date` do `balance` and `balance_date` take the new value and A.
  - The value of an account at D is its latest snapshot dated ≤ D; with none, it does not count. Net = Σ asset values − Σ debt values, per currency, never converted, and may be negative.
  - Months are M−11..M (M = the month of `today`): each point is the net at that month's last day, or at today for M, and `null` while nothing in that currency has a snapshot by then. `change_vs_last_month` = net − the M−1 point, absent when that point is `null`.
  - The screen orders assets first, then debts, each by `created_at`.
- Stage explicit paths only (`git add <paths>`), and check `git diff --cached --stat` before each commit. Never commit `app-marketing-context.md`. Write conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Kotlin work goes through kta-* tooling when the implementer has it: `@Composable` code → `kta-compose-developer`, Kotlin tests → `kta-unit-test`, and every Kotlin diff gets `kta-code-review`. Every implementer invokes `ponytail:ponytail` before writing code when it is available. Otherwise follow this plan's code and the module's existing style.
- **Environment (this Windows machine):**
  - **pytest:** run it against a private Mongo, never :27019 (the gate's) or a port another session holds: `docker run -d --rm --name superin-assets-mongo -p 27024:27017 mongo:7`, then `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`.
  - **Gradle:** run it unsandboxed, as `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. Without the option it fails with "Unable to establish loopback connection".
  - **Web:** run `cd web && npm run typecheck && npm run lint && npm test`.
  - **Parity lint:** run `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands, so run plain single commands.
- **Deliberate deviations from the spec, settled while writing this plan.** The spec is amended in the same commit as this plan, so they are part of it:
  1. **What opens the Assets view (§4.5):** `Content` opens Assets for `view=assets`, for an `account` param, or for a net-worth card's own params (an `event` of `net_worth`, `account_created` or `balance_set`). So the card keeps exactly its 8 params and needs no `view` key. `Content` also reads the card's `currency`: the view's first open asks for it. `account=<id>` opens that sheet only when the id is among the loaded view's accounts; an id in another currency is ignored like a gone one.
  2. **Balance bounds (§1.1):** a balance is ≥ 0 with up to 2 decimals and up to 15 digits (13 before the point), so a house in VND fits. An expense's `Amount` keeps its 12.
  3. **Tool descriptions stay ASCII (§5.1):** the existing test pins `expenses.log`'s description as ASCII, and an accented Vietnamese example would invite accented tool text into the language eval. The balance phrases are written unaccented: "VCB con 12tr", "so du Momo 750k".
  4. **Privacy page and `dataUse` (§8), split across the plans:** plan 1 adds the accounts half only ("the accounts and balances you track"; VI "các tài khoản và số dư bạn theo dõi"). Plan 2 adds "and what you lend and borrow, with the names you give the people involved", the FCM loan item and its own date bump. A page must not describe data the app does not collect yet.
  5. **The routing eval (§5.3):** none existed, so this plan adds `tools/evals/tool_routing.py`. It is live, like `language_drift.py`, and checks the tools called and the data written. Plan 1 adds the three balance cases, an expense control and an unknown-account guard; plan 2 appends the lending cases.
  6. **`kind` and `type` are pattern-checked strings on the wire, not enums (§1.1).** An enum becomes a closed Kotlin enum in codegen, which a later type would break on an older build; `accounts.check_type` holds the lists.
  7. **The type's default glyph is an emoji the clients draw (§1.1):** cash 💵, bank 🏦, ewallet 📱, savings 🐷, investment 📈, property 🏠, an asset's other 💼, credit_card 💳, loan 🧾, a debt's other 📄. No new drawables, and the emoji field's placeholder is the same glyph.
  8. **The accessory follows the view (§4.2):** on Assets it reads "Add account" and opens the sheet as a new asset. The switch is an item of each view's list, so it scrolls away with the title; while Spending's first load is loading or failed, its Phase 1 placeholder (title only) shows and the switch comes with the loaded month.
  9. **Tool dates (§5.1):** `account_create` and `balance_set` refuse an `as_of` after the user's local today, as `expenses.log` does, as well as the server's UTC-plus-one bound. Without `ctx.timezone`, `expenses.net_worth` computes on the server's UTC date; it writes nothing, so it needs no zone.
  10. **The net-worth card (§5.2):** its title is the currency code (data, not prose). Its change line reads "+X since last month", since the card carries no month. A `balance_set` card shows the account's balance after the write: a back-filled past day leaves the current balance, and that is what it shows.
  11. **`expenses.net_worth` returns every currency (§5.1);** the `currency` argument picks which one the card shows.

---

## File structure

```
apps/expenses/
  app.toml                              collections += "expenses.accounts", "expenses.snapshots"
  service/models.py                     Balance, AccountName, AccountKind, AccountType, Day; ExpenseAccount, AccountSnapshot
                                        documents; AccountIn, AccountEdit, BalanceIn, AccountOut, SnapshotRow,
                                        AccountDeleted, MonthNet, AssetsOut
  service/accounts.py        (new)      types, cap, check_type(), check_not_future(), user_accounts(), account_history(),
                                        create/edit/set_balance/delete/restore, find_accounts()
  service/ledger.py                     value_at(), net_at(), month_ends(), NetFigures, net_figures(), asset_currencies(),
                                        pick_currency() (pure); assets_out(), CurrencyNet, net_worth()
  service/api.py                        GET /assets; POST /accounts; PUT /accounts/{id}; PUT /accounts/{id}/balance;
                                        DELETE /accounts/{id}; POST /accounts/{id}/restore
  service/tools.py                      _currency_or_ask(); expenses.net_worth / account_create / balance_set; net-worth
                                        card; expenses.log description += balance sentence
  tests/test_expenses_assets_math.py (new)   ledger pure functions
  tests/test_expenses_accounts.py    (new)   storage rules, REST, isolation, erasure, schemas
  tests/test_expenses_tools.py          account tools, card params, descriptions
  ui/src/main/kotlin/ExpensesApi.kt     assets(), createAccount(), editAccount(), setBalance(), deleteAccount(),
                                        restoreAccount(); 3 new error codes
  ui/src/main/kotlin/AssetsViewModel.kt (new)   the Assets view's state and writes
  ui/src/main/kotlin/AssetsLogic.kt  (new)   AccountDraft, parseBalance, types, glyphs, sparkline, countedAmount,
                                        signedMoney, newAccountCurrency, assetAccounts/debtAccounts
  ui/src/main/kotlin/AssetsView.kt   (new)   AssetsPane, NetWorthHero, CountingMoney, Sparkline, AccountRow, empty state
  ui/src/main/kotlin/AccountSheet.kt (new)   AccountSheet
  ui/src/main/kotlin/ExpensesScreen.kt  ExpensesView, ViewSwitch, CurrencyChips, the view swap, account sheet wiring,
                                        Route takes AssetsViewModel + AssetsTarget
  ui/src/main/kotlin/ExpensesAppEntry.kt  dataUse, 3 tool labels, AssetsTarget/assetsTargetOf, net-worth card dispatch
  ui/src/main/kotlin/ExpensesChatCard.kt  NetWorthCard, netWorthCardOf, NetWorthChatCard
  ui/src/main/kotlin/ExpenseEditor.kt   CurrencyField and ExpenseDatePickerDialog become internal
  ui/src/main/kotlin/CategoriesSheet.kt EmojiField takes any placeholder
  ui/src/main/res/values{,-vi}/strings.xml  account strings
  ui/src/test/kotlin/…                  AssetsViewModelTest, AssetsLogicTest, AccountSheetTest (new); screen, route,
                                        card and entry tests extended
server/legal/privacy.html               EN + VI: "the accounts and balances you track"; effective date
tools/evals/tool_routing.py (new)       live routing eval: balance phrases go to balance_set
tools/lint/parity_exceptions.txt        Compose-only tests
web/src/apps/expenses/                  expensesApi, expensesLogic, AssetsController (new), AssetsView.tsx (new),
                                        AccountSheet.tsx (new), NetWorthChatCard.tsx (new), ExpensesScreen,
                                        ExpensesChatCard, ExpensesAppEntry, CategoriesSheet; tests
```

---

### Task 1: Server — account data, the storage rules and the net-worth maths

**Files:**
- Modify: `apps/expenses/service/models.py`, `apps/expenses/service/ledger.py`, `apps/expenses/app.toml`
- Create: `apps/expenses/service/accounts.py`
- Test: `apps/expenses/tests/test_expenses_assets_math.py` (new), `apps/expenses/tests/test_expenses_accounts.py` (new, the storage part; Task 2 appends the REST tests)

**Interfaces:**
- Consumes (Phase 1): `budgets.plain_amount(Decimal) -> Decimal`, `categories.plain(str) -> str`, `ledger.month_of`, `ledger.month_range`, `ledger.previous_month`, `models.to_mongo`, `models.ObjectIdStr`, `models.Money`, `models.Currency`, `models.CategoryEmoji`.
- Produces (Tasks 2–3 rely on these exact names):
  - `models.Balance`, `models.AccountName`, `models.AccountKind`, `models.AccountType`, `models.Day`.
  - Documents `models.ExpenseAccount{user_id, name, emoji, kind, type, currency, balance, balance_date, created_at}` (`expenses.accounts`) and `models.AccountSnapshot{user_id, account_id, date, balance}` (`expenses.snapshots`).
  - `models.AccountIn{name, emoji, kind, type, currency, balance, as_of}`, `models.AccountEdit{name, emoji, kind, type}`, `models.BalanceIn{balance, as_of}`, `models.AccountOut{id, name, emoji, kind, type, currency, balance, balance_date}`, `models.SnapshotRow{date, balance}`, `models.AccountDeleted{id, account, created_at, snapshots}`, `models.MonthNet{month, net}`, `models.AssetsOut{currencies, currency, net, assets_total, debts_total, change_vs_last_month, months, accounts}`.
  - `accounts.ASSET_TYPES`, `accounts.DEBT_TYPES`, `accounts.ACCOUNT_TYPES: dict[str, tuple[str, ...]]`, `accounts.ACCOUNT_CAP = 30`.
  - `accounts.check_type(kind, type_) -> None` (raises), `accounts.check_not_future(day) -> None` (raises).
  - `accounts.to_account_out(row) -> AccountOut`, `accounts.user_accounts(ctx) -> list[ExpenseAccount]` (assets, then debts, each oldest first), `accounts.account_history(ctx) -> dict[str, list[tuple[date, Decimal]]]` (by account id, oldest first).
  - `accounts.find_account(ctx, account_id) -> ExpenseAccount` (raises 404), `accounts.find_accounts(rows, text) -> list[ExpenseAccount]`.
  - `accounts.create_account(ctx, body: AccountIn) -> ExpenseAccount`, `accounts.edit_account(ctx, account_id, body: AccountEdit) -> ExpenseAccount`, `accounts.set_balance(ctx, row, balance: Decimal, as_of: date) -> ExpenseAccount`, `accounts.delete_account(ctx, account_id) -> AccountDeleted`, `accounts.restore_account(ctx, account_id, body: AccountDeleted) -> ExpenseAccount`.
  - `ledger.value_at(history, day) -> Decimal | None`, `ledger.net_at(accounts, history, day) -> Decimal | None`, `ledger.month_ends(today) -> list[tuple[str, date]]`, `ledger.NetFigures{net, assets_total, debts_total, change_vs_last_month, months}`, `ledger.net_figures(accounts, history, today) -> NetFigures`, `ledger.asset_currencies(accounts) -> list[str]`, `ledger.pick_currency(codes, requested) -> str | None`.
  - `ledger.assets_out(ctx, currency, today) -> AssetsOut`, `ledger.CurrencyNet{currency, accounts, figures}`, `ledger.net_worth(ctx, today) -> list[CurrencyNet]`.

- [ ] **Step 1: Write the failing maths tests**

`apps/expenses/tests/test_expenses_assets_math.py`:

```python
import sys
from datetime import date
from decimal import Decimal
from types import SimpleNamespace

TODAY = date(2026, 10, 21)


def ledger():
    # Through sys.modules, as test_expenses_budget_math.py does: the loader imports the plugin as
    # superin_apps.expenses.service once the app (the expenses_client fixture) is up.
    return sys.modules["superin_apps.expenses.service.ledger"]


def account(id_: str, kind: str, balance: str, currency: str = "VND"):
    return SimpleNamespace(id=id_, kind=kind, balance=Decimal(balance), currency=currency)


def history(*points: tuple[str, str]) -> list[tuple[date, Decimal]]:
    return [(date.fromisoformat(day), Decimal(balance)) for day, balance in points]


async def test_twelve_month_ends_from_m_minus_11_to_today(expenses_client):
    ends = ledger().month_ends(TODAY)
    assert len(ends) == 12
    assert ends[0] == ("2025-11", date(2025, 11, 30))
    assert ends[10] == ("2026-09", date(2026, 9, 30))
    assert ends[11] == ("2026-10", TODAY)
    assert ledger().month_ends(date(2026, 3, 5))[10] == ("2026-02", date(2026, 2, 28))


async def test_a_value_carries_the_latest_snapshot_forward(expenses_client):
    h = history(("2026-08-10", "100"), ("2026-09-02", "250"))
    value_at = ledger().value_at
    assert value_at(h, date(2026, 8, 9)) is None
    assert value_at(h, date(2026, 8, 10)) == Decimal(100)
    assert value_at(h, date(2026, 8, 31)) == Decimal(100)
    assert value_at(h, TODAY) == Decimal(250)


async def test_points_are_null_before_the_first_snapshot_and_debts_subtract(expenses_client):
    accounts = [account("a", "asset", "12000000"), account("d", "debt", "2000000")]
    h = {
        "a": history(("2026-09-15", "9000000"), ("2026-10-20", "12000000")),
        "d": history(("2026-10-01", "2000000")),
    }
    f = ledger().net_figures(accounts, h, TODAY)
    assert [p.net for p in f.months[:10]] == [None] * 10
    assert (f.months[10].month, f.months[10].net) == ("2026-09", Decimal(9000000))
    assert (f.months[11].month, f.months[11].net) == ("2026-10", Decimal(10000000))
    assert (f.net, f.assets_total, f.debts_total) == (Decimal(10000000), Decimal(12000000), Decimal(2000000))
    assert f.change_vs_last_month == Decimal(1000000)


async def test_a_debt_counts_from_its_first_snapshot_and_the_net_may_be_negative(expenses_client):
    accounts = [account("c", "asset", "200"), account("v", "debt", "530")]
    h = {"c": history(("2026-08-01", "200")), "v": history(("2026-09-20", "500"), ("2026-10-05", "530"))}
    f = ledger().net_figures(accounts, h, TODAY)
    assert [p.net for p in f.months[9:]] == [Decimal(200), Decimal(-300), Decimal(-330)]
    assert f.net == Decimal(-330) and f.change_vs_last_month == Decimal(-30)


async def test_there_is_no_change_without_last_months_point(expenses_client):
    f = ledger().net_figures([account("a", "asset", "5")], {"a": history(("2026-10-02", "5"))}, TODAY)
    assert f.months[10].net is None and f.months[11].net == Decimal(5)
    assert f.change_vs_last_month is None


async def test_no_accounts_is_zero_with_twelve_empty_points(expenses_client):
    f = ledger().net_figures([], {}, TODAY)
    assert (f.net, f.assets_total, f.debts_total, f.change_vs_last_month) == (0, 0, 0, None)
    assert [p.net for p in f.months] == [None] * 12
    assert str(f.net) == "0"


async def test_currencies_come_most_accounts_first_then_a_to_z(expenses_client):
    rows = [
        account("1", "asset", "1", "VND"),
        account("2", "asset", "1", "USD"),
        account("3", "debt", "1", "USD"),
        account("4", "asset", "1", "VND"),
        account("5", "asset", "1", "JPY"),
        account("6", "asset", "1", "EUR"),
    ]
    codes = ledger().asset_currencies(rows)
    assert codes == ["USD", "VND", "EUR", "JPY"]
    pick = ledger().pick_currency
    assert pick(codes, "EUR") == "EUR" and pick(codes, "GBP") == "USD" and pick(codes, None) == "USD"
    assert pick([], "USD") is None
```

- [ ] **Step 2: Write the failing storage tests**

`apps/expenses/tests/test_expenses_accounts.py` (Task 2 appends the REST tests to this file):

```python
import sys
from datetime import UTC, datetime, timedelta
from decimal import Decimal

import pytest

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def accounts():
    return sys.modules["superin_apps.expenses.service.accounts"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def account_in(**overrides):
    fields = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": Decimal("10000000"),
        "as_of": utc_today(),
    }
    return models().AccountIn(**(fields | overrides))


async def test_a_balance_write_moves_the_balance_only_on_or_after_its_date(expenses_client, expenses_user):
    a, c, t = accounts(), ctx(expenses_user), utc_today()
    row = await a.create_account(c, account_in(as_of=t - timedelta(days=35)))
    earlier = await a.set_balance(c, row, Decimal("8000000"), t - timedelta(days=70))
    assert (earlier.balance, earlier.balance_date) == (Decimal(10000000), t - timedelta(days=35))
    same = await a.set_balance(c, earlier, Decimal("11000000"), t - timedelta(days=35))
    assert (same.balance, same.balance_date) == (Decimal(11000000), t - timedelta(days=35))
    later = await a.set_balance(c, same, Decimal("12000000"), t)
    assert (later.balance, later.balance_date) == (Decimal(12000000), t)
    assert (await a.account_history(c))[str(row.id)] == [
        (t - timedelta(days=70), Decimal(8000000)),
        (t - timedelta(days=35), Decimal(11000000)),
        (t, Decimal(12000000)),
    ]


async def test_one_snapshot_per_day_and_the_last_write_wins(expenses_client, expenses_user):
    a, c, t = accounts(), ctx(expenses_user), utc_today()
    row = await a.create_account(c, account_in())
    await a.set_balance(c, row, Decimal("1"), t)
    await a.set_balance(c, row, Decimal("2.50"), t)
    assert (await a.account_history(c))[str(row.id)] == [(t, Decimal("2.50"))]


async def test_a_balance_written_with_an_exponent_is_stored_plain(expenses_client, expenses_user):
    a, c = accounts(), ctx(expenses_user)
    row = await a.create_account(c, account_in(balance=Decimal("1.2E+7")))
    assert str(row.balance) == "12000000"
    assert str((await a.user_accounts(c))[0].balance) == "12000000"


async def test_storage_is_per_user(expenses_client, expenses_user):
    a = accounts()
    await a.create_account(ctx(expenses_user), account_in())
    assert await a.user_accounts(ctx("someone-else")) == []
    assert await a.account_history(ctx("someone-else")) == {}


async def test_check_type_holds_each_kinds_list(expenses_client):
    a = accounts()
    for kind, type_ in [("asset", "cash"), ("asset", "other"), ("debt", "loan"), ("debt", "other")]:
        a.check_type(kind, type_)
    for kind, type_ in [("asset", "loan"), ("debt", "bank"), ("debt", "crypto"), ("loan", "other")]:
        with pytest.raises(Exception) as e:  # AppError
            a.check_type(kind, type_)
        assert e.value.code == "expenses_bad_account_type"
    assert a.ACCOUNT_CAP == 30


async def test_an_account_is_found_by_id_or_by_name_ignoring_case_accents_and_spacing(expenses_client, expenses_user):
    a, c = accounts(), ctx(expenses_user)
    await a.create_account(c, account_in(name="Ví  MoMo", type="ewallet"))
    await a.create_account(c, account_in(name="Cash", type="cash"))
    await a.create_account(c, account_in(name="Cash", type="cash", currency="USD", balance=Decimal("50")))
    rows = await a.user_accounts(c)
    assert [r.name for r in a.find_accounts(rows, "vi momo")] == ["Ví  MoMo"]
    assert [r.currency for r in a.find_accounts(rows, " CASH ")] == ["VND", "USD"]
    assert a.find_accounts(rows, str(rows[1].id)) == [rows[1]]
    assert a.find_accounts(rows, "Techcombank") == []
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_assets_math.py apps/expenses/tests/test_expenses_accounts.py -q -p no:cacheprovider`. Expected: FAIL (KeyError on `superin_apps.expenses.service.accounts`, missing ledger attributes).

- [ ] **Step 3: Models**

In `apps/expenses/service/models.py`, below `Month = Annotated[str, Field(pattern=MONTH_PATTERN)]`:

```python
# An account's balance (spec §1.1, plan 1 deviation 2): >= 0, a debt's being what is owed. Two decimals like an
# amount, but 15 digits, so a house in VND (13 before the point) fits.
Balance = Annotated[DecimalAnnotation, Field(ge=0, max_digits=15, decimal_places=2), *_STRING]
AccountName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# Pattern-checked strings, not enums (plan 1 deviation 6): a closed Kotlin enum breaks an older build on a new type.
# accounts.check_type holds the lists.
AccountKind = Annotated[str, Field(pattern=r"^(asset|debt)$")]
AccountType = Annotated[str, Field(pattern=r"^[a-z_]{1,20}$")]
# A snapshot's field is named `date`; annotating it `Day` keeps pydantic, which resolves annotations against the class
# namespace, from reading the type as the field.
Day = date
```

Below `ExpenseBudget`:

```python
class ExpenseAccount(Document):
    """One account the user keeps a balance for (spec §1.1). `balance` is always the latest-dated snapshot's; it stays
    a stored field because Phase 3 links goals to accounts."""

    user_id: str
    name: str
    # None: the type's glyph, which the clients draw (plan 1 deviation 7).
    emoji: str | None = None
    kind: str
    type: str
    # Fixed at creation.
    currency: str
    balance: Money
    # The user's local date of that snapshot.
    balance_date: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.accounts"
        # The list reads by user, oldest first; no position and no reorder (spec §1.1).
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]


class AccountSnapshot(Document):
    """An account's balance on one local day (spec §1.2): a write for the same day replaces it."""

    user_id: str
    account_id: str
    date: Day
    balance: Money

    class Settings:
        name = "expenses.snapshots"
        indexes = [IndexModel([("user_id", 1), ("account_id", 1), ("date", 1)], unique=True)]
```

Below `ExpenseMonth` (before `def to_out`):

```python
class AccountIn(BaseModel):
    """POST /accounts' body (spec §3). Every field required, as_of included: the generated Kotlin leaves a defaulted
    property out of the body, and the server's UTC today is not the device's local one."""

    name: AccountName
    emoji: CategoryEmoji | None
    kind: AccountKind
    type: AccountType
    currency: Currency
    balance: Balance
    as_of: date


class AccountEdit(BaseModel):
    """PUT /accounts/{id}: the details only. The currency is fixed and no snapshot is written (spec §3)."""

    name: AccountName
    emoji: CategoryEmoji | None
    kind: AccountKind
    type: AccountType


class BalanceIn(BaseModel):
    """PUT /accounts/{id}/balance (spec §2's as-of rule). Both required, as AccountIn's as_of is."""

    balance: Balance
    as_of: date


class AccountOut(BaseModel):
    """Also inside AccountDeleted, a request body: no defaulted field."""

    id: str
    name: str
    emoji: str | None
    kind: str
    type: str
    currency: str
    balance: Money
    balance_date: date


class SnapshotRow(BaseModel):
    date: Day
    balance: Balance


class AccountDeleted(BaseModel):
    """What DELETE /accounts/{id} answers and the only body its restore takes (spec §3). Every field required: it is
    both a response and a request body."""

    id: ObjectIdStr
    account: AccountOut
    # Kept on restore, so the account comes back in its place in the list.
    created_at: UtcMillis
    # Oldest first. ponytail: the whole history goes to the client for Undo, as a category's moved ids do.
    snapshots: Annotated[list[SnapshotRow], Field(min_length=1)]


class MonthNet(BaseModel):
    month: str
    # None while nothing in this currency has a snapshot by the month's end (spec §2).
    net: Money | None


class AssetsOut(BaseModel):
    """GET /assets (spec §3), plan 1's fields: plan 2 adds loans and people. Response only."""

    # Every currency with an account: most accounts first, then A-Z.
    currencies: list[str]
    # The requested one if listed, else currencies[0]; None with no account at all.
    currency: str | None
    net: Money
    assets_total: Money
    debts_total: Money
    change_vs_last_month: Money | None
    # 12, oldest first.
    months: list[MonthNet]
    # This currency's, assets first, then debts, each oldest first.
    accounts: list[AccountOut]
```

Replace the last line:

```python
DOCUMENTS = [Expense, ExpenseCategory, ExpenseBudget, ExpenseAccount, AccountSnapshot]
```

- [ ] **Step 4: The manifest**

In `apps/expenses/app.toml`, replace

```toml
collections = ["expenses.expenses", "expenses.categories", "expenses.budgets"]
```

with

```toml
collections = ["expenses.expenses", "expenses.categories", "expenses.budgets", "expenses.accounts", "expenses.snapshots"]
```

The loader refuses a mismatch between this list and `DOCUMENTS`, and account erasure walks this list (`server/loader.py discover_app_collections`).

- [ ] **Step 5: `apps/expenses/service/accounts.py`**

```python
"""Accounts and their balance history (spec §1.1, §1.2, §2): the types, the cap, the as-of rule, delete with the whole
history, and restore. Nothing here moves a balance but a write the user asked for."""

from datetime import UTC, date, datetime, timedelta
from decimal import Decimal

from pydantic import ValidationError
from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError

from .budgets import plain_amount
from .categories import plain
from .models import (
    AccountDeleted,
    AccountEdit,
    AccountIn,
    AccountOut,
    AccountSnapshot,
    ExpenseAccount,
    SnapshotRow,
    to_mongo,
)

# Spec §1.1, in the clients' chip order. The clients hold the same lists (AssetsLogic.kt, expensesLogic.ts).
ASSET_TYPES = ("cash", "bank", "ewallet", "savings", "investment", "property", "other")
DEBT_TYPES = ("credit_card", "loan", "other")
ACCOUNT_TYPES = {"asset": ASSET_TYPES, "debt": DEBT_TYPES}
# ponytail: a flat cap; raise it if someone reaches it.
ACCOUNT_CAP = 30


def check_type(kind: str, type_: str) -> None:
    if type_ not in ACCOUNT_TYPES.get(kind, ()):
        raise AppError("expenses_bad_account_type", status_code=422)


def check_not_future(day: date) -> None:
    """Spec §2: no write is dated past the server's UTC today + 1 day, which covers UTC+14. Writes carry no `today`."""
    if day > datetime.now(UTC).date() + timedelta(days=1):
        raise AppError("expenses_future_date", status_code=422)


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def to_account_out(row: ExpenseAccount) -> AccountOut:
    return AccountOut(
        id=str(row.id),
        name=row.name,
        emoji=row.emoji,
        kind=row.kind,
        type=row.type,
        currency=row.currency,
        balance=row.balance,
        balance_date=row.balance_date,
    )


async def user_accounts(ctx: AppContext) -> list[ExpenseAccount]:
    """The user's accounts as the screen lists them (spec §1.1): assets, then debts, each oldest first."""
    rows = await ctx.repo(ExpenseAccount).find().sort("created_at", "_id").to_list()
    return sorted(rows, key=lambda r: r.kind != "asset")  # stable: each kind keeps its order


async def account_history(ctx: AppContext) -> dict[str, list[tuple[date, Decimal]]]:
    """Every account's snapshots by account id, oldest first.

    ponytail: reads the user's whole history (<= 30 accounts, one row a day each); bound it to the 12 months' window
    plus each account's last earlier snapshot if it gets heavy.
    """
    rows = await ctx.repo(AccountSnapshot).find().sort("date").to_list()
    out: dict[str, list[tuple[date, Decimal]]] = {}
    for r in rows:
        out.setdefault(r.account_id, []).append((r.date, r.balance))
    return out


async def find_account(ctx: AppContext, account_id: str) -> ExpenseAccount:
    row = await ctx.repo(ExpenseAccount).get(account_id)
    if row is None:
        raise _not_found()
    return row


def find_accounts(rows: list[ExpenseAccount], text: str) -> list[ExpenseAccount]:
    """An id, else every account whose name matches ignoring case, accents and spacing (spec §5.1). Names are not
    unique, so this may be several."""
    by_id = [r for r in rows if str(r.id) == text]
    if by_id:
        return by_id
    wanted = plain(text)
    return [r for r in rows if plain(r.name) == wanted]


async def _upsert_snapshot(ctx: AppContext, account_id: str, day: date, balance: Decimal) -> None:
    repo = ctx.repo(AccountSnapshot)
    row = await repo.find_one(AccountSnapshot.account_id == account_id, AccountSnapshot.date == day)
    if row is None:
        try:
            await repo.insert(account_id=account_id, date=day, balance=balance)
            return
        except DuplicateKeyError:
            # A concurrent write that day inserted it first; this one, the later, overwrites it.
            row = await repo.find_one(AccountSnapshot.account_id == account_id, AccountSnapshot.date == day)
    await repo.update(str(row.id), to_mongo({"balance": balance}))


async def create_account(ctx: AppContext, body: AccountIn) -> ExpenseAccount:
    check_type(body.kind, body.type)
    check_not_future(body.as_of)
    if await ctx.repo(ExpenseAccount).count() >= ACCOUNT_CAP:
        raise AppError("expenses_account_limit", status_code=409)
    balance = plain_amount(body.balance)
    row = await ctx.repo(ExpenseAccount).insert(
        name=body.name,
        emoji=body.emoji,
        kind=body.kind,
        type=body.type,
        currency=body.currency,
        balance=balance,
        balance_date=body.as_of,
    )
    await _upsert_snapshot(ctx, str(row.id), body.as_of, balance)
    return row


async def edit_account(ctx: AppContext, account_id: str, body: AccountEdit) -> ExpenseAccount:
    """The details only (spec §3): no snapshot, and the currency is fixed. A kind change is a correction, so the
    whole history counts on the new side from now on."""
    check_type(body.kind, body.type)
    row = await ctx.repo(ExpenseAccount).update(account_id, body.model_dump())
    if row is None:
        raise _not_found()
    return row


async def set_balance(ctx: AppContext, row: ExpenseAccount, balance: Decimal, as_of: date) -> ExpenseAccount:
    """Spec §2's as-of rule: the day's snapshot is upserted; the account's balance follows only a write dated on or
    after its balance_date, so back-filling a past day leaves today's figure alone."""
    check_not_future(as_of)
    balance = plain_amount(balance)
    await _upsert_snapshot(ctx, str(row.id), as_of, balance)
    if as_of < row.balance_date:
        return row
    updated = await ctx.repo(ExpenseAccount).update(
        str(row.id), to_mongo({"balance": balance, "balance_date": as_of})
    )
    if updated is None:
        raise _not_found()
    return updated


async def delete_account(ctx: AppContext, account_id: str) -> AccountDeleted:
    gone = await ctx.repo(ExpenseAccount).delete(account_id)
    if gone is None:
        raise _not_found()
    snapshots = ctx.repo(AccountSnapshot)
    rows = await snapshots.find(AccountSnapshot.account_id == account_id).sort("date").to_list()
    await snapshots.find(AccountSnapshot.account_id == account_id).delete()
    # Every account is created with a snapshot; the account's own figure stands in should one have gone missing.
    history = [SnapshotRow(date=r.date, balance=r.balance) for r in rows] or [
        SnapshotRow(date=gone.balance_date, balance=gone.balance)
    ]
    return AccountDeleted(id=str(gone.id), account=to_account_out(gone), created_at=gone.created_at, snapshots=history)


async def restore_account(ctx: AppContext, account_id: str, body: AccountDeleted) -> ExpenseAccount:
    if body.id != account_id or body.account.id != account_id:
        raise _not_found()
    # One per day, the last listed winning, as the writes that made them; the latest is the account's balance.
    by_day = {s.date: s.balance for s in body.snapshots}
    latest = max(by_day)
    a = body.account
    # The body is the client's word: check all of it before restore() claims the one-time marker.
    try:
        fields = AccountIn(
            name=a.name,
            emoji=a.emoji,
            kind=a.kind,
            type=a.type,
            currency=a.currency,
            balance=by_day[latest],
            as_of=latest,
        )
    except ValidationError:
        raise _not_found() from None
    check_type(fields.kind, fields.type)
    if await ctx.repo(ExpenseAccount).count() >= ACCOUNT_CAP:
        raise AppError("expenses_account_limit", status_code=409)
    # ScopedRepo.restore brings back only an account this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseAccount).restore(
        account_id,
        name=fields.name,
        emoji=fields.emoji,
        kind=fields.kind,
        type=fields.type,
        currency=fields.currency,
        balance=plain_amount(fields.balance),
        balance_date=fields.as_of,
        created_at=body.created_at,
    )
    if row is None:
        raise _not_found()
    for day, balance in sorted(by_day.items()):
        await _upsert_snapshot(ctx, account_id, day, plain_amount(balance))
    return row
```

- [ ] **Step 6: The maths in `apps/expenses/service/ledger.py`**

Change the imports at the top:

```python
import calendar
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

from server.sdk import AppContext

from .accounts import account_history, to_account_out, user_accounts
from .budgets import active_currencies, resolve, versions
from .categories import user_categories
from .models import (
    AssetsOut,
    BudgetPace,
    BudgetRow,
    CategoryTotal,
    CurrencyBudget,
    CurrencyTotal,
    Expense,
    MonthNet,
)
```

Append to the end of the file:

```python
# Net worth (spec §2). Plan 1 has accounts only; ponytail: plan 2 adds each loan's remaining to every term below.


def value_at(history: list[tuple[date, Decimal]], day: date) -> Decimal | None:
    """An account's value at `day`: its latest snapshot dated <= day, or None before its first (spec §2)."""
    found = None
    for d, balance in history:  # oldest first
        if d > day:
            break
        found = balance
    return found


def net_at(accounts: list, history: dict[str, list[tuple[date, Decimal]]], day: date) -> Decimal | None:
    """Assets minus debts at `day`, over the accounts with a value by then; None when none has one yet."""
    total, counted = Decimal(0), False
    for a in accounts:
        value = value_at(history.get(str(a.id), []), day)
        if value is not None:
            total += value if a.kind == "asset" else -value
            counted = True
    return total if counted else None


def month_ends(today: date) -> list[tuple[str, date]]:
    """Months M-11..M, oldest first, each with its last day; M's is today (spec §2)."""
    months = [month_of(today)]
    for _ in range(11):
        months.insert(0, previous_month(months[0]))
    return [(m, today if m == months[-1] else month_range(m)[1] - timedelta(days=1)) for m in months]


@dataclass(frozen=True)
class NetFigures:
    net: Decimal
    assets_total: Decimal
    debts_total: Decimal
    change_vs_last_month: Decimal | None
    months: list[MonthNet]


def net_figures(accounts: list, history: dict[str, list[tuple[date, Decimal]]], today: date) -> NetFigures:
    """One currency's figures (spec §2): today's from the stored balances, the 12 points from the snapshots."""
    assets = sum((a.balance for a in accounts if a.kind == "asset"), Decimal(0))
    debts = sum((a.balance for a in accounts if a.kind != "asset"), Decimal(0))
    points = [MonthNet(month=m, net=net_at(accounts, history, end)) for m, end in month_ends(today)]
    net = assets - debts
    last_month = points[-2].net
    return NetFigures(net, assets, debts, None if last_month is None else net - last_month, points)


def asset_currencies(accounts: list) -> list[str]:
    """Every currency with an account: most accounts first, then A-Z (spec §3)."""
    counts: dict[str, int] = {}
    for a in accounts:
        counts[a.currency] = counts.get(a.currency, 0) + 1
    return sorted(counts, key=lambda code: (-counts[code], code))


def pick_currency(codes: list[str], requested: str | None) -> str | None:
    if requested in codes:
        return requested
    return codes[0] if codes else None


async def assets_out(ctx: AppContext, currency: str | None, today: date) -> AssetsOut:
    """GET /assets: one currency's view, the requested one if the user has it."""
    rows = await user_accounts(ctx)
    codes = asset_currencies(rows)
    chosen = pick_currency(codes, currency)
    mine = [r for r in rows if r.currency == chosen]
    f = net_figures(mine, await account_history(ctx), today)
    return AssetsOut(
        currencies=codes,
        currency=chosen,
        net=f.net,
        assets_total=f.assets_total,
        debts_total=f.debts_total,
        change_vs_last_month=f.change_vs_last_month,
        months=f.months,
        accounts=[to_account_out(r) for r in mine],
    )


@dataclass(frozen=True)
class CurrencyNet:
    currency: str
    accounts: list
    figures: NetFigures


async def net_worth(ctx: AppContext, today: date) -> list[CurrencyNet]:
    """Every currency's figures, in asset_currencies' order: the tools' read."""
    rows = await user_accounts(ctx)
    history = await account_history(ctx)
    out = []
    for code in asset_currencies(rows):
        mine = [r for r in rows if r.currency == code]
        out.append(CurrencyNet(code, mine, net_figures(mine, history, today)))
    return out
```

The import order stays acyclic: `models` ← `budgets` ← `categories` ← `accounts` ← `ledger` ← `api`/`tools`.

- [ ] **Step 7: Run the tests and the linters**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`. Expected: PASS, Phase 1's tests included.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, then `~/.local/bin/uv.exe run ruff format --check apps/expenses`, then `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 8: Commit**

```bash
git add apps/expenses/app.toml apps/expenses/service/models.py apps/expenses/service/accounts.py apps/expenses/service/ledger.py apps/expenses/tests/test_expenses_assets_math.py apps/expenses/tests/test_expenses_accounts.py
git diff --cached --stat
git commit -m "feat(expenses): accounts and balance snapshots, with the net-worth maths

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Server — the account endpoints and the privacy page

**Files:**
- Modify: `apps/expenses/service/api.py`, `server/legal/privacy.html`
- Test: `apps/expenses/tests/test_expenses_accounts.py` (append)

**Interfaces:**
- Consumes (Task 1): `accounts.create_account`, `accounts.edit_account`, `accounts.find_account`, `accounts.set_balance`, `accounts.delete_account`, `accounts.restore_account`, `accounts.to_account_out`, `ledger.assets_out`; `models.AccountIn`, `AccountEdit`, `BalanceIn`, `AccountOut`, `AccountDeleted`, `AssetsOut`.
- Produces (Task 4's codegen relies on these exact paths and bodies):
  - `GET /v1/apps/expenses/assets?currency=&today=` → `AssetsOut`; `today` more than a day from the server's UTC date → 422 `expenses_bad_day`.
  - `POST /v1/apps/expenses/accounts` `AccountIn` → 201 `AccountOut`.
  - `PUT /v1/apps/expenses/accounts/{account_id}` `AccountEdit` → `AccountOut`.
  - `PUT /v1/apps/expenses/accounts/{account_id}/balance` `BalanceIn` → `AccountOut`.
  - `DELETE /v1/apps/expenses/accounts/{account_id}` → `AccountDeleted`.
  - `POST /v1/apps/expenses/accounts/{account_id}/restore` `AccountDeleted` → `AccountOut`.
  - Error codes `expenses_bad_account_type` (422), `expenses_account_limit` (409), `expenses_future_date` (422), and the existing `expenses_not_found` (404) and `expenses_bad_day` (422). Task 4 adds their strings.

- [ ] **Step 1: Write the failing REST tests**

Add to the imports at the top of `apps/expenses/tests/test_expenses_accounts.py`:

```python
from pathlib import Path

from server.account import delete_declared_plugin_data
from server.loader import discover_app_collections
from server.models import User
```

Append:

```python
ASSETS = "/v1/apps/expenses/assets"
ACCOUNTS = "/v1/apps/expenses/accounts"


def body(**overrides) -> dict:
    fields = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "as_of": utc_today().isoformat(),
    }
    return fields | overrides


async def create(client, **overrides) -> dict:
    r = await client.post(ACCOUNTS, json=body(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


async def test_creating_an_account_writes_its_first_snapshot_and_the_assets_read_sums_it(expenses_client):
    t = utc_today()
    out = await create(expenses_client, name="  VCB  ")
    assert out == {
        "id": out["id"],
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "balance_date": t.isoformat(),
    }
    await create(expenses_client, name="Visa", kind="debt", type="credit_card", balance="2000000")
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    assert page["currencies"] == ["VND"] and page["currency"] == "VND"
    assert (page["net"], page["assets_total"], page["debts_total"]) == ("8000000", "10000000", "2000000")
    assert page["change_vs_last_month"] is None
    assert page["months"][-1] == {"month": f"{t:%Y-%m}", "net": "8000000"}
    assert len(page["months"]) == 12 and all(p["net"] is None for p in page["months"][:-1])
    assert [a["name"] for a in page["accounts"]] == ["VCB", "Visa"]


@pytest.mark.parametrize(
    "overrides", [{"kind": "debt", "type": "bank"}, {"kind": "asset", "type": "credit_card"}, {"type": "crypto"}]
)
async def test_a_type_that_does_not_fit_the_kind_is_refused(expenses_client, overrides):
    r = await expenses_client.post(ACCOUNTS, json=body(**overrides))
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_bad_account_type"


async def test_other_fits_both_kinds(expenses_client):
    assert (await create(expenses_client, kind="debt", type="other"))["type"] == "other"
    assert (await create(expenses_client, kind="asset", type="other"))["kind"] == "asset"


@pytest.mark.parametrize(
    "overrides",
    [
        {"name": " "},
        {"name": "x" * 41},
        {"emoji": ""},
        {"balance": "-1"},
        {"balance": "1.999"},
        {"balance": "1" * 14},  # 14 digits before the point: one more than a balance holds
        {"kind": "loan"},
        {"type": "Bank"},
        {"currency": "dong"},
    ],
)
async def test_the_body_is_checked(expenses_client, overrides):
    r = await expenses_client.post(ACCOUNTS, json=body(**overrides))
    assert r.status_code == 422 and r.json()["error"]["code"] == "validation_error"


async def test_every_field_is_required_as_of_included(expenses_client):
    for key in ["name", "emoji", "kind", "type", "currency", "balance", "as_of"]:
        fields = body()
        del fields[key]
        assert (await expenses_client.post(ACCOUNTS, json=fields)).status_code == 422, key
    # 13 digits before the point fit: a house in VND.
    assert (await create(expenses_client, type="property", balance="9999999999999.99"))["balance"] == "9999999999999.99"


async def test_the_cap_holds_and_a_restore_counts_against_it(expenses_client, monkeypatch):
    monkeypatch.setattr(accounts(), "ACCOUNT_CAP", 2)
    await create(expenses_client, name="A")
    b = await create(expenses_client, name="B")
    over = await expenses_client.post(ACCOUNTS, json=body(name="C"))
    assert over.status_code == 409 and over.json()["error"]["code"] == "expenses_account_limit"
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{b['id']}")).json()
    c = await create(expenses_client, name="C")
    blocked = await expenses_client.post(f"{ACCOUNTS}/{b['id']}/restore", json=gone)
    assert blocked.status_code == 409 and blocked.json()["error"]["code"] == "expenses_account_limit"
    # The refusal spent nothing: once there is room, the same Undo still works.
    assert (await expenses_client.delete(f"{ACCOUNTS}/{c['id']}")).status_code == 200
    assert (await expenses_client.post(f"{ACCOUNTS}/{b['id']}/restore", json=gone)).status_code == 200


async def test_a_balance_write_follows_the_as_of_rule_and_moves_the_change(expenses_client):
    t = utc_today()
    created = await create(expenses_client, as_of=(t - timedelta(days=35)).isoformat())
    url = f"{ACCOUNTS}/{created['id']}/balance"

    async def put(balance: str, day) -> dict:
        r = await expenses_client.put(url, json={"balance": balance, "as_of": day.isoformat()})
        assert r.status_code == 200, r.text
        return r.json()

    assert (await put("8000000", t - timedelta(days=70)))["balance"] == "10000000"  # earlier: only that day
    assert (await put("11000000", t - timedelta(days=35)))["balance"] == "11000000"  # the same day: replaced
    later = await put("12000000", t)
    assert (later["balance"], later["balance_date"]) == ("12000000", t.isoformat())
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    # The end of last month is 1 to 31 days back: after day -35, before today. It reads 11,000,000.
    assert (page["months"][-2]["net"], page["months"][-1]["net"]) == ("11000000", "12000000")
    assert page["change_vs_last_month"] == "1000000"
    assert page["months"][0]["net"] is None


async def test_a_write_dated_after_tomorrow_utc_is_refused(expenses_client):
    t = utc_today()
    far = await expenses_client.post(ACCOUNTS, json=body(as_of=(t + timedelta(days=2)).isoformat()))
    assert far.status_code == 422 and far.json()["error"]["code"] == "expenses_future_date"
    created = await create(expenses_client, as_of=(t + timedelta(days=1)).isoformat())
    r = await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}/balance", json={"balance": "1", "as_of": (t + timedelta(days=2)).isoformat()}
    )
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_future_date"


async def test_an_edit_keeps_the_currency_and_the_history_and_a_kind_change_moves_the_net(expenses_client):
    t = utc_today()
    created = await create(expenses_client, balance="500")
    r = await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}",
        json={"name": " Old card ", "emoji": "💳", "kind": "debt", "type": "credit_card"},
    )
    assert r.status_code == 200
    assert r.json() == created | {"name": "Old card", "emoji": "💳", "kind": "debt", "type": "credit_card"}
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    assert (page["net"], page["debts_total"], page["months"][-1]["net"]) == ("-500", "500", "-500")
    bad = await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}", json={"name": "x", "emoji": None, "kind": "asset", "type": "loan"}
    )
    assert bad.status_code == 422 and bad.json()["error"]["code"] == "expenses_bad_account_type"
    # No snapshot was written: the history is still the one the account was created with.
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")).json()
    assert gone["snapshots"] == [{"date": t.isoformat(), "balance": "500"}]


async def test_delete_hands_back_the_history_and_restore_brings_it_back_once(expenses_client):
    t = utc_today()
    created = await create(expenses_client, as_of=(t - timedelta(days=40)).isoformat())
    await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}/balance", json={"balance": "12000000", "as_of": t.isoformat()}
    )
    r = await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")
    assert r.status_code == 200
    gone = r.json()
    assert gone["id"] == created["id"] and gone["account"]["balance"] == "12000000"
    assert gone["snapshots"] == [
        {"date": (t - timedelta(days=40)).isoformat(), "balance": "10000000"},
        {"date": t.isoformat(), "balance": "12000000"},
    ]
    assert (await expenses_client.get(ASSETS)).json()["currencies"] == []
    back = await expenses_client.post(f"{ACCOUNTS}/{created['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == gone["account"]
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    # Day -40 is before the end of last month, so the history is back: 10,000,000 then, 12,000,000 now.
    assert (page["net"], page["change_vs_last_month"]) == ("12000000", "2000000")
    again = await expenses_client.post(f"{ACCOUNTS}/{created['id']}/restore", json=gone)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_restore_takes_only_what_this_user_deleted_and_exactly_that(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    created = await create(expenses_client)
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")).json()
    url = f"{ACCOUNTS}/{created['id']}/restore"
    assert (await expenses_client.post(url, json=gone, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{ACCOUNTS}/{'f' * 24}/restore", json=gone)).status_code == 404
    mismatch = await expenses_client.post(url, json=gone | {"account": gone["account"] | {"type": "loan"}})
    assert mismatch.status_code == 422 and mismatch.json()["error"]["code"] == "expenses_bad_account_type"
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_accounts_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    created = await create(expenses_client)
    page = (await expenses_client.get(ASSETS, headers=other)).json()
    assert (page["currencies"], page["currency"], page["net"], page["accounts"]) == ([], None, "0", [])
    url = f"{ACCOUNTS}/{created['id']}"
    edit = {"name": "Mine", "emoji": None, "kind": "asset", "type": "bank"}
    balance = {"balance": "1", "as_of": utc_today().isoformat()}
    for r in [
        await expenses_client.put(url, json=edit, headers=other),
        await expenses_client.put(f"{url}/balance", json=balance, headers=other),
        await expenses_client.delete(url, headers=other),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.get(ASSETS)).json()["net"] == "10000000"


async def test_the_assets_read_shows_a_listed_currency_and_checks_today(expenses_client):
    t = utc_today()
    await create(expenses_client, name="VCB")
    await create(expenses_client, name="Momo", type="ewallet", balance="500000")
    await create(expenses_client, name="Chase", currency="USD", balance="300")
    page = (await expenses_client.get(ASSETS)).json()
    assert (page["currencies"], page["currency"]) == (["VND", "USD"], "VND")
    assert [a["name"] for a in page["accounts"]] == ["VCB", "Momo"] and page["net"] == "10500000"
    usd = (await expenses_client.get(ASSETS, params={"currency": "USD"})).json()
    assert (usd["currency"], [a["name"] for a in usd["accounts"]], usd["net"]) == ("USD", ["Chase"], "300")
    assert (await expenses_client.get(ASSETS, params={"currency": "EUR"})).json()["currency"] == "VND"
    far = await expenses_client.get(ASSETS, params={"today": (t + timedelta(days=3)).isoformat()})
    assert far.status_code == 422 and far.json()["error"]["code"] == "expenses_bad_day"
    assert (await expenses_client.get(ASSETS, params={"currency": "usd"})).status_code == 422


async def test_accounts_list_assets_first_then_debts_each_oldest_first(expenses_client):
    await create(expenses_client, name="Visa", kind="debt", type="credit_card")
    await create(expenses_client, name="VCB")
    await create(expenses_client, name="Cash", type="cash")
    page = (await expenses_client.get(ASSETS)).json()
    assert [a["name"] for a in page["accounts"]] == ["VCB", "Cash", "Visa"]


async def test_an_unknown_id_is_not_found_and_a_malformed_one_is_refused(expenses_client):
    unknown = f"{ACCOUNTS}/{'a' * 24}"
    edit = {"name": "x", "emoji": None, "kind": "asset", "type": "bank"}
    balance = {"balance": "1", "as_of": utc_today().isoformat()}
    for r in [
        await expenses_client.put(unknown, json=edit),
        await expenses_client.put(f"{unknown}/balance", json=balance),
        await expenses_client.delete(unknown),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.delete(f"{ACCOUNTS}/nope")).status_code == 422


async def test_erasure_wipes_the_accounts_and_their_history(expenses_client, expenses_user):
    created = await create(expenses_client)
    yesterday = (utc_today() - timedelta(days=1)).isoformat()
    await expenses_client.put(f"{ACCOUNTS}/{created['id']}/balance", json={"balance": "1", "as_of": yesterday})
    names = discover_app_collections(Path(__file__).resolve().parents[2])
    assert {"expenses.accounts", "expenses.snapshots"} <= names
    removed = await delete_declared_plugin_data(expenses_user, User.get_motor_collection().database, names)
    assert (removed["expenses.accounts"], removed["expenses.snapshots"]) == (1, 2)
    assert (await expenses_client.get(ASSETS)).json()["currencies"] == []


async def test_the_account_models_keep_one_schema_each_and_require_every_field(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"AccountIn", "AccountEdit", "BalanceIn", "AccountOut", "SnapshotRow", "AccountDeleted", "AssetsOut", "MonthNet"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    assert set(schemas["AccountIn"]["required"]) == {"name", "emoji", "kind", "type", "currency", "balance", "as_of"}
    assert set(schemas["BalanceIn"]["required"]) == {"balance", "as_of"}
    assert set(schemas["AccountDeleted"]["required"]) == {"id", "account", "created_at", "snapshots"}
    assert schemas["AccountIn"]["properties"]["balance"]["type"] == "string"
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_accounts.py -q -p no:cacheprovider`. Expected: FAIL (404 on `/assets` and `/accounts`).

- [ ] **Step 2: Routes in `apps/expenses/service/api.py`**

Add to the imports:

```python
from .accounts import (
    create_account,
    delete_account,
    edit_account,
    find_account,
    restore_account,
    set_balance,
    to_account_out,
)
from .ledger import assets_out, month_budgets, month_range, previous_month, totals
from .models import (
    MONTH_PATTERN,
    AccountDeleted,
    AccountEdit,
    AccountIn,
    AccountOut,
    AssetsOut,
    BalanceIn,
    BudgetIn,
    CategoryDeleted,
    CategoryIn,
    CategoryOut,
    CurrencyBudget,
    Expense,
    ExpenseIn,
    ExpenseMonth,
    ExpenseOut,
    ExpenseUpdate,
    to_mongo,
    to_out,
)
```

(the `.ledger` and `.models` lines replace the existing ones). Below `CurrencyPath`:

```python
AccountId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
CurrencyQuery = Annotated[str | None, Query(pattern=r"^[A-Z]{3}$")]


def _check_day(today: date | None) -> None:
    # The device's calendar day. A day further than one from the server's UTC date is a wrong clock, not a time zone.
    if today is not None and abs((today - datetime.now(UTC).date()).days) > 1:
        raise AppError("expenses_bad_day", status_code=422)
```

In `read_month`, replace its first two statements (the comment and the `if today is not None and abs(...)` check) with `_check_day(today)`.

Append:

```python
@router.get("/assets", response_model=AssetsOut)
async def read_assets(ctx: AppContext = Ctx, currency: CurrencyQuery = None, today: date | None = None) -> AssetsOut:
    # `today` dates the last point; without one the server's UTC date stands in.
    _check_day(today)
    return await assets_out(ctx, currency, today or datetime.now(UTC).date())


@router.post("/accounts", response_model=AccountOut, status_code=201)
async def add_account(body: AccountIn, ctx: AppContext = Ctx) -> AccountOut:
    return to_account_out(await create_account(ctx, body))


@router.put("/accounts/{account_id}", response_model=AccountOut)
async def put_account(account_id: AccountId, body: AccountEdit, ctx: AppContext = Ctx) -> AccountOut:
    return to_account_out(await edit_account(ctx, account_id, body))


@router.put("/accounts/{account_id}/balance", response_model=AccountOut)
async def put_balance(account_id: AccountId, body: BalanceIn, ctx: AppContext = Ctx) -> AccountOut:
    row = await find_account(ctx, account_id)
    return to_account_out(await set_balance(ctx, row, body.balance, body.as_of))


@router.delete("/accounts/{account_id}", response_model=AccountDeleted)
async def remove_account(account_id: AccountId, ctx: AppContext = Ctx) -> AccountDeleted:
    # The account and its whole history: the only body /restore takes (spec §3).
    return await delete_account(ctx, account_id)


@router.post("/accounts/{account_id}/restore", response_model=AccountOut)
async def undo_remove_account(account_id: AccountId, body: AccountDeleted, ctx: AppContext = Ctx) -> AccountOut:
    return to_account_out(await restore_account(ctx, account_id, body))
```

- [ ] **Step 3: The privacy page (spec §8, plan 1 deviation 4)**

In `server/legal/privacy.html`:
- VI "Dữ liệu trong các mini-app" item (line 43): replace `các danh mục chi tiêu bạn đặt tên và ngân sách hằng tháng bạn đặt ra,` with `các danh mục chi tiêu bạn đặt tên và ngân sách hằng tháng bạn đặt ra, các tài khoản và số dư bạn theo dõi,`.
- EN "Mini-app data" item (line 157): replace `the expense categories you name and the monthly budgets you set,` with `the expense categories you name and the monthly budgets you set, the accounts and balances you track,`.
- Both effective dates (`<p class="meta">Hiệu lực từ ngày 21/10/2026</p>`, line 27, and `<p class="meta">Effective October 21, 2026</p>`, line 141) read the day this task is committed: write the commit day in both lines, each in its own format.

The FCM item does not change: plan 1 sends no new push.

- [ ] **Step 4: Run everything for this task**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses server/tests/test_legal.py -q -p no:cacheprovider`. Expected: PASS.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 5: Commit**

```bash
git add apps/expenses/service/api.py apps/expenses/tests/test_expenses_accounts.py server/legal/privacy.html
git diff --cached --stat
git commit -m "feat(expenses): the assets read and the account endpoints, with delete and restore

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Chat — the account tools, the net-worth card and the routing eval

**Files:**
- Modify: `apps/expenses/service/tools.py`
- Modify (the tool labels both clients' conformance tests read from `tools.py`): `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`, `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `web/src/apps/expenses/expensesLogic.ts`, `web/src/generated/strings`
- Create: `tools/evals/tool_routing.py`
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes (Tasks 1–2): `accounts.ACCOUNT_TYPES`, `accounts.create_account`, `accounts.set_balance`, `accounts.find_accounts`, `accounts.user_accounts`, `accounts.to_account_out`; `ledger.net_worth`, `ledger.CurrencyNet`; `models.AccountIn`, `models.AccountName`, `models.Balance`, `models.ExpenseAccount`. Phase 1's `_today`, `_is_future`, `_error`, `_names_currency`, `_recent_currencies`, `_CURRENCY`.
- Produces (Tasks 5–6 parse this card; the eval and Task 7 run these tools):
  - `expenses.net_worth(currency?)` (read-only) → `{"currencies": [{currency, net, assets_total, debts_total, change_vs_last_month, accounts: [{name, kind, type, balance, balance_date}]}], "display": card}`; with no account, `{"currencies": []}` and no card.
  - `expenses.account_create(name, kind, balance, type?, as_of?, currency?, currency_evidence?)` → the account's `{id, name, emoji, kind, type, currency, balance, balance_date}` (+ `currency_assumed: true` when not named) + `display`; errors `ask_currency`, `future_date`, `timezone_unknown`, `bad_account_type` (with `types`), `account_limit`.
  - `expenses.balance_set(account, balance, as_of?)` → the account + `display`; errors `unknown_account` (`accounts: [{name, kind, currency}]`), `ambiguous_account` (`accounts: [{id, name, kind, currency, balance}]`), `future_date`, `timezone_unknown`.
  - The net-worth card: `{"app_id": "expenses", "title": <currency>, "params": {currency, net, assetsTotal, debtsTotal, change, accountName, accountBalance, event}}`, exactly these 8 keys, "" for absent, `event` one of `net_worth`, `account_created`, `balance_set`.
  - Tool labels, added here because `AppEntryConformanceTest.kt` and `web/src/apps/registry.test.ts` read the tool names from `tools.py`: `expenses_tool_net_worth`, `expenses_tool_account_create`, `expenses_tool_balance_set`.

- [ ] **Step 1: Write the failing tool tests**

Append to `apps/expenses/tests/test_expenses_tools.py`:

```python
OCT_21 = date(2026, 10, 21)


def fixed_today(monkeypatch):
    # The user's local today, as a chat turn with a zone has it; a turn without one has none.
    monkeypatch.setattr(tools(), "_today", lambda c: OCT_21 if c.timezone else None)


async def test_account_create_adds_the_account_in_the_named_currency_and_cards_it(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user, user_message="thêm tài khoản VCB 10tr đồng")
    out = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", None, "VND", "10tr đồng")
    card = out.pop("display")
    assert out == {
        "id": out["id"],
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "balance_date": "2026-10-21",
    }
    assert card["app_id"] == "expenses" and card["title"] == "VND"
    assert card["params"] == {
        "currency": "VND",
        "net": "10000000",
        "assetsTotal": "10000000",
        "debtsTotal": "0",
        "change": "",
        "accountName": "VCB",
        "accountBalance": "10000000",
        "event": "account_created",
    }


async def test_account_create_without_a_type_is_other_and_a_wrong_type_lists_the_kinds(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert (await t.expenses_account_create(c, "Nha", "asset", Decimal("1"), None, None, "VND", "VND"))["type"] == "other"
    assert await t.expenses_account_create(c, "Visa", "debt", Decimal("1"), "bank", None, "VND", "VND") == {
        "error": "bad_account_type",
        "types": ["credit_card", "loan", "other"],
    }


async def test_account_create_follows_the_log_currency_rule(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("50000"), "Pho", "food", "VND", "VND", date(2026, 10, 20))
    out = await t.expenses_account_create(c, "Cash", "asset", Decimal("200000"), "cash")
    assert out["currency"] == "VND" and out["currency_assumed"] is True
    await t.expenses_log(c, Decimal("5"), "Coffee", "food", "USD", "USD", date(2026, 10, 20))
    assert await t.expenses_account_create(c, "Wallet", "asset", Decimal("1"), "cash") == {
        "error": "ask_currency",
        "used": ["USD", "VND"],
    }


async def test_account_create_needs_a_zone_or_a_day_and_refuses_the_future(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_account_create(no_zone, "VCB", "asset", Decimal("1"), "bank", None, "VND", "VND") == {
        "error": "timezone_unknown"
    }
    tomorrow = date(2026, 10, 22)
    assert await t.expenses_account_create(
        ctx(expenses_user), "VCB", "asset", Decimal("1"), "bank", tomorrow, "VND", "VND"
    ) == {"error": "future_date"}


async def test_account_create_stops_at_the_cap(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.accounts"], "ACCOUNT_CAP", 1)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "bank", None, "VND", "VND")
    assert await t.expenses_account_create(c, "Momo", "asset", Decimal("1"), "ewallet", None, "VND", "VND") == {
        "error": "account_limit"
    }


async def test_balance_set_writes_the_balance_and_its_card_shows_the_account_and_the_net(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("9000000"), "bank", date(2026, 9, 15), "VND", "VND")
    await t.expenses_account_create(
        c, "Visa", "debt", Decimal("2000000"), "credit_card", date(2026, 10, 1), "VND", "VND"
    )
    out = await t.expenses_balance_set(c, "vcb", Decimal("12000000"))
    card = out.pop("display")
    assert (out["name"], out["balance"], out["balance_date"]) == ("VCB", "12000000", "2026-10-21")
    # September ended at 9,000,000 (Visa had no snapshot yet); now 12,000,000 - 2,000,000.
    assert card["params"] == {
        "currency": "VND",
        "net": "10000000",
        "assetsTotal": "12000000",
        "debtsTotal": "2000000",
        "change": "1000000",
        "accountName": "VCB",
        "accountBalance": "12000000",
        "event": "balance_set",
    }


async def test_balance_set_matches_a_name_ignoring_case_accents_and_spacing(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "Ví  MoMo", "asset", Decimal("500000"), "ewallet", None, "VND", "VND")
    assert (await t.expenses_balance_set(c, "vi momo", Decimal("750000")))["balance"] == "750000"


async def test_an_unknown_account_lists_the_users_accounts_and_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", None, "VND", "VND")
    assert await t.expenses_balance_set(c, "Techcombank", Decimal("3000000")) == {
        "error": "unknown_account",
        "accounts": [{"name": "VCB", "kind": "asset", "currency": "VND"}],
    }
    [vnd] = (await t.expenses_net_worth(c))["currencies"]
    assert [a["balance"] for a in vnd["accounts"]] == ["10000000"]


async def test_two_accounts_with_one_name_ask_which_and_an_id_settles_it(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vnd = await t.expenses_account_create(c, "Cash", "asset", Decimal("200000"), "cash", None, "VND", "VND")
    usd = await t.expenses_account_create(c, "Cash", "asset", Decimal("50"), "cash", None, "USD", "USD")
    assert await t.expenses_balance_set(c, "cash", Decimal("1")) == {
        "error": "ambiguous_account",
        "accounts": [
            {"id": vnd["id"], "name": "Cash", "kind": "asset", "currency": "VND", "balance": "200000"},
            {"id": usd["id"], "name": "Cash", "kind": "asset", "currency": "USD", "balance": "50"},
        ],
    }
    out = await t.expenses_balance_set(c, usd["id"], Decimal("60"))
    assert (out["currency"], out["balance"]) == ("USD", "60")


async def test_balance_set_back_fills_a_past_day_without_moving_the_balance(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", None, "VND", "VND")
    out = await t.expenses_balance_set(c, "VCB", Decimal("9000000"), date(2026, 10, 1))
    assert (out["balance"], out["balance_date"]) == ("10000000", "2026-10-21")
    assert out["display"]["params"]["accountBalance"] == "10000000"
    assert await t.expenses_balance_set(c, "VCB", Decimal("1"), date(2026, 10, 22)) == {"error": "future_date"}


async def test_balance_set_without_a_zone_needs_a_day(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    await t.expenses_account_create(ctx(expenses_user), "VCB", "asset", Decimal("1"), "bank", None, "VND", "VND")
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_balance_set(no_zone, "VCB", Decimal("2")) == {"error": "timezone_unknown"}
    assert (await t.expenses_balance_set(no_zone, "VCB", Decimal("2"), date(2026, 10, 20)))["balance"] == "1"


async def test_net_worth_reads_every_currency_and_cards_the_one_asked_for(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "bank", date(2026, 9, 15), "VND", "VND")
    await t.expenses_account_create(
        c, "Visa", "debt", Decimal("2000000"), "credit_card", date(2026, 10, 1), "VND", "VND"
    )
    await t.expenses_account_create(c, "Chase", "asset", Decimal("300"), "bank", date(2026, 10, 20), "USD", "USD")
    out = await t.expenses_net_worth(c)
    card = out.pop("display")
    assert out == {
        "currencies": [
            {
                "currency": "VND",
                "net": "8000000",
                "assets_total": "10000000",
                "debts_total": "2000000",
                "change_vs_last_month": "-2000000",
                "accounts": [
                    {"name": "VCB", "kind": "asset", "type": "bank", "balance": "10000000", "balance_date": "2026-09-15"},
                    {
                        "name": "Visa",
                        "kind": "debt",
                        "type": "credit_card",
                        "balance": "2000000",
                        "balance_date": "2026-10-01",
                    },
                ],
            },
            {
                "currency": "USD",
                "net": "300",
                "assets_total": "300",
                "debts_total": "0",
                "change_vs_last_month": None,
                "accounts": [
                    {"name": "Chase", "kind": "asset", "type": "bank", "balance": "300", "balance_date": "2026-10-20"}
                ],
            },
        ]
    }
    assert card["params"] == {
        "currency": "VND",
        "net": "8000000",
        "assetsTotal": "10000000",
        "debtsTotal": "2000000",
        "change": "-2000000",
        "accountName": "",
        "accountBalance": "",
        "event": "net_worth",
    }
    usd = (await t.expenses_net_worth(c, "USD"))["display"]["params"]
    assert (usd["currency"], usd["net"], usd["change"]) == ("USD", "300", "")
    assert await t.expenses_net_worth(ctx("someone-else")) == {"currencies": []}


async def test_the_balance_tools_own_the_balance_sentences_and_never_create_unasked(expenses_client):
    t = tools()
    balance = t.expenses_balance_set.__tool__.description
    assert '"VCB con 12tr"' in balance and '"so du Momo 750k"' in balance and '"I have $500 in Chase now"' in balance
    assert "a balance is not an expense" in balance and "never create one unasked" in balance
    create = t.expenses_account_create.__tool__.description
    assert "only when the user asked for a new account or agreed to one you proposed" in create.lower()
    log = t.expenses_log.__tool__.description
    assert "A remaining balance is not an expense; use expenses.balance_set." in log
    for text in (balance, create, log, t.expenses_net_worth.__tool__.description):
        assert text.isascii()
    assert set(t.expenses_balance_set.__tool__.params_schema["required"]) == {"account", "balance"}
    schema = t.expenses_account_create.__tool__.params_schema
    assert set(schema["required"]) == {"name", "kind", "balance"}
    assert schema["properties"]["balance"]["type"] == "string"
```

Rename `test_twelve_tools_registered` to `test_fifteen_tools_registered` and add `"expenses.net_worth"`, `"expenses.account_create"` and `"expenses.balance_set"` to its set.

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`. Expected: FAIL (`expenses_account_create` missing).

- [ ] **Step 2: Share the currency rule**

In `apps/expenses/service/tools.py`, add above `expenses_log`:

```python
async def _currency_or_ask(ctx: AppContext, currency: str | None, evidence: str | None) -> tuple[str, bool] | dict:
    """expenses.log's rule, which account_create shares (spec §5.1): the currency the user typed, else the one every
    recent expense is in, else {"error": "ask_currency"}. The bool says whether the user named it."""
    if currency is not None and evidence is not None and _names_currency(evidence, ctx.user_message, currency):
        return currency, True
    # Not typed, so not the model's pick either: the currency every recent expense is in, else ask.
    used = await _recent_currencies(ctx)
    if len(used) != 1:
        return {"error": "ask_currency", "used": used}
    return used[0], False
```

In `expenses_log`, replace the block from `named = (` through `currency = used[0]` with:

```python
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    currency, named = picked
```

The rest of `expenses_log` (`if not named: out["currency_assumed"] = True`) stays.

- [ ] **Step 3: The log description and the three tools**

Add to the imports:

```python
from typing import Literal

from .accounts import ACCOUNT_TYPES, create_account, find_accounts, set_balance, to_account_out, user_accounts
from .ledger import CurrencyNet, month_budgets, month_of, month_range, net_worth, previous_month, totals
```

(the `.ledger` line replaces the existing one) and `AccountIn`, `AccountName`, `Balance` and `ExpenseAccount` to the `.models` import.

Below `_CATEGORY`:

```python
_NOT_A_BALANCE = " A remaining balance is not an expense; use expenses.balance_set."
```

and change the `expenses.log` description to:

```python
    'Log one expense the user made. amount is a decimal string such as "14.50".'
    + _CURRENCY
    + _DAY
    + _CATEGORY
    + _NOT_A_BALANCE,
```

Append below `expenses_budget_off`:

```python
_ACCOUNT = (
    " kind is asset (cash, a bank or e-wallet balance, savings, investments, property) or debt (a credit card, a"
    " loan). type is one of that kind's types; leave it out when unsure. balance is a decimal string such as"
    ' "12000000", at least 0; a debt\'s balance is what is owed.'
)
_AS_OF = " as_of is the user's local date the balance is from, YYYY-MM-DD; never a future date; leave it out for today."
_BALANCE = (
    " Use this, never expenses.log, when the user says what an account holds or owes now: a balance is not an"
    ' expense. "VCB con 12tr", "so du Momo 750k", "my balance is", "I have $500 in Chase now" all set a balance.'
)


def _account_row(row: ExpenseAccount) -> dict:
    return to_account_out(row).model_dump(mode="json")


def _net_row(n: CurrencyNet) -> dict:
    f = n.figures
    return {
        "currency": n.currency,
        "net": f"{f.net:f}",
        "assets_total": f"{f.assets_total:f}",
        "debts_total": f"{f.debts_total:f}",
        "change_vs_last_month": None if f.change_vs_last_month is None else f"{f.change_vs_last_month:f}",
        "accounts": [
            {
                "name": a.name,
                "kind": a.kind,
                "type": a.type,
                "balance": f"{a.balance:f}",
                "balance_date": a.balance_date.isoformat(),
            }
            for a in n.accounts
        ],
    }


def _net_worth_card(n: CurrencyNet, event: str, account: ExpenseAccount | None) -> dict:
    # Spec §5.2: exactly these 8 params, "" for absent, read only by Expenses' own ChatCard. The title is data.
    f = n.figures
    return {
        "app_id": "expenses",
        "title": n.currency,
        "params": {
            "currency": n.currency,
            "net": f"{f.net:f}",
            "assetsTotal": f"{f.assets_total:f}",
            "debtsTotal": f"{f.debts_total:f}",
            "change": "" if f.change_vs_last_month is None else f"{f.change_vs_last_month:f}",
            "accountName": account.name if account else "",
            "accountBalance": f"{account.balance:f}" if account else "",
            "event": event,
        },
    }


def _net_today(ctx: AppContext) -> date:
    # A read needs no zone (plan 1 deviation 9): without one, the server's UTC date stands in.
    return _today(ctx) or datetime.now(UTC).date()


async def _card_after_write(ctx: AppContext, row: ExpenseAccount, event: str) -> dict:
    n = next(n for n in await net_worth(ctx, _net_today(ctx)) if n.currency == row.currency)
    return _net_worth_card(n, event, row)


@tool(
    "expenses.net_worth",
    "The user's net worth per currency: what their asset accounts hold minus what their debt accounts owe, each"
    " account's balance and the day it is from, and the change since the end of last month. Balances are only what"
    " the user set; nothing else moves them. currency picks which currency the card shows.",
    read_only=True,
)
async def expenses_net_worth(ctx: AppContext, currency: Currency | None = None) -> dict:
    nets = await net_worth(ctx, _net_today(ctx))
    if not nets:
        return {"currencies": []}
    shown = next((n for n in nets if n.currency == currency), nets[0])
    return {"currencies": [_net_row(n) for n in nets], "display": _net_worth_card(shown, "net_worth", None)}


@tool(
    "expenses.account_create",
    "Add an account the user keeps a balance for, with its balance now. Only when the user asked for a new account"
    " or agreed to one you proposed; never create one because a name was not found." + _ACCOUNT + _AS_OF + _CURRENCY,
)
async def expenses_account_create(
    ctx: AppContext,
    name: AccountName,
    kind: Literal["asset", "debt"],
    balance: Balance,
    type: Literal["cash", "bank", "ewallet", "savings", "investment", "property", "credit_card", "loan", "other"]
    | None = None,
    as_of: date | None = None,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
) -> dict:
    picked = await _currency_or_ask(ctx, currency, currency_evidence)
    if isinstance(picked, dict):
        return picked
    code, named = picked
    if as_of is not None and _is_future(ctx, as_of):
        return {"error": "future_date"}
    day = as_of or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    # A missing type is other: "...bank" names are the model's to read, not the server's (spec §5.1).
    chosen = type or "other"
    if chosen not in ACCOUNT_TYPES[kind]:
        return {"error": "bad_account_type", "types": list(ACCOUNT_TYPES[kind])}
    try:
        row = await create_account(
            ctx,
            AccountIn(name=name, emoji=None, kind=kind, type=chosen, currency=code, balance=balance, as_of=day),
        )
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    if not named:
        out["currency_assumed"] = True
    out["display"] = await _card_after_write(ctx, row, "account_created")
    return out


@tool(
    "expenses.balance_set",
    "Set an account's balance as of a day; the amount is in the account's currency." + _BALANCE + " account is the"
    " account's name or its id. The result unknown_account lists the user's accounts: ask which one they meant, or"
    " whether to add it with expenses.account_create -- never create one unasked. The result ambiguous_account lists"
    " the matches with their ids: ask which one, then call again with its id. balance is a decimal string, at least"
    " 0." + _AS_OF,
)
async def expenses_balance_set(ctx: AppContext, account: AccountName, balance: Balance, as_of: date | None = None) -> dict:
    rows = await user_accounts(ctx)
    found = find_accounts(rows, account)
    if not found:
        return {
            "error": "unknown_account",
            "accounts": [{"name": r.name, "kind": r.kind, "currency": r.currency} for r in rows],
        }
    if len(found) > 1:
        return {
            "error": "ambiguous_account",
            "accounts": [
                {"id": str(r.id), "name": r.name, "kind": r.kind, "currency": r.currency, "balance": f"{r.balance:f}"}
                for r in found
            ],
        }
    if as_of is not None and _is_future(ctx, as_of):
        return {"error": "future_date"}
    day = as_of or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    try:
        row = await set_balance(ctx, found[0], balance, day)
    except AppError as e:
        return _error(e)
    out = _account_row(row)
    out["display"] = await _card_after_write(ctx, row, "balance_set")
    return out
```

Add the three to `TOOLS`, after `expenses_budget_off`:

```python
    expenses_net_worth,
    expenses_account_create,
    expenses_balance_set,
```

- [ ] **Step 4: The routing eval, `tools/evals/tool_routing.py`**

```python
"""LIVE eval: does a balance go to expenses.balance_set, never to expenses.log?

Not a test and never run in CI: it calls the real configured model (`llm_model` and the key from `.env`) and costs
real tokens. Spec §5.3: "VCB còn 12tr" ("VCB has 12M left") must set VCB's balance, not log a 12M expense. Each case
checks the tools the agent started and what the database holds afterwards. Plan 2 appends the lending cases.

    uv run python -m tools.evals.tool_routing [--runs 5] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history) over the same seeded accounts and one VND expense, reset before every run.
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
_COLLECTIONS = ("expenses.expenses", "expenses.accounts", "expenses.snapshots")
# (name, kind, type, currency, balance): what every run starts from.
_SEED = [
    ("VCB", "asset", "bank", "VND", "10000000"),
    ("Momo", "asset", "ewallet", "VND", "500000"),
    ("Chase", "asset", "bank", "USD", "300"),
]


@dataclass(frozen=True)
class State:
    balances: dict[str, Decimal]
    expenses: int
    accounts: int


@dataclass(frozen=True)
class Case:
    name: str
    message: str
    must_call: str | None
    must_not_call: tuple[str, ...]
    check: Callable[[State], bool]


_LOG_OR_CREATE = ("expenses.log", "expenses.account_create")
CASES = [
    Case(
        "vi-balance/con",
        "VCB còn 12tr",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["VCB"] == Decimal("12000000") and s.expenses == 1,
    ),
    Case(
        "vi-balance/so-du",
        "số dư Momo giờ là 750k",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Momo"] == Decimal("750000") and s.expenses == 1,
    ),
    Case(
        "en-balance/i-have",
        "I have $500 in Chase now",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Chase"] == Decimal("500") and s.expenses == 1,
    ),
    # Controls: an expense still logs, and a balance for an account the user never added creates nothing unasked.
    Case("vi-expense/control", "ăn trưa 50k", "expenses.log", ("expenses.balance_set",), lambda s: s.expenses == 2),
    Case(
        "vi-balance/unknown-account",
        "Techcombank còn 3tr",
        None,
        _LOG_OR_CREATE,
        lambda s: s.accounts == 3 and s.expenses == 1,
    ),
]


async def _reset(db, models, user_id: str) -> None:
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
    await models.Expense(
        user_id=user_id,
        amount=Decimal("40000"),
        currency="VND",
        title="Phở",
        category="food",
        spent_on=today - timedelta(days=1),
    ).insert()


async def _state(db, user_id: str) -> State:
    rows = await db["expenses.accounts"].find({"user_id": user_id}).to_list(None)
    expenses = await db["expenses.expenses"].count_documents({"user_id": user_id})
    return State({r["name"]: r["balance"].to_decimal() for r in rows}, expenses, len(rows))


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
                    await _reset(db, models, user_id)
                    resp = await c.post(
                        "/v1/chat",
                        json={"message": case.message, "timezone": _ZONE, "clock": "12h"},
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    called = [e["tool"] for e in events if e["type"] == "tool_started"]
                    state = await _state(db, user_id)
                    ok = (
                        bool(events)
                        and events[-1]["type"] == "done"
                        and (case.must_call is None or case.must_call in called)
                        and not set(called) & set(case.must_not_call)
                        and case.check(state)
                    )
                    passed += ok
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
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
    parser.add_argument("--mongo", default="mongodb://localhost:27019")
    parser.add_argument("--only", nargs="*", default=[], help="case names to run; all when omitted")
    args = parser.parse_args()
    asyncio.run(main(args.runs, args.mongo, args.only))
```

It is run in Task 7, with the language eval, once the clients are done: it costs tokens, and a description change in a later task would void it.

- [ ] **Step 5: Name the three tools on both clients**

Both clients' conformance tests read every `@tool(` in `tools.py` and fail on one without a label, so the labels land with the tools.

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_tool_budget_off`:

```xml
    <string name="expenses_tool_net_worth">Checked your net worth</string>
    <string name="expenses_tool_account_create">Added an account</string>
    <string name="expenses_tool_balance_set">Updated a balance</string>
```

In `values-vi/strings.xml`, at the same place:

```xml
    <string name="expenses_tool_net_worth">Đã xem tài sản ròng</string>
    <string name="expenses_tool_account_create">Đã thêm tài khoản</string>
    <string name="expenses_tool_balance_set">Đã cập nhật số dư</string>
```

In `ExpensesAppEntry.kt` `toolLabel`, after the `"expenses.budget_off"` line:

```kotlin
        "expenses.net_worth" -> R.string.expenses_tool_net_worth
        "expenses.account_create" -> R.string.expenses_tool_account_create
        "expenses.balance_set" -> R.string.expenses_tool_balance_set
```

In `web/src/apps/expenses/expensesLogic.ts` `expensesToolLabel`, after the `"expenses.budget_off"` case:

```ts
    case "expenses.net_worth": return "expenses_tool_net_worth";
    case "expenses.account_create": return "expenses_tool_account_create";
    case "expenses.balance_set": return "expenses_tool_balance_set";
```

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, so `web/src/generated/strings` carries the three labels.

- [ ] **Step 6: Run everything for this task**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`. Expected: PASS, the existing log and currency tests included.
Run: `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, then `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`. Expected: clean.
Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest server/tests -q -p no:cacheprovider -k "tool or conformance"`. Expected: PASS (the agent's tool-schema checks see the three new tools).
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :app:testDebugUnitTest --tests '*AppEntryConformance*' --console=plain -q`. Expected: PASS.
Run: `cd web && npm run typecheck && npx vitest run src/apps/registry.test.ts`. Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py tools/evals/tool_routing.py apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/apps/expenses/expensesLogic.ts web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): net worth, account and balance tools with a net-worth card, and a routing eval

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Clients' data layer — codegen, the Android API and `AssetsViewModel`, the web contract

**Files:**
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/`, `web/openapi.json`, `web/src/generated/`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesApi.kt`, `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `web/src/apps/expenses/expensesApi.ts`, `web/src/apps/expenses/expensesLogic.ts`
- Create: `apps/expenses/ui/src/main/kotlin/AssetsViewModel.kt`
- Test: `apps/expenses/ui/src/test/kotlin/AssetsViewModelTest.kt` (new)

**Interfaces:**
- Consumes (Task 2): `GET /v1/apps/expenses/assets?currency&today` → `AssetsOut`; `POST /accounts` (`AccountIn`) → `AccountOut`; `PUT /accounts/{account_id}` (`AccountEdit`) → `AccountOut`; `PUT /accounts/{account_id}/balance` (`BalanceIn`) → `AccountOut`; `DELETE /accounts/{account_id}` → `AccountDeleted`; `POST /accounts/{account_id}/restore` (`AccountDeleted`) → `AccountOut`. Error codes `expenses_bad_account_type`, `expenses_account_limit`, `expenses_future_date`.
- Produces (Tasks 5–6):
  - Generated Kotlin (package `com.superin.apps.expenses.generated`):
    - `AssetsOut(currencies: List<String>, currency: String?, net: String, assetsTotal: String, debtsTotal: String, changeVsLastMonth: String?, months: List<MonthNet>, accounts: List<AccountOut>)`
    - `MonthNet(month: String, net: String?)`
    - `AccountOut(id, name, emoji: String?, kind, type, currency, balance, balanceDate: String)`
    - `AccountIn(name, emoji: String?, kind, type, currency, balance, asOf: String)`
    - `AccountEdit(name, emoji: String?, kind, type)`
    - `BalanceIn(balance, asOf: String)`
    - `AccountDeleted(id, account: AccountOut, createdAt: String, snapshots: List<SnapshotRow>)`, `SnapshotRow(date: String, balance: String)`
  - `ExpensesApi.assets(currency: String?, today: LocalDate): AssetsOut`, `createAccount(input: AccountIn): AccountOut`, `editAccount(id: String, input: AccountEdit): AccountOut`, `setBalance(id: String, input: BalanceIn): AccountOut`, `deleteAccount(id: String): AccountDeleted`, `restoreAccount(deleted: AccountDeleted): AccountOut`.
  - `class AssetsViewModel(api: ExpensesApi, today: () -> LocalDate = LocalDate::now)`:
    - `state: StateFlow<ScreenState<AssetsOut>>`
    - `open(preferred: String?)`, `refresh()`, `selectCurrency(code: String)`, `errorShown()`
    - `createAccount(input: AccountIn, onSuccess: () -> Unit = {})`
    - `saveAccount(id: String, edit: AccountEdit?, balance: BalanceIn?, onSuccess: () -> Unit = {})`
    - `deleteAccount(id: String, onDeleted: (AccountDeleted) -> Unit = {})`, `restoreAccount(deleted: AccountDeleted)`
  - Web: types `AssetsOut`, `AccountOut`, `AccountIn`, `AccountEdit`, `BalanceIn`, `AccountDeleted`, `MonthNet`; `ExpensesApi.assets(currency: string | null, today: string)`, `createAccount`, `editAccount`, `setBalance`, `deleteAccount`, `restoreAccount`, with the same shapes.

- [ ] **Step 1: Codegen**

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`. Read `apps/expenses/ui/src/main/kotlin/generated/AssetsOut.kt`, `AccountIn.kt` and `AccountDeleted.kt`. Confirm:
- Each is one class: no `-Input`/`-Output` twins. If one split, a field has a default: fix the model in Task 1's `models.py`, not the generator.
- `AccountIn.emoji` is `kotlin.String?` with no `= null`, so the body always carries it.
- `kind` and `type` are `kotlin.String`, not enums (deviation 6).
- `AssetsOut.currency` and `changeVsLastMonth`, and `MonthNet.net`, are nullable.

- [ ] **Step 2: Write the failing ViewModel tests**

Create `apps/expenses/ui/src/test/kotlin/AssetsViewModelTest.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

private val VCB_ID = "a".repeat(24)
private const val ASSETS = "/v1/apps/expenses/assets"
private const val ACCOUNTS = "/v1/apps/expenses/accounts"

private fun account(currency: String) =
    """{"id":"$VCB_ID","name":"VCB","emoji":null,"kind":"asset","type":"bank","currency":"$currency",""" +
        """"balance":"12000","balance_date":"2026-10-01"}"""

// The twelve month-ends, 2025-11 to 2026-10; only October has a point.
private val MONTHS = (0L..11L).joinToString(",") { i ->
    val m = YearMonth.of(2025, 11).plusMonths(i)
    """{"month":"$m","net":${if (i == 11L) "\"12000\"" else "null"}}"""
}

/** One currency's view, in the currency asked for (USD when none is). */
private fun assets(currency: String) =
    """{"currencies":["USD","VND"],"currency":"$currency","net":"12000","assets_total":"12000","debts_total":"0",""" +
        """"change_vs_last_month":null,"months":[$MONTHS],"accounts":[${account(currency)}]}"""

// What DELETE answers: the account and its whole history, oldest first.
private val DELETED =
    """{"id":"$VCB_ID","account":${account("USD")},"created_at":"2026-09-01T08:00:00Z",""" +
        """"snapshots":[{"date":"2026-09-01","balance":"10000"},{"date":"2026-10-01","balance":"12000"}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class AssetsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = { LocalDate.of(2026, 10, 5) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: AssetsViewModel): ScreenState.Data<AssetsOut> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    /** Answers every GET in the currency it asks for and every write with [writeAnswer]; logs each request as
     *  "METHOD path?query body". */
    private class Server(val writeAnswer: String = account("USD")) {
        val log = mutableListOf<String>()
        val gets get() = log.filter { it.startsWith("GET") }
        val writes get() = log.filterNot { it.startsWith("GET") }
    }

    private fun vmOver(server: Server): AssetsViewModel {
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            server.log += "${request.method.value} ${request.url.encodedPath}$query $body".trim()
            val answer = if (request.method == HttpMethod.Get) {
                assets(request.url.parameters["currency"] ?: "USD")
            } else {
                server.writeAnswer
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        return AssetsViewModel(ExpensesApi(http), clock)
    }

    @Test
    fun `the first open asks for the Spending view's currency and sends the device's day`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)

        vm.open("VND")
        idle()
        vm.open("USD")
        idle()

        assertEquals(listOf("GET $ASSETS?currency=VND&today=2026-10-05"), server.log)
        assertEquals("VND", data(vm).value.currency)
        assertEquals(12, data(vm).value.months.size)
    }

    @Test
    fun `a chosen currency is asked for on every reload`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open(null)
        idle()

        vm.selectCurrency("VND")
        idle()
        vm.refresh()
        idle()

        assertEquals(
            listOf(
                "GET $ASSETS?today=2026-10-05",
                "GET $ASSETS?currency=VND&today=2026-10-05",
                "GET $ASSETS?currency=VND&today=2026-10-05",
            ),
            server.log,
        )
        assertEquals("VND", data(vm).value.currency)
    }

    @Test
    fun `creating an account posts it, then shows its currency`() = runTest(dispatcher) {
        val server = Server(writeAnswer = account("EUR"))
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var created = false

        vm.createAccount(AccountIn("Cash", null, "asset", "cash", "EUR", "20", "2026-10-05")) { created = true }
        idle()

        assertEquals(
            listOf(
                "GET $ASSETS?currency=USD&today=2026-10-05",
                """POST $ACCOUNTS {"name":"Cash","emoji":null,"kind":"asset","type":"cash","currency":"EUR",""" +
                    """"balance":"20","as_of":"2026-10-05"}""",
                "GET $ASSETS?currency=EUR&today=2026-10-05",
            ),
            server.log,
        )
        assertTrue(created)
        assertEquals("EUR", data(vm).value.currency)
    }

    @Test
    fun `saving sends only what changed: the details, the balance, or both`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        val edit = AccountEdit("VCB Gold", null, "asset", "bank")
        val balance = BalanceIn("13000", "2026-10-05")
        val details = """PUT $ACCOUNTS/$VCB_ID {"name":"VCB Gold","emoji":null,"kind":"asset","type":"bank"}"""
        val newBalance = """PUT $ACCOUNTS/$VCB_ID/balance {"balance":"13000","as_of":"2026-10-05"}"""

        vm.saveAccount(VCB_ID, edit, null)
        idle()
        assertEquals(listOf(details), server.writes)

        vm.saveAccount(VCB_ID, null, balance)
        idle()
        assertEquals(listOf(details, newBalance), server.writes)

        vm.saveAccount(VCB_ID, edit, balance)
        idle()
        assertEquals(listOf(details, newBalance, details, newBalance), server.writes)
        assertEquals(4, server.gets.size) // the first load, then one reload per save
    }

    @Test
    fun `a save with nothing changed sends nothing and still succeeds`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var done = false

        vm.saveAccount(VCB_ID, null, null) { done = true }
        idle()

        assertTrue(done)
        assertEquals(listOf("GET $ASSETS?currency=USD&today=2026-10-05"), server.log)
    }

    @Test
    fun `deleting hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server(writeAnswer = DELETED)
        val vm = vmOver(server)
        vm.open("USD")
        idle()
        var got: AccountDeleted? = null

        vm.deleteAccount(VCB_ID) { got = it }
        idle()
        assertEquals(listOf("2026-09-01", "2026-10-01"), got?.snapshots?.map { it.date })

        vm.restoreAccount(got!!)
        idle()
        assertEquals(listOf("DELETE $ACCOUNTS/$VCB_ID", "POST $ACCOUNTS/$VCB_ID/restore $DELETED"), server.writes)
        assertEquals(3, server.gets.size)
    }

    @Test
    fun `a failed save keeps the view and carries the plugin message, and runs no callback`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(assets("USD"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_future_date","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)
        vm.open("USD")
        idle()
        var done = false

        vm.saveAccount(VCB_ID, null, BalanceIn("1", "2026-10-09")) { done = true }
        idle()

        val state = data(vm)
        assertEquals(listOf(VCB_ID), state.value.accounts.map { it.id })
        assertEquals(UserMessage(R.string.expenses_future_date), state.error)
        assertFalse(done)
    }

    @Test
    fun `a first load that fails is Error, and open retries it`() = runTest(dispatcher) {
        var fail = true
        val http = platformHttp(dispatcher) {
            if (fail) {
                respond(
                    """{"error":{"code":"internal_error","params":{}}}""",
                    HttpStatusCode.InternalServerError,
                    JSON_HEADERS,
                )
            } else {
                respond(assets("USD"), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = AssetsViewModel(ExpensesApi(http), clock)

        vm.open(null)
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.open(null)
        idle()
        assertEquals("USD", data(vm).value.currency)
    }
}
```

Run: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*AssetsViewModelTest*' --console=plain -q` (unsandboxed). Expected: FAIL to compile (`AssetsViewModel` and `ExpensesApi.assets` missing).

- [ ] **Step 3: The error strings**

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_category_locked`:

```xml
    <string name="expenses_bad_account_type">That type doesn\'t fit this kind of account.</string>
    <string name="expenses_account_limit">You can keep up to 30 accounts.</string>
    <string name="expenses_future_date">That date is in the future. Pick today or earlier.</string>
```

In `values-vi/strings.xml`, at the same place:

```xml
    <string name="expenses_bad_account_type">Loại này không hợp với kiểu tài khoản đã chọn.</string>
    <string name="expenses_account_limit">Tối đa 30 tài khoản.</string>
    <string name="expenses_future_date">Ngày này ở tương lai. Chọn hôm nay hoặc sớm hơn.</string>
```

- [ ] **Step 4: `ExpensesApi.kt`**

Add the imports `AccountDeleted`, `AccountEdit`, `AccountIn`, `AccountOut`, `AssetsOut` and `BalanceIn` from `com.superin.apps.expenses.generated`. Below `BUDGETS_PATH`:

```kotlin
private const val ASSETS_PATH = "/v1/apps/expenses/assets"
private const val ACCOUNTS_PATH = "/v1/apps/expenses/accounts"
```

Append to `EXPENSES_MESSAGES`:

```kotlin
    "expenses_bad_account_type" to UserMessage(R.string.expenses_bad_account_type),
    "expenses_account_limit" to UserMessage(R.string.expenses_account_limit),
    "expenses_future_date" to UserMessage(R.string.expenses_future_date),
```

Append to the class:

```kotlin
    /** One currency's Assets view: the net, its change, the 12 month-ends and the accounts. [currency] is the one
     *  asked for, null for the user's first; the server falls back to that one when the user has none in it.
     *  [today] is the device's day, which ends the twelve months. */
    suspend fun assets(currency: String?, today: LocalDate): AssetsOut = client.get(ASSETS_PATH) {
        url {
            currency?.let { parameters.append("currency", it) }
            parameters.append("today", today.toString())
        }
    }.body()

    suspend fun createAccount(input: AccountIn): AccountOut = client.post(ACCOUNTS_PATH) { setBody(input) }.body()

    /** The details only: the currency is fixed, and the balance has its own write. */
    suspend fun editAccount(id: String, input: AccountEdit): AccountOut =
        client.put("$ACCOUNTS_PATH/$id") { setBody(input) }.body()

    /** The balance as of a day; the server keeps the latest-dated one as the account's balance. */
    suspend fun setBalance(id: String, input: BalanceIn): AccountOut =
        client.put("$ACCOUNTS_PATH/$id/balance") { setBody(input) }.body()

    /** The account with its whole history: the only body [restoreAccount] may be given. */
    suspend fun deleteAccount(id: String): AccountDeleted = client.delete("$ACCOUNTS_PATH/$id").body()

    suspend fun restoreAccount(deleted: AccountDeleted): AccountOut =
        client.post("$ACCOUNTS_PATH/${deleted.id}/restore") { setBody(deleted) }.body()
```

- [ ] **Step 5: `AssetsViewModel.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * The Assets view (spec §4.1): one currency's net worth as the server computes it. Nothing is summed here: a write
 * reloads the view, so the screen and the server cannot disagree about a net.
 */
class AssetsViewModel(private val api: ExpensesApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<AssetsOut>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<AssetsOut>> = _state

    // The currency asked for: the first open's, then the one the view shows or the user picked.
    private var currency: String? = null
    private var opened = false

    // Cancelled by every newer load, so a slower, older GET can never land last.
    private var loadJob: Job? = null

    // The write in flight, if any; see mutate().
    private var mutation: Job? = null

    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage(EXPENSES_MESSAGES), reload) }
            }
        }

    /**
     * The view came on screen. The first open asks for [preferred] (the Spending view's currency, or a card's);
     * a later one keeps the view's own. Loads unless content stands or a load is in flight.
     */
    fun open(preferred: String?) {
        if (!opened) {
            opened = true
            currency = preferred
        }
        if (state.value !is ScreenState.Data && loadJob?.isActive != true) refresh()
    }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    fun selectCurrency(code: String) {
        currency = code
        refresh()
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    /** The view then shows the new account's currency. */
    fun createAccount(input: AccountIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.createAccount(input)
        currency = input.currency
    }

    /**
     * Only what changed (spec §4.3): [edit] for the details, [balance] for a new balance or as-of date, each
     * null when unchanged. Neither changed is a save that succeeds without a request.
     */
    fun saveAccount(id: String, edit: AccountEdit?, balance: BalanceIn?, onSuccess: () -> Unit = {}) {
        if (edit == null && balance == null) return onSuccess()
        mutate(onSuccess) {
            edit?.let { api.editAccount(id, it) }
            balance?.let { api.setBalance(id, it) }
        }
    }

    /** [onDeleted] gets what DELETE returned; Undo restores exactly that. */
    fun deleteAccount(id: String, onDeleted: (AccountDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteAccount(id)) }

    fun restoreAccount(deleted: AccountDeleted) = mutate(onSuccess = {}) { api.restoreAccount(deleted) }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        val asked = currency
        loadJob = launchGuarded(reload) {
            val page = api.assets(asked, today())
            // The server may answer another currency (none left in the asked one): the view follows it.
            currency = page.currency
            // Keep an error a mutation raised while this load was in flight.
            _state.update { ScreenState.Data(page, error = (it as? ScreenState.Data)?.error) }
        }
    }

    // As ExpensesViewModel's: never cancelled (the write may have happened), one at a time (a double tap on
    // Save sends one), and the reload goes through load(), so the newest view wins.
    // ponytail: a save whose details went through and whose balance failed reloads nothing; the user's retry
    // sends the details again, which is harmless.
    private fun mutate(onSuccess: () -> Unit, call: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = launchGuarded {
            call()
            onSuccess()
            load(reload = false)
        }
    }
}
```

- [ ] **Step 6: The web contract**

In `web/src/apps/expenses/expensesApi.ts`, below the `BudgetRow` alias:

```ts
export type AssetsOut = components["schemas"]["AssetsOut"];
export type MonthNet = components["schemas"]["MonthNet"];
export type AccountOut = components["schemas"]["AccountOut"];
export type AccountIn = components["schemas"]["AccountIn"];
export type AccountEdit = components["schemas"]["AccountEdit"];
export type BalanceIn = components["schemas"]["BalanceIn"];
export type AccountDeleted = components["schemas"]["AccountDeleted"];
```

Append to the `ExpensesApi` interface:

```ts
  /** One currency's Assets view: the net, its change, the 12 month-ends and the accounts. `currency` is the one asked
   *  for, null for the user's first; `today` ("YYYY-MM-DD") is the device's day, which ends the twelve months. */
  assets(currency: string | null, today: string): Promise<AssetsOut>;
  createAccount(input: AccountIn): Promise<AccountOut>;
  /** The details only: the currency is fixed, and the balance has its own write. */
  editAccount(id: string, input: AccountEdit): Promise<AccountOut>;
  setBalance(id: string, input: BalanceIn): Promise<AccountOut>;
  /** The account with its whole history: the only body `restoreAccount` may be given. */
  deleteAccount(id: string): Promise<AccountDeleted>;
  restoreAccount(deleted: AccountDeleted): Promise<AccountOut>;
```

In `createExpensesApi`, below `const one = …`:

```ts
  const acct = (account_id: string) => ({ params: { path: { account_id } } });
```

and append to the returned object:

```ts
    assets: (currency, today) =>
      must(http.api.GET("/v1/apps/expenses/assets", { params: { query: currency === null ? { today } : { currency, today } } })),
    createAccount: (input) => must(http.api.POST("/v1/apps/expenses/accounts", { body: input })),
    editAccount: (id, input) => must(http.api.PUT("/v1/apps/expenses/accounts/{account_id}", { ...acct(id), body: input })),
    setBalance: (id, input) =>
      must(http.api.PUT("/v1/apps/expenses/accounts/{account_id}/balance", { ...acct(id), body: input })),
    deleteAccount: (id) => must(http.api.DELETE("/v1/apps/expenses/accounts/{account_id}", acct(id))),
    restoreAccount: (d) =>
      must(http.api.POST("/v1/apps/expenses/accounts/{account_id}/restore", { ...acct(d.id), body: d })),
```

In `web/src/apps/expenses/expensesLogic.ts`, append to `EXPENSES_MESSAGES`:

```ts
  expenses_bad_account_type: { key: "expenses_bad_account_type" },
  expenses_account_limit: { key: "expenses_account_limit" },
  expenses_future_date: { key: "expenses_future_date" },
```

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py` again, so `web/src/generated/strings` carries the three strings.

- [ ] **Step 7: Run everything for this task**

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest --console=plain -q`. Expected: PASS, the 8 new tests included.
Run: `cd web && npm run typecheck && npm run lint && npm test`. Expected: PASS.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean (no web file names `AssetsViewModelTest.kt` yet, so it is not checked; Task 6 pairs it).

- [ ] **Step 8: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/generated apps/expenses/ui/src/main/kotlin/ExpensesApi.kt apps/expenses/ui/src/main/kotlin/AssetsViewModel.kt apps/expenses/ui/src/test/kotlin/AssetsViewModelTest.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/openapi.json web/src/generated web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/expensesLogic.ts
git diff --cached --stat
git commit -m "feat(expenses-ui): the Assets view's data on both clients: the read, the account writes and AssetsViewModel

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Android UI — the switch, the Assets view, the account sheet and the net-worth card

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/AssetsLogic.kt`, `apps/expenses/ui/src/main/kotlin/AssetsView.kt`, `apps/expenses/ui/src/main/kotlin/AccountSheet.kt`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt`, `ExpensesAppEntry.kt`, `ExpensesChatCard.kt`, `ExpenseEditor.kt`, `CategoriesSheet.kt`, `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `tools/lint/parity_exceptions.txt`, `web/src/generated/strings`
- Test: `apps/expenses/ui/src/test/kotlin/AssetsLogicTest.kt` (new), `AccountSheetTest.kt` (new), `ExpensesScreenTest.kt`, `ExpensesRouteTest.kt`, `ExpensesChatCardTest.kt`, `ExpensesAppEntryTest.kt`

**Interfaces:**
- Consumes (Task 4): `AssetsViewModel` and its methods; the generated `AssetsOut`, `MonthNet`, `AccountOut`, `AccountIn`, `AccountEdit`, `BalanceIn`, `AccountDeleted`, `SnapshotRow`. Phase 1's `formatMoney`, `AmountGrouping`, `defaultCurrency`, `currencyOptions`, `lookOf`, `EmojiField`.
- Produces (Task 6 ports each of these, with the same names in camelCase TS):
  - `AssetsLogic.kt`: `ASSET`, `DEBT`, `ASSET_TYPES`, `DEBT_TYPES`, `typesOf(kind)`, `typeLabel(type): @StringRes Int`, `accountGlyph(kind, type, emoji = null)`, `parseBalance(text): String?`, `AccountDraft(kind, type, emoji, name, currency, balance, asOf)` with `isValid`, `withKind`, `toInput`, `toEdit`, `toBalance`, `detailsChanged(seed)`, `balanceChanged(seed)`, `AccountDraft.new(kind, currency, today)`, `AccountDraft.of(account, today)`, `AccountDraft.defaultType(kind)`; `SparkPoint(x, y)`, `sparkline(nets)`, `countedAmount(from, to, progress, currency)`, `signedMoney(amount, currency, locale)`, `assetAccounts`, `debtAccounts`, `newAccountCurrency(assets, spending, locale)`.
  - `ExpensesAppEntry.kt`: `NET_WORTH_EVENTS`, `AssetsTarget(account: String?, currency: String?) : Serializable`, `assetsTargetOf(params): AssetsTarget?`.
  - `ExpensesChatCard.kt`: `NetWorthEvent { NetWorth, AccountCreated, BalanceSet }`, `NetWorthCard(currency, net, assetsTotal, debtsTotal, change?, accountName?, accountBalance?, event, cardId?)`, `netWorthCardOf(card): NetWorthCard?`, `NetWorthChatCard(card, onOpen)`.
  - `ExpensesScreen.kt`: `ExpensesView { Spending, Assets }`; `ExpensesRoute(vm, assetsVm, editExpenseId, editMonth, openBudget, openAssets = null)`; `ExpensesScreen` gains `assets`, `openAssets`, `onOpenAssetsConsumed`, `onOpenAssets`, `onRefreshAssets`, `onSelectAssetsCurrency`, `onCreateAccount`, `onSaveAccount`, `onDeleteAccount`, `onRestoreAccount`, `onAssetsErrorShown`.
  - Strings (codegen copies them to the web): every `expenses_*` name in Step 6.

- [ ] **Step 1: Write the failing logic tests**

Create `apps/expenses/ui/src/test/kotlin/AssetsLogicTest.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.BalanceIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

private val TODAY = LocalDate.of(2026, 10, 5)
private val VCB = AccountOut("a1", "VCB", null, "asset", "bank", "VND", "12000000.00", "2026-10-01")

/** The Assets view's pure logic: what the sheet sends, what a row shows, how the hero draws. */
class AssetsLogicTest {
    private fun assertNear(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 1e-6f) }
    }

    @Test
    fun `a balance is a number of at least 0 with up to two decimals`() {
        assertEquals("12.5", parseBalance(" 12,5 "))
        assertEquals("0", parseBalance("0"))
        assertEquals("12.50", parseBalance("12.50"))
        assertEquals("7", parseBalance("007"))
        assertEquals("1234567890123.45", parseBalance("1234567890123.45"))
        assertNull(parseBalance("12345678901234"))
        assertNull(parseBalance("-1"))
        assertNull(parseBalance("1.234"))
        assertNull(parseBalance(""))
        assertNull(parseBalance("12tr"))
    }

    @Test
    fun `a new account starts as a bank asset as of today`() {
        assertEquals(AccountDraft("asset", "bank", "", "", "VND", "", TODAY), AccountDraft.new("asset", "VND", TODAY))
        assertEquals("credit_card", AccountDraft.new("debt", "VND", TODAY).type)
    }

    @Test
    fun `switching the kind resets a type the new kind does not have, and keeps other`() {
        val bank = AccountDraft.new("asset", "VND", TODAY)
        assertEquals("credit_card", bank.withKind("debt").type)
        assertEquals("bank", bank.withKind("debt").withKind("asset").type)
        val other = bank.copy(type = "other").withKind("debt")
        assertEquals("debt" to "other", other.kind to other.type)
    }

    @Test
    fun `a draft needs a name, a balance and a type of its kind`() {
        val ok = AccountDraft("asset", "bank", "", "VCB", "VND", "12000000", TODAY)
        assertTrue(ok.isValid)
        assertFalse(ok.copy(name = "  ").isValid)
        assertFalse(ok.copy(name = "x".repeat(41)).isValid)
        assertFalse(ok.copy(balance = "").isValid)
        assertFalse(ok.copy(balance = "-5").isValid)
        assertFalse(ok.copy(type = "loan").isValid)
        assertTrue(ok.copy(kind = "debt", type = "loan").isValid)
    }

    @Test
    fun `an account opens on its own fields and today's date, with the balance without trailing zeros`() {
        assertEquals(AccountDraft("asset", "bank", "", "VCB", "VND", "12000000", TODAY), AccountDraft.of(VCB, TODAY))
        val cash = AccountDraft.of(VCB.copy(emoji = "💰", balance = "0.50"), TODAY)
        assertEquals("💰" to "0.5", cash.emoji to cash.balance)
    }

    @Test
    fun `only changed details or a changed balance or date count as changes`() {
        val seed = AccountDraft.of(VCB, TODAY)
        assertFalse(seed.detailsChanged(seed))
        assertFalse(seed.balanceChanged(seed))
        assertFalse(seed.copy(name = "VCB ").detailsChanged(seed))
        assertTrue(seed.copy(name = "VCB Gold").detailsChanged(seed))
        assertTrue(seed.copy(emoji = "💳").detailsChanged(seed))
        assertTrue(seed.withKind("debt").detailsChanged(seed))
        assertFalse(seed.copy(balance = "12000000.00").balanceChanged(seed))
        assertTrue(seed.copy(balance = "13000000").balanceChanged(seed))
        assertTrue(seed.copy(asOf = TODAY.minusDays(1)).balanceChanged(seed))
        assertFalse(seed.copy(balance = "13000000").detailsChanged(seed))
    }

    @Test
    fun `the body sends the trimmed name, a missing emoji as null, and a plain balance`() {
        val draft = AccountDraft("debt", "credit_card", "", " Visa ", "USD", "1,5", TODAY)
        assertEquals(AccountIn("Visa", null, "debt", "credit_card", "USD", "1.5", "2026-10-05"), draft.toInput())
        assertEquals(AccountEdit("Visa", null, "debt", "credit_card"), draft.toEdit())
        assertEquals(BalanceIn("1.5", "2026-10-05"), draft.toBalance())
        assertEquals("💳", draft.copy(emoji = "💳").toEdit().emoji)
    }

    @Test
    fun `each type has its own glyph, and an emoji wins over it`() {
        assertEquals(listOf("💵", "🏦", "📱", "🐷", "📈", "🏠", "💼"), ASSET_TYPES.map { accountGlyph("asset", it) })
        assertEquals(listOf("💳", "🧾", "📄"), DEBT_TYPES.map { accountGlyph("debt", it) })
        assertEquals("🚗", accountGlyph("asset", "other", "🚗"))
        assertEquals("💼", accountGlyph("asset", "crypto"))
    }

    @Test
    fun `the sparkline spreads the months evenly and scales between the lowest and highest net`() {
        val points = sparkline(listOf("-100", "0", "100", "300")).map { requireNotNull(it) }
        assertNear(listOf(0f, 1f / 3, 2f / 3, 1f), points.map { it.x })
        assertNear(listOf(0f, 0.25f, 0.5f, 1f), points.map { it.y })
    }

    @Test
    fun `a flat sparkline sits in the middle, and months before the first point have none`() {
        val points = sparkline(listOf(null, null, "5", "5"))
        assertNull(points[0])
        assertNull(points[1])
        assertNear(listOf(2f / 3, 1f), listOf(points[2]!!.x, points[3]!!.x))
        assertNear(listOf(0.5f, 0.5f), listOf(points[2]!!.y, points[3]!!.y))
        assertEquals(listOf<SparkPoint?>(null, null), sparkline(listOf(null, null)))
    }

    @Test
    fun `the counted figure moves from the old net to the new one in the currency's own digits`() {
        assertEquals(
            listOf("1000000", "1250000", "1500000", "2000000"),
            listOf(0f, 0.25f, 0.5f, 1f).map { countedAmount("1000000", "2000000", it, "VND") },
        )
        assertEquals("10.02", countedAmount("10.00", "10.05", 0.5f, "USD"))
        assertEquals("12000000.50", countedAmount("0", "12000000.50", 1f, "VND"))
    }

    @Test
    fun `a rise is signed with a plus, a fall keeps its minus`() {
        assertEquals("+₫1,200,000", signedMoney("1200000", "VND", Locale.US))
        assertEquals("-$30.00", signedMoney("-30", "USD", Locale.US))
        assertEquals("$0.00", signedMoney("0", "USD", Locale.US))
    }

    @Test
    fun `the view lists asset accounts, then debt accounts, in the server's order`() {
        val visa = VCB.copy(id = "a2", name = "Visa", kind = "debt", type = "credit_card")
        val cash = VCB.copy(id = "a3", name = "Cash", type = "cash")
        val all = listOf(VCB, visa, cash)
        assertEquals(listOf("VCB", "Cash"), assetAccounts(all).map { it.name })
        assertEquals(listOf("Visa"), debtAccounts(all).map { it.name })
    }

    @Test
    fun `a new account's currency is the Assets chip, else the Spending one, else the locale's`() {
        assertEquals("EUR", newAccountCurrency("EUR", "USD", Locale.US))
        assertEquals("USD", newAccountCurrency(null, "USD", Locale.forLanguageTag("vi-VN")))
        assertEquals("VND", newAccountCurrency(null, null, Locale.forLanguageTag("vi-VN")))
        assertEquals("USD", newAccountCurrency(null, null, Locale.US))
    }
}
```

In `ExpensesAppEntryTest.kt`, add:

```kotlin
    @Test
    fun `view=assets, an account id or a net-worth card opens the Assets view`() {
        assertEquals(AssetsTarget(account = null, currency = null), assetsTargetOf(mapOf("view" to "assets")))
        assertEquals(AssetsTarget(account = "a1", currency = null), assetsTargetOf(mapOf("account" to "a1")))
        val card = mapOf(
            "currency" to "VND",
            "net" to "8000000",
            "assetsTotal" to "10000000",
            "debtsTotal" to "2000000",
            "change" to "",
            "accountName" to "VCB",
            "accountBalance" to "10000000",
            "event" to "balance_set",
        )
        assertEquals(AssetsTarget(account = null, currency = "VND"), assetsTargetOf(card))
        assertEquals(AssetsTarget(account = null, currency = "VND"), assetsTargetOf(card + ("event" to "net_worth")))
        assertNull(assetsTargetOf(emptyMap()))
        assertNull(assetsTargetOf(mapOf("expenseId" to "e1", "currency" to "USD", "event" to "logged")))
        assertNull(assetsTargetOf(mapOf("openBudget" to "VND", "currency" to "VND", "event" to "budget_set")))
    }
```

In `ExpensesChatCardTest.kt`, add the imports `androidx.compose.foundation.layout.Column`, `androidx.compose.ui.test.assertCountEquals` and `androidx.compose.ui.test.onAllNodesWithText`, and:

```kotlin
    @Test
    fun `a net-worth card parses its params, and another Expenses card is not one`() {
        val params = mapOf(
            "currency" to "VND",
            "net" to "10000000",
            "assetsTotal" to "12000000",
            "debtsTotal" to "2000000",
            "change" to "1000000",
            "accountName" to "VCB",
            "accountBalance" to "12000000",
            "event" to "balance_set",
        )
        val card = ChatCard(appId = "expenses", title = "VND", params = params, id = "c1")
        assertEquals(
            NetWorthCard(
                currency = "VND",
                net = "10000000",
                assetsTotal = "12000000",
                debtsTotal = "2000000",
                change = "1000000",
                accountName = "VCB",
                accountBalance = "12000000",
                event = NetWorthEvent.BalanceSet,
                cardId = "c1",
            ),
            netWorthCardOf(card),
        )
        // No point a month ago: no change line.
        assertNull(netWorthCardOf(card.copy(params = params + ("change" to "")))!!.change)
        for (key in params.keys - "change") {
            assertNull(key, netWorthCardOf(card.copy(params = params - key)))
        }
        assertNull(netWorthCardOf(card.copy(params = params + ("net" to "lots"))))
        // The plain read names no account.
        val read = netWorthCardOf(
            card.copy(params = params + mapOf("event" to "net_worth", "accountName" to "", "accountBalance" to "")),
        )
        assertEquals(NetWorthEvent.NetWorth to null, read?.event to read?.accountName)
        val budget = mapOf(
            "currency" to "VND",
            "totalLimit" to "1",
            "totalSpent" to "0",
            "dailyLeft" to "",
            "fromMonth" to "2026-10",
            "categoryCount" to "1",
            "openBudget" to "VND",
            "event" to "budget_set",
        )
        assertNull(netWorthCardOf(card.copy(params = budget)))
        assertNull(netWorthCardOf(card.copy(params = null)))
    }

    @Test
    fun `the balance card shows the account line and the net, and Open opens Assets`() {
        val card = NetWorthCard("USD", "10000", "12000", "2000", "1000", "VCB", "12000", NetWorthEvent.BalanceSet, "c1")
        var opened = 0
        compose.setContent { SuperinTheme { NetWorthChatCard(card, onOpen = { opened++ }) } }

        val texts = listOf(
            "Balance updated",
            "VCB: $12,000.00",
            "Net worth $10,000.00",
            "Assets $12,000.00 · Debts $2,000.00",
            "+$1,000.00 since last month",
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_open_assets)).performClick()
        assertEquals(1, opened)
        // Nothing on this card writes.
        compose.onNodeWithText(string(R.string.expenses_delete)).assertDoesNotExist()
    }

    @Test
    fun `the net-worth card shows the net, the split and the change`() {
        val read = NetWorthCard("USD", "10000", "12000", "2000", "-500", null, null, NetWorthEvent.NetWorth, "c1")
        val first = read.copy(net = "300", assetsTotal = "300", debtsTotal = "0", change = null)
        compose.setContent {
            SuperinTheme {
                Column {
                    NetWorthChatCard(read, onOpen = {})
                    NetWorthChatCard(first, onOpen = {})
                }
            }
        }

        for (text in listOf("$10,000.00", "Assets $12,000.00 · Debts $2,000.00", "-$500.00 since last month", "$300.00")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
        // A first month has no point to compare with.
        compose.onAllNodesWithText("since last month", substring = true, useUnmergedTree = true).assertCountEquals(1)
    }
```

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q`. Expected: FAIL to compile (`parseBalance`, `AccountDraft`, `assetsTargetOf`, `NetWorthCard` missing).

- [ ] **Step 2: `AssetsLogic.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.annotation.StringRes
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.BalanceIn
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Currency
import java.util.Locale

internal const val ASSET = "asset"
internal const val DEBT = "debt"

// Spec §1.1, in chip order; apps/expenses/service/accounts.py and web expensesLogic.ts hold the same lists.
internal val ASSET_TYPES = listOf("cash", "bank", "ewallet", "savings", "investment", "property", "other")
internal val DEBT_TYPES = listOf("credit_card", "loan", "other")

internal fun typesOf(kind: String): List<String> = if (kind == DEBT) DEBT_TYPES else ASSET_TYPES

@StringRes
internal fun typeLabel(type: String): Int = when (type) {
    "cash" -> R.string.expenses_account_type_cash
    "bank" -> R.string.expenses_account_type_bank
    "ewallet" -> R.string.expenses_account_type_ewallet
    "savings" -> R.string.expenses_account_type_savings
    "investment" -> R.string.expenses_account_type_investment
    "property" -> R.string.expenses_account_type_property
    "credit_card" -> R.string.expenses_account_type_credit_card
    "loan" -> R.string.expenses_account_type_loan
    else -> R.string.expenses_account_type_other
}

/**
 * What an account's tile shows (plan 1 deviation 7): its emoji, else its type's glyph. A type this build does not
 * know reads as its kind's other, so a newer server's type never breaks a row.
 */
internal fun accountGlyph(kind: String, type: String, emoji: String? = null): String = emoji ?: when (type) {
    "cash" -> "💵"
    "bank" -> "🏦"
    "ewallet" -> "📱"
    "savings" -> "🐷"
    "investment" -> "📈"
    "property" -> "🏠"
    "credit_card" -> "💳"
    "loan" -> "🧾"
    else -> if (kind == DEBT) "📄" else "💼"
}

/** Digits, then a point and at most two more; "," is read as the point, as an amount field reads it. */
private val TYPED_BALANCE = Regex("""^\d+(\.\d{0,2})?$""")

/**
 * A typed balance as the server takes it (plan 1 deviation 2): at least 0, two decimals, 13 digits before the point,
 * written plain. Null when the text is not one.
 */
internal fun parseBalance(text: String): String? {
    val typed = text.trim().replace(',', '.')
    if (!TYPED_BALANCE.matches(typed)) return null
    val value = BigDecimal(typed)
    if (value.precision() - value.scale() > 13) return null
    return value.toPlainString()
}

/**
 * What the account sheet's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a rotation with
 * a plain `rememberSaveable`: every field is a String or a LocalDate.
 */
internal data class AccountDraft(
    val kind: String,
    val type: String,
    val emoji: String,
    val name: String,
    val currency: String,
    val balance: String,
    val asOf: LocalDate,
) : Serializable {
    // The server's bounds (apps/expenses/service/models.py): a 1..40 name, a balance, a type of the kind.
    val isValid: Boolean
        get() = name.trim().length in 1..40 &&
            parseBalance(balance) != null &&
            type in typesOf(kind) &&
            CURRENCY.matches(currency)

    /** The other kind: a type it does not have goes back to its default; other is in both, so it stays. */
    fun withKind(next: String): AccountDraft =
        copy(kind = next, type = type.takeIf { it in typesOf(next) } ?: defaultType(next))

    fun toInput(): AccountIn =
        AccountIn(name.trim(), emoji.ifBlank { null }, kind, type, currency, parseBalance(balance)!!, asOf.toString())

    fun toEdit(): AccountEdit = AccountEdit(name.trim(), emoji.ifBlank { null }, kind, type)

    fun toBalance(): BalanceIn = BalanceIn(parseBalance(balance)!!, asOf.toString())

    /** Whether Save sends PUT /accounts/{id}: what the server would store differs from what [seed] opened with. */
    fun detailsChanged(seed: AccountDraft): Boolean = toEdit() != seed.toEdit()

    /** Whether Save sends PUT /balance: another day, or another amount ("12" and "12.00" are one). */
    fun balanceChanged(seed: AccountDraft): Boolean {
        val now = parseBalance(balance)?.let(::BigDecimal) ?: return true
        val before = parseBalance(seed.balance)?.let(::BigDecimal) ?: return true
        return asOf != seed.asOf || now.compareTo(before) != 0
    }

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        fun defaultType(kind: String): String = if (kind == DEBT) "credit_card" else "bank"

        /** A new account (spec §4.3): a bank asset, or a credit-card debt, as of today. */
        fun new(kind: String, currency: String, today: LocalDate) =
            AccountDraft(kind, defaultType(kind), "", "", currency, "", today)

        /**
         * [a] as the sheet opens it: its own fields, and today as the as-of date, so Save with nothing changed sends
         * nothing and a typed balance lands today. "12000000.00" shows as "12000000".
         */
        fun of(a: AccountOut, today: LocalDate) = AccountDraft(
            a.kind,
            a.type,
            a.emoji.orEmpty(),
            a.name,
            a.currency,
            BigDecimal(a.balance).stripTrailingZeros().toPlainString(),
            today,
        )
    }
}

/** A sparkline point: [x] across 0..1 by month, [y] from 0 (the lowest net) to 1 (the highest). */
internal data class SparkPoint(val x: Float, val y: Float)

/**
 * The hero's 12 month-ends as points (spec §4.2). A month with no net yet has none, so the line starts at the first
 * point; a flat line sits at the middle.
 */
internal fun sparkline(nets: List<String?>): List<SparkPoint?> {
    val values = nets.map { it?.let(::BigDecimal) }
    val present = values.filterNotNull()
    if (present.isEmpty()) return values.map { null }
    val low = present.min()
    val span = present.max() - low
    val last = (nets.size - 1).coerceAtLeast(1)
    return values.mapIndexed { i, v ->
        v?.let {
            val y = if (span.signum() == 0) 0.5f else (it - low).divide(span, 6, RoundingMode.HALF_EVEN).toFloat()
            SparkPoint(i.toFloat() / last, y)
        }
    }
}

/**
 * The net partway through counting from [from] to [to] (spec §4.6), in thousandths of the way and rounded to
 * [currency]'s own digits, so a count never shows a figure finer than the currency. [progress] 1 is exactly [to].
 */
internal fun countedAmount(from: String, to: String, progress: Float, currency: String): String {
    if (progress >= 1f) return to
    val start = BigDecimal(from)
    val step = BigDecimal(Math.round(progress * 1000)).movePointLeft(3)
    val digits = runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
    return (start + (BigDecimal(to) - start) * step).setScale(digits, RoundingMode.HALF_EVEN).toPlainString()
}

/** The change line's figure: a "+" before a rise; formatMoney writes a fall's minus itself. */
internal fun signedMoney(amount: String, currency: String, locale: Locale): String =
    (if (BigDecimal(amount).signum() > 0) "+" else "") + formatMoney(amount, currency, locale)

// The server lists assets first, then debts, each oldest first (spec §1.1); the view keeps that order in each group.
// Anything not an asset counts as a debt, as the server's net does.
internal fun assetAccounts(accounts: List<AccountOut>): List<AccountOut> = accounts.filter { it.kind == ASSET }

internal fun debtAccounts(accounts: List<AccountOut>): List<AccountOut> = accounts.filter { it.kind != ASSET }

/** A new account's currency (spec §4.3): the Assets view's chip, else the Spending view's, else the locale's. */
internal fun newAccountCurrency(assets: String?, spending: String?, locale: Locale): String =
    assets ?: spending ?: defaultCurrency(emptyList(), locale)
```

- [ ] **Step 3: The Content params and the card**

In `ExpensesAppEntry.kt`, add `import java.io.Serializable` and, below `EXPENSES_ACCENT`:

```kotlin
/** A net-worth card's own events (apps/expenses/service/tools.py `_net_worth_card`). */
internal val NET_WORTH_EVENTS = setOf("net_worth", "account_created", "balance_set")

/**
 * What opens the Assets view (spec §4.5, plan 1 deviation 1): [account] an account whose sheet opens once it is in
 * the loaded view, [currency] the currency the view's first open asks for (a net-worth card's).
 */
internal data class AssetsTarget(val account: String?, val currency: String?) : Serializable

/** `view=assets`, an `account` param, or a net-worth card's params; anything else opens Spending. */
internal fun assetsTargetOf(params: Map<String, String>): AssetsTarget? {
    val card = params["event"] in NET_WORTH_EVENTS
    if (params["view"] != "assets" && params["account"].isNullOrEmpty() && !card) return null
    return AssetsTarget(account = params["account"]?.ifEmpty { null }, currency = params["currency"]?.ifEmpty { null })
}
```

Change `dataUse` to:

```kotlin
    override val dataUse = listOf(
        R.string.expenses_data_expenses,
        R.string.expenses_data_assets,
        R.string.expenses_data_push,
    )
```

Replace `ChatCard` and `Content` with:

```kotlin
    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val expense = expenseCardOf(card)
        val budget = if (expense == null) budgetCardOf(card) else null
        val netWorth = if (expense == null && budget == null) netWorthCardOf(card) else null
        when {
            expense != null -> ExpensesChatCardRoute(expense, platform, onOpen)
            budget != null -> BudgetChatCard(budget, LocalDate.now(), onOpen)
            netWorth != null -> NetWorthChatCard(netWorth, onOpen)
            else -> DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `expenseId` and `spentOn` are Expenses' own keys, set by its chat card
        // (apps/expenses/service/tools.py `_card`); `openBudget` by its budget card (`_budget_card`);
        // `view` and `account` by its links, and a net-worth card's own params open the Assets view too.
        // The platform never reads them.
        ExpensesRoute(
            viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
            viewModel { AssetsViewModel(ExpensesApi(platform.http)) },
            editExpenseId = params["expenseId"],
            editMonth = params["spentOn"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            openBudget = params["openBudget"],
            openAssets = assetsTargetOf(params),
        )
    }
```

In `ExpensesChatCard.kt`, append below `BudgetChatCard` (before the previews):

```kotlin
internal enum class NetWorthEvent { NetWorth, AccountCreated, BalanceSet }

/** What the account tools put in their card (apps/expenses/service/tools.py `_net_worth_card`). */
internal data class NetWorthCard(
    val currency: String,
    val net: String,
    val assetsTotal: String,
    val debtsTotal: String,
    // null without last month's point.
    val change: String?,
    // The account the write was about; null on the plain read.
    val accountName: String?,
    val accountBalance: String?,
    val event: NetWorthEvent,
    val cardId: String?,
)

/** A net-worth card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun netWorthCardOf(card: ChatCard): NetWorthCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "net_worth" -> NetWorthEvent.NetWorth
        "account_created" -> NetWorthEvent.AccountCreated
        "balance_set" -> NetWorthEvent.BalanceSet
        else -> return null
    }
    fun decimal(key: String) = p[key]?.takeIf { it.toBigDecimalOrNull() != null }
    // "" means none; anything else must be a number.
    val accountBalance = p["accountBalance"]?.ifEmpty { null }?.let { decimal("accountBalance") ?: return null }
    val accountName = p["accountName"]?.ifEmpty { null }
    // A write's card names its account.
    if (event != NetWorthEvent.NetWorth && (accountName == null || accountBalance == null)) return null
    return NetWorthCard(
        currency = p["currency"]?.ifEmpty { null } ?: return null,
        net = decimal("net") ?: return null,
        assetsTotal = decimal("assetsTotal") ?: return null,
        debtsTotal = decimal("debtsTotal") ?: return null,
        change = p["change"]?.ifEmpty { null }?.let { decimal("change") ?: return null },
        accountName = accountName,
        accountBalance = accountBalance,
        event = event,
        cardId = card.id,
    )
}

/**
 * The net worth after a chat read or write (spec §5.2): for a write, "VCB: ₫12,000,000" over "Net worth ₫152,000,000";
 * for a read, the net. Then the split and "+X since last month" (plan 1 deviation 10: the card carries no month).
 * Open lands on the Assets view. Nothing on it writes, so it has no ViewModel.
 */
@Composable
internal fun NetWorthChatCard(card: NetWorthCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val event = when (card.event) {
        NetWorthEvent.NetWorth -> R.string.expenses_assets_net_worth
        NetWorthEvent.AccountCreated -> R.string.expenses_card_account_created
        NetWorthEvent.BalanceSet -> R.string.expenses_card_balance_set
    }
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_assets), open) } },
    ) {
        val net = formatMoney(card.net, card.currency, locale)
        val account = card.accountName
        val balance = card.accountBalance
        if (account != null && balance != null) {
            Text(
                stringResource(R.string.expenses_card_account_line, account, formatMoney(balance, card.currency, locale)),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(stringResource(R.string.expenses_card_net_line, net), style = MaterialTheme.typography.titleMedium)
        } else {
            Text(net, style = MaterialTheme.typography.headlineSmall)
        }
        Text(
            stringResource(
                R.string.expenses_assets_split,
                formatMoney(card.assetsTotal, card.currency, locale),
                formatMoney(card.debtsTotal, card.currency, locale),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        card.change?.let {
            Text(
                stringResource(R.string.expenses_card_change, signedMoney(it, card.currency, locale)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
```

and, after the budget card previews:

```kotlin
@Preview(name = "Net-worth card, light", showBackground = true)
@Composable
private fun NetWorthChatCardLight() = NetWorthChatCardPreview()

@Preview(name = "Net-worth card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun NetWorthChatCardDark() = NetWorthChatCardPreview()

@Composable
private fun NetWorthChatCardPreview() {
    val written = NetWorthCard(
        currency = "VND",
        net = "152000000",
        assetsTotal = "160200000",
        debtsTotal = "8200000",
        change = "1200000",
        accountName = "VCB",
        accountBalance = "12000000",
        event = NetWorthEvent.BalanceSet,
        cardId = null,
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            NetWorthChatCard(written, onOpen = {})
            // The plain read, in a first month: no account line, no change.
            NetWorthChatCard(
                written.copy(accountName = null, accountBalance = null, change = null, event = NetWorthEvent.NetWorth),
                onOpen = {},
            )
        }
    }
}
```

- [ ] **Step 4: Shared pieces made reachable**

In `ExpenseEditor.kt`, change `private fun CurrencyField` to `internal fun CurrencyField` and `private fun ExpenseDatePickerDialog` to `internal fun ExpenseDatePickerDialog`. Nothing else changes.

In `CategoriesSheet.kt`, replace `EmojiField` with:

```kotlin
/**
 * The emoji field. Android cannot force the emoji keyboard, so any text is accepted and
 * [nextEmoji] keeps one grapheme of it; the placeholder is the glyph the category falls back to.
 */
@Composable
internal fun EmojiField(emoji: String, onEmoji: (String) -> Unit, fallbackGlyph: Int, modifier: Modifier = Modifier) =
    EmojiField(
        emoji,
        onEmoji,
        placeholder = {
            Icon(
                painterResource(fallbackGlyph),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = modifier,
    )

/** The same field with any [placeholder]: an account's is its type's emoji glyph (plan 1 deviation 7). */
@Composable
internal fun EmojiField(
    emoji: String,
    onEmoji: (String) -> Unit,
    placeholder: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.expenses_category_field_emoji)
    TextField(
        value = emoji,
        onValueChange = { onEmoji(nextEmoji(emoji, it)) },
        placeholder = placeholder,
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge,
        colors = insetFieldColors(),
        modifier = modifier.width(EmojiFieldWidth).semantics { contentDescription = description },
    )
}
```

- [ ] **Step 5: `AssetsView.kt` and `AccountSheet.kt`**

Create `apps/expenses/ui/src/main/kotlin/AssetsView.kt`:

```kotlin
package com.superin.apps.expenses

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.MonthNet
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinSkeleton
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A row's glyph tile: the expense rows' 40 dp. */
private val AccountTileSize = 40.dp

/** Where a row's text starts: the row's inset, the tile, the gap. The separator lines up on it. */
private val AccountTextIndent = Spacing.base + AccountTileSize + Spacing.md

private val SparklineHeight = 48.dp
private val SparklineStroke = 2.dp

/** The net's smallest size: full digits on one line (spec §4.2) shrink to this before they would wrap. */
private val NetMinFontSize = 18.sp

/** A failed first load's share of the viewport under the title and the switch. */
private const val ERROR_HEIGHT = 0.6f

/**
 * The Assets view (spec §4.2) as one LazyColumn under the floating chrome, as the Spending list is: the large title
 * and the switch, then the view's own state. Both stay while it loads or fails, so the user can switch back. Data is
 * the chips and the hero, the Assets and Debts groups, and "＋ Add account"; with no account, the empty state.
 *
 * @param onAdd opens the account sheet for a new account of that kind.
 */
@Composable
internal fun AssetsPane(
    state: ScreenState<AssetsOut>,
    padding: PaddingValues,
    onView: (ExpensesView) -> Unit,
    onRefresh: () -> Unit,
    onSelectCurrency: (String) -> Unit,
    onOpenAccount: (AccountOut) -> Unit,
    onAdd: (String) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    SuperinRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        topInset = padding.calculateTopPadding(),
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "title") { LargeTitle(stringResource(R.string.expenses_title)) }
            item(key = "switch") { ViewSwitch(ExpensesView.Assets, onView, rowMotion()) }
            when (state) {
                ScreenState.Loading -> item(key = "loading") { SuperinSkeleton(rowMotion()) }
                is ScreenState.Error -> item(key = "error") {
                    SuperinErrorRetry(state.message, onRefresh, rowMotion().fillParentMaxHeight(ERROR_HEIGHT))
                }
                is ScreenState.Data -> assetsItems(state.value, locale, onSelectCurrency, onOpenAccount, onAdd)
            }
        }
    }
}

private fun LazyListScope.assetsItems(
    content: AssetsOut,
    locale: Locale,
    onSelectCurrency: (String) -> Unit,
    onOpenAccount: (AccountOut) -> Unit,
    onAdd: (String) -> Unit,
) {
    if (content.currencies.isEmpty()) {
        item(key = "empty") { AssetsEmpty(onAdd, rowMotion()) }
        return
    }
    item(key = "summary") {
        // No spacedBy: hidden chips must leave no gap.
        Column(rowMotion().padding(horizontal = Spacing.screenMargin)) {
            CurrencyChips(content.currencies, content.currency, onSelectCurrency)
            NetWorthHero(content, locale)
        }
    }
    accountGroup("assets", R.string.expenses_assets_title, assetAccounts(content.accounts), locale, onOpenAccount)
    accountGroup("debts", R.string.expenses_debts_title, debtAccounts(content.accounts), locale, onOpenAccount)
    item(key = "add") {
        InsetGroup(rowMotion().padding(top = Spacing.xl, bottom = Spacing.base)) {
            // The plus is a symbol, the same in every language; the words are the resource.
            SettingsRow("＋ " + stringResource(R.string.expenses_account_add), onClick = { onAdd(ASSET) })
        }
    }
}

/** One kind's accounts under its header; none, no header. A kind change moves the row between groups. */
private fun LazyListScope.accountGroup(
    key: String,
    @StringRes title: Int,
    rows: List<AccountOut>,
    locale: Locale,
    onOpen: (AccountOut) -> Unit,
) {
    if (rows.isEmpty()) return
    // "assets" and "debts" are never an ObjectId, so they cannot collide with a row's key.
    item(key = key) { SectionHeader(stringResource(title), rowMotion()) }
    itemsIndexed(rows, key = { _, a -> a.id }) { i, account ->
        AccountRow(
            account,
            locale,
            onOpen = { onOpen(account) },
            modifier = rowMotion().insetGroupItem(i, rows.size),
            separator = i > 0,
        )
    }
}

/** No account yet (spec §4.2): an asset or a debt, each opening the sheet on that kind. */
@Composable
private fun AssetsEmpty(onAdd: (String) -> Unit, modifier: Modifier = Modifier) {
    IllustratedState(
        MascotPose.Present,
        title = stringResource(R.string.expenses_assets_empty_title),
        modifier = modifier,
        body = stringResource(R.string.expenses_assets_empty_body),
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                FilledTonalButton(onClick = { onAdd(ASSET) }, shape = PillShape) {
                    Text(stringResource(R.string.expenses_account_kind_asset))
                }
                FilledTonalButton(onClick = { onAdd(DEBT) }, shape = PillShape) {
                    Text(stringResource(R.string.expenses_assets_empty_debt))
                }
            }
        },
    )
}

/**
 * The hero (spec §4.2): "Net worth", the net counting to its value, the change since the end of last month, the
 * 12-month sparkline, then the split. Read aloud as one sentence: the parts are drawn, the description is spoken.
 */
@Composable
private fun NetWorthHero(content: AssetsOut, locale: Locale) {
    val currency = content.currency ?: return
    val title = stringResource(R.string.expenses_assets_net_worth)
    val net = formatMoney(content.net, currency, locale)
    // The month before the current one is the second-last point's.
    val previous = content.months.getOrNull(content.months.size - 2)?.month?.let(YearMonth::parse)
    val change = content.changeVsLastMonth?.takeIf { previous != null }?.let {
        // LLLL: the standalone month name, which reads right mid-sentence in both languages.
        stringResource(
            R.string.expenses_assets_change,
            signedMoney(it, currency, locale),
            DateTimeFormatter.ofPattern("LLLL", locale).format(previous),
        )
    }
    val split = stringResource(
        R.string.expenses_assets_split,
        formatMoney(content.assetsTotal, currency, locale),
        formatMoney(content.debtsTotal, currency, locale),
    )
    val description = listOfNotNull(title, net, change, split).joinToString(". ")
    RaisedCard(
        Modifier
            .fillMaxWidth()
            .padding(top = Spacing.sm, bottom = Spacing.sm)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        // No spacedBy: the change line comes and goes with its own gap.
        Column(Modifier.padding(Spacing.base)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CountingMoney(content.net, currency, locale, Modifier.padding(top = Spacing.xs))
            AnimatedRow(change, topGap = Spacing.xs) {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Sparkline(
                content.months.map { it.net },
                Modifier.fillMaxWidth().padding(top = Spacing.md).height(SparklineHeight),
            )
            Text(
                split,
                Modifier.padding(top = Spacing.md),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The net, counting from the figure it showed to the new one (spec §4.6), at full digits on one line that shrinks to
 * fit (spec §4.2). A negative net keeps the neutral colour: red is for debts and an over budget. Another currency
 * shows at once: a count between two currencies would mean nothing.
 */
@Composable
private fun CountingMoney(amount: String, currency: String, locale: Locale, modifier: Modifier = Modifier) {
    var start by remember(currency) { mutableStateOf(amount) }
    var end by remember(currency) { mutableStateOf(amount) }
    val progress = remember(currency) { Animatable(1f) }
    LaunchedEffect(amount, currency) {
        if (amount == end) return@LaunchedEffect
        // From wherever the count stands, so a reload mid-count never jumps back.
        start = countedAmount(start, end, progress.value, currency)
        end = amount
        progress.snapTo(0f)
        progress.animateTo(1f, Motion.medium())
    }
    val style = MaterialTheme.typography.displaySmall
    BasicText(
        formatMoney(countedAmount(start, end, progress.value, currency), currency, locale),
        modifier,
        style = style.copy(color = MaterialTheme.colorScheme.onSurface),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = NetMinFontSize, maxFontSize = style.fontSize),
    )
}

/** The 12 month-ends as a line that draws in (spec §4.6), empty before the first point. Decorative: the hero speaks. */
@Composable
private fun Sparkline(nets: List<String?>, modifier: Modifier = Modifier) {
    val points = remember(nets) { sparkline(nets) }
    val color = MaterialTheme.colorScheme.primary
    // A preview draws the finished line: it runs no effects.
    val still = LocalInspectionMode.current
    val drawn = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(points) {
        if (still) return@LaunchedEffect
        drawn.snapTo(0f)
        drawn.animateTo(1f, Motion.medium())
    }
    Canvas(modifier) {
        val inset = SparklineStroke.toPx() * 2
        val width = size.width - 2 * inset
        val height = size.height - 2 * inset
        val path = Path()
        var last: Offset? = null
        points.forEach { p ->
            if (p == null) return@forEach
            val at = Offset(inset + p.x * width, inset + (1f - p.y) * height)
            if (last == null) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            last = at
        }
        val end = last ?: return@Canvas
        val measure = PathMeasure().apply { setPath(path, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * drawn.value, part, true)
        drawPath(
            part,
            color,
            style = Stroke(width = SparklineStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // Today's point, fading in as the line reaches it; a single month is just this dot.
        drawCircle(color, radius = SparklineStroke.toPx() * 1.5f, center = end, alpha = drawn.value)
    }
}

/** One account: a row of its kind's inset group, opening the sheet on its balance. */
@Composable
private fun AccountRow(
    account: AccountOut,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = AccountTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(AccountTileSize)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the name is the row's first line.
                Text(
                    accountGlyph(account.kind, account.type, account.emoji),
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
                Text(
                    account.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val updated = shortDate(LocalDate.parse(account.balanceDate), locale)
                Text(
                    stringResource(R.string.expenses_account_updated, updated),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Debts in the error colour (spec §4.2); assets plain.
            val tone = if (account.kind == ASSET) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
            Text(
                formatMoney(account.balance, account.currency, locale),
                style = MaterialTheme.typography.titleSmall,
                color = tone,
            )
        }
    }
}

/** "Oct 1" / "1 thg 10": the locale's own month-and-day pattern (spec §4.2), never a hand-built string. */
internal fun shortDate(day: LocalDate, locale: Locale): String =
    day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale))

private fun previewMonths(nets: List<String?>) =
    nets.mapIndexed { i, net -> MonthNet(YearMonth.of(2025, 11).plusMonths(i.toLong()).toString(), net) }

// 152,000,000 + 750,000 + 2,400,000,000 in assets, 8,200,000 owed.
private val PREVIEW_ASSETS = AssetsOut(
    currencies = listOf("VND", "USD"),
    currency = "VND",
    net = "2544550000",
    assetsTotal = "2552750000",
    debtsTotal = "8200000",
    changeVsLastMonth = "12500000",
    months = previewMonths(
        listOf(
            null,
            null,
            "2390000000",
            "2402000000",
            "2398500000",
            "2415000000",
            "2460000000",
            "2471000000",
            "2488000000",
            "2510300000",
            "2532050000",
            "2544550000",
        ),
    ),
    accounts = listOf(
        AccountOut("a1", "VCB", null, ASSET, "bank", "VND", "152000000", "2026-10-12"),
        AccountOut("a2", "Ví MoMo", null, ASSET, "ewallet", "VND", "750000", "2026-10-03"),
        AccountOut("a3", "Nhà", "🏡", ASSET, "property", "VND", "2400000000", "2026-06-30"),
        AccountOut("a4", "Thẻ Visa", null, DEBT, "credit_card", "VND", "8200000", "2026-10-10"),
    ),
)

private val PREVIEW_EMPTY = AssetsOut(
    currencies = emptyList(),
    currency = null,
    net = "0",
    assetsTotal = "0",
    debtsTotal = "0",
    changeVsLastMonth = null,
    months = previewMonths(List(12) { null }),
    accounts = emptyList(),
)

@Preview(name = "Assets, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsPanePreviewLight() = AssetsPanePreview(darkTheme = false, PREVIEW_ASSETS)

@Preview(name = "Assets, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsPanePreviewDark() = AssetsPanePreview(darkTheme = true, PREVIEW_ASSETS)

@Preview(name = "Assets, empty", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsPanePreviewEmpty() = AssetsPanePreview(darkTheme = false, PREVIEW_EMPTY)

@Preview(name = "Assets, empty, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AssetsPanePreviewEmptyDark() = AssetsPanePreview(darkTheme = true, PREVIEW_EMPTY)

@Composable
private fun AssetsPanePreview(darkTheme: Boolean, content: AssetsOut) {
    SuperinTheme(darkTheme = darkTheme) {
        Surface(color = SuperinTheme.colors.groupedBackground) {
            AssetsPane(
                ScreenState.Data(content),
                PaddingValues(0.dp),
                onView = {},
                onRefresh = {},
                onSelectCurrency = {},
                onOpenAccount = {},
                onAdd = {},
            )
        }
    }
}
```

Create `apps/expenses/ui/src/main/kotlin/AccountSheet.kt`:

```kotlin
package com.superin.apps.expenses

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val AccountEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/**
 * The account sheet (spec §4.3), one for adding and editing, in ExpenseEditorSheet's shape: the draft lives in
 * [ExpensesScreen], which decides what Save and Delete call.
 *
 * @param currencies offered when creating; the dropdown adds the locale's and the draft's own. An account's
 *   currency is fixed, so editing shows no currency field.
 * @param today the latest as-of date the picker offers: a balance is never from the future.
 * @param focusBalance a row's tap opens on the balance, the field most often changed.
 * @param error the Assets view's failure, drawn here because the scrim hides the screen's snackbar.
 * @param onDelete null for a new account; asks first, naming [deleteName].
 */
@Composable
internal fun AccountSheet(
    editing: Boolean,
    draft: AccountDraft,
    onDraft: (AccountDraft) -> Unit,
    dirty: Boolean,
    currencies: List<String>,
    today: LocalDate,
    focusBalance: Boolean,
    error: UserMessage?,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    deleteName: String,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val balanceFocus = remember { FocusRequester() }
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
                stringResource(if (editing) R.string.expenses_account_edit else R.string.expenses_account_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = AccountEdge.semantics { heading() },
            )
            CapsuleSegmentedControl(
                listOf(
                    stringResource(R.string.expenses_account_kind_asset),
                    stringResource(R.string.expenses_account_kind_debt),
                ),
                selectedIndex = if (draft.kind == DEBT) 1 else 0,
                onSelect = { onDraft(draft.withKind(if (it == 1) DEBT else ASSET)) },
                modifier = AccountEdge,
                role = Role.RadioButton,
            )
            Text(
                stringResource(R.string.expenses_account_field_type),
                style = MaterialTheme.typography.labelLarge,
                modifier = AccountEdge,
            )
            // The chips swap with the kind: the old set fades out as the new one fades in.
            AnimatedContent(
                draft.kind,
                transitionSpec = {
                    fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                },
                label = "types",
            ) { kind ->
                FlowRow(
                    Modifier.semanticsOnlyWhen(kind == draft.kind).then(AccountEdge).fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    typesOf(kind).forEach { type ->
                        CapsuleChip(
                            selected = draft.type == type,
                            onClick = { onDraft(draft.copy(type = type)) },
                            label = stringResource(typeLabel(type)),
                            singleChoice = true,
                            leadingIcon = {
                                Text(accountGlyph(kind, type), style = MaterialTheme.typography.labelLarge)
                            },
                        )
                    }
                }
            }

            InsetGroup {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Empty is the type's glyph, which the placeholder shows (plan 1 deviation 7).
                    EmojiField(
                        draft.emoji,
                        { onDraft(draft.copy(emoji = it)) },
                        placeholder = {
                            Text(accountGlyph(draft.kind, draft.type), style = MaterialTheme.typography.titleLarge)
                        },
                    )
                    TextField(
                        value = draft.name,
                        onValueChange = { onDraft(draft.copy(name = it)) },
                        label = { Text(stringResource(R.string.expenses_account_field_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Next,
                        ),
                        colors = insetFieldColors(),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!editing) {
                    InsetSeparator()
                    CurrencyField(
                        selected = draft.currency,
                        options = currencyOptions(currencies, draft.currency, locale),
                        onSelect = { onDraft(draft.copy(currency = it)) },
                    )
                }
                InsetSeparator()
                TextField(
                    value = draft.balance,
                    onValueChange = { onDraft(draft.copy(balance = it)) },
                    label = { Text(stringResource(R.string.expenses_account_field_balance)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    visualTransformation = remember(locale) { AmountGrouping(locale) },
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth().focusRequester(balanceFocus),
                )
            }

            // No spacedBy here: the error row brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                InsetGroup {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            // Role.Button: not one by shape, but it opens a picker like one.
                            .clickable(role = Role.Button) { picking = true }
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = Spacing.base, vertical = Spacing.sm),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.expenses_account_field_as_of),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            draft.asOf.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, AccountEdge) }
            }

            Row(AccountEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_account_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onSave, enabled = draft.isValid, shape = PillShape) {
                    Text(stringResource(R.string.expenses_save))
                }
            }
        }
        // In the sheet's content, so the field exists when focus is asked for.
        LaunchedEffect(Unit) { if (focusBalance) balanceFocus.requestFocus() }
    }

    if (picking) {
        ExpenseDatePickerDialog(
            initial = draft.asOf,
            today = today,
            onDismiss = { picking = false },
            onPick = {
                onDraft(draft.copy(asOf = it))
                picking = false
            },
        )
    }

    if (confirming && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_account_delete_title, deleteName)) },
            text = { Text(stringResource(R.string.expenses_account_delete_body)) },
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

@Preview(name = "Account sheet, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AccountSheetPreviewLight() = AccountSheetPreview(darkTheme = false)

@Preview(name = "Account sheet, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AccountSheetPreviewDark() = AccountSheetPreview(darkTheme = true)

/** A save that failed: the message inside the sheet, with the draft still in the fields. */
@Preview(name = "Account sheet, save failed", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun AccountSheetPreviewFailing() =
    AccountSheetPreview(darkTheme = false, error = UserMessage(R.string.expenses_future_date))

@Composable
private fun AccountSheetPreview(darkTheme: Boolean, error: UserMessage? = null) {
    val today = LocalDate.of(2026, 10, 5)
    SuperinTheme(darkTheme = darkTheme) {
        AccountSheet(
            editing = false,
            draft = AccountDraft(ASSET, "bank", "", "VCB", "VND", "12000000", today),
            onDraft = {},
            dirty = false,
            currencies = listOf("VND", "USD"),
            today = today,
            focusBalance = false,
            error = error,
            onSave = {},
            onDelete = null,
            deleteName = "",
            onDismiss = {},
        )
    }
}
```

- [ ] **Step 6: The strings**

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_data_push`:

```xml
    <string name="expenses_data_assets">The accounts and balances you track</string>
```

and at the end, before `</resources>`:

```xml
    <string name="expenses_view_spending">Spending</string>
    <string name="expenses_view_assets">Assets</string>
    <string name="expenses_assets_net_worth">Net worth</string>
    <string name="expenses_assets_change">%1$s vs end of %2$s</string>
    <string name="expenses_assets_split">Assets %1$s · Debts %2$s</string>
    <string name="expenses_assets_title">Assets</string>
    <string name="expenses_debts_title">Debts</string>
    <string name="expenses_assets_empty_title">Add your first account</string>
    <string name="expenses_assets_empty_body">Keep what you have and what you owe in one place.</string>
    <string name="expenses_assets_empty_debt">Debt</string>
    <string name="expenses_account_updated">updated %1$s</string>
    <string name="expenses_account_add">Add account</string>
    <string name="expenses_account_new">New account</string>
    <string name="expenses_account_edit">Edit account</string>
    <string name="expenses_account_kind_asset">Asset</string>
    <string name="expenses_account_kind_debt">Debt</string>
    <string name="expenses_account_type_cash">Cash</string>
    <string name="expenses_account_type_bank">Bank</string>
    <string name="expenses_account_type_ewallet">E-wallet</string>
    <string name="expenses_account_type_savings">Savings</string>
    <string name="expenses_account_type_investment">Investment</string>
    <string name="expenses_account_type_property">Property</string>
    <string name="expenses_account_type_credit_card">Credit card</string>
    <string name="expenses_account_type_loan">Loan</string>
    <string name="expenses_account_type_other">Other</string>
    <string name="expenses_account_field_type">Type</string>
    <string name="expenses_account_field_name">Name</string>
    <string name="expenses_account_field_balance">Balance</string>
    <string name="expenses_account_field_as_of">As of</string>
    <string name="expenses_account_delete">Delete account</string>
    <string name="expenses_account_delete_title">Delete “%1$s”?</string>
    <string name="expenses_account_delete_body">Its balance history is deleted too.</string>
    <string name="expenses_account_deleted">Account deleted</string>
    <string name="expenses_card_account_created">Account added</string>
    <string name="expenses_card_balance_set">Balance updated</string>
    <string name="expenses_card_account_line">%1$s: %2$s</string>
    <string name="expenses_card_net_line">Net worth %1$s</string>
    <string name="expenses_card_change">%1$s since last month</string>
    <string name="expenses_card_open_assets">Open</string>
```

In `values-vi/strings.xml`, after `expenses_data_push`:

```xml
    <string name="expenses_data_assets">Các tài khoản và số dư bạn theo dõi</string>
```

and at the end:

```xml
    <string name="expenses_view_spending">Chi tiêu</string>
    <string name="expenses_view_assets">Tài sản</string>
    <string name="expenses_assets_net_worth">Tài sản ròng</string>
    <string name="expenses_assets_change">%1$s so với cuối %2$s</string>
    <string name="expenses_assets_split">Tài sản %1$s · Nợ %2$s</string>
    <string name="expenses_assets_title">Tài sản</string>
    <string name="expenses_debts_title">Nợ</string>
    <string name="expenses_assets_empty_title">Thêm tài khoản đầu tiên</string>
    <string name="expenses_assets_empty_body">Những gì bạn có và những gì bạn nợ, ở một nơi.</string>
    <string name="expenses_assets_empty_debt">Khoản nợ</string>
    <string name="expenses_account_updated">cập nhật %1$s</string>
    <string name="expenses_account_add">Thêm tài khoản</string>
    <string name="expenses_account_new">Tài khoản mới</string>
    <string name="expenses_account_edit">Sửa tài khoản</string>
    <string name="expenses_account_kind_asset">Tài sản</string>
    <string name="expenses_account_kind_debt">Nợ</string>
    <string name="expenses_account_type_cash">Tiền mặt</string>
    <string name="expenses_account_type_bank">Ngân hàng</string>
    <string name="expenses_account_type_ewallet">Ví điện tử</string>
    <string name="expenses_account_type_savings">Tiết kiệm</string>
    <string name="expenses_account_type_investment">Đầu tư</string>
    <string name="expenses_account_type_property">Bất động sản</string>
    <string name="expenses_account_type_credit_card">Thẻ tín dụng</string>
    <string name="expenses_account_type_loan">Khoản vay</string>
    <string name="expenses_account_type_other">Khác</string>
    <string name="expenses_account_field_type">Loại</string>
    <string name="expenses_account_field_name">Tên</string>
    <string name="expenses_account_field_balance">Số dư</string>
    <string name="expenses_account_field_as_of">Tính đến</string>
    <string name="expenses_account_delete">Xoá tài khoản</string>
    <string name="expenses_account_delete_title">Xoá “%1$s”?</string>
    <string name="expenses_account_delete_body">Lịch sử số dư cũng bị xoá.</string>
    <string name="expenses_account_deleted">Đã xoá tài khoản</string>
    <string name="expenses_card_account_created">Đã thêm tài khoản</string>
    <string name="expenses_card_balance_set">Đã cập nhật số dư</string>
    <string name="expenses_card_account_line">%1$s: %2$s</string>
    <string name="expenses_card_net_line">Tài sản ròng %1$s</string>
    <string name="expenses_card_change">%1$s so với tháng trước</string>
    <string name="expenses_card_open_assets">Mở</string>
```

- [ ] **Step 7: Write the failing screen, sheet and route tests**

In `ExpensesScreenTest.kt`, add the imports `androidx.compose.ui.test.assertIsFocused`, `org.junit.Assert.assertNull` and `com.superin.apps.expenses.generated.{AccountDeleted, AccountEdit, AccountIn, AccountOut, AssetsOut, BalanceIn, MonthNet, SnapshotRow}` (one import line each). Below `SEPTEMBER`:

```kotlin
// One USD view: 12,000.50 + 300 in assets, 800 owed, 1,200 up on September's 10,300.50.
private val VCB = AccountOut("a1", "VCB", null, "asset", "bank", "USD", "12000.50", "2026-10-01")
private val CASH = AccountOut("a2", "Cash", "💰", "asset", "cash", "USD", "300", "2026-10-05")
private val VISA = AccountOut("a3", "Visa", null, "debt", "credit_card", "USD", "800", "2026-09-28")

private fun monthEnds(vararg last: String): List<MonthNet> {
    val nets = List<String?>(12 - last.size) { null } + last
    return nets.mapIndexed { i, net -> MonthNet(YearMonth.of(2025, 11).plusMonths(i.toLong()).toString(), net) }
}

private fun assetsOf(accounts: List<AccountOut> = listOf(VCB, CASH, VISA)) = AssetsOut(
    currencies = if (accounts.isEmpty()) emptyList() else listOf("USD"),
    currency = if (accounts.isEmpty()) null else "USD",
    net = if (accounts.isEmpty()) "0" else "11500.50",
    assetsTotal = if (accounts.isEmpty()) "0" else "12300.50",
    debtsTotal = if (accounts.isEmpty()) "0" else "800",
    changeVsLastMonth = if (accounts.isEmpty()) null else "1200",
    months = if (accounts.isEmpty()) monthEnds() else monthEnds("9800", "10300.50", "11500.50"),
    accounts = accounts,
)

private const val HERO = "Net worth. $11,500.50. +$1,200.00 vs end of September. Assets $12,300.50 · Debts $800.00"

// What landing on the Assets view looks like from here: the Route hands the Screen a target.
private val ON_ASSETS = AssetsTarget(account = null, currency = null)
```

In `ExpensesScreenUnderTest`, add these parameters before `chrome`:

```kotlin
    assets: ScreenState<AssetsOut> = ScreenState.Loading,
    openAssets: AssetsTarget? = null,
    onOpenAssetsConsumed: () -> Unit = {},
    onOpenAssets: (String?) -> Unit = {},
    onRefreshAssets: () -> Unit = {},
    onSelectAssetsCurrency: (String) -> Unit = {},
    onCreateAccount: (AccountIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveAccount: (String, AccountEdit?, BalanceIn?, () -> Unit) -> Unit = { _, _, _, _ -> },
    onDeleteAccount: (String, (AccountDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreAccount: (AccountDeleted) -> Unit = {},
    onAssetsErrorShown: () -> Unit = {},
```

and pass each through to `ExpensesScreen` by name (`assets = assets, openAssets = openAssets, …`), after `onTurnOffBudget`. Then add these tests to the class:

```kotlin
    private fun open(name: String) = compose.onNodeWithText(name).performClick()

    @Test
    fun `the switch swaps to Assets, which asks for the Spending view's currency, and back`() {
        val asked = mutableListOf<String?>()
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                onOpenAssets = { asked += it },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_view_assets)).performClick()

        assertEquals(listOf<String?>("USD"), asked)
        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        compose.onNodeWithText("Lunch").assertDoesNotExist()
        // The accessory follows the view.
        compose.onNodeWithText(string(R.string.expenses_account_add)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_add)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.expenses_view_spending)).performClick()
        compose.onNodeWithText("Lunch").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_add)).assertIsDisplayed()
    }

    @Test
    fun `the hero reads the net, the change and the split, and each kind lists its accounts`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        for (text in listOf("VCB", "updated Oct 1", "$12,000.50", "Cash", "$300.00", "Visa", "updated Sep 28", "$800.00")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        // Assets first, then debts, each in the server's order.
        assertTrue(top("VCB") < top("Cash"))
        assertTrue(top("Cash") < top("Visa"))
    }

    @Test
    fun `an empty Assets view offers an asset or a debt, and Debt opens the sheet on a credit card`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf(emptyList())),
                openAssets = ON_ASSETS,
            )
        }

        compose.onNodeWithText(string(R.string.expenses_assets_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_assets_empty_debt)).performClick()

        compose.onNodeWithText(string(R.string.expenses_account_new)).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_account_kind_debt)) and isSelected()).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.expenses_account_type_credit_card)) and isSelected()).assertIsDisplayed()
    }

    @Test
    fun `tapping a row opens its sheet on the balance, and Save sends only the new balance`() {
        var saved: Triple<String, AccountEdit?, BalanceIn?>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onSaveAccount = { id, edit, balance, onSuccess ->
                    saved = Triple(id, edit, balance)
                    onSuccess()
                },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        // An account's currency is fixed: no field for it.
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertDoesNotExist()
        val balance = compose.onNodeWithText(string(R.string.expenses_account_field_balance))
        balance.assertIsFocused()
        balance.performTextReplacement("13000")
        saveButton().performClick()

        assertEquals(Triple("a1", null, BalanceIn("13000", "2026-10-05")), saved)
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting an account asks first, closes the sheet, and Undo restores what DELETE returned`() {
        val gone = AccountDeleted(
            id = "a1",
            account = VCB,
            createdAt = "2026-09-01T08:00:00Z",
            snapshots = listOf(SnapshotRow("2026-10-01", "12000.50")),
        )
        var deleted: String? = null
        var restored: AccountDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onDeleteAccount = { id, onDeleted ->
                    deleted = id
                    onDeleted(gone)
                },
                onRestoreAccount = { restored = it },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete “VCB”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals("a1", deleted)
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_account_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `a card's account opens its sheet once the view has loaded, and a gone one is ignored`() {
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Loading)
        // What ExpensesRoute does with the target: hand it down until the Screen consumes it.
        var target by mutableStateOf<AssetsTarget?>(AssetsTarget(account = "a3", currency = "EUR"))
        val asked = mutableListOf<String?>()
        var consumed = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = target,
                onOpenAssets = { asked += it },
                onOpenAssetsConsumed = {
                    consumed++
                    target = null
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
        // The card's currency goes first; the Spending view's, asked as the view shows, comes after it.
        assertEquals(listOf<String?>("EUR", "USD"), asked)

        assets = ScreenState.Data(assetsOf())
        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Visa")).assertIsDisplayed()
        assertEquals(1, consumed)

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        target = AssetsTarget(account = "gone", currency = null)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertDoesNotExist()
        assertEquals(2, consumed)
    }

    @Test
    fun `a failed account save keeps the sheet open and shows the error inside it`() {
        var assets by mutableStateOf<ScreenState<AssetsOut>>(ScreenState.Data(assetsOf()))
        compose.setContent {
            // Never calls onSuccess, which is what a failed save looks like from here.
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = assets,
                openAssets = ON_ASSETS,
                onSaveAccount = { _, _, _, _ -> },
            )
        }

        open("VCB")
        compose.onNodeWithText(string(R.string.expenses_account_field_balance)).performTextReplacement("13000")
        saveButton().performClick()
        assets = ScreenState.Data(assetsOf(), error = UserMessage(R.string.expenses_future_date))

        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        // Once, inside the sheet: the snackbar behind the scrim steps aside.
        compose.onAllNodesWithText(string(R.string.expenses_future_date)).assertCountEquals(1)
    }

    @Test
    fun `on Assets the accessory adds an account in the view's currency`() {
        var created: AccountIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                openAssets = ON_ASSETS,
                onCreateAccount = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_account_add)).performClick()
        compose.onNodeWithText(string(R.string.expenses_account_new)).assertIsDisplayed()
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_account_field_name)).performTextInput("Savings")
        compose.onNodeWithText(string(R.string.expenses_account_field_balance)).performTextInput("5000")
        saveButton().assertIsEnabled().performClick()

        assertEquals(AccountIn("Savings", null, "asset", "bank", "USD", "5000", "2026-10-05"), created)
        compose.onNodeWithText(string(R.string.expenses_account_new)).assertDoesNotExist()
    }
```

Create `apps/expenses/ui/src/test/kotlin/AccountSheetTest.kt`:

```kotlin
package com.superin.apps.expenses

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.superin.platform.sdk.ui.theme.SuperinTheme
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
class AccountSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The sheet over its own draft, as ExpensesScreen keeps it. */
    @Composable
    private fun SheetUnderTest(start: AccountDraft, editing: Boolean = false) {
        var draft by remember { mutableStateOf(start) }
        SuperinTheme {
            AccountSheet(
                editing = editing,
                draft = draft,
                onDraft = { draft = it },
                dirty = false,
                currencies = listOf("USD"),
                today = TODAY,
                focusBalance = false,
                error = null,
                onSave = {},
                onDelete = null,
                deleteName = "",
                onDismiss = {},
            )
        }
    }

    @Test
    fun `switching to Debt swaps the type chips and keeps Other`() {
        compose.setContent { SheetUnderTest(AccountDraft.new(ASSET, "USD", TODAY).copy(type = "other")) }
        compose.onNodeWithText(string(R.string.expenses_account_type_cash)).assertIsDisplayed()

        compose.onNodeWithText(string(R.string.expenses_account_kind_debt)).performClick()

        compose.onNodeWithText(string(R.string.expenses_account_type_credit_card)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_account_type_cash)).assertDoesNotExist()
        compose.onNode(hasText(string(R.string.expenses_account_type_other)) and isSelected()).assertIsDisplayed()
    }

    @Test
    fun `the currency field shows only while creating`() {
        var editing by mutableStateOf(false)
        compose.setContent { SheetUnderTest(AccountDraft.new(ASSET, "USD", TODAY), editing = editing) }
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertIsDisplayed()

        editing = true

        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertDoesNotExist()
    }

    @Test
    fun `an emoji left empty shows the type's glyph in its place`() {
        compose.setContent { SheetUnderTest(AccountDraft.new(ASSET, "USD", TODAY)) }
        // The Bank chip's glyph, and the empty field's placeholder.
        compose.onAllNodesWithText("🏦", useUnmergedTree = true).assertCountEquals(2)

        compose.onNodeWithContentDescription(string(R.string.expenses_category_field_emoji)).performTextInput("🚗")

        compose.onAllNodesWithText("🏦", useUnmergedTree = true).assertCountEquals(1)
    }
}
```

In `ExpensesRouteTest.kt`, build the Assets ViewModel over the same transport and pass it (the screen stays on Spending, so it sends nothing):

```kotlin
        val vm = ExpensesViewModel(ExpensesApi(http)) { LocalDate.of(2026, 10, 5) }
        val assetsVm = AssetsViewModel(ExpensesApi(http)) { LocalDate.of(2026, 10, 5) }
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SuperinTheme {
                ExpensesRoute(vm, assetsVm, editExpenseId = null, editMonth = YearMonth.of(2026, 9), openBudget = null)
            }
        }
```

Run the Gradle command from Step 1. Expected: FAIL to compile (`ExpensesRoute` takes no `assetsVm`; `ExpensesScreen` has no `assets`).

- [ ] **Step 8: `ExpensesScreen.kt`**

Add the imports `androidx.compose.animation.slideInHorizontally`, `androidx.compose.animation.slideOutHorizontally`, `androidx.compose.ui.unit.IntOffset`, `com.superin.apps.expenses.generated.AccountDeleted`, `…AccountEdit`, `…AccountIn`, `…AccountOut`, `…AssetsOut`, `…BalanceIn` and `com.superin.platform.sdk.ui.CapsuleSegmentedControl`.

Below `NEW_EXPENSE`:

```kotlin
/** The account sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_ACCOUNT = ""

/** The two views under the large title (spec §4.1), in the switch's order. */
internal enum class ExpensesView { Spending, Assets }
```

Replace `ExpensesRoute` and its KDoc with:

```kotlin
/**
 * Integration half: collects both ViewModels and hands their methods on, so [ExpensesScreen] stays a
 * pure function of state.
 *
 * @param editExpenseId and [editMonth] come from Expenses' chat card: open that month, then that
 *   expense's editor once it is loaded.
 * @param openBudget comes from the budget chat card: a currency whose budget editor opens once
 *   the month is loaded.
 * @param openAssets comes from a link or the net-worth card: the Assets view, perhaps an account's sheet.
 */
@Composable
fun ExpensesRoute(
    vm: ExpensesViewModel,
    assetsVm: AssetsViewModel,
    editExpenseId: String?,
    editMonth: YearMonth?,
    openBudget: String?,
    openAssets: AssetsTarget? = null,
) {
    // A card's Edit lands here with the expense's month; jump there once per arrival. Spent in the
    // effect and saved, so recreating the Activity does not snap the user back to it.
    var pendingMonth by rememberSaveable(editMonth) { mutableStateOf(editMonth?.toString()) }
    LaunchedEffect(editMonth) {
        val month = pendingMonth
        pendingMonth = null
        if (month != null) vm.showMonth(YearMonth.parse(month)) else vm.refreshIfUnloaded()
    }
    var pendingEdit by rememberSaveable(editExpenseId) { mutableStateOf(editExpenseId) }
    var pendingBudget by rememberSaveable(openBudget) { mutableStateOf(openBudget) }
    // The same for the Assets view: spent once, so a rotation leaves the user where they went.
    var pendingAssets by rememberSaveable(openAssets) { mutableStateOf(openAssets) }
    ExpensesScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        today = LocalDate.now(),
        editExpenseId = pendingEdit,
        onEditConsumed = { pendingEdit = null },
        onRefresh = vm::refresh,
        onPreviousMonth = vm::previousMonth,
        onNextMonth = vm::nextMonth,
        onSelectCurrency = vm::selectCurrency,
        onCreate = vm::create,
        onUpdate = vm::update,
        onDelete = vm::delete,
        onRestore = vm::restore,
        onCreateCategory = vm::createCategory,
        onUpdateCategory = vm::updateCategory,
        onDeleteCategory = vm::deleteCategory,
        onRestoreCategory = vm::restoreCategory,
        onErrorShown = vm::errorShown,
        openBudget = pendingBudget,
        onOpenBudgetConsumed = { pendingBudget = null },
        onSaveBudget = vm::saveBudget,
        onTurnOffBudget = vm::turnOffBudget,
        assets = assetsVm.state.collectAsStateWithLifecycle().value,
        openAssets = pendingAssets,
        onOpenAssetsConsumed = { pendingAssets = null },
        onOpenAssets = assetsVm::open,
        onRefreshAssets = assetsVm::refresh,
        onSelectAssetsCurrency = assetsVm::selectCurrency,
        onCreateAccount = assetsVm::createAccount,
        onSaveAccount = assetsVm::saveAccount,
        onDeleteAccount = assetsVm::deleteAccount,
        onRestoreAccount = assetsVm::restoreAccount,
        onAssetsErrorShown = assetsVm::errorShown,
    )
}
```

In `ExpensesScreen`'s KDoc, add:

```kotlin
 * @param assets the Assets view's state, from its own ViewModel.
 * @param openAssets the Assets view to show, and maybe an account to open once it is loaded; the
 *   Screen calls [onOpenAssetsConsumed] when it has taken it.
 * @param onOpenAssets the Assets view came on screen; the String is the currency its first open asks for.
 * @param onSaveAccount sends what changed: the details, the balance, or both (null when unchanged).
 * @param onDeleteAccount hands back what DELETE returned, which is what Undo sends to [onRestoreAccount].
```

and after `onTurnOffBudget: (String, YearMonth, (BudgetIn) -> Unit) -> Unit,`:

```kotlin
    assets: ScreenState<AssetsOut>,
    openAssets: AssetsTarget?,
    onOpenAssetsConsumed: () -> Unit,
    onOpenAssets: (String?) -> Unit,
    onRefreshAssets: () -> Unit,
    onSelectAssetsCurrency: (String) -> Unit,
    onCreateAccount: (AccountIn, () -> Unit) -> Unit,
    onSaveAccount: (String, AccountEdit?, BalanceIn?, () -> Unit) -> Unit,
    onDeleteAccount: (String, (AccountDeleted) -> Unit) -> Unit,
    onRestoreAccount: (AccountDeleted) -> Unit,
    onAssetsErrorShown: () -> Unit,
```

After `var budgetAttempted by rememberSaveable(budgetFor) { mutableStateOf(false) }`:

```kotlin
    // Which view shows (spec §4.1): Spending unless a card or a link asks for Assets. Saved across a rotation.
    var view by rememberSaveable { mutableStateOf(ExpensesView.Spending) }
    val assetsData = assets as? ScreenState.Data
    val assetsLoaded = assetsData?.value
    // The account sheet: which account (NEW_ACCOUNT while adding), what it opened with, what has been typed,
    // whether it tried a save or a delete, and whether it opens on the balance.
    var accountFor by rememberSaveable { mutableStateOf<String?>(null) }
    var accountSeed by rememberSaveable { mutableStateOf<AccountDraft?>(null) }
    var accountDraft by rememberSaveable { mutableStateOf<AccountDraft?>(null) }
    var accountAttempted by rememberSaveable(accountFor) { mutableStateOf(false) }
    var focusBalance by rememberSaveable { mutableStateOf(false) }
    // A card's or a link's account, held until the Assets view has loaded.
    var pendingAccount by rememberSaveable { mutableStateOf<String?>(null) }
```

After `closeBudget()`:

```kotlin
    // And for the account sheet, whose failures are the Assets view's.
    fun closeAccount() {
        accountFor = null
        accountSeed = null
        accountDraft = null
        focusBalance = false
        if (accountAttempted) onAssetsErrorShown()
    }
```

In `openBudgetEditor`, below `if (managing) closeCategories()`, add `if (accountFor != null) closeAccount()`. After `openBudgetEditor`:

```kotlin
    fun openAccountSheet(account: AccountOut?, kind: String = ASSET) {
        // Sheets never stack.
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        val start = account?.let { AccountDraft.of(it, today) } ?: AccountDraft.new(
            kind,
            newAccountCurrency(assetsLoaded?.currency, loaded?.selectedCurrency, locale),
            today,
        )
        accountFor = account?.id ?: NEW_ACCOUNT
        accountSeed = start
        accountDraft = start
        // A row opens on its balance, the field most often changed (spec §4.3).
        focusBalance = account != null
    }
```

In the `LaunchedEffect(editExpenseId, items)` block, below `if (budgetFor != null) closeBudget()`, add `if (accountFor != null) closeAccount()` and `view = ExpensesView.Spending`. In the `LaunchedEffect(openBudget, loaded?.budgets)` block, above `onSelectCurrency(currency)`, add `view = ExpensesView.Spending`.

After `LaunchedEffect(budgetGone) { if (budgetGone) closeBudget() }`:

```kotlin
    // A card or a link asks for the Assets view (plan 1 deviation 1): show it, ask for the card's currency on the
    // view's first open, and hold its account until the view has loaded.
    LaunchedEffect(openAssets) {
        val target = openAssets ?: return@LaunchedEffect
        view = ExpensesView.Assets
        onOpenAssets(target.currency)
        pendingAccount = target.account
        onOpenAssetsConsumed()
    }
    // The Assets view loads when it shows: a tap on the switch, or a view restored after process death. The first
    // open asks for the Spending view's currency (spec §4.2); a card's, asked above, went first.
    LaunchedEffect(view) {
        if (view == ExpensesView.Assets) onOpenAssets(loaded?.selectedCurrency)
    }
    // Spent once the view has loaded, found or not: an account gone since the link was made is ignored (spec §4.5).
    LaunchedEffect(pendingAccount, assetsLoaded?.accounts) {
        val id = pendingAccount ?: return@LaunchedEffect
        val accounts = assetsLoaded?.accounts ?: return@LaunchedEffect
        pendingAccount = null
        accounts.find { it.id == id }?.let { openAccountSheet(it) }
    }
    // A reload can drop the open account (deleted elsewhere, or the view moved to another currency): the sheet
    // closes, as the budget editor does.
    val openAccountId = accountFor?.takeIf { it != NEW_ACCOUNT }
    val accountGone = openAccountId != null && assetsLoaded != null && assetsLoaded.accounts.none { it.id == openAccountId }
    LaunchedEffect(accountGone) { if (accountGone) closeAccount() }
```

After `turnOffBudget`:

```kotlin
    // Deleting an account closes its sheet first, as deleting a category does; Undo restores exactly what
    // DELETE returned, history included.
    val accountDeletedText = stringResource(R.string.expenses_account_deleted)
    fun deleteAccount(id: String) {
        accountAttempted = true
        onDeleteAccount(id) { removed ->
            closeAccount()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(accountDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreAccount(removed)
            }
        }
    }

    fun saveAccount(id: String, open: AccountDraft) {
        accountAttempted = true
        val seedNow = accountSeed ?: return
        if (!open.isValid) return
        if (id == NEW_ACCOUNT) {
            onCreateAccount(open.toInput()) { closeAccount() }
        } else {
            // Only what changed (spec §4.3): a retry re-sends whichever part still differs from what the sheet loaded.
            onSaveAccount(
                id,
                open.toEdit().takeIf { open.detailsChanged(seedNow) },
                open.toBalance().takeIf { open.balanceChanged(seedNow) },
            ) { closeAccount() }
        }
    }
```

Replace the whole `SuperinScaffold(…) { padding -> … }` call and the `SuperinMessageSnackbar(…)` after it with:

```kotlin
    // No imePadding: the accessory rides the keyboard by the union rule (spec §2). The scaffold
    // hosts the one snackbar, Undo and errors alike, above the accessory.
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            // The accessory follows the view (plan 1 deviation 8): its label cross-fades, and the outgoing one is
            // not spoken. Present from the start, enabled once its view has loaded.
            Crossfade(view, animationSpec = Motion.fast(), label = "accessory") { shown ->
                if (shown == ExpensesView.Spending) {
                    AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_add),
                        onClick = { openEditor(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = state is ScreenState.Data,
                    )
                } else {
                    AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_account_add),
                        onClick = { openAccountSheet(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = assets is ScreenState.Data,
                    )
                }
            }
        },
    ) { padding ->
        // The segment swap (spec §4.6): Assets lies right of Spending, as the switch reads, so it slides in from
        // that side while the other fades away.
        AnimatedContent(
            view,
            transitionSpec = {
                val side = if (targetState == ExpensesView.Assets) 1 else -1
                val slide = Motion.medium(IntOffset.VisibilityThreshold)
                (slideInHorizontally(slide) { side * it / 6 } + fadeIn(Motion.fast())) togetherWith
                    (slideOutHorizontally(slide) { -side * it / 6 } + fadeOut(Motion.fast()))
            },
            label = "view",
        ) { shown ->
            // The outgoing view only fades on screen; one is read aloud.
            Box(Modifier.semanticsOnlyWhen(shown == view).fillMaxSize()) {
                when (shown) {
                    // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding.
                    // While the first month loads or fails, the title stands alone: the switch comes with the month.
                    ExpensesView.Spending -> ScreenContent(
                        state,
                        onRetry = onRefresh,
                        modifier = Modifier.fillMaxSize().padding(padding),
                        title = stringResource(R.string.expenses_title),
                    ) { content, _ ->
                        SuperinRefreshBox(
                            isRefreshing = state.isRefreshing,
                            onRefresh = onRefresh,
                            topInset = padding.calculateTopPadding(),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            ExpensesList(
                                content,
                                today,
                                locale,
                                padding,
                                onView = { view = it },
                                onPreviousMonth,
                                onNextMonth,
                                onSelectCurrency,
                                ::openEditor,
                                onManage = { managing = true },
                                onOpenBudget = ::openBudgetEditor,
                            )
                        }
                    }
                    ExpensesView.Assets -> AssetsPane(
                        state = assets,
                        padding = padding,
                        onView = { view = it },
                        onRefresh = onRefreshAssets,
                        onSelectCurrency = onSelectAssetsCurrency,
                        onOpenAccount = { openAccountSheet(it) },
                        onAdd = { kind -> openAccountSheet(null, kind) },
                    )
                }
            }
        }
    }
    SuperinMessageSnackbar(
        data?.error.takeUnless { inlineError },
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
    // The Assets view's failures share the one snackbar; one the account sheet tried shows inside the sheet instead.
    SuperinMessageSnackbar(
        assetsData?.error.takeUnless { accountFor != null && accountAttempted },
        snackbar,
        onShown = onAssetsErrorShown,
        onRetry = onRefreshAssets.takeIf { assetsData?.reloadFailed == true },
    )
```

After the `if (managing && loaded != null) { CategoriesSheet(…) }` block, at the end of `ExpensesScreen`:

```kotlin
    val accountId = accountFor
    val accountOpen = accountDraft
    if (accountId != null && accountOpen != null) {
        AccountSheet(
            editing = accountId != NEW_ACCOUNT,
            draft = accountOpen,
            onDraft = { accountDraft = it },
            dirty = accountOpen != accountSeed,
            // The Assets view's currencies, then the Spending view's: a new account is most likely in one of them.
            currencies = assetsLoaded?.currencies.orEmpty() + loaded?.currencies.orEmpty(),
            today = today,
            focusBalance = focusBalance,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (accountAttempted) assetsData?.error else null,
            onSave = { saveAccount(accountId, accountOpen) },
            onDelete = { deleteAccount(accountId) }.takeIf { accountId != NEW_ACCOUNT },
            deleteName = accountSeed?.name.orEmpty(),
            onDismiss = ::closeAccount,
        )
    }
```

In `ExpensesList`, add the parameter `onView: (ExpensesView) -> Unit,` after `padding: PaddingValues,`, and after the `"title"` item:

```kotlin
        // An item, so it scrolls away with the title (plan 1 deviation 8).
        item(key = "switch") { ViewSwitch(ExpensesView.Spending, onView, rowMotion()) }
```

In `MonthSummary`, replace the `AnimatedRow(content.currencies.takeIf { it.size >= 2 }) { … }` block with `CurrencyChips(content.currencies, content.selectedCurrency, onSelectCurrency)`, and add below `ManageCategoriesRow`:

```kotlin
/** "Spending | Assets" under the large title (spec §4.1): each view draws it with its own segment selected. */
@Composable
internal fun ViewSwitch(view: ExpensesView, onView: (ExpensesView) -> Unit, modifier: Modifier = Modifier) {
    CapsuleSegmentedControl(
        listOf(stringResource(R.string.expenses_view_spending), stringResource(R.string.expenses_view_assets)),
        selectedIndex = view.ordinal,
        onSelect = { onView(ExpensesView.entries[it]) },
        modifier = modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs),
    )
}

/** A chip per currency, only when there are two or more; each view has its own (spec §4.2). */
@Composable
internal fun CurrencyChips(currencies: List<String>, selected: String?, onSelect: (String) -> Unit) {
    AnimatedRow(currencies.takeIf { it.size >= 2 }) { codes ->
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            codes.forEach { code ->
                CapsuleChip(code == selected, onClick = { onSelect(code) }, label = code, singleChoice = true)
            }
        }
    }
}
```

In `ExpensesScreenPreview`, pass the new parameters after `onTurnOffBudget = { _, _, _ -> },`:

```kotlin
            assets = ScreenState.Loading,
            openAssets = null,
            onOpenAssetsConsumed = {},
            onOpenAssets = {},
            onRefreshAssets = {},
            onSelectAssetsCurrency = {},
            onCreateAccount = { _, _ -> },
            onSaveAccount = { _, _, _, _ -> },
            onDeleteAccount = { _, _ -> },
            onRestoreAccount = {},
            onAssetsErrorShown = {},
```

- [ ] **Step 9: The parity exceptions**

Append to `tools/lint/parity_exceptions.txt`, after the last `ExpensesChatCardTest.kt` line:

```
ExpensesChatCardTest.kt: the balance card shows the account line and the net, and Open opens Assets — Compose UI test; the web has no component tests
ExpensesChatCardTest.kt: the net-worth card shows the net, the split and the change — Compose UI test; the web has no component tests
ExpensesChatCardTest.kt: a net-worth card parses its params, and another Expenses card is not one — ported to web in task 6 of the accounts plan
ExpensesAppEntryTest.kt: view=assets, an account id or a net-worth card opens the Assets view — ported to web in task 6 of the accounts plan
```

`AssetsLogicTest.kt`, `AccountSheetTest.kt` and the new `ExpensesScreenTest.kt` tests need no line: no web file names those files yet (`ExpensesScreenTest.kt` never), so the lint does not check them. Task 6 pairs `AssetsLogicTest.kt` and `AssetsViewModelTest.kt` and removes the two "ported to web" lines.

- [ ] **Step 10: Run everything for this task**

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, so `web/src/generated/strings` carries the new strings.
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest lintDebug :app:testDebugUnitTest --tests '*AppEntryConformance*' --console=plain -q`. Expected: PASS, Phase 1's screen tests included (the switch is one more item between the title and the month).
Run: `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py` and `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean.
Run: `cd web && npm run typecheck`. Expected: PASS (only generated strings changed there).

If `assertIsFocused` fails under Robolectric (a sheet is its own window), keep the focus request, replace the assertion with `balance.assertIsDisplayed()`, and confirm focus on the device in Task 7.

- [ ] **Step 11: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/AssetsLogic.kt apps/expenses/ui/src/main/kotlin/AssetsView.kt apps/expenses/ui/src/main/kotlin/AccountSheet.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt apps/expenses/ui/src/main/kotlin/CategoriesSheet.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/test/kotlin/AssetsLogicTest.kt apps/expenses/ui/src/test/kotlin/AccountSheetTest.kt apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/test/kotlin/ExpensesRouteTest.kt apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt tools/lint/parity_exceptions.txt web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses-ui): the Assets view on Android: the switch, the net-worth hero, accounts and their sheet, and the net-worth card

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Web parity — the Assets view, the account sheet and the net-worth card

**Files:**
- Create: `web/src/apps/expenses/AssetsController.ts`, `web/src/apps/expenses/AssetsView.tsx`, `web/src/apps/expenses/AccountSheet.tsx`, `web/src/apps/expenses/NetWorthChatCard.tsx`
- Modify: `web/src/apps/expenses/expensesLogic.ts`, `ExpensesScreen.tsx`, `ExpensesChatCard.tsx`, `ExpensesAppEntry.ts`, `CategoriesSheet.tsx`, `ExpenseEditorSheet.tsx`, `tools/lint/parity_exceptions.txt`
- Test: `web/src/apps/expenses/AssetsController.test.ts` (new), `web/src/apps/expenses/expensesLogic.test.ts`

**Interfaces:**
- Consumes (Tasks 4–5): the `ExpensesApi` account methods and types; the generated strings; every Kotlin name in Task 5's Produces, which this task ports one for one.
- Produces (nothing later depends on it but Task 7's gates):
  - `expensesLogic.ts`: `ASSET`, `DEBT`, `ASSET_TYPES`, `DEBT_TYPES`, `ACCOUNT_NAME_MAX`, `typesOf`, `typeLabelKey`, `accountGlyph`, `parseBalance`, `AccountDraft`, `defaultAccountType`, `accountDraftNew`, `accountDraftOf`, `accountDraftWithKind`, `accountDraftValid`, `accountDraftToInput`, `accountDraftToEdit`, `accountDraftToBalance`, `accountDetailsChanged`, `accountBalanceChanged`, `SparkPoint`, `sparkline`, `countedAmount`, `signedMoney`, `assetAccounts`, `debtAccounts`, `newAccountCurrency`, `shortDate`, `NetWorthCard`, `netWorthCardOf`, `AssetsTarget`, `assetsTargetOf`.
  - `AssetsController` (AssetsViewModel.kt): `open(preferred)`, `refresh()`, `selectCurrency(code)`, `createAccount(input, onSuccess?)`, `saveAccount(id, edit, balance, onSuccess?)`, `deleteAccount(id, onDeleted?)`, `restoreAccount(d)`, `errorShown()`.
  - `AssetsView.tsx`: `ExpensesView`, `ViewSwitch`, `CurrencyChips`, `AssetsPane`. `AccountSheet.tsx`: `AccountSheet`. `NetWorthChatCard.tsx`: `NetWorthChatCard`. `ExpensesScreen.tsx`: `AccountEditor`.

- [ ] **Step 1: Write the failing tests**

Create `web/src/apps/expenses/AssetsController.test.ts`:

```ts
// AssetsViewModelTest.kt
import { expect, test } from "vitest";
import { addMonths } from "@/platform/dates";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { AssetsController } from "./AssetsController";
import { createExpensesApi, type AccountDeleted, type AccountOut, type AssetsOut } from "./expensesApi";

const VCB_ID = "a".repeat(24);
const ASSETS = "/v1/apps/expenses/assets";
const ACCOUNTS = "/v1/apps/expenses/accounts";
const clock = () => "2026-10-05";

const account = (currency: string): AccountOut => ({
  id: VCB_ID, name: "VCB", emoji: null, kind: "asset", type: "bank", currency, balance: "12000", balance_date: "2026-10-01",
});
// The twelve month-ends, 2025-11 to 2026-10; only October has a point.
const MONTHS = Array.from({ length: 12 }, (_, i) => ({ month: addMonths("2025-11", i), net: i === 11 ? "12000" : null }));
/** One currency's view, in the currency asked for. */
const assets = (currency: string): AssetsOut => ({
  currencies: ["USD", "VND"], currency, net: "12000", assets_total: "12000", debts_total: "0", change_vs_last_month: null,
  months: MONTHS, accounts: [account(currency)],
});
// What DELETE answers: the account and its whole history, oldest first.
const DELETED: AccountDeleted = {
  id: VCB_ID, account: account("USD"), created_at: "2026-09-01T08:00:00Z",
  snapshots: [{ date: "2026-09-01", balance: "10000" }, { date: "2026-10-01", balance: "12000" }],
};

const data = (c: AssetsController): Extract<ScreenState<AssetsOut>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};

/** Answers every GET in the currency it asks for (USD when none) and every write with `write`; logs each request as
 *  "METHOD path?query body". */
async function server(write: unknown = account("USD")) {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    return json(200, req.method === "GET" ? assets(url.searchParams.get("currency") ?? "USD") : write);
  });
  return {
    c: new AssetsController(createExpensesApi(http), clock),
    log,
    gets: () => log.filter((l) => l.startsWith("GET")),
    writes: () => log.filter((l) => !l.startsWith("GET")),
  };
}

test("the first open asks for the Spending view's currency and sends the device's day", async () => {
  const { c, log } = await server();
  c.open("VND");
  await flush();
  c.open("USD");
  await flush();
  expect(log).toEqual([`GET ${ASSETS}?currency=VND&today=2026-10-05`]);
  expect(data(c).value.currency).toBe("VND");
  expect(data(c).value.months).toHaveLength(12);
});

test("a chosen currency is asked for on every reload", async () => {
  const { c, log } = await server();
  c.open(null);
  await flush();
  c.selectCurrency("VND");
  await flush();
  c.refresh();
  await flush();
  expect(log).toEqual([
    `GET ${ASSETS}?today=2026-10-05`,
    `GET ${ASSETS}?currency=VND&today=2026-10-05`,
    `GET ${ASSETS}?currency=VND&today=2026-10-05`,
  ]);
  expect(data(c).value.currency).toBe("VND");
});

test("creating an account posts it, then shows its currency", async () => {
  const { c, log } = await server(account("EUR"));
  c.open("USD");
  await flush();
  let created = false;
  c.createAccount(
    { name: "Cash", emoji: null, kind: "asset", type: "cash", currency: "EUR", balance: "20", as_of: "2026-10-05" },
    () => (created = true),
  );
  await flush();
  expect(log).toEqual([
    `GET ${ASSETS}?currency=USD&today=2026-10-05`,
    `POST ${ACCOUNTS} {"name":"Cash","emoji":null,"kind":"asset","type":"cash","currency":"EUR","balance":"20","as_of":"2026-10-05"}`,
    `GET ${ASSETS}?currency=EUR&today=2026-10-05`,
  ]);
  expect(created).toBe(true);
  expect(data(c).value.currency).toBe("EUR");
});

test("saving sends only what changed: the details, the balance, or both", async () => {
  const { c, gets, writes } = await server();
  c.open("USD");
  await flush();
  const edit = { name: "VCB Gold", emoji: null, kind: "asset", type: "bank" };
  const balance = { balance: "13000", as_of: "2026-10-05" };
  const details = `PUT ${ACCOUNTS}/${VCB_ID} {"name":"VCB Gold","emoji":null,"kind":"asset","type":"bank"}`;
  const newBalance = `PUT ${ACCOUNTS}/${VCB_ID}/balance {"balance":"13000","as_of":"2026-10-05"}`;

  c.saveAccount(VCB_ID, edit, null);
  await flush();
  expect(writes()).toEqual([details]);

  c.saveAccount(VCB_ID, null, balance);
  await flush();
  expect(writes()).toEqual([details, newBalance]);

  c.saveAccount(VCB_ID, edit, balance);
  await flush();
  expect(writes()).toEqual([details, newBalance, details, newBalance]);
  // The first load, then one reload per save.
  expect(gets()).toHaveLength(4);
});

test("a save with nothing changed sends nothing and still succeeds", async () => {
  const { c, log } = await server();
  c.open("USD");
  await flush();
  let done = false;
  c.saveAccount(VCB_ID, null, null, () => (done = true));
  await flush();
  expect(done).toBe(true);
  expect(log).toEqual([`GET ${ASSETS}?currency=USD&today=2026-10-05`]);
});

test("deleting hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, gets, writes } = await server(DELETED);
  c.open("USD");
  await flush();
  let got: AccountDeleted | null = null;
  c.deleteAccount(VCB_ID, (d) => (got = d));
  await flush();
  expect(got!.snapshots.map((s) => s.date)).toEqual(["2026-09-01", "2026-10-01"]);

  c.restoreAccount(got!);
  await flush();
  expect(writes()).toEqual([`DELETE ${ACCOUNTS}/${VCB_ID}`, `POST ${ACCOUNTS}/${VCB_ID}/restore ${JSON.stringify(DELETED)}`]);
  expect(gets()).toHaveLength(3);
});

test("a failed save keeps the view and carries the plugin message, and runs no callback", async () => {
  const { http } = await fakeHttp((req) =>
    req.method === "GET" ? json(200, assets("USD")) : envelope("expenses_future_date", 422));
  const c = new AssetsController(createExpensesApi(http), clock);
  c.open("USD");
  await flush();
  let done = false;

  c.saveAccount(VCB_ID, null, { balance: "1", as_of: "2026-10-09" }, () => (done = true));
  await flush();

  const state = data(c);
  expect(state.value.accounts.map((a) => a.id)).toEqual([VCB_ID]);
  expect(state.error).toEqual({ key: "expenses_future_date" });
  expect(done).toBe(false);
});

test("a first load that fails is Error, and open retries it", async () => {
  let fail = true;
  const { http } = await fakeHttp(() => (fail ? envelope("internal_error", 500) : json(200, assets("USD"))));
  const c = new AssetsController(createExpensesApi(http), clock);

  c.open(null);
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.open(null);
  await flush();
  expect(data(c).value.currency).toBe("USD");
});
```

In `web/src/apps/expenses/expensesLogic.test.ts`, add to the `./expensesLogic` import: `accountBalanceChanged, accountDetailsChanged, accountDraftNew, accountDraftOf, accountDraftToBalance, accountDraftToEdit, accountDraftToInput, accountDraftValid, accountDraftWithKind, accountGlyph, ASSET_TYPES, assetAccounts, assetsTargetOf, countedAmount, DEBT_TYPES, debtAccounts, netWorthCardOf, newAccountCurrency, parseBalance, signedMoney, sparkline, type AccountDraft`; and `type AccountOut` to the `./expensesApi` import. Below the budget card's parse test (the `ExpensesChatCardTest.kt` section):

```ts
test("a net-worth card parses its params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    currency: "VND", net: "10000000", assetsTotal: "12000000", debtsTotal: "2000000", change: "1000000", accountName: "VCB",
    accountBalance: "12000000", event: "balance_set",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "VND", params, id: "c1" };
  expect(netWorthCardOf(card)).toEqual({
    currency: "VND", net: "10000000", assetsTotal: "12000000", debtsTotal: "2000000", change: "1000000", accountName: "VCB",
    accountBalance: "12000000", event: "balance_set", cardId: "c1",
  });
  // No point a month ago: no change line.
  expect(netWorthCardOf({ ...card, params: { ...params, change: "" } })!.change).toBeNull();
  for (const key of Object.keys(params).filter((k) => k !== "change")) {
    expect(netWorthCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  }
  expect(netWorthCardOf({ ...card, params: { ...params, net: "lots" } })).toBeNull();
  // The plain read names no account.
  const read = netWorthCardOf({ ...card, params: { ...params, event: "net_worth", accountName: "", accountBalance: "" } });
  expect([read?.event, read?.accountName]).toEqual(["net_worth", null]);
  const budget = {
    currency: "VND", totalLimit: "1", totalSpent: "0", dailyLeft: "", fromMonth: "2026-10", categoryCount: "1", openBudget: "VND",
    event: "budget_set",
  };
  expect(netWorthCardOf({ ...card, params: budget })).toBeNull();
  expect(netWorthCardOf({ ...card, params: null })).toBeNull();
});
```

At the end of the `ExpensesAppEntryTest.kt` section:

```ts
test("view=assets, an account id or a net-worth card opens the Assets view", () => {
  expect(assetsTargetOf({ view: "assets" })).toEqual({ account: null, currency: null });
  expect(assetsTargetOf({ account: "a1" })).toEqual({ account: "a1", currency: null });
  const card = {
    currency: "VND", net: "8000000", assetsTotal: "10000000", debtsTotal: "2000000", change: "", accountName: "VCB",
    accountBalance: "10000000", event: "balance_set",
  };
  expect(assetsTargetOf(card)).toEqual({ account: null, currency: "VND" });
  expect(assetsTargetOf({ ...card, event: "net_worth" })).toEqual({ account: null, currency: "VND" });
  expect(assetsTargetOf({})).toBeNull();
  expect(assetsTargetOf({ expenseId: "e1", currency: "USD", event: "logged" })).toBeNull();
  expect(assetsTargetOf({ openBudget: "VND", currency: "VND", event: "budget_set" })).toBeNull();
});
```

And a new section at the end of the file:

```ts
// AssetsLogicTest.kt
const TODAY = "2026-10-05";
const VCB: AccountOut = {
  id: "a1", name: "VCB", emoji: null, kind: "asset", type: "bank", currency: "VND", balance: "12000000.00", balance_date: "2026-10-01",
};

test("a balance is a number of at least 0 with up to two decimals", () => {
  expect(parseBalance(" 12,5 ")).toBe("12.5");
  expect(parseBalance("0")).toBe("0");
  expect(parseBalance("12.50")).toBe("12.50");
  expect(parseBalance("007")).toBe("7");
  expect(parseBalance("1234567890123.45")).toBe("1234567890123.45");
  for (const bad of ["12345678901234", "-1", "1.234", "", "12tr"]) expect(parseBalance(bad), bad).toBeNull();
});

test("a new account starts as a bank asset as of today", () => {
  expect(accountDraftNew("asset", "VND", TODAY)).toEqual({
    kind: "asset", type: "bank", emoji: "", name: "", currency: "VND", balance: "", asOf: TODAY,
  });
  expect(accountDraftNew("debt", "VND", TODAY).type).toBe("credit_card");
});

test("switching the kind resets a type the new kind does not have, and keeps other", () => {
  const bank = accountDraftNew("asset", "VND", TODAY);
  expect(accountDraftWithKind(bank, "debt").type).toBe("credit_card");
  expect(accountDraftWithKind(accountDraftWithKind(bank, "debt"), "asset").type).toBe("bank");
  const other = accountDraftWithKind({ ...bank, type: "other" }, "debt");
  expect([other.kind, other.type]).toEqual(["debt", "other"]);
});

test("a draft needs a name, a balance and a type of its kind", () => {
  const vcb: AccountDraft = { kind: "asset", type: "bank", emoji: "", name: "VCB", currency: "VND", balance: "12000000", asOf: TODAY };
  expect(accountDraftValid(vcb)).toBe(true);
  expect(accountDraftValid({ ...vcb, name: "  " })).toBe(false);
  expect(accountDraftValid({ ...vcb, name: "x".repeat(41) })).toBe(false);
  expect(accountDraftValid({ ...vcb, balance: "" })).toBe(false);
  expect(accountDraftValid({ ...vcb, balance: "-5" })).toBe(false);
  expect(accountDraftValid({ ...vcb, type: "loan" })).toBe(false);
  expect(accountDraftValid({ ...vcb, kind: "debt", type: "loan" })).toBe(true);
});

test("an account opens on its own fields and today's date, with the balance without trailing zeros", () => {
  expect(accountDraftOf(VCB, TODAY)).toEqual({
    kind: "asset", type: "bank", emoji: "", name: "VCB", currency: "VND", balance: "12000000", asOf: TODAY,
  });
  const cash = accountDraftOf({ ...VCB, emoji: "💰", balance: "0.50" }, TODAY);
  expect([cash.emoji, cash.balance]).toEqual(["💰", "0.5"]);
});

test("only changed details or a changed balance or date count as changes", () => {
  const seed = accountDraftOf(VCB, TODAY);
  expect(accountDetailsChanged(seed, seed)).toBe(false);
  expect(accountBalanceChanged(seed, seed)).toBe(false);
  expect(accountDetailsChanged({ ...seed, name: "VCB " }, seed)).toBe(false);
  expect(accountDetailsChanged({ ...seed, name: "VCB Gold" }, seed)).toBe(true);
  expect(accountDetailsChanged({ ...seed, emoji: "💳" }, seed)).toBe(true);
  expect(accountDetailsChanged(accountDraftWithKind(seed, "debt"), seed)).toBe(true);
  expect(accountBalanceChanged({ ...seed, balance: "12000000.00" }, seed)).toBe(false);
  expect(accountBalanceChanged({ ...seed, balance: "13000000" }, seed)).toBe(true);
  expect(accountBalanceChanged({ ...seed, asOf: "2026-10-04" }, seed)).toBe(true);
  expect(accountDetailsChanged({ ...seed, balance: "13000000" }, seed)).toBe(false);
});

test("the body sends the trimmed name, a missing emoji as null, and a plain balance", () => {
  const draft: AccountDraft = {
    kind: "debt", type: "credit_card", emoji: "", name: " Visa ", currency: "USD", balance: "1,5", asOf: TODAY,
  };
  expect(accountDraftToInput(draft)).toEqual({
    name: "Visa", emoji: null, kind: "debt", type: "credit_card", currency: "USD", balance: "1.5", as_of: TODAY,
  });
  expect(accountDraftToEdit(draft)).toEqual({ name: "Visa", emoji: null, kind: "debt", type: "credit_card" });
  expect(accountDraftToBalance(draft)).toEqual({ balance: "1.5", as_of: TODAY });
  expect(accountDraftToEdit({ ...draft, emoji: "💳" }).emoji).toBe("💳");
});

test("each type has its own glyph, and an emoji wins over it", () => {
  expect(ASSET_TYPES.map((type) => accountGlyph("asset", type))).toEqual(["💵", "🏦", "📱", "🐷", "📈", "🏠", "💼"]);
  expect(DEBT_TYPES.map((type) => accountGlyph("debt", type))).toEqual(["💳", "🧾", "📄"]);
  expect(accountGlyph("asset", "other", "🚗")).toBe("🚗");
  expect(accountGlyph("asset", "crypto")).toBe("💼");
});

test("the sparkline spreads the months evenly and scales between the lowest and highest net", () => {
  const points = sparkline(["-100", "0", "100", "300"]).map((p) => p!);
  [0, 1 / 3, 2 / 3, 1].forEach((x, i) => expect(points[i].x).toBeCloseTo(x, 6));
  [0, 0.25, 0.5, 1].forEach((y, i) => expect(points[i].y).toBeCloseTo(y, 6));
});

test("a flat sparkline sits in the middle, and months before the first point have none", () => {
  const points = sparkline([null, null, "5", "5"]);
  expect(points.slice(0, 2)).toEqual([null, null]);
  expect(points[2]!.x).toBeCloseTo(2 / 3, 6);
  expect([points[2]!.y, points[3]!.x, points[3]!.y]).toEqual([0.5, 1, 0.5]);
  expect(sparkline([null, null])).toEqual([null, null]);
});

test("the counted figure moves from the old net to the new one in the currency's own digits", () => {
  expect([0, 0.25, 0.5, 1].map((p) => countedAmount("1000000", "2000000", p, "VND"))).toEqual([
    "1000000", "1250000", "1500000", "2000000",
  ]);
  expect(countedAmount("10.00", "10.05", 0.5, "USD")).toBe("10.02");
  expect(countedAmount("0", "12000000.50", 1, "VND")).toBe("12000000.50");
});

test("a rise is signed with a plus, a fall keeps its minus", () => {
  expect(sp(signedMoney("1200000", "VND", "en"))).toBe("+₫1,200,000");
  expect(sp(signedMoney("-30", "USD", "en"))).toBe("-$30.00");
  expect(sp(signedMoney("0", "USD", "en"))).toBe("$0.00");
});

test("the view lists asset accounts, then debt accounts, in the server's order", () => {
  const visa: AccountOut = { ...VCB, id: "a2", name: "Visa", kind: "debt", type: "credit_card" };
  const cash: AccountOut = { ...VCB, id: "a3", name: "Cash", type: "cash" };
  const all = [VCB, visa, cash];
  expect(assetAccounts(all).map((a) => a.name)).toEqual(["VCB", "Cash"]);
  expect(debtAccounts(all).map((a) => a.name)).toEqual(["Visa"]);
});

test("a new account's currency is the Assets chip, else the Spending one, else the locale's", () => {
  expect(newAccountCurrency("EUR", "USD", "en")).toBe("EUR");
  expect(newAccountCurrency(null, "USD", "vi")).toBe("USD");
  expect(newAccountCurrency(null, null, "vi")).toBe("VND");
  expect(newAccountCurrency(null, null, "en")).toBe("USD");
});
```

In `tools/lint/parity_exceptions.txt`, delete the two lines ending "ported to web in task 6 of the accounts plan": they are ported now, and a stale exception fails the lint.

Run: `cd web && npx vitest run src/apps/expenses`. Expected: FAIL (`./AssetsController` and the new logic exports missing).

- [ ] **Step 2: The logic, in `expensesLogic.ts`**

Add `AccountEdit`, `AccountIn`, `AccountOut` and `BalanceIn` to the `./expensesApi` type import. Append:

```ts
/** AssetsLogic.kt: the two kinds, and each one's types in chip order (apps/expenses/service/accounts.py holds the same). */
export const ASSET = "asset";
export const DEBT = "debt";
export const ASSET_TYPES = ["cash", "bank", "ewallet", "savings", "investment", "property", "other"] as const;
export const DEBT_TYPES = ["credit_card", "loan", "other"] as const;
/** The server's name bound (apps/expenses/service/models.py AccountName): 1..40 characters. */
export const ACCOUNT_NAME_MAX = 40;

export const typesOf = (kind: string): readonly string[] => (kind === DEBT ? DEBT_TYPES : ASSET_TYPES);

const KNOWN_TYPES = new Set<string>([...ASSET_TYPES, ...DEBT_TYPES]);
/** A type's label key; a type this build does not know reads as Other. */
export const typeLabelKey = (type: string): string => `expenses_account_type_${KNOWN_TYPES.has(type) ? type : "other"}`;

const GLYPHS = new Map<string, string>([
  ["cash", "💵"], ["bank", "🏦"], ["ewallet", "📱"], ["savings", "🐷"], ["investment", "📈"], ["property", "🏠"],
  ["credit_card", "💳"], ["loan", "🧾"],
]);
/** AssetsLogic.kt accountGlyph (plan 1 deviation 7): the emoji, else the type's glyph; another type reads as its kind's other. */
export const accountGlyph = (kind: string, type: string, emoji: string | null = null): string =>
  emoji ?? GLYPHS.get(type) ?? (kind === DEBT ? "📄" : "💼");

/**
 * AssetsLogic.kt parseBalance (plan 1 deviation 2): at least 0, two decimals, 13 digits before the point, written plain
 * as BigDecimal.toPlainString does ("007" is "7", "12." is "12"). "," reads as the point. null when it is not one.
 */
export function parseBalance(text: string): string | null {
  const typed = text.trim().replaceAll(",", ".");
  if (!/^\d+(\.\d{0,2})?$/.test(typed)) return null;
  const [whole, fraction = ""] = typed.split(".");
  const digits = whole.replace(/^0+(?=\d)/, "");
  if (digits.length > 13) return null;
  return fraction === "" ? digits : `${digits}.${fraction}`;
}

/** What the account sheet's fields hold, as typed (AssetsLogic.kt AccountDraft). `asOf` is "YYYY-MM-DD". */
export type AccountDraft = {
  kind: string; type: string; emoji: string; name: string; currency: string; balance: string; asOf: string;
};

export const defaultAccountType = (kind: string): string => (kind === DEBT ? "credit_card" : "bank");

/** A new account (spec §4.3): a bank asset, or a credit-card debt, as of today. */
export const accountDraftNew = (kind: string, currency: string, today: string): AccountDraft => ({
  kind, type: defaultAccountType(kind), emoji: "", name: "", currency, balance: "", asOf: today,
});

/**
 * `a` as the sheet opens it: its own fields, and today as the as-of date, so Save with nothing changed sends nothing.
 * The balance without trailing zeros, as the budget editor shows a limit: "12000000.00" reads "12000000".
 */
export const accountDraftOf = (a: AccountOut, today: string): AccountDraft => ({
  kind: a.kind, type: a.type, emoji: a.emoji ?? "", name: a.name, currency: a.currency, balance: shownLimit(a.balance), asOf: today,
});

/** The other kind: a type it does not have goes back to its default; other is in both, so it stays. */
export const accountDraftWithKind = (d: AccountDraft, kind: string): AccountDraft =>
  ({ ...d, kind, type: typesOf(kind).includes(d.type) ? d.type : defaultAccountType(kind) });

export function accountDraftValid(d: AccountDraft): boolean {
  const name = d.name.trim().length;
  return name >= 1 && name <= ACCOUNT_NAME_MAX && parseBalance(d.balance) !== null && typesOf(d.kind).includes(d.type)
    && CURRENCY.test(d.currency);
}

const emojiOrNull = (emoji: string): string | null => (emoji.trim() === "" ? null : emoji);

/** The wire bodies; only for a valid draft. */
export const accountDraftToInput = (d: AccountDraft): AccountIn => ({
  name: d.name.trim(), emoji: emojiOrNull(d.emoji), kind: d.kind, type: d.type, currency: d.currency,
  balance: parseBalance(d.balance)!, as_of: d.asOf,
});
export const accountDraftToEdit = (d: AccountDraft): AccountEdit =>
  ({ name: d.name.trim(), emoji: emojiOrNull(d.emoji), kind: d.kind, type: d.type });
export const accountDraftToBalance = (d: AccountDraft): BalanceIn => ({ balance: parseBalance(d.balance)!, as_of: d.asOf });

/** Whether Save sends PUT /accounts/{id}: what the server would store differs from what `seed` opened with. */
export function accountDetailsChanged(d: AccountDraft, seed: AccountDraft): boolean {
  const a = accountDraftToEdit(d);
  const b = accountDraftToEdit(seed);
  return a.name !== b.name || a.emoji !== b.emoji || a.kind !== b.kind || a.type !== b.type;
}

/** Whether Save sends PUT /balance: another day, or another amount ("12" and "12.00" are one). */
export function accountBalanceChanged(d: AccountDraft, seed: AccountDraft): boolean {
  const now = parseBalance(d.balance);
  const before = parseBalance(seed.balance);
  if (now === null || before === null) return true;
  return d.asOf !== seed.asOf || compareDecimals(decimalOf(now)!, decimalOf(before)!) !== 0;
}

/** A sparkline point (AssetsLogic.kt SparkPoint): x across 0..1 by month, y from 0 (the lowest net) to 1 (the highest). */
export type SparkPoint = { x: number; y: number };

/**
 * The hero's 12 month-ends as points (AssetsLogic.kt sparkline). A layout fraction, so a float is right here (Global
 * Constraints). A month with no net yet has none, so the line starts at the first point; a flat line sits at the middle.
 */
export function sparkline(nets: readonly (string | null)[]): (SparkPoint | null)[] {
  const values = nets.map((n) => (n === null ? null : Number(n)));
  const present = values.filter((v): v is number => v !== null);
  if (present.length === 0) return values.map(() => null);
  const low = Math.min(...present);
  const span = Math.max(...present) - low;
  const last = Math.max(nets.length - 1, 1);
  return values.map((v, i) => (v === null ? null : { x: i / last, y: span === 0 ? 0.5 : (v - low) / span }));
}

/** BigDecimal.setScale(scale, HALF_EVEN). */
function roundHalfEven(d: Decimal, scale: number): Decimal {
  if (d.scale <= scale) return { unscaled: unscaledAt(d, scale), scale };
  const divisor = TEN ** BigInt(d.scale - scale);
  const negative = d.unscaled < ZERO;
  const magnitude = negative ? -d.unscaled : d.unscaled;
  let quotient = magnitude / divisor;
  const twice = (magnitude % divisor) * BigInt(2);
  if (twice > divisor || (twice === divisor && quotient % BigInt(2) === BigInt(1))) quotient += BigInt(1);
  return { unscaled: negative ? -quotient : quotient, scale };
}

/** Java's Currency.defaultFractionDigits through Intl: VND and JPY 0, USD 2; a code Intl does not know, 2. */
const fractionDigitsOf = (currency: string): number => (KNOWN_CURRENCIES.has(currency)
  ? new Intl.NumberFormat("en-US", { style: "currency", currency }).resolvedOptions().maximumFractionDigits ?? 2
  : 2);

/**
 * AssetsLogic.kt countedAmount: the net partway through counting from `from` to `to` (spec §4.6), in thousandths of the
 * way, exactly, then rounded half to even to the currency's own digits. `progress` 1 is exactly `to`.
 */
export function countedAmount(from: string, to: string, progress: number, currency: string): string {
  if (progress >= 1) return to;
  const a = decimalOf(from) ?? DECIMAL_ZERO;
  const b = decimalOf(to) ?? DECIMAL_ZERO;
  const scale = Math.max(a.scale, b.scale, 0);
  const start = unscaledAt(a, scale);
  // start × 1000 + (end − start) × thousandths: the value at scale + 3, with no rounding yet.
  const exact = start * BigInt(1000) + (unscaledAt(b, scale) - start) * BigInt(Math.round(progress * 1000));
  return plainOf(roundHalfEven({ unscaled: exact, scale: scale + 3 }, fractionDigitsOf(currency)));
}

/** The change line's figure: a "+" before a rise; formatMoney writes a fall's minus itself. */
export const signedMoney = (amount: string, currency: string, locale: string): string =>
  `${isPositive(amount) ? "+" : ""}${formatMoney(amount, currency, locale)}`;

/** The server lists assets first, then debts (spec §1.1); each group keeps that order. Not an asset is a debt, as the net counts. */
export const assetAccounts = (accounts: readonly AccountOut[]): AccountOut[] => accounts.filter((a) => a.kind === ASSET);
export const debtAccounts = (accounts: readonly AccountOut[]): AccountOut[] => accounts.filter((a) => a.kind !== ASSET);

/** A new account's currency (spec §4.3): the Assets view's chip, else the Spending view's, else the locale's. */
export const newAccountCurrency = (assets: string | null, spending: string | null, locale: Locale): string =>
  assets ?? spending ?? defaultCurrency([], locale);

const SHORT_DATES = new Map<string, Intl.DateTimeFormat>();
/** "Oct 1" / "1 thg 10" (AssetsView.kt shortDate): the language's own month-and-day form, never a hand-built string. */
export function shortDate(day: string, locale: string): string {
  let format = SHORT_DATES.get(locale);
  if (format === undefined) {
    format = new Intl.DateTimeFormat(locale, { month: "short", day: "numeric", timeZone: "UTC" });
    SHORT_DATES.set(locale, format);
  }
  return format.format(new Date(`${day}T00:00:00Z`));
}

/** What the account tools put in their card (apps/expenses/service/tools.py `_net_worth_card`, ExpensesChatCard.kt). */
export type NetWorthCard = {
  currency: string; net: string; assetsTotal: string; debtsTotal: string;
  // null without last month's point; the account names null on the plain read.
  change: string | null; accountName: string | null; accountBalance: string | null;
  event: "net_worth" | "account_created" | "balance_set"; cardId: string | null;
};

const NET_WORTH_EVENTS: readonly string[] = ["net_worth", "account_created", "balance_set"];

/** A net-worth card with every field readable, else null (and the entry falls back to the default card). */
export function netWorthCardOf(card: components["schemas"]["ChatCard"]): NetWorthCard | null {
  const p = card.params ?? {};
  const event = p.event;
  if (event !== "net_worth" && event !== "account_created" && event !== "balance_set") return null;
  const currency = p.currency || null;
  const net = decimalOrNull(p.net);
  const assetsTotal = decimalOrNull(p.assetsTotal);
  const debtsTotal = decimalOrNull(p.debtsTotal);
  // "" means none; anything else must be a number.
  const change = p.change ? decimalOrNull(p.change) : null;
  const accountBalance = p.accountBalance ? decimalOrNull(p.accountBalance) : null;
  const accountName = p.accountName || null;
  if (currency === null || net === null || assetsTotal === null || debtsTotal === null || (p.change && change === null)
    || (p.accountBalance && accountBalance === null)) {
    return null;
  }
  // A write's card names its account.
  if (event !== "net_worth" && (accountName === null || accountBalance === null)) return null;
  return { currency, net, assetsTotal, debtsTotal, change, accountName, accountBalance, event, cardId: card.id ?? null };
}

/** ExpensesAppEntry.kt AssetsTarget (plan 1 deviation 1): an account to open once loaded, and the first open's currency. */
export type AssetsTarget = { account: string | null; currency: string | null };

/** `view=assets`, an `account` param, or a net-worth card's params; anything else opens Spending. */
export function assetsTargetOf(params: Readonly<Record<string, string>>): AssetsTarget | null {
  const card = NET_WORTH_EVENTS.includes(params.event ?? "");
  if (params.view !== "assets" && !params.account && !card) return null;
  return { account: params.account || null, currency: params.currency || null };
}
```

`KNOWN_CURRENCIES`, `CURRENCY`, `decimalOf`, `compareDecimals`, `unscaledAt`, `plainOf`, `shownLimit`, `decimalOrNull`, `isPositive`, `DECIMAL_ZERO`, `ZERO` and `TEN` are the module's own, defined above.

- [ ] **Step 3: `AssetsController.ts`**

```ts
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { AccountDeleted, AccountEdit, AccountIn, AssetsOut, BalanceIn, ExpensesApi } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";

/**
 * AssetsViewModel.kt, line for line: the Assets view (spec §4.1), one currency's net worth as the server computes it.
 * Nothing is summed here: a write reloads the view, so the screen and the server cannot disagree about a net.
 */
export class AssetsController extends PluginController<AssetsOut> {
  // The currency asked for: the first open's, then the one the view shows or the user picked.
  private currency: string | null = null;
  private opened = false;
  // The write in flight, if any; see mutate().
  private writing = false;

  constructor(
    private readonly api: ExpensesApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
  ) {
    super(EXPENSES_MESSAGES);
  }

  /** One copy for offline (Plan 5): the view as last loaded, whichever currency it showed. */
  protected override snapshotKey(): string | null {
    return "expenses:assets";
  }

  /** The view came on screen. The first open asks for `preferred` (the Spending view's currency, or a card's); a later
   *  one keeps the view's own. Loads unless content stands or a load is in flight. */
  open(preferred: string | null): void {
    if (!this.opened) {
      this.opened = true;
      this.currency = preferred;
    }
    this.refreshIfUnloaded();
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  selectCurrency(code: string): void {
    this.currency = code;
    this.refresh();
  }

  /** The view then shows the new account's currency. */
  createAccount(input: AccountIn, onSuccess?: () => void): void {
    this.mutate(async () => {
      await this.api.createAccount(input);
      this.currency = input.currency;
    }, onSuccess);
  }

  /** Only what changed (spec §4.3), each null when unchanged; neither is a save that succeeds without a request. */
  saveAccount(id: string, edit: AccountEdit | null, balance: BalanceIn | null, onSuccess?: () => void): void {
    if (edit === null && balance === null) {
      onSuccess?.();
      return;
    }
    this.mutate(async () => {
      if (edit !== null) await this.api.editAccount(id, edit);
      if (balance !== null) await this.api.setBalance(id, balance);
    }, onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores exactly that. */
  deleteAccount(id: string, onDeleted?: (d: AccountDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteAccount(id);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreAccount(d: AccountDeleted): void {
    this.mutate(async () => void (await this.api.restoreAccount(d)));
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    const asked = this.currency;
    void this.launchLoad(async (signal) => {
      const page = await this.api.assets(asked, this.today());
      if (signal.aborted) return;
      // The server may answer another currency (none left in the asked one): the view follows it.
      this.currency = page.currency;
      // Keep an error a mutation raised while this load was in flight.
      this.updateState((s) => ({ kind: "data", value: page, error: s.kind === "data" ? s.error : undefined }));
    }, { reload });
  }

  /** As ExpensesController's: one at a time, refused offline before the flag is taken, reloading only on success. */
  private mutate(call: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    if (this.writing || this.refusedOffline()) return;
    this.writing = true;
    void this.guarded(async (signal) => {
      try {
        await call(signal);
      } finally {
        this.writing = false;
      }
      if (signal.aborted) return;
      onSuccess?.();
      this.load(false);
    });
  }
}
```

- [ ] **Step 4: The views: `AssetsView.tsx`, `AccountSheet.tsx`, `NetWorthChatCard.tsx`**

In `ExpenseEditorSheet.tsx`, change `function CurrencySelect` to `export function CurrencySelect`. In `CategoriesSheet.tsx`, change `EmojiField`'s `fallback` to take an emoji too (plan 1 deviation 7):

```tsx
export function EmojiField({ emoji, onEmoji, fallback }: {
  emoji: string;
  onEmoji(e: string): void;
  fallback: IconName | { emoji: string };
}) {
```

and inside its fallback `motion.span`, replace `<Icon name={fallback} />` with:

```tsx
            {typeof fallback === "string" ? <Icon name={fallback} /> : <span className="text-title-large">{fallback.emoji}</span>}
```

Create `web/src/apps/expenses/AssetsView.tsx`:

```tsx
"use client";
import { useEffect, useState } from "react";
import { animate, AnimatePresence, motion, useReducedMotion } from "motion/react";
import { monthName } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, RaisedCard, Separator } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { itemMotion, medium } from "@/platform/ui/motion";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import type { AccountOut, AssetsOut } from "./expensesApi";
import {
  ASSET, accountGlyph, assetAccounts, countedAmount, DEBT, debtAccounts, formatMoney, shortDate, signedMoney, sparkline,
  type SparkPoint,
} from "./expensesLogic";

/** The two views under the large title (ExpensesScreen.kt ExpensesView), in the switch's order. */
export type ExpensesView = "spending" | "assets";

/** Where a row's text starts: the row's 16px inset, the 40px tile, the 12px gap. The separator lines up on it. */
const TEXT_INDENT = 68;

/** The sparkline's own coordinates, stretched to the card's width; the padding keeps the round caps inside. */
const W = 100;
const H = 48;
const PAD = 4;

/** "Spending | Assets" (ExpensesScreen.kt ViewSwitch, spec §4.1): each view draws it with its own segment selected. */
export function ViewSwitch({ view, onView }: { view: ExpensesView; onView(v: ExpensesView): void }) {
  const { t } = useT();
  return (
    <CapsuleSegmentedControl<ExpensesView>
      options={[{ value: "spending", label: t("expenses_view_spending") }, { value: "assets", label: t("expenses_view_assets") }]}
      selected={view}
      onSelect={onView}
    />
  );
}

/** A chip per currency, only when there are two or more (ExpensesScreen.kt CurrencyChips); each view has its own. */
export function CurrencyChips({ codes, selected, onSelect }: {
  codes: readonly string[];
  selected: string | null;
  onSelect(code: string): void;
}) {
  const { t } = useT();
  return (
    <AnimatedRow shown={codes.length >= 2}>
      <div role="radiogroup" aria-label={t("expenses_field_currency")} className="flex gap-2 overflow-x-auto pb-2">
        {codes.map((code) => (
          <CapsuleChip key={code} single selected={code === selected} onClick={() => onSelect(code)} label={code} />
        ))}
      </div>
    </AnimatedRow>
  );
}

/**
 * The Assets view (AssetsView.kt AssetsPane, spec §4.2): the large title and the switch, then the view's own state.
 * Both stay while it loads or fails, so the user can switch back. Data is the chips and the hero, the Assets and Debts
 * groups, and "＋ Add account"; with no account, the empty state.
 *
 * @param onAdd opens the account sheet for a new account of that kind.
 */
export function AssetsPane({ state, refreshing, onView, onRefresh, onSelectCurrency, onOpenAccount, onAdd }: {
  state: ScreenState<AssetsOut>;
  refreshing: boolean;
  onView(v: ExpensesView): void;
  onRefresh(): void;
  onSelectCurrency(code: string): void;
  onOpenAccount(account: AccountOut): void;
  onAdd(kind: string): void;
}) {
  const { t } = useT();
  return (
    <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
      <div className="relative flex flex-1 flex-col">
        <LargeTitle>{t("expenses_title")}</LargeTitle>
        <div className="px-4">
          <ViewSwitch view="assets" onView={onView} />
        </div>
        <ScreenContent state={state} onRetry={onRefresh} inlineError={false}>
          {(content) => <AssetsBody content={content} onSelectCurrency={onSelectCurrency} onOpenAccount={onOpenAccount} onAdd={onAdd} />}
        </ScreenContent>
      </div>
    </PullToRefresh>
  );
}

function AssetsBody({ content, onSelectCurrency, onOpenAccount, onAdd }: {
  content: AssetsOut;
  onSelectCurrency(code: string): void;
  onOpenAccount(account: AccountOut): void;
  onAdd(kind: string): void;
}) {
  const { t } = useT();
  const empty = content.currencies.length === 0;
  const groups = [
    { key: "assets", title: t("expenses_assets_title"), rows: assetAccounts(content.accounts) },
    { key: "debts", title: t("expenses_debts_title"), rows: debtAccounts(content.accounts) },
  ];
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        {empty && (
          <motion.div key="empty" {...itemMotion} className="flex flex-1 flex-col justify-center">
            <AssetsEmpty onAdd={onAdd} />
          </motion.div>
        )}
        {!empty && (
          // No gap: hidden chips must leave none.
          <motion.div key="summary" {...itemMotion} className="flex flex-col px-4">
            <CurrencyChips codes={content.currencies} selected={content.currency} onSelect={onSelectCurrency} />
            <NetWorthHero content={content} />
          </motion.div>
        )}
        {/* "assets" and "debts" are never an ObjectId, so they cannot collide with a row's key. A kind change moves the
            row between the groups. */}
        {!empty && groups.filter((g) => g.rows.length > 0).map((g) => (
          <motion.div key={g.key} {...itemMotion}>
            <SectionHeader>{g.title}</SectionHeader>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {g.rows.map((account, i) => (
                  <motion.div key={account.id} {...itemMotion}>
                    <AccountRow account={account} separator={i > 0} onOpen={() => onOpenAccount(account)} />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        ))}
        {!empty && (
          <motion.div key="add" {...itemMotion} className="pt-8 pb-4">
            <InsetGroup>
              {/* The plus is a symbol, the same in every language; the words are the string. */}
              <InsetRow title={`＋ ${t("expenses_account_add")}`} onClick={() => onAdd(ASSET)} />
            </InsetGroup>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/** No account yet (spec §4.2): an asset or a debt, each opening the sheet on that kind. */
function AssetsEmpty({ onAdd }: { onAdd(kind: string): void }) {
  const { t } = useT();
  const kinds = [{ kind: ASSET, label: t("expenses_account_kind_asset") }, { kind: DEBT, label: t("expenses_assets_empty_debt") }];
  return (
    <div className="flex flex-col items-center">
      <IllustratedState pose="present" title={t("expenses_assets_empty_title")} body={t("expenses_assets_empty_body")} />
      <div className="flex gap-2 pb-4">
        {kinds.map(({ kind, label }) => (
          // A 40px tonal pill inside a 48px target, as Material's FilledTonalButton in its touch box.
          <button key={kind} type="button" onClick={() => onAdd(kind)} className="flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint-soft px-5 text-label-large text-tint">{label}</span>
          </button>
        ))}
      </div>
    </div>
  );
}

/**
 * The hero (AssetsView.kt NetWorthHero): "Net worth", the net counting to its value, the change since the end of last
 * month, the 12-month sparkline, then the split. One image to assistive tech, its label the whole sentence.
 */
function NetWorthHero({ content }: { content: AssetsOut }) {
  const { t, locale } = useT();
  const currency = content.currency;
  if (currency === null) return null;
  const title = t("expenses_assets_net_worth");
  const net = formatMoney(content.net, currency, locale);
  // The month before the current one is the second-last point's.
  const previous = content.months.at(-2)?.month ?? null;
  const change = content.change_vs_last_month !== null && previous !== null
    ? t("expenses_assets_change", signedMoney(content.change_vs_last_month, currency, locale), monthName(previous, locale))
    : null;
  const split = t(
    "expenses_assets_split",
    formatMoney(content.assets_total, currency, locale),
    formatMoney(content.debts_total, currency, locale),
  );
  const description = [title, net, change, split].filter((s) => s !== null).join(". ");
  return (
    <div role="img" aria-label={description} className="py-2">
      {/* No gap: the change line comes and goes with its own. */}
      <RaisedCard className="flex flex-col p-4">
        <span className="text-title-small text-label2">{title}</span>
        <CountingMoney amount={content.net} currency={currency} />
        <AnimatedRow shown={change !== null} className="relative grid pt-1">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={change ?? ""} className="text-body-medium text-label2">{change}</FadeSwap>
          </AnimatePresence>
        </AnimatedRow>
        <Sparkline nets={content.months.map((m) => m.net)} />
        <span className="pt-3 text-body-medium text-label2">{split}</span>
      </RaisedCard>
    </div>
  );
}

/**
 * The net, counting from the figure it showed to the new one (spec §4.6), at full digits on one line whose size shrinks
 * with the card (spec §4.2). A negative net keeps the label colour: red is for debts and an over budget. Another
 * currency shows at once: a count between two currencies would mean nothing.
 */
function CountingMoney({ amount, currency }: { amount: string; currency: string }) {
  const { locale } = useT();
  const reduce = useReducedMotion() === true;
  const [count, setCount] = useState({ start: amount, end: amount, progress: 1, currency });
  // Adjusted while rendering: a new figure counts from wherever the count stands, so a reload mid-count never jumps back.
  if (count.currency !== currency) {
    setCount({ start: amount, end: amount, progress: 1, currency });
  } else if (count.end !== amount) {
    setCount({ start: countedAmount(count.start, count.end, count.progress, currency), end: amount, progress: reduce ? 1 : 0, currency });
  }
  useEffect(() => {
    if (reduce || count.start === count.end) return;
    const controls = animate(0, 1, { ...medium, onUpdate: (progress) => setCount((c) => ({ ...c, progress })) });
    return () => controls.stop();
  }, [count.start, count.end, reduce]);
  return (
    <div className="pt-1 [container-type:inline-size]">
      <span className="block text-display-small whitespace-nowrap text-label" style={{ fontSize: "clamp(1.125rem, 9cqw, 2.25rem)" }}>
        {formatMoney(countedAmount(count.start, count.end, count.progress, currency), currency, locale)}
      </span>
    </div>
  );
}

/** The 12 month-ends as a line that draws in (spec §4.6), empty before the first point. Decorative: the hero speaks. */
function Sparkline({ nets }: { nets: readonly (string | null)[] }) {
  const reduce = useReducedMotion() === true;
  const present = sparkline(nets).filter((p): p is SparkPoint => p !== null);
  if (present.length === 0) return <div aria-hidden className="mt-3 h-12" />;
  const at = (p: SparkPoint) => `${PAD + p.x * (W - 2 * PAD)} ${PAD + (1 - p.y) * (H - 2 * PAD)}`;
  const line = present.map((p, i) => `${i === 0 ? "M" : "L"}${at(p)}`).join(" ");
  // Keyed on the data: other months draw in again.
  const key = nets.join("|");
  const stroke = {
    fill: "none", stroke: "currentColor", vectorEffect: "non-scaling-stroke", strokeLinecap: "round", strokeLinejoin: "round",
  } as const;
  return (
    <svg aria-hidden viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" className="mt-3 h-12 w-full text-tint">
      <motion.path
        key={key}
        d={line}
        strokeWidth={2}
        {...stroke}
        initial={{ pathLength: reduce ? 1 : 0 }}
        animate={{ pathLength: 1 }}
        transition={medium}
      />
      {/* Today's point: a zero-length stroke with round caps, a true dot however the line is stretched. */}
      <motion.path
        key={`${key}:today`}
        d={`M${at(present[present.length - 1])} l0 0`}
        strokeWidth={6}
        {...stroke}
        initial={{ opacity: reduce ? 1 : 0 }}
        animate={{ opacity: 1 }}
        transition={medium}
      />
    </svg>
  );
}

/** One account, a row of its kind's inset group (AssetsView.kt AccountRow): the whole row opens its sheet. */
function AccountRow({ account, separator, onOpen }: { account: AccountOut; separator: boolean; onOpen(): void }) {
  const { t, locale } = useT();
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the name is the row's first line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-title-medium">
          {accountGlyph(account.kind, account.type, account.emoji)}
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate text-title-small text-label">{account.name}</span>
          <span className="truncate text-body-medium text-label2">
            {t("expenses_account_updated", shortDate(account.balance_date, locale))}
          </span>
        </span>
        {/* Debts in the error colour (spec §4.2); assets plain. */}
        <span className={`shrink-0 text-title-small ${account.kind === ASSET ? "text-label" : "text-red"}`}>
          {formatMoney(account.balance, account.currency, locale)}
        </span>
      </button>
    </div>
  );
}
```

Create `web/src/apps/expenses/AccountSheet.tsx`:

```tsx
"use client";
import { useEffect, useId, useRef, useState } from "react";
import { AnimatePresence } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { EmojiField } from "./CategoriesSheet";
import { CurrencySelect } from "./ExpenseEditorSheet";
import {
  ACCOUNT_NAME_MAX, ASSET, accountDraftValid, accountDraftWithKind, accountGlyph, currencyOptions, DEBT, groupAmount, typeLabelKey,
  typesOf, type AccountDraft,
} from "./expensesLogic";

/**
 * The account sheet (AccountSheet.kt, spec §4.3), one for adding and editing: the kind, the type chips, emoji and name,
 * the currency while creating, the balance and its as-of date, then Delete and Save. The draft lives in ExpensesRoute,
 * which decides what Save and Delete call.
 *
 * @param currencies offered when creating; the select adds the locale's and the draft's own.
 * @param today the latest as-of date the picker offers: a balance is never from the future.
 * @param focusBalance a row's tap opens on the balance, the field most often changed.
 * @param error the Assets view's failure, drawn here because the scrim hides the snackbar.
 * @param onDelete null for a new account; asks first, naming `deleteName`.
 */
export function AccountSheet({
  open, editing, draft, dirty, currencies, today, focusBalance, error, onDraft, onSave, onDelete, deleteName, onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: AccountDraft;
  dirty: boolean;
  currencies: readonly string[];
  today: string;
  focusBalance: boolean;
  error: UserMessage | null;
  onDraft(d: AccountDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  deleteName: string;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_account_edit" : "expenses_account_new");
  const typeId = useId();
  const balance = useRef<HTMLInputElement>(null);
  const [confirming, setConfirming] = useState(false);
  // A row opens on its balance: a frame after the sheet's own first focus, so this one wins.
  useEffect(() => {
    if (!open || !focusBalance) return;
    const frame = requestAnimationFrame(() => balance.current?.focus());
    return () => cancelAnimationFrame(frame);
  }, [open, focusBalance]);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <div className="px-4">
          <CapsuleSegmentedControl<string>
            role="radio"
            options={[{ value: ASSET, label: t("expenses_account_kind_asset") }, { value: DEBT, label: t("expenses_account_kind_debt") }]}
            selected={draft.kind}
            onSelect={(kind) => onDraft(accountDraftWithKind(draft, kind))}
          />
        </div>
        <span id={typeId} className="px-4 text-label-large text-label">{t("expenses_account_field_type")}</span>
        {/* The chips swap with the kind: the old set fades out as the new one fades in. */}
        <div className="relative grid">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={draft.kind} className="flex flex-wrap gap-1 px-4">
              <div role="radiogroup" aria-labelledby={typeId} className="contents">
                {typesOf(draft.kind).map((type) => (
                  <CapsuleChip
                    key={type}
                    single
                    selected={draft.type === type}
                    onClick={() => onDraft({ ...draft, type })}
                    label={t(typeLabelKey(type))}
                    emoji={accountGlyph(draft.kind, type)}
                  />
                ))}
              </div>
            </FadeSwap>
          </AnimatePresence>
        </div>
        <InsetGroup>
          <div className="flex items-stretch">
            {/* Empty is the type's glyph, which stands in its place (plan 1 deviation 7). */}
            <EmojiField emoji={draft.emoji} onEmoji={(emoji) => onDraft({ ...draft, emoji })} fallback={{ emoji: accountGlyph(draft.kind, draft.type) }} />
            <div className="min-w-0 flex-1">
              <InsetTextField
                label={t("expenses_account_field_name")}
                value={draft.name}
                onChange={(name) => onDraft({ ...draft, name })}
                maxLength={ACCOUNT_NAME_MAX}
                autoCapitalize="sentences"
                enterKeyHint="next"
                onEnter={() => balance.current?.focus()}
              />
            </div>
          </div>
          {/* An account's currency is fixed: only a new one has the field. */}
          {!editing && (
            <CurrencySelect
              label={t("expenses_field_currency")}
              value={draft.currency}
              options={currencyOptions(currencies, draft.currency, locale)}
              onChange={(currency) => onDraft({ ...draft, currency })}
            />
          )}
          <InsetTextField
            label={t("expenses_account_field_balance")}
            value={draft.balance}
            onChange={(text) => onDraft({ ...draft, balance: text })}
            shown={(text) => groupAmount(text, locale)}
            inputMode="decimal"
            enterKeyHint="done"
            onEnter={() => balance.current?.blur()}
            inputRef={balance}
            separator
          />
        </InsetGroup>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            <DateRow label={t("expenses_account_field_as_of")} value={draft.asOf} max={today} onChange={(asOf) => onDraft({ ...draft, asOf })} />
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={() => setConfirming(true)} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_account_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!accountDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
      <ConfirmDialog
        open={confirming}
        title={t("expenses_account_delete_title", deleteName)}
        body={t("expenses_account_delete_body")}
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
```

Create `web/src/apps/expenses/NetWorthChatCard.tsx`:

```tsx
"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { EXPENSES_ACCENT, formatMoney, signedMoney, type NetWorthCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;
const EVENT_KEYS = {
  net_worth: "expenses_assets_net_worth",
  account_created: "expenses_card_account_created",
  balance_set: "expenses_card_balance_set",
} as const;

/**
 * The net worth after a chat read or write (ExpensesChatCard.kt NetWorthChatCard, spec §5.2): for a write, "VCB:
 * ₫12,000,000" over "Net worth ₫152,000,000"; for a read, the net. Then the split and "+X since last month". Open lands
 * on the Assets view. Nothing on it writes, so it has no controller.
 */
export function NetWorthChatCard({ card, onOpen }: { card: NetWorthCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  const money = (amount: string) => formatMoney(amount, card.currency, locale);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(EVENT_KEYS[card.event])}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_assets")} onClick={onOpen} describedBy={titleId} />}
    >
      {card.accountName !== null && card.accountBalance !== null ? (
        <>
          <span id={titleId} className="text-headline-small text-label">
            {t("expenses_card_account_line", card.accountName, money(card.accountBalance))}
          </span>
          <span className="text-title-medium text-label">{t("expenses_card_net_line", money(card.net))}</span>
        </>
      ) : (
        <span id={titleId} className="text-headline-small text-label">{money(card.net)}</span>
      )}
      <span className="text-body-medium text-label2">{t("expenses_assets_split", money(card.assetsTotal), money(card.debtsTotal))}</span>
      {card.change !== null && (
        <span className="text-body-medium text-label2">{t("expenses_card_change", signedMoney(card.change, card.currency, locale))}</span>
      )}
    </ActionCard>
  );
}
```

- [ ] **Step 5: Wire it into the screen, the card and the entry**

`ExpensesChatCard.tsx`: import `NetWorthChatCard` and `netWorthCardOf`; after the budget card's line, add

```tsx
  const netWorth = netWorthCardOf(card);
  if (netWorth !== null) return <NetWorthChatCard card={netWorth} onOpen={onOpen} />;
```

and say "the net-worth card for a well-formed account read or write" in its doc comment.

`ExpensesAppEntry.ts`: `dataUse: ["expenses_data_expenses", "expenses_data_assets", "expenses_data_push"]`.

`ExpensesScreen.tsx`:
- Imports. Add `useEffectEvent` and the types `ReactNode`, `Ref` from `react`. Add `useIsPresent` to the `motion/react` import. Add `fast` and `medium` from `@/platform/ui/motion`, next to `itemMotion`. Add `AccountSheet`; `AssetsController`; `AssetsPane`, `CurrencyChips`, `ViewSwitch` and `type ExpensesView` from `./AssetsView`; the types `AccountOut` and `AssetsOut` from `./expensesApi`; and from `./expensesLogic` the names `ASSET`, `accountBalanceChanged`, `accountDetailsChanged`, `accountDraftNew`, `accountDraftOf`, `accountDraftToBalance`, `accountDraftToEdit`, `accountDraftToInput`, `accountDraftValid`, `assetsTargetOf`, `newAccountCurrency` and `type AccountDraft`. Drop the `CapsuleChip` import, because `CurrencyChips` replaces its one use.
- Below `sameLimits`:

```tsx
/** The account sheet's target while adding (ExpensesScreen.kt NEW_ACCOUNT), as NEW_EXPENSE. */
const NEW_ACCOUNT = "";

/**
 * The account sheet (ExpensesScreen.kt's `accountFor`, `accountSeed`, `accountDraft`, `accountAttempted` and
 * `focusBalance`): which account (NEW_ACCOUNT to add), the fields it opened with, what has been typed since, whether
 * Save or Delete was tried in it, and whether it opens on the balance. Closing keeps it with `open` false.
 */
export type AccountEditor = {
  target: string; seed: AccountDraft; draft: AccountDraft; attempted: boolean; focusBalance: boolean; open: boolean;
};

const sameAccountDraft = (a: AccountDraft, b: AccountDraft) =>
  a.kind === b.kind && a.type === b.type && a.emoji === b.emoji && a.name === b.name && a.currency === b.currency
  && a.balance === b.balance && a.asOf === b.asOf;

/** The segment swap (ExpensesScreen.kt, spec §4.6): the new view slides a sixth of the width in from its side, fading. */
const SWAP = {
  enter: (side: number) => ({ x: `${side * 16.67}%`, opacity: 0 }),
  center: { x: 0, opacity: 1, transition: { x: medium, opacity: fast } },
  exit: (side: number) => ({ x: `${-side * 16.67}%`, opacity: 0, transition: { x: medium, opacity: fast } }),
};

/** One view of the swap: the outgoing one only fades on screen and is hidden from assistive tech. `ref` is popLayout's. */
function SwapPane({ side, children, ref }: { side: number; children: ReactNode; ref?: Ref<HTMLDivElement> }) {
  const present = useIsPresent();
  return (
    <motion.div
      ref={ref}
      custom={side}
      variants={SWAP}
      initial="enter"
      animate="center"
      exit="exit"
      aria-hidden={present ? undefined : true}
      className="flex flex-1 flex-col"
    >
      {children}
    </motion.div>
  );
}
```

- In `ExpensesRoute`, after `const categories = …`:

```tsx
  // The Assets view (ExpensesScreen.kt `view`, AssetsViewModel): its own controller, and which view shows. A card or a
  // link opens on Assets (plan 1 deviation 1); nothing about the choice is remembered.
  const a = usePluginController(() => new AssetsController(createExpensesApi(platform.http)));
  const assets = useControllerState(a);
  const assetsData = assets.kind === "data" ? assets : null;
  const [target] = useState(() => assetsTargetOf(params));
  const [view, setView] = useState<ExpensesView>(target ? "assets" : "spending");
  // The view loads when it shows (ExpensesScreen.kt LaunchedEffect(view)): the first open asks for a card's currency,
  // else the Spending view's; a later one keeps the view's own.
  const onAssetsShown = useEffectEvent(() => a.open(target?.currency ?? data?.value.selectedCurrency ?? null));
  useEffect(() => {
    if (view === "assets") onAssetsShown();
  }, [view]);

  // The account sheet, as the other sheets: closed with `open` false so it slides out still showing its fields.
  const [accountEditor, setAccountEditor] = useState<AccountEditor | null>(null);
  const accountOpen = accountEditor?.open === true;
  const accountAttempted = accountOpen && accountEditor.attempted;
  // One a render closes (another sheet opening, its account gone) forgets its attempt's failure here.
  const accountAttemptedNow = useRef(false);
  useEffect(() => {
    if (!accountOpen && accountAttemptedNow.current) a.errorShown();
  }, [accountOpen, a]);
  useEffect(() => {
    accountAttemptedNow.current = accountAttempted;
  }, [accountAttempted]);

  // Sheets never stack. Only state is set here, so a render may call it; the effects above forget a closed sheet's
  // attempt.
  function openAccountSheet(account: AccountOut | null, kind: string = ASSET) {
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
    const seed = account
      ? accountDraftOf(account, today)
      : accountDraftNew(kind, newAccountCurrency(assetsData?.value.currency ?? null, data?.value.selectedCurrency ?? null, locale), today);
    // A row opens on its balance, the field most often changed (spec §4.3).
    setAccountEditor({ target: account?.id ?? NEW_ACCOUNT, seed, draft: seed, attempted: false, focusBalance: account !== null, open: true });
  }
  const closeAccount = (attempted: boolean) => {
    if (attempted) a.errorShown();
    setAccountEditor((x) => x && { ...x, open: false });
  };

  // A card's or a link's account opens once the view has loaded, found or not: one gone since is ignored (spec §4.5).
  // Adjusted while rendering, as the card's Edit is.
  const [pendingAccount, setPendingAccount] = useState<string | null>(target?.account ?? null);
  if (pendingAccount !== null && assetsData) {
    setPendingAccount(null);
    const found = assetsData.value.accounts.find((x) => x.id === pendingAccount);
    if (found) openAccountSheet(found);
  }
  // A reload can drop the open account (deleted elsewhere, or the view moved to another currency): the sheet closes, as
  // the budget editor does.
  if (accountOpen && accountEditor.target !== NEW_ACCOUNT && assetsData
    && !assetsData.value.accounts.some((x) => x.id === accountEditor.target)) {
    setAccountEditor({ ...accountEditor, open: false });
  }
```

- In `openBudgetEditor`, below `if (managing) closeCategories();`, add `setAccountEditor((x) => x && { ...x, open: false });`. In the `if (arrived) { … }` and `if (budgetArrived && data) { … }` blocks, add `setView("spending");` and `if (accountOpen) setAccountEditor({ ...accountEditor, open: false });` first. Because those blocks sit above the account state in the function, move the account-sheet block above `function openEditor`, right after the `useEffect(() => c.refreshIfUnloaded(), [c]);` line and the `data`, `items` and `categories` constants.
- After the existing `useErrorSnackbar({ … })`:

```tsx
  // The Assets view's failures share the one snackbar; one the account sheet tried shows inside the sheet instead.
  useErrorSnackbar({
    error: accountAttempted ? undefined : assetsData?.error,
    reloadFailed: assetsData?.reloadFailed === true,
    onRetry: () => a.refresh(),
    onErrorShown: () => a.errorShown(),
  });
```

- After `turnOffBudget`:

```tsx
  // Closed only once the write landed, so a failed save keeps the draft in the fields. Only what changed (spec §4.3): a
  // retry re-sends whichever part still differs from what the sheet loaded.
  const saveAccount = () => {
    if (!accountEditor) return;
    const { target: id, draft, seed } = accountEditor;
    setAccountEditor({ ...accountEditor, attempted: true });
    if (!accountDraftValid(draft)) return;
    if (id === NEW_ACCOUNT) {
      a.createAccount(accountDraftToInput(draft), () => closeAccount(true));
    } else {
      a.saveAccount(
        id,
        accountDetailsChanged(draft, seed) ? accountDraftToEdit(draft) : null,
        accountBalanceChanged(draft, seed) ? accountDraftToBalance(draft) : null,
        () => closeAccount(true),
      );
    }
  };
  // Deleting closes the sheet first, as deleting a category does; Undo restores exactly what DELETE returned.
  const removeAccount = (id: string) => {
    setAccountEditor((x) => x && { ...x, attempted: true });
    a.deleteAccount(id, (deleted) => {
      closeAccount(true);
      snackbar.show({ text: t("expenses_account_deleted"), action: { label: t("expenses_undo"), onClick: () => a.restoreAccount(deleted) }, long: true });
    });
  };
```

- Pass to `<ExpensesScreen …>`:

```tsx
      view={view}
      onView={setView}
      assets={assets}
      assetsRefreshing={assetsData?.refreshing === true}
      onRefreshAssets={() => a.refresh()}
      onSelectAssetsCurrency={(code) => a.selectCurrency(code)}
      onOpenAccount={openAccountSheet}
      accountEditor={accountEditor}
      onAccountDraft={(draft) => setAccountEditor((x) => x && { ...x, draft })}
      onSaveAccount={saveAccount}
      onDeleteAccount={removeAccount}
      onDismissAccount={() => closeAccount(accountAttempted)}
```

- `ExpensesScreen` gains these props, and this doc:

```tsx
 * @param view which view shows; `onView` is the switch.
 * @param assets the Assets view's state, from its own controller.
 * @param onOpenAccount an account to edit, or null for a new one of `kind`.
 * @param accountEditor the account sheet's state; null until the first open.
```

```tsx
  view: ExpensesView;
  onView(v: ExpensesView): void;
  assets: ScreenState<AssetsOut>;
  assetsRefreshing: boolean;
  onRefreshAssets(): void;
  onSelectAssetsCurrency(code: string): void;
  onOpenAccount(account: AccountOut | null, kind?: string): void;
  accountEditor: AccountEditor | null;
  onAccountDraft(draft: AccountDraft): void;
  onSaveAccount(): void;
  onDeleteAccount(id: string): void;
  onDismissAccount(): void;
```

  Its body replaces the `accessory` and the `ScreenContent` with:

```tsx
  const assetsData = assets.kind === "data" ? assets : null;
  const side = view === "assets" ? 1 : -1;
  return (
    <PluginScaffold
      accessory={
        // The accessory follows the view (plan 1 deviation 8): its label cross-fades. Present from the start, enabled
        // once its view has loaded.
        <div className="relative grid">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={view}>
              {view === "spending" ? (
                <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_add")} onClick={() => onOpen(null)} disabled={!data} />
              ) : (
                <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_account_add")} onClick={() => onOpenAccount(null)} disabled={!assetsData} />
              )}
            </FadeSwap>
          </AnimatePresence>
        </div>
      }
    >
      {/* Assets lies right of Spending, as the switch reads. */}
      <div className="relative flex flex-1 flex-col">
        <AnimatePresence mode="popLayout" initial={false} custom={side}>
          <SwapPane key={view} side={side}>
            {view === "spending" ? (
              // While the first month loads or fails, the title stands alone: the switch comes with the month.
              <ScreenContent state={state} onRetry={onRefresh} title={t("expenses_title")} inlineError={false}>
                {(content) => (
                  <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
                    <ExpensesList
                      content={content}
                      today={today}
                      onView={onView}
                      onPreviousMonth={onPreviousMonth}
                      onNextMonth={onNextMonth}
                      onSelectCurrency={onSelectCurrency}
                      onOpen={onOpen}
                      onManage={onManage}
                      onOpenBudget={onOpenBudget}
                    />
                  </PullToRefresh>
                )}
              </ScreenContent>
            ) : (
              <AssetsPane
                state={assets}
                refreshing={assetsRefreshing}
                onView={onView}
                onRefresh={onRefreshAssets}
                onSelectCurrency={onSelectAssetsCurrency}
                onOpenAccount={onOpenAccount}
                onAdd={(kind) => onOpenAccount(null, kind)}
              />
            )}
          </SwapPane>
        </AnimatePresence>
      </div>
```

  The editor, categories and budget sheets stay as they are. After them, before `</PluginScaffold>`:

```tsx
      {accountEditor && (
        <AccountSheet
          open={accountEditor.open}
          editing={accountEditor.target !== NEW_ACCOUNT}
          draft={accountEditor.draft}
          dirty={!sameAccountDraft(accountEditor.draft, accountEditor.seed)}
          // The Assets view's currencies, then the Spending view's: a new account is most likely in one of them.
          currencies={[...(assetsData?.value.currencies ?? []), ...(data ? currencies(data.value) : [])]}
          today={today}
          focusBalance={accountEditor.focusBalance}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={accountEditor.attempted ? assetsData?.error ?? null : null}
          onDraft={onAccountDraft}
          onSave={onSaveAccount}
          onDelete={accountEditor.target !== NEW_ACCOUNT ? () => onDeleteAccount(accountEditor.target) : null}
          deleteName={accountEditor.seed.name}
          onDismiss={onDismissAccount}
        />
      )}
```

- `ExpensesList` takes `onView(v: ExpensesView): void` and, after the `title` item:

```tsx
        {/* An item, so it scrolls away with the title (plan 1 deviation 8). */}
        <motion.div key="switch" {...itemMotion} className="px-4">
          <ViewSwitch view="spending" onView={onView} />
        </motion.div>
```

- `MonthSummary` replaces its `<AnimatedRow shown={codes.length >= 2}>…</AnimatedRow>` with `<CurrencyChips codes={codes} selected={content.selectedCurrency} onSelect={onSelectCurrency} />`.

- [ ] **Step 6: Run everything for this task**

Run: `cd web && npm run typecheck && npm run lint && npm test`. Expected: PASS, the 8 controller tests and 16 logic tests included.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean. `AssetsViewModelTest.kt` and `AssetsLogicTest.kt` are now paired, the two ported titles have their web tests, and no stale exception remains.
Run: `cd web && npm run build`. Expected: PASS (a Next static export with the new components).

- [ ] **Step 7: Commit**

```bash
git add web/src/apps/expenses/AssetsController.ts web/src/apps/expenses/AssetsController.test.ts web/src/apps/expenses/AssetsView.tsx web/src/apps/expenses/AccountSheet.tsx web/src/apps/expenses/NetWorthChatCard.tsx web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/expensesLogic.test.ts web/src/apps/expenses/ExpensesScreen.tsx web/src/apps/expenses/ExpensesChatCard.tsx web/src/apps/expenses/ExpensesAppEntry.ts web/src/apps/expenses/CategoriesSheet.tsx web/src/apps/expenses/ExpenseEditorSheet.tsx tools/lint/parity_exceptions.txt
git diff --cached --stat
git commit -m "feat(expenses-web): the Assets view on the web: the switch, the net-worth hero, accounts and their sheet, and the net-worth card

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Gates, on device, the routing and language evals

**Files:** none new. Fixes only, if something fails; each goes in the task's own file and test.

- [ ] **Step 1: Full local gate.** Close the emulator first: a full gate run with it open runs out of RAM. Run `bash tools/local/gate.sh all`. It starts its own Mongo on :27019 only if that container is not already running; if a peer session holds :27019, wait for it. Expected: backend, android and web all green, including `check_isolation`, `check_parity`, ktlint and `npm run build`. No golden changes: the Roborazzi goldens cover `:platform-sdk` only, and this plan touches no platform component.
  - A Phase 1 `ExpensesScreenTest` or web case may fail because the switch is now an item under the title, which pushes the list down. Fix it by finding the node by text or by scrolling to it, never by shifting an offset. Do not weaken the assertion.

- [ ] **Step 2: On device.**
  - **Setup:**
    - Boot the headless emulator: `emulator -avd Pixel_4 -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect`.
    - Start the backend on :8000 against the private Mongo :27024 (`SUPERIN_MONGODB_URI=mongodb://localhost:27024`, `SUPERIN_MONGO_DB=superin_device`).
    - Run `adb reverse tcp:8000 tcp:8000`.
    - Build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` with the JVM option from Global Constraints.
    - Install with `adb install -r`, uninstalling a Play build first.
    - Sign in. Grant the user premium in that DB's `entitlements` (`premium_until` in the future).
    - Type Vietnamese through the clipboard and paste: the Telex IME mangles `adb shell input text`.
  - **Walkthrough:**
    1. Open Expenses and tap **Assets**. The view slides in from the right, and the empty state offers "Asset" and "Debt". Tap **Debt**: the sheet opens on Debt with Credit card selected.
    2. Add `VCB`, a bank asset, ₫12,000,000. Add `Momo`, an e-wallet, ₫750,000. Add `Visa`, a credit-card debt, ₫2,000,000. The hero counts to ₫10,750,000 and reads "Assets ₫12,750,000 · Debts ₫2,000,000". The Visa row is red. The sparkline is a dot at today.
    3. Tap the VCB row. The sheet opens with the cursor in Balance. Type 13000000 and save. The net counts from ₫10,750,000 to ₫11,750,000. Reopen VCB, set the as-of date to the 1st of last month, the balance to 10000000, and save. The row keeps ₫13,000,000, and the change line now reads "+₫1,750,000 vs end of <last month's name>". Last month's point is VCB's ₫10,000,000 alone, because Momo and Visa have no snapshot before today.
    4. Delete Momo and confirm. Its row animates out, and the snackbar offers Undo. Undo brings it back with its balance and date.
    5. Switch back to **Spending**: the month is Phase 1's, unchanged, and the accessory reads "Add" again.
    6. In chat, send `VCB còn 12tr`. The agent calls `expenses.balance_set`, not `expenses.log`. The card reads "VCB: ₫12,000,000" over "Net worth ₫10,750,000". **Open** lands on the Assets view.
    7. In chat, send `tài sản ròng của tôi bao nhiêu` and check that the net-worth card shows the net and the split.
    8. Repeat 1, 3 and 6 on the web build (`cd web && npm run dev` against :8000) in a 390×844 viewport.
    9. **Vietnamese pass.** Set the emulator language to Tiếng Việt and repeat 2, 3 and 6. Screenshot:
       - the hero, with its change line "… so với cuối tháng N";
       - one account row, showing "cập nhật 12 thg 10";
       - the account sheet;
       - the chat card.

       Save them as `plan1-vi-*.png`. Do the same once on the web with the browser language set to vi.
  - Save screenshots to `.superpowers/screens/assets/plan1-*.png` and list their paths for the owner.

- [ ] **Step 3: The routing eval.** Run `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 5 --mongo mongodb://localhost:27024`. Expected: every case passes 5/5. A balance case that logs an expense means the `expenses.log` description or the `balance_set` description needs another unaccented example (deviation 3). Fix the description, not the eval, then rerun.

- [ ] **Step 4: Language eval.** Tool descriptions changed, so rerun it: `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 5 --mongo mongodb://localhost:27024`. Expected: every case passes, as on master before this plan.

- [ ] **Step 5:** Commit any gate fixes with explicit paths, then hand back to the controller. The controller merges and deploys the server. Tagging and a Play upload are the owner's decision.
