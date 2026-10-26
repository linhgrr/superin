import sys

import pytest

from server.tests.conftest import auth_headers

BASE = "/v1/apps/shopping/items"
OTHER = "dev-shopping-other"
ZERO = "0" * 24


def models():
    return sys.modules["superin_apps.shopping.service.models"]


def item(name: str, aisle: str = "other", **extra) -> dict:
    return {"name": name, "aisle": aisle} | extra


async def add(client, *items: dict, headers: dict | None = None):
    return await client.post(BASE, json={"items": list(items)}, headers=headers)


async def added_ids(client, *items: dict, headers: dict | None = None) -> list[str]:
    resp = await add(client, *items, headers=headers)
    assert resp.status_code == 200, resp.text
    return resp.json()["added"]


async def listed(client, headers: dict | None = None) -> list[dict]:
    resp = await client.get(BASE, headers=headers)
    assert resp.status_code == 200
    return resp.json()["items"]


async def test_an_add_lists_new_items_unchecked_in_the_order_asked(shopping_client):
    resp = await add(
        shopping_client,
        item("Eggs", "dairy_eggs", quantity="2 dozen"),
        item("Milk", "dairy_eggs"),
        item("Bread", "bakery"),
    )
    assert resp.status_code == 200
    result = resp.json()
    assert result["already_listed"] == [] and result["restored"] == []
    rows = await listed(shopping_client)
    assert [r["id"] for r in rows] == result["added"]
    assert [(r["name"], r["quantity"], r["aisle"], r["checked"]) for r in rows] == [
        ("Eggs", "2 dozen", "dairy_eggs", False),
        ("Milk", None, "dairy_eggs", False),
        ("Bread", None, "bakery", False),
    ]


async def test_an_unchecked_match_is_already_listed_and_a_checked_one_comes_back_keeping_its_aisle(shopping_client):
    c = shopping_client
    milk, bread = await added_ids(c, item("Milk", "dairy_eggs"), item("Bread", "bakery"))
    assert (await c.patch(f"{BASE}/{bread}", json={"checked": True})).status_code == 200

    again = await add(c, item("  MILK ", "drinks"), item("bread", "other"))

    assert again.json() == {"added": [], "already_listed": [milk], "restored": [bread]}
    rows = {r["id"]: r for r in await listed(c)}
    assert len(rows) == 2
    assert (rows[bread]["name"], rows[bread]["aisle"], rows[bread]["checked"]) == ("Bread", "bakery", False)
    assert rows[milk]["aisle"] == "dairy_eggs"


async def test_a_restored_item_takes_a_newly_given_quantity_and_keeps_its_own_otherwise(shopping_client):
    c = shopping_client
    (bread,) = await added_ids(c, item("Bread", "bakery", quantity="1"))
    await c.patch(f"{BASE}/{bread}", json={"checked": True})
    await add(c, item("bread", "bakery", quantity="2 loaves"))
    assert (await listed(c))[0]["quantity"] == "2 loaves"

    await c.patch(f"{BASE}/{bread}", json={"checked": True})
    await add(c, item("bread", "bakery"))
    assert (await listed(c))[0]["quantity"] == "2 loaves"


async def test_an_add_fills_a_blank_quantity_keeps_a_set_one_and_still_answers_ids_only(shopping_client):
    # Audit A2 §2.1-§2.2: the shared add_items fills a blank quantity and never overwrites one; POST's result stays ids.
    c = shopping_client
    milk, eggs = await added_ids(c, item("Milk", "dairy_eggs"), item("Eggs", "dairy_eggs", quantity="6"))
    again = await add(c, item("milk", "dairy_eggs", quantity="2"), item("eggs", "dairy_eggs", quantity="12"))
    assert again.json() == {"added": [], "already_listed": [milk, eggs], "restored": []}
    assert {r["id"]: r["quantity"] for r in await listed(c)} == {milk: "2", eggs: "6"}


async def test_the_same_name_twice_in_one_add_is_one_item_spelled_as_first_asked(shopping_client):
    ids = await added_ids(shopping_client, item("Eggs", "dairy_eggs"), item("eggs ", "other"))
    assert len(ids) == 1
    assert [(r["name"], r["aisle"]) for r in await listed(shopping_client)] == [("Eggs", "dairy_eggs")]


@pytest.mark.parametrize(("count", "status"), [(1, 200), (30, 200), (31, 422), (0, 422)])
async def test_an_add_takes_one_to_thirty_items(shopping_client, count, status):
    resp = await add(shopping_client, *[item(f"thing {n}") for n in range(count)])
    assert resp.status_code == status
    assert len(await listed(shopping_client)) == (count if status == 200 else 0)


@pytest.mark.parametrize(
    "bad",
    [
        {"name": ""},
        {"name": "   "},
        {"name": "x" * 81},
        {"name": "Eggs", "quantity": "x" * 41},
        {"name": "Eggs", "aisle": "garden"},
        {"name": "Eggs", "aisle": None},
    ],
)
async def test_a_bad_item_refuses_the_whole_add(shopping_client, bad):
    resp = await add(shopping_client, item("Milk"), {"aisle": "other"} | bad)
    assert resp.status_code == 422
    assert await listed(shopping_client) == []


async def test_names_and_quantities_are_trimmed_and_a_blank_quantity_is_none(shopping_client):
    await add(shopping_client, item("  Eggs  ", quantity="  2 dozen "), item("Milk", quantity="   "))
    assert [(r["name"], r["quantity"]) for r in await listed(shopping_client)] == [
        ("Eggs", "2 dozen"),
        ("Milk", None),
    ]


async def test_the_list_holds_300_items_and_refuses_a_new_one_past_that(shopping_client, shopping_user):
    c = shopping_client
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(299)])
    assert (await add(c, item("one more"))).status_code == 200

    full = await add(c, item("the 301st"), item("thing 3"))
    assert full.status_code == 409 and full.json()["error"]["code"] == "shopping_list_full"
    # Names already listed add nothing, so they still go through at the cap.
    again = await add(c, item("thing 3"), item("ONE MORE"))
    assert again.status_code == 200 and again.json()["added"] == []
    assert len(await listed(c)) == 300


async def test_patch_sets_only_what_it_is_sent(shopping_client):
    c = shopping_client
    (eggs,) = await added_ids(c, item("Eggs", "dairy_eggs", quantity="6"))

    checked = (await c.patch(f"{BASE}/{eggs}", json={"checked": True})).json()
    assert (checked["name"], checked["quantity"], checked["aisle"], checked["checked"]) == (
        "Eggs",
        "6",
        "dairy_eggs",
        True,
    )
    renamed = (await c.patch(f"{BASE}/{eggs}", json={"name": " Free-range eggs ", "aisle": "other"})).json()
    assert (renamed["name"], renamed["aisle"], renamed["quantity"], renamed["checked"]) == (
        "Free-range eggs",
        "other",
        "6",
        True,
    )
    # A blank or null quantity clears it; leaving it out leaves it.
    assert (await c.patch(f"{BASE}/{eggs}", json={"quantity": ""})).json()["quantity"] is None
    assert (await c.patch(f"{BASE}/{eggs}", json={"quantity": "12"})).json()["quantity"] == "12"
    assert (await c.patch(f"{BASE}/{eggs}", json={"quantity": None})).json()["quantity"] is None
    unchanged = await c.patch(f"{BASE}/{eggs}", json={})
    assert unchanged.status_code == 200 and unchanged.json()["name"] == "Free-range eggs"


@pytest.mark.parametrize(
    "bad",
    [{"name": ""}, {"name": "x" * 81}, {"quantity": "x" * 41}, {"aisle": "garden"}, {"checked": "maybe"}],
)
async def test_a_bad_patch_is_refused(shopping_client, bad):
    (eggs,) = await added_ids(shopping_client, item("Eggs"))
    assert (await shopping_client.patch(f"{BASE}/{eggs}", json=bad)).status_code == 422


async def test_delete_answers_the_row_and_restore_brings_back_exactly_it(shopping_client):
    c = shopping_client
    (eggs,) = await added_ids(c, item("Eggs", "dairy_eggs", quantity="6"))
    await c.patch(f"{BASE}/{eggs}", json={"checked": True})

    deleted = await c.delete(f"{BASE}/{eggs}")

    assert deleted.status_code == 200
    row = deleted.json()
    assert (row["id"], row["checked"], row["quantity"]) == (eggs, True, "6")
    assert await listed(c) == []
    restored = await c.post(f"{BASE}/{eggs}/restore", json=row)
    assert restored.status_code == 200 and restored.json() == row
    assert await listed(c) == [row]


async def test_restore_is_404_unless_this_user_deleted_the_row(shopping_client, installed_user):
    c = shopping_client
    (eggs,) = await added_ids(c, item("Eggs"))
    row = (await listed(c))[0]
    assert (await c.post(f"{BASE}/{eggs}/restore", json=row)).status_code == 404  # still live
    assert (await c.post(f"{BASE}/{ZERO}/restore", json=row)).status_code == 404  # never existed

    deleted = (await c.delete(f"{BASE}/{eggs}")).json()
    other = await installed_user(OTHER)
    assert (await c.post(f"{BASE}/{eggs}/restore", json=deleted, headers=other)).status_code == 404
    assert (await c.post(f"{BASE}/{eggs}/restore", json=deleted)).status_code == 200
    assert (await c.post(f"{BASE}/{eggs}/restore", json=deleted)).status_code == 404  # restored already
    assert (await c.post(f"{BASE}/garbage/restore", json=deleted)).status_code == 422


@pytest.mark.parametrize("item_id", [ZERO, "garbage"])
async def test_an_unknown_id_is_shopping_not_found(shopping_client, item_id):
    for resp in [
        await shopping_client.patch(f"{BASE}/{item_id}", json={"checked": True}),
        await shopping_client.patch(f"{BASE}/{item_id}", json={}),
        await shopping_client.delete(f"{BASE}/{item_id}"),
    ]:
        assert resp.status_code == 404 and resp.json()["error"]["code"] == "shopping_not_found"


async def test_clear_checked_removes_only_the_callers_bought_items(shopping_client, installed_user):
    c = shopping_client
    other = await installed_user(OTHER)
    mine = await added_ids(c, item("Eggs"), item("Milk"), item("Bread"))
    (theirs,) = await added_ids(c, item("Eggs"), headers=other)
    for item_id in mine[:2]:
        await c.patch(f"{BASE}/{item_id}", json={"checked": True})
    await c.patch(f"{BASE}/{theirs}", json={"checked": True}, headers=other)

    cleared = await c.post(f"{BASE}/clear-checked")

    assert cleared.status_code == 200 and cleared.json() == {"removed": 2}
    assert [r["id"] for r in await listed(c)] == [mine[2]]
    assert [(r["id"], r["checked"]) for r in await listed(c, other)] == [(theirs, True)]
    assert (await c.post(f"{BASE}/clear-checked")).json() == {"removed": 0}


async def test_another_user_never_sees_or_changes_my_items(shopping_client, installed_user):
    c = shopping_client
    (eggs,) = await added_ids(c, item("Eggs"))
    other = await installed_user(OTHER)

    assert await listed(c, other) == []
    assert (await c.patch(f"{BASE}/{eggs}", json={"checked": True}, headers=other)).status_code == 404
    assert (await c.delete(f"{BASE}/{eggs}", headers=other)).status_code == 404
    # The same name on their list is theirs, not "already listed".
    assert len(await added_ids(c, item("eggs"), headers=other)) == 1
    assert [(r["id"], r["checked"]) for r in await listed(c)] == [(eggs, False)]


async def test_routes_need_the_app_installed(shopping_client):
    resp = await shopping_client.get(BASE, headers=auth_headers(user_id="dev-not-installed"))
    assert resp.status_code == 403


async def test_the_shapes_codegen_reads_are_plain_and_say_what_is_required(shopping_client):
    # What codegen reads (Task 4): one schema per model, never an -Input/-Output pair, and
    # ShoppingItemOut requires quantity, so /restore's body always carries it, null included.
    schemas = (await shopping_client.get("/openapi.json")).json()["components"]["schemas"]
    names = {
        "ShoppingAdd",
        "ShoppingAddResult",
        "ShoppingCleared",
        "ShoppingItemIn",
        "ShoppingItemOut",
        "ShoppingItemPatch",
        "ShoppingItems",
    }
    assert names <= set(schemas)
    assert not [name for name in schemas if name.startswith("Shopping") and "-" in name]
    assert set(schemas["ShoppingItemOut"]["required"]) == {"id", "name", "quantity", "aisle", "checked", "created_at"}
    assert set(schemas["ShoppingItemIn"]["required"]) == {"name", "aisle"}
    assert "required" not in schemas["ShoppingItemPatch"]
