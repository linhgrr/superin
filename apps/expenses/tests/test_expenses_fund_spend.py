"""Spending from a fund (spec §1.2, §2, §4.5; plan 2): the expense's `fund`, the budget that leaves it out, and the
goal that counts it."""

import sys
from datetime import UTC, datetime
from decimal import Decimal

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"
EXPENSES = "/v1/apps/expenses/expenses"
GOALS = "/v1/apps/expenses/goals"
ACCOUNTS = "/v1/apps/expenses/accounts"


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def spend(**overrides) -> dict:
    """The Tết shopping, as a client posts it; `fund` only when the test names one."""
    body = {"amount": "1500000", "currency": "VND", "title": "Đồ Tết", "category": "shopping", "spent_on": "2026-10-05"}
    return body | overrides


async def fund(client, name: str = "Tết", currency: str = "VND", headers=None, **overrides) -> dict:
    body = {
        "name": name,
        "emoji": "🧧",
        "currency": currency,
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    r = await client.post(GOALS, json=body | overrides, headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


async def log(client, **overrides) -> dict:
    r = await client.post(EXPENSES, json=spend(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


def refused(r) -> bool:
    return r.status_code == 422 and r.json()["error"]["code"] == "expenses_bad_fund"


async def test_an_expense_is_paid_from_one_of_the_users_funds_in_its_currency(expenses_client, entitled_user):
    tet = await fund(expenses_client)
    trip = await fund(expenses_client, name="Trip", currency="USD")
    other = await entitled_user("dev-expenses-2")
    theirs = await fund(expenses_client, headers=other)
    row = await log(expenses_client, fund=tet["id"])
    assert (row["fund"], row["fund_name"]) == (tet["id"], "Tết")
    # Another currency's fund, another user's, and one that never was: none can pay for it.
    for wrong in (trip["id"], theirs["id"], "f" * 24):
        assert refused(await expenses_client.post(EXPENSES, json=spend(fund=wrong))), wrong
    assert (await expenses_client.post(EXPENSES, json=spend(fund="nope"))).status_code == 422
    # A build from before funds sends no `fund`: the expense is no fund's.
    plain = await log(expenses_client)
    assert (plain["fund"], plain["fund_name"]) == (None, None)


async def test_an_edit_that_omits_fund_keeps_it_and_an_explicit_null_clears_it(expenses_client):
    tet = await fund(expenses_client)
    row = await log(expenses_client, fund=tet["id"])
    url = f"{EXPENSES}/{row['id']}"
    # What a build from before funds sends: no `fund`, so the fund stays (spec §1.2).
    kept = (await expenses_client.patch(url, json={"title": "Bánh chưng"})).json()
    assert (kept["title"], kept["fund"]) == ("Bánh chưng", tet["id"])
    # Every other field's null means "leave it alone"; fund's clears it.
    cleared = (await expenses_client.patch(url, json={"title": None, "fund": None})).json()
    assert (cleared["title"], cleared["fund"], cleared["fund_name"]) == ("Bánh chưng", None, None)
    back = (await expenses_client.patch(url, json={"fund": tet["id"]})).json()
    assert (back["fund"], back["fund_name"]) == (tet["id"], "Tết")


async def test_an_edit_checks_a_new_fund_or_a_new_currency_but_never_a_fund_it_already_had(expenses_client):
    tet = await fund(expenses_client)
    trip = await fund(expenses_client, name="Trip", currency="USD")
    row = await log(expenses_client, fund=tet["id"])
    url = f"{EXPENSES}/{row['id']}"
    assert refused(await expenses_client.patch(url, json={"fund": trip["id"]}))
    # Into USD with the VND fund kept: refused, and nothing changed. With the USD fund: fine.
    assert refused(await expenses_client.patch(url, json={"currency": "USD", "amount": "60"}))
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [(i["currency"], i["fund"]) for i in month["items"]] == [("VND", tet["id"])]
    moved = (await expenses_client.patch(url, json={"currency": "USD", "amount": "60", "fund": trip["id"]})).json()
    assert (moved["currency"], moved["fund"]) == ("USD", trip["id"])
    # Its goal deleted, the expense stays editable: a fund it already had is not checked again (ruling 3).
    assert (await expenses_client.delete(f"{GOALS}/{trip['id']}")).status_code == 200
    edited = await expenses_client.patch(url, json={"title": "Vé", "fund": trip["id"]})
    assert edited.status_code == 200 and (edited.json()["fund"], edited.json()["fund_name"]) == (trip["id"], None)
    # ...but it cannot be carried into another currency.
    assert refused(await expenses_client.patch(url, json={"currency": "VND", "amount": "1500000"}))
    assert (await expenses_client.patch(f"{EXPENSES}/{'a' * 24}", json={"fund": None})).status_code == 404


async def test_a_restore_brings_the_fund_back_even_once_its_goal_is_gone(expenses_client):
    tet = await fund(expenses_client)
    row = await log(expenses_client, fund=tet["id"])
    url = f"{EXPENSES}/{row['id']}"
    gone = (await expenses_client.delete(url)).json()
    assert (gone["fund"], gone["fund_name"]) == (tet["id"], "Tết")
    back = (await expenses_client.post(f"{url}/restore", json=gone)).json()
    assert (back["fund"], back["fund_name"]) == (tet["id"], "Tết")
    # Deleted again, then its goal too: the Undo still brings the fund back, so the expense stays out of the budget.
    gone = (await expenses_client.delete(url)).json()
    assert (await expenses_client.delete(f"{GOALS}/{tet['id']}")).status_code == 200
    back = (await expenses_client.post(f"{url}/restore", json=gone)).json()
    assert (back["fund"], back["fund_name"]) == (tet["id"], None)
    # An older build restores from a body with no `fund`: the expense comes back without one (spec §1.2).
    gone = (await expenses_client.delete(url)).json()
    old = {k: gone[k] for k in ("amount", "currency", "title", "category", "spent_on")}
    assert (await expenses_client.post(f"{url}/restore", json=old)).json()["fund"] is None


async def test_the_month_lists_the_users_funds_and_names_each_expenses_fund(expenses_client):
    tet = await fund(expenses_client)
    trip = await fund(expenses_client, name="Trip", currency="USD", emoji=None)
    await log(expenses_client, fund=tet["id"])
    await log(expenses_client, title="Phở", amount="50000", category="food")
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert month["funds"] == [
        {"id": tet["id"], "name": "Tết", "emoji": "🧧", "currency": "VND"},
        {"id": trip["id"], "name": "Trip", "emoji": None, "currency": "USD"},
    ]
    named = {i["title"]: (i["fund"], i["fund_name"]) for i in month["items"]}
    assert named == {"Đồ Tết": (tet["id"], "Tết"), "Phở": (None, None)}
    # Its goal deleted, the expense keeps its fund and loses only the name: the clients say "from a fund".
    assert (await expenses_client.delete(f"{GOALS}/{tet['id']}")).status_code == 200
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [f["id"] for f in month["funds"]] == [trip["id"]]
    named = {i["title"]: (i["fund"], i["fund_name"]) for i in month["items"]}
    assert named == {"Đồ Tết": (tet["id"], None), "Phở": (None, None)}


async def test_the_expense_models_publish_fund_as_always_sent_and_keep_one_schema_each(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"ExpenseIn", "ExpenseUpdate", "ExpenseOut", "ExpenseMonth", "FundOption"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    # Required in the published schema, so the generated clients always send it, a null included (ruling 1); the
    # model still defaults it, which test_an_edit_that_omits_fund_keeps_it_and_an_explicit_null_clears_it covers.
    assert set(schemas["ExpenseIn"]["required"]) == {"amount", "currency", "title", "category", "spent_on", "fund"}
    assert schemas["ExpenseUpdate"]["required"] == ["fund"]
    assert {"fund", "fund_name"} <= set(schemas["ExpenseOut"]["properties"])
    assert "funds" in schemas["ExpenseMonth"]["properties"]
    assert set(schemas["FundOption"]["required"]) == {"id", "name", "emoji", "currency"}


async def test_the_budget_leaves_fund_expenses_out_while_the_month_total_keeps_them(expenses_client, expenses_user):
    tet = await fund(expenses_client)
    await budgets().write_limits(ctx(expenses_user), "VND", "2026-09", {"shopping": Decimal(1000000)})
    # September: the Tết shopping, from the fund, and 200,000 of everyday shopping.
    await log(expenses_client, fund=tet["id"], spent_on="2026-09-10")
    await log(expenses_client, title="Áo", amount="200000", spent_on="2026-09-12")
    september = (await expenses_client.get(EXPENSES, params={"month": "2026-09"})).json()
    # The month total and the category list keep it (spec §4.5).
    assert september["totals"] == [
        {"currency": "VND", "total": "1700000", "by_category": [{"category": "shopping", "total": "1700000"}]}
    ]
    vnd = september["budgets"][0]
    assert (vnd["active"], vnd["total_spent"], vnd["remaining"]) == (True, "200000", "800000")
    assert next(r for r in vnd["rows"] if r["category"] == "shopping")["spent"] == "200000"
    # August had no spending: no hint for any row.
    assert vnd["previous_spent"] == {}
    # October's budget is off: last month's suggestion and the editor's "Spent … in September" hint are budget figures
    # too (ruling 6), while October's comparison with September is the month's total.
    await budgets().write_limits(ctx(expenses_user), "VND", "2026-10", None)
    october = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    vnd = next(b for b in october["budgets"] if b["currency"] == "VND")
    assert (vnd["active"], vnd["suggested"]["shopping"]) == (False, "200000")
    assert vnd["previous_spent"] == {"shopping": "200000"}
    assert october["previous_totals"][0]["total"] == "1700000"


async def test_a_deleted_goals_expenses_stay_out_of_the_budget(expenses_client, expenses_user):
    tet = await fund(expenses_client)
    await budgets().write_limits(ctx(expenses_user), "VND", "2026-09", {"shopping": Decimal(1000000)})
    await log(expenses_client, fund=tet["id"], spent_on="2026-09-10")
    assert (await expenses_client.delete(f"{GOALS}/{tet['id']}")).status_code == 200
    september = (await expenses_client.get(EXPENSES, params={"month": "2026-09"})).json()
    # February's budget history never changes when its fund goes (spec §1.2): here, September's.
    assert (september["budgets"][0]["total_spent"], september["totals"][0]["total"]) == ("0", "1500000")


def contribution(amount: str) -> dict:
    return {"amount": amount, "date": utc_today().isoformat(), "note": None}


GOAL_FIELDS = ("name", "emoji", "currency", "target", "due", "account_id", "contributions")


async def test_a_funds_progress_is_what_went_in_less_what_it_paid_for(expenses_client):
    tet = await fund(expenses_client, contributions=[contribution("2000000")])
    await log(expenses_client, fund=tet["id"])
    goal = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (goal["progress"], goal["spent"], goal["ratio"]) == ("500000", "1500000", "0.0500")
    second = await log(expenses_client, fund=tet["id"], amount="1000000", title="Mứt")
    goal = (await expenses_client.get(GOALS)).json()["goals"][0]
    # Spending is never checked against what the fund holds (spec §1.1): below 0 is allowed.
    assert (goal["progress"], goal["spent"], goal["ratio"]) == ("-500000", "2500000", "0.0000")
    # Derived, not mirrored (Q16): deleting the expense needs no sync, and neither does its Undo.
    gone = (await expenses_client.delete(f"{EXPENSES}/{second['id']}")).json()
    assert (await expenses_client.get(GOALS)).json()["goals"][0]["progress"] == "500000"
    assert (await expenses_client.post(f"{EXPENSES}/{second['id']}/restore", json=gone)).status_code == 200
    assert (await expenses_client.get(GOALS)).json()["goals"][0]["progress"] == "-500000"
    # A write's answer counts it too.
    put = await expenses_client.put(f"{GOALS}/{tet['id']}", json={k: tet[k] for k in GOAL_FIELDS})
    assert (put.json()["spent"], put.json()["progress"]) == ("2500000", "-500000")


async def test_a_linked_fund_reads_its_balance_and_still_says_what_it_paid_for(expenses_client):
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "3000000",
        "as_of": utc_today().isoformat(),
    }
    vcb = (await expenses_client.post(ACCOUNTS, json=account)).json()
    tet = await fund(expenses_client, account_id=vcb["id"])
    await log(expenses_client, fund=tet["id"])
    goal = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (goal["account_id"], goal["progress"], goal["spent"]) == (vcb["id"], "3000000", "1500000")
