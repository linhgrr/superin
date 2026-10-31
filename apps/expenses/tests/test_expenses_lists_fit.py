import sys
from decimal import Decimal

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def fits(page) -> bool:
    return page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS


async def test_every_list_at_its_field_caps_fits_the_dispatchers_cap(expenses_client, expenses_user, monkeypatch):
    # Consistency spec §4: accounts, funds, loans and categories with every field at its cap and as many rows as the
    # app lets one user keep, serialized by dispatch itself; a page that cannot fit is cut at a whole row, and total
    # says how many there are.
    t = tools()
    c = AppContext(user_id=expenses_user, app_id="expenses", timezone=ZONE)
    categories = sys.modules["superin_apps.expenses.service.categories"]
    monkeypatch.setattr(categories, "CUSTOM_CATEGORIES", True)

    for n in range(30):
        made = await t.expenses_account_create(c, "ệ" * 35 + f"{n:05d}", "asset", Decimal("9" * 12), "VND", "bank")
        assert "id" in made, made
    page = await dispatch(t.expenses_accounts.__tool__, c, {})
    assert fits(page) and len(page.payload["accounts"]) == 30 and page.payload["total"] == 30

    for n in range(20):
        made = await t.expenses_fund_create(c, "ệ" * 35 + f"{n:05d}", Decimal("9" * 12), "VND", due=None)
        assert "id" in made, made
    page = await dispatch(t.expenses_funds.__tool__, c, {})
    assert fits(page) and len(page.payload["funds"]) == 20 and page.payload["total"] == 20

    for n in range(20):
        loan = await t.expenses_lend(c, "ệ" * 55 + f"{n:05d}", "lent", Decimal("9" * 12), "VND", note="ệ" * 200)
        assert "id" in loan, loan
        # One loan at the repayment cap: its repayments are a count and the latest, so it never fills the answer.
        for _ in range(200 if n == 0 else 3):
            repaid = await t.expenses_repay(c, loan["id"], Decimal("1"))
            assert "error" not in repaid, repaid
    page = await dispatch(t.expenses_loans.__tool__, c, {})
    assert fits(page) and page.payload["total"] == 20 and len(page.payload["loans"]) == 20
    counts = sorted(row["repayments_count"] for row in page.payload["loans"])
    assert counts == [3] * 19 + [200]
    assert all("repayments" not in row for row in page.payload["loans"])
    assert all(set(row["last_repayment"]) == {"amount", "day"} for row in page.payload["loans"])

    for n in range(40):
        made = await t.expenses_category_create(c, "ệ" * 35 + f"{n:05d}", "👨‍👩‍👧‍👦")
        assert "key" in made, made
    page = await dispatch(t.expenses_categories.__tool__, c, {})
    assert fits(page) and page.payload["total"] == len(page.payload["categories"])
