import sys
from datetime import UTC, date, datetime
from decimal import Decimal

import pytest

from server.agent.dispatch import dispatch
from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def ctx(user_id: str, timezone: str | None = ZONE, user_message: str | None = None) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone, user_message=user_message)


async def test_log_writes_and_returns_a_card_with_the_month_category_total(expenses_client, expenses_user):
    t = tools()
    await t.expenses_log(ctx(expenses_user), Decimal("12.50"), "Breakfast", "food", "USD", "USD", date(2026, 10, 1))
    out = await t.expenses_log(ctx(expenses_user), Decimal("14"), "Lunch", "food", "USD", "USD", date(2026, 10, 5))
    card = out.pop("display")
    assert out["amount"] == "14" and out["spent_on"] == "2026-10-05"
    assert card["app_id"] == "expenses" and card["title"] == "Lunch"
    assert card["params"] == {
        "expenseId": out["id"],
        "amount": "14",
        "currency": "USD",
        "category": "food",
        "categoryName": "",
        "categoryEmoji": "",
        "spentOn": "2026-10-05",
        "monthTotal": "26.50",
        "monthLimit": "",
        "event": "logged",
    }


async def test_log_defaults_to_the_users_local_today(expenses_client, expenses_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 31))
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "Trà đá", "food", "VND", "VND")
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
    assert await t.expenses_log(no_zone, Decimal("3"), "Coffee", "food", "USD", "USD") == {"error": "timezone_unknown"}
    out = await t.expenses_log(no_zone, Decimal("3"), "Coffee", "food", "USD", "USD", date(2026, 10, 2))
    assert out["spent_on"] == "2026-10-02"


async def test_list_is_scoped_to_a_month_and_a_category_and_capped(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    for i in range(3):
        await t.expenses_log(c, Decimal("1"), f"Bus {i}", "transport", "USD", "USD", date(2026, 10, 2 + i))
    await t.expenses_log(c, Decimal("9"), "Dinner", "food", "USD", "USD", date(2026, 10, 1))
    await t.expenses_log(c, Decimal("9"), "Old dinner", "food", "USD", "USD", date(2026, 9, 9))
    rows = await t.expenses_list(c, month="2026-10", category="transport", limit=2)
    assert [r["title"] for r in rows] == ["Bus 2", "Bus 1"]
    assert len(await t.expenses_list(c, month="2026-10", limit=500)) == 4


async def test_summary_has_totals_and_the_previous_month(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("10"), "Taxi", "transport", "USD", "USD", date(2026, 9, 3))
    await t.expenses_log(c, Decimal("4.25"), "Lunch", "food", "USD", "USD", date(2026, 10, 3))
    summary = await t.expenses_summary(c, month="2026-10")
    assert summary["month"] == "2026-10" and summary["previous_month"] == "2026-09"
    assert summary["totals"][0]["total"] == "4.25"
    assert summary["previous_totals"][0]["total"] == "10"


async def test_update_changes_fields_and_cards_updated(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    logged = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", "USD", date(2026, 10, 5))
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
    logged = await t.expenses_log(ctx(expenses_user), Decimal("14"), "Lunch", "food", "USD", "USD", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.expenses_update(other, logged["id"], title="x") == {"error": "not_found"}
    assert await t.expenses_delete(other, logged["id"]) == {"error": "not_found"}
    assert await t.expenses_list(other, month="2026-10") == []


async def test_delete_removes(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    logged = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", "USD", date(2026, 10, 5))
    assert await t.expenses_delete(c, logged["id"]) == {"deleted": logged["id"]}
    assert await t.expenses_list(c, month="2026-10") == []


@pytest.mark.parametrize(
    "args",
    [
        {"amount": "0", "currency": "USD", "currency_evidence": "USD", "title": "x", "category": "food"},
        {"amount": "1.999", "currency": "USD", "currency_evidence": "USD", "title": "x", "category": "food"},
        {"amount": "5", "currency": "dollars", "currency_evidence": "USD", "title": "x", "category": "food"},
        {"amount": "5", "currency": "USD", "currency_evidence": "USD", "title": "x", "category": " "},
    ],
)
async def test_dispatch_rejects_what_rest_rejects(expenses_client, expenses_user, args):
    tool_def = tools().expenses_log.__tool__
    result = await dispatch(tool_def, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_model_sees_amount_as_a_string_and_category_as_free_text(expenses_client):
    schema = tools().expenses_log.__tool__.params_schema
    assert schema["properties"]["amount"]["type"] == "string"
    assert schema["properties"]["category"]["type"] == "string"
    assert "enum" not in schema["properties"]["category"]


async def test_the_log_description_leaves_an_unnamed_currency_out_and_asks_openly(expenses_client):
    tool = tools().expenses_log.__tool__
    assert "never guess" in tool.description and "k means thousand" in tool.description
    assert "never a yes/no question" in tool.description
    required = tool.params_schema["required"]
    assert "currency" not in required and "currency_evidence" not in required
    assert tool.description.isascii()


@pytest.mark.parametrize(
    ("message", "evidence", "currency"),
    [
        ("lunch $14", "$14", "USD"),
        ("lunch 14 usd", "14 usd", "USD"),
        ("ăn trưa 50.000d", "50.000d", "VND"),
        ("cà phê 30k đồng", "30k đồng", "VND"),
        ("coffee 3 euros", "3 euros", "EUR"),
        ("500 THB", "500 THB", "THB"),
        ("vnd", "vnd", "VND"),
        ("50.000 Đồng", "50.000 dong", "VND"),
        ("ăn trưa 50kđ", "50kđ", "VND"),
        ("ăn trưa 50k đ", "50k đ", "VND"),
        ("cafe 30kd", "30kd", "VND"),
        ("ăn 50kvnd", "50kvnd", "VND"),
        ("ăn 50VND", "50VND", "VND"),
        ("lunch 14USD", "14USD", "USD"),
    ],
)
async def test_log_accepts_a_currency_the_user_typed(expenses_client, expenses_user, message, evidence, currency):
    out = await tools().expenses_log(
        ctx(expenses_user, user_message=message), Decimal("5"), "x", "food", currency, evidence, date(2026, 10, 5)
    )
    assert out["currency"] == currency


async def _asks(expenses_user, message, evidence, currency="VND"):
    c = ctx(expenses_user, user_message=message)
    out = await tools().expenses_log(c, Decimal("50"), "x", "food", currency, evidence, date(2026, 10, 5))
    assert out == {"error": "ask_currency", "used": []}  # a first-time user: no usual currency yet
    assert await tools().expenses_list(c, month="2026-10") == []


async def test_a_trailing_k_is_thousand_not_a_currency(expenses_client, expenses_user):
    await _asks(expenses_user, "ăn trưa 50k", "50k")


async def test_an_uppercase_word_is_not_a_currency_code_unless_it_is_the_currency(expenses_client, expenses_user):
    await _asks(expenses_user, "ăn KFC 50k", "KFC 50k")
    await _asks(expenses_user, "cafe 1tr", "1tr")
    await _asks(expenses_user, "ăn 50VND", "50VND", currency="USD")  # a code, but not the one being logged
    await _asks(expenses_user, "tax vndx 5", "vndx 5")  # a longer word, not the code
    await _asks(expenses_user, "pay 500 THB", "500 THB", currency="VND")  # a code, but not the one being logged


async def test_log_asks_when_the_evidence_is_not_in_the_message(expenses_client, expenses_user):
    await _asks(expenses_user, "ăn trưa 50k", "50k đ")  # fabricated quote
    await _asks(expenses_user, "coffee 50", "VND")  # remembered, not typed


async def test_without_a_chat_message_the_evidence_must_still_name_a_currency(expenses_client, expenses_user):
    c = ctx(expenses_user)
    ok = await tools().expenses_log(c, Decimal("14"), "x", "food", "USD", "$14", date(2026, 10, 5))
    assert ok["currency"] == "USD"
    # USD is now this user's usual currency, so an unnamed one is logged in it rather than asked.
    other = ctx("dev-expenses-no-history")
    out = await tools().expenses_log(other, Decimal("14"), "x", "food", "USD", "14")
    assert out == {"error": "ask_currency", "used": []}


async def _log(c, message: str, currency=None, evidence=None, day=date(2026, 10, 5)) -> dict:
    return await tools().expenses_log(
        ctx(c, user_message=message), Decimal("12000"), "Tiền ăn", "food", currency, evidence, day
    )


async def test_an_unnamed_currency_is_the_one_every_recent_expense_is_in(expenses_client, expenses_user):
    await _log(expenses_user, "cơm 40.000d", "VND", "40.000d")
    await _log(expenses_user, "xe 20k đồng", "VND", "20k đồng")
    out = await _log(expenses_user, "ôi tiêu 12k tiền ăn hôm nay")
    assert out["currency"] == "VND" and out["currency_assumed"] is True
    assert out["display"]["params"]["currency"] == "VND"


async def test_a_currency_the_model_guessed_gives_way_to_the_usual_one(expenses_client, expenses_user):
    await _log(expenses_user, "cơm 40.000d", "VND", "40.000d")
    out = await _log(expenses_user, "cà phê 60k", "USD", "60k")  # not typed: a guess
    assert out["currency"] == "VND" and out["currency_assumed"] is True


async def test_a_named_currency_wins_over_the_usual_one(expenses_client, expenses_user):
    await _log(expenses_user, "cơm 40.000d", "VND", "40.000d")
    out = await _log(expenses_user, "lunch $14", "USD", "$14")
    assert out["currency"] == "USD" and "currency_assumed" not in out


async def test_recent_expenses_in_two_currencies_ask_and_name_the_options(expenses_client, expenses_user):
    await _log(expenses_user, "cơm 40.000d", "VND", "40.000d")
    await _log(expenses_user, "lunch $14", "USD", "$14")
    await _log(expenses_user, "xe 20k đồng", "VND", "20k đồng")
    out = await _log(expenses_user, "ôi tiêu 12k tiền ăn hôm nay")
    assert out == {"error": "ask_currency", "used": ["VND", "USD"]}  # most used first
    answer = await _log(expenses_user, "VND", "VND", "VND")  # the open question's answer passes
    assert answer["currency"] == "VND"


async def test_only_recent_expenses_decide_the_usual_currency(expenses_client, expenses_user):
    await _log(expenses_user, "lunch $14", "USD", "$14")  # long ago, then 20 in VND
    for _ in range(20):
        await _log(expenses_user, "cơm 40.000d", "VND", "40.000d")
    assert (await _log(expenses_user, "ăn 12k"))["currency"] == "VND"


async def test_twelve_tools_registered(expenses_client):
    names = {t["name"] for t in (await expenses_client.get("/v1/debug/tools")).json()}
    assert {
        "expenses.log",
        "expenses.list",
        "expenses.summary",
        "expenses.update",
        "expenses.delete",
        "expenses.categories",
        "expenses.category_create",
        "expenses.category_update",
        "expenses.category_delete",
        "expenses.budget",
        "expenses.budget_set",
        "expenses.budget_off",
    } <= names


async def test_tools_refuse_a_future_date_against_the_users_today(expenses_client, expenses_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 5))
    c = ctx(expenses_user)
    tomorrow = date(2026, 10, 6)
    assert await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", "USD", tomorrow) == {"error": "future_date"}
    ok = await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", "USD", date(2026, 10, 5))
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
    assert await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", "USD", date(2026, 10, 7)) == {
        "error": "future_date"
    }
    ok = await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", "USD", date(2026, 10, 6))
    assert ok["spent_on"] == "2026-10-06"


def categories_module():
    return sys.modules["superin_apps.expenses.service.categories"]


async def test_log_takes_a_category_by_name_and_the_card_carries_its_look(expenses_client, expenses_user):
    t = tools()
    await expenses_client.put("/v1/apps/expenses/categories/food", json={"name": "Ăn uống", "emoji": "🍜"})
    out = await t.expenses_log(
        ctx(expenses_user), Decimal("45000"), "Bún chả", "an uong", "VND", "VND", date(2026, 10, 5)
    )
    assert out["category"] == "food"
    assert out["display"]["params"]["categoryName"] == "Ăn uống"
    assert out["display"]["params"]["categoryEmoji"] == "🍜"
    by_label = await t.expenses_log(
        ctx(expenses_user), Decimal("1"), "Bus", "Transport", "USD", "USD", date(2026, 10, 5)
    )
    assert by_label["category"] == "transport"


async def test_an_unknown_category_lists_the_users_categories_and_writes_nothing(expenses_client, expenses_user):
    t = tools()
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "Latte", "coffee", "USD", "USD", date(2026, 10, 5))
    assert out["error"] == "unknown_category"
    assert [c["key"] for c in out["categories"]][:2] == ["food", "transport"]
    assert out["categories"][0] == {"key": "food", "name": "Food", "emoji": None, "is_default": True}
    assert await t.expenses_list(ctx(expenses_user), month="2026-10") == []


async def test_category_tools_create_rename_and_delete(expenses_client, expenses_user, monkeypatch):
    t = tools()
    assert (await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")) == {"error": "custom_categories_off"}
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    made = await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")
    assert made["name"] == "Coffee" and made["is_default"] is False
    renamed = await t.expenses_category_update(ctx(expenses_user), "coffee", name="Cà phê")
    assert renamed["name"] == "Cà phê" and renamed["emoji"] == "☕"
    await t.expenses_log(ctx(expenses_user), Decimal("3"), "Latte", "ca phe", "USD", "USD", date(2026, 10, 5))
    assert await t.expenses_category_delete(ctx(expenses_user), "Cà phê") == {
        "deleted": made["key"],
        "moved_expenses": 1,
    }
    assert await t.expenses_category_delete(ctx(expenses_user), "other") == {"error": "category_locked"}
    assert (await t.expenses_categories(ctx(expenses_user)))[-1]["key"] == "other"


def budgets_module():
    return sys.modules["superin_apps.expenses.service.budgets"]


ALL = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


async def test_an_expense_card_carries_the_categorys_limit_when_a_budget_is_active(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await budgets_module().write_limits(c, "USD", "2026-10", {"food": Decimal("300")})
    out = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", "USD", date(2026, 10, 5))
    assert out["display"]["params"]["monthLimit"] == "300"
    other = await t.expenses_log(c, Decimal("2"), "Bus", "transport", "USD", "USD", date(2026, 10, 5))
    assert other["display"]["params"]["monthLimit"] == "0"


async def test_budget_set_with_a_missing_category_writes_nothing_and_suggests(
    expenses_client, expenses_user, monkeypatch
):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 10))
    await t.expenses_log(c, Decimal("2740000"), "Market", "food", "VND", "VND", date(2026, 9, 5))
    out = await t.expenses_budget_set(c, "VND", {"food": Decimal("3000000")}, "2026-10")
    assert out["error"] == "confirm_suggestions"
    assert out["suggested"] == {k: "0" for k in ALL if k != "food"}
    assert out["names"]["transport"] == "Transport"
    assert await budgets_module().versions(c) == []


async def test_budget_set_suggests_last_months_spending_for_what_is_missing(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await t.expenses_log(c, Decimal("2740000"), "Market", "food", "VND", "VND", date(2026, 9, 5))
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
    await t.expenses_log(c, Decimal("3"), "x", "food", "USD", "USD", date(2026, 10, 5))
    out = await t.expenses_budget(c, "VND", "2026-10")
    assert out["month"] == "2026-10" and [b["currency"] for b in out["budgets"]] == ["VND"]
    assert out["budgets"][0]["rows"][0] == {
        "category": "food",
        "limit": "10",
        "spent": "0",
        "projected": None,
        "name": "Food",
    }


async def test_budget_off_writes_a_tombstone_and_says_when_there_is_none(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    assert (await t.expenses_budget_off(c, "VND", "2026-10")) == {"error": "no_budget"}
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("10")})
    assert await t.expenses_budget_off(c, "VND", "2026-10") == {"turned_off": "VND", "from_month": "2026-10"}
    assert budgets_module().active_limits(await budgets_module().versions(c), "VND", "2026-10") is None


async def test_the_budget_tools_default_month_follows_the_users_local_day_across_a_month_boundary(
    expenses_client, expenses_user, monkeypatch
):
    # 2026-10-31 17:30 UTC is already 2026-11-01 00:30 in Ho Chi Minh City (spec §6).
    t = tools()

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 31, 17, 30, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    assert (await t.expenses_budget(ctx(expenses_user)))["month"] == "2026-11"


async def test_budget_tools_without_a_zone_need_a_month(expenses_client, expenses_user):
    no_zone = ctx(expenses_user, timezone=None)
    assert await tools().expenses_budget(no_zone) == {"error": "timezone_unknown"}
