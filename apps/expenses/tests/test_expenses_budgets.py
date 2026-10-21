import sys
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
