import sys
from decimal import Decimal

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def context():
    return sys.modules["superin_apps.expenses.service"].CONTEXT


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


async def test_the_preloaded_lists_carry_ids_and_names_but_no_balances(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_category_update(c, "transport", name="Xe")
    account = await t.expenses_account_create(c, "Vietcombank", "asset", Decimal("12000000"), currency="VND")
    fund = await t.expenses_fund_create(c, "Mua xe", Decimal("20000000"), currency="VND")
    open_loan = await t.expenses_lend(c, "Nam", "lent", Decimal("500000"), currency="VND")
    settled = await t.expenses_lend(c, "Lan", "borrowed", Decimal("100000"), currency="VND")
    await t.expenses_repay(c, settled["id"])

    lists = {entry.entity: entry for entry in await context()(c)}

    categories = lists["expenses categories"]
    assert categories.columns == "key: name" and categories.tool == "expenses.categories"
    # A renamed default keeps its key, so the model never reads a key off a name.
    assert categories.rows[:2] == ("food: Food", "transport: Xe")
    assert lists["expenses accounts"].rows == (f"{account['id']}: Vietcombank (VND)",)
    assert lists["expenses funds"].rows == (f"{fund['id']}: Mua xe (VND)",)
    # Only what is still owed: a settled loan takes no id the model could act on.
    # The amount lent tells two loans to one person apart; it never changes, so it cannot stale the cached block.
    assert lists["expenses open loans"].rows == (f"{open_loan['id']}: Nam (lent, 500000, VND)",)
    assert "12000000" not in str(lists)


async def test_logging_an_expense_changes_only_the_currencies_line(expenses_client, expenses_user):
    """The block sits in the cached prefix: a write the user makes every day changes no list but the currency counts
    (capture smarts spec §1 accepts that one)."""
    t = tools()
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "Momo", "asset", Decimal("750000"), currency="VND")
    before = [e for e in await context()(c) if e.entity != "expenses currencies"]

    await t.expenses_log(c, Decimal("45000"), "Phở", "food", "VND")

    assert [e for e in await context()(c) if e.entity != "expenses currencies"] == before


async def test_the_currencies_line_counts_the_last_20_expenses_most_used_first(expenses_client, expenses_user):
    t, c = tools(), ctx(expenses_user)
    assert {e.entity: e for e in await context()(c)}["expenses currencies"].rows == ()
    await t.expenses_log(c, Decimal("5"), "Coffee", "food", "USD")  # the oldest: falls out of the 20
    for _ in range(18):
        await t.expenses_log(c, Decimal("45000"), "Pho", "food", "VND")
    await t.expenses_log(c, Decimal("3"), "Tea", "food", "USD")
    await t.expenses_log(c, Decimal("1000"), "Sushi", "food", "JPY")
    await t.expenses_log(c, Decimal("2"), "Gum", "food", "USD")

    line = {e.entity: e for e in await context()(c)}["expenses currencies"]

    # 22 logged: the first USD and the first VND fell out of the newest 20.
    assert (line.columns, line.tool) == ("code count, of the last 20 expenses", "expenses.list")
    assert line.rows == ("VND 17", "USD 2", "JPY 1")


async def test_a_user_sees_only_their_own_rows(expenses_client, expenses_user, entitled_user):
    await entitled_user("someone-else")
    await tools().expenses_account_create(ctx("someone-else"), "Theirs", "asset", Decimal("1"), currency="VND")

    lists = {entry.entity: entry for entry in await context()(ctx(expenses_user))}

    assert lists["expenses accounts"].rows == ()
