"""Income-lite (Phase 4 spec §1-§3, §7): an income's REST life, the month's four figures, and the chip an income
brings."""

import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from types import SimpleNamespace

import pytest

from server.sdk import AppContext

EXPENSES = "/v1/apps/expenses/expenses"
INCOMES = "/v1/apps/expenses/incomes"
GOALS = "/v1/apps/expenses/goals"
ACCOUNTS = "/v1/apps/expenses/accounts"


def ledger():
    return sys.modules["superin_apps.expenses.service.ledger"]


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def salary(**overrides) -> dict:
    body = {"amount": "20000000", "currency": "VND", "title": "Lương", "received_on": "2026-10-05"}
    return body | overrides


async def income(client, headers=None, **overrides) -> dict:
    r = await client.post(INCOMES, json=salary(**overrides), headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


async def spend(client, amount: str, *, day: str = "2026-10-06", currency: str = "VND", fund: str | None = None):
    body = {"amount": amount, "currency": currency, "title": "Chợ", "category": "food", "spent_on": day, "fund": fund}
    r = await client.post(EXPENSES, json=body)
    assert r.status_code == 201, r.text
    return r.json()


def goal_body(*contributions: tuple[str, str], account_id: str | None = None) -> dict:
    return {
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": account_id,
        "contributions": [{"amount": a, "date": d, "note": None} for a, d in contributions],
    }


async def goal(client, *contributions: tuple[str, str]) -> dict:
    r = await client.post(GOALS, json=goal_body(*contributions))
    assert r.status_code == 201, r.text
    return r.json()


async def month(client, which: str = "2026-10") -> dict:
    r = await client.get(EXPENSES, params={"month": which})
    assert r.status_code == 200, r.text
    return r.json()


def figures(page: dict, currency: str = "VND") -> dict:
    return next(f for f in page["figures"] if f["currency"] == currency)


async def test_the_four_figures_per_currency_leave_a_fund_expense_out_of_spent(expenses_client):
    await income(expenses_client)
    await spend(expenses_client, "3000000")
    tet = await goal(expenses_client, ("2000000", "2026-10-07"))
    await spend(expenses_client, "1500000", fund=tet["id"])
    await spend(expenses_client, "14", currency="USD")
    page = await month(expenses_client)
    assert page["figures"] == [
        {"currency": "USD", "income": "0", "spent": "14", "into_funds": "0", "left": "-14", "fund_spent": "0"},
        {
            "currency": "VND",
            "income": "20000000",
            "spent": "3000000",
            "into_funds": "2000000",
            "left": "15000000",
            "fund_spent": "1500000",
        },
    ]
    # Income never enters a CurrencyTotal; the month's total keeps the fund expense.
    assert next(t for t in page["totals"] if t["currency"] == "VND")["total"] == "4500000"


async def test_a_take_out_makes_into_funds_negative_and_raises_left(expenses_client):
    await income(expenses_client, amount="10000000")
    await goal(expenses_client, ("5000000", "2026-09-10"), ("-2000000", "2026-10-08"))
    october = figures(await month(expenses_client))
    assert (october["into_funds"], october["left"]) == ("-2000000", "12000000")
    september = figures(await month(expenses_client, "2026-09"))
    assert (september["income"], september["into_funds"], september["left"]) == ("0", "5000000", "-5000000")


async def test_a_contribution_dated_into_a_past_month_lands_there(expenses_client):
    await income(expenses_client)
    tet = await goal(expenses_client)
    added = await expenses_client.post(
        f"{GOALS}/{tet['id']}/add", json={"amount": "700000", "date": "2026-09-20", "note": None}
    )
    assert added.status_code == 200, added.text
    assert figures(await month(expenses_client))["into_funds"] == "0"
    assert figures(await month(expenses_client, "2026-09"))["into_funds"] == "700000"


async def test_a_deleted_goals_contributions_leave_the_figure_and_come_back_with_undo(expenses_client):
    await income(expenses_client)
    tet = await goal(expenses_client, ("2000000", "2026-10-07"))
    gone = (await expenses_client.delete(f"{GOALS}/{tet['id']}")).json()
    assert figures(await month(expenses_client))["into_funds"] == "0"
    assert (await expenses_client.post(f"{GOALS}/{tet['id']}/restore", json=gone)).status_code == 200
    assert figures(await month(expenses_client))["into_funds"] == "2000000"


async def test_a_linked_goals_contributions_count(expenses_client):
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "30000000",
        "as_of": "2026-10-01",
    }
    vcb = (await expenses_client.post(ACCOUNTS, json=account)).json()
    await income(expenses_client)
    tet = await goal(expenses_client, ("2000000", "2026-10-07"))
    linked = goal_body(("2000000", "2026-10-07"), account_id=vcb["id"])
    assert (await expenses_client.put(f"{GOALS}/{tet['id']}", json=linked)).status_code == 200
    # Linking a goal later never rewrites a past month: its contributions still count.
    assert figures(await month(expenses_client))["into_funds"] == "2000000"


async def test_a_month_without_income_still_has_figures_and_an_empty_one_has_none(expenses_client):
    empty = await month(expenses_client)
    assert (empty["figures"], empty["incomes"]) == ([], [])
    await spend(expenses_client, "50000")
    assert figures(await month(expenses_client)) == {
        "currency": "VND",
        "income": "0",
        "spent": "50000",
        "into_funds": "0",
        "left": "-50000",
        "fund_spent": "0",
    }


async def test_an_income_only_month_has_its_currency_chip_as_an_inactive_budget(expenses_client):
    await income(expenses_client)
    page = await month(expenses_client)
    assert (page["items"], page["totals"]) == ([], [])
    [chip] = page["budgets"]
    assert (chip["currency"], chip["active"], chip["total_spent"]) == ("VND", False, "0")
    assert figures(page)["left"] == "20000000"


async def test_create_edit_delete_then_restore_keeps_the_id(expenses_client):
    row = await income(expenses_client)
    assert row == {
        "id": row["id"],
        "amount": "20000000",
        "currency": "VND",
        "title": "Lương",
        "received_on": "2026-10-05",
    }
    edited = await expenses_client.put(
        f"{INCOMES}/{row['id']}", json=salary(amount="21000000", title="  Lương tháng 10 ")
    )
    assert edited.status_code == 200 and edited.json()["title"] == "Lương tháng 10"
    gone = await expenses_client.delete(f"{INCOMES}/{row['id']}")
    assert gone.status_code == 200 and gone.json()["amount"] == "21000000"
    assert (await month(expenses_client))["incomes"] == []
    body = {k: gone.json()[k] for k in ("amount", "currency", "title", "received_on")}
    back = await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=body)
    assert back.status_code == 200 and back.json()["id"] == row["id"]
    assert [i["id"] for i in (await month(expenses_client))["incomes"]] == [row["id"]]
    # The id is live again: a second restore is the same 404 as any other id.
    again = await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=body)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_restore_never_confirms_an_income_id(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-other")
    mine = await income(expenses_client)
    never = await expenses_client.post(f"{INCOMES}/{'0' * 24}/restore", json=salary())
    own_live = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary())
    theirs_live = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary(), headers=other)
    assert (await expenses_client.delete(f"{INCOMES}/{mine['id']}")).status_code == 200
    theirs_deleted = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary(), headers=other)
    for resp in (never, own_live, theirs_live, theirs_deleted):
        assert resp.status_code == 404 and resp.json()["error"]["code"] == "expenses_not_found"
    back = await expenses_client.post(f"{INCOMES}/{mine['id']}/restore", json=salary())
    assert back.status_code == 200 and back.json()["id"] == mine["id"]


async def test_a_future_or_too_old_date_is_refused_and_a_refused_restore_leaves_the_undo_usable(expenses_client):
    future = (utc_today() + timedelta(days=2)).isoformat()
    ahead = await expenses_client.post(INCOMES, json=salary(received_on=future))
    assert ahead.status_code == 422 and ahead.json()["error"]["code"] == "expenses_future_date"
    old = await expenses_client.post(INCOMES, json=salary(received_on="1999-12-31"))
    assert old.status_code == 422 and old.json()["error"]["code"] == "expenses_date_too_old"
    row = await income(expenses_client)
    assert (await expenses_client.put(f"{INCOMES}/{row['id']}", json=salary(received_on=future))).status_code == 422
    assert (await expenses_client.delete(f"{INCOMES}/{row['id']}")).status_code == 200
    refused = await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=salary(received_on=future))
    assert refused.status_code == 422
    assert (await expenses_client.post(f"{INCOMES}/{row['id']}/restore", json=salary())).status_code == 200


async def test_another_users_income_is_404_and_a_malformed_id_is_422(expenses_client, entitled_user):
    row = await income(expenses_client)
    other = await entitled_user("dev-expenses-other")
    assert (await expenses_client.put(f"{INCOMES}/{row['id']}", json=salary(), headers=other)).status_code == 404
    assert (await expenses_client.delete(f"{INCOMES}/{row['id']}", headers=other)).status_code == 404
    seen = (await expenses_client.get(EXPENSES, params={"month": "2026-10"}, headers=other)).json()
    assert (seen["incomes"], seen["figures"]) == ([], [])
    assert (await expenses_client.put(f"{INCOMES}/nope", json=salary())).status_code == 422
    assert (await expenses_client.delete(f"{INCOMES}/{'0' * 24}")).status_code == 404


async def test_the_month_lists_its_incomes_newest_first_and_never_totals_them(expenses_client):
    first = await income(expenses_client, received_on="2026-10-03")
    second = await income(expenses_client, received_on="2026-10-09", title="Thưởng", amount="5000000")
    same_day = await income(expenses_client, received_on="2026-10-09", title="Freelance", amount="3000000")
    await income(expenses_client, received_on="2026-09-28")
    page = await month(expenses_client)
    assert [i["id"] for i in page["incomes"]] == [same_day["id"], second["id"], first["id"]]
    assert (page["totals"], page["previous_totals"]) == ([], [])
    assert figures(page)["income"] == "28000000"


@pytest.mark.parametrize(
    "bad",
    [
        {"amount": "0"},
        {"amount": "-5"},
        {"amount": "1.234"},
        {"amount": "1234567890123"},
        {"title": "   "},
        {"title": "x" * 121},
        {"currency": "vnd"},
    ],
)
async def test_an_income_outside_an_amounts_bounds_is_refused(expenses_client, bad):
    assert (await expenses_client.post(INCOMES, json=salary(**bad))).status_code == 422


async def test_the_income_schemas_carry_money_as_strings_and_the_month_fields_are_response_only(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    assert "IncomeIn-Input" not in schemas and "IncomeOut-Output" not in schemas
    assert set(schemas["IncomeIn"]["required"]) == {"amount", "currency", "title", "received_on"}
    assert schemas["IncomeIn"]["properties"]["amount"]["type"] == "string"
    assert schemas["MonthFigures"]["properties"]["left"]["type"] == "string"
    required = schemas["ExpenseMonth"]["required"]
    assert "incomes" not in required and "figures" not in required


async def test_month_figures_are_plain_and_sorted_and_into_funds_reads_each_contributions_date(expenses_client):
    lg = ledger()

    def total(currency: str, amount: str):
        return lg.CurrencyTotal(currency=currency, total=Decimal(amount), by_category=[])

    rows = lg.month_figures({"VND": Decimal("2E+7")}, [total("USD", "5")], [total("USD", "5")], {"JPY": Decimal(0)})
    assert [r.currency for r in rows] == ["JPY", "USD", "VND"]
    assert [f"{r.income:f}" for r in rows] == ["0", "0", "20000000"]
    contributions = [
        SimpleNamespace(amount=Decimal("5"), date=date(2026, 10, 31)),
        SimpleNamespace(amount=Decimal("7"), date=date(2026, 11, 1)),
    ]
    assert lg.into_funds([SimpleNamespace(currency="VND", contributions=contributions)], "2026-10", 1) == {
        "VND": Decimal("5")
    }
    # Under a start day of 15, "2026-10" is 15/10..14/11: both contributions are in it.
    assert lg.into_funds([SimpleNamespace(currency="VND", contributions=contributions)], "2026-10", 15) == {
        "VND": Decimal("12")
    }


# Pay-period spec §2.1-§2.2: the ledger cuts its sums by the user's month. A start day of 15 is passed straight in, as
# every entry point passes the one it read.


def zoned(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone="Asia/Ho_Chi_Minh")


async def test_the_14th_is_the_month_before_under_a_start_of_15(expenses_client, expenses_user):
    await spend(expenses_client, "100", day="2026-11-14")
    await spend(expenses_client, "200", day="2026-11-15")
    c = zoned(expenses_user)
    [october] = await ledger().totals(c, "2026-10", 15)
    [november] = await ledger().totals(c, "2026-11", 15)
    assert (october.total, november.total) == (Decimal(100), Decimal(200))
    [calendar] = await ledger().totals(c, "2026-11", 1)
    assert calendar.total == Decimal(300)


async def test_an_income_on_the_14th_is_the_month_befores_figure(expenses_client, expenses_user):
    await income(expenses_client, received_on="2026-11-14")
    [october] = await ledger().figures_of(zoned(expenses_user), "2026-10", 15)
    assert (october.currency, october.income) == ("VND", Decimal(20000000))
    assert await ledger().figures_of(zoned(expenses_user), "2026-11", 15) == []


async def test_month_totals_split_a_span_by_the_users_months_clipped_to_it(expenses_client, expenses_user):
    await spend(expenses_client, "10", day="2026-10-10")
    await spend(expenses_client, "20", day="2026-10-20")
    await spend(expenses_client, "0.05", day="2026-11-20")
    # Another day, so the exact add is Python's, not $sum's (task 3 review).
    await spend(expenses_client, "0.10", day="2026-11-21")
    rows = await ledger().month_totals(zoned(expenses_user), date(2026, 10, 1), date(2026, 12, 1), 15)
    assert rows == [
        {"month": "2026-09", "from_day": "2026-10-01", "to_day": "2026-10-14", "currency": "VND", "total": "10"},
        {"month": "2026-10", "from_day": "2026-10-15", "to_day": "2026-11-14", "currency": "VND", "total": "20"},
        {"month": "2026-11", "from_day": "2026-11-15", "to_day": "2026-11-30", "currency": "VND", "total": "0.15"},
    ]


async def test_the_suggestion_reads_last_month_by_the_users_month(expenses_client, expenses_user):
    # Plan review ruling: under 15, the suggestion for "2026-11" comes from the spending of 15/10..14/11.
    for amount, day in [("100000", "2026-10-14"), ("200000", "2026-10-15"), ("300000", "2026-11-14")]:
        await spend(expenses_client, amount, day=day)
    await spend(expenses_client, "400000", day="2026-11-15")
    [vnd] = await ledger().month_budgets(zoned(expenses_user), "2026-11", 15, None)
    assert not vnd.active and vnd.total_spent == Decimal(400000)
    assert vnd.suggested["food"] == Decimal(500000) and vnd.previous_spent == {"food": Decimal(500000)}
