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
