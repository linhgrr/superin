import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from pathlib import Path

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"
SETTINGS = "/v1/apps/expenses/settings"


def settings():
    return sys.modules["superin_apps.expenses.service.settings"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def period():
    return sys.modules["superin_apps.expenses.service.period"]


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


async def test_reading_the_day_is_one_and_writes_no_row(expenses_client, expenses_user):
    c = ctx(expenses_user)
    assert await settings().read_start_day(c) == 1
    assert await c.repo(models().ExpenseSettings).find().count() == 0


async def test_setting_the_day_reports_before_and_after_and_a_repeat_writes_nothing(expenses_client, expenses_user):
    s, c = settings(), ctx(expenses_user)
    assert await s.set_start_day(c, 15) == (1, 15)
    stamp = (await c.repo(models().ExpenseSettings).find_one()).updated_at
    assert await s.set_start_day(c, 15) == (15, 15)
    assert (await c.repo(models().ExpenseSettings).find_one()).updated_at == stamp
    assert await s.read_start_day(c) == 15


async def test_get_answers_one_by_default(expenses_client):
    r = await expenses_client.get(SETTINGS)
    assert r.status_code == 200
    assert r.json() == {"start_day": 1}


async def test_change_names_the_current_period(expenses_client, expenses_user):
    result = await settings().change(ctx(expenses_user), 15, date(2026, 11, 10))
    assert result.model_dump(mode="json") == {
        "start_day": 15,
        "previous_start_day": 1,
        "current_month": "2026-10",
        "from_day": "2026-10-15",
        "to_day": "2026-11-14",
        "budgets_from": [],
    }


async def test_put_without_today_leaves_the_period_empty(expenses_client):
    r = await expenses_client.put(SETTINGS, json={"start_day": 15})
    assert r.status_code == 200
    body = r.json()
    assert (body["start_day"], body["previous_start_day"]) == (15, 1)
    assert (body["current_month"], body["from_day"], body["to_day"]) == (None, None, None)


async def test_put_with_today_answers_what_period_computes(expenses_client):
    # _check_today refuses a day far from the server's, so the REST case uses the real UTC date.
    today = datetime.now(UTC).date()
    r = await expenses_client.put(SETTINGS, params={"today": today.isoformat()}, json={"start_day": 15})
    assert r.status_code == 200
    key = period().period_of(today, 15)
    first, end = period().period_range(key, 15)
    body = r.json()
    assert (body["current_month"], body["from_day"], body["to_day"]) == (
        key,
        first.isoformat(),
        (end - timedelta(days=1)).isoformat(),
    )
    assert (await expenses_client.get(SETTINGS)).json() == {"start_day": 15}


async def test_the_same_put_twice_reports_no_change_the_second_time(expenses_client):
    await expenses_client.put(SETTINGS, json={"start_day": 15})
    second = (await expenses_client.put(SETTINGS, json={"start_day": 15})).json()
    assert second["previous_start_day"] == second["start_day"] == 15


async def test_a_bad_day_is_422(expenses_client):
    for bad in (0, 32, "x"):
        assert (await expenses_client.put(SETTINGS, json={"start_day": bad})).status_code == 422


async def test_a_far_off_today_is_422(expenses_client):
    r = await expenses_client.put(SETTINGS, params={"today": "2020-01-01"}, json={"start_day": 15})
    assert r.status_code == 422


async def test_a_budget_that_turns_on_later_is_named_with_its_first_day(expenses_client, expenses_user):
    c = ctx(expenses_user)
    await budgets().write_limits(c, "VND", "2026-11", {"food": Decimal(1)})
    result = await settings().change(c, 15, date(2026, 11, 10))
    assert [b.model_dump(mode="json") for b in result.budgets_from] == [{"currency": "VND", "from_day": "2026-11-15"}]


async def test_an_active_budget_and_a_later_tombstone_name_nothing(expenses_client, expenses_user):
    c, b = ctx(expenses_user), budgets()
    await b.write_limits(c, "VND", "2026-09", {"food": Decimal(1)})
    assert settings().budgets_from(await b.versions(c), 15, "2026-10") == []
    await b.write_limits(c, "VND", "2026-12", None)
    await b.write_limits(c, "EUR", "2026-12", None)  # off now and "turning off" later: not a budget that turns on
    assert settings().budgets_from(await b.versions(c), 15, "2026-10") == []


def test_the_manifest_lists_the_collection():
    toml = Path(__file__).parents[1] / "app.toml"
    assert "expenses.settings" in toml.read_text(encoding="utf-8")
