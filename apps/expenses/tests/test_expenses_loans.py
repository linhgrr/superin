import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from types import SimpleNamespace

import pytest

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


async def test_a_loan_is_found_by_id_or_by_an_open_loans_person(expenses_client):
    rows = [stub("Hùng", 1), stub("Hung", 2, repaid="10"), stub("Lan", 3)]
    find = loans().find_loans
    assert [r.id for r in find(rows, "hung")] == [rows[0].id]
    assert find(rows, rows[1].id) == [rows[1]]  # an id finds a settled loan too
    assert find(rows, "Nam") == []
