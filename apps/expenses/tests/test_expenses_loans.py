import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from pathlib import Path
from types import SimpleNamespace

import pytest

from server.account import delete_declared_plugin_data
from server.loader import discover_app_collections
from server.models import User
from server.sdk import AppContext, AppError

ZONE = "Asia/Ho_Chi_Minh"


def loans():
    return sys.modules["superin_apps.expenses.service.loans"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def paid(amount: str, day: date) -> dict:
    return {"amount": Decimal(amount), "date": day}


def loan_in(**overrides):
    fields = {
        "person": "Nam",
        "direction": "lent",
        "amount": Decimal("5000000"),
        "currency": "VND",
        "date": utc_today() - timedelta(days=30),
        "due": None,
        "note": None,
        "repayments": [],
    }
    return models().LoanIn(**(fields | overrides))


async def test_what_remains_is_the_amount_less_the_repayments_listed_oldest_first(expenses_client, expenses_user):
    ln, c, t = loans(), ctx(expenses_user), utc_today()
    row = await ln.create_loan(
        c, loan_in(repayments=[paid("1000000", t - timedelta(days=5)), paid("500000", t - timedelta(days=20))])
    )
    assert [r.date for r in row.repayments] == [t - timedelta(days=20), t - timedelta(days=5)]
    out = ln.to_loan_out(row)
    assert (out.remaining, out.settled) == (Decimal(3500000), False)
    done = ln.to_loan_out(await ln.repay(c, row, Decimal("3500000"), t))
    assert (done.remaining, done.settled) == (Decimal(0), True)


async def test_a_repayment_never_goes_over_nor_before_the_loan_nor_into_the_future(expenses_client, expenses_user):
    ln, c, t = loans(), ctx(expenses_user), utc_today()
    row = await ln.create_loan(c, loan_in(amount=Decimal("100")))
    for amount, day, code in [
        ("100.01", t, "expenses_repay_over"),
        ("1", t - timedelta(days=31), "expenses_repay_before_loan"),
        ("1", t + timedelta(days=2), "expenses_future_date"),
    ]:
        with pytest.raises(AppError) as e:
            await ln.repay(c, row, Decimal(amount), day)
        assert e.value.code == code, amount
    for body, code in [
        (loan_in(amount=Decimal("100"), repayments=[paid("60", t), paid("41", t)]), "expenses_repay_over"),
        (loan_in(repayments=[paid("1", t - timedelta(days=31))]), "expenses_repay_before_loan"),
        (loan_in(repayments=[paid("1", t + timedelta(days=2))]), "expenses_future_date"),
        (loan_in(date=date(1999, 12, 31)), "expenses_date_too_old"),
        (loan_in(date=t + timedelta(days=2)), "expenses_future_date"),
    ]:
        with pytest.raises(AppError) as e:
            await ln.create_loan(c, body)
        assert e.value.code == code
    # A due date may be any day, past or far ahead.
    assert (await ln.create_loan(c, loan_in(due=t + timedelta(days=4000)))).due == t + timedelta(days=4000)
    assert (await ln.create_loan(c, loan_in(due=date(2001, 1, 1)))).due == date(2001, 1, 1)


async def test_a_loan_takes_at_most_the_cap_of_repayments(expenses_client, expenses_user, monkeypatch):
    ln, c, t = loans(), ctx(expenses_user), utc_today()
    monkeypatch.setattr(ln, "REPAYMENT_CAP", 2)
    row = await ln.create_loan(c, loan_in())
    row = await ln.repay(c, row, Decimal("1"), t)
    row = await ln.repay(c, row, Decimal("1"), t)
    with pytest.raises(AppError) as e:
        await ln.repay(c, row, Decimal("1"), t)
    assert (e.value.code, e.value.status_code) == ("expenses_repayments_full", 409)
    assert models().REPAYMENT_CAP == 200


async def test_an_amount_written_with_an_exponent_is_stored_plain_and_an_empty_note_is_none(
    expenses_client, expenses_user
):
    ln, c, t = loans(), ctx(expenses_user), utc_today()
    row = await ln.create_loan(c, loan_in(amount=Decimal("5E+6"), note="  ", repayments=[paid("1E+6", t)]))
    assert (str(row.amount), str(row.repayments[0].amount), row.note) == ("5000000", "1000000", None)
    assert str(ln.to_loan_out(row).remaining) == "4000000"


async def test_an_edit_replaces_the_whole_loan(expenses_client, expenses_user):
    ln, c, t = loans(), ctx(expenses_user), utc_today()
    row = await ln.create_loan(c, loan_in(repayments=[paid("1000000", t)]))
    body = loan_in(person="Nam B", direction="borrowed", currency="USD", amount=Decimal("300"), due=t, note="tiền nhà")
    edited = await ln.edit_loan(c, str(row.id), body)
    assert (edited.person, edited.direction, edited.currency, edited.amount, edited.due, edited.note) == (
        "Nam B",
        "borrowed",
        "USD",
        Decimal(300),
        t,
        "tiền nhà",
    )
    assert edited.repayments == [] and edited.created_at == row.created_at
    with pytest.raises(AppError) as e:
        await ln.edit_loan(c, "f" * 24, body)
    assert e.value.code == "expenses_not_found"


async def test_loan_storage_is_per_user(expenses_client, expenses_user):
    ln = loans()
    row = await ln.create_loan(ctx(expenses_user), loan_in())
    assert await ln.user_loans(ctx("someone-else")) == []
    with pytest.raises(AppError) as e:
        await ln.find_loan(ctx("someone-else"), str(row.id))
    assert e.value.code == "expenses_not_found"


def stub(person: str, created: int, amount: str = "10", repaid: str = "0", due: date | None = None):
    """A loan as order_loans, people_of and find_loans read it."""
    return SimpleNamespace(
        id=f"{created:024d}",
        person=person,
        amount=Decimal(amount),
        repayments=[SimpleNamespace(amount=Decimal(repaid), date=date(2026, 10, 1))] if repaid != "0" else [],
        due=due,
        created_at=datetime(2026, 10, created, tzinfo=UTC),
    )


async def test_open_loans_come_soonest_due_first_then_settled_ones_newest_first(expenses_client):
    rows = [
        stub("A", 1),
        stub("B", 2, due=date(2026, 10, 30)),
        stub("C", 3, repaid="10"),
        stub("D", 4, due=date(2026, 10, 10)),
        stub("E", 5, repaid="10"),
        stub("F", 6),
    ]
    assert [r.person for r in loans().order_loans(rows)] == ["D", "B", "A", "F", "E", "C"]


async def test_people_are_listed_once_each_newest_first(expenses_client):
    rows = [stub("Nam", 1), stub("Lan", 2), stub("nám ", 3), stub("Hùng", 4)]
    assert loans().people_of(rows) == ["Hùng", "nám ", "Lan"]


async def test_loans_made_at_the_same_moment_always_list_in_the_same_order(expenses_client):
    rows = [stub("A", 1), stub("B", 1), stub("C", 1, repaid="10"), stub("D", 1, repaid="10")]
    for r in rows:
        r.id = f"{ord(r.person):024x}"
    forward = loans().order_loans(rows)
    assert [r.person for r in forward] == [r.person for r in loans().order_loans(rows[::-1])]
    assert [r.person for r in forward] == ["A", "B", "D", "C"]  # open oldest first by id, settled newest first
    assert loans().people_of(rows) == loans().people_of(rows[::-1]) == ["D", "C", "B", "A"]


async def test_a_deleted_loan_comes_back_from_its_body_identical(expenses_client, expenses_user):
    ln, c, t = loans(), ctx(expenses_user), utc_today()
    row = await ln.create_loan(
        c,
        loan_in(
            due=t + timedelta(days=9), note="tiền nhà", repayments=[paid("100", t - timedelta(days=3)), paid("5", t)]
        ),
    )
    gone = await ln.delete_loan(c, str(row.id))
    assert await ln.user_loans(c) == []
    back = await ln.restore_loan(c, str(row.id), gone)
    assert back.model_dump() == row.model_dump()
    assert [r.model_dump() for r in await ln.user_loans(c)] == [row.model_dump()]


async def test_a_full_repayment_list_answers_409_and_a_loan_dated_before_2000_answers_422(expenses_client, monkeypatch):
    t = utc_today()
    monkeypatch.setattr(loans(), "REPAYMENT_CAP", 2)
    a = await lend(expenses_client)
    url = f"{LOANS}/{a['id']}/repay"
    for _ in range(2):
        assert (await expenses_client.post(url, json={"amount": "1", "date": t.isoformat()})).status_code == 200
    full = await expenses_client.post(url, json={"amount": "1", "date": t.isoformat()})
    assert full.status_code == 409 and full.json()["error"]["code"] == "expenses_repayments_full"
    old = await expenses_client.post(LOANS, json=body(date="1999-12-31"))
    assert old.status_code == 422 and old.json()["error"]["code"] == "expenses_date_too_old"


async def test_a_loan_is_found_by_id_or_by_an_open_loans_person(expenses_client):
    rows = [stub("Hùng", 1), stub("Hung", 2, repaid="10"), stub("Lan", 3)]
    find = loans().find_loans
    assert [r.id for r in find(rows, "hung")] == [rows[0].id]
    assert find(rows, rows[1].id) == [rows[1]]  # an id finds a settled loan too
    assert find(rows, "Nam") == []


LOANS = "/v1/apps/expenses/loans"
ASSETS = "/v1/apps/expenses/assets"
ACCOUNTS = "/v1/apps/expenses/accounts"


def body(**overrides) -> dict:
    fields = {
        "person": "Nam",
        "direction": "lent",
        "amount": "5000000",
        "currency": "VND",
        # Always before the start of the current month, so last month's point holds it.
        "date": (utc_today() - timedelta(days=40)).isoformat(),
        "due": None,
        "note": None,
        "repayments": [],
    }
    return fields | overrides


async def lend(client, **overrides) -> dict:
    r = await client.post(LOANS, json=body(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


async def test_lending_answers_the_loan_and_the_assets_read_counts_it(expenses_client):
    t = utc_today()
    due = (t + timedelta(days=3)).isoformat()
    out = await lend(expenses_client, person="  Nam  ", due=due, note="tiền nhà")
    assert out == {
        "id": out["id"],
        "person": "Nam",
        "direction": "lent",
        "amount": "5000000",
        "currency": "VND",
        "date": (t - timedelta(days=40)).isoformat(),
        "due": due,
        "note": "tiền nhà",
        "repayments": [],
        "remaining": "5000000",
        "settled": False,
    }
    await lend(expenses_client, person="Lan", direction="borrowed", amount="2000000", date=t.isoformat())
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "10000000",
        "as_of": t.isoformat(),
    }
    assert (await expenses_client.post(ACCOUNTS, json=account)).status_code == 201
    page = (await expenses_client.get(ASSETS, params={"today": t.isoformat()})).json()
    assert (page["net"], page["assets_total"], page["debts_total"]) == ("13000000", "15000000", "2000000")
    # Last month's end held only the loan to Nam; Lan's loan and VCB are from today.
    assert (page["months"][-2]["net"], page["change_vs_last_month"]) == ("5000000", "8000000")
    # Nam's has a due date, Lan's none.
    assert [loan["person"] for loan in page["loans"]] == ["Nam", "Lan"]
    assert page["people"] == ["Lan", "Nam"]


async def test_a_loan_alone_makes_its_currency_one_of_the_users(expenses_client):
    await lend(expenses_client, currency="USD", amount="300")
    page = (await expenses_client.get(ASSETS)).json()
    assert (page["currencies"], page["currency"], page["net"], page["accounts"]) == (["USD"], "USD", "300", [])


async def test_repay_adds_a_repayment_and_a_settled_loan_leaves_the_net_but_stays_listed(expenses_client):
    t = utc_today()
    a = await lend(expenses_client, amount="500000")
    b = await lend(expenses_client, person="Hùng", amount="200000")
    r = await expenses_client.post(f"{LOANS}/{a['id']}/repay", json={"amount": "200000", "date": t.isoformat()})
    assert r.status_code == 200, r.text
    assert (r.json()["remaining"], r.json()["settled"]) == ("300000", False)
    assert r.json()["repayments"] == [{"amount": "200000", "date": t.isoformat()}]
    done = await expenses_client.post(f"{LOANS}/{b['id']}/repay", json={"amount": "200000", "date": t.isoformat()})
    assert (done.json()["remaining"], done.json()["settled"]) == ("0", True)
    page = (await expenses_client.get(ASSETS)).json()
    assert page["net"] == "300000"
    assert [(loan["person"], loan["settled"]) for loan in page["loans"]] == [("Nam", False), ("Hùng", True)]
    for amount, day, code in [
        ("300001", t, "expenses_repay_over"),
        ("1", t - timedelta(days=41), "expenses_repay_before_loan"),
        ("1", t + timedelta(days=2), "expenses_future_date"),
    ]:
        r = await expenses_client.post(f"{LOANS}/{a['id']}/repay", json={"amount": amount, "date": day.isoformat()})
        assert r.status_code == 422 and r.json()["error"]["code"] == code, amount
    settled = await expenses_client.post(f"{LOANS}/{b['id']}/repay", json={"amount": "1", "date": t.isoformat()})
    assert settled.json()["error"]["code"] == "expenses_repay_over"


async def test_a_put_replaces_the_whole_loan_and_checks_its_repayments(expenses_client):
    t = utc_today()
    a = await lend(expenses_client)
    url = f"{LOANS}/{a['id']}"
    repaid = [
        {"amount": "1000000", "date": t.isoformat()},
        {"amount": "500000", "date": (t - timedelta(days=10)).isoformat()},
    ]
    r = await expenses_client.put(url, json=body(amount="6000000", currency="USD", repayments=repaid))
    assert r.status_code == 200, r.text
    out = r.json()
    assert (out["id"], out["amount"], out["currency"], out["remaining"]) == (a["id"], "6000000", "USD", "4500000")
    assert [p["date"] for p in out["repayments"]] == [(t - timedelta(days=10)).isoformat(), t.isoformat()]
    for overrides, code in [
        ({"amount": "1000000", "repayments": repaid}, "expenses_repay_over"),
        ({"repayments": [{"amount": "1", "date": (t - timedelta(days=41)).isoformat()}]}, "expenses_repay_before_loan"),
        ({"date": (t + timedelta(days=2)).isoformat()}, "expenses_future_date"),
    ]:
        r = await expenses_client.put(url, json=body(**overrides))
        assert r.status_code == 422 and r.json()["error"]["code"] == code, overrides


@pytest.mark.parametrize(
    "overrides",
    [
        {"person": " "},
        {"person": "x" * 61},
        {"direction": "gift"},
        {"amount": "0"},
        {"amount": "-5"},
        {"amount": "1.234"},
        {"currency": "vnd"},
        {"note": "x" * 201},
        {"repayments": [{"amount": "0", "date": "2026-10-01"}]},
        {"repayments": [{"amount": "1", "date": "2026-10-01"}] * 201},
    ],
)
async def test_the_loan_body_is_checked(expenses_client, overrides):
    assert (await expenses_client.post(LOANS, json=body(**overrides))).status_code == 422


async def test_every_loan_field_is_required_the_nullable_ones_too(expenses_client):
    for key in body():
        r = await expenses_client.post(LOANS, json={k: v for k, v in body().items() if k != key})
        assert r.status_code == 422, key


async def test_delete_hands_back_the_loan_and_restore_brings_it_back_once(expenses_client):
    a = await lend(expenses_client, repayments=[{"amount": "1000000", "date": utc_today().isoformat()}])
    r = await expenses_client.delete(f"{LOANS}/{a['id']}")
    assert r.status_code == 200
    gone = r.json()
    assert set(gone) == {"id", "loan", "created_at"} and gone["id"] == a["id"] and gone["loan"] == a
    assert (await expenses_client.get(ASSETS)).json()["loans"] == []
    back = await expenses_client.post(f"{LOANS}/{a['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == a
    assert [loan["id"] for loan in (await expenses_client.get(ASSETS)).json()["loans"]] == [a["id"]]
    again = await expenses_client.post(f"{LOANS}/{a['id']}/restore", json=gone)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_a_loan_restore_takes_only_what_this_user_deleted_and_exactly_that(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    a = await lend(expenses_client)
    gone = (await expenses_client.delete(f"{LOANS}/{a['id']}")).json()
    url = f"{LOANS}/{a['id']}/restore"
    assert (await expenses_client.post(url, json=gone, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{LOANS}/{'f' * 24}/restore", json=gone)).status_code == 404
    over = gone | {"loan": gone["loan"] | {"repayments": [{"amount": "9000000", "date": utc_today().isoformat()}]}}
    r = await expenses_client.post(url, json=over)
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_repay_over"
    # The refused body spent nothing: the real Undo still works.
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_restore_keeps_the_place_and_refuses_a_tampered_amount_without_spending_the_undo(
    expenses_client, expenses_user
):
    first = await lend(expenses_client, person="Lan")
    second = await lend(expenses_client, person="Hùng")
    gone = (await expenses_client.delete(f"{LOANS}/{first['id']}")).json()
    url = f"{LOANS}/{first['id']}/restore"
    for amount in ("0", "-5"):
        bad = gone | {"loan": gone["loan"] | {"amount": amount}}
        r = await expenses_client.post(url, json=bad)
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found", amount
    assert (await expenses_client.post(url, json=gone)).status_code == 200
    # created_at came back with it: the restored loan still lists before the later one.
    listed = (await expenses_client.get(ASSETS)).json()["loans"]
    assert [loan["id"] for loan in listed] == [first["id"], second["id"]]
    row = await loans().find_loan(ctx(expenses_user), first["id"])
    assert row.created_at == datetime.fromisoformat(gone["created_at"])
    assert (await expenses_client.post(url, json=gone)).status_code == 404


async def test_loans_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    a = await lend(expenses_client)
    page = (await expenses_client.get(ASSETS, headers=other)).json()
    assert (page["currencies"], page["loans"], page["people"]) == ([], [], [])
    url = f"{LOANS}/{a['id']}"
    repay = {"amount": "1", "date": utc_today().isoformat()}
    for r in [
        await expenses_client.put(url, json=body(), headers=other),
        await expenses_client.post(f"{url}/repay", json=repay, headers=other),
        await expenses_client.delete(url, headers=other),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.get(ASSETS)).json()["loans"][0]["remaining"] == "5000000"


async def test_an_unknown_loan_id_is_not_found_and_a_malformed_one_is_refused(expenses_client):
    unknown = f"{LOANS}/{'a' * 24}"
    for r in [
        await expenses_client.put(unknown, json=body()),
        await expenses_client.post(f"{unknown}/repay", json={"amount": "1", "date": utc_today().isoformat()}),
        await expenses_client.delete(unknown),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.delete(f"{LOANS}/nope")).status_code == 422


async def test_erasure_wipes_the_loans(expenses_client, expenses_user):
    await lend(expenses_client)
    names = discover_app_collections(Path(__file__).resolve().parents[2])
    assert "expenses.loans" in names
    removed = await delete_declared_plugin_data(expenses_user, User.get_motor_collection().database, names)
    assert removed["expenses.loans"] == 1
    assert (await expenses_client.get(ASSETS)).json()["loans"] == []


async def test_the_loan_models_keep_one_schema_each_and_require_every_field(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"LoanIn", "RepayIn", "LoanOut", "Repayment", "LoanDeleted", "AssetsOut"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    every = {"person", "direction", "amount", "currency", "date", "due", "note", "repayments"}
    assert set(schemas["LoanIn"]["required"]) == every
    assert set(schemas["LoanOut"]["required"]) == every | {"id", "remaining", "settled"}
    assert set(schemas["RepayIn"]["required"]) == {"amount", "date"}
    assert set(schemas["Repayment"]["required"]) == {"amount", "date"}
    assert set(schemas["LoanDeleted"]["required"]) == {"id", "loan", "created_at"}
    assert {"loans", "people"} <= set(schemas["AssetsOut"]["required"])
    assert schemas["LoanIn"]["properties"]["amount"]["type"] == "string"
