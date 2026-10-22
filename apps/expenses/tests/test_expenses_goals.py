import importlib
import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from types import SimpleNamespace

import pytest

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
    assert g.progress(unlinked, g.resolve_account(unlinked, [vcb])) == Decimal(1500000)
    assert g.progress(linked, g.resolve_account(linked, [vcb])) == Decimal(3000000)
    out = g.to_goal_out(linked, [vcb], TODAY)
    assert (out.account_id, out.account_name, out.progress) == ("a" * 24, "VCB", Decimal(3000000))


async def test_an_account_gone_turned_debt_or_in_another_currency_reads_as_unlinked(expenses_client):
    g = goals()
    linked = stub(moves=("700000",), account_id="a" * 24)
    for held in ([], [acct(kind="debt")], [acct(currency="USD")], [acct(id_="b" * 24)]):
        assert g.resolve_account(linked, held) is None
        out = g.to_goal_out(linked, held, TODAY)
        assert (out.account_id, out.account_name, out.progress) == (None, None, Decimal(700000))


async def test_the_ratio_is_clamped_floored_to_four_places_and_reached_flips_both_ways(expenses_client):
    g = goals()
    assert str(g.ratio(Decimal(1), Decimal(3))) == "0.3333"
    assert str(g.ratio(Decimal(2), Decimal(3))) == "0.6666"
    assert str(g.ratio(Decimal(5), Decimal(4))) == "1.0000"
    assert g.ratio(Decimal(-5), Decimal(4)) == Decimal(0)
    vcb = acct(balance="10000000")
    linked = stub(account_id="a" * 24)
    out = g.to_goal_out(linked, [vcb], TODAY)
    assert (out.reached, str(out.ratio), out.pace, out.overdue_months) == (True, "1.0000", None, None)
    # A reached goal whose progress drops goes back to the open ones (spec "Settled").
    vcb.balance = Decimal("9999999")
    out = g.to_goal_out(linked, [vcb], TODAY)
    assert (out.reached, str(out.ratio)) == (False, "0.9999")


async def test_the_pace_counts_this_month_and_rounds_up_to_a_whole_unit(expenses_client):
    g = goals()
    # October to February is five months, this one counted: (10,000,000 - 3,330,000) / 5 (spec §4.2's example).
    p = g.pace(Decimal("10000000"), Decimal("3330000"), date(2027, 2, 6), TODAY)
    assert (p.months_left, str(p.per_month)) == (5, "1334000")
    # USD rounds up to whole dollars.
    assert g.pace(Decimal("1000"), Decimal("0"), date(2027, 1, 31), TODAY).per_month == Decimal(250)
    assert str(g.pace(Decimal("1000.50"), Decimal("0.25"), date(2027, 1, 31), TODAY).per_month) == "251"
    # Due today: one month left, the whole gap.
    p = g.pace(Decimal("900"), Decimal("100"), TODAY, TODAY)
    assert (p.months_left, p.per_month) == (1, Decimal(800))
    # No pace without a date, once reached, or once overdue.
    assert g.pace(Decimal("900"), Decimal("100"), None, TODAY) is None
    assert g.pace(Decimal("900"), Decimal("900"), date(2027, 2, 6), TODAY) is None
    assert g.pace(Decimal("900"), Decimal("100"), TODAY - timedelta(days=1), TODAY) is None


async def test_an_unreached_goal_past_its_date_is_at_least_a_month_overdue(expenses_client):
    g = goals()
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 10, 21), TODAY) == 1
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 8, 31), TODAY) == 2
    assert g.overdue_months(Decimal(5), Decimal(0), date(2025, 10, 22), TODAY) == 12
    assert g.overdue_months(Decimal(5), Decimal(0), TODAY, TODAY) is None
    assert g.overdue_months(Decimal(5), Decimal(5), date(2026, 8, 31), TODAY) is None
    assert g.overdue_months(Decimal(5), Decimal(0), None, TODAY) is None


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
    assert [r.name for r in goals().order_goals(rows, held)] == ["D", "B", "A", "F", "G", "E", "C"]
    # Without the account, G reads unlinked and empty: open and undated, newest of the undated, so still after F.
    assert [r.name for r in goals().order_goals(rows, [])] == ["D", "B", "A", "F", "G", "E", "C"]


async def test_a_fund_is_found_by_id_or_by_its_name_without_a_fund_word(expenses_client):
    rows = [stub("Tết", created=1), stub("Quỹ khẩn cấp", created=2), stub("Emergency", created=3)]
    find = goals().find_goals
    assert find(rows, "tet") == [rows[0]]
    assert find(rows, "quỹ Tết") == [rows[0]]
    assert find(rows, "khan cap") == [rows[1]]
    assert find(rows, "Quy khan cap") == [rows[1]]
    assert find(rows, "emergency fund") == [rows[2]]
    assert find(rows, rows[1].id) == [rows[1]]
    assert find(rows, "Laptop") == []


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
    assert g.to_goal_out(row, await accounts().user_accounts(c), TODAY).progress == Decimal(3000000)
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
    out = g.to_goal_out(row, await accounts().user_accounts(c), TODAY)
    assert (out.account_id, out.progress) == (None, Decimal(150000))
    # Deleting the account wrote nothing to the goal, so its Undo relinks it (spec §1.1).
    await accounts().restore_account(c, vcb, gone)
    out = g.to_goal_out(row, await accounts().user_accounts(c), TODAY)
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
