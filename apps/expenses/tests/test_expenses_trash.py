"""Every expenses delete can be restored from the trash (trash spec §2.1): deleted through the tool (or REST for an
account), restored through trash.restore, the row is the original under its own id and the side data is back."""

import sys
from datetime import date
from decimal import Decimal

import pytest
from beanie import PydanticObjectId

from server.agent.trash_tools import trash_tools
from server.sdk import AppContext, TrashItem
from server.tests.confirming import confirmed

ZONE = "Asia/Ho_Chi_Minh"
ACCOUNTS = "/v1/apps/expenses/accounts"


def tools():
    return sys.modules["superin_apps.expenses.service.tools"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


@pytest.fixture(autouse=True)
def custom_categories(expenses_client, monkeypatch):
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.categories"], "CUSTOM_CATEGORIES", True)


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


async def restore(user_id: str, *ids: str) -> dict:
    restoring = {t.name: t for t in trash_tools({"expenses": "Expenses"})}["trash.restore"]
    return await restoring.fn(AppContext(user_id=user_id, app_id="trash", timezone=ZONE), list(ids))


async def stored(model, doc_id: str) -> dict | None:
    return await model.get_motor_collection().find_one({"_id": PydanticObjectId(doc_id)})


async def trash_of(item_id: str) -> TrashItem | None:
    return await TrashItem.find_one(TrashItem.item_id == item_id)


async def deleted_and_back(model, delete, user_id: str, doc_id: str, *, many: bool = False) -> tuple[dict, dict]:
    """The stored row before the delete and after the restore, with the trash checked on the way. `many`: the tool
    takes a list of ids and answers the rows it deleted."""
    before = await stored(model, doc_id)
    out = await confirmed(delete, ctx(user_id), [doc_id] if many else doc_id)
    assert (out["deleted"][0]["id"] if many else out.get("deleted")) == doc_id, out
    assert await stored(model, doc_id) is None
    assert await trash_of(doc_id) is not None
    back = await restore(user_id, doc_id)
    assert back["restored"][0]["id"] == doc_id, back
    assert await trash_of(doc_id) is None
    return before, await stored(model, doc_id)


async def test_expense_comes_back_as_it_was(expenses_client, expenses_user):
    t = tools()
    made = await t.expenses_log(ctx(expenses_user), Decimal("45000"), "Phở", "food", "VND", date(2026, 10, 2))
    before, after = await deleted_and_back(models().Expense, t.expenses_delete, expenses_user, made["id"], many=True)
    assert after == before


async def test_expense_in_a_category_gone_since_comes_back_in_other(expenses_client, expenses_user):
    t = tools()
    made = await t.expenses_category_create(ctx(expenses_user), "Pets", "🐶")
    spent = await t.expenses_log(ctx(expenses_user), Decimal("9"), "Kibble", made["key"], "USD", date(2026, 10, 2))
    out = await confirmed(t.expenses_delete, ctx(expenses_user), [spent["id"]])
    assert out["deleted"][0]["id"] == spent["id"]
    category = models().ExpenseCategory
    await category.find(category.key == made["key"]).delete()
    out = await restore(expenses_user, spent["id"])
    assert out["restored"][0]["name"] == "Kibble"
    assert (await stored(models().Expense, spent["id"]))["category"] == "other"


async def test_income_comes_back_as_it_was(expenses_client, expenses_user):
    t = tools()
    made = await t.expenses_income(ctx(expenses_user), Decimal("1000"), "Lương", "USD", date(2026, 10, 1))
    before, after = await deleted_and_back(
        models().ExpenseIncome, t.expenses_income_delete, expenses_user, made["id"], many=True
    )
    assert after == before


async def test_loan_comes_back_with_its_repayments(expenses_client, expenses_user):
    t = tools()
    made = await t.expenses_lend(ctx(expenses_user), "Nam", "lent", Decimal("500"), "USD", date(2026, 10, 1))
    await t.expenses_repay(ctx(expenses_user), made["id"], Decimal("200"), date(2026, 10, 3))
    before, after = await deleted_and_back(models().ExpenseLoan, t.expenses_loan_delete, expenses_user, made["id"])
    assert before["repayments"] and after == before


async def test_fund_comes_back_with_its_contributions(expenses_client, expenses_user):
    t = tools()
    made = await t.expenses_fund_create(ctx(expenses_user), "Laptop", Decimal("2000"), "USD")
    await t.expenses_fund_add(ctx(expenses_user), made["id"], Decimal("150"), date(2026, 10, 2), "first")
    before, after = await deleted_and_back(models().ExpenseGoal, t.expenses_fund_delete, expenses_user, made["id"])
    assert before["contributions"] and after == before


async def test_fund_over_the_cap_is_refused_with_its_code(expenses_client, expenses_user, monkeypatch):
    t = tools()
    made = await t.expenses_fund_create(ctx(expenses_user), "Laptop", Decimal("2000"), "USD")
    assert await confirmed(t.expenses_fund_delete, ctx(expenses_user), made["id"]) == {"deleted": made["id"]}
    await t.expenses_fund_create(ctx(expenses_user), "Xe", Decimal("1"), "USD")
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.goals"], "GOAL_CAP", 1)
    out = await restore(expenses_user, made["id"])
    assert out["error"] == "expenses_goal_limit"
    assert out["failed"][0]["id"] == made["id"]
    assert await trash_of(made["id"]) is not None  # still there once the cap lifts


async def test_account_tool_delete_restores_history_and_relinks_its_fund(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000"), "USD", "bank", date(2026, 10, 1))
    await t.expenses_balance_set(c, vcb["id"], Decimal("3500"), date(2026, 10, 5))
    linked = await t.expenses_fund_create(c, "Nhà", Decimal("5000"), "USD", account_id=vcb["id"])
    other = await t.expenses_fund_create(c, "Tết", Decimal("500"), "USD")
    before = await stored(models().ExpenseAccount, vcb["id"])
    snapshot = models().AccountSnapshot
    assert await snapshot.find(snapshot.account_id == vcb["id"]).count() == 2
    assert (await confirmed(t.expenses_account_delete, c, vcb["id"]))["funds_following"] == ["Nhà"]
    item = await trash_of(vcb["id"])
    assert item.extra["linked_goals"] == [linked["id"]] and len(item.extra["snapshots"]) == 2
    assert await snapshot.find(snapshot.account_id == vcb["id"]).count() == 0
    assert (await stored(models().ExpenseGoal, linked["id"]))["account_id"] is None

    out = await restore(expenses_user, vcb["id"])
    assert out["restored"][0]["funds_relinked"] == 1
    assert "funds_relinked_with_contributions" not in out["restored"][0]
    assert await stored(models().ExpenseAccount, vcb["id"]) == before
    assert await snapshot.find(snapshot.account_id == vcb["id"]).count() == 2
    assert (await stored(models().ExpenseGoal, linked["id"]))["account_id"] == vcb["id"]
    assert (await stored(models().ExpenseGoal, other["id"]))["account_id"] is None
    assert await trash_of(vcb["id"]) is None


async def test_account_relink_skips_a_fund_deleted_or_linked_since(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000"), "USD", "bank", date(2026, 10, 1))
    gone = await t.expenses_fund_create(c, "Nhà", Decimal("5000"), "USD", account_id=vcb["id"])
    kept = await t.expenses_fund_create(c, "Xe", Decimal("5000"), "USD", account_id=vcb["id"])
    await confirmed(t.expenses_account_delete, c, vcb["id"])
    assert await confirmed(t.expenses_fund_delete, c, gone["id"]) == {"deleted": gone["id"]}
    other = await t.expenses_account_create(c, "Other", "asset", Decimal("1"), "USD", "bank", date(2026, 10, 1))
    await t.expenses_fund_update(c, kept["id"], account_id=other["id"])
    out = await restore(expenses_user, vcb["id"])
    assert "funds_relinked" not in out["restored"][0]
    assert (await stored(models().ExpenseGoal, kept["id"]))["account_id"] == other["id"]


async def test_account_rest_delete_restores_history_and_leaves_links_alone(expenses_client, expenses_user):
    body = {"name": "Cash", "emoji": None, "kind": "asset", "type": "cash", "currency": "USD"}
    made = (await expenses_client.post(ACCOUNTS, json=body | {"balance": "40", "as_of": "2026-10-01"})).json()
    await expenses_client.put(f"{ACCOUNTS}/{made['id']}/balance", json={"balance": "55", "as_of": "2026-10-04"})
    before = await stored(models().ExpenseAccount, made["id"])
    assert (await expenses_client.delete(f"{ACCOUNTS}/{made['id']}")).status_code == 200
    item = await trash_of(made["id"])
    assert len(item.extra["snapshots"]) == 2 and "linked_goals" not in item.extra
    out = await restore(expenses_user, made["id"])
    assert "funds_relinked" not in out["restored"][0]
    assert await stored(models().ExpenseAccount, made["id"]) == before
    snapshot = models().AccountSnapshot
    assert await snapshot.find(snapshot.account_id == made["id"]).count() == 2


async def test_category_comes_back_with_its_expenses(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    key = (await t.expenses_category_create(c, "Pets", "🐶"))["key"]
    spent = await t.expenses_log(c, Decimal("9"), "Kibble", key, "USD", date(2026, 10, 2))
    row = await models().ExpenseCategory.find_one(models().ExpenseCategory.key == key)
    cid = str(row.id)
    before = await stored(models().ExpenseCategory, cid)
    assert await confirmed(t.expenses_category_delete, c, key) == {"deleted": key, "moved_expenses": 1}
    assert (await stored(models().Expense, spent["id"]))["category"] == "other"
    assert (await trash_of(cid)).extra["moved_expense_ids"] == [spent["id"]]

    back = await restore(expenses_user, cid)
    assert back["restored"][0]["name"] == "Pets" and back["restored"][0]["expenses_moved_back"] == 1
    assert await stored(models().ExpenseCategory, cid) == before
    assert (await stored(models().Expense, spent["id"]))["category"] == key
    assert await trash_of(cid) is None


async def test_account_restore_says_which_relinked_funds_got_money_while_unlinked(expenses_client, expenses_user):
    t = tools()
    c = ctx(expenses_user)
    vcb = await t.expenses_account_create(c, "VCB", "asset", Decimal("3000"), "USD", "bank", date(2026, 10, 1))
    topped = await t.expenses_fund_create(c, "Nhà", Decimal("5000"), "USD", account_id=vcb["id"])
    await t.expenses_fund_create(c, "Xe", Decimal("5000"), "USD", account_id=vcb["id"])
    await confirmed(t.expenses_account_delete, c, vcb["id"])
    # Told the fund now counts its own money, the user puts some in.
    await t.expenses_fund_add(c, topped["id"], Decimal("200"), date(2026, 10, 6), None)

    out = (await restore(expenses_user, vcb["id"]))["restored"][0]
    assert out["funds_relinked"] == 2
    assert out["funds_relinked_with_contributions"] == ["Nhà"]
    assert out["funds_relinked_note"] == sys.modules["superin_apps.expenses.service.trash"].RELINKED_NOTE
    assert out["funds_relinked_note"].isascii()
    # Relinked all the same, its contribution kept.
    goal = await stored(models().ExpenseGoal, topped["id"])
    assert goal["account_id"] == vcb["id"] and len(goal["contributions"]) == 1


def categories():
    return sys.modules["superin_apps.expenses.service.categories"]


async def pets_with_a_budget(user_id: str) -> tuple[str, str, str]:
    """A custom category with one expense and a USD budget naming it: (key, the category's id, the expense's id)."""
    t, c = tools(), ctx(user_id)
    key = (await t.expenses_category_create(c, "Pets", "🐶"))["key"]
    spent = await t.expenses_log(c, Decimal("9"), "Kibble", key, "USD", date(2026, 10, 2))
    keys = [r.key for r in await categories().user_categories(c)]
    assert "error" not in await t.expenses_budget_set(c, "USD", {k: Decimal("10") for k in keys})
    row = await models().ExpenseCategory.find_one(models().ExpenseCategory.key == key)
    return key, str(row.id), spent["id"]


async def usd_limits(user_id: str) -> dict:
    budgets = sys.modules["superin_apps.expenses.service.budgets"]
    (version,) = [v for v in await budgets.versions(ctx(user_id)) if v.currency == "USD"]
    return dict(version.limits)


async def test_a_category_delete_failing_partway_still_lets_restore_move_back(
    expenses_client, expenses_user, monkeypatch
):
    key, cid, spent = await pets_with_a_budget(expenses_user)
    limits = await usd_limits(expenses_user)

    def blip(_):
        raise RuntimeError("mongo blip")

    with monkeypatch.context() as m:
        m.setattr(categories(), "to_mongo", blip)  # the first limit fold fails
        with pytest.raises(RuntimeError):
            await categories().delete_category(ctx(expenses_user), key)
    assert await stored(models().ExpenseCategory, cid) is None
    assert (await stored(models().Expense, spent))["category"] == "other"
    extra = (await trash_of(cid)).extra
    assert extra["moved_expense_ids"] == [spent] and len(extra["moved_limits"]) == 1

    back = (await restore(expenses_user, cid))["restored"][0]
    assert back["expenses_moved_back"] == 1
    assert (await stored(models().Expense, spent))["category"] == key
    # The fold never ran, so nothing is moved back: the limits are as they were.
    assert await usd_limits(expenses_user) == limits


async def test_a_category_restore_failing_partway_leaves_it_whole_in_the_trash(
    expenses_client, expenses_user, monkeypatch
):
    key, cid, _ = await pets_with_a_budget(expenses_user)
    limits = await usd_limits(expenses_user)
    before = await stored(models().ExpenseCategory, cid)
    assert await confirmed(tools().expenses_category_delete, ctx(expenses_user), key) == {
        "deleted": key,
        "moved_expenses": 1,
    }
    assert await usd_limits(expenses_user) != limits

    moved = [models().MovedLimit.model_validate(m) for m in (await trash_of(cid)).extra["moved_limits"]]

    async def blip(*args):
        raise RuntimeError("mongo blip")

    with monkeypatch.context() as m:
        m.setattr(categories(), "_unfold_limits", blip)
        out = await restore(expenses_user, cid)
    assert out["error"] == "restore_failed"
    assert await stored(models().ExpenseCategory, cid) is None and await trash_of(cid) is not None

    back = (await restore(expenses_user, cid))["restored"][0]
    assert back["expenses_moved_back"] == 1 and back["expenses_kept_elsewhere"] == 0
    assert await stored(models().ExpenseCategory, cid) == before
    assert await usd_limits(expenses_user) == limits
    assert await trash_of(cid) is None
    # A limit already moved back is left alone: a second try never takes Other down twice.
    await categories()._unfold_limits(ctx(expenses_user), key, moved)
    assert await usd_limits(expenses_user) == limits
