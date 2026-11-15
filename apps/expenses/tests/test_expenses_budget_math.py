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
    [
        ("2740000", "2800000"),
        ("14.37", "15"),
        ("0", "0"),
        ("100", "100"),
        ("0.5", "0.50"),
        ("99.1", "100"),
        ("0.05", "0.05"),
    ],
)
async def test_suggestions_round_up_to_two_significant_digits(expenses_client, spent, suggested):
    got = ledger().ceil2(Decimal(spent))
    # The text itself: never an exponent, never more than two decimals.
    assert str(got) == suggested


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
    [b] = ledger().currency_budgets(
        OCT, 1, KEYS, [total("VND", food="10")], [], [version("VND", OCT, {"food": "50"})], None
    )
    assert [(r.category, r.limit) for r in b.rows] == [("food", 50), ("transport", 0), ("other", 0)]
    assert b.active and b.total_limit == 50 and b.total_spent == 10 and b.remaining == 40


async def test_no_budget_suggests_last_months_spending_per_category(expenses_client):
    [b] = ledger().currency_budgets(
        OCT, 1, KEYS, [total("VND", food="10")], [total("VND", food="2740000", other="14.37")], [], None
    )
    assert not b.active and b.rows == [] and b.from_month is None
    assert b.suggested == {"food": Decimal(2800000), "transport": Decimal(0), "other": Decimal(15)}


async def test_a_currency_spent_only_last_month_still_gets_a_budget_entry(expenses_client):
    # The 1st of a month can still offer "Set a budget" (plan 2 deviation 1).
    [b] = ledger().currency_budgets(OCT, 1, KEYS, [], [total("VND", food="40000")], [], None)
    assert b.currency == "VND" and b.total_spent == 0 and b.suggested["food"] == 40000


async def test_daily_left_divides_by_the_days_left_including_today(expenses_client):
    v = [version("VND", OCT, {"food": "3100000"})]
    [b] = ledger().currency_budgets(OCT, 1, KEYS, [total("VND", food="100000")], [], v, date(2026, 10, 1))
    assert b.daily_left == Decimal(96774)  # 3,000,000 / 31, floored to the dong
    [last] = ledger().currency_budgets(OCT, 1, KEYS, [total("VND", food="100000")], [], v, date(2026, 10, 31))
    assert last.daily_left == 3000000


async def test_daily_left_is_zero_when_over_and_absent_in_a_past_month(expenses_client):
    v = [version("USD", OCT, {"food": "10"})]
    [over] = ledger().currency_budgets(OCT, 1, KEYS, [total("USD", food="12.50")], [], v, date(2026, 10, 20))
    assert over.remaining == Decimal("-2.50") and over.daily_left == Decimal("0.00")
    [past] = ledger().currency_budgets(OCT, 1, KEYS, [total("USD", food="5")], [], v, date(2026, 11, 3))
    assert past.daily_left is None and past.pace is None


async def test_projection_and_pace_start_on_day_seven_and_pick_the_largest_overshoot(expenses_client):
    v = [version("USD", OCT, {"food": "100", "transport": "50", "other": "0"})]
    spent = [total("USD", food="70", transport="20", other="5")]
    [early] = ledger().currency_budgets(OCT, 1, KEYS, spent, [], v, date(2026, 10, 6))
    assert all(r.projected is None for r in early.rows) and early.pace is None
    [b] = ledger().currency_budgets(OCT, 1, KEYS, spent, [], v, date(2026, 10, 10))
    # food 70/10*31 = 217 (117 over, said as ~120); transport 62 (12 over); other has a 0 limit, never the pace.
    assert {r.category: r.projected for r in b.rows} == {"food": 217, "transport": 62, "other": Decimal("15.50")}
    assert b.pace.category == "food" and str(b.pace.over) == "120"


async def test_a_category_already_over_its_limit_is_never_the_pace(expenses_client):
    # food is over already (it shows "Over X"); transport, still under, is the one on pace to go over.
    v = [version("USD", OCT, {"food": "50", "transport": "50", "other": "100"})]
    spent = [total("USD", food="80", transport="20", other="5")]
    [b] = ledger().currency_budgets(OCT, 1, KEYS, spent, [], v, date(2026, 10, 10))
    assert b.pace.category == "transport" and str(b.pace.over) == "12"
    [only_over] = ledger().currency_budgets(
        OCT, 1, KEYS, [total("USD", food="80", transport="5", other="5")], [], v, date(2026, 10, 10)
    )
    assert only_over.pace is None


async def test_currencies_come_sorted_and_two_currencies_never_mix(expenses_client):
    v = [version("VND", OCT, {"food": "10"})]
    out = ledger().currency_budgets(OCT, 1, KEYS, [total("USD", food="1"), total("VND", food="2")], [], v, None)
    assert [(b.currency, b.active, b.total_spent) for b in out] == [("USD", False, 1), ("VND", True, 2)]


# Pay-period spec §2.2: under a start day of 15, "2026-11" is 15/11..14/12, 30 days.
NOV = "2026-11"


async def test_daily_left_divides_by_the_days_left_in_the_users_month(expenses_client):
    v = [version("VND", NOV, {"food": "3000010"})]
    [b] = ledger().currency_budgets(NOV, 15, KEYS, [total("VND", food="500000")], [], v, date(2026, 11, 20))
    assert b.daily_left == Decimal(100000)  # 2,500,010 over the 25 days 20/11..14/12, floored to the dong
    assert ledger().per_day_left(Decimal(250), "VND", date(2026, 11, 20), 15) == 10


async def test_projection_starts_on_day_seven_of_the_users_month(expenses_client):
    v = [version("USD", NOV, {"food": "100"})]
    spent = [total("USD", food="70")]
    [day_six] = ledger().currency_budgets(NOV, 15, KEYS, spent, [], v, date(2026, 11, 20))
    assert all(r.projected is None for r in day_six.rows)
    [day_seven] = ledger().currency_budgets(NOV, 15, KEYS, spent, [], v, date(2026, 11, 21))
    assert day_seven.rows[0].projected == 300  # 70 / 7 * 30


async def test_the_14th_belongs_to_the_month_before_under_a_start_of_15(expenses_client):
    v = [version("USD", NOV, {"food": "100"})]
    [b] = ledger().currency_budgets(NOV, 15, KEYS, [total("USD", food="70")], [], v, date(2026, 11, 14))
    assert b.daily_left is None and all(r.projected is None for r in b.rows)
