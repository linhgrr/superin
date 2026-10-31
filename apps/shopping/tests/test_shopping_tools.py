import json
import sys

import pytest

from server.agent.dispatch import dispatch
from server.sdk import HINTS, SEARCH_MISS, AppContext, exists, not_found
from server.tests.confirming import confirmed, in_chat, refusals

OTHER = "dev-shopping-other"
ZERO = "0" * 24


def models():
    return sys.modules["superin_apps.shopping.service.models"]


@pytest.fixture
def tools(shopping_client):
    """The plugin's tools module, loaded by the app the client runs."""
    return sys.modules["superin_apps.shopping.service.tools"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="shopping")


def thing(name: str, aisle: str = "other", **extra) -> dict:
    return {"name": name, "aisle": aisle} | extra


async def add(tools, c: AppContext, *items: dict):
    """shopping.add as the agent calls it: through dispatch, so the items arrive validated, as models."""
    result = await dispatch(tools.shopping_add.__tool__, c, {"items": list(items)})
    assert result.ok, result.serialized
    return result


async def stored(user_id: str) -> dict[str, str | None]:
    m = models()
    return {i.name: i.quantity for i in await m.ShoppingItem.find(m.ShoppingItem.user_id == user_id).to_list()}


async def test_three_items_are_added_and_the_card_lists_them(tools, shopping_user):
    result = await add(
        tools,
        ctx(shopping_user),
        thing("Eggs", "dairy_eggs"),
        thing("Milk", "dairy_eggs"),
        thing("Bread", "bakery"),
    )

    added = result.payload["added"]
    assert [(a["name"], a["quantity"]) for a in added] == [("Eggs", None), ("Milk", None), ("Bread", None)]
    assert result.payload["already_listed"] == [] and result.payload["restored"] == []
    card = result.card
    assert card.app_id == "shopping" and card.title == "Eggs, Milk, Bread" and card.id
    assert card.params == {
        "event": "added",
        "count": "3",
        "i0": f"{added[0]['id']}:Eggs",
        "i1": f"{added[1]['id']}:Milk",
        "i2": f"{added[2]['id']}:Bread",
    }


async def test_a_name_with_a_colon_or_comma_packs_whole_after_its_24_char_id(tools, shopping_user):
    result = await add(tools, ctx(shopping_user), thing("Milk: 2%, organic", "dairy_eggs"))
    packed = result.card.params["i0"]
    assert packed[:24] == result.payload["added"][0]["id"]
    assert packed[24] == ":" and packed[25:] == "Milk: 2%, organic"


async def test_eleven_items_show_eight_rows_and_count_eleven(tools, shopping_user):
    result = await add(tools, ctx(shopping_user), *[thing(f"thing {n}") for n in range(11)])
    params = result.card.params
    assert params["count"] == "11"
    assert sorted(k for k in params if k.startswith("i")) == [f"i{n}" for n in range(8)]
    assert len(params) == 10
    assert params["i7"].endswith(":thing 7")


async def test_thirty_80_char_names_stay_within_the_card_bounds(tools, shopping_user):
    names = [f"{n:02d}" + "x" * 78 for n in range(30)]
    result = await add(tools, ctx(shopping_user), *[thing(n, "pantry") for n in names])
    # ChatCard refuses more than 10 keys or a value over 200; the card would then be None.
    card = result.card
    assert len(card.params) == 10 and all(len(v) <= 200 for v in card.params.values())
    assert len(card.title) == 200 and card.title.startswith(names[0] + ", " + names[1])


async def test_already_listed_and_restored_are_reported_and_the_card_shows_only_what_is_new(tools, shopping_user):
    c = ctx(shopping_user)
    first = (await add(tools, c, thing("Milk", "dairy_eggs"), thing("Bread", "bakery"))).payload["added"]
    milk, bread = (a["id"] for a in first)
    await tools.shopping_check(c, item_ids=[bread])

    result = await add(tools, c, thing("milk", "drinks"), thing("BREAD"), thing("Eggs", "dairy_eggs"))

    assert result.payload["already_listed"] == [{"id": milk, "name": "Milk", "quantity": None}]
    assert result.payload["restored"] == [{"id": bread, "name": "Bread", "quantity": None}]
    eggs = result.payload["added"][0]["id"]
    assert result.card.params == {"event": "added", "count": "2", "i0": f"{bread}:Bread", "i1": f"{eggs}:Eggs"}
    assert result.card.title == "Bread, Eggs"


async def test_an_add_of_names_all_on_the_list_says_so_and_still_draws_them(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]

    result = await add(tools, c, thing("milk", "dairy_eggs"))

    assert result.payload["added"] == [] and result.payload["restored"] == []
    assert result.card.params == {"event": "added", "count": "0", "i0": f"{milk}:Milk"}


async def test_an_accent_twin_is_already_listed(tools, shopping_user):
    # The add guard folds (tool contract v2 §3.3): "dau  PHU" is the "Đậu phụ" already on the list.
    c = ctx(shopping_user)
    tofu = (await add(tools, c, thing("Đậu phụ"))).payload["added"][0]["id"]
    result = await add(tools, c, thing("dau  PHU"))
    assert result.payload["added"] == []
    assert result.payload["already_listed"] == [{"id": tofu, "name": "Đậu phụ", "quantity": None}]


async def test_a_marked_name_is_not_another_marked_word_already_listed(tools, shopping_user):
    # Bơ (butter) is bought; Bò (beef) is a new item, not a restore of the butter.
    c = ctx(shopping_user)
    butter = (await add(tools, c, thing("Bơ"))).payload["added"][0]["id"]
    await tools.shopping_check(c, item_ids=[butter])
    result = await add(tools, c, thing("Bò"))
    assert [a["name"] for a in result.payload["added"]] == ["Bò"] and result.payload["restored"] == []
    assert sorted(await stored(shopping_user)) == ["Bò", "Bơ"]


async def test_add_keeps_a_quantity_that_is_not_in_the_message(tools, shopping_user):
    # Contract v2 §3.4: no evidence check reads the message; the description says never make one up.
    result = await add(
        tools,
        ctx(shopping_user),
        thing("eggs", "dairy_eggs", quantity="12"),
        thing("milk", "dairy_eggs", quantity="1 litre"),
    )
    assert await stored(shopping_user) == {"eggs": "12", "milk": "1 litre"}
    assert [a["quantity"] for a in result.payload["added"]] == ["12", "1 litre"]


async def test_an_add_of_none_or_31_or_a_bad_aisle_is_refused_before_the_tool_runs(tools, shopping_user):
    c = ctx(shopping_user)
    for items in ([], [thing(f"t{n}") for n in range(31)]):
        result = await dispatch(tools.shopping_add.__tool__, c, {"items": items})
        assert not result.ok and result.error_code == "tool_invalid_arguments"
    bad = await dispatch(tools.shopping_add.__tool__, c, {"items": [thing("Eggs", "garden")]})
    assert json.loads(bad.serialized)["fields"] == ["items.0.aisle"]
    assert await stored(shopping_user) == {}


async def test_a_full_list_refuses_the_add_with_no_card(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(300)])
    result = await dispatch(tools.shopping_add.__tool__, ctx(shopping_user), {"items": [thing("one more")]})
    # A returned error is a failed call (contract v2 §1.2), and a failed call has no card.
    assert result.ok is False and result.error_code == "list_full"
    assert result.payload == {"error": "list_full"} and result.card is None


async def test_list_groups_what_is_left_to_buy_by_aisle_in_shelf_order(tools, shopping_user):
    c = ctx(shopping_user)
    added = (
        await add(
            tools,
            c,
            thing("Soap", "household"),
            thing("Apples", "produce"),
            thing("Milk", "dairy_eggs", quantity="2"),
            thing("Pears", "produce"),
        )
    ).payload["added"]
    await tools.shopping_check(c, item_ids=[added[0]["id"]])

    listed = await tools.shopping_list(c)

    assert list(listed["aisles"]) == ["produce", "dairy_eggs"]
    assert [i["name"] for i in listed["aisles"]["produce"]] == ["Apples", "Pears"]
    assert listed["aisles"]["dairy_eggs"] == [{"id": added[2]["id"], "name": "Milk", "quantity": "2", "checked": False}]
    assert listed["total"] == 3
    everything = await tools.shopping_list(c, include_checked=True)
    assert list(everything["aisles"]) == ["produce", "dairy_eggs", "household"]
    assert everything["aisles"]["household"][0]["checked"] is True


async def test_list_returns_at_most_50_and_says_how_many_more(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(53)])
    listed = await tools.shopping_list(ctx(shopping_user))
    assert len(listed["aisles"]["other"]) == 50 and listed["total"] == 53


async def test_q_finds_an_item_past_the_50th_ignoring_case_and_marks(tools, shopping_user):
    """Tool contract v2 §6: the search runs over the whole list, not the 50 a plain list shows."""
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(60)])
    eggs = await m.ShoppingItem(user_id=shopping_user, name="Trứng gà", aisle="dairy_eggs").insert()

    found = await tools.shopping_list(ctx(shopping_user), q="TRUNG")

    assert found == {
        "aisles": {"dairy_eggs": [{"id": str(eggs.id), "name": "Trứng gà", "quantity": None, "checked": False}]},
        "total": 1,
    }


async def test_q_skips_bought_items_unless_they_are_asked_for(tools, shopping_user):
    m = models()
    await m.ShoppingItem(user_id=shopping_user, name="Sữa tươi", checked=True).insert()
    await m.ShoppingItem(user_id=shopping_user, name="Sữa chua").insert()

    to_buy = await tools.shopping_list(ctx(shopping_user), q="sua")
    everything = await tools.shopping_list(ctx(shopping_user), include_checked=True, q="sua")

    assert [row["name"] for row in to_buy["aisles"]["other"]] == ["Sữa chua"]
    assert sorted(row["name"] for row in everything["aisles"]["other"]) == ["Sữa chua", "Sữa tươi"]


async def test_a_q_that_matches_nothing_lists_the_newest_to_buy_with_the_search_hint(tools, shopping_user):
    m = models()
    milk = await m.ShoppingItem(user_id=shopping_user, name="Sữa").insert()

    missed = await tools.shopping_list(ctx(shopping_user), q="bánh mì")

    assert missed == not_found(
        "item", [{"id": str(milk.id), "name": "Sữa", "quantity": None, "checked": False}], hint=SEARCH_MISS
    )


async def test_a_blank_q_is_refused_before_the_tool_runs(tools, shopping_user):
    result = await dispatch(tools.shopping_list.__tool__, ctx(shopping_user), {"q": "  "})

    assert not result.ok


async def test_a_check_with_one_stale_id_still_ticks_the_others_and_lists_candidates(tools, shopping_user):
    c = ctx(shopping_user)
    added = (await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"]
    milk, eggs = (a["id"] for a in added)

    out = await tools.shopping_check(c, item_ids=[milk, milk, ZERO, "garbage"])

    # Per id (spec §3.2): the milk is ticked; the candidates are read after the write, so it is not offered again.
    assert out == {
        "updated": [{"id": milk, "name": "Milk", "quantity": None}],
        "not_found": [ZERO, "garbage"],
        "candidates": [{"id": eggs, "name": "Eggs", "quantity": None, "checked": False}],
        "hint": HINTS["item"],
    }
    assert [i["name"] for i in (await tools.shopping_list(c))["aisles"]["dairy_eggs"]] == ["Eggs"]
    back = await tools.shopping_check(c, item_ids=[milk], checked=False)
    assert back == {"updated": [{"id": milk, "name": "Milk", "quantity": None}], "not_found": []}
    assert len((await tools.shopping_list(c))["aisles"]["dairy_eggs"]) == 2


async def test_a_check_whose_every_id_misses_writes_nothing_and_lists_the_newest_to_buy(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(25)])
    await m.ShoppingItem(user_id=shopping_user, name="bought", checked=True).insert()
    c = ctx(shopping_user)
    out = await tools.shopping_check(c, item_ids=[ZERO, "garbage"])
    assert (out["error"], out["entity"], out["total"], out["ids"]) == ("not_found", "item", 25, [ZERO, "garbage"])
    assert out["hint"] == HINTS["item"]
    # The newest 20 still to buy; the bought one is no candidate.
    assert [r["name"] for r in out["candidates"]] == [f"thing {n}" for n in range(24, 4, -1)]
    assert set(out["candidates"][0]) == {"id", "name", "quantity", "checked"}
    assert (await tools.shopping_list(c))["total"] == 25
    assert len((await tools.shopping_list(c))["aisles"]["other"]) == 25


async def test_remove_asks_first_then_deletes_the_items_the_user_agreed_to(tools, shopping_user):
    c = ctx(shopping_user)
    rows = (await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"]
    milk, eggs = rows[0]["id"], rows[1]["id"]
    asked = await tools.shopping_delete(in_chat(c, "t1"), item_ids=[eggs, milk])
    expected = [{"id": eggs, "name": "Eggs", "quantity": None}, {"id": milk, "name": "Milk", "quantity": None}]
    assert (asked["error"], asked["target"]) == ("confirm_needed", {"items": expected})
    assert [r["error"] for r in await refusals(tools.shopping_delete, c, item_ids=[eggs])] == ["confirm_needed"] * 2
    assert await stored(shopping_user) == {"Milk": None, "Eggs": None}
    assert await confirmed(tools.shopping_delete, c, item_ids=[eggs, milk]) == {"deleted": expected}
    assert await stored(shopping_user) == {}


async def test_remove_with_an_unknown_id_removes_nothing_and_lists_the_misses(tools, shopping_user):
    # Plan ruling 13: a half-matched request is no request to confirm.
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    candidate = {"id": milk, "name": "Milk", "quantity": None, "checked": False}
    assert await tools.shopping_delete(c, item_ids=[milk, ZERO]) == not_found("item", [candidate]) | {"ids": [ZERO]}
    assert await stored(shopping_user) == {"Milk": None}


async def test_clear_checked_removes_only_the_callers_bought_items(tools, shopping_user):
    me, other = ctx(shopping_user), ctx(OTHER)
    mine = (await add(tools, me, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"]
    theirs = (await add(tools, other, thing("Milk", "dairy_eggs"))).payload["added"]
    await tools.shopping_check(me, item_ids=[mine[0]["id"]])
    await tools.shopping_check(other, item_ids=[theirs[0]["id"]])

    assert await confirmed(tools.shopping_clear_checked, me) == {"deleted": 1}

    assert await stored(shopping_user) == {"Eggs": None}
    assert await stored(OTHER) == {"Milk": None}


async def test_another_user_can_neither_check_nor_remove_my_items(tools, shopping_user):
    mine = (await add(tools, ctx(shopping_user), thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    other = ctx(OTHER)

    assert await tools.shopping_check(other, item_ids=[mine]) == not_found("item", []) | {"ids": [mine]}
    assert await tools.shopping_delete(other, item_ids=[mine]) == not_found("item", []) | {"ids": [mine]}
    assert (await tools.shopping_list(other))["aisles"] == {}
    assert [i["checked"] for i in (await tools.shopping_list(ctx(shopping_user)))["aisles"]["dairy_eggs"]] == [False]


async def test_check_and_remove_take_one_to_fifty_ids(tools, shopping_user):
    for ids in ([], [ZERO] * 51):
        for fn in (tools.shopping_check, tools.shopping_delete):
            result = await dispatch(fn.__tool__, ctx(shopping_user), {"item_ids": ids})
            assert result.error_code == "tool_invalid_arguments"


async def test_the_add_description_steers_the_model(tools):
    description = tools.shopping_add.__tool__.description
    assert "Split the user's message into one item per thing to buy" in description
    assert "pick the aisle a supermarket would shelve it in" in description
    assert "exactly as the user typed it" in description and "never make one up" in description
    assert (
        "An already_listed item keeps a quantity it already had; one listed without a quantity takes this add's."
        " When its row has requested, the user asked for a different amount: ask with chat.ask, naming what is listed,"
        " whether they mean that many in all or that many more, then change it with shopping.update. Never add the"
        " amounts together yourself. list_full means the list holds 300"
        " items and nothing was added: ask the user to clear bought items."
    ) in description
    update = tools.shopping_update.__tool__.description
    assert update.startswith(
        "Change one item on the shopping list by its id (from shopping.list or shopping.add's result): its name or its"
        " quantity."
    )
    for phrase in ("exactly as the user typed it", "clear_quantity=true removes it", "quantity_and_clear", "exists"):
        assert phrase in update, phrase
    assert "not_found lists the newest items still to buy as candidates" in update and update.isascii()
    assert description.isascii()
    for fn in (tools.shopping_check, tools.shopping_delete):
        text = fn.__tool__.description
        assert "candidates" in text and "nothing changed" in text and text.isascii()


async def test_the_add_schema_is_a_list_of_objects_under_defs(tools):
    schema = tools.shopping_add.__tool__.params_schema
    items = schema["properties"]["items"]
    assert items["items"] == {"$ref": "#/$defs/ShoppingItemIn"}
    assert (items["minItems"], items["maxItems"]) == (1, 30)
    entry = schema["$defs"]["ShoppingItemIn"]
    assert set(entry["required"]) == {"name", "aisle"}
    assert entry["properties"]["aisle"]["enum"] == list(models().AISLES)
    # No docstring leaks into what the model reads.
    assert "description" not in entry


async def test_the_six_tools_are_registered(shopping_client):
    names = {t["name"] for t in (await shopping_client.get("/v1/debug/tools")).json()}
    assert {
        "shopping.add",
        "shopping.list",
        "shopping.update",
        "shopping.check",
        "shopping.delete",
        "shopping.clear_checked",
    } <= names


async def test_a_re_add_fills_a_blank_quantity_and_keeps_it_already_listed(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    result = await add(tools, c, thing("milk", "dairy_eggs", quantity="2 hop"))
    # Nothing is overwritten, so the add's amount is set; no requested (audit A2 §2.1).
    assert result.payload["already_listed"] == [{"id": milk, "name": "Milk", "quantity": "2 hop"}]
    assert await stored(shopping_user) == {"Milk": "2 hop"}


async def test_a_re_add_with_another_quantity_writes_nothing_and_reports_requested(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Sữa", "dairy_eggs", quantity="1 hop"))).payload["added"][0]["id"]
    result = await add(tools, c, thing("sua", "dairy_eggs", quantity="2 hop"))
    assert result.payload["already_listed"] == [{"id": milk, "name": "Sữa", "quantity": "1 hop", "requested": "2 hop"}]
    assert await stored(shopping_user) == {"Sữa": "1 hop"}
    assert result.card.params == {"event": "added", "count": "0", "i0": f"{milk}:Sữa"}
    # The same amount again, or none at all, is the plain already_listed row.
    for again in (thing("Sữa", "dairy_eggs", quantity="1 hop"), thing("Sữa", "dairy_eggs")):
        out = await add(tools, c, again)
        assert out.payload["already_listed"] == [{"id": milk, "name": "Sữa", "quantity": "1 hop"}]


async def test_update_changes_only_what_it_is_sent_and_draws_no_card(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs", quantity="1 hop"))).payload["added"][0]["id"]
    out = await tools.shopping_update(c, milk, quantity="2 hop")
    assert out == {"id": milk, "name": "Milk", "quantity": "2 hop", "checked": False}
    assert (await tools.shopping_update(c, milk, name="Fresh milk"))["quantity"] == "2 hop"
    assert (await tools.shopping_update(c, milk, clear_quantity=True))["quantity"] is None
    assert await tools.shopping_update(c, milk) == {
        "id": milk,
        "name": "Fresh milk",
        "quantity": None,
        "checked": False,
    }
    result = await dispatch(tools.shopping_update.__tool__, c, {"item_id": milk, "quantity": " 3 "})
    assert result.ok and result.card is None and result.payload["quantity"] == "3"
    assert await stored(shopping_user) == {"Fresh milk": "3"}


async def test_update_refuses_quantity_and_clear_before_anything_else(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs", quantity="1"))).payload["added"][0]["id"]
    for item_id in (milk, ZERO):
        out = await tools.shopping_update(c, item_id, quantity="2", clear_quantity=True)
        assert out == {"error": "quantity_and_clear"}
    assert await stored(shopping_user) == {"Milk": "1"}


async def test_a_rename_onto_another_item_still_to_buy_answers_exists(tools, shopping_user):
    c = ctx(shopping_user)
    added = (
        await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"), thing("Bread", "bakery"))
    ).payload["added"]
    milk, eggs, bread = (a["id"] for a in added)
    assert await tools.shopping_update(c, eggs, name="milk") == exists(
        "item", {"id": milk, "name": "Milk", "quantity": None}
    )
    # Its own name in another case, and a name only a bought item holds, are no twin.
    assert (await tools.shopping_update(c, milk, name="MILK"))["name"] == "MILK"
    await tools.shopping_check(c, item_ids=[bread])
    assert (await tools.shopping_update(c, eggs, name="bread"))["name"] == "bread"
    assert await stored(shopping_user) == {"MILK": None, "bread": None, "Bread": None}


async def test_an_update_miss_lists_the_newest_items_still_to_buy(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(25)])
    await m.ShoppingItem(user_id=shopping_user, name="bought", checked=True).insert()
    c = ctx(shopping_user)
    for wrong in (ZERO, "garbage"):
        out = await tools.shopping_update(c, wrong, quantity="2")
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "item", 25, HINTS["item"])
        assert [r["name"] for r in out["candidates"]] == [f"thing {n}" for n in range(24, 4, -1)]
    mine = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    assert await tools.shopping_update(ctx(OTHER), mine, quantity="2") == not_found("item", [])


async def test_clear_checked_asks_first_and_a_list_that_changed_asks_again(tools, shopping_user):
    c = ctx(shopping_user)
    rows = (await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"]
    # Nothing bought: nothing to ask about (plan ruling 14).
    assert await tools.shopping_clear_checked(c) == {"deleted": 0}
    await tools.shopping_check(c, item_ids=[rows[0]["id"]])
    asked = await tools.shopping_clear_checked(in_chat(c, "t1"))
    milk = {"id": rows[0]["id"], "name": "Milk", "quantity": None}
    assert (asked["error"], asked["target"]) == ("confirm_needed", {"count": 1, "items": [milk]})
    # Eggs bought after the ask: the yes was for Milk alone, so it asks again.
    await tools.shopping_check(c, item_ids=[rows[1]["id"]])
    again = await tools.shopping_clear_checked(in_chat(c, "t2", previous="t1"), confirm=asked["confirm"])
    assert (again["error"], again["target"]["count"]) == ("confirm_needed", 2)
    assert await stored(shopping_user) == {"Milk": None, "Eggs": None}


async def test_a_yes_whose_items_all_went_before_the_delete_is_the_miss(tools, shopping_user, monkeypatch):
    # Final fix round: nothing removed is not a success; the items went between the gate and the delete.
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    gate = tools.confirm_gate

    async def gate_then_gone(*args, **kwargs):
        verdict = await gate(*args, **kwargs)
        if verdict is None:
            await models().ShoppingItem.find(models().ShoppingItem.user_id == shopping_user).delete()
        return verdict

    monkeypatch.setattr(tools, "confirm_gate", gate_then_gone)
    assert await confirmed(tools.shopping_delete, c, item_ids=[milk]) == not_found("item", []) | {"ids": [milk]}
