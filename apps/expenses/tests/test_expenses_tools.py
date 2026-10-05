import sys
from datetime import UTC, date, datetime
from decimal import Decimal

import pytest

from server.agent.dispatch import dispatch
from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone)


async def test_log_writes_and_returns_a_card_with_the_month_category_total(expenses_client, expenses_user):
    t = tools()
    await t.expenses_log(ctx(expenses_user), Decimal("12.50"), "USD", "Breakfast", "food", date(2026, 10, 1))
    out = await t.expenses_log(ctx(expenses_user), Decimal("14"), "USD", "Lunch", "food", date(2026, 10, 5))
    card = out.pop("display")
    assert out["amount"] == "14" and out["spent_on"] == "2026-10-05"
    assert card["app_id"] == "expenses" and card["title"] == "Lunch"
    assert card["params"] == {
        "expenseId": out["id"],
        "amount": "14",
        "currency": "USD",
        "category": "food",
        "spentOn": "2026-10-05",
        "monthTotal": "26.50",
        "event": "logged",
    }


async def test_log_defaults_to_the_users_local_today(expenses_client, expenses_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 31))
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "VND", "Trà đá", "food")
    assert out["spent_on"] == "2026-10-31"


async def test_today_is_the_zones_date_not_utcs(expenses_client, expenses_user, monkeypatch):
    # 2026-10-31 17:30 UTC is already 2026-11-01 00:30 in Ho Chi Minh City.
    t = tools()

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 31, 17, 30, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    assert t._today(ctx(expenses_user)) == date(2026, 11, 1)


async def test_log_without_a_zone_needs_an_explicit_day(expenses_client, expenses_user):
    t = tools()
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_log(no_zone, Decimal("3"), "USD", "Coffee", "food") == {"error": "timezone_unknown"}
    out = await t.expenses_log(no_zone, Decimal("3"), "USD", "Coffee", "food", date(2026, 10, 2))
    assert out["spent_on"] == "2026-10-02"


async def test_list_is_scoped_to_a_month_and_a_category_and_capped(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    for i in range(3):
        await t.expenses_log(c, Decimal("1"), "USD", f"Bus {i}", "transport", date(2026, 10, 2 + i))
    await t.expenses_log(c, Decimal("9"), "USD", "Dinner", "food", date(2026, 10, 1))
    await t.expenses_log(c, Decimal("9"), "USD", "Old dinner", "food", date(2026, 9, 9))
    rows = await t.expenses_list(c, month="2026-10", category="transport", limit=2)
    assert [r["title"] for r in rows] == ["Bus 2", "Bus 1"]
    assert len(await t.expenses_list(c, month="2026-10", limit=500)) == 4


async def test_summary_has_totals_and_the_previous_month(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("10"), "USD", "Taxi", "transport", date(2026, 9, 3))
    await t.expenses_log(c, Decimal("4.25"), "USD", "Lunch", "food", date(2026, 10, 3))
    summary = await t.expenses_summary(c, month="2026-10")
    assert summary["month"] == "2026-10" and summary["previous_month"] == "2026-09"
    assert summary["totals"][0]["total"] == "4.25"
    assert summary["previous_totals"][0]["total"] == "10"


async def test_update_changes_fields_and_cards_updated(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    logged = await t.expenses_log(c, Decimal("14"), "USD", "Lunch", "food", date(2026, 10, 5))
    out = await t.expenses_update(c, logged["id"], amount=Decimal("15.75"), category="entertainment")
    card = out.pop("display")
    assert out["amount"] == "15.75" and out["category"] == "entertainment" and out["title"] == "Lunch"
    assert card["params"]["event"] == "updated" and card["params"]["monthTotal"] == "15.75"


async def test_update_and_delete_unknown_ids_say_not_found(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    assert await t.expenses_update(c, "0" * 24, title="x") == {"error": "not_found"}
    assert await t.expenses_update(c, "garbage", title="x") == {"error": "not_found"}
    assert await t.expenses_delete(c, "0" * 24) == {"error": "not_found"}


async def test_another_users_tools_cannot_touch_my_expense(expenses_client, expenses_user):
    t = tools()
    logged = await t.expenses_log(ctx(expenses_user), Decimal("14"), "USD", "Lunch", "food", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.expenses_update(other, logged["id"], title="x") == {"error": "not_found"}
    assert await t.expenses_delete(other, logged["id"]) == {"error": "not_found"}
    assert await t.expenses_list(other, month="2026-10") == []


async def test_delete_removes(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    logged = await t.expenses_log(c, Decimal("14"), "USD", "Lunch", "food", date(2026, 10, 5))
    assert await t.expenses_delete(c, logged["id"]) == {"deleted": logged["id"]}
    assert await t.expenses_list(c, month="2026-10") == []


@pytest.mark.parametrize(
    "args",
    [
        {"amount": "0", "currency": "USD", "title": "x", "category": "food"},
        {"amount": "1.999", "currency": "USD", "title": "x", "category": "food"},
        {"amount": "5", "currency": "dollars", "title": "x", "category": "food"},
        {"amount": "5", "currency": "USD", "title": "x", "category": "groceries"},
    ],
)
async def test_dispatch_rejects_what_rest_rejects(expenses_client, expenses_user, args):
    tool_def = tools().expenses_log.__tool__
    result = await dispatch(tool_def, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_model_sees_amount_as_a_string_and_category_as_an_enum(expenses_client):
    schema = tools().expenses_log.__tool__.params_schema
    assert schema["properties"]["amount"]["type"] == "string"
    assert set(schema["properties"]["category"]["enum"]) == {
        "food",
        "transport",
        "shopping",
        "bills",
        "entertainment",
        "health",
        "other",
    }


async def test_the_log_description_tells_the_model_to_ask_for_a_missing_currency(expenses_client):
    assert "never guess" in tools().expenses_log.__tool__.description


async def test_five_tools_registered(expenses_client):
    names = {t["name"] for t in (await expenses_client.get("/v1/debug/tools")).json()}
    assert {"expenses.log", "expenses.list", "expenses.summary", "expenses.update", "expenses.delete"} <= names


async def test_tools_refuse_a_future_date_against_the_users_today(expenses_client, expenses_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 5))
    c = ctx(expenses_user)
    tomorrow = date(2026, 10, 6)
    assert await t.expenses_log(c, Decimal("3"), "USD", "Coffee", "food", tomorrow) == {"error": "future_date"}
    ok = await t.expenses_log(c, Decimal("3"), "USD", "Coffee", "food", date(2026, 10, 5))
    assert ok["spent_on"] == "2026-10-05"
    assert await t.expenses_update(c, ok["id"], spent_on=tomorrow) == {"error": "future_date"}
    assert (await t.expenses_update(c, ok["id"], spent_on=date(2026, 10, 4)))["spent_on"] == "2026-10-04"


async def test_without_a_zone_the_bound_is_utc_today_plus_one(expenses_client, expenses_user, monkeypatch):
    t = tools()

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 5, 12, 0, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    c = ctx(expenses_user, timezone=None)
    assert await t.expenses_log(c, Decimal("3"), "USD", "Coffee", "food", date(2026, 10, 7)) == {
        "error": "future_date"
    }
    ok = await t.expenses_log(c, Decimal("3"), "USD", "Coffee", "food", date(2026, 10, 6))
    assert ok["spent_on"] == "2026-10-06"
