"""Range-reads spec §2: expenses.list and expenses.summary over a span of days, counted on the server."""

import sys
from datetime import date
from decimal import Decimal

from server.sdk import SEARCH_MISS, AppContext

ZONE = "Asia/Ho_Chi_Minh"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone)


async def _sixty(c):
    """60 VND expenses over Oct 3-5 (20 a day, 1000..20000 apiece), the largest two days apart from the newest."""
    t = tools()
    for i in range(60):
        await t.expenses_log(c, Decimal(1000 * (i % 20 + 1)), f"Item {i}", "food", "VND", date(2026, 10, 3 + i // 20))


async def test_a_range_counts_and_sums_every_row_not_only_the_page(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await _sixty(c)
    await t.expenses_log(c, Decimal("9"), "Old", "food", "VND", date(2026, 10, 1))

    out = await t.expenses_list(c, from_day=date(2026, 10, 3), to_day=date(2026, 10, 5), limit=20)

    assert (out["from_day"], out["to_day"]) == ("2026-10-03", "2026-10-05")
    assert len(out["expenses"]) == 20 and out["total"] == 60
    assert out["sums"] == [{"currency": "VND", "amount": str(3 * sum(range(1000, 21000, 1000)))}]
    assert "complete" not in out


async def test_two_currencies_are_two_sums_sorted_by_code(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("100000"), "Pho", "food", "VND", date(2026, 10, 3))
    await t.expenses_log(c, Decimal("12.50"), "Lunch", "food", "USD", date(2026, 10, 3))
    await t.expenses_log(c, Decimal("7.25"), "Taxi", "transport", "USD", date(2026, 10, 4))

    out = await t.expenses_list(c, from_day=date(2026, 10, 3), to_day=date(2026, 10, 4))

    assert out["sums"] == [{"currency": "USD", "amount": "19.75"}, {"currency": "VND", "amount": "100000"}]


async def test_sort_by_amount_puts_the_largest_first_and_currency_filters(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    small = await t.expenses_log(c, Decimal("5"), "Small", "food", "USD", date(2026, 10, 5))
    big = await t.expenses_log(c, Decimal("90"), "Big", "food", "USD", date(2026, 10, 1))
    tie = await t.expenses_log(c, Decimal("90"), "Tie", "food", "USD", date(2026, 10, 4))
    await t.expenses_log(c, Decimal("500000"), "Huge dong", "food", "VND", date(2026, 10, 2))

    both = await t.expenses_list(c, month="2026-10", sort="amount", limit=1)
    usd = await t.expenses_list(c, month="2026-10", sort="amount", currency="USD")

    assert both["expenses"][0]["title"] == "Huge dong"
    assert [r["id"] for r in usd["expenses"]] == [tie["id"], big["id"], small["id"]]
    assert usd["total"] == 3 and usd["sums"] == [{"currency": "USD", "amount": "185"}]


async def test_q_over_a_range_sums_only_the_matches(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    for i in range(30):
        await t.expenses_log(c, Decimal("30000"), "Cà phê", "food", "VND", date(2026, 10, 3 + i % 3))
    await t.expenses_log(c, Decimal("45000"), "Phở", "food", "VND", date(2026, 10, 3))
    await t.expenses_log(c, Decimal("30000"), "Cà phê", "food", "VND", date(2026, 9, 20))

    out = await t.expenses_list(c, from_day=date(2026, 10, 1), to_day=date(2026, 10, 10), q="ca phe", limit=5)
    biggest = await t.expenses_list(c, month="2026-10", q="pho ca phe")

    assert len(out["expenses"]) == 5 and out["total"] == 30
    assert out["sums"] == [{"currency": "VND", "amount": "900000"}]
    assert biggest["error"] == "not_found" and biggest["hint"] == SEARCH_MISS


async def test_q_with_sort_amount_orders_the_matches(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("10"), "Coffee", "food", "USD", date(2026, 10, 3))
    big = await t.expenses_log(c, Decimal("40"), "Coffee beans", "food", "USD", date(2026, 10, 2))
    await t.expenses_log(c, Decimal("99"), "Rent", "food", "USD", date(2026, 10, 2))

    out = await t.expenses_list(c, month="2026-10", q="coffee", sort="amount")

    assert out["expenses"][0]["id"] == big["id"] and out["total"] == 2


async def test_q_scan_cap_marks_the_answer_incomplete(expenses_client, expenses_user, monkeypatch):
    t = tools()
    c = ctx(expenses_user)
    monkeypatch.setattr(t, "SCAN_CAP", 3)
    for i in range(5):
        await t.expenses_log(c, Decimal("1"), "Tea", "food", "USD", date(2026, 10, 1 + i))

    out = await t.expenses_list(c, month="2026-10", q="tea")

    assert out["complete"] is False and out["total"] == 3


async def test_list_refuses_two_periods_and_a_to_day_alone(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    both = await t.expenses_list(c, month="2026-10", from_day=date(2026, 10, 1))
    day_and = await t.expenses_list(c, day=date(2026, 10, 1), from_day=date(2026, 10, 1))
    alone = await t.expenses_list(c, to_day=date(2026, 10, 5))
    backwards = await t.expenses_list(c, from_day=date(2026, 10, 5), to_day=date(2026, 10, 1))
    no_zone = await t.expenses_list(ctx(expenses_user, None), from_day=date(2026, 10, 1))

    assert both == {"error": "invalid_range", "reason": "give month, day or from_day/to_day, not more than one"}
    assert day_and["error"] == "invalid_range"
    assert alone == {"error": "invalid_range", "reason": "from_day is required with to_day"}
    assert backwards["reason"] == "from_day is after to_day"
    assert no_zone == {"error": "timezone_unknown"}


async def test_default_period_is_this_month_in_the_new_shape(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    out = await t.expenses_list(c)

    assert list(out) == ["from_day", "to_day", "total", "sums", "expenses"]
    assert out["from_day"].endswith("-01") and out["expenses"] == [] and out["total"] == 0 and out["sums"] == []


async def test_summary_over_two_months_has_exact_totals_months_and_income(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("100"), "A", "food", "VND", date(2026, 9, 10))
    await t.expenses_log(c, Decimal("200"), "B", "food", "VND", date(2026, 9, 30))
    await t.expenses_log(c, Decimal("300"), "C", "transport", "VND", date(2026, 10, 1))
    await t.expenses_log(c, Decimal("4.50"), "D", "food", "USD", date(2026, 10, 2))
    await t.expenses_log(c, Decimal("999"), "Outside", "food", "VND", date(2026, 8, 31))
    await t.expenses_income(c, Decimal("5000"), "Salary", "VND", date(2026, 10, 1))
    await t.expenses_income(c, Decimal("20"), "Gift", "USD", date(2026, 9, 15))

    out = await t.expenses_summary(c, from_day=date(2026, 9, 1), to_day=date(2026, 10, 5))

    assert (out["from_day"], out["to_day"]) == ("2026-09-01", "2026-10-05")
    assert [(x["currency"], x["total"]) for x in out["totals"]] == [("USD", "4.50"), ("VND", "600")]
    assert out["income"] == [{"currency": "USD", "amount": "20"}, {"currency": "VND", "amount": "5000"}]
    # Each month's days, clipped to the span (pay-period spec §2.1).
    sep, oct_ = {"from_day": "2026-09-01", "to_day": "2026-09-30"}, {"from_day": "2026-10-01", "to_day": "2026-10-05"}
    assert out["months"] == [
        {"month": "2026-09", **sep, "currency": "VND", "total": "300"},
        {"month": "2026-10", **oct_, "currency": "USD", "total": "4.50"},
        {"month": "2026-10", **oct_, "currency": "VND", "total": "300"},
    ]
    assert "figures" not in out and "previous_month" not in out


async def test_summary_over_one_month_has_no_months(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_log(c, Decimal("100"), "A", "food", "VND", date(2026, 10, 2))

    out = await t.expenses_summary(c, from_day=date(2026, 10, 1), to_day=date(2026, 10, 31))

    assert "months" not in out and out["income"] == []
    assert out["totals"][0]["total"] == "100"


async def test_a_span_splits_into_the_users_months(expenses_client, expenses_user, monkeypatch):
    """Pay-period spec §2.1: months are the user's; a span that is exactly one of them has no split."""
    t = tools()
    c = ctx(expenses_user)
    await sys.modules["superin_apps.expenses.service.settings"].set_start_day(c, 15)
    monkeypatch.setattr(t, "_today", lambda _: date(2026, 11, 30))
    await t.expenses_log(c, Decimal("1"), "A", "food", "VND", date(2026, 10, 14))  # 2026-09
    await t.expenses_log(c, Decimal("20"), "B", "food", "VND", date(2026, 11, 14))  # 2026-10
    await t.expenses_log(c, Decimal("300"), "C", "food", "VND", date(2026, 11, 15))  # 2026-11

    out = await t.expenses_summary(c, from_day=date(2026, 10, 1), to_day=date(2026, 11, 30))

    assert out["months"] == [
        {"month": "2026-09", "from_day": "2026-10-01", "to_day": "2026-10-14", "currency": "VND", "total": "1"},
        {"month": "2026-10", "from_day": "2026-10-15", "to_day": "2026-11-14", "currency": "VND", "total": "20"},
        {"month": "2026-11", "from_day": "2026-11-15", "to_day": "2026-11-30", "currency": "VND", "total": "300"},
    ]
    one = await t.expenses_summary(c, from_day=date(2026, 10, 15), to_day=date(2026, 11, 14))
    assert "months" not in one and one["totals"][0]["total"] == "20"


async def test_summary_month_path_is_unchanged_and_ranges_are_checked(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    month = await t.expenses_summary(c, month="2026-10")
    assert list(month) == [
        "month",
        "from_day",
        "to_day",
        "totals",
        "previous_month",
        "previous_from_day",
        "previous_to_day",
        "previous_totals",
        "figures",
    ]
    assert (month["from_day"], month["to_day"]) == ("2026-10-01", "2026-10-31")
    assert (month["previous_from_day"], month["previous_to_day"]) == ("2026-09-01", "2026-09-30")

    both = await t.expenses_summary(c, month="2026-10", from_day=date(2026, 10, 1))
    alone = await t.expenses_summary(c, to_day=date(2026, 10, 1))
    long = await t.expenses_summary(c, from_day=date(2025, 1, 1), to_day=date(2026, 10, 1))
    no_zone = await t.expenses_summary(ctx(expenses_user, None), from_day=date(2026, 10, 1))

    assert both["error"] == "invalid_range" and alone["error"] == "invalid_range"
    assert long["reason"] == "longer than 366 days; split it"
    assert no_zone == {"error": "timezone_unknown"}


async def test_a_full_page_fits_dispatch_and_keeps_total_and_sums(expenses_client, expenses_user):
    """Final review finding 1: 50 rows at the title cap would pass dispatch's 8,000 characters; rows are left out from
    the end instead, and total and sums still count every match."""
    import json

    t = tools()
    c = ctx(expenses_user)
    for i in range(50):
        await t.expenses_log(c, Decimal("1000"), "Đ" * 100 + str(i), "food", "VND", date(2026, 10, 3))

    out = await t.expenses_list(c, from_day=date(2026, 10, 1), to_day=date(2026, 10, 5), limit=50)

    assert len(json.dumps(out, ensure_ascii=False, default=str)) <= t.RESULT_CHARS
    assert 0 < len(out["expenses"]) < 50
    assert out["total"] == 50 and out["sums"] == [{"currency": "VND", "amount": "50000"}]
