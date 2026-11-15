import importlib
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
TODAY = date(2026, 10, 22)


def goals():
    # Nothing imports goals.py until Task 2's endpoints do, so the loader has not put it in sys.modules yet: import it
    # by name (the fixture has loaded the app, which is what creates the package).
    return importlib.import_module("superin_apps.expenses.service.goals")


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def accounts():
    return sys.modules["superin_apps.expenses.service.accounts"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def put(amount: str, day: date = date(2026, 10, 1), note: str | None = None):
    """One contribution, as the stored list and GoalIn hold it."""
    return models().Contribution(amount=Decimal(amount), date=day, note=note)


def stub(name="Tết", target="10000000", moves=(), account_id=None, currency="VND", due=None, created=1):
    """A goal as the pure functions read it."""
    return SimpleNamespace(
        id=f"{created:024d}",
        name=name,
        emoji=None,
        currency=currency,
        target=Decimal(target),
        due=due,
        account_id=account_id,
        contributions=[put(a) for a in moves],
        created_at=datetime(2026, 10, created, tzinfo=UTC),
    )


def acct(id_="a" * 24, kind="asset", currency="VND", balance="3000000", name="VCB"):
    """An account as resolve_account and progress read it."""
    return SimpleNamespace(id=id_, name=name, kind=kind, currency=currency, balance=Decimal(balance))


async def test_progress_is_the_linked_accounts_balance_else_the_sum_of_contributions(expenses_client):
    g = goals()
    vcb = acct()
    unlinked = stub(moves=("2000000", "-500000"))
    linked = stub(moves=("2000000",), account_id="a" * 24)
    assert g.progress(unlinked, g.resolve_account(unlinked, [vcb]), Decimal(0)) == Decimal(1500000)
    assert g.progress(linked, g.resolve_account(linked, [vcb]), Decimal(0)) == Decimal(3000000)
    out = g.to_goal_out(linked, [vcb], TODAY, {}, 1)
    assert (out.account_id, out.account_name, out.progress) == ("a" * 24, "VCB", Decimal(3000000))


async def test_an_account_gone_turned_debt_or_in_another_currency_reads_as_unlinked(expenses_client):
    g = goals()
    linked = stub(moves=("700000",), account_id="a" * 24)
    for held in ([], [acct(kind="debt")], [acct(currency="USD")], [acct(id_="b" * 24)]):
        assert g.resolve_account(linked, held) is None
        out = g.to_goal_out(linked, held, TODAY, {}, 1)
        assert (out.account_id, out.account_name, out.progress) == (None, None, Decimal(700000))


async def test_the_ratio_is_clamped_floored_to_four_places_and_reached_flips_both_ways(expenses_client):
    g = goals()
    assert str(g.ratio(Decimal(1), Decimal(3))) == "0.3333"
    assert str(g.ratio(Decimal(2), Decimal(3))) == "0.6666"
    assert str(g.ratio(Decimal(5), Decimal(4))) == "1.0000"
    assert g.ratio(Decimal(-5), Decimal(4)) == Decimal(0)
    vcb = acct(balance="10000000")
    linked = stub(account_id="a" * 24)
    out = g.to_goal_out(linked, [vcb], TODAY, {}, 1)
    assert (out.reached, str(out.ratio), out.pace, out.overdue_months) == (True, "1.0000", None, None)
    # A reached goal whose progress drops goes back to the open ones (spec "Settled").
    vcb.balance = Decimal("9999999")
    out = g.to_goal_out(linked, [vcb], TODAY, {}, 1)
    assert (out.reached, str(out.ratio)) == (False, "0.9999")


async def test_the_pace_counts_this_month_and_rounds_up_to_a_whole_unit(expenses_client):
    g = goals()
    # October to February is five months, this one counted: (10,000,000 - 3,330,000) / 5 (spec §4.2's example).
    p = g.pace(Decimal("10000000"), Decimal("3330000"), date(2027, 2, 6), TODAY, 1)
    assert (p.months_left, str(p.per_month)) == (5, "1334000")
    # USD rounds up to whole dollars.
    assert g.pace(Decimal("1000"), Decimal("0"), date(2027, 1, 31), TODAY, 1).per_month == Decimal(250)
    assert str(g.pace(Decimal("1000.50"), Decimal("0.25"), date(2027, 1, 31), TODAY, 1).per_month) == "251"
    # Due today: one month left, the whole gap.
    p = g.pace(Decimal("900"), Decimal("100"), TODAY, TODAY, 1)
    assert (p.months_left, p.per_month) == (1, Decimal(800))
    # No pace without a date, once reached, or once overdue.
    assert g.pace(Decimal("900"), Decimal("100"), None, TODAY, 1) is None
    assert g.pace(Decimal("900"), Decimal("900"), date(2027, 2, 6), TODAY, 1) is None
    assert g.pace(Decimal("900"), Decimal("100"), TODAY - timedelta(days=1), TODAY, 1) is None


async def test_an_unreached_goal_past_its_date_is_at_least_a_month_overdue(expenses_client):
    g = goals()
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 10, 21), TODAY, 1) == 1
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 8, 31), TODAY, 1) == 2
    assert g.overdue_months(Decimal(5), Decimal(0), date(2025, 10, 22), TODAY, 1) == 12
    assert g.overdue_months(Decimal(5), Decimal(0), TODAY, TODAY, 1) is None
    assert g.overdue_months(Decimal(5), Decimal(5), date(2026, 8, 31), TODAY, 1) is None
    assert g.overdue_months(Decimal(5), Decimal(0), None, TODAY, 1) is None


async def test_the_pace_and_overdue_count_the_users_months(expenses_client):
    g = goals()
    seen = date(2026, 11, 20)
    # Under start day 15 the 20th of November is in November's month, which runs to 14 December.
    assert g.pace(Decimal(100), Decimal(0), date(2026, 12, 14), seen, 15).months_left == 1
    assert g.pace(Decimal(100), Decimal(0), date(2026, 12, 15), seen, 15).months_left == 2
    # Due in October's month (14 Oct), seen in November's (15 Nov): 2, where calendar months give 1.
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 10, 14), date(2026, 11, 15), 15) == 2
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 11, 14), seen, 15) == 1


async def test_open_goals_come_soonest_due_first_then_reached_ones_newest_first(expenses_client):
    full = ("10000000",)
    rows = [
        stub("A", created=1),
        stub("B", created=2, due=date(2027, 2, 6)),
        stub("C", created=3, moves=full),
        stub("D", created=4, due=date(2026, 12, 1)),
        stub("E", created=5, moves=full),
        stub("F", created=6),
        # Reached through its account's balance.
        stub("G", created=7, account_id="a" * 24),
    ]
    held = [acct(balance="20000000")]
    assert [r.name for r in goals().order_goals(rows, held, {})] == ["D", "B", "A", "F", "G", "E", "C"]
    # Without the account, G reads unlinked and empty: open and undated, newest of the undated, so still after F.
    assert [r.name for r in goals().order_goals(rows, [], {})] == ["D", "B", "A", "F", "G", "E", "C"]


async def test_a_funds_spending_comes_off_its_contributions_but_never_off_a_linked_balance(expenses_client):
    g = goals()
    vcb = acct()
    unlinked = stub(moves=("2000000",))
    linked = stub(moves=("2000000",), account_id="a" * 24, created=2)
    dated = stub(moves=("2000000",), due=date(2027, 2, 6), created=3)
    sums = {
        (unlinked.id, "VND"): Decimal(2500000),
        # Another currency's spending is never this goal's (ruling 5).
        (unlinked.id, "USD"): Decimal(7),
        (linked.id, "VND"): Decimal(1000),
        (dated.id, "VND"): Decimal(2500000),
    }
    out = g.to_goal_out(unlinked, [vcb], TODAY, sums, 1)
    # Σ contributions less what it paid for, and below 0 is allowed; the bar then reads empty.
    assert (out.spent, out.progress, str(out.ratio), out.reached) == (
        Decimal(2500000),
        Decimal(-500000),
        "0.0000",
        False,
    )
    # A dated one saves the whole gap: 10,500,000 over October to February.
    assert g.to_goal_out(dated, [vcb], TODAY, sums, 1).pace.per_month == Decimal(2100000)
    # Linked: the account's balance, which the user updates by hand; what it paid for is reported, not taken off.
    out = g.to_goal_out(linked, [vcb], TODAY, sums, 1)
    assert (out.spent, out.progress) == (Decimal(1000), Decimal(3000000))
    assert g.to_goal_out(stub(created=4), [], TODAY, sums, 1).spent == Decimal(0)
    # Order follows the progress after spending: 2,000,000 put in and 2,500,000 spent is not reached at 1,000,000.
    small = stub(target="1000000", moves=("2000000",), created=5)
    spent = {(small.id, "VND"): Decimal(2500000)}
    assert [r.name for r in g.order_goals([small], [], {})] == ["Tết"]
    assert g.to_goal_out(small, [], TODAY, {}, 1).reached is True
    assert g.to_goal_out(small, [], TODAY, spent, 1).reached is False
    # A fund expense turns a reached goal back into an open one, so it is ordered among the open goals.
    other = stub(target="1000000", moves=("1000000",), created=6)
    rows = [small, other]
    assert [r.id for r in g.order_goals(rows, [], {})] == [other.id, small.id]
    assert [r.id for r in g.order_goals(rows, [], spent)] == [small.id, other.id]


async def make_account(c, currency="VND", kind="asset", name="VCB", balance="3000000") -> str:
    row = await accounts().create_account(
        c,
        models().AccountIn(
            name=name,
            emoji=None,
            kind=kind,
            type="bank" if kind == "asset" else "credit_card",
            currency=currency,
            balance=Decimal(balance),
            as_of=utc_today(),
        ),
    )
    return str(row.id)


def goal_in(**overrides):
    fields = {
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": Decimal("10000000"),
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    return models().GoalIn(**(fields | overrides))


async def test_a_goal_stores_its_contributions_in_date_order_plain_and_an_empty_note_as_none(
    expenses_client, expenses_user
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    row = await g.create_goal(
        c,
        goal_in(
            target=Decimal("2E+7"),
            contributions=[
                put("1E+6", t, "  "),
                put("-2E+5", t - timedelta(days=3), "rút"),
                put("5E+5", t - timedelta(days=9)),
            ],
        ),
    )
    assert str(row.target) == "20000000"
    assert [(str(x.amount), x.date, x.note) for x in row.contributions] == [
        ("500000", t - timedelta(days=9), None),
        ("-200000", t - timedelta(days=3), "rút"),
        ("1000000", t, None),
    ]
    assert g.contributed(row) == Decimal(1300000)


async def test_a_goal_never_takes_out_more_than_it_holds_and_dates_every_contribution(expenses_client, expenses_user):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    for body, code in [
        (goal_in(contributions=[put("-1", t)]), "expenses_goal_overdrawn"),
        (goal_in(contributions=[put("500000", t), put("-500001", t - timedelta(days=5))]), "expenses_goal_overdrawn"),
        (goal_in(contributions=[put("1", t + timedelta(days=2))]), "expenses_future_date"),
        (goal_in(contributions=[put("1", date(1999, 12, 31))]), "expenses_date_too_old"),
    ]:
        with pytest.raises(AppError) as e:
            await g.create_goal(c, body)
        assert (e.value.code, e.value.status_code) == (code, 422)
    # Only the final sum counts: a withdrawal dated before a deposit logged later passes.
    ok = await g.create_goal(c, goal_in(contributions=[put("-500000", t - timedelta(days=5)), put("500000", t)]))
    assert g.contributed(ok) == 0
    # A due date may be any day, past or far ahead.
    assert (await g.create_goal(c, goal_in(due=date(2001, 1, 1)))).due == date(2001, 1, 1)


async def test_a_link_must_be_one_of_the_users_asset_accounts_in_the_goals_currency(expenses_client, expenses_user):
    g, c = goals(), ctx(expenses_user)
    vcb = await make_account(c)
    usd = await make_account(c, currency="USD", name="Chase")
    visa = await make_account(c, kind="debt", name="Visa")
    someone_elses = await make_account(ctx("someone-else"))
    for account_id in (usd, visa, someone_elses, "f" * 24):
        with pytest.raises(AppError) as e:
            await g.create_goal(c, goal_in(account_id=account_id))
        assert (e.value.code, e.value.status_code) == ("expenses_goal_account", 422)
    row = await g.create_goal(c, goal_in(account_id=vcb))
    assert g.to_goal_out(row, await accounts().user_accounts(c), TODAY, {}, 1).progress == Decimal(3000000)
    # Two goals may link one account; both read its whole balance.
    assert (await g.create_goal(c, goal_in(name="Laptop", account_id=vcb))).account_id == vcb


async def test_the_goal_past_the_cap_is_refused_and_a_restore_counts(expenses_client, expenses_user, monkeypatch):
    g, c = goals(), ctx(expenses_user)
    monkeypatch.setattr(g, "GOAL_CAP", 2)
    first = await g.create_goal(c, goal_in())
    await g.create_goal(c, goal_in(name="Laptop"))
    with pytest.raises(AppError) as e:
        await g.create_goal(c, goal_in(name="Xe"))
    assert (e.value.code, e.value.status_code) == ("expenses_goal_limit", 409)
    gone = await g.delete_goal(c, str(first.id))
    await g.create_goal(c, goal_in(name="Xe"))
    with pytest.raises(AppError) as e:
        await g.restore_goal(c, str(first.id), gone)
    assert e.value.code == "expenses_goal_limit"
    assert (models().GOAL_CAP, models().CONTRIBUTION_CAP) == (20, 500)


async def test_add_records_one_more_contribution_and_refuses_a_linked_goal_an_overdraw_and_a_full_list(
    expenses_client, expenses_user, monkeypatch
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    monkeypatch.setattr(g, "CONTRIBUTION_CAP", 2)
    row = await g.create_goal(c, goal_in())
    row = await g.add_to_goal(c, row, Decimal("2000000"), t, "lương")
    row = await g.add_to_goal(c, row, Decimal("-500000"), t - timedelta(days=1), None)
    assert [(x.amount, x.note) for x in row.contributions] == [(Decimal(-500000), None), (Decimal(2000000), "lương")]
    with pytest.raises(AppError) as e:
        await g.add_to_goal(c, row, Decimal("1"), t, None)
    assert (e.value.code, e.value.status_code) == ("expenses_contributions_full", 409)
    fresh = await g.create_goal(c, goal_in(name="Laptop"))
    for amount, day, code in [
        ("-1", t, "expenses_goal_overdrawn"),
        ("1", t + timedelta(days=2), "expenses_future_date"),
    ]:
        with pytest.raises(AppError) as e:
            await g.add_to_goal(c, fresh, Decimal(amount), day, None)
        assert (e.value.code, e.value.status_code) == (code, 422)
    linked = await g.create_goal(c, goal_in(name="Nhà", account_id=await make_account(c)))
    with pytest.raises(AppError) as e:
        await g.add_to_goal(c, linked, Decimal("1"), t, None)
    assert (e.value.code, e.value.status_code) == ("expenses_goal_linked", 409)


async def test_a_goal_whose_account_is_gone_reads_unlinked_takes_contributions_and_relinks_on_its_undo(
    expenses_client, expenses_user
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    vcb = await make_account(c)
    row = await g.create_goal(c, goal_in(account_id=vcb, contributions=[put("100000", t)]))
    gone = await accounts().delete_account(c, vcb)
    row = await g.add_to_goal(c, row, Decimal("50000"), t, None)
    out = g.to_goal_out(row, await accounts().user_accounts(c), TODAY, {}, 1)
    assert (out.account_id, out.progress) == (None, Decimal(150000))
    # Deleting the account wrote nothing to the goal, so its Undo relinks it (spec §1.1).
    await accounts().restore_account(c, vcb, gone)
    out = g.to_goal_out(row, await accounts().user_accounts(c), TODAY, {}, 1)
    assert (out.account_id, out.progress) == (vcb, Decimal(3000000))


async def test_an_edit_replaces_the_goal_keeps_its_currency_and_its_contributions_through_a_link(
    expenses_client, expenses_user
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    vcb = await make_account(c)
    row = await g.create_goal(c, goal_in(contributions=[put("100000", t)]))
    linked = await g.edit_goal(
        c,
        str(row.id),
        goal_in(name="Tết 2027", emoji=None, due=date(2027, 2, 6), account_id=vcb, contributions=row.contributions),
    )
    assert (linked.name, linked.emoji, linked.due, linked.account_id, len(linked.contributions)) == (
        "Tết 2027",
        None,
        date(2027, 2, 6),
        vcb,
        1,
    )
    unlinked = await g.edit_goal(c, str(row.id), goal_in(contributions=linked.contributions))
    assert (unlinked.account_id, [x.amount for x in unlinked.contributions]) == (None, [Decimal(100000)])
    assert unlinked.created_at == row.created_at
    with pytest.raises(AppError) as e:
        await g.edit_goal(c, str(row.id), goal_in(currency="USD"))
    assert (e.value.code, e.value.status_code) == ("expenses_goal_currency", 422)
    with pytest.raises(AppError) as e:
        await g.edit_goal(c, "f" * 24, goal_in())
    assert e.value.code == "expenses_not_found"


async def test_goal_storage_is_per_user(expenses_client, expenses_user):
    g = goals()
    row = await g.create_goal(ctx(expenses_user), goal_in())
    assert await g.user_goals(ctx("someone-else")) == []
    with pytest.raises(AppError) as e:
        await g.find_goal(ctx("someone-else"), str(row.id))
    assert e.value.code == "expenses_not_found"


async def test_a_deleted_goal_comes_back_from_its_body_identical(expenses_client, expenses_user):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    row = await g.create_goal(
        c,
        goal_in(
            due=t + timedelta(days=90),
            contributions=[put("100000", t - timedelta(days=3), "lương"), put("-5000", t)],
        ),
    )
    gone = await g.delete_goal(c, str(row.id))
    assert await g.user_goals(c) == []
    back = await g.restore_goal(c, str(row.id), gone)
    assert back.model_dump() == row.model_dump()
    assert [r.model_dump() for r in await g.user_goals(c)] == [row.model_dump()]


async def test_a_restore_whose_account_is_gone_comes_back_unlinked(expenses_client, expenses_user):
    g, c = goals(), ctx(expenses_user)
    vcb = await make_account(c)
    row = await g.create_goal(c, goal_in(account_id=vcb))
    gone = await g.delete_goal(c, str(row.id))
    assert gone.goal.account_id == vcb
    await accounts().delete_account(c, vcb)
    assert (await g.restore_goal(c, str(row.id), gone)).account_id is None


GOALS = "/v1/apps/expenses/goals"
ACCOUNTS = "/v1/apps/expenses/accounts"


def body(**overrides) -> dict:
    fields = {
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    return fields | overrides


def given(amount: str, day: date | None = None, note: str | None = None) -> dict:
    return {"amount": amount, "date": (day or utc_today()).isoformat(), "note": note}


async def create(client, **overrides) -> dict:
    r = await client.post(GOALS, json=body(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


async def open_account(client, headers=None, **overrides) -> dict:
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "3000000",
        "as_of": utc_today().isoformat(),
    }
    r = await client.post(ACCOUNTS, json=account | overrides, headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


def months_to(due: date, today: date) -> int:
    # This month counted: the spec §2 definition, written out independently of goals.month_gap.
    return (due.year - today.year) * 12 + due.month - today.month + 1


async def test_creating_a_fund_answers_the_whole_goal_with_its_derived_figures(expenses_client):
    t = utc_today()
    out = await create(expenses_client, name="  Tết  ", contributions=[given("1000000", t, "lương")])
    assert out == {
        "id": out["id"],
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "account_name": None,
        "contributions": [{"amount": "1000000", "date": t.isoformat(), "note": "lương"}],
        "progress": "1000000",
        "ratio": "0.1000",
        "reached": False,
        "pace": None,
        "overdue_months": None,
        "spent": "0",
    }
    due = date(t.year + 1, 12, 31)
    dated = await create(expenses_client, name="Laptop", due=due.isoformat(), contributions=[given("1000000", t)])
    page = (await expenses_client.get(GOALS, params={"today": t.isoformat()})).json()
    months = months_to(due, t)
    assert [g["name"] for g in page["goals"]] == ["Laptop", "Tết"]
    assert page["goals"][0]["pace"] == {"per_month": str(-(-9000000 // months)), "months_left": months}
    assert page["goals"][0]["id"] == dated["id"]


async def test_the_funds_read_lists_open_goals_by_due_date_then_reached_ones_and_every_asset_account(
    expenses_client,
):
    t = utc_today()
    vcb = await open_account(expenses_client)
    chase = await open_account(expenses_client, name="Chase", currency="USD", balance="10")
    await open_account(expenses_client, name="Visa", kind="debt", type="credit_card")
    undated = await create(expenses_client, name="Laptop")
    late = await create(expenses_client, name="Xe", due=(t - timedelta(days=70)).isoformat())
    soon = await create(expenses_client, name="Tết", due=(t + timedelta(days=100)).isoformat())
    done = await create(expenses_client, name="Nhà", target="3000000", account_id=vcb["id"])
    page = (await expenses_client.get(GOALS, params={"today": t.isoformat()})).json()
    assert [g["id"] for g in page["goals"]] == [late["id"], soon["id"], undated["id"], done["id"]]
    assert page["goals"][0]["overdue_months"] >= 2 and page["goals"][0]["pace"] is None
    linked = page["goals"][3]
    assert (linked["account_id"], linked["account_name"], linked["progress"], linked["reached"]) == (
        vcb["id"],
        "VCB",
        "3000000",
        True,
    )
    assert [a["id"] for a in page["accounts"]] == [vcb["id"], chase["id"]]


async def test_a_today_more_than_a_day_off_is_refused(expenses_client):
    far = (utc_today() + timedelta(days=3)).isoformat()
    r = await expenses_client.get(GOALS, params={"today": far})
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_bad_day"
    assert (await expenses_client.get(GOALS)).json() == {"goals": [], "accounts": []}


async def test_a_put_replaces_the_whole_goal_and_keeps_its_currency(expenses_client):
    t = utc_today()
    g = await create(expenses_client)
    url = f"{GOALS}/{g['id']}"
    moves = [given("500000", t), given("-200000", t - timedelta(days=4), "rút")]
    r = await expenses_client.put(url, json=body(name="Tết 2027", target="2E+7", contributions=moves))
    assert r.status_code == 200, r.text
    out = r.json()
    assert (out["id"], out["name"], out["target"], out["progress"]) == (g["id"], "Tết 2027", "20000000", "300000")
    assert [c["amount"] for c in out["contributions"]] == ["-200000", "500000"]
    for overrides, code in [
        ({"currency": "USD"}, "expenses_goal_currency"),
        ({"contributions": [given("-1")]}, "expenses_goal_overdrawn"),
        ({"account_id": "f" * 24}, "expenses_goal_account"),
        ({"contributions": [given("1", t + timedelta(days=2))]}, "expenses_future_date"),
    ]:
        r = await expenses_client.put(url, json=body(**overrides))
        assert r.status_code == 422 and r.json()["error"]["code"] == code, overrides


async def test_add_records_money_in_and_out_and_refuses_a_linked_fund(expenses_client):
    t = utc_today()
    g = await create(expenses_client)
    url = f"{GOALS}/{g['id']}/add"
    r = await expenses_client.post(url, json=given("2000000", t, "lương"))
    assert r.status_code == 200, r.text
    r = await expenses_client.post(url, json=given("-500000", t))
    assert (r.json()["progress"], r.json()["ratio"]) == ("1500000", "0.1500")
    for amount, day, code in [
        ("-1500001", t, "expenses_goal_overdrawn"),
        ("1", t + timedelta(days=2), "expenses_future_date"),
    ]:
        r = await expenses_client.post(url, json=given(amount, day))
        assert r.status_code == 422 and r.json()["error"]["code"] == code, amount
    assert (await expenses_client.post(url, json=given("0"))).status_code == 422
    linked = await create(expenses_client, name="Nhà", account_id=(await open_account(expenses_client))["id"])
    r = await expenses_client.post(f"{GOALS}/{linked['id']}/add", json=given("1"))
    assert r.status_code == 409 and r.json()["error"]["code"] == "expenses_goal_linked"


async def test_the_goal_cap_and_the_contribution_cap_answer_409(expenses_client, monkeypatch):
    monkeypatch.setattr(goals(), "GOAL_CAP", 1)
    monkeypatch.setattr(goals(), "CONTRIBUTION_CAP", 1)
    g = await create(expenses_client)
    r = await expenses_client.post(GOALS, json=body(name="Laptop"))
    assert r.status_code == 409 and r.json()["error"]["code"] == "expenses_goal_limit"
    url = f"{GOALS}/{g['id']}/add"
    assert (await expenses_client.post(url, json=given("1"))).status_code == 200
    full = await expenses_client.post(url, json=given("1"))
    assert full.status_code == 409 and full.json()["error"]["code"] == "expenses_contributions_full"


@pytest.mark.parametrize(
    "overrides",
    [
        {"name": " "},
        {"name": "x" * 41},
        {"emoji": " "},
        {"emoji": "x" * 17},
        {"currency": "vnd"},
        {"target": "0"},
        {"target": "-5"},
        {"target": "1.234"},
        {"due": "2026-13-01"},
        {"account_id": "nope"},
        {"contributions": [{"amount": "0", "date": "2026-10-01", "note": None}]},
        {"contributions": [{"amount": "1.234", "date": "2026-10-01", "note": None}]},
        {"contributions": [{"amount": "1", "date": "2026-10-01", "note": "x" * 101}]},
        {"contributions": [{"amount": "1", "date": "2026-10-01"}]},
        {"contributions": [{"amount": "1", "date": "2026-10-01", "note": None}] * 501},
    ],
)
async def test_the_goal_body_is_checked(expenses_client, overrides):
    assert (await expenses_client.post(GOALS, json=body(**overrides))).status_code == 422


async def test_every_goal_field_is_required_the_nullable_ones_too(expenses_client):
    for key in body():
        r = await expenses_client.post(GOALS, json={k: v for k, v in body().items() if k != key})
        assert r.status_code == 422, key
    g = await create(expenses_client)
    for key in ("amount", "date", "note"):
        r = await expenses_client.post(f"{GOALS}/{g['id']}/add", json={k: v for k, v in given("1").items() if k != key})
        assert r.status_code == 422, key


async def test_delete_hands_back_the_goal_and_restore_brings_it_back_once(expenses_client):
    g = await create(expenses_client, contributions=[given("1000000")])
    r = await expenses_client.delete(f"{GOALS}/{g['id']}")
    assert r.status_code == 200
    gone = r.json()
    assert set(gone) == {"id", "goal", "created_at"} and gone["id"] == g["id"] and gone["goal"] == g
    assert (await expenses_client.get(GOALS)).json()["goals"] == []
    back = await expenses_client.post(f"{GOALS}/{g['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == g
    assert [x["id"] for x in (await expenses_client.get(GOALS)).json()["goals"]] == [g["id"]]
    again = await expenses_client.post(f"{GOALS}/{g['id']}/restore", json=gone)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_a_goal_restore_takes_only_what_this_user_deleted_and_refuses_a_tampered_body_without_spending_the_undo(
    expenses_client, entitled_user
):
    other = await entitled_user("dev-expenses-2")
    g = await create(expenses_client)
    gone = (await expenses_client.delete(f"{GOALS}/{g['id']}")).json()
    url = f"{GOALS}/{g['id']}/restore"
    assert (await expenses_client.post(url, json=gone, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{GOALS}/{'f' * 24}/restore", json=gone)).status_code == 404
    for tampered in ({"name": ""}, {"target": "0"}):
        r = await expenses_client.post(url, json=gone | {"goal": gone["goal"] | tampered})
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found", tampered
    over = gone | {"goal": gone["goal"] | {"contributions": [given("-1")]}}
    r = await expenses_client.post(url, json=over)
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_goal_overdrawn"
    # The refused bodies spent nothing: the real Undo still works.
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_a_restore_whose_body_id_is_not_the_path_id_is_not_found_and_spends_nothing(expenses_client):
    g = await create(expenses_client)
    gone = (await expenses_client.delete(f"{GOALS}/{g['id']}")).json()
    url = f"{GOALS}/{g['id']}/restore"
    r = await expenses_client.post(url, json=gone | {"id": "f" * 24})
    assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    r = await expenses_client.post(url, json=gone | {"goal": gone["goal"] | {"id": "f" * 24}})
    assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_a_put_that_would_overdraw_is_refused_and_changes_nothing(expenses_client):
    g = await create(expenses_client, contributions=[given("1000")])
    r = await expenses_client.put(f"{GOALS}/{g['id']}", json=body(contributions=[given("1000"), given("-1001")]))
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_goal_overdrawn"
    assert (await expenses_client.get(GOALS)).json()["goals"][0]["progress"] == "1000"


async def test_a_restored_goal_keeps_its_place(expenses_client, expenses_user):
    first = await create(expenses_client, name="Laptop")
    second = await create(expenses_client, name="Xe")
    gone = (await expenses_client.delete(f"{GOALS}/{first['id']}")).json()
    assert (await expenses_client.post(f"{GOALS}/{first['id']}/restore", json=gone)).status_code == 200
    # created_at came back with it: undated ties list oldest first.
    listed = (await expenses_client.get(GOALS)).json()["goals"]
    assert [x["id"] for x in listed] == [first["id"], second["id"]]
    row = await goals().find_goal(ctx(expenses_user), first["id"])
    assert row.created_at == datetime.fromisoformat(gone["created_at"])


async def test_goals_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    g = await create(expenses_client)
    assert (await expenses_client.get(GOALS, headers=other)).json() == {"goals": [], "accounts": []}
    url = f"{GOALS}/{g['id']}"
    for r in [
        await expenses_client.put(url, json=body(), headers=other),
        await expenses_client.post(f"{url}/add", json=given("1"), headers=other),
        await expenses_client.delete(url, headers=other),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    # Another user's account is no link either.
    theirs = await open_account(expenses_client, headers=other)
    r = await expenses_client.put(url, json=body(account_id=theirs["id"]))
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_goal_account"


async def test_an_unknown_goal_id_is_not_found_and_a_malformed_one_is_refused(expenses_client):
    unknown = f"{GOALS}/{'a' * 24}"
    for r in [
        await expenses_client.put(unknown, json=body()),
        await expenses_client.post(f"{unknown}/add", json=given("1")),
        await expenses_client.delete(unknown),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.delete(f"{GOALS}/nope")).status_code == 422


async def test_deleting_the_linked_account_unlinks_the_fund_and_its_undo_relinks_it(expenses_client):
    vcb = await open_account(expenses_client)
    g = await create(expenses_client, account_id=vcb["id"], contributions=[given("100000")])
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{vcb['id']}")).json()
    unlinked = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (unlinked["id"], unlinked["account_id"], unlinked["progress"]) == (g["id"], None, "100000")
    assert (await expenses_client.post(f"{ACCOUNTS}/{vcb['id']}/restore", json=gone)).status_code == 200
    relinked = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (relinked["account_id"], relinked["progress"]) == (vcb["id"], "3000000")


async def test_erasure_wipes_the_goals(expenses_client, expenses_user):
    await create(expenses_client)
    names = discover_app_collections(Path(__file__).resolve().parents[2])
    assert "expenses.goals" in names
    removed = await delete_declared_plugin_data(expenses_user, User.get_motor_collection().database, names)
    assert removed["expenses.goals"] == 1
    assert (await expenses_client.get(GOALS)).json()["goals"] == []


async def test_the_goal_models_keep_one_schema_each_and_require_every_field(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"GoalIn", "AddIn", "GoalOut", "GoalPace", "Contribution", "GoalDeleted", "GoalsOut"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    every = {"name", "emoji", "currency", "target", "due", "account_id", "contributions"}
    derived = {"id", "account_name", "progress", "ratio", "reached", "pace", "overdue_months", "spent"}
    assert set(schemas["GoalIn"]["required"]) == every
    assert set(schemas["GoalOut"]["required"]) == every | derived
    assert set(schemas["AddIn"]["required"]) == {"amount", "date", "note"}
    assert set(schemas["Contribution"]["required"]) == {"amount", "date", "note"}
    assert set(schemas["GoalPace"]["required"]) == {"per_month", "months_left"}
    assert set(schemas["GoalDeleted"]["required"]) == {"id", "goal", "created_at"}
    assert set(schemas["GoalsOut"]["required"]) == {"goals", "accounts"}
    assert schemas["GoalIn"]["properties"]["target"]["type"] == "string"
    assert schemas["Contribution"]["properties"]["amount"]["type"] == "string"


async def test_the_rest_create_still_takes_a_second_fund_with_the_same_name(expenses_client):
    first = await create(expenses_client, name="Tết")
    second = await create(expenses_client, name="Tết")
    assert first["id"] != second["id"]
