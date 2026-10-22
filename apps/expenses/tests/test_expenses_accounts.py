import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from pathlib import Path

import pytest
from pydantic import ValidationError

from server.account import delete_declared_plugin_data
from server.loader import discover_app_collections
from server.models import User
from server.sdk import AppContext, AppError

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
    assert str((await a.account_history(c))[str(row.id)][0][1]) == "12000000"
    raw = await models().AccountSnapshot.get_motor_collection().find_one({"account_id": str(row.id)})
    assert "E" not in str(raw["balance"])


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
        with pytest.raises(AppError) as e:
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


async def test_dates_are_bounded_below_and_above(expenses_client, expenses_user):
    a, c, t = accounts(), ctx(expenses_user), utc_today()
    with pytest.raises(AppError) as e:
        await a.create_account(c, account_in(as_of=date(1999, 12, 31)))
    assert e.value.code == "expenses_date_too_old"
    with pytest.raises(AppError) as e:
        await a.create_account(c, account_in(as_of=t + timedelta(days=2)))
    assert e.value.code == "expenses_future_date"
    row = await a.create_account(c, account_in(as_of=t + timedelta(days=1)))
    with pytest.raises(AppError) as e:
        await a.set_balance(c, row, Decimal("1"), date(1900, 1, 1))
    assert e.value.code == "expenses_date_too_old"
    await a.create_account(c, account_in(as_of=date(2000, 1, 1)))


async def test_a_restore_body_is_bounded_and_a_rejected_one_leaves_the_undo_usable(expenses_client, expenses_user):
    a, m, c, t = accounts(), models(), ctx(expenses_user), utc_today()
    row = await a.create_account(c, account_in())
    deleted = await a.delete_account(c, str(row.id))
    too_many = [{"date": t - timedelta(days=i), "balance": "1"} for i in range(m.SNAPSHOT_CAP + 1)]
    with pytest.raises(ValidationError):
        m.AccountDeleted(**(deleted.model_dump() | {"snapshots": too_many}))
    old = deleted.model_copy(update={"snapshots": [m.SnapshotRow(date=date(1999, 1, 1), balance=Decimal(1))]})
    with pytest.raises(AppError) as e:
        await a.restore_account(c, str(row.id), old)
    assert e.value.code == "expenses_date_too_old"
    restored = await a.restore_account(c, str(row.id), deleted)
    assert (restored.balance, restored.balance_date) == (Decimal(10000000), t)


async def test_a_delete_that_cannot_hand_back_the_history_deletes_nothing(expenses_client, expenses_user, monkeypatch):
    a, c = accounts(), ctx(expenses_user)
    row = await a.create_account(c, account_in())

    def broken(**_):
        raise ValueError("too long")

    monkeypatch.setattr(a, "AccountDeleted", broken)
    with pytest.raises(ValueError):
        await a.delete_account(c, str(row.id))
    assert [r.id for r in await a.user_accounts(c)] == [row.id]
    assert (await a.account_history(c))[str(row.id)] == [(utc_today(), Decimal(10000000))]


ASSETS = "/v1/apps/expenses/assets"
ACCOUNTS = "/v1/apps/expenses/accounts"


def body(**overrides) -> dict:
    fields = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "as_of": utc_today().isoformat(),
    }
    return fields | overrides


async def create(client, **overrides) -> dict:
    r = await client.post(ACCOUNTS, json=body(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


async def test_creating_an_account_writes_its_first_snapshot_and_the_assets_read_sums_it(expenses_client):
    t = utc_today()
    out = await create(expenses_client, name="  VCB  ")
    assert out == {
        "id": out["id"],
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "balance_date": t.isoformat(),
    }
    await create(expenses_client, name="Visa", kind="debt", type="credit_card", balance="2000000")
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    assert page["currencies"] == ["VND"] and page["currency"] == "VND"
    assert (page["net"], page["assets_total"], page["debts_total"]) == ("8000000", "10000000", "2000000")
    assert page["change_vs_last_month"] is None
    assert page["months"][-1] == {"month": f"{t:%Y-%m}", "net": "8000000"}
    assert len(page["months"]) == 12 and all(p["net"] is None for p in page["months"][:-1])
    assert [a["name"] for a in page["accounts"]] == ["VCB", "Visa"]


@pytest.mark.parametrize(
    "overrides", [{"kind": "debt", "type": "bank"}, {"kind": "asset", "type": "credit_card"}, {"type": "crypto"}]
)
async def test_a_type_that_does_not_fit_the_kind_is_refused(expenses_client, overrides):
    r = await expenses_client.post(ACCOUNTS, json=body(**overrides))
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_bad_account_type"


async def test_other_fits_both_kinds(expenses_client):
    assert (await create(expenses_client, kind="debt", type="other"))["type"] == "other"
    assert (await create(expenses_client, kind="asset", type="other"))["kind"] == "asset"


@pytest.mark.parametrize(
    "overrides",
    [
        {"name": " "},
        {"name": "x" * 41},
        {"emoji": ""},
        {"balance": "-1"},
        {"balance": "1.999"},
        {"balance": "1" * 14},  # 14 digits before the point: one more than a balance holds
        {"kind": "loan"},
        {"type": "Bank"},
        {"currency": "dong"},
    ],
)
async def test_the_body_is_checked(expenses_client, overrides):
    r = await expenses_client.post(ACCOUNTS, json=body(**overrides))
    assert r.status_code == 422 and r.json()["error"]["code"] == "validation_error"


async def test_every_field_is_required_as_of_included(expenses_client):
    for key in ["name", "emoji", "kind", "type", "currency", "balance", "as_of"]:
        fields = body()
        del fields[key]
        assert (await expenses_client.post(ACCOUNTS, json=fields)).status_code == 422, key
    # 13 digits before the point fit: a house in VND.
    assert (await create(expenses_client, type="property", balance="9999999999999.99"))["balance"] == "9999999999999.99"


async def test_the_cap_holds_and_a_restore_counts_against_it(expenses_client, monkeypatch):
    monkeypatch.setattr(accounts(), "ACCOUNT_CAP", 2)
    await create(expenses_client, name="A")
    b = await create(expenses_client, name="B")
    over = await expenses_client.post(ACCOUNTS, json=body(name="C"))
    assert over.status_code == 409 and over.json()["error"]["code"] == "expenses_account_limit"
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{b['id']}")).json()
    c = await create(expenses_client, name="C")
    blocked = await expenses_client.post(f"{ACCOUNTS}/{b['id']}/restore", json=gone)
    assert blocked.status_code == 409 and blocked.json()["error"]["code"] == "expenses_account_limit"
    # The refusal spent nothing: once there is room, the same Undo still works.
    assert (await expenses_client.delete(f"{ACCOUNTS}/{c['id']}")).status_code == 200
    assert (await expenses_client.post(f"{ACCOUNTS}/{b['id']}/restore", json=gone)).status_code == 200


async def test_a_full_history_refuses_a_new_day_rewrites_an_old_one_and_round_trips_through_delete(
    expenses_client, monkeypatch
):
    monkeypatch.setattr(accounts(), "SNAPSHOT_CAP", 3)
    t = utc_today()
    created = await create(expenses_client, as_of=(t - timedelta(days=2)).isoformat())
    url = f"{ACCOUNTS}/{created['id']}/balance"

    async def put(balance: str, day):
        return await expenses_client.put(url, json={"balance": balance, "as_of": day.isoformat()})

    assert (await put("11", t - timedelta(days=1))).status_code == 200
    assert (await put("12", t)).status_code == 200
    full = await put("9", t - timedelta(days=3))
    assert full.status_code == 409 and full.json()["error"]["code"] == "expenses_history_full"
    rewrite = await put("13", t)
    assert rewrite.status_code == 200 and rewrite.json()["balance"] == "13"
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")).json()
    assert [s["balance"] for s in gone["snapshots"]] == ["10000000", "11", "13"]
    back = await expenses_client.post(f"{ACCOUNTS}/{created['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == gone["account"]
    again = (await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")).json()
    assert again["snapshots"] == gone["snapshots"]


async def test_a_balance_write_follows_the_as_of_rule_and_moves_the_change(expenses_client):
    t = utc_today()
    created = await create(expenses_client, as_of=(t - timedelta(days=35)).isoformat())
    url = f"{ACCOUNTS}/{created['id']}/balance"

    async def put(balance: str, day) -> dict:
        r = await expenses_client.put(url, json={"balance": balance, "as_of": day.isoformat()})
        assert r.status_code == 200, r.text
        return r.json()

    assert (await put("8000000", t - timedelta(days=70)))["balance"] == "10000000"  # earlier: only that day
    assert (await put("11000000", t - timedelta(days=35)))["balance"] == "11000000"  # the same day: replaced
    later = await put("12000000", t)
    assert (later["balance"], later["balance_date"]) == ("12000000", t.isoformat())
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    # The end of last month is 1 to 31 days back: after day -35, before today. It reads 11,000,000.
    assert (page["months"][-2]["net"], page["months"][-1]["net"]) == ("11000000", "12000000")
    assert page["change_vs_last_month"] == "1000000"
    assert page["months"][0]["net"] is None


async def test_a_write_dated_after_tomorrow_utc_is_refused(expenses_client):
    t = utc_today()
    far = await expenses_client.post(ACCOUNTS, json=body(as_of=(t + timedelta(days=2)).isoformat()))
    assert far.status_code == 422 and far.json()["error"]["code"] == "expenses_future_date"
    created = await create(expenses_client, as_of=(t + timedelta(days=1)).isoformat())
    r = await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}/balance", json={"balance": "1", "as_of": (t + timedelta(days=2)).isoformat()}
    )
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_future_date"


async def test_an_edit_keeps_the_currency_and_the_history_and_a_kind_change_moves_the_net(expenses_client):
    t = utc_today()
    created = await create(expenses_client, balance="500")
    r = await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}",
        json={"name": " Old card ", "emoji": "💳", "kind": "debt", "type": "credit_card"},
    )
    assert r.status_code == 200
    assert r.json() == created | {"name": "Old card", "emoji": "💳", "kind": "debt", "type": "credit_card"}
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    assert (page["net"], page["debts_total"], page["months"][-1]["net"]) == ("-500", "500", "-500")
    bad = await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}", json={"name": "x", "emoji": None, "kind": "asset", "type": "loan"}
    )
    assert bad.status_code == 422 and bad.json()["error"]["code"] == "expenses_bad_account_type"
    # No snapshot was written: the history is still the one the account was created with.
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")).json()
    assert gone["snapshots"] == [{"date": t.isoformat(), "balance": "500"}]


async def test_delete_hands_back_the_history_and_restore_brings_it_back_once(expenses_client):
    t = utc_today()
    created = await create(expenses_client, as_of=(t - timedelta(days=40)).isoformat())
    await expenses_client.put(
        f"{ACCOUNTS}/{created['id']}/balance", json={"balance": "12000000", "as_of": t.isoformat()}
    )
    r = await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")
    assert r.status_code == 200
    gone = r.json()
    assert gone["id"] == created["id"] and gone["account"]["balance"] == "12000000"
    assert gone["snapshots"] == [
        {"date": (t - timedelta(days=40)).isoformat(), "balance": "10000000"},
        {"date": t.isoformat(), "balance": "12000000"},
    ]
    assert (await expenses_client.get(ASSETS)).json()["currencies"] == []
    back = await expenses_client.post(f"{ACCOUNTS}/{created['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == gone["account"]
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    # Day -40 is before the end of last month, so the history is back: 10,000,000 then, 12,000,000 now.
    assert (page["net"], page["change_vs_last_month"]) == ("12000000", "2000000")
    again = await expenses_client.post(f"{ACCOUNTS}/{created['id']}/restore", json=gone)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_restore_takes_only_what_this_user_deleted_and_exactly_that(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    created = await create(expenses_client)
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{created['id']}")).json()
    url = f"{ACCOUNTS}/{created['id']}/restore"
    assert (await expenses_client.post(url, json=gone, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{ACCOUNTS}/{'f' * 24}/restore", json=gone)).status_code == 404
    mismatch = await expenses_client.post(url, json=gone | {"account": gone["account"] | {"type": "loan"}})
    assert mismatch.status_code == 422 and mismatch.json()["error"]["code"] == "expenses_bad_account_type"
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_accounts_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    created = await create(expenses_client)
    page = (await expenses_client.get(ASSETS, headers=other)).json()
    assert (page["currencies"], page["currency"], page["net"], page["accounts"]) == ([], None, "0", [])
    url = f"{ACCOUNTS}/{created['id']}"
    edit = {"name": "Mine", "emoji": None, "kind": "asset", "type": "bank"}
    balance = {"balance": "1", "as_of": utc_today().isoformat()}
    for r in [
        await expenses_client.put(url, json=edit, headers=other),
        await expenses_client.put(f"{url}/balance", json=balance, headers=other),
        await expenses_client.delete(url, headers=other),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.get(ASSETS)).json()["net"] == "10000000"


async def test_the_assets_read_shows_a_listed_currency_and_checks_today(expenses_client):
    t = utc_today()
    await create(expenses_client, name="VCB")
    await create(expenses_client, name="Momo", type="ewallet", balance="500000")
    await create(expenses_client, name="Chase", currency="USD", balance="300")
    page = (await expenses_client.get(ASSETS)).json()
    assert (page["currencies"], page["currency"]) == (["VND", "USD"], "VND")
    assert [a["name"] for a in page["accounts"]] == ["VCB", "Momo"] and page["net"] == "10500000"
    usd = (await expenses_client.get(ASSETS, params={"currency": "USD"})).json()
    assert (usd["currency"], [a["name"] for a in usd["accounts"]], usd["net"]) == ("USD", ["Chase"], "300")
    assert (await expenses_client.get(ASSETS, params={"currency": "EUR"})).json()["currency"] == "VND"
    far = await expenses_client.get(ASSETS, params={"today": (t + timedelta(days=3)).isoformat()})
    assert far.status_code == 422 and far.json()["error"]["code"] == "expenses_bad_day"
    assert (await expenses_client.get(ASSETS, params={"currency": "usd"})).status_code == 422


@pytest.mark.parametrize(("days", "status"), [(-2, 422), (-1, 200), (0, 200), (1, 200), (2, 422)])
async def test_the_assets_read_takes_a_today_within_one_day_of_utcs(expenses_client, days, status):
    r = await expenses_client.get(ASSETS, params={"today": (utc_today() + timedelta(days=days)).isoformat()})
    assert r.status_code == status, r.text
    if status == 422:
        assert r.json()["error"]["code"] == "expenses_bad_day"


async def test_accounts_list_assets_first_then_debts_each_oldest_first(expenses_client):
    await create(expenses_client, name="Visa", kind="debt", type="credit_card")
    await create(expenses_client, name="VCB")
    await create(expenses_client, name="Cash", type="cash")
    page = (await expenses_client.get(ASSETS)).json()
    assert [a["name"] for a in page["accounts"]] == ["VCB", "Cash", "Visa"]


async def test_an_unknown_id_is_not_found_and_a_malformed_one_is_refused(expenses_client):
    unknown = f"{ACCOUNTS}/{'a' * 24}"
    edit = {"name": "x", "emoji": None, "kind": "asset", "type": "bank"}
    balance = {"balance": "1", "as_of": utc_today().isoformat()}
    for r in [
        await expenses_client.put(unknown, json=edit),
        await expenses_client.put(f"{unknown}/balance", json=balance),
        await expenses_client.delete(unknown),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.delete(f"{ACCOUNTS}/nope")).status_code == 422


async def test_erasure_wipes_the_accounts_and_their_history(expenses_client, expenses_user):
    created = await create(expenses_client)
    yesterday = (utc_today() - timedelta(days=1)).isoformat()
    await expenses_client.put(f"{ACCOUNTS}/{created['id']}/balance", json={"balance": "1", "as_of": yesterday})
    names = discover_app_collections(Path(__file__).resolve().parents[2])
    assert {"expenses.accounts", "expenses.snapshots"} <= names
    removed = await delete_declared_plugin_data(expenses_user, User.get_motor_collection().database, names)
    assert (removed["expenses.accounts"], removed["expenses.snapshots"]) == (1, 2)
    assert (await expenses_client.get(ASSETS)).json()["currencies"] == []


async def test_the_account_models_keep_one_schema_each_and_require_every_field(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {
        "AccountIn",
        "AccountEdit",
        "BalanceIn",
        "AccountOut",
        "SnapshotRow",
        "AccountDeleted",
        "AssetsOut",
        "MonthNet",
    }
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    assert set(schemas["AccountIn"]["required"]) == {"name", "emoji", "kind", "type", "currency", "balance", "as_of"}
    assert set(schemas["BalanceIn"]["required"]) == {"balance", "as_of"}
    assert set(schemas["AccountDeleted"]["required"]) == {"id", "account", "created_at", "snapshots"}
    assert schemas["AccountIn"]["properties"]["balance"]["type"] == "string"
