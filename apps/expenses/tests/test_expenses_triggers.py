import sys
from datetime import UTC, datetime
from decimal import Decimal

import pytest

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"  # UTC+7


def triggers():
    return sys.modules["superin_apps.expenses.service.triggers"]


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


@pytest.fixture(autouse=True)
def budget_pushes_on(expenses_client, monkeypatch):
    """Every test here runs with the rollout switch on; the one test of the switch turns it back off.
    expenses_client loads the plugin, so its module exists to patch."""
    monkeypatch.setattr(triggers(), "BUDGET_PUSHES", True)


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


async def limit(user, month: str, currency: str = "VND", **limits: str) -> None:
    await budgets().write_limits(ctx(user), currency, month, {k: Decimal(v) for k, v in limits.items()})


def by_key(events) -> dict:
    return {e.key: e for e in events}


async def test_budget_pushes_stay_off_until_the_switch_is_on(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user))  # on: the full warning
    monkeypatch.setattr(triggers(), "BUDGET_PUSHES", False)
    assert await triggers().budget_events(ctx(expenses_user)) == []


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


async def test_a_usd_warning_spreads_what_is_left_to_the_cent(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 10, 12))  # 22 days left, today included
    await limit(expenses_user, "2026-10", currency="USD", food="100")
    await spend(expenses_client, "85", "food", "2026-10-02", currency="USD")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.key == "budget:2026-10:USD:food:early"
    assert event.params["dailyLeft"] == "0.68"  # 15 / 22 = 0.6818..., floored to the cent


async def test_two_budgets_in_two_currencies_each_give_their_events(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 10, 12))
    await limit(expenses_user, "2026-10", food="100")
    await limit(expenses_user, "2026-10", currency="USD", transport="100")
    await spend(expenses_client, "100", "food", "2026-10-02")
    await spend(expenses_client, "85", "transport", "2026-10-03", currency="USD")
    events = await triggers().budget_events(ctx(expenses_user))
    assert [e.key for e in events] == ["budget:2026-10:VND:food:full", "budget:2026-10:USD:transport:early"]
    assert [e.params["currency"] for e in events] == ["VND", "USD"]


async def test_on_the_last_day_what_is_left_is_all_for_today(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 31, 12))  # one day left: today
    await limit(expenses_user, "2026-10", food="1000")
    await spend(expenses_client, "850", "food", "2026-10-05")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.type == "expenses_budget_80" and event.params["dailyLeft"] == "150"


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


async def test_a_user_without_a_budget_is_not_read_outside_the_recap(expenses_client, expenses_user, monkeypatch):
    category = sys.modules["superin_apps.expenses.service.models"].ExpenseCategory
    at(monkeypatch, datetime(2026, 10, 20, 12))  # a Tuesday
    assert await triggers().budget_events(ctx(expenses_user)) == []
    # user_categories seeds the defaults on first read: none here means it was never called.
    assert await ctx(expenses_user).repo(category).find().count() == 0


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
    await spend(expenses_client, "50", "food", "2026-10-04")  # 14 days before Sunday 18th: day 15, today counted
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))
    assert await triggers().budget_events(ctx(expenses_user)) == []
    await spend(expenses_client, "50", "food", "2026-10-05")  # 13 days before: day 14, today counted
    [recap] = await triggers().budget_events(ctx(expenses_user))
    assert recap.key == "recap:2026-W42" and recap.compose is False  # templated: no report path for AI pushes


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
