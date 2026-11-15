import sys
from datetime import date
from decimal import Decimal
from types import SimpleNamespace

from server.sdk import AppContext

TODAY = date(2026, 10, 21)


def ledger():
    # Through sys.modules, as test_expenses_budget_math.py does: the loader imports the plugin as
    # superin_apps.expenses.service once the app (the expenses_client fixture) is up.
    return sys.modules["superin_apps.expenses.service.ledger"]


def account(id_: str, kind: str, balance: str, currency: str = "VND"):
    return SimpleNamespace(id=id_, kind=kind, balance=Decimal(balance), currency=currency)


def history(*points: tuple[str, str]) -> list[tuple[date, Decimal]]:
    return [(date.fromisoformat(day), Decimal(balance)) for day, balance in points]


async def test_twelve_month_ends_from_m_minus_11_to_today(expenses_client):
    ends = ledger().month_ends(TODAY, 1)
    assert len(ends) == 12
    assert ends[0] == ("2025-11", date(2025, 11, 30))
    assert ends[10] == ("2026-09", date(2026, 9, 30))
    assert ends[11] == ("2026-10", TODAY)
    assert ledger().month_ends(date(2026, 3, 5), 1)[10] == ("2026-02", date(2026, 2, 28))


async def test_a_value_carries_the_latest_snapshot_forward(expenses_client):
    h = history(("2026-08-10", "100"), ("2026-09-02", "250"))
    value_at = ledger().value_at
    assert value_at(h, date(2026, 8, 9)) is None
    assert value_at(h, date(2026, 8, 10)) == Decimal(100)
    assert value_at(h, date(2026, 8, 31)) == Decimal(100)
    assert value_at(h, TODAY) == Decimal(250)


async def test_points_are_null_before_the_first_snapshot_and_debts_subtract(expenses_client):
    accounts = [account("a", "asset", "12000000"), account("d", "debt", "2000000")]
    h = {
        "a": history(("2026-09-15", "9000000"), ("2026-10-20", "12000000")),
        "d": history(("2026-10-01", "2000000")),
    }
    f = ledger().net_figures(accounts, h, TODAY, 1)
    assert [p.net for p in f.months[:10]] == [None] * 10
    assert (f.months[10].month, f.months[10].net) == ("2026-09", Decimal(9000000))
    assert (f.months[11].month, f.months[11].net) == ("2026-10", Decimal(10000000))
    assert (f.net, f.assets_total, f.debts_total) == (Decimal(10000000), Decimal(12000000), Decimal(2000000))
    assert f.change_vs_last_month == Decimal(1000000)


async def test_a_debt_counts_from_its_first_snapshot_and_the_net_may_be_negative(expenses_client):
    accounts = [account("c", "asset", "200"), account("v", "debt", "530")]
    h = {"c": history(("2026-08-01", "200")), "v": history(("2026-09-20", "500"), ("2026-10-05", "530"))}
    f = ledger().net_figures(accounts, h, TODAY, 1)
    assert [p.net for p in f.months[9:]] == [Decimal(200), Decimal(-300), Decimal(-330)]
    assert f.net == Decimal(-330) and f.change_vs_last_month == Decimal(-30)


async def test_there_is_no_change_without_last_months_point(expenses_client):
    f = ledger().net_figures([account("a", "asset", "5")], {"a": history(("2026-10-02", "5"))}, TODAY, 1)
    assert f.months[10].net is None and f.months[11].net == Decimal(5)
    assert f.change_vs_last_month is None


async def test_no_accounts_is_zero_with_twelve_empty_points(expenses_client):
    f = ledger().net_figures([], {}, TODAY, 1)
    assert (f.net, f.assets_total, f.debts_total, f.change_vs_last_month) == (0, 0, 0, None)
    assert [p.net for p in f.months] == [None] * 12
    assert str(f.net) == "0"


async def test_currencies_come_most_accounts_first_then_a_to_z(expenses_client):
    rows = [
        account("1", "asset", "1", "VND"),
        account("2", "asset", "1", "USD"),
        account("3", "debt", "1", "USD"),
        account("4", "asset", "1", "VND"),
        account("5", "asset", "1", "JPY"),
        account("6", "asset", "1", "EUR"),
    ]
    codes = ledger().asset_currencies(rows)
    assert codes == ["USD", "VND", "EUR", "JPY"]
    pick = ledger().pick_currency
    assert pick(codes, "EUR") == "EUR" and pick(codes, "GBP") == "USD" and pick(codes, None) == "USD"
    assert pick([], "USD") is None


def loan(direction: str, amount: str, day: str, *repayments: tuple[str, str], currency: str = "VND"):
    """A loan as ledger reads it: its date, its amount and its repayments, each (amount, date)."""
    return SimpleNamespace(
        direction=direction,
        amount=Decimal(amount),
        date=date.fromisoformat(day),
        currency=currency,
        repayments=[SimpleNamespace(amount=Decimal(a), date=date.fromisoformat(d)) for a, d in repayments],
    )


async def test_a_loans_remaining_at_a_date_counts_only_the_repayments_dated_by_then(expenses_client):
    lent = loan("lent", "5000000", "2026-08-10", ("2000000", "2026-09-05"), ("1000000", "2026-10-02"))
    at = ledger().loan_left_at
    assert at(lent, date(2026, 8, 9)) is None
    assert at(lent, date(2026, 8, 31)) == Decimal(5000000)
    assert at(lent, date(2026, 9, 30)) == Decimal(3000000)
    assert at(lent, TODAY) == Decimal(2000000)


async def test_lent_counts_as_an_asset_and_borrowed_as_a_debt_in_every_point(expenses_client):
    accounts = [account("a", "asset", "10000000")]
    h = {"a": history(("2026-09-15", "10000000"))}
    loans = [
        loan("lent", "5000000", "2026-08-10", ("2000000", "2026-10-02")),
        loan("borrowed", "1000000", "2026-10-01"),
    ]
    f = ledger().net_figures(accounts, h, TODAY, 1, loans)
    # July: nothing yet. August: the 5M lent alone. September: + VCB's 10M. October: 10M + 3M lent - 1M borrowed.
    assert [p.net for p in f.months[8:]] == [None, Decimal(5000000), Decimal(15000000), Decimal(12000000)]
    assert (f.net, f.assets_total, f.debts_total) == (Decimal(12000000), Decimal(13000000), Decimal(1000000))
    assert f.change_vs_last_month == Decimal(-3000000)


async def test_a_settled_loan_leaves_the_net_but_still_dates_the_line(expenses_client):
    loans = [loan("lent", "500000", "2026-09-01", ("500000", "2026-10-03"))]
    f = ledger().net_figures([], {}, TODAY, 1, loans)
    assert [p.net for p in f.months[9:]] == [None, Decimal(500000), Decimal(0)]
    assert (f.net, f.assets_total, f.debts_total) == (0, 0, 0)
    assert f.change_vs_last_month == Decimal(-500000)


async def test_currencies_count_loans_as_rows_settled_ones_too(expenses_client):
    accounts = [account("1", "asset", "1", "VND")]
    loans = [
        loan("lent", "1", "2026-10-01", currency="USD"),
        loan("borrowed", "1", "2026-10-01", ("1", "2026-10-02"), currency="USD"),
    ]
    assert ledger().asset_currencies(accounts, loans) == ["USD", "VND"]
    assert ledger().asset_currencies([], loans) == ["USD"]


# Pay-period spec §2.5: under a start day of 15 each point is the last day of the user's month, the 14th.


async def test_month_ends_under_a_start_of_15_end_on_the_14th(expenses_client):
    ends = ledger().month_ends(date(2026, 11, 20), 15)
    assert len(ends) == 12
    assert ends[0] == ("2025-12", date(2026, 1, 14))
    assert ends[-2:] == [("2026-10", date(2026, 11, 14)), ("2026-11", date(2026, 11, 20))]


async def test_each_point_carries_its_day(expenses_client):
    h = {"a": history(("2026-11-10", "5"))}
    f = ledger().net_figures([account("a", "asset", "5")], h, date(2026, 11, 20), 15)
    assert (f.months[-2].day, f.months[-2].net) == (date(2026, 11, 14), Decimal(5))
    assert f.months[-1].day == date(2026, 11, 20)
    assert ledger().net_figures([], {}, TODAY, 1).months[-2].day == date(2026, 9, 30)


async def test_the_assets_read_says_the_start_day(expenses_client, expenses_user):
    c = AppContext(user_id=expenses_user, app_id="expenses", timezone="Asia/Ho_Chi_Minh")
    assert (await ledger().assets_out(c, None, TODAY, 15)).start_day == 15
