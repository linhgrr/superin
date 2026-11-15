import json
import sys
from datetime import UTC, date, datetime
from decimal import Decimal
from typing import Literal, get_args, get_origin, get_type_hints

import pytest

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import HINTS, NEWEST_CANDIDATES, SEARCH_MISS, AppContext, not_found
from server.tests.confirming import check_deletes_a_set, confirmed, in_chat, refusals

ZONE = "Asia/Ho_Chi_Minh"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone)


async def test_log_writes_and_returns_a_card_with_the_month_category_total(expenses_client, expenses_user):
    t = tools()
    await t.expenses_log(ctx(expenses_user), Decimal("12.50"), "Breakfast", "food", "USD", date(2026, 10, 1))
    out = await t.expenses_log(ctx(expenses_user), Decimal("14"), "Lunch", "food", "USD", date(2026, 10, 5))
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
        "periodFrom": "2026-10-01",
        "periodTo": "2026-10-31",
    }


async def test_log_defaults_to_the_users_local_today(expenses_client, expenses_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 31))
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "Trà đá", "food", "VND")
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
    assert await t.expenses_log(no_zone, Decimal("3"), "Coffee", "food", "USD") == {"error": "timezone_unknown"}
    out = await t.expenses_log(no_zone, Decimal("3"), "Coffee", "food", "USD", date(2026, 10, 2))
    assert out["spent_on"] == "2026-10-02"


async def test_list_is_scoped_to_a_month_and_a_category_and_capped(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    for i in range(3):
        await t.expenses_log(c, Decimal("1"), f"Bus {i}", "transport", "USD", date(2026, 10, 2 + i))
    await t.expenses_log(c, Decimal("9"), "Dinner", "food", "USD", date(2026, 10, 1))
    await t.expenses_log(c, Decimal("9"), "Old dinner", "food", "USD", date(2026, 9, 9))
    out = await t.expenses_list(c, month="2026-10", category="transport", limit=2)
    assert [r["title"] for r in out["expenses"]] == ["Bus 2", "Bus 1"] and out["total"] == 3
    assert len((await t.expenses_list(c, month="2026-10", limit=500))["expenses"]) == 4


async def test_summary_has_totals_and_the_previous_month(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("10"), "Taxi", "transport", "USD", date(2026, 9, 3))
    await t.expenses_log(c, Decimal("4.25"), "Lunch", "food", "USD", date(2026, 10, 3))
    summary = await t.expenses_summary(c, month="2026-10")
    assert summary["month"] == "2026-10" and summary["previous_month"] == "2026-09"
    assert summary["totals"][0]["total"] == "4.25"
    assert summary["previous_totals"][0]["total"] == "10"


async def test_update_changes_fields_and_cards_updated(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    logged = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", date(2026, 10, 5))
    out = await t.expenses_update(c, logged["id"], amount=Decimal("15.75"), category="entertainment")
    card = out.pop("display")
    assert out["amount"] == "15.75" and out["category"] == "entertainment" and out["title"] == "Lunch"
    assert card["params"]["event"] == "updated" and card["params"]["monthTotal"] == "15.75"


async def test_an_expense_miss_lists_the_newest_expenses_with_a_total(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    assert await t.expenses_update(c, "0" * 24, title="x") == not_found("expense", [])
    for d in range(1, 18):
        await t.expenses_log(c, Decimal("1"), f"day {d}", "food", "VND", date(2026, 9, d))
    for out in (
        await t.expenses_update(c, "0" * 24, title="x"),
        await t.expenses_update(c, "garbage", currency="USD"),
        await t.expenses_delete(c, ["0" * 24]),
    ):
        assert (out["error"], out["entity"], out["total"]) == ("not_found", "expense", 17)
        assert out["hint"] == HINTS["expense"]
        # expenses.list's order; 15, not 20, so the worst-case rows fit the result cap (plan ruling 4).
        assert [r["name"] for r in out["candidates"]] == [f"day {d}" for d in range(17, 2, -1)]
    first = out["candidates"][0]
    extras = ["amount", "currency", "category", "spent_on", "created_at", "fund", "fund_name"]
    assert list(first) == ["id", "name", *extras]
    assert len((await t.expenses_list(c, month="2026-09", limit=50))["expenses"]) == 17
    assert "not_found lists the newest expenses" in t.expenses_update.__tool__.description
    deleting = t.expenses_delete.__tool__.description
    assert "the newest expenses as candidates" in deleting
    assert "call again with every id, the missed ones replaced by the right candidates' ids" in deleting


async def test_another_users_tools_cannot_touch_my_expense(expenses_client, expenses_user):
    t = tools()
    logged = await t.expenses_log(ctx(expenses_user), Decimal("14"), "Lunch", "food", "USD", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.expenses_update(other, logged["id"], title="x") == not_found("expense", [])
    assert await t.expenses_delete(other, [logged["id"]]) == not_found("expense", []) | {"ids": [logged["id"]]}
    assert (await t.expenses_list(other, month="2026-10"))["expenses"] == []


async def test_delete_removes(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    logged = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", date(2026, 10, 5))
    assert await confirmed(t.expenses_delete, c, [logged["id"]]) == {
        "deleted": [{"id": logged["id"], "name": "Lunch", "amount": "14", "currency": "USD", "spent_on": "2026-10-05"}]
    }
    assert (await t.expenses_list(c, month="2026-10"))["expenses"] == []


@pytest.mark.parametrize(
    "args",
    [
        {"amount": "0", "currency": "USD", "title": "x", "category": "food"},
        {"amount": "1.999", "currency": "USD", "title": "x", "category": "food"},
        {"amount": "5", "currency": "dollars", "title": "x", "category": "food"},
        {"amount": "5", "currency": "USD", "title": "x", "category": " "},
        {"amount": "5", "currency": "USD", "title": "x", "category": "Ăn uống"},
    ],
)
async def test_dispatch_rejects_what_rest_rejects(expenses_client, expenses_user, args):
    tool_def = tools().expenses_log.__tool__
    result = await dispatch(tool_def, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_model_sees_amount_as_a_string_and_category_as_a_key(expenses_client):
    schema = tools().expenses_log.__tool__.params_schema
    assert schema["properties"]["amount"]["type"] == "string"
    category = schema["properties"]["category"]
    assert (category["type"], category["pattern"]) == ("string", "^[a-z0-9_]{1,32}$") and "enum" not in category


async def test_dispatch_refuses_a_budget_keyed_by_a_name(expenses_client, expenses_user):
    args = {"currency": "VND", "limits": {"Food": "1"}}
    result = await dispatch(tools().expenses_budget_set.__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_log_description_tells_the_model_to_judge_the_currency_from_the_counts(expenses_client):
    tool = tools().expenses_log.__tool__
    for phrase in (
        "the currencies line in 'Your data'",
        "name the currency in the reply",
        "call chat.ask with one option per likely currency",
        "A wrong currency is fixed with expenses.update.",
    ):
        assert phrase in tool.description, phrase
    assert "ask_currency" not in tool.description and "k means thousand" not in tool.description
    assert "currency" in tool.params_schema["required"]
    assert tool.description.isascii()


async def _log(c, currency=None, day=date(2026, 10, 5)) -> dict:
    return await tools().expenses_log(ctx(c), Decimal("12000"), "Tiền ăn", "food", currency, day)


async def test_log_uses_the_currency_the_model_passes(expenses_client, expenses_user):
    out = await _log(expenses_user, "JPY")
    assert out["currency"] == "JPY" and "currency_assumed" not in out
    assert out["display"]["params"]["currency"] == "JPY"


async def test_every_money_tool_needs_the_models_currency_and_writes_nothing_without_it(expenses_client, expenses_user):
    """Wave 2 part 1: the model always names the currency; the server never decides or asks."""
    t = tools()
    c = ctx(expenses_user)
    calls = {
        t.expenses_log: {"amount": "12000", "title": "Pho", "category": "food"},
        t.expenses_income: {"amount": "20000000", "title": "Luong"},
        t.expenses_lend: {"person": "Nam", "direction": "lent", "amount": "500000"},
        t.expenses_fund_create: {"name": "Laptop", "target": "20000000"},
        t.expenses_account_create: {"name": "Wallet", "kind": "asset", "balance": "1"},
    }
    for fn, args in calls.items():
        assert "currency" in fn.__tool__.params_schema["required"], fn.__tool__.name
        result = await dispatch(fn.__tool__, c, args)
        assert result.ok is False and result.error_code == "tool_invalid_arguments", fn.__tool__.name
        assert "currency" in result.serialized
    assert (await t.expenses_list(c))["expenses"] == []
    assert (await t.expenses_accounts(c))["accounts"] == []


async def test_every_expenses_tool_is_registered(expenses_client):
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
        "expenses.net_worth",
        "expenses.accounts",
        "expenses.account_create",
        "expenses.balance_set",
        "expenses.lend",
        "expenses.repay",
        "expenses.loans",
        "expenses.fund_create",
        "expenses.fund_add",
        "expenses.fund_update",
        "expenses.funds",
        "expenses.income",
        "expenses.incomes",
        "expenses.income_update",
        "expenses.income_delete",
        "expenses.loan_update",
        "expenses.loan_delete",
        "expenses.account_update",
        "expenses.account_delete",
        "expenses.fund_delete",
        "expenses.month_start_set",
    } <= names


async def test_tools_refuse_a_future_date_against_the_users_today(expenses_client, expenses_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 5))
    c = ctx(expenses_user)
    tomorrow = date(2026, 10, 6)
    assert await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", tomorrow) == {"error": "future_date"}
    ok = await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", date(2026, 10, 5))
    assert ok["spent_on"] == "2026-10-05"
    assert await t.expenses_update(c, ok["id"], day=tomorrow) == {"error": "future_date"}
    assert (await t.expenses_update(c, ok["id"], day=date(2026, 10, 4)))["spent_on"] == "2026-10-04"


async def test_without_a_zone_the_bound_is_utc_today_plus_one(expenses_client, expenses_user, monkeypatch):
    t = tools()

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 5, 12, 0, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    c = ctx(expenses_user, timezone=None)
    assert await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", date(2026, 10, 7)) == {"error": "future_date"}
    ok = await t.expenses_log(c, Decimal("3"), "Coffee", "food", "USD", date(2026, 10, 6))
    assert ok["spent_on"] == "2026-10-06"


def categories_module():
    return sys.modules["superin_apps.expenses.service.categories"]


async def test_log_takes_a_category_by_key_and_the_card_carries_its_look(expenses_client, expenses_user):
    t = tools()
    await expenses_client.put("/v1/apps/expenses/categories/food", json={"name": "Ăn uống", "emoji": "🍜"})
    out = await t.expenses_log(ctx(expenses_user), Decimal("45000"), "Bún chả", "food", "VND", date(2026, 10, 5))
    assert out["category"] == "food"
    assert out["display"]["params"]["categoryName"] == "Ăn uống"
    assert out["display"]["params"]["categoryEmoji"] == "🍜"


async def test_a_category_resolves_by_key_only_and_a_renamed_default_no_longer_answers_to_its_old_name(
    expenses_client, expenses_user
):
    t, c, day = tools(), ctx(expenses_user), date(2026, 10, 5)
    await expenses_client.put("/v1/apps/expenses/categories/shopping", json={"name": "Food", "emoji": None})
    # "food" is Food's key, never the renamed Shopping's label: the model passes shopping for that one.
    assert (await t.expenses_log(c, Decimal("1"), "Chợ", "food", "VND", day))["category"] == "food"
    assert (await t.expenses_log(c, Decimal("1"), "Áo", "shopping", "VND", day))["category"] == "shopping"
    await expenses_client.put("/v1/apps/expenses/categories/transport", json={"name": "Xe", "emoji": None})
    # A renamed default's new name is no key either.
    miss = await t.expenses_log(c, Decimal("1"), "Grab", "xe", "VND", day)
    assert miss == not_found(
        "category",
        [
            {"id": "food", "name": "Food", "emoji": None},
            {"id": "transport", "name": "Xe", "emoji": None},
            {"id": "shopping", "name": "Food", "emoji": None},
            {"id": "bills", "name": "Bills", "emoji": None},
            {"id": "entertainment", "name": "Entertainment", "emoji": None},
            {"id": "health", "name": "Health", "emoji": None},
            {"id": "other", "name": "Other", "emoji": None},
        ],
    )
    assert await t.expenses_list(c, month="2026-10", category="xe") == miss
    assert len((await t.expenses_list(c, month="2026-10"))["expenses"]) == 2


async def test_an_unknown_category_key_lists_every_category_and_writes_nothing(expenses_client, expenses_user):
    t = tools()
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "Latte", "coffee", "USD", date(2026, 10, 5))
    assert (out["error"], out["entity"], out["hint"]) == ("not_found", "category", HINTS["category"])
    assert [c["id"] for c in out["candidates"]] == ALL
    assert out["candidates"][0] == {"id": "food", "name": "Food", "emoji": None}
    assert (await t.expenses_list(ctx(expenses_user), month="2026-10"))["expenses"] == []


async def test_category_tools_create_rename_and_delete_by_key(expenses_client, expenses_user, monkeypatch):
    t = tools()
    assert (await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")) == {"error": "custom_categories_off"}
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    made = await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")
    assert made["name"] == "Coffee" and made["is_default"] is False
    renamed = await t.expenses_category_update(ctx(expenses_user), made["key"], name="Cà phê")
    assert renamed["name"] == "Cà phê" and renamed["emoji"] == "☕"
    # Its name is no key: only made["key"] finds it.
    assert (await t.expenses_category_update(ctx(expenses_user), "coffee", name="x"))["error"] == "not_found"
    await t.expenses_log(ctx(expenses_user), Decimal("3"), "Latte", made["key"], "USD", date(2026, 10, 5))
    assert await confirmed(t.expenses_category_delete, ctx(expenses_user), made["key"]) == {
        "deleted": made["key"],
        "moved_expenses": 1,
    }
    assert await t.expenses_category_delete(ctx(expenses_user), "other") == {"error": "category_locked"}
    assert (await t.expenses_categories(ctx(expenses_user)))["categories"][-1]["key"] == "other"


async def test_a_category_gone_between_the_yes_and_the_delete_is_the_miss(expenses_client, expenses_user, monkeypatch):
    # Final fix round (Task 4 parked): the same miss as an unknown key, with the categories left as candidates.
    t = tools()
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    made = await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")
    gate = t.confirm_gate

    async def gate_then_gone(c, **kwargs):
        verdict = await gate(c, **kwargs)
        if verdict is None:
            await categories_module().delete_category(c, made["key"])
        return verdict

    monkeypatch.setattr(t, "confirm_gate", gate_then_gone)
    out = await confirmed(t.expenses_category_delete, ctx(expenses_user), made["key"])
    assert out["error"] == "not_found" and made["key"] not in [c["id"] for c in out["candidates"]]
    assert "other" in [c["id"] for c in out["candidates"]]


def budgets_module():
    return sys.modules["superin_apps.expenses.service.budgets"]


ALL = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


async def test_an_expense_card_carries_the_categorys_limit_when_a_budget_is_active(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await budgets_module().write_limits(c, "USD", "2026-10", {"food": Decimal("300")})
    out = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", date(2026, 10, 5))
    assert out["display"]["params"]["monthLimit"] == "300"
    other = await t.expenses_log(c, Decimal("2"), "Bus", "transport", "USD", date(2026, 10, 5))
    assert other["display"]["params"]["monthLimit"] == "0"


async def test_budget_set_with_a_missing_category_writes_nothing_and_suggests(
    expenses_client, expenses_user, monkeypatch
):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 10))
    await t.expenses_log(c, Decimal("2740000"), "Market", "food", "VND", date(2026, 9, 5))
    out = await t.expenses_budget_set(c, "VND", {"food": Decimal("3000000")}, "2026-10")
    assert out["error"] == "confirm_suggestions"
    assert out["suggested"] == {k: "0" for k in ALL if k != "food"}
    assert out["names"]["transport"] == "Transport"
    assert await budgets_module().versions(c) == []


async def test_budget_set_suggests_last_months_spending_for_what_is_missing(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await t.expenses_log(c, Decimal("2740000"), "Market", "food", "VND", date(2026, 9, 5))
    out = await t.expenses_budget_set(c, "VND", {"transport": Decimal("0")}, "2026-10")
    assert out["suggested"]["food"] == "2800000"


async def test_budget_set_suggests_the_current_limit_when_a_budget_is_active(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("5000000")})
    out = await t.expenses_budget_set(c, "VND", {"transport": Decimal("0")}, "2026-10")
    assert out["suggested"]["food"] == "5000000"


async def test_budget_set_takes_keys_and_returns_the_budget_and_a_card(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 10))
    limits = {k: Decimal(0) for k in ALL} | {"food": Decimal("3000000")}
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
        "periodFrom": "2026-10-01",
        "periodTo": "2026-10-31",
        "categoryCount": "7",
        "openBudget": "VND",
        "event": "budget_set",
    }


async def test_budget_set_with_an_unknown_key_lists_every_category_and_saves_nothing(expenses_client, expenses_user):
    out = await tools().expenses_budget_set(ctx(expenses_user), "VND", {"rent": Decimal("1")}, "2026-10")
    assert (out["error"], out["entity"]) == ("not_found", "category")
    assert [c["id"] for c in out["candidates"]] == ALL
    assert await budgets_module().versions(ctx(expenses_user)) == []


async def test_budget_reads_one_currency_with_names(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 10, 3))  # before day 7: no projection yet
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("10")})
    await t.expenses_log(c, Decimal("3"), "x", "food", "USD", date(2026, 10, 5))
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
    assert await confirmed(t.expenses_budget_off, c, "VND", "2026-10") == {
        "turned_off": "VND",
        "from_month": "2026-10",
        "from_day": "2026-10-01",
    }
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


OCT_21 = date(2026, 10, 21)


def fixed_today(monkeypatch):
    # The user's local today, as a chat turn with a zone has it; a turn without one has none.
    monkeypatch.setattr(tools(), "_today", lambda c: OCT_21 if c.timezone else None)


async def test_account_create_adds_the_account_in_the_named_currency_and_cards_it(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    out = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "VND", "bank", None)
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
    assert (await t.expenses_account_create(c, "Nha", "asset", Decimal("1"), "VND", None, None))["type"] == "other"
    assert await t.expenses_account_create(c, "Visa", "debt", Decimal("1"), "VND", "bank", None) == {
        "error": "bad_account_type",
        "types": ["credit_card", "loan", "other"],
    }


async def test_account_create_takes_the_models_currency(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    jpy = await t.expenses_account_create(c, "Cash", "asset", Decimal("200000"), "JPY", "cash")
    assert jpy["currency"] == "JPY" and "currency_assumed" not in jpy


async def test_account_create_needs_a_zone_or_a_day_and_refuses_the_future(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_account_create(no_zone, "VCB", "asset", Decimal("1"), "VND", "bank", None) == {
        "error": "timezone_unknown"
    }
    tomorrow = date(2026, 10, 22)
    assert await t.expenses_account_create(
        ctx(expenses_user), "VCB", "asset", Decimal("1"), "VND", "bank", tomorrow
    ) == {"error": "future_date"}


async def test_account_create_stops_at_the_cap(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.accounts"], "ACCOUNT_CAP", 1)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "VND", "bank", None)
    assert await t.expenses_account_create(c, "Momo", "asset", Decimal("1"), "VND", "ewallet", None) == {
        "error": "account_limit"
    }


async def test_accounts_lists_ids_assets_first_and_balance_set_takes_one(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("2000000"), "VND", "credit_card", None)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("9000000"), "VND", "bank", None)
    assert await t.expenses_accounts(c) == {
        "accounts": [
            {"id": vcb["id"], "name": "VCB", "kind": "asset", "type": "bank", "currency": "VND", "balance": "9000000"},
            {
                "id": visa["id"],
                "name": "Visa",
                "kind": "debt",
                "type": "credit_card",
                "currency": "VND",
                "balance": "2000000",
            },
        ],
        "total": 2,
    }
    out = await t.expenses_balance_set(c, vcb["id"], Decimal("12000000"))
    assert (out["id"], out["balance"]) == (vcb["id"], "12000000")
    tool = t.expenses_accounts.__tool__
    assert tool.read_only and tool.params_schema["properties"] == {} and tool.description.isascii()
    assert await t.expenses_accounts(ctx("someone-else")) == {"accounts": [], "total": 0}


async def test_balance_set_writes_the_balance_and_its_card_shows_the_account_and_the_net(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("9000000"), "VND", "bank", date(2026, 9, 15))
    await t.expenses_account_create(c, "Visa", "debt", Decimal("2000000"), "VND", "credit_card", date(2026, 10, 1))
    out = await t.expenses_balance_set(c, vcb["id"], Decimal("12000000"))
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


async def test_balance_set_says_history_full_for_a_new_day_past_the_cap(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.accounts"], "SNAPSHOT_CAP", 1)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "VND", "bank", None)
    assert await t.expenses_balance_set(c, vcb["id"], Decimal("2"), date(2026, 10, 20)) == {"error": "history_full"}
    assert (await t.expenses_balance_set(c, vcb["id"], Decimal("3")))["balance"] == "3"


async def test_a_balance_set_miss_lists_every_account_and_writes_nothing(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "VND", "bank", None)
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("2000000"), "VND", "credit_card", None)
    expected = not_found(
        "account",
        [
            {"id": vcb["id"], "name": "VCB", "kind": "asset", "currency": "VND", "balance": "10000000"},
            {"id": visa["id"], "name": "Visa", "kind": "debt", "currency": "VND", "balance": "2000000"},
        ],
    )
    # A name, a missing id and a malformed one answer alike: ScopedRepo collapses them (spec §1.1).
    for wrong in ("VCB", "Techcombank", "0" * 24):
        assert await t.expenses_balance_set(c, wrong, Decimal("3000000")) == expected
    assert await t.expenses_balance_set(ctx("someone-else"), vcb["id"], Decimal("1")) == not_found("account", [])
    [vnd] = (await t.expenses_net_worth(c))["currencies"]
    assert [a["balance"] for a in vnd["accounts"]] == ["10000000", "2000000"]


async def test_balance_set_back_fills_a_past_day_without_moving_the_balance(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "VND", "bank", None)
    out = await t.expenses_balance_set(c, vcb["id"], Decimal("9000000"), date(2026, 10, 1))
    assert (out["balance"], out["balance_date"]) == ("10000000", "2026-10-21")
    assert out["display"]["params"]["accountBalance"] == "10000000"
    assert await t.expenses_balance_set(c, vcb["id"], Decimal("1"), date(2026, 10, 22)) == {"error": "future_date"}


async def test_balance_set_without_a_zone_needs_a_day(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    vcb = await t.expenses_account_create(ctx(expenses_user), "VCB", "asset", Decimal("1"), "VND", "bank", None)
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_balance_set(no_zone, vcb["id"], Decimal("2")) == {"error": "timezone_unknown"}
    assert (await t.expenses_balance_set(no_zone, vcb["id"], Decimal("2"), date(2026, 10, 20)))["balance"] == "1"


async def test_net_worth_reads_every_currency_and_cards_the_one_asked_for(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "VND", "bank", date(2026, 9, 15))
    visa = await t.expenses_account_create(
        c, "Visa", "debt", Decimal("2000000"), "VND", "credit_card", date(2026, 10, 1)
    )
    chase = await t.expenses_account_create(c, "Chase", "asset", Decimal("300"), "USD", "bank", date(2026, 10, 20))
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
                "previous_day": "2026-09-30",
                "accounts": [
                    {
                        "id": vcb["id"],
                        "name": "VCB",
                        "kind": "asset",
                        "type": "bank",
                        "balance": "10000000",
                        "balance_date": "2026-09-15",
                    },
                    {
                        "id": visa["id"],
                        "name": "Visa",
                        "kind": "debt",
                        "type": "credit_card",
                        "balance": "2000000",
                        "balance_date": "2026-10-01",
                    },
                ],
                "loans": [],
            },
            {
                "currency": "USD",
                "net": "300",
                "assets_total": "300",
                "debts_total": "0",
                "change_vs_last_month": None,
                "previous_day": "2026-09-30",
                "accounts": [
                    {
                        "id": chase["id"],
                        "name": "Chase",
                        "kind": "asset",
                        "type": "bank",
                        "balance": "300",
                        "balance_date": "2026-10-20",
                    }
                ],
                "loans": [],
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


async def test_account_create_offers_exactly_the_account_types(expenses_client):
    a = sys.modules["superin_apps.expenses.service.accounts"]
    hint = get_type_hints(tools().expenses_account_create)["type"]
    offered = next(arg for arg in get_args(hint) if get_origin(arg) is Literal)
    assert set(get_args(offered)) == set(a.ASSET_TYPES) | set(a.DEBT_TYPES)


async def test_net_worth_without_a_zone_reads_as_of_the_utc_date(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("100"), "VND", "bank", date(2026, 9, 15))
    await t.expenses_balance_set(c, vcb["id"], Decimal("150"), date(2026, 10, 1))

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            # 1 October in Ho Chi Minh City, still 30 September in UTC.
            return datetime(2026, 9, 30, 20, 0, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    # As of 30 September, the month before ended in August with no snapshot: no change. As of October it is +50.
    [vnd] = (await t.expenses_net_worth(ctx(expenses_user, timezone=None)))["currencies"]
    assert (vnd["net"], vnd["change_vs_last_month"]) == ("150", None)
    [vnd] = (await t.expenses_net_worth(c))["currencies"]
    assert vnd["change_vs_last_month"] == "50"


async def test_account_create_without_a_zone_takes_an_explicit_past_day(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    no_zone = ctx(expenses_user, timezone=None)
    out = await t.expenses_account_create(no_zone, "VCB", "asset", Decimal("1"), "VND", "bank", date(2026, 10, 1))
    assert (out["balance_date"], out["display"]["params"]["accountName"]) == ("2026-10-01", "VCB")


async def test_net_worth_for_a_currency_the_user_does_not_hold_shows_the_first(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "Chase", "asset", Decimal("2"), "USD", "bank", None)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "VND", "bank", None)
    await t.expenses_account_create(c, "Momo", "asset", Decimal("1"), "VND", "ewallet", None)
    # First is the currency with the most accounts, as the screen orders them.
    assert (await t.expenses_net_worth(c, "EUR"))["display"]["params"]["currency"] == "VND"


async def test_a_write_whose_account_vanishes_before_its_card_says_account_not_found(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("1"), "VND", "bank", None)
    real = t.set_balance
    accounts = sys.modules["superin_apps.expenses.service.accounts"]

    async def then_deleted(ctx_, row, balance, day):
        out = await real(ctx_, row, balance, day)
        await accounts.delete_account(ctx_, str(row.id))
        return out

    monkeypatch.setattr(t, "set_balance", then_deleted)
    assert await t.expenses_balance_set(c, vcb["id"], Decimal("2")) == {"error": "account_not_found"}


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
    assert set(t.expenses_balance_set.__tool__.params_schema["required"]) == {"account_id", "balance"}
    assert "account_id is the account's id from 'Your data' (or expenses.accounts)" in balance
    schema = t.expenses_account_create.__tool__.params_schema
    assert set(schema["required"]) == {"name", "kind", "balance", "currency"}
    assert schema["properties"]["balance"]["type"] == "string"


async def _lend(c, person: str, direction: str = "lent", amount: str = "500000", **kw) -> dict:
    out = await tools().expenses_lend(c, person, direction, Decimal(amount), currency="VND", **kw)
    assert "error" not in out, out
    return out


async def test_lend_records_a_loan_in_the_named_currency_and_cards_it(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    out = await t.expenses_lend(
        c,
        "Nam",
        "lent",
        Decimal("500000"),
        currency="VND",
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


async def test_lend_takes_the_models_currency_and_keeps_the_date_rules(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    out = await t.expenses_lend(c, "Nam", "lent", Decimal("500000"), currency="JPY")
    assert out["currency"] == "JPY" and "currency_assumed" not in out
    out = await t.expenses_lend(c, "Lan", "borrowed", Decimal("2"), currency="USD")
    assert out["currency"] == "USD"
    assert await t.expenses_lend(c, "Nam", "lent", Decimal("1"), "VND", date(2026, 10, 22)) == {"error": "future_date"}
    assert await t.expenses_lend(c, "Nam", "lent", Decimal("1"), "VND", date(1999, 12, 31)) == {"error": "date_too_old"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_lend(no_zone, "Nam", "lent", Decimal("1"), "VND") == {"error": "timezone_unknown"}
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


async def test_repay_applies_to_the_loan_by_its_id_and_no_amount_is_all_that_remains(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    lent = await _lend(c, "Hùng")
    out = await t.expenses_repay(c, lent["id"], Decimal("200000"))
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
    out = await t.expenses_repay(c, lent["id"])
    assert (out["remaining"], out["settled"], out["display"]["params"]["remaining"]) == ("0", True, "0")
    # A settled loan still answers to its id, with nothing left to repay.
    assert await t.expenses_repay(c, lent["id"]) == {"error": "repay_over", "remaining": "0", "currency": "VND"}


async def test_repay_takes_a_loan_id_and_a_miss_lists_the_open_loans(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _lend(c, "Nam", due=date(2026, 10, 25))
    second = await _lend(c, "nam", amount="300000")
    lan = await _lend(c, "Lan", "borrowed", "2000000")
    settled = await _lend(c, "Hùng", amount="100000")
    await t.expenses_repay(c, settled["id"])
    expected = not_found(
        "loan",
        [
            {"id": first["id"], "name": "Nam", "direction": "lent", "currency": "VND", "remaining": "500000"},
            {"id": second["id"], "name": "nam", "direction": "lent", "currency": "VND", "remaining": "300000"},
            {"id": lan["id"], "name": "Lan", "direction": "borrowed", "currency": "VND", "remaining": "2000000"},
        ],
    )
    # A person's name is no id; a missing id answers alike, and another user's id finds none of theirs.
    for wrong in ("Nam", "0" * 24):
        assert await t.expenses_repay(c, wrong, Decimal("200000")) == expected
    assert await t.expenses_repay(ctx("someone-else"), first["id"]) == not_found("loan", [])
    assert (await t.expenses_repay(c, second["id"], Decimal("200000")))["remaining"] == "100000"
    left = {r["id"]: r["remaining"] for r in (await t.expenses_loans(c))["loans"]}
    assert left[first["id"]] == "500000"


async def test_repay_over_what_remains_before_the_loan_or_in_the_future_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = (await _lend(c, "Nam", day=date(2026, 10, 10)))["id"]
    over = await t.expenses_repay(c, nam, Decimal("600000"))
    assert over == {"error": "repay_over", "remaining": "500000", "currency": "VND"}
    assert await t.expenses_repay(c, nam, Decimal("1"), date(2026, 10, 9)) == {"error": "repay_before_loan"}
    assert await t.expenses_repay(c, nam, Decimal("1"), date(2026, 10, 22)) == {"error": "future_date"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_repay(no_zone, nam, Decimal("1")) == {"error": "timezone_unknown"}
    [row] = (await t.expenses_loans(c))["loans"]
    assert (row["remaining"], row["repayments_count"], row["last_repayment"]) == ("500000", 0, None)
    assert "repayments" not in row


async def test_loans_lists_open_ones_unless_settled_are_asked_for(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = await _lend(c, "Nam", due=date(2026, 10, 30))
    lan = await _lend(c, "Lan", "borrowed", "2000000", due=date(2026, 10, 25))
    await t.expenses_repay(c, lan["id"])
    assert [r["id"] for r in (await t.expenses_loans(c))["loans"]] == [nam["id"]]
    assert [r["id"] for r in (await t.expenses_loans(c, include_settled=True))["loans"]] == [nam["id"], lan["id"]]
    # No person filter (tool contract v2 §2.4): the list is small and carries ids.
    assert "person" not in t.expenses_loans.__tool__.params_schema["properties"]
    assert await t.expenses_loans(ctx("someone-else")) == {"loans": [], "total": 0}


async def test_net_worth_counts_and_lists_the_open_loans(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("10000000"), "VND", "bank", date(2026, 9, 15))
    nam = await _lend(c, "Nam", due=date(2026, 10, 31))
    lan = await _lend(c, "Lan", "borrowed", "2000000")
    hung = await _lend(c, "Hùng", amount="100000")
    await t.expenses_repay(c, hung["id"])
    out = await t.expenses_net_worth(c)
    [vnd] = out["currencies"]
    assert (vnd["net"], vnd["assets_total"], vnd["debts_total"]) == ("8500000", "10500000", "2000000")
    assert vnd["loans"] == [
        {
            "id": nam["id"],
            "person": "Nam",
            "direction": "lent",
            "remaining": "500000",
            "currency": "VND",
            "due": "2026-10-31",
        },
        {
            "id": lan["id"],
            "person": "Lan",
            "direction": "borrowed",
            "remaining": "2000000",
            "currency": "VND",
            "due": None,
        },
    ]
    assert out["display"]["params"]["net"] == "8500000"


async def test_a_loan_amount_written_with_an_exponent_renders_plain_in_the_row_and_the_card(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    out = await _lend(c, "Nam", amount="1E+6")
    assert (out["amount"], out["remaining"], out["display"]["params"]["amount"]) == ("1000000", "1000000", "1000000")
    assert out["display"]["params"]["remaining"] == "1000000"
    [row] = (await t.expenses_loans(c))["loans"]
    assert (row["amount"], row["remaining"]) == ("1000000", "1000000")
    repaid = await t.expenses_repay(c, out["id"], Decimal("2E+5"))
    assert repaid["repayments"] == [{"amount": "200000", "date": "2026-10-21"}]
    assert (repaid["remaining"], repaid["display"]["params"]["remaining"]) == ("800000", "800000")


async def test_repay_surfaces_a_full_repayment_list_as_an_error(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.loans"], "REPAYMENT_CAP", 1)
    c = ctx(expenses_user)
    nam = (await _lend(c, "Nam"))["id"]
    assert "error" not in await t.expenses_repay(c, nam, Decimal("1"))
    assert await t.expenses_repay(c, nam, Decimal("1")) == {"error": "repayments_full"}
    [row] = (await t.expenses_loans(c))["loans"]
    assert row["repayments_count"] == 1 and row["last_repayment"]["amount"] == "1"


async def test_the_loan_tools_own_the_lending_sentences(expenses_client):
    t = tools()
    lend = t.expenses_lend.__tool__.description
    for phrase in ('"cho Nam muon 500k"', '"Nam no toi 500k"', '"muon Lan 2tr"', '"I borrowed $200 from Sam"'):
        assert phrase in lend
    assert "not an expense" in lend
    repay = t.expenses_repay.__tool__.description
    assert '"Nam tra 200k roi"' in repay and "not_found" in repay and "never guess" in repay
    assert "loan_id is the loan's id from 'Your data' (or expenses.loans)" in repay and "ambiguous_loan" not in repay
    log = t.expenses_log.__tool__.description
    assert (
        "Money lent to or borrowed from a person is not an expense; use expenses.lend, and expenses.repay for a"
        " repayment." in log
    )
    net = t.expenses_net_worth.__tool__.description
    assert "plus what people still owe the user (lent) and minus what the user still owes people (borrowed)" in net
    assert "loans lists the open ones" in net
    for text in (lend, repay, log, t.expenses_loans.__tool__.description, net):
        assert text.isascii()
    schema = t.expenses_lend.__tool__.params_schema
    assert set(schema["required"]) == {"person", "direction", "amount", "currency"}
    assert schema["properties"]["amount"]["type"] == "string"
    assert set(t.expenses_repay.__tool__.params_schema["required"]) == {"loan_id"}
    assert t.expenses_loans.__tool__.read_only and not t.expenses_lend.__tool__.read_only


async def _fund(c, name: str, target: str = "10000000", **kw) -> dict:
    out = await tools().expenses_fund_create(c, name, Decimal(target), currency="VND", **kw)
    assert "error" not in out, out
    return out


async def test_goal_create_records_a_fund_in_the_named_currency_and_cards_it(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    out = await t.expenses_fund_create(c, "Laptop", Decimal("20000000"), currency="VND", due=date(2027, 2, 6))
    card = out.pop("display")
    # October to February, this month counted: five months of 4,000,000.
    assert out == {
        "id": out["id"],
        "name": "Laptop",
        "currency": "VND",
        "progress": "0",
        "target": "20000000",
        "due": "2027-02-06",
        "pace": {"per_month": "4000000", "months_left": 5},
        "overdue_months": None,
        "reached": False,
        "account": None,
    }
    assert card == {
        "app_id": "expenses",
        "title": "Laptop",
        "params": {
            "goalId": out["id"],
            "name": "Laptop",
            "emoji": "",
            "progress": "0",
            "target": "20000000",
            "currency": "VND",
            "due": "2027-02-06",
            "event": "goal_created",
        },
    }


async def test_goal_create_takes_the_models_currency_and_stops_at_the_cap(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    out = await t.expenses_fund_create(c, "Laptop", Decimal("20000000"), currency="JPY")
    assert out["currency"] == "JPY"
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.goals"], "GOAL_CAP", 1)
    assert await t.expenses_fund_create(c, "Xe", Decimal("1"), "VND") == {"error": "goal_limit"}


async def test_goal_create_links_an_asset_account_by_id_and_takes_its_currency(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    saving = await t.expenses_account_create(c, "VCB Tiết kiệm", "asset", Decimal("3000000"), "VND", "savings", None)
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("100"), "USD", "credit_card", None)
    out = await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=saving["id"])
    assert (out["currency"], out["account"], out["progress"]) == ("VND", "VCB Tiết kiệm", "3000000")
    assert out["display"]["params"]["progress"] == "3000000"
    # A debt is no link: its id misses like a name does, and the candidates are the asset accounts only.
    debt = await t.expenses_fund_create(c, "Xe", Decimal("1"), "VND", account_id=visa["id"])
    assert debt == not_found(
        "account",
        [{"id": saving["id"], "name": "VCB Tiết kiệm", "kind": "asset", "currency": "VND", "balance": "3000000"}],
        hint=t.ASSETS_ONLY_HINT,
    )
    assert "never a debt" in t.ASSETS_ONLY_HINT and t.ASSETS_ONLY_HINT.isascii()
    assert await t.expenses_fund_create(c, "Xe", Decimal("1"), "VND", account_id="VCB Tiết kiệm") == debt
    # A currency the user named that is not the account's is refused, never converted.
    named = await t.expenses_fund_create(c, "Xe", Decimal("1"), currency="USD", account_id=saving["id"])
    assert named == {"error": "goal_account"}


async def test_goal_add_puts_money_in_and_takes_it_out_and_never_overdraws(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = (await _fund(c, "Tết"))["id"]
    out = await t.expenses_fund_add(c, tet, Decimal("2000000"), note="lương")
    card = out.pop("display")
    assert (out["progress"], out["reached"], out["pace"]) == ("2000000", False, None)
    assert card["params"]["event"] == "goal_added" and card["params"]["progress"] == "2000000"
    out = await t.expenses_fund_add(c, tet, Decimal("-500000"), day=date(2026, 10, 20))
    assert out["progress"] == "1500000"
    assert await t.expenses_fund_add(c, tet, Decimal("-1500001")) == {
        "error": "goal_overdrawn",
        "progress": "1500000",
        "currency": "VND",
    }
    assert await t.expenses_fund_add(c, tet, Decimal("1"), day=date(2026, 10, 22)) == {"error": "future_date"}
    assert await t.expenses_fund_add(c, tet, Decimal("1"), day=date(1999, 12, 31)) == {"error": "date_too_old"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_fund_add(no_zone, tet, Decimal("1")) == {"error": "timezone_unknown"}
    assert (await t.expenses_funds(c))["funds"][0]["progress"] == "1500000"


async def _twin(c, name: str) -> str:
    """A second fund of the same name, as the Funds screen makes one (REST create: names are not unique)."""
    g = sys.modules["superin_apps.expenses.service.goals"]
    body = sys.modules["superin_apps.expenses.service.models"].GoalIn(
        name=name, emoji=None, currency="VND", target=Decimal("5000000"), due=None, account_id=None, contributions=[]
    )
    return str((await g.create_goal(c, body)).id)


async def test_a_fund_miss_lists_every_fund_in_any_currency_and_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = await _fund(c, "Tết")
    trip = await t.expenses_fund_create(c, "Trip", Decimal("500"), currency="USD")
    expected = not_found(
        "fund",
        [{"id": tet["id"], "name": "Tết", "currency": "VND"}, {"id": trip["id"], "name": "Trip", "currency": "USD"}],
    )
    day = date(2026, 10, 5)
    # A name is no id, and no currency pre-filter hides Trip from a VND expense (audit D1).
    assert await t.expenses_fund_add(c, "quỹ Tết", Decimal("1")) == expected
    assert await t.expenses_fund_update(c, "0" * 24, target=Decimal("1")) == expected
    assert await t.expenses_log(c, Decimal("1"), "Kẹo", "shopping", "VND", day, fund_id="Tết") == expected
    assert (await t.expenses_list(c, month="2026-10"))["expenses"] == []
    assert [g["progress"] for g in (await t.expenses_funds(c))["funds"]] == ["0", "0"]


async def test_goal_create_answers_exists_for_an_accent_twin_and_creates_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = await _fund(c, "Tết")
    out = await t.expenses_fund_create(c, "tet", Decimal("1"), currency="VND")
    assert (out["error"], out["entity"], out["id"], out["name"]) == ("exists", "fund", tet["id"], "Tết")
    assert out["target"] == "10000000" and out["hint"].isascii()
    assert len((await t.expenses_funds(c))["funds"]) == 1
    # exists comes first, and ignores the currency the model passes.
    assert (await t.expenses_fund_create(c, "TẾT ", Decimal("1"), "VND"))["error"] == "exists"
    other = await t.expenses_fund_create(c, "tet", Decimal("1"), currency="USD")
    assert other["error"] == "exists" and other["currency"] == "VND"
    assert len((await t.expenses_funds(c))["funds"]) == 1


async def test_goal_create_makes_a_second_fund_for_a_different_marked_name(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await _fund(c, "Quỹ Bơ")
    out = await t.expenses_fund_create(c, "Quỹ Bò", Decimal("1"), currency="VND")
    assert out.get("error") is None
    assert len((await t.expenses_funds(c))["funds"]) == 2


async def test_goal_update_keeps_the_funds_emoji(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    fund = await _fund(c, "Tết")
    goals = sys.modules["superin_apps.expenses.service.goals"]
    # Set as the Funds screen sets it; a goal_update without emoji keeps it.
    await (await goals.find_goal(c, fund["id"])).set({"emoji": "🧧"})
    await t.expenses_fund_update(c, fund["id"], due=date(2027, 2, 6))
    assert (await goals.find_goal(c, fund["id"])).emoji == "🧧"


async def test_goal_update_sets_the_due_date_and_answers_the_pace_on_the_goal_card(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    house = (await _fund(c, "Mua nhà", target="20000000"))["id"]
    out = await t.expenses_fund_update(c, house, due=date(2027, 2, 6))
    card = out.pop("display")
    assert out["due"] == "2027-02-06" and out["pace"] == {"per_month": "4000000", "months_left": 5}
    assert card["params"]["event"] == "goal_updated" and card["params"]["due"] == "2027-02-06"
    assert len(card["params"]) == 8
    # A past date is allowed (spec 1.1): the fund is then overdue.
    out = await t.expenses_fund_update(c, house, due=date(2026, 1, 6))
    assert out["due"] == "2026-01-06" and out["overdue_months"] is not None


async def test_goal_update_changes_the_target_clears_the_due_and_keeps_the_rest(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    fund = await _fund(c, "Tết", due=date(2027, 2, 6))
    await t.expenses_fund_add(c, fund["id"], Decimal("1000000"))
    out = await t.expenses_fund_update(c, fund["id"], target=Decimal("15000000"))
    assert (out["target"], out["due"], out["progress"], out["name"]) == ("15000000", "2027-02-06", "1000000", "Tết")
    out = await t.expenses_fund_update(c, fund["id"], clear_due=True)
    assert (out["due"], out["pace"], out["target"], out["progress"]) == (None, None, "15000000", "1000000")


async def test_goal_update_edits_a_linked_funds_target(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), currency="VND")
    home = await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=vcb["id"])
    out = await t.expenses_fund_update(c, home["id"], target=Decimal("9000000"))
    assert (out["target"], out["account"], out["progress"]) == ("9000000", "VCB", "3000000")


async def test_goal_update_answers_dicts_for_a_bad_call(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _fund(c, "Tết")
    assert await t.expenses_fund_update(c, first["id"]) == {"error": "nothing_to_change"}
    both = await t.expenses_fund_update(c, first["id"], due=date(2027, 2, 6), clear_due=True)
    assert both == {"error": "due_conflict"}
    unknown = await t.expenses_fund_update(c, "Laptop", target=Decimal("1"))
    assert unknown == not_found("fund", [{"id": first["id"], "name": "Tết", "currency": "VND"}])


async def test_two_funds_with_one_name_are_told_apart_by_their_ids(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _fund(c, "Tết")
    second = await _twin(c, "Tết")
    assert (await t.expenses_fund_add(c, second, Decimal("1")))["progress"] == "1"
    assert (await t.expenses_fund_update(c, second, target=Decimal("2")))["target"] == "2"
    rows = (await t.expenses_funds(c))["funds"]
    assert [(g["id"], g["progress"]) for g in rows] == [(first["id"], "0"), (second, "1")]


async def test_goal_add_to_a_linked_fund_names_its_account_and_balance_set(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "VND", "bank", None)
    home = await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=vcb["id"])
    assert await t.expenses_fund_add(c, home["id"], Decimal("1")) == {
        "error": "linked_goal",
        "account": "VCB",
        "use": "expenses.balance_set",
    }


async def test_goals_lists_every_fund_compactly_in_the_views_order(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert await t.expenses_funds(c) == {"funds": [], "total": 0}
    await _fund(c, "Laptop")
    await _fund(c, "Tết", due=date(2027, 2, 6))
    xe = await _fund(c, "Xe", target="1")
    await t.expenses_fund_add(c, xe["id"], Decimal("1"))
    rows = (await t.expenses_funds(c))["funds"]
    assert [(g["name"], g["reached"]) for g in rows] == [("Tết", False), ("Laptop", False), ("Xe", True)]
    assert set(rows[0]) == {
        "id",
        "name",
        "currency",
        "progress",
        "target",
        "due",
        "pace",
        "overdue_months",
        "reached",
        "account",
    }
    assert rows[0]["pace"] == {"per_month": "2000000", "months_left": 5}


@pytest.mark.parametrize(
    ("tool", "args"),
    [
        ("expenses_fund_create", {"name": " ", "target": "5"}),
        ("expenses_fund_create", {"name": "x" * 41, "target": "5"}),
        ("expenses_fund_create", {"name": "Tết", "target": "0"}),
        ("expenses_fund_create", {"name": "Tết", "target": "1.234"}),
        ("expenses_fund_add", {"fund_id": "a" * 24, "amount": "0"}),
        ("expenses_fund_add", {"fund_id": "a" * 24, "amount": "-1.234"}),
        ("expenses_fund_add", {"fund_id": "a" * 24, "amount": "5", "note": "x" * 101}),
        ("expenses_fund_add", {"goal": "Tết", "amount": "5"}),
    ],
)
async def test_dispatch_refuses_a_bad_fund(expenses_client, expenses_user, tool, args):
    result = await dispatch(getattr(tools(), tool).__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_fund_tools_own_the_saving_sentences(expenses_client):
    t = tools()
    create = t.expenses_fund_create.__tool__.description
    assert '"tao quy mua laptop 20tr"' in create and "never create one" in create
    add = t.expenses_fund_add.__tool__.description
    for phrase in ('"de danh 2tr cho quy Tet"', '"rut 500k tu quy khan cap"', "linked_goal", "expenses.balance_set"):
        assert phrase in add
    assert "not an expense" in add and "goal_overdrawn" in add
    upd = t.expenses_fund_update.__tool__.description
    assert '"dat han quy Mua nha 23/10/2030"' in upd and '"doi ten quy xe may thanh quy SH"' in upd and upd.isascii()
    assert "Funds screen" not in upd and "To delete a fund use expenses.fund_delete." in upd
    assert "The result exists means the user already has a fund" in create
    # Every tool that returns a pace says how to quote it.
    unconverted = "quote it as given, in the fund's currency, and never convert it to other units"
    for text in (create, upd, t.expenses_funds.__tool__.description):
        assert unconverted in text
    assert "goal_account means" in upd and "unlink" in upd
    for text in (add, t.expenses_funds.__tool__.description):
        assert "no tool does it" not in text
        assert "To rename or change a fund use expenses.fund_update; to delete one, expenses.fund_delete." in text
    log = t.expenses_log.__tool__.description
    # Only a create names the fund in words; every other tool takes its id (tool contract v2 §2.3).
    assert "name is the fund's name without the word fund (quy)" in create
    for text in (add, upd, log):
        assert "(or expenses.funds)" in text and "not_found" in text
    for text in (add, log):
        assert "without the word fund" not in text
    goals = t.expenses_funds.__tool__.description
    assert '"tiet kiem duoc bao nhieu roi"' in goals
    assert "Money put into a fund or taken back out of it is not an expense; use expenses.fund_add." in log
    assert "Money spent from a fund is an expense: log it with fund_id." in log
    assert '"mua do Tet 1tr5 tu quy Tet"' in log and "bad_fund" in log and "ambiguous_fund" not in log
    assert "Spending money from a fund is not taking it out" in add
    log_schema = t.expenses_log.__tool__.params_schema
    assert "fund_id" in log_schema["properties"] and "fund_id" not in log_schema["required"]
    for text in (create, add, goals, log):
        assert text.isascii()
    assert set(t.expenses_fund_create.__tool__.params_schema["required"]) == {"name", "target", "currency"}
    schema = t.expenses_fund_add.__tool__.params_schema
    assert set(schema["required"]) == {"fund_id", "amount"}
    assert set(t.expenses_fund_update.__tool__.params_schema["required"]) == {"fund_id"}
    assert schema["properties"]["amount"]["type"] == "string"
    assert t.expenses_funds.__tool__.read_only and not t.expenses_fund_add.__tool__.read_only


# Wave 2 part 2a: the edits and deletes the REST API already had, as tools.


def accounts_module():
    return sys.modules["superin_apps.expenses.service.accounts"]


async def test_loan_update_changes_only_what_is_sent_and_cards_loan_updated(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    lan = await _lend(c, "Lan", "borrowed", "2000000", due=date(2026, 10, 30), note="tiền nhà")
    lan.pop("display")
    out = await t.expenses_loan_update(c, lan["id"], amount=Decimal("200000"))
    card = out.pop("display")
    assert out == lan | {"amount": "200000", "remaining": "200000"}
    assert card == {
        "app_id": "expenses",
        "title": "Lan",
        "params": {
            "loanId": lan["id"],
            "person": "Lan",
            "direction": "borrowed",
            "amount": "200000",
            "remaining": "200000",
            "currency": "VND",
            "due": "2026-10-30",
            "event": "loan_updated",
        },
    }
    out = await t.expenses_loan_update(c, lan["id"], person="Lan Anh", clear_due=True, note="")
    assert (out["person"], out["due"], out["note"], out["amount"]) == ("Lan Anh", None, None, "200000")
    out = await t.expenses_loan_update(c, lan["id"], direction="lent", currency="USD", day=date(2026, 10, 1))
    assert (out["direction"], out["currency"], out["date"], out["amount"]) == ("lent", "USD", "2026-10-01", "200000")
    # One loan, edited in place: no second one was recorded.
    [row] = (await t.expenses_loans(c))["loans"]
    assert (row["id"], row["person"], row["amount"]) == (lan["id"], "Lan Anh", "200000")


async def test_loan_update_keeps_the_repayments_and_answers_the_services_codes(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = (await _lend(c, "Nam", day=date(2026, 10, 10)))["id"]
    await t.expenses_repay(c, nam, Decimal("300000"), date(2026, 10, 15))
    assert await t.expenses_loan_update(c, nam) == {"error": "nothing_to_change"}
    both = await t.expenses_loan_update(c, nam, due=date(2026, 11, 1), clear_due=True)
    assert both == {"error": "due_conflict"}
    # Below what was already repaid, and a loan dated after its own repayment, are the service's refusals.
    assert await t.expenses_loan_update(c, nam, amount=Decimal("200000")) == {"error": "repay_over"}
    assert await t.expenses_loan_update(c, nam, day=date(2026, 10, 16)) == {"error": "repay_before_loan"}
    assert await t.expenses_loan_update(c, nam, day=date(2026, 10, 22)) == {"error": "future_date"}
    assert await t.expenses_loan_update(c, nam, day=date(1999, 12, 31)) == {"error": "date_too_old"}
    out = await t.expenses_loan_update(c, nam, amount=Decimal("400000"))
    assert (out["remaining"], out["repayments"]) == ("100000", [{"amount": "300000", "date": "2026-10-15"}])
    expected = not_found(
        "loan", [{"id": nam, "name": "Nam", "direction": "lent", "currency": "VND", "remaining": "100000"}]
    )
    for wrong in ("Nam", "0" * 24):
        assert await t.expenses_loan_update(c, wrong, amount=Decimal("1")) == expected
    assert await t.expenses_loan_update(ctx("someone-else"), nam, amount=Decimal("1")) == not_found("loan", [])
    [row] = (await t.expenses_loans(c))["loans"]
    assert (row["amount"], row["date"], row["remaining"]) == ("400000", "2026-10-10", "100000")


async def test_loan_delete_asks_first_naming_the_amount_and_repayments_then_deletes(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = (await _lend(c, "Nam"))["id"]
    await t.expenses_repay(c, nam, Decimal("100000"))
    asked = await t.expenses_loan_delete(in_chat(c, "t1"), nam)
    assert asked["error"] == "confirm_needed"
    assert asked["target"] == {
        "id": nam,
        "name": "Nam",
        "direction": "lent",
        "currency": "VND",
        "remaining": "400000",
        "amount": "500000",
        "repayment_count": 1,
    }
    assert [r["error"] for r in await refusals(t.expenses_loan_delete, c, nam)] == ["confirm_needed"] * 2
    assert len((await t.expenses_loans(c))["loans"]) == 1
    assert await confirmed(t.expenses_loan_delete, c, nam) == {"deleted": nam}
    assert await t.expenses_loans(c, include_settled=True) == {"loans": [], "total": 0}
    assert await t.expenses_loan_delete(c, nam) == not_found("loan", [])


async def test_account_update_renames_in_place_and_keeps_the_balance_and_history(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    momo = await t.expenses_account_create(c, "Momo", "asset", Decimal("750000"), "VND", "ewallet", date(2026, 10, 1))
    await t.expenses_balance_set(c, momo["id"], Decimal("800000"))
    home = await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=momo["id"])
    out = await t.expenses_account_update(c, momo["id"], name="Ví Momo", emoji="👛")
    card = out.pop("display")
    assert out == {
        "id": momo["id"],
        "name": "Ví Momo",
        "emoji": "👛",
        "kind": "asset",
        "type": "ewallet",
        "currency": "VND",
        "balance": "800000",
        "balance_date": "2026-10-21",
        "funds_following": ["Nhà"],
    }
    assert card["params"] == {
        "currency": "VND",
        "net": "800000",
        "assetsTotal": "800000",
        "debtsTotal": "0",
        "change": "",
        "accountName": "Ví Momo",
        "accountBalance": "800000",
        "event": "account_updated",
    }
    assert [d for d, _ in (await accounts_module().account_history(c))[momo["id"]]] == [
        date(2026, 10, 1),
        date(2026, 10, 21),
    ]
    assert [a["name"] for a in (await t.expenses_accounts(c))["accounts"]] == ["Ví Momo"]
    assert (await t.expenses_funds(c))["funds"][0]["account"] == "Ví Momo"
    assert home["account"] == "Momo"


async def test_account_update_kind_change_defaults_the_type_and_unlinks_its_funds(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "VND", "bank", None)
    await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=vcb["id"])
    assert await t.expenses_account_update(c, vcb["id"]) == {"error": "nothing_to_change"}
    assert await t.expenses_account_update(c, vcb["id"], type="credit_card") == {
        "error": "bad_account_type",
        "types": ["cash", "bank", "ewallet", "savings", "investment", "property", "other"],
    }
    out = await t.expenses_account_update(c, vcb["id"], kind="debt")
    assert (out["kind"], out["type"], out["funds_following"]) == ("debt", "other", ["Nhà"])
    [fund] = (await t.expenses_funds(c))["funds"]
    assert (fund["account"], fund["progress"]) == (None, "0")
    out = await t.expenses_account_update(c, vcb["id"], type="credit_card")
    assert (out["kind"], out["type"], out["funds_following"]) == ("debt", "credit_card", [])
    expected = not_found(
        "account",
        [{"id": vcb["id"], "name": "VCB", "kind": "debt", "currency": "VND", "balance": "3000000"}],
    )
    for wrong in ("VCB", "0" * 24):
        assert await t.expenses_account_update(c, wrong, name="x") == expected
    assert await t.expenses_account_update(ctx("someone-else"), vcb["id"], name="x") == not_found("account", [])


async def test_account_delete_asks_first_naming_its_funds_then_deletes_it_with_its_history(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "VND", "bank", None)
    await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=vcb["id"])
    await t.expenses_fund_create(c, "Tết", Decimal("5000000"), "VND")
    asked = await t.expenses_account_delete(in_chat(c, "t1"), vcb["id"])
    assert asked["error"] == "confirm_needed"
    assert asked["target"] == {
        "id": vcb["id"],
        "name": "VCB",
        "kind": "asset",
        "currency": "VND",
        "balance": "3000000",
        "funds_following": ["Nhà"],
    }
    assert [r["error"] for r in await refusals(t.expenses_account_delete, c, vcb["id"])] == ["confirm_needed"] * 2
    assert len((await t.expenses_accounts(c))["accounts"]) == 1
    out = await confirmed(t.expenses_account_delete, c, vcb["id"])
    assert out == {"deleted": vcb["id"], "funds_following": ["Nhà"]}
    assert await t.expenses_accounts(c) == {"accounts": [], "total": 0}
    assert await accounts_module().account_history(c) == {}
    # The fund stays, unlinked: its progress is what was put into it.
    assert [(g["name"], g["account"], g["progress"]) for g in (await t.expenses_funds(c))["funds"]] == [
        ("Nhà", None, "0"),
        ("Tết", None, "0"),
    ]
    assert await t.expenses_account_delete(c, vcb["id"]) == not_found("account", [])
    # The tool clears the stored link too (it has no Undo to restore it), so the fund can be edited afterwards.
    renamed = await t.expenses_fund_update(c, (await t.expenses_funds(c))["funds"][0]["id"], name="Nhà mới")
    assert renamed["name"] == "Nhà mới" and renamed["account"] is None


async def test_account_update_debt_to_asset_names_the_funds_that_follow_it_again(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "VND", "bank", None)
    await t.expenses_fund_create(c, "Nhà", Decimal("5000000"), "VND", account_id=vcb["id"])
    assert (await t.expenses_account_update(c, vcb["id"], kind="debt"))["funds_following"] == ["Nhà"]
    out = await t.expenses_account_update(c, vcb["id"], kind="asset", type="bank")
    assert out["funds_following"] == ["Nhà"]
    assert (await t.expenses_funds(c))["funds"][0]["account"] == "VCB"


async def test_loan_update_miss_lists_settled_loans_too_newest_first(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    nam = (await t.expenses_lend(c, "Nam", "lent", Decimal("100000"), "VND"))["id"]
    await t.expenses_repay(c, nam)
    lan = (await t.expenses_lend(c, "Lan", "lent", Decimal("200000"), "VND"))["id"]
    miss = await t.expenses_loan_update(c, "0" * 24, amount=Decimal("1"))
    assert [(r["id"], r["remaining"]) for r in miss["candidates"]] == [(lan, "200000"), (nam, "0")]
    # repay's miss keeps listing the open loans only.
    assert [r["id"] for r in (await t.expenses_repay(c, "0" * 24))["candidates"]] == [lan]


async def test_goal_delete_asks_first_naming_its_expenses_and_keeps_them_out_of_the_budget(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = (await _fund(c, "Tết"))["id"]
    await t.expenses_fund_add(c, tet, Decimal("2000000"))
    paid = await t.expenses_log(c, Decimal("500000"), "Bánh chưng", "food", "VND", date(2026, 10, 5), fund_id=tet)
    asked = await t.expenses_fund_delete(in_chat(c, "t1"), tet)
    assert asked["error"] == "confirm_needed"
    assert asked["target"].items() >= {"id": tet, "name": "Tết", "progress": "1500000", "expenses_from_it": 1}.items()
    assert [r["error"] for r in await refusals(t.expenses_fund_delete, c, tet)] == ["confirm_needed"] * 2
    assert len((await t.expenses_funds(c))["funds"]) == 1
    assert await confirmed(t.expenses_fund_delete, c, tet) == {"deleted": tet}
    assert await t.expenses_funds(c) == {"funds": [], "total": 0}
    # The expense stays, paid from a fund that has no name now, and the budget still leaves it out.
    [row] = (await t.expenses_list(c, month="2026-10"))["expenses"]
    assert (row["id"], row["fund"], row["fund_name"]) == (paid["id"], tet, None)
    [vnd] = (await t.expenses_summary(c, month="2026-10"))["figures"]
    assert (vnd["spent"], vnd["fund_spent"]) == ("0", "500000")
    assert await t.expenses_fund_delete(c, tet) == not_found("fund", [])


async def test_goal_update_renames_and_answers_exists_for_another_funds_name_only(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = (await _fund(c, "Tết"))["id"]
    xe = (await _fund(c, "Xe máy"))["id"]
    out = await t.expenses_fund_update(c, xe, name="SH", emoji="🛵")
    card = out.pop("display")
    assert (out["id"], out["name"], out["target"]) == (xe, "SH", "10000000")
    assert card["params"]["event"] == "goal_updated"
    assert (card["params"]["name"], card["params"]["emoji"]) == ("SH", "🛵")
    twin = await t.expenses_fund_update(c, xe, name="tet")
    assert (twin["error"], twin["entity"], twin["id"], twin["name"]) == ("exists", "fund", tet, "Tết")
    assert twin["hint"].isascii()
    # Its own name in another spelling is no twin: the guard looks at the other funds only.
    assert (await t.expenses_fund_update(c, tet, name="TẾT"))["name"] == "TẾT"
    assert [g["name"] for g in (await t.expenses_funds(c))["funds"]] == ["TẾT", "SH"]


async def test_goal_update_links_an_asset_account_and_unlinks_it(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "VND", "bank", None)
    visa = await t.expenses_account_create(c, "Visa", "debt", Decimal("100"), "VND", "credit_card", None)
    chase = await t.expenses_account_create(c, "Chase", "asset", Decimal("100"), "USD", "bank", None)
    tet = (await _fund(c, "Tết"))["id"]
    await t.expenses_fund_add(c, tet, Decimal("1000000"))
    out = await t.expenses_fund_update(c, tet, account_id=vcb["id"])
    assert (out["account"], out["progress"]) == ("VCB", "3000000")
    out = await t.expenses_fund_update(c, tet, unlink=True)
    assert (out["account"], out["progress"]) == (None, "1000000")
    assert await t.expenses_fund_update(c, tet, account_id=vcb["id"], unlink=True) == {"error": "link_conflict"}
    assets = [
        {"id": vcb["id"], "name": "VCB", "kind": "asset", "currency": "VND", "balance": "3000000"},
        {"id": chase["id"], "name": "Chase", "kind": "asset", "currency": "USD", "balance": "100"},
    ]
    for wrong in (visa["id"], "VCB"):
        out = await t.expenses_fund_update(c, tet, account_id=wrong)
        assert out == not_found("account", assets, hint=t.ASSETS_ONLY_HINT)
    assert await t.expenses_fund_update(c, tet, account_id=chase["id"]) == {"error": "goal_account"}
    # account_delete clears the links to the account, so the fund stays editable.
    await t.expenses_fund_update(c, tet, account_id=vcb["id"])
    await confirmed(t.expenses_account_delete, c, vcb["id"])
    assert (await t.expenses_fund_update(c, tet, target=Decimal("2")))["account"] is None
    out = await t.expenses_fund_update(c, tet, target=Decimal("2"), unlink=True)
    assert (out["target"], out["account"], out["progress"]) == ("2", None, "1000000")


async def test_the_edit_tools_own_their_sentences_and_the_lists_point_to_them(expenses_client):
    t = tools()
    loan_update = t.expenses_loan_update.__tool__
    for phrase in (
        "(or expenses.loans)",
        "never record a second loan",
        "repay_over",
        "repay_before_loan",
        "due_conflict",
        "nothing_to_change",
        "future_date",
        "never converts",
        "not_found lists every loan",
    ):
        assert phrase in loan_update.description, phrase
    assert set(loan_update.params_schema["required"]) == {"loan_id"}
    assert loan_update.params_schema["properties"]["amount"]["anyOf"][0]["type"] == "string"
    loan_delete = t.expenses_loan_delete.__tool__.description
    for phrase in (t.CONFIRM_RULE, "repayment_count", "expenses.repay", "not_found lists the open loans"):
        assert phrase in loan_delete, phrase
    account_update = t.expenses_account_update.__tool__.description
    for phrase in (
        "(or expenses.accounts)",
        "keeps its balance and its history",
        "The currency is fixed",
        "only through expenses.balance_set",
        "funds_following",
        "read unlinked",
        "bad_account_type",
        "nothing_to_change",
        "not_found lists the user's accounts",
    ):
        assert phrase in account_update, phrase
    account_delete = t.expenses_account_delete.__tool__.description
    for phrase in (
        t.CONFIRM_RULE,
        "Its balance history is deleted with it",
        "funds_following",
        "reads unlinked",
        "not_found lists the user's accounts",
    ):
        assert phrase in account_delete, phrase
    goal_delete = t.expenses_fund_delete.__tool__.description
    for phrase in (
        t.CONFIRM_RULE,
        "every amount put into it or taken out of it",
        "no account's balance changes",
        "stay out of the month's budget",
        "expenses_from_it",
        "not_found lists every fund",
    ):
        assert phrase in goal_delete, phrase
    goal_update = t.expenses_fund_update.__tool__
    for phrase in ("nothing_to_change", "due_conflict", "link_conflict", "exists", "unlink", "goal_account"):
        assert phrase in goal_update.description, phrase
    assert "nothing_to_update" not in goal_update.description
    assert set(goal_update.params_schema["properties"]) == {
        "fund_id",
        "target",
        "due",
        "clear_due",
        "name",
        "emoji",
        "account_id",
        "unlink",
    }
    loans = t.expenses_loans.__tool__.description
    assert "expenses.loan_update" in loans and "expenses.loan_delete" in loans
    accounts = t.expenses_accounts.__tool__.description
    assert "expenses.account_update" in accounts and "expenses.account_delete" in accounts
    assert "expenses.fund_delete" in t.expenses_funds.__tool__.description
    lend = t.expenses_lend.__tool__.description
    assert "To fix a loan already recorded use expenses.loan_update, never a second expenses.lend" in lend
    create = t.expenses_account_create.__tool__.description
    assert "expenses.account_update" in create and "expenses.account_delete" in create
    for fn in (
        t.expenses_loan_update,
        t.expenses_loan_delete,
        t.expenses_account_update,
        t.expenses_account_delete,
        t.expenses_fund_delete,
    ):
        tool = fn.__tool__
        assert tool.description.isascii() and not tool.read_only and fn in t.TOOLS, tool.name
    for fn in (t.expenses_loan_delete, t.expenses_account_delete, t.expenses_fund_delete):
        assert "confirm" in fn.__tool__.params_schema["properties"]


async def test_log_pays_from_a_fund_by_id_and_its_card_reads_the_category_without_a_limit(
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

    out = await t.expenses_log(c, Decimal("1500000"), "Đồ Tết", "shopping", "VND", day, fund_id=tet["id"])
    assert (out["fund"], out["fund_name"]) == (tet["id"], "Tết")
    # Outside the budget: no limit line, and the category's whole month (ruling 7).
    assert shown(out) == ("1500000", "")
    # No budget yet: the category's whole month, the fund's included, as the list shows it, and no limit line.
    plain = await t.expenses_log(c, Decimal("200000"), "Áo", "shopping", "VND", day)
    assert shown(plain) == ("1700000", "")
    assert (plain["fund"], plain["fund_name"]) == (None, None)
    # With a limit to read it against, the budget's figure, the fund's left out.
    await budgets_module().write_limits(c, "VND", "2026-10", {"shopping": Decimal("1000000")})
    other = await t.expenses_log(c, Decimal("100000"), "Tất", "shopping", "VND", day)
    assert shown(other) == ("300000", "1000000")
    # The fund paid for it: nothing was put in, so its progress is below 0 (spec §2).
    assert (await t.expenses_funds(c))["funds"][0]["progress"] == "-1500000"


async def test_a_fund_in_another_currency_answers_bad_fund_and_logs_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    trip = await t.expenses_fund_create(c, "Trip", Decimal("500"), currency="USD")
    second = await _twin(c, "Tết")
    day = date(2026, 10, 5)
    # Its id resolves, then the REST create's own check refuses it (tool contract v2 §2.3): a dict, never a raise.
    usd = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", day, fund_id=trip["id"])
    assert usd == {"error": "bad_fund"}
    assert (await t.expenses_list(c, month="2026-10"))["expenses"] == []
    by_id = await t.expenses_log(c, Decimal("1"), "x", "shopping", "VND", day, fund_id=second)
    assert by_id["fund"] == second


async def test_update_refuses_a_currency_the_expenses_fund_is_not_in(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    tet = await _fund(c, "Tết")
    out = await t.expenses_log(c, Decimal("1500000"), "Đồ Tết", "shopping", "VND", date(2026, 10, 5), fund_id=tet["id"])
    assert await t.expenses_update(c, out["id"], currency="USD") == {"error": "bad_fund"}
    # The rest of an edit leaves the fund alone.
    edited = await t.expenses_update(c, out["id"], title="Bánh chưng")
    assert (edited["title"], edited["currency"], edited["fund"]) == ("Bánh chưng", "VND", out["fund"])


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
    # Spec §5.2: exactly nine params, `event` among them; the period's two from pay-period spec §2.6.
    assert card["params"] == {
        "incomeId": out["id"],
        "title": "Lương",
        "amount": "20000000",
        "currency": "VND",
        "day": "2026-10-21",
        "left": "17000000",
        "periodFrom": "2026-10-01",
        "periodTo": "2026-10-31",
        "event": "income_logged",
    }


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
    tet = await _fund(c, "Tết")
    await t.expenses_log(c, Decimal("1500000"), "Đồ Tết", "shopping", "VND", date(2026, 10, 5), fund_id=tet["id"])
    await t.expenses_log(c, Decimal("500000"), "Chợ", "food", "VND", date(2026, 10, 5))
    await t.expenses_fund_add(c, tet["id"], Decimal("2000000"), date(2026, 10, 6))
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
        "Money taken out of a fund is not an income; use expenses.fund_add.",
        "name the currency in the reply",
    ):
        assert phrase in income.description, phrase
    assert income.description.isascii()
    assert set(income.params_schema["required"]) == {"amount", "title", "currency"}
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


def expense_models():
    return sys.modules["superin_apps.expenses.service.models"]


async def test_incomes_lists_a_months_incomes_newest_first_with_their_ids(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    old = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 9, 30))
    first = await t.expenses_income(c, Decimal("5000000"), "Thưởng", "VND", date(2026, 10, 2))
    second = await t.expenses_income(c, Decimal("300"), "Freelance", "USD", date(2026, 10, 9))
    assert await t.expenses_incomes(c) == {
        "month": "2026-10",
        "from_day": "2026-10-01",
        "to_day": "2026-10-31",
        "incomes": [
            {"id": second["id"], "amount": "300", "currency": "USD", "title": "Freelance", "received_on": "2026-10-09"},
            {"id": first["id"], "amount": "5000000", "currency": "VND", "title": "Thưởng", "received_on": "2026-10-02"},
        ],
        "total": 2,
    }
    assert [r["id"] for r in (await t.expenses_incomes(c, month="2026-09"))["incomes"]] == [old["id"]]
    assert await t.expenses_incomes(ctx(expenses_user, timezone=None)) == {"error": "timezone_unknown"}


async def test_a_full_incomes_page_and_an_income_miss_fit_the_dispatchers_cap(expenses_client, expenses_user):
    # Audit A3 §3.2, measured as Notes' search page: every field at its cap, serialized by dispatch itself.
    t, m = tools(), expense_models()
    title_cap = m.IncomeTitle.__metadata__[0].max_length
    biggest = Decimal("9999999999.99")  # Amount: 12 digits, 2 of them decimals
    await m.ExpenseIncome.insert_many(
        [
            m.ExpenseIncome(
                user_id=expenses_user,
                amount=biggest,
                currency="VND",
                title=f"{n:03d}" + "x" * (title_cap - 3),
                received_on=date(2026, 9, 1 + n % 28),
            )
            for n in range(t.INCOME_LIST_CAP + 1)
        ]
    )
    c = ctx(expenses_user)
    page = await dispatch(t.expenses_incomes.__tool__, c, {"month": "2026-09"})
    assert len(page.payload["incomes"]) == t.INCOME_LIST_CAP and page.payload["total"] == t.INCOME_LIST_CAP + 1
    assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
    miss = await dispatch(t.expenses_income_update.__tool__, c, {"income_id": "0" * 24, "title": "x"})
    assert miss.error_code == "not_found" and len(miss.payload["candidates"]) == NEWEST_CANDIDATES
    assert miss.payload["total"] == t.INCOME_LIST_CAP + 1 and not miss.truncated


async def test_income_update_changes_only_what_is_sent_and_cards_income_updated(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("3000000"), "Chợ", "food", "VND", date(2026, 10, 5))
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    out = await t.expenses_income_update(c, logged["id"], amount=Decimal("22000000"))
    card = out.pop("display")
    assert out == {
        "id": logged["id"],
        "amount": "22000000",
        "currency": "VND",
        "title": "Lương",
        "received_on": "2026-10-05",
        "left": "19000000",
    }
    assert card == {
        "app_id": "expenses",
        "title": "Lương",
        "params": {
            "incomeId": logged["id"],
            "title": "Lương",
            "amount": "22000000",
            "currency": "VND",
            "day": "2026-10-05",
            "left": "19000000",
            "periodFrom": "2026-10-01",
            "periodTo": "2026-10-31",
            "event": "income_updated",
        },
    }
    # One income, corrected: never a second one.
    month = (await expenses_client.get("/v1/apps/expenses/expenses", params={"month": "2026-10"})).json()
    assert [(i["id"], i["amount"]) for i in month["incomes"]] == [(logged["id"], "22000000")]
    # currency relabels and never converts; a new date moves the income to that month.
    moved = await t.expenses_income_update(c, logged["id"], currency="USD", title="Salary", day=date(2026, 9, 30))
    assert (moved["amount"], moved["currency"], moved["title"], moved["received_on"]) == (
        "22000000",
        "USD",
        "Salary",
        "2026-09-30",
    )
    assert (await t.expenses_incomes(c))["incomes"] == []


async def test_income_update_answers_its_date_errors_first_and_writes_nothing(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    # expenses.income's order (audit A3 §3.3): future_date first, even for an id that is no income.
    assert await t.expenses_income_update(c, "0" * 24, day=date(2026, 10, 22)) == {"error": "future_date"}
    # check_day inside edit_income, its AppError answered as a dict.
    assert await t.expenses_income_update(c, logged["id"], day=date(1999, 12, 31)) == {"error": "date_too_old"}
    assert (await t.expenses_incomes(c))["incomes"][0]["received_on"] == "2026-10-05"


async def test_income_update_with_nothing_sent_writes_nothing_and_shows_no_card(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    assert await t.expenses_income_update(c, logged["id"]) == {"error": "nothing_to_change"}
    # Checked before the read: an id that is no income gets the same answer, not a miss.
    assert await t.expenses_income_update(c, "0" * 24) == {"error": "nothing_to_change"}
    assert (await t.expenses_incomes(c))["incomes"] == [
        {k: logged[k] for k in ("id", "amount", "currency", "title", "received_on")}
    ]


async def test_an_income_miss_lists_the_newest_incomes_in_any_month(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert await t.expenses_income_update(c, "0" * 24, title="x") == not_found("income", [])
    # September and October: last month's salary is a candidate on the 1st (audit A3 §3.3).
    titles = [f"sep {d}" for d in range(1, 12)] + [f"oct {d}" for d in range(1, 12)]
    for n, title in enumerate(titles):
        day = date(2026, 9, n + 1) if n < 11 else date(2026, 10, n - 10)
        await t.expenses_income(c, Decimal("1000"), title, "VND", day)
    for out in (
        await t.expenses_income_update(c, "0" * 24, title="x"),
        await t.expenses_income_update(c, "garbage", amount=Decimal("1")),
        await t.expenses_income_delete(c, ["0" * 24]),
    ):
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "income", 22, HINTS["income"])
        assert [r["name"] for r in out["candidates"]] == titles[::-1][:NEWEST_CANDIDATES]
    assert list(out["candidates"][0]) == ["id", "name", "amount", "currency", "received_on"]


async def test_an_income_that_vanishes_before_the_write_answers_the_miss(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    real = t.edit_income

    async def racing(ctx_, income_id, body):
        await ctx_.repo(expense_models().ExpenseIncome).delete(income_id)
        return await real(ctx_, income_id, body)

    monkeypatch.setattr(t, "edit_income", racing)
    # edit_income's expenses_not_found is the miss with candidates, never _error's bare not_found.
    assert await t.expenses_income_update(c, logged["id"], amount=Decimal("1")) == not_found("income", [])


async def test_income_delete_answers_the_income_as_it_was_and_it_is_gone(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    logged = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.expenses_income_update(other, logged["id"], title="x") == not_found("income", [])
    assert await t.expenses_income_delete(other, [logged["id"]]) == not_found("income", []) | {"ids": [logged["id"]]}
    assert (await t.expenses_incomes(other, month="2026-10"))["incomes"] == []
    assert await confirmed(t.expenses_income_delete, c, [logged["id"]]) == {
        "deleted": [
            {
                "id": logged["id"],
                "amount": "20000000",
                "currency": "VND",
                "title": "Lương",
                "received_on": "2026-10-05",
            }
        ]
    }
    assert (await t.expenses_incomes(c))["incomes"] == []
    assert await t.expenses_income_delete(c, [logged["id"]]) == not_found("income", []) | {"ids": [logged["id"]]}


@pytest.mark.parametrize(
    "args",
    [
        {"income_id": "x", "amount": "0"},
        {"income_id": "x", "title": "   "},
        {"income_id": "x", "currency": "vnd"},
        {"income_id": "x", "day": "yesterday"},
        {"amount": "1"},
    ],
)
async def test_dispatch_refuses_a_bad_income_update(expenses_client, expenses_user, args):
    result = await dispatch(tools().expenses_income_update.__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_income_tools_fix_and_remove_and_the_expense_tools_point_to_them(expenses_client):
    t = tools()
    income = t.expenses_income.__tool__.description
    assert "no tool does it" not in income
    assert (
        "To fix an income already logged use expenses.income_update, never a second expenses.income; to remove one,"
        " expenses.income_delete; expenses.incomes lists them with ids."
    ) in income
    update = t.expenses_income_update.__tool__
    assert update.description.startswith(
        "Fix an income the user already logged, by its id (from expenses.incomes or expenses.income's result): never"
        " log a second one to correct the first. Send only what changes"
    )
    assert update.params_schema["required"] == ["income_id"] and not update.read_only
    assert set(update.params_schema["properties"]) == {"income_id", "amount", "currency", "title", "day"}
    for phrase in ("never converts it", "future_date", "date_too_old", "not_found lists the user's newest incomes"):
        assert phrase in update.description, phrase
    delete = t.expenses_income_delete.__tool__
    assert "only when the user asks to remove them" in delete.description and not delete.read_only
    listing = t.expenses_incomes.__tool__
    assert listing.read_only
    for phrase in ("expenses.income_update", "expenses.income_delete", "To log a new income use expenses.income."):
        assert phrase in listing.description, phrase
    edit = "An income is not an expense: to change or delete one use expenses.income_update / expenses.income_delete."
    assert edit in t.expenses_update.__tool__.description and edit in t.expenses_delete.__tool__.description
    log = t.expenses_log.__tool__.description
    assert (
        "An expense moves no account's balance. When the user said how they paid ('tra bang Momo', 'quet the VCB'),"
        " log the expense, then tell them that account's balance did not change. If they want it updated, they give"
        " the new balance for expenses.balance_set; never work it out yourself."
    ) in log
    for fn in t.TOOLS:
        assert fn.__tool__.description.isascii(), fn.__tool__.name


async def test_every_expenses_delete_asks_first_and_names_its_target(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    fixed_today(monkeypatch)
    logged = await t.expenses_log(c, Decimal("14"), "Lunch", "food", "USD", date(2026, 10, 5))
    income = await t.expenses_income(c, Decimal("20000000"), "Lương", "VND", date(2026, 10, 5))
    await budgets_module().write_limits(c, "VND", "2026-10", {"food": Decimal("10")})
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    made = await t.expenses_category_create(c, "Coffee", "☕")
    for call, target in (
        (
            lambda x: t.expenses_delete(x, [logged["id"]]),
            {
                "expenses": [
                    {"id": logged["id"], "name": "Lunch", "amount": "14", "currency": "USD", "spent_on": "2026-10-05"}
                ]
            },
        ),
        (
            lambda x: t.expenses_income_delete(x, [income["id"]]),
            {
                "incomes": [
                    {
                        "id": income["id"],
                        "name": "Lương",
                        "amount": "20000000",
                        "currency": "VND",
                        "received_on": "2026-10-05",
                    }
                ]
            },
        ),
        (lambda x: t.expenses_category_delete(x, made["key"]), {"id": made["key"], "name": "Coffee", "emoji": "☕"}),
        (lambda x: t.expenses_budget_off(x, "VND", "2026-10"), {"currency": "VND", "from_month": "2026-10"}),
    ):
        asked = await call(in_chat(c, "t1"))
        assert asked["error"] == "confirm_needed" and asked["target"].items() >= target.items(), asked
    assert [r["error"] for r in await refusals(t.expenses_delete, c, [logged["id"]])] == ["confirm_needed"] * 2
    # Other answers before any token: there is nothing to say yes to (plan ruling 15).
    assert await t.expenses_category_delete(in_chat(c, "t1"), "other") == {"error": "category_locked"}
    # Nothing was deleted or switched off.
    assert len((await t.expenses_list(c, month="2026-10"))["expenses"]) == 1
    assert len((await t.expenses_incomes(c, month="2026-10"))["incomes"]) == 1
    assert made["key"] in [r["key"] for r in (await t.expenses_categories(c))["categories"]]
    assert budgets_module().active_limits(await budgets_module().versions(c), "VND", "2026-10") is not None


async def test_q_finds_the_months_expenses_by_title_with_a_total(expenses_client, expenses_user):
    """Tool contract v2 §6: q filters the month's titles, folded, and says how many matched."""
    t = tools()
    c = ctx(expenses_user)
    early = await t.expenses_log(c, Decimal("45000"), "Phở bò", "food", "VND", date(2026, 10, 3))
    await t.expenses_log(c, Decimal("30000"), "Cà phê", "food", "VND", date(2026, 10, 4))
    late = await t.expenses_log(c, Decimal("50000"), "PHO ga", "food", "VND", date(2026, 10, 5))
    await t.expenses_log(c, Decimal("40000"), "Phở", "food", "VND", date(2026, 9, 30))

    found = await t.expenses_list(c, month="2026-10", q="pho", limit=1)

    assert [r["id"] for r in found["expenses"]] == [late["id"]] and found["total"] == 2
    every = await t.expenses_list(c, month="2026-10", q="pho")
    assert [r["id"] for r in every["expenses"]] == [late["id"], early["id"]]


async def test_day_narrows_the_list_to_one_day(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("45000"), "Phở", "food", "VND", date(2026, 10, 3))
    lunch = await t.expenses_log(c, Decimal("60000"), "Cơm", "food", "VND", date(2026, 10, 4))

    listed = await t.expenses_list(c, day=date(2026, 10, 4))

    assert [r["id"] for r in listed["expenses"]] == [lunch["id"]]


async def test_a_q_that_matches_nothing_lists_the_newest_expenses_with_the_search_hint(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("45000"), "Phở", "food", "VND", date(2026, 10, 3))

    missed = await t.expenses_list(c, month="2026-10", q="xăng")

    assert (missed["error"], missed["entity"], missed["hint"]) == ("not_found", "expense", SEARCH_MISS)
    assert [row["name"] for row in missed["candidates"]] == ["Phở"]


async def test_expenses_delete_takes_a_set_behind_one_confirm(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    model = expense_models().Expense

    async def make(n):
        return (await t.expenses_log(c, Decimal("1"), f"e{n}", "food", "VND", date(2026, 10, 2)))["id"]

    async def live(ids):
        return {i for i in ids if await c.repo(model).get(i) is not None}

    await check_deletes_a_set(t.expenses_delete, c, "expense_ids", make, live, "expense")


async def test_expenses_income_delete_takes_a_set_behind_one_confirm(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    fixed_today(monkeypatch)
    model = expense_models().ExpenseIncome

    async def make(n):
        return (await t.expenses_income(c, Decimal("1000"), f"i{n}", "VND", date(2026, 10, 2)))["id"]

    async def live(ids):
        return {i for i in ids if await c.repo(model).get(i) is not None}

    await check_deletes_a_set(t.expenses_income_delete, c, "income_ids", make, live, "income")


# Pay-period spec §2.6, §4.2: under a start day of 15 every month-shaped answer and card carries its days.


async def start_on(c: AppContext, day: int) -> None:
    await sys.modules["superin_apps.expenses.service.settings"].set_start_day(c, day)


def today_is(monkeypatch, day: date) -> None:
    monkeypatch.setattr(tools(), "_today", lambda c: day if c.timezone else None)


async def test_summary_names_the_users_month_and_the_one_before_by_their_days(
    expenses_client, expenses_user, monkeypatch
):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 20))
    await t.expenses_log(c, Decimal("100"), "In", "food", "VND", date(2026, 11, 15))
    await t.expenses_log(c, Decimal("40"), "Before", "food", "VND", date(2026, 11, 14))
    out = await t.expenses_summary(c)
    assert (out["month"], out["from_day"], out["to_day"]) == ("2026-11", "2026-11-15", "2026-12-14")
    assert (out["previous_month"], out["previous_from_day"], out["previous_to_day"]) == (
        "2026-10",
        "2026-10-15",
        "2026-11-14",
    )
    assert out["totals"][0]["total"] == "100" and out["previous_totals"][0]["total"] == "40"


async def test_list_by_month_answers_the_users_months_days(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 20))
    out = await t.expenses_list(c, month="2026-10")
    assert (out["from_day"], out["to_day"]) == ("2026-10-15", "2026-11-14")


async def test_an_expense_cards_month_total_is_its_users_months(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 14))
    await t.expenses_log(c, Decimal("30"), "Earlier", "food", "VND", date(2026, 10, 15))
    await t.expenses_log(c, Decimal("70"), "Calendar Oct 14", "food", "VND", date(2026, 10, 14))  # the month before
    params = (await t.expenses_log(c, Decimal("5"), "Pho", "food", "VND", date(2026, 11, 14)))["display"]["params"]
    assert params["monthTotal"] == "35"
    assert (params["periodFrom"], params["periodTo"]) == ("2026-10-15", "2026-11-14")
    assert len(params) <= 12  # ChatCard's cap: one param more and dispatch drops the card


async def test_an_income_card_carries_its_users_months_days_and_left_is_that_months(
    expenses_client, expenses_user, monkeypatch
):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 14))
    await t.expenses_log(c, Decimal("500000"), "A", "food", "VND", date(2026, 10, 20))  # 2026-10, calendar October
    await t.expenses_log(c, Decimal("300000"), "B", "food", "VND", date(2026, 11, 2))  # 2026-10, calendar November
    await t.expenses_log(c, Decimal("7000"), "C", "food", "VND", date(2026, 10, 10))  # 2026-09
    out = await t.expenses_income(c, Decimal("20000000"), "Luong", "VND")
    params = out["display"]["params"]
    assert (params["periodFrom"], params["periodTo"]) == ("2026-10-15", "2026-11-14")
    assert out["left"] == params["left"] == "19200000"  # a calendar November would say 19700000


async def test_budget_reads_and_writes_answer_the_users_months_days(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 20))
    limits = {k: Decimal(0) for k in ALL} | {"food": Decimal("3000000")}
    written = await t.expenses_budget_set(c, "VND", limits)
    assert (written["from_day"], written["to_day"]) == ("2026-11-15", "2026-12-14")
    card = written["display"]["params"]
    assert (card["periodFrom"], card["periodTo"], card["fromMonth"]) == ("2026-11-15", "2026-12-14", "2026-11")
    later = (await t.expenses_budget_set(c, "VND", limits, "2027-01"))["display"]["params"]
    assert (later["periodFrom"], later["periodTo"]) == ("2027-01-15", "2027-02-14")
    read = await t.expenses_budget(c, "VND")
    assert (read["month"], read["from_day"], read["to_day"]) == ("2026-11", "2026-11-15", "2026-12-14")


async def test_budget_off_answers_the_first_day_it_is_off(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 20))
    await budgets_module().write_limits(c, "VND", "2026-11", {"food": Decimal("10")})
    out = await confirmed(t.expenses_budget_off, c, "VND")
    assert out == {"turned_off": "VND", "from_month": "2026-11", "from_day": "2026-11-15"}


async def test_incomes_answer_the_users_months_days(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 20))
    inside = await t.expenses_income(c, Decimal("1"), "Luong", "VND", date(2026, 11, 14))
    await t.expenses_income(c, Decimal("2"), "Thuong", "VND", date(2026, 11, 15))
    out = await t.expenses_incomes(c, month="2026-10")
    assert (out["month"], out["from_day"], out["to_day"]) == ("2026-10", "2026-10-15", "2026-11-14")
    assert [r["id"] for r in out["incomes"]] == [inside["id"]]


async def test_month_start_set_saves_the_day_and_answers_the_new_month(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    today_is(monkeypatch, date(2026, 11, 10))
    assert await t.expenses_month_start_set(c, 15) == {
        "start_day": 15,
        "previous_start_day": 1,
        "current_month": "2026-10",
        "from_day": "2026-10-15",
        "to_day": "2026-11-14",
        "budgets_from": [],
        "changed": True,
    }
    again = await t.expenses_month_start_set(c, 15)
    assert again["changed"] is False and again["previous_start_day"] == 15
    assert (await t.expenses_summary(c))["from_day"] == "2026-10-15"  # every read now cuts the user's month


async def test_month_start_set_names_a_budget_that_now_starts_later(expenses_client, expenses_user, monkeypatch):
    # Spec §1.3: a budget from 2026-11 set on 10/11 starts on 15/11 once the month starts on the 15th.
    t, c = tools(), ctx(expenses_user)
    today_is(monkeypatch, date(2026, 11, 10))
    await budgets_module().write_limits(c, "VND", "2026-11", {"food": Decimal("10")})
    out = await t.expenses_month_start_set(c, 15)
    assert out["budgets_from"] == [{"currency": "VND", "from_day": "2026-11-15"}]
    again = await t.expenses_month_start_set(c, 15)
    assert again["changed"] is False and again["budgets_from"] == []  # nothing moved: not news


async def test_month_start_set_without_a_zone_saves_and_says_the_dates_are_unknown(expenses_client, expenses_user):
    t = tools()
    out = await t.expenses_month_start_set(ctx(expenses_user, timezone=None), 25)
    assert (out["start_day"], out["previous_start_day"], out["changed"]) == (25, 1, True)
    assert (out["current_month"], out["from_day"], out["to_day"]) == (None, None, None)
    assert out["hint"] == "timezone unknown, dates not shown"
    assert await sys.modules["superin_apps.expenses.service.settings"].read_start_day(ctx(expenses_user)) == 25


@pytest.mark.parametrize("day", [0, 32, "15th"])
async def test_dispatch_refuses_a_start_day_out_of_bounds(expenses_client, expenses_user, day):
    tool_def = tools().expenses_month_start_set.__tool__
    result = await dispatch(tool_def, ctx(expenses_user), {"day": day})
    assert result.ok is False and result.error_code == "tool_invalid_arguments"
    assert json.loads(result.serialized) == {"error": "invalid_arguments", "fields": ["day"]}
    assert await sys.modules["superin_apps.expenses.service.settings"].read_start_day(ctx(expenses_user)) == 1


async def test_month_start_set_is_a_write_whose_description_keeps_it_apart(expenses_client):
    tool = tools().expenses_month_start_set.__tool__
    assert tool.read_only is False and tool.description.isascii()
    assert tool.params_schema["properties"]["day"]["minimum"] == 1
    assert tool.params_schema["properties"]["day"]["maximum"] == 31
    for phrase in (
        "for money received ('luong ve 20 trieu hom nay') use expenses.income",
        "for one report over some dates use from_day/to_day on expenses.list or expenses.summary",
        "For 'the last day of the month' pass 31.",
        "To undo, call again with previous_start_day.",
    ):
        assert phrase in tool.description, phrase


async def test_the_month_tools_say_the_month_is_the_users(expenses_client):
    t = tools()
    for fn in (t.expenses_summary, t.expenses_budget, t.expenses_budget_set, t.expenses_budget_off, t.expenses_incomes):
        description = fn.__tool__.description
        assert "the user's month that starts in that calendar month" in description, fn.__tool__.name
        assert "expenses month line of 'Your data'" in description and description.isascii(), fn.__tool__.name
    assert "more than one of the user's months" in t.expenses_summary.__tool__.description
    assert "It repeats every month (the user's month)" in t.expenses_budget_set.__tool__.description
    assert "month (YYYY-MM, the user's month; the default is the current one)" in t.expenses_list.__tool__.description
    assert "previous_day" in t.expenses_net_worth.__tool__.description


async def test_net_worth_names_the_day_its_change_is_against(expenses_client, expenses_user, monkeypatch):
    t, c = tools(), ctx(expenses_user)
    await start_on(c, 15)
    today_is(monkeypatch, date(2026, 11, 20))
    await t.expenses_account_create(c, "VCB", "asset", Decimal("1000"), "VND", "bank", date(2026, 11, 1))
    out = await t.expenses_net_worth(c)
    [vnd] = out["currencies"]
    # The previous point is the end of the user's 2026-10, 15/10..14/11.
    assert vnd["previous_day"] == "2026-11-14" and vnd["change_vs_last_month"] == "0"
    assert "previousDay" not in out["display"]["params"]  # the card keeps exactly its 8 params (plan ruling)
