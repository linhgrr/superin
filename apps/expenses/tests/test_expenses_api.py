import sys
from datetime import date
from decimal import Decimal

import pytest

from server.tests.conftest import auth_headers

BASE = "/v1/apps/expenses/expenses"


def lunch(**overrides) -> dict:
    body = {"amount": "14.00", "currency": "USD", "title": "Lunch", "category": "food", "spent_on": "2026-10-05"}
    return body | overrides


async def test_create_then_read_the_month(expenses_client):
    created = await expenses_client.post(BASE, json=lunch())
    assert created.status_code == 201
    row = created.json()
    assert row["amount"] == "14.00" and row["currency"] == "USD" and row["spent_on"] == "2026-10-05"
    month = (await expenses_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["id"] for i in month["items"]] == [row["id"]]
    assert month["totals"] == [
        {"currency": "USD", "total": "14.00", "by_category": [{"category": "food", "total": "14.00"}]}
    ]
    assert month["previous_totals"] == []


async def test_decimal_totals_do_not_drift(expenses_client):
    await expenses_client.post(BASE, json=lunch(amount="0.10"))
    await expenses_client.post(BASE, json=lunch(amount="0.20"))
    month = (await expenses_client.get(BASE, params={"month": "2026-10"})).json()
    assert Decimal(month["totals"][0]["total"]) == Decimal("0.30")


async def test_totals_are_per_currency_and_sorted_by_category_total(expenses_client):
    await expenses_client.post(BASE, json=lunch(amount="5"))
    await expenses_client.post(BASE, json=lunch(amount="20", category="bills"))
    await expenses_client.post(BASE, json=lunch(amount="50000", currency="VND"))
    totals = {t["currency"]: t for t in (await expenses_client.get(BASE, params={"month": "2026-10"})).json()["totals"]}
    assert Decimal(totals["USD"]["total"]) == Decimal("25")
    assert [c["category"] for c in totals["USD"]["by_category"]] == ["bills", "food"]
    assert Decimal(totals["VND"]["total"]) == Decimal("50000")


async def test_month_bounds_and_previous_month(expenses_client):
    await expenses_client.post(BASE, json=lunch(spent_on="2026-09-30", amount="7"))
    await expenses_client.post(BASE, json=lunch(spent_on="2026-10-01"))
    await expenses_client.post(BASE, json=lunch(spent_on="2026-10-31"))
    await expenses_client.post(BASE, json=lunch(spent_on="2026-11-01"))
    october = (await expenses_client.get(BASE, params={"month": "2026-10"})).json()
    assert sorted(i["spent_on"] for i in october["items"]) == ["2026-10-01", "2026-10-31"]
    assert Decimal(october["previous_totals"][0]["total"]) == Decimal("7")


async def test_january_reads_december_of_the_previous_year(expenses_client):
    await expenses_client.post(BASE, json=lunch(spent_on="2025-12-31"))
    january = (await expenses_client.get(BASE, params={"month": "2026-01"})).json()
    assert january["items"] == [] and january["previous_totals"][0]["currency"] == "USD"


async def test_items_are_newest_day_first(expenses_client):
    for day in ["2026-10-02", "2026-10-09", "2026-10-05"]:
        await expenses_client.post(BASE, json=lunch(spent_on=day))
    month = (await expenses_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["spent_on"] for i in month["items"]] == ["2026-10-09", "2026-10-05", "2026-10-02"]


@pytest.mark.parametrize(
    "bad",
    [
        {"amount": "0"},
        {"amount": "-3"},
        {"amount": "1.234"},
        {"amount": "1234567890123"},
        {"currency": "usd"},
        {"currency": "US"},
        {"title": ""},
        {"title": "x" * 121},
        {"category": "rent"},
        {"spent_on": "2026-13-01"},
    ],
)
async def test_create_rejects_invalid_fields(expenses_client, bad):
    assert (await expenses_client.post(BASE, json=lunch(**bad))).status_code == 422


@pytest.mark.parametrize("month", ["2026-1", "2026-13", "26-10", "october"])
async def test_month_must_be_yyyy_mm(expenses_client, month):
    assert (await expenses_client.get(BASE, params={"month": month})).status_code == 422


async def test_patch_changes_only_given_fields(expenses_client):
    row = (await expenses_client.post(BASE, json=lunch())).json()
    patched = await expenses_client.patch(f"{BASE}/{row['id']}", json={"amount": "16.50", "spent_on": "2026-10-04"})
    assert patched.status_code == 200
    assert patched.json() | {} == row | {"amount": "16.50", "spent_on": "2026-10-04"}


async def test_patch_unknown_or_malformed_is_404(expenses_client):
    assert (await expenses_client.patch(f"{BASE}/{'0' * 24}", json={"title": "x"})).status_code == 404
    assert (await expenses_client.patch(f"{BASE}/nope", json={"title": "x"})).status_code == 404


async def test_delete_then_restore_keeps_the_id(expenses_client):
    row = (await expenses_client.post(BASE, json=lunch())).json()
    deleted = await expenses_client.delete(f"{BASE}/{row['id']}")
    assert deleted.status_code == 200 and deleted.json()["id"] == row["id"]
    assert (await expenses_client.delete(f"{BASE}/{row['id']}")).status_code == 404
    restored = await expenses_client.post(f"{BASE}/{row['id']}/restore", json=lunch())
    assert restored.status_code == 200
    assert restored.json()["id"] == row["id"]
    month = (await expenses_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["id"] for i in month["items"]] == [row["id"]]
    assert (await expenses_client.post(f"{BASE}/{row['id']}/restore", json=lunch())).status_code == 404


async def test_delete_returns_the_row_as_edited_so_undo_keeps_the_edit(expenses_client):
    row = (await expenses_client.post(BASE, json=lunch())).json()
    assert (await expenses_client.patch(f"{BASE}/{row['id']}", json={"amount": "20"})).status_code == 200
    gone = (await expenses_client.delete(f"{BASE}/{row['id']}")).json()
    assert gone["amount"] == "20"
    body = {k: gone[k] for k in ("amount", "currency", "title", "category", "spent_on")}
    assert (await expenses_client.post(f"{BASE}/{row['id']}/restore", json=body)).status_code == 200
    month = (await expenses_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["amount"] for i in month["items"]] == ["20"]


def _without_request_id(resp) -> dict:
    body = resp.json()
    body["error"].pop("request_id", None)
    return body


async def test_restore_never_confirms_an_id(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-other")
    mine = (await expenses_client.post(BASE, json=lunch())).json()
    never = await expenses_client.post(f"{BASE}/{'0' * 24}/restore", json=lunch())
    own_live = await expenses_client.post(f"{BASE}/{mine['id']}/restore", json=lunch())
    theirs_live = await expenses_client.post(f"{BASE}/{mine['id']}/restore", json=lunch(), headers=other)
    assert (await expenses_client.delete(f"{BASE}/{mine['id']}")).status_code == 200
    theirs_deleted = await expenses_client.post(f"{BASE}/{mine['id']}/restore", json=lunch(), headers=other)
    for resp in (never, own_live, theirs_live, theirs_deleted):
        assert resp.status_code == 404
        assert _without_request_id(resp) == _without_request_id(never)
    assert never.json()["error"]["code"] == "expenses_not_found"
    # The squat attempt created nothing, and the owner's Undo still works.
    assert (await expenses_client.get(BASE, params={"month": "2026-10"}, headers=other)).json()["items"] == []
    back = await expenses_client.post(f"{BASE}/{mine['id']}/restore", json=lunch())
    assert back.status_code == 200 and back.json()["id"] == mine["id"]


async def test_restore_rejects_a_malformed_id(expenses_client):
    assert (await expenses_client.post(f"{BASE}/nope/restore", json=lunch())).status_code == 422


async def test_users_never_see_or_touch_each_others_rows(expenses_client, entitled_user):
    row = (await expenses_client.post(BASE, json=lunch())).json()
    other = await entitled_user("dev-expenses-other")
    seen = (await expenses_client.get(BASE, params={"month": "2026-10"}, headers=other)).json()
    assert (seen["items"], seen["totals"], seen["previous_totals"]) == ([], [], [])
    assert (await expenses_client.patch(f"{BASE}/{row['id']}", json={"title": "x"}, headers=other)).status_code == 404
    assert (await expenses_client.delete(f"{BASE}/{row['id']}", headers=other)).status_code == 404


async def test_install_is_refused_without_premium(expenses_client):
    resp = await expenses_client.post("/v1/store/apps/expenses/install", headers=auth_headers(user_id="dev-free"))
    assert resp.status_code == 403


async def test_routes_require_install(expenses_client):
    resp = await expenses_client.get(BASE, params={"month": "2026-10"}, headers=auth_headers(user_id="dev-nobody"))
    assert resp.status_code == 403


async def test_amount_schema_is_a_string_in_both_directions(expenses_client):
    # The codegen contract: a Decimal left to pydantic is anyOf[number, string] on input,
    # which openapi-generator turns into kotlin.Any (spec §2.1).
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    assert "ExpenseIn-Input" not in schemas and "ExpenseOut-Output" not in schemas
    assert schemas["ExpenseIn"]["properties"]["amount"]["type"] == "string"
    assert schemas["ExpenseOut"]["properties"]["amount"]["type"] == "string"
    assert schemas["CurrencyTotal"]["properties"]["total"]["type"] == "string"


async def test_previous_month_and_range_helpers(expenses_client):
    # Through sys.modules, as apps/todo/tests/test_todo.py does: the loader imports the plugin
    # as superin_apps.expenses.service once the app (the fixture) is up. ledger's calendar helpers moved to period.py
    # (pay-period spec §1.1); under a start day of 1 they are the calendar month's.
    period = sys.modules["superin_apps.expenses.service.period"]
    assert period.previous_month("2026-01") == "2025-12"
    assert period.previous_month("2026-10") == "2026-09"
    assert period.period_range("2026-12", 1) == (date(2026, 12, 1), date(2027, 1, 1))
    assert period.period_of(date(2026, 3, 9), 1) == "2026-03"
