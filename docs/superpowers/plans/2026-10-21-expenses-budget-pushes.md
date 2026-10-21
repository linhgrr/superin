# Expenses Phase 1 · Plan 3: Budget pushes. Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The budget warns the user before the month is gone, through four pushes:
- "Food is going fast" when the pace will break a category's limit;
- "Food is near its limit" at 80%;
- "Food budget used up" at 100%;
- a Sunday-evening recap of the week, which the agent writes and which has a template fallback.

The pushes go out only between 08:00 and 21:00 in the user's local time. A category gets at most one early warning a month. Android and web word them in EN and VI.

**Architecture:**
- **Server, the trigger:**
  - `apps/expenses/service/triggers.py` is the first real `TRIGGERS` export in the codebase. Its pure part is `budget_warnings(budgets, today, categories)`, which works over the `CurrencyBudget`s that `ledger.currency_budgets` already computes, so the pushes and the screen can never disagree. The async `budget_events(ctx)` around it handles the clock, the quiet hours and the recap.
  - The platform owns dedup (by key), the daily quota of 5, the per-app switch and composition.
- **Server, the scheduler:** `server/scheduler.py` `_scan_user` now builds the trigger context with the user's device timezone.
- **Clients:**
  - The plugin's `notification(data, locale)` maps the four types to its own strings.
  - The platform's `AppNotification` gains **arguments that may be the plugin's own string resources** (`NotificationArg`) and **title arguments**. A default category's localized label exists only on the client ("Ăn uống"), and the spec's title names the category.
  - On web, `NOTIFIERS` in the service worker gains `expenses`.

**Tech Stack:** FastAPI, Beanie 1.30 and Mongo 4.4 in prod, pytest; Kotlin with Compose, Robolectric and JUnit4; Next.js with vitest and the service worker built by `npm run sw`.

**Spec:** `docs/superpowers/specs/2026-10-20-expenses-budget-design.md` §5 and §6, plus its plan-2 amendments in §2.4. Plans 1 and 2 are merged into master and live: `7ab14fd1` is the current master and `8c20a34b` is plan 2. Read the spec and this plan's Global Constraints before any task.

## Global Constraints

**Repo and plugin rules**
- `AGENTS.md` is binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data goes only through `ctx.repo`.
  - Never hand-edit `generated/`; run `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api`.
- Events carry **data only** (`server/sdk/triggers.py`): the backend never emits prose. Every param value is a string.
  - Money uses `f"{amount:f}"` and never carries an exponent.
  - Never use the param names `type` or `app_id`, because `_templated_payload` overwrites them.

**User-facing text**
- Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`, with VI terms "ngân sách", "hạn mức" and "danh mục".
- Codegen copies them to `web/src/generated/strings`.
- No literal goes inside `Text(` or a notification.

**Two clients**
- `tools/lint/check_parity.py` must stay green.
- A Kotlin test with a web port keeps the exact title.
- A web test file names the Kotlin file it ports in a comment.
- An exception line is only valid for a Kotlin file some web test already names.

**Dependencies and Mongo**
- No new dependency.
- Prod Mongo is 4.4.

**Time and locale**
- Read time through one patchable name per module (`triggers.datetime`), so tests freeze it with a `Frozen(datetime)` subclass.
- Use `ZoneInfo`; tzdata is a dependency already. Find Sunday with `weekday() == 6`, never `%A`, which depends on the locale.

**Push rules (spec §5, with this plan's rulings)**
- No timezone means `[]`.
- Nothing is sent outside 08:00 ≤ local time < 21:00.
- Warnings cover only the current local month, per currency with an active budget, per row with `limit > 0`.

  | event | condition (first match wins, top to bottom) | key | type |
  |---|---|---|---|
  | full | `spent ≥ limit` | `budget:{M}:{cur}:{cat}:full` | `expenses_budget_full` |
  | 80% | `spent ≥ 0.8 × limit` | `budget:{M}:{cur}:{cat}:early` | `expenses_budget_80` |
  | pace | `projected` present (day ≥ 7) and `projected > limit` | `budget:{M}:{cur}:{cat}:early` | `expenses_budget_pace` |

  - Warning params: `currency, category, categoryName, categoryEmoji, spent, limit, projectedOver, dailyLeft`.
  - `categoryName` and `categoryEmoji` are "" for an unnamed default, and the client localizes by key.
  - `projectedOver = ceil2(projected − limit)` for pace, "" otherwise.
  - **`dailyLeft` is per category:** `max(0, limit − spent) / (days_in_M − day + 1)`, floored to the currency's minor unit (ruling 2).
- **Order:** full events first, then early events. The quota of 5 a day ends the user's whole scan once it is spent.
- **Recap:**
  - It needs a local Sunday, 19:00 ≤ time < 21:00, and at least one expense with `spent_on` in the last 14 days, today included.
  - Key `recap:{ISO year}-W{ISO week:02}`, type `expenses_weekly_recap`, `compose=True`.
  - Params: `currency, weekSpent, previousWeekSpent, dailyLeft, nearCategory, nearCategoryName, nearPercent` (ruling 3).
  - Weeks are ISO, Monday to Sunday. "This week" is Monday through today.
- A push opens Expenses on the current month, so its route params are empty.
- **Environment:** the same as plan 2. Read `.superpowers/sdd/2026-10-21-expenses-budgets/common.md` for the private Mongo on :27024, Gradle unsandboxed with `JAVA_TOOL_OPTIONS`, and plain single commands.
- **Git:** stage explicit paths, and write conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

**Rulings: this plan departs from the spec here. The spec is amended in the same commit as this plan:**
1. **Category in the title:** `AppNotification` gets `titleArgs`, and every argument becomes a `NotificationArg`, either text or one of the plugin's string resources (a web string key). Without this, neither the title nor the body could name a default category in the user's language: the localized label lives only in the client's resources, and `notification(data)` has no `Context`.
2. **Per-category `dailyLeft`:** the body says "17k a day keeps you within 3M", where 3M is the category's limit. So the per-day amount must be the category's, not the currency's.
3. **Recap params:** the recap also carries `nearCategoryName` (the same "" rule) and `nearPercent` (a floored integer), so the templated fallback can say "Food is at 85% of its limit".
4. **A push opens the current month:** no route params, as §5.3 says. `openBudget` is not used.
5. **Locale:** `notification` receives the locale it formats money in. On Android it is the presenter's configuration locale; on web it is the translator's locale.

---

## File structure

```
server/scheduler.py                         _scan_user: AppContext(user_id, timezone=device tz)
server/tests/test_trigger_scan.py           the scan passes the device timezone
platform/android/sdk/.../AppEntry.kt        NotificationArg; AppNotification.titleArgs; notification(data, locale)
app/src/main/kotlin/.../push/NotificationPresenter.kt   resolves NotificationArg, passes the locale
app/src/test/kotlin/.../push/PushNotificationTest.kt    an Expenses budget push is localized and opens Expenses
apps/todo/ui/.../TodoAppEntry.kt, apps/reminders/ui/.../RemindersAppEntry.kt (+ tests)  NotificationArg.Text
web/src/platform/AppEntry.ts                NotificationArg; titleArgs; notification(data, locale)
web/src/shell/push/pushContent.ts (+ test), swHandlers.ts   resolve args, pass the locale, NOTIFIERS.expenses
apps/expenses/app.toml                      notifications = true
apps/expenses/service/triggers.py   (new)   budget_warnings (pure), budget_events, TRIGGERS
apps/expenses/service/__init__.py           exports TRIGGERS
apps/expenses/tests/test_expenses_triggers.py (new)
apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt   notification(data, locale)
apps/expenses/ui/src/main/res/values{,-vi}/strings.xml  10 push strings
apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt (new)
web/src/apps/expenses/expensesLogic.ts (+ test), ExpensesAppEntry.ts   expensesNotification
```

---

### Task 1: Platform: a local clock for triggers, and push arguments that can be strings

**Files:**
- **Server:**
  - `server/scheduler.py`
  - `server/tests/test_trigger_scan.py`
- **Android:**
  - `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AppEntry.kt`
  - `app/src/main/kotlin/com/superin/app/push/NotificationPresenter.kt`
  - `app/src/test/kotlin/com/superin/app/push/PushNotificationTest.kt`
  - `apps/todo/ui/src/main/kotlin/TodoAppEntry.kt` and `apps/reminders/ui/src/main/kotlin/RemindersAppEntry.kt`, plus their tests
- **Web:**
  - `web/src/platform/AppEntry.ts`
  - `web/src/shell/push/pushContent.ts`, `pushContent.test.ts` and `swHandlers.ts`
  - the todo and reminders logic, only if their types need it

**Interfaces it produces (Tasks 3 and 4 rely on these):**
- **Kotlin:**
  - `sealed interface NotificationArg { data class Text(val value: String); data class Res(@StringRes val id: Int) }`
  - `AppNotification(titleRes, bodyRes, bodyArgs: List<NotificationArg> = emptyList(), params: Map<String,String> = emptyMap(), titleArgs: List<NotificationArg> = emptyList())`
  - `fun notification(data: Map<String, String>, locale: Locale): AppNotification? = null`
- **TS:**
  - `type NotificationArg = string | { key: string }`
  - `AppNotification = { titleKey: string; titleArgs?: NotificationArg[]; bodyKey: string; bodyArgs: NotificationArg[]; params: Record<string,string> }`
  - `notification?(data: Readonly<Record<string,string>>, locale: Locale): AppNotification | null`
  - `Notifier` takes the same arguments.

- [ ] **Step 1: Failing tests**
  - **Server (`server/tests/test_trigger_scan.py`):** add a test next to `test_scanner_binds_app_id_onto_each_trigger_call`, using the same `demo_app` fixture and recording-trigger technique:

    ```python
    async def test_the_scan_gives_triggers_the_users_device_timezone(demo_app):
        seen: list[str | None] = []

        async def recording(ctx: AppContext) -> list:
            seen.append(ctx.timezone)
            return []

        demo_app.state.registry.apps["demo"].triggers.append(recording)
        await UserApp(user_id="u1", app_id="demo").insert()
        await Device(user_id="u1", fcm_token="t", locale="vi", timezone="Asia/Ho_Chi_Minh").insert()
        await UserApp(user_id="u2", app_id="demo").insert()  # no device: no zone
        await scan_once(demo_app)
        assert sorted(seen, key=str) == ["Asia/Ho_Chi_Minh", None]
    ```

    Read the file's imports first. `Device` comes from `server.models`.
  - **Android `PushNotificationTest.kt`:** add `a plugin push resolves its own strings inside the title and body`. Use a fake entry registered the way the file already registers entries, or Todo's real entry with a `NotificationArg.Res`. Assert the shown title and text contain the resolved resource text.
  - **Web `pushContent.test.ts`:** add the same title, with the same assertion against a fake notifier passed through the `notifiers` parameter.
  - Run the server test, then `:app:testDebugUnitTest --tests '*PushNotification*'` with `JAVA_TOOL_OPTIONS`, unsandboxed, then `npm test -- push`. All three should FAIL.

- [ ] **Step 2: Scheduler.** In `_scan_user` (`scheduler.py` around line 28), replace `ctx = AppContext(user_id=user_id)` with:

  ```python
      # Triggers read the user's local time (a budget push waits for 08:00); the device's zone is the one known.
      _, timezone = await _user_locale_tz(user_id)
      ctx = AppContext(user_id=user_id, timezone=timezone)
  ```

  `_compose_and_send` still reads the locale itself; leave it alone.

- [ ] **Step 3: Android SDK** (`AppEntry.kt`):

  ```kotlin
  /** One argument of a push's title or body: text as it is, or one of the plugin's own strings (a default
   *  category's label, say), which only the client can put in the user's language. */
  sealed interface NotificationArg {
      data class Text(val value: String) : NotificationArg
      data class Res(@StringRes val id: Int) : NotificationArg
  }

  data class AppNotification(
      @StringRes val titleRes: Int,
      @StringRes val bodyRes: Int,
      val bodyArgs: List<NotificationArg> = emptyList(),
      val params: Map<String, String> = emptyMap(),
      val titleArgs: List<NotificationArg> = emptyList(),
  )
  ```

  `notification` becomes `fun notification(data: Map<String, String>, locale: Locale): AppNotification? = null`, and its KDoc says `locale` is the language the shell shows the push in, for formatting amounts.

  - **Presenter:** resolve each argument with `is Text -> value` and `is Res -> context.getString(id)`. Build the title with `context.getString(titleRes, *titleArgs…)` and the body likewise. Pass `context.resources.configuration.locales[0]` as the locale.
  - **Todo and Reminders:** wrap their strings in `NotificationArg.Text(...)` and take the new parameter. Update their tests' `bodyArgs` assertions, keeping the titles unchanged.

- [ ] **Step 4: Web SDK.** Add the types above to `web/src/platform/AppEntry.ts`.
  - `pushContent` resolves arguments with `const arg = (a: NotificationArg) => (typeof a === "string" ? a : t(a.key))`. Title: `t(n.titleKey, ...(n.titleArgs ?? []).map(arg))`. Body: `t(n.bodyKey, ...n.bodyArgs.map(arg))`.
  - The notifier receives the translator's locale. Change `pushContent`'s signature to take what it needs: the `Translator` itself, or `t` plus `locale`. Then update `swHandlers.ts`.
  - The todo and reminders notifiers return string args, which are still valid, so they need no change beyond type-checking.

- [ ] **Step 5: Run everything for this task.** All must be green:
  - `pytest server/tests/test_trigger_scan.py server/tests/test_scheduler.py`, on the private Mongo;
  - Gradle `ktlintCheck :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest`, with the real module paths from `settings.gradle.kts`;
  - web `typecheck`, `lint`, `test`, plus `npm run sw` (the service-worker build must still reject React);
  - `check_parity.py`.

- [ ] **Step 6: Commit.** Message: `feat(platform): triggers get the device timezone; push arguments can be a plugin's own strings`.

---

### Task 2: Server: the budget trigger

**Files:**
- Create: `apps/expenses/service/triggers.py` and `apps/expenses/tests/test_expenses_triggers.py`.
- Modify: `apps/expenses/service/__init__.py` and `apps/expenses/app.toml`.

**Interfaces:**
- **Consumes:**
  - `ledger.currency_budgets(month, keys, current, previous, budget_versions, today)`;
  - `ledger.totals`, `ceil2`, `days_in`, `minor_unit` and `month_of`;
  - `budgets.versions`;
  - `categories.user_categories`;
  - `models.Expense`, `CurrencyBudget` and `ExpenseCategory`;
  - `server.sdk.TriggerEvent`.
- **Produces:** `budget_warnings(budgets, today, categories) -> list[TriggerEvent]`, `budget_events(ctx) -> list[TriggerEvent]` and `TRIGGERS = [budget_events]`.

- [ ] **Step 1: Failing tests**, in `apps/expenses/tests/test_expenses_triggers.py`:

```python
import sys
from datetime import UTC, date, datetime
from decimal import Decimal

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"  # UTC+7
KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


def triggers():
    return sys.modules["superin_apps.expenses.service.triggers"]


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone)


def at(monkeypatch, local: datetime) -> None:
    """Freeze triggers' clock at a local wall time in ZONE."""
    from zoneinfo import ZoneInfo

    instant = local.replace(tzinfo=ZoneInfo(ZONE)).astimezone(UTC)

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return instant.astimezone(tz)

    monkeypatch.setattr(triggers(), "datetime", Frozen)


async def spend(client, amount: str, category: str, day: str, currency: str = "VND") -> None:
    body = {"amount": amount, "currency": currency, "title": "x", "category": category, "spent_on": day}
    assert (await client.post("/v1/apps/expenses/expenses", json=body)).status_code < 300


async def limit(user, month: str, **limits: str) -> None:
    await budgets().write_limits(ctx(user), "VND", month, {k: Decimal(v) for k, v in limits.items()})


def by_key(events) -> dict:
    return {e.key: e for e in events}


async def test_no_timezone_sends_nothing(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "100", "food", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user, timezone=None)) == []


async def test_nothing_goes_out_before_eight_or_from_nine_local(expenses_client, expenses_user, monkeypatch):
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "100", "food", "2026-10-05")
    for hour, minute, sends in [(7, 59, False), (8, 0, True), (20, 59, True), (21, 0, False)]:
        at(monkeypatch, datetime(2026, 10, 20, hour, minute))
        assert bool(await triggers().budget_events(ctx(expenses_user))) is sends, (hour, minute)


async def test_full_eighty_and_pace_with_their_keys_and_params(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 10, 12))  # day 10 of 31: 22 days left, today included
    await limit(expenses_user, "2026-10", food="100", transport="100", shopping="1000", bills="100")
    await spend(expenses_client, "100", "food", "2026-10-02")  # at the limit: full
    await spend(expenses_client, "85", "transport", "2026-10-03")  # 85%: early (80)
    await spend(expenses_client, "400", "shopping", "2026-10-04")  # 40%, projected 1240 > 1000: early (pace)
    await spend(expenses_client, "10", "bills", "2026-10-04")  # projected 31: nothing
    events = await triggers().budget_events(ctx(expenses_user))
    assert [e.key for e in events] == [
        "budget:2026-10:VND:food:full",  # full ones go first
        "budget:2026-10:VND:transport:early",
        "budget:2026-10:VND:shopping:early",
    ]
    full, eighty, pace = events
    assert (full.type, eighty.type, pace.type) == ("expenses_budget_full", "expenses_budget_80", "expenses_budget_pace")
    assert pace.params == {
        "currency": "VND",
        "category": "shopping",
        "categoryName": "",
        "categoryEmoji": "",
        "spent": "400",
        "limit": "1000",
        "projectedOver": "240",
        "dailyLeft": "27",  # (1000 - 400) / 22, floored to the dong
    }
    assert eighty.params["projectedOver"] == "" and eighty.params["dailyLeft"] == "0"  # 15 / 22 floors to 0
    assert full.params["dailyLeft"] == "0"
    assert not any(e.compose for e in events)


async def test_pace_and_eighty_share_one_early_key(expenses_client, expenses_user, monkeypatch):
    await limit(expenses_user, "2026-10", food="1000")
    await spend(expenses_client, "400", "food", "2026-10-02")
    at(monkeypatch, datetime(2026, 10, 10, 12))
    [pace] = await triggers().budget_events(ctx(expenses_user))
    await spend(expenses_client, "450", "food", "2026-10-11")
    at(monkeypatch, datetime(2026, 10, 12, 12))
    [eighty] = await triggers().budget_events(ctx(expenses_user))
    assert pace.type == "expenses_budget_pace" and eighty.type == "expenses_budget_80"
    assert pace.key == eighty.key  # the platform's dedup sends only the first


async def test_pace_waits_for_day_seven(expenses_client, expenses_user, monkeypatch):
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "30", "food", "2026-10-02")  # projected well over by any day 2-6 rate
    at(monkeypatch, datetime(2026, 10, 6, 12))
    assert await triggers().budget_events(ctx(expenses_user)) == []


async def test_a_zero_limit_and_no_budget_send_nothing(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await spend(expenses_client, "50", "transport", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user)) == []  # no budget
    await limit(expenses_user, "2026-10", food="100")  # transport reads 0
    assert await triggers().budget_events(ctx(expenses_user)) == []


async def test_a_named_category_carries_its_name_and_emoji(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await expenses_client.put("/v1/apps/expenses/categories/food", json={"name": "Ăn uống", "emoji": "🍜"})
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "100", "food", "2026-10-05")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.params["categoryName"] == "Ăn uống" and event.params["categoryEmoji"] == "🍜"


async def test_the_recap_comes_only_on_sunday_evening(expenses_client, expenses_user, monkeypatch):
    await spend(expenses_client, "50", "food", "2026-10-13")
    for local, sends in [
        (datetime(2026, 10, 18, 18, 59), False),  # Sunday, before 19:00
        (datetime(2026, 10, 18, 19, 0), True),
        (datetime(2026, 10, 18, 20, 59), True),
        (datetime(2026, 10, 17, 19, 30), False),  # Saturday
    ]:
        at(monkeypatch, local)
        recaps = [e for e in await triggers().budget_events(ctx(expenses_user)) if e.type == "expenses_weekly_recap"]
        assert bool(recaps) is sends, local


async def test_the_recap_needs_an_expense_in_the_last_fourteen_days(expenses_client, expenses_user, monkeypatch):
    await spend(expenses_client, "50", "food", "2026-10-04")  # 15 days before Sunday 18th
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))
    assert await triggers().budget_events(ctx(expenses_user)) == []
    await spend(expenses_client, "50", "food", "2026-10-05")  # 14 days back, today included
    [recap] = await triggers().budget_events(ctx(expenses_user))
    assert recap.key == "recap:2026-W42" and recap.compose is True


async def test_the_recap_sums_the_weeks_and_names_the_nearest_category(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))  # Sunday of ISO week 42 (Mon 12th)
    await limit(expenses_user, "2026-10", food="1000", transport="1000")
    await spend(expenses_client, "700", "food", "2026-10-06")  # last week
    await spend(expenses_client, "150", "food", "2026-10-14")  # this week; food now 850 = 85%
    await spend(expenses_client, "10", "transport", "2026-10-18")
    await spend(expenses_client, "9", "food", "2026-10-15", currency="USD")  # no USD budget: VND wins
    events = by_key(await triggers().budget_events(ctx(expenses_user)))
    recap = events["recap:2026-W42"]
    assert recap.type == "expenses_weekly_recap"
    assert recap.params == {
        "currency": "VND",
        "weekSpent": "160",
        "previousWeekSpent": "700",
        "dailyLeft": "81",  # (2000 - 860) / 14, floored
        "nearCategory": "food",
        "nearCategoryName": "",
        "nearPercent": "85",
    }
    assert "budget:2026-10:VND:food:early" in events  # the 80% warning rides along, before the recap


async def test_the_recap_without_a_budget_uses_the_weeks_main_currency(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))
    await spend(expenses_client, "9", "food", "2026-10-14", currency="USD")
    await spend(expenses_client, "50000", "food", "2026-10-15")
    await spend(expenses_client, "60000", "food", "2026-10-16")
    [recap] = await triggers().budget_events(ctx(expenses_user))
    # The most spent this week, by count of expenses: amounts in two currencies don't compare.
    assert recap.params["currency"] == "VND" and recap.params["dailyLeft"] == "" and recap.params["nearCategory"] == ""
```

> The spec says "the most spent this week". Amounts in different currencies cannot be compared, so the plan rules that the currency is the one with the **most expenses** this week; ties go to the larger previous-week count. This is recorded in the spec amendment.

Run `pytest apps/expenses/tests/test_expenses_triggers.py` on the private Mongo. It should FAIL with a KeyError for the `triggers` module.

- [ ] **Step 2: `apps/expenses/service/triggers.py`**

```python
"""Budget pushes (spec section 5). The scheduler calls budget_events every 15 minutes; dedup by key, the
daily quota, the per-app switch and composing the recap are the platform's. Events carry data only: the
clients word them (ExpensesAppEntry.notification)."""

from datetime import date, datetime, time, timedelta
from decimal import ROUND_FLOOR, Decimal
from zoneinfo import ZoneInfo

from server.sdk import AppContext, TriggerEvent

from .budgets import versions
from .categories import user_categories
from .ledger import ceil2, currency_budgets, days_in, minor_unit, month_of, totals
from .models import CurrencyBudget, Expense, ExpenseCategory

# Pushes wait for the user's day: none before 08:00 or from 21:00, local.
DAY_STARTS, DAY_ENDS = time(8), time(21)
RECAP_FROM = time(19)
SUNDAY = 6
# An expense this recent makes the user someone a weekly recap is for.
RECAP_LOOKBACK_DAYS = 14
WARN_AT = Decimal("0.8")


def _kind(spent: Decimal, limit: Decimal, projected: Decimal | None) -> str | None:
    if spent >= limit:
        return "full"
    if spent >= WARN_AT * limit:
        return "80"
    if projected is not None and projected > limit:
        return "pace"
    return None


def _per_day(left: Decimal, currency: str, today: date) -> str:
    days = days_in(month_of(today)) - today.day + 1
    return f"{(max(left, Decimal(0)) / days).quantize(minor_unit(currency), ROUND_FLOOR):f}"


def _look(categories: dict[str, ExpenseCategory], key: str) -> tuple[str, str]:
    row = categories.get(key)
    return (row.name if row else None) or "", (row.emoji if row else None) or ""


def budget_warnings(
    budgets: list[CurrencyBudget], today: date, categories: dict[str, ExpenseCategory]
) -> list[TriggerEvent]:
    """The current month's full, 80% and pace warnings, full ones first: the daily quota stops the scan."""
    month = month_of(today)
    full: list[TriggerEvent] = []
    early: list[TriggerEvent] = []
    for b in budgets:
        if not b.active:
            continue
        for r in b.rows:
            if r.limit <= 0:  # a plan to spend nothing there; the screen shows it as over
                continue
            kind = _kind(r.spent, r.limit, r.projected)
            if kind is None:
                continue
            name, emoji = _look(categories, r.category)
            slot = "full" if kind == "full" else "early"  # pace and 80% share one early warning a month
            event = TriggerEvent(
                key=f"budget:{month}:{b.currency}:{r.category}:{slot}",
                type=f"expenses_budget_{kind}",
                params={
                    "currency": b.currency,
                    "category": r.category,
                    "categoryName": name,
                    "categoryEmoji": emoji,
                    "spent": f"{r.spent:f}",
                    "limit": f"{r.limit:f}",
                    "projectedOver": f"{ceil2(r.projected - r.limit):f}" if kind == "pace" else "",
                    "dailyLeft": _per_day(r.limit - r.spent, b.currency, today),
                },
            )
            (full if kind == "full" else early).append(event)
    return full + early


async def _week(ctx: AppContext, first: date, last: date) -> tuple[dict[str, Decimal], dict[str, int]]:
    """Spent and expense count per currency, first..last inclusive. A week of rows: summed here."""
    rows = await ctx.repo(Expense).find(Expense.spent_on >= first, Expense.spent_on <= last).to_list()
    spent: dict[str, Decimal] = {}
    count: dict[str, int] = {}
    for e in rows:
        spent[e.currency] = spent.get(e.currency, Decimal(0)) + e.amount
        count[e.currency] = count.get(e.currency, 0) + 1
    return spent, count


async def _recap(
    ctx: AppContext, today: date, budgets: list[CurrencyBudget], categories: dict[str, ExpenseCategory]
) -> TriggerEvent | None:
    since = today - timedelta(days=RECAP_LOOKBACK_DAYS - 1)
    if await ctx.repo(Expense).find(Expense.spent_on >= since, Expense.spent_on <= today).count() == 0:
        return None
    monday = today - timedelta(days=today.weekday())
    week, week_count = await _week(ctx, monday, today)
    before, before_count = await _week(ctx, monday - timedelta(days=7), monday - timedelta(days=1))
    active = {b.currency: b for b in budgets if b.active}
    seen = sorted(set(week) | set(before), key=lambda c: (-week_count.get(c, 0), -before_count.get(c, 0), c))
    currency = next((c for c in seen if c in active), None) or next(iter(seen), None) or next(iter(active), None)
    if currency is None:
        return None
    budget = active.get(currency)
    near = None
    if budget is not None:
        ratios = [(r.spent / r.limit, r.category) for r in budget.rows if r.limit > 0 and r.spent >= WARN_AT * r.limit]
        near = max(ratios, default=None)
    name, _ = _look(categories, near[1]) if near else ("", "")
    iso = today.isocalendar()
    return TriggerEvent(
        key=f"recap:{iso.year}-W{iso.week:02d}",
        type="expenses_weekly_recap",
        params={
            "currency": currency,
            "weekSpent": f"{week.get(currency, Decimal(0)):f}",
            "previousWeekSpent": f"{before.get(currency, Decimal(0)):f}",
            "dailyLeft": f"{budget.daily_left:f}" if budget is not None and budget.daily_left is not None else "",
            "nearCategory": near[1] if near else "",
            "nearCategoryName": name,
            "nearPercent": str(int(near[0] * 100)) if near else "",
        },
        compose=True,
    )


async def budget_events(ctx: AppContext) -> list[TriggerEvent]:
    if not ctx.timezone:
        return []
    now = datetime.now(ZoneInfo(ctx.timezone))
    if not DAY_STARTS <= now.time() < DAY_ENDS:
        return []
    today = now.date()
    month = month_of(today)
    rows = await user_categories(ctx)
    categories = {r.key: r for r in rows}
    # previous=[]: suggestions are for the editor, not for pushes.
    budgets = currency_budgets(month, [r.key for r in rows], await totals(ctx, month), [], await versions(ctx), today)
    events = budget_warnings(budgets, today, categories)
    if today.weekday() == SUNDAY and now.time() >= RECAP_FROM:
        recap = await _recap(ctx, today, budgets, categories)
        if recap is not None:
            events.append(recap)
    return events


TRIGGERS = [budget_events]
```

Notes for the implementer:
- `int(near[0] * 100)` truncates toward zero, which is the floor for a positive ratio.
- If ruff or the isolation lint objects to any import, adapt it minimally.
- Make sure `Expense.spent_on` comparisons with `date` work the way `ledger.month_range` uses them. Read `ledger.py` and copy its query shape if it differs, for example a `datetime` bound.

- [ ] **Step 3: Wiring**
  - `app.toml` gains `notifications = true`.
  - In `service/__init__.py`, add `from .triggers import TRIGGERS` and put `"TRIGGERS"` in `__all__`.

- [ ] **Step 4: Run.**
  - `pytest apps/expenses` → PASS.
  - Also run `pytest server/tests/test_loader.py server/tests/test_trigger_scan.py server/tests/test_plugin_conformance.py`; the app now exports triggers.
  - Then `ruff check`, `ruff format --check` and `check_isolation`.

- [ ] **Step 5: Commit.** Message: `feat(expenses): budget pushes: full, 80% and pace warnings within the user's day, and a Sunday recap`.

---

### Task 3: Android: Expenses words its pushes

**Files:**
- `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`
- `apps/expenses/ui/src/main/res/values/strings.xml` and `values-vi/strings.xml`
- `apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt` (new, plain JUnit like `RemindersAppEntryTest.kt`)
- `web/src/generated/strings` (codegen)

**Interfaces:**
- **Consumes:** Task 1's `NotificationArg`, `AppNotification(titleArgs)` and `notification(data, locale)`; plan 1's `DefaultCategory.of(key)?.label`; `formatMoney(amount, currency, locale)` from `ExpenseFormat.kt`.

**Strings.** Read the existing Expenses strings first and match their tone.

| name | EN | VI |
|---|---|---|
| `expenses_push_pace_title` | %1$s is going fast | %1$s đang tiêu nhanh |
| `expenses_push_pace_body` | At this pace you\'ll go ~%1$s over. %2$s a day keeps you within %3$s. | Theo đà này bạn sẽ vượt ~%1$s. Tiêu %2$s mỗi ngày để giữ trong %3$s. |
| `expenses_push_80_title` | %1$s is near its limit | %1$s sắp chạm hạn mức |
| `expenses_push_80_body` | You\'ve spent %1$s of %2$s. %3$s a day keeps you within it. | Bạn đã chi %1$s trên %2$s. Tiêu %3$s mỗi ngày để không vượt. |
| `expenses_push_full_title` | %1$s budget used up | Đã dùng hết hạn mức %1$s |
| `expenses_push_full_body` | You\'ve spent %1$s of %2$s this month. | Tháng này bạn đã chi %1$s trên %2$s. |
| `expenses_push_recap_title` | Your week in spending | Chi tiêu tuần này |
| `expenses_push_recap_body` | You spent %1$s this week (%2$s last week). | Tuần này bạn chi %1$s (tuần trước %2$s). |
| `expenses_push_recap_body_daily` | You spent %1$s this week (%2$s last week). %3$s a day left this month. | Tuần này bạn chi %1$s (tuần trước %2$s). Còn %3$s mỗi ngày cho tháng này. |
| `expenses_push_recap_body_near` | You spent %1$s this week (%2$s last week). %3$s a day left this month; %4$s is at %5$s%% of its limit. | Tuần này bạn chi %1$s (tuần trước %2$s). Còn %3$s mỗi ngày cho tháng này; %4$s đã dùng %5$s%% hạn mức. |

> `%%`: check that `tools/codegen` and the web `t()` both render `%%` as `%`. If the web formatter does not, use the word "percent" or move the `%` into the argument, and keep both clients identical.

- [ ] **Step 1: Failing tests** (`ExpensesAppEntryTest.kt`). Each assertion checks resource ids and arguments, the way `RemindersAppEntryTest` does:
  - `a pace push names the category and says how far over and how much a day`: a default `food` gives `titleArgs == [Res(expenses_category_food)]` and three formatted money body args.
  - `a named category is named by its own words`: `categoryName = "Ăn uống"` gives `titleArgs == [Text("Ăn uống")]`.
  - `the eighty percent and full pushes carry spent and limit`.
  - `the recap picks its body by what it knows`: no `dailyLeft` uses `_recap_body`, a `dailyLeft` uses `_body_daily`, and a `nearCategory` uses `_body_near` with the label and the percent.
  - `a budget push opens Expenses on the current month`: `params` is empty.
  - `anything else is not Expenses' push`: an unknown type, or missing `spent`/`limit`, gives null.

  Money arguments are `NotificationArg.Text(formatMoney(amount, currency, locale))`. Pass `Locale.US` in the tests so the expected strings are stable.

- [ ] **Step 2: Implement** `override fun notification(data: Map<String, String>, locale: Locale): AppNotification?` in `ExpensesAppEntry.kt`. Keep it small, one `when (data["type"])`.
  - Build the category label with a helper: `categoryName` if non-blank, else `NotificationArg.Res((DefaultCategory.of(key) ?: DefaultCategory.Other).label)`.
  - Return null when a required param is missing or not a decimal.
  - Comment where the keys come from (`triggers.py`).

- [ ] **Step 3: Run.**
  - Gradle: `ktlintCheck :apps-expenses-ui:testDebugUnitTest lintDebug`.
  - Codegen: `uv run python tools/codegen/generate.py`, then commit `web/src/generated/strings`.
  - `check_composable_strings.py`.
  - `check_parity.py`. It turns red until Task 4 ports these titles; that is accepted, because Task 4 comes next.

- [ ] **Step 4: Commit.** Message: `feat(expenses-ui): budget pushes in the user's language`.

---

### Task 4: Web: Expenses words its pushes

**Files:**
- `web/src/apps/expenses/expensesLogic.ts` and `expensesLogic.test.ts`
- `web/src/apps/expenses/ExpensesAppEntry.ts`
- `web/src/shell/push/pushContent.ts`, for `NOTIFIERS.expenses`

- [ ] **Step 1: Port the tests.** Port every Task 3 test into `expensesLogic.test.ts` with **identical titles**, under a `// ExpensesAppEntryTest.kt` comment. Web arguments:
  - money is the already formatted string, formatted with `formatMoney` from the same file and the passed locale;
  - a default category label is `{ key: defaultLabelKey(key) }`;
  - a named category is its string.

  Then add a `pushContent.test.ts` case: `an Expenses budget push is localized and opens Expenses`, which renders the EN title "Food is going fast" with the route `routeOf("expenses", {})`. Add the same title on Android in `PushNotificationTest.kt`, only if that file already registers the real Expenses entry. Otherwise add the web case alone, with a comment saying it is web-only.

  Run `npm test -- expenses push`. It should FAIL.
- [ ] **Step 2: Implement** `expensesNotification(data, locale)` in `expensesLogic.ts`, mirroring the Kotlin `when`.
  - `expensesLogic.ts` must stay React-free, because the service worker imports it.
  - Wire it with `notification: expensesNotification` in `ExpensesAppEntry.ts`, and replace the "No push builder" comment.
  - Add `expenses: expensesNotification` to `NOTIFIERS`.
- [ ] **Step 3: Run.** Run `npm run typecheck`, `lint`, `test`, `build` and `sw` from `web/`, and `check_parity.py` from the repo root. All must be green, and parity green again.
- [ ] **Step 4: Commit.** Message: `feat(web): budget pushes on the web, in the service worker too`.

---

### Task 5: Gates and verification

- [ ] **Step 1:** Run `bash tools/local/gate.sh all` with the emulator closed. Since a120fed8, a failing section fails the gate.
- [ ] **Step 2: Live check, best effort.**
  - With a local backend that has FCM credentials, a budget past 80%, and a device with a matching timezone and Device row, the 15-minute scan sends a push. To avoid waiting, set `SUPERIN_SCHEDULER_INTERVAL_SECONDS` low if that setting exists.
  - The emulator shows it in EN, opens Expenses, and gets no second early warning on the next scan.
  - Save screenshots to `.superpowers/screens/budget/plan3-*.png`.
  - Without FCM credentials locally, mark this SKIPPED with the reason. The Robolectric presenter test and the server scan test still cover the path.
- [ ] **Step 3:** Run `PYTHONIOENCODING=utf-8 uv run python -m tools.evals.language_drift --runs 3 --mongo mongodb://localhost:27024`. No prompt or description changed, so this is a guard only.
