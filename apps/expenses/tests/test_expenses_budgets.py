import sys
from datetime import UTC, datetime, timedelta
from decimal import Decimal

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


async def test_a_write_replaces_its_month_and_drops_every_later_version(expenses_client, expenses_user):
    b, c = budgets(), ctx(expenses_user)
    await b.write_limits(c, "VND", "2026-08", {"food": Decimal(1)})
    await b.write_limits(c, "VND", "2026-11", {"food": Decimal(3)})
    await b.write_limits(c, "VND", "2026-10", {"food": Decimal(2)})
    await b.write_limits(c, "VND", "2026-10", {"food": Decimal(4)})  # twice in a month overwrites
    rows = await b.versions(c, "VND")
    assert [(r.from_month, r.limits) for r in rows] == [("2026-08", {"food": 1}), ("2026-10", {"food": 4})]


async def test_turning_off_writes_a_tombstone(expenses_client, expenses_user):
    b, c = budgets(), ctx(expenses_user)
    await b.write_limits(c, "VND", "2026-08", {"food": Decimal(1)})
    await b.write_limits(c, "VND", "2026-10", None)
    rows = await b.versions(c)
    assert b.active_limits(rows, "VND", "2026-09") == {"food": 1}
    assert b.active_limits(rows, "VND", "2026-10") is None


async def test_versions_are_per_user(expenses_client, expenses_user):
    b = budgets()
    await b.write_limits(ctx(expenses_user), "VND", "2026-10", {"food": Decimal(1)})
    assert await b.versions(ctx("someone-else")) == []


async def test_check_limits_names_the_missing_or_the_extra_key(expenses_client):
    b = budgets()
    b.check_limits(["food", "other"], {"food": 1, "other": 0})
    for limits, code in [
        ({"food": 1}, "expenses_budget_incomplete"),
        ({"food": 1, "other": 0, "rent": 1}, "expenses_unknown_category"),
    ]:
        try:
            b.check_limits(["food", "other"], limits)
        except Exception as e:  # AppError
            assert e.code == code
        else:
            raise AssertionError(f"{limits} passed")


BUDGETS = "/v1/apps/expenses/budgets"
EXPENSES = "/v1/apps/expenses/expenses"
CATS = "/v1/apps/expenses/categories"
KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


def full(**overrides: str) -> dict:
    return {"limits": {k: "0" for k in KEYS} | overrides}


async def spend(client, amount: str, category: str, day: str, currency: str = "VND") -> dict:
    body = {"amount": amount, "currency": currency, "title": "x", "category": category, "spent_on": day}
    return (await client.post(EXPENSES, json=body)).json()


async def test_put_needs_every_category_and_only_those(expenses_client):
    assert (
        await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json={"limits": {"food": "1"}})
    ).json()["error"]["code"] == "expenses_budget_incomplete"
    extra = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(rent="1"))
    assert extra.status_code == 422 and extra.json()["error"]["code"] == "expenses_unknown_category"
    negative = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="-1"))
    assert negative.status_code == 422


async def test_put_returns_the_currency_budget_for_that_month(expenses_client):
    await spend(expenses_client, "100000", "food", "2026-10-03")
    r = await expenses_client.put(
        f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="3000000", other="500000")
    )
    assert r.status_code == 200
    b = r.json()
    assert b["active"] and b["from_month"] == "2026-10" and b["total_limit"] == "3500000"
    assert b["total_spent"] == "100000" and b["remaining"] == "3400000" and b["daily_left"] is None
    assert [row["category"] for row in b["rows"]] == KEYS


async def test_the_month_read_carries_budgets_and_checks_today(expenses_client):
    today = datetime.now(UTC).date()
    month = f"{today:%Y-%m}"
    await spend(expenses_client, "100000", "food", today.isoformat())
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": month}, json=full(food="3000000"))
    page = (await expenses_client.get(EXPENSES, params={"month": month, "today": today.isoformat()})).json()
    [b] = page["budgets"]
    assert b["currency"] == "VND" and b["active"] and b["daily_left"] is not None
    far = await expenses_client.get(EXPENSES, params={"month": month, "today": (today + timedelta(days=3)).isoformat()})
    assert far.status_code == 422 and far.json()["error"]["code"] == "expenses_bad_day"
    no_day = (await expenses_client.get(EXPENSES, params={"month": month})).json()
    assert no_day["budgets"][0]["daily_left"] is None


async def test_a_limit_written_with_an_exponent_comes_back_plain(expenses_client):
    r = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="3e6"))
    assert r.status_code == 200
    b = r.json()
    assert [row["limit"] for row in b["rows"] if row["category"] == "food"] == ["3000000"]
    assert all("E" not in row["limit"].upper() for row in b["rows"]) and "E" not in b["total_limit"].upper()
    off = (await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"})).json()
    assert off["limits"]["food"] == "3000000"


async def test_an_edit_applies_from_its_month_on_and_earlier_months_keep_theirs(expenses_client):
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-08"}, json=full(food="1000"))
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="2000"))

    async def food_limit(month: str) -> str:
        [b] = (await expenses_client.get(EXPENSES, params={"month": month})).json()["budgets"]
        return next(r["limit"] for r in b["rows"] if r["category"] == "food")

    assert await food_limit("2026-09") == "1000"
    assert await food_limit("2026-10") == "2000"
    assert await food_limit("2026-12") == "2000"


async def test_delete_turns_it_off_and_returns_what_undo_puts_back(expenses_client):
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="3000000"))
    off = await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"})
    assert off.status_code == 200 and off.json() == full(food="3000000")
    page = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert page["budgets"] == [] or not page["budgets"][0]["active"]
    again = await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"})
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_no_budget"
    back = await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=off.json())
    assert back.json()["active"]


async def test_budgets_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    await expenses_client.put(f"{BUDGETS}/VND", params={"month": "2026-10"}, json=full(food="1"))
    assert (await expenses_client.get(EXPENSES, params={"month": "2026-10"}, headers=other)).json()["budgets"] == []
    assert (
        await expenses_client.delete(f"{BUDGETS}/VND", params={"month": "2026-10"}, headers=other)
    ).status_code == 404
