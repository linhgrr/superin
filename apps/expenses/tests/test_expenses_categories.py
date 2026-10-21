import asyncio
import sys

import pytest

CATS = "/v1/apps/expenses/categories"
EXPENSES = "/v1/apps/expenses/expenses"
DEFAULT_KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


def categories_module():
    return sys.modules["superin_apps.expenses.service.categories"]


def lunch(**overrides) -> dict:
    body = {"amount": "14.00", "currency": "USD", "title": "Lunch", "category": "food", "spent_on": "2026-10-05"}
    return body | overrides


async def test_first_read_seeds_the_seven_defaults_in_order(expenses_client):
    rows = (await expenses_client.get(CATS)).json()
    assert [r["key"] for r in rows] == DEFAULT_KEYS
    assert all(r["is_default"] and r["name"] is None and r["emoji"] is None for r in rows)


async def test_two_concurrent_first_reads_seed_once(expenses_client):
    first, second = await asyncio.gather(expenses_client.get(CATS), expenses_client.get(CATS))
    assert first.status_code == second.status_code == 200
    assert [r["key"] for r in (await expenses_client.get(CATS)).json()] == DEFAULT_KEYS


async def test_categories_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    await expenses_client.put(f"{CATS}/food", json={"name": "Ăn", "emoji": None})
    theirs = (await expenses_client.get(CATS, headers=other)).json()
    assert theirs[0] == {"key": "food", "name": None, "emoji": None, "is_default": True}


async def test_an_expense_must_name_one_of_the_users_categories(expenses_client):
    assert (await expenses_client.post(EXPENSES, json=lunch(category="rent"))).status_code == 422
    assert (await expenses_client.post(EXPENSES, json=lunch(category="Food"))).status_code == 422  # pattern
    row = (await expenses_client.post(EXPENSES, json=lunch())).json()
    patched = await expenses_client.patch(f"{EXPENSES}/{row['id']}", json={"category": "rent"})
    assert patched.status_code == 422 and patched.json()["error"]["code"] == "expenses_unknown_category"


async def test_the_month_read_carries_the_categories_and_the_switch(expenses_client, monkeypatch):
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [c["key"] for c in month["categories"]] == DEFAULT_KEYS
    assert month["custom_categories"] is False
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert month["custom_categories"] is True


@pytest.fixture
def custom_on(monkeypatch):
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)


async def test_creating_is_refused_while_the_switch_is_off(expenses_client):
    r = await expenses_client.post(CATS, json={"name": "Coffee", "emoji": "☕"})
    assert r.status_code == 403


async def test_create_appends_a_custom_category(expenses_client, custom_on):
    r = await expenses_client.post(CATS, json={"name": "  Coffee ", "emoji": "☕"})
    assert r.status_code == 201
    made = r.json()
    assert made["name"] == "Coffee" and made["emoji"] == "☕" and made["is_default"] is False
    assert made["key"].startswith("c") and len(made["key"]) == 9
    assert [c["key"] for c in (await expenses_client.get(CATS)).json()][-1] == made["key"]
    assert (await expenses_client.post(EXPENSES, json=lunch(category=made["key"]))).status_code == 201


async def test_a_custom_category_needs_a_name(expenses_client, custom_on):
    assert (await expenses_client.post(CATS, json={"name": None, "emoji": "☕"})).status_code == 422
    made = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()
    assert (await expenses_client.put(f"{CATS}/{made['key']}", json={"name": None, "emoji": None})).status_code == 422


async def test_the_cap_is_fifty(expenses_client, custom_on):
    for i in range(50 - 7):
        assert (await expenses_client.post(CATS, json={"name": f"C{i}", "emoji": None})).status_code == 201
    assert (await expenses_client.post(CATS, json={"name": "One too many", "emoji": None})).status_code == 409


async def test_put_renames_a_default_and_null_restores_it(expenses_client):
    renamed = await expenses_client.put(f"{CATS}/food", json={"name": "Ăn uống ngoài", "emoji": "🍜"})
    assert renamed.json() == {"key": "food", "name": "Ăn uống ngoài", "emoji": "🍜", "is_default": True}
    back = await expenses_client.put(f"{CATS}/food", json={"name": None, "emoji": None})
    assert back.json() == {"key": "food", "name": None, "emoji": None, "is_default": True}
    assert (await expenses_client.put(f"{CATS}/nope", json={"name": "x", "emoji": None})).status_code == 404


async def test_other_cannot_be_deleted_but_can_be_renamed(expenses_client):
    assert (await expenses_client.delete(f"{CATS}/other")).status_code == 409
    assert (await expenses_client.put(f"{CATS}/other", json={"name": "Lặt vặt", "emoji": None})).status_code == 200


async def test_delete_moves_every_month_into_other_then_restore_moves_them_back(expenses_client):
    sept = (await expenses_client.post(EXPENSES, json=lunch(spent_on="2026-09-03"))).json()
    octo = (await expenses_client.post(EXPENSES, json=lunch())).json()
    bills = (await expenses_client.post(EXPENSES, json=lunch(category="bills"))).json()
    deleted = await expenses_client.delete(f"{CATS}/food")
    assert deleted.status_code == 200
    body = deleted.json()
    assert body["category"]["key"] == "food" and body["position"] == 0 and body["moved_limits"] == []
    assert sorted(body["moved_expense_ids"]) == sorted([sept["id"], octo["id"]])
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert {i["id"]: i["category"] for i in month["items"]} == {octo["id"]: "other", bills["id"]: "bills"}
    assert "food" not in [c["key"] for c in month["categories"]]
    # A key that is gone is refused for new writes.
    assert (await expenses_client.post(EXPENSES, json=lunch())).status_code == 422

    restored = await expenses_client.post(f"{CATS}/food/restore", json=body)
    assert restored.status_code == 200 and restored.json()["key"] == "food"
    assert [c["key"] for c in (await expenses_client.get(CATS)).json()] == DEFAULT_KEYS
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert {i["id"]: i["category"] for i in month["items"]} == {octo["id"]: "food", bills["id"]: "bills"}
    assert (await expenses_client.post(f"{CATS}/food/restore", json=body)).status_code == 404  # once


async def test_restore_leaves_an_expense_recategorised_meanwhile(expenses_client):
    row = (await expenses_client.post(EXPENSES, json=lunch())).json()
    body = (await expenses_client.delete(f"{CATS}/food")).json()
    await expenses_client.patch(f"{EXPENSES}/{row['id']}", json={"category": "bills"})
    await expenses_client.post(f"{CATS}/food/restore", json=body)
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert month["items"][0]["category"] == "bills"


async def test_restore_only_takes_what_this_user_deleted(expenses_client, entitled_user):
    body = (await expenses_client.delete(f"{CATS}/food")).json()
    other = await entitled_user("dev-expenses-2")
    assert (await expenses_client.post(f"{CATS}/food/restore", json=body, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{CATS}/bills/restore", json=body)).status_code == 404  # key mismatch


async def test_undoing_an_expense_delete_after_its_category_went_lands_in_other(expenses_client):
    row = (await expenses_client.post(EXPENSES, json=lunch())).json()
    gone = (await expenses_client.delete(f"{EXPENSES}/{row['id']}")).json()
    await expenses_client.delete(f"{CATS}/food")
    restored = await expenses_client.post(
        f"{EXPENSES}/{row['id']}/restore", json=lunch() | {"spent_on": gone["spent_on"]}
    )
    assert restored.status_code == 200 and restored.json()["category"] == "other"


async def _deleted_food(client) -> dict:
    return (await client.delete(f"{CATS}/food")).json()


async def _still_restorable(client, body: dict) -> None:
    restored = await client.post(f"{CATS}/food/restore", json=body)
    assert restored.status_code == 200 and restored.json()["key"] == "food"


async def test_restore_refuses_a_custom_key_while_the_switch_is_off_and_keeps_the_undo(expenses_client):
    body = await _deleted_food(expenses_client)
    forged = body | {"category": body["category"] | {"key": "cabcd1234"}}
    r = await expenses_client.post(f"{CATS}/cabcd1234/restore", json=forged)
    assert r.status_code == 403 and r.json()["error"]["code"] == "expenses_custom_categories_off"
    await _still_restorable(expenses_client, body)


@pytest.mark.parametrize("name", ["x" * 41, "   "])
async def test_restore_refuses_a_bad_name_and_keeps_the_undo(expenses_client, name):
    body = await _deleted_food(expenses_client)
    forged = body | {"category": body["category"] | {"name": name}}
    assert (await expenses_client.post(f"{CATS}/food/restore", json=forged)).status_code == 422
    await _still_restorable(expenses_client, body)


async def test_restore_refuses_a_key_that_is_live_and_keeps_the_undo(expenses_client, custom_on):
    body = await _deleted_food(expenses_client)
    await expenses_client.put(f"{CATS}/bills", json={"name": "Rent", "emoji": None})
    forged = body | {"category": body["category"] | {"key": "bills"}}
    r = await expenses_client.post(f"{CATS}/bills/restore", json=forged)
    assert r.status_code == 404
    await _still_restorable(expenses_client, body)


BUDGETS = "/v1/apps/expenses/budgets"


async def put_budget(client, month: str, **limits: str) -> None:
    keys = [c["key"] for c in (await client.get(CATS)).json()]
    body = {"limits": {k: limits.get(k, "0") for k in keys}}
    assert (await client.put(f"{BUDGETS}/VND", params={"month": month}, json=body)).status_code == 200


async def limits(client, month: str) -> dict[str, str]:
    [b] = (await client.get(EXPENSES, params={"month": month})).json()["budgets"]
    return {r["category"]: r["limit"] for r in b["rows"]}


async def test_deleting_a_category_folds_its_limit_into_other_in_every_version(expenses_client, custom_on):
    coffee = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()["key"]
    await put_budget(expenses_client, "2026-09", **{coffee: "100", "other": "50"})
    await put_budget(expenses_client, "2026-10", **{coffee: "200", "other": "50"})
    gone = (await expenses_client.delete(f"{CATS}/{coffee}")).json()
    assert sorted((m["from_month"], m["amount"]) for m in gone["moved_limits"]) == [
        ("2026-09", "100"),
        ("2026-10", "200"),
    ]
    assert (await limits(expenses_client, "2026-09"))["other"] == "150"
    assert (await limits(expenses_client, "2026-10"))["other"] == "250"
    restored = await expenses_client.post(f"{CATS}/{coffee}/restore", json=gone)
    assert restored.status_code == 200
    october = await limits(expenses_client, "2026-10")
    assert october[coffee] == "200" and october["other"] == "50"


async def test_undo_never_drops_other_below_zero(expenses_client, custom_on):
    coffee = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()["key"]
    await put_budget(expenses_client, "2026-10", **{coffee: "200", "other": "50"})
    gone = (await expenses_client.delete(f"{CATS}/{coffee}")).json()
    await put_budget(expenses_client, "2026-10", other="100")  # Other lowered in between
    await expenses_client.post(f"{CATS}/{coffee}/restore", json=gone)
    october = await limits(expenses_client, "2026-10")
    assert october["other"] == "0" and october[coffee] == "200"


async def test_restore_refuses_a_negative_moved_limit(expenses_client, custom_on):
    coffee = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()["key"]
    await put_budget(expenses_client, "2026-10", **{coffee: "200"})
    gone = (await expenses_client.delete(f"{CATS}/{coffee}")).json()
    gone["moved_limits"][0]["amount"] = "-5"
    assert (await expenses_client.post(f"{CATS}/{coffee}/restore", json=gone)).status_code == 422
