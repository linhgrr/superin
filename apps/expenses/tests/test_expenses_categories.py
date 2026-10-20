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


@pytest.mark.skip("PUT lands in Task 2")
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
