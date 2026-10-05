import json
import sys

import pytest

from server.agent.dispatch import dispatch
from server.sdk import AppContext

OTHER = "dev-shopping-other"
ZERO = "0" * 24


def models():
    return sys.modules["superin_apps.shopping.service.models"]


@pytest.fixture
def tools(shopping_client):
    """The plugin's tools module, loaded by the app the client runs."""
    return sys.modules["superin_apps.shopping.service.tools"]


def ctx(user_id: str, message: str | None = None) -> AppContext:
    # message is the chat turn's text (AppContext.user_message); None is a call off a chat turn.
    return AppContext(user_id=user_id, app_id="shopping", user_message=message)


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
        ctx(shopping_user, "Add eggs, milk and bread"),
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


async def test_a_quantity_the_user_did_not_type_is_dropped(tools, shopping_user):
    c = ctx(shopping_user, "Add 2 dozen eggs and milk")
    result = await add(
        tools,
        c,
        thing("eggs", "dairy_eggs", quantity="2 Dozen"),
        thing("milk", "dairy_eggs", quantity="1 litre"),
    )
    assert await stored(shopping_user) == {"eggs": "2 Dozen", "milk": None}
    # The result shows the model what was kept, so it does not report a quantity it made up.
    assert [a["quantity"] for a in result.payload["added"]] == ["2 Dozen", None]


async def test_a_quantity_matches_across_case_spacing_and_vietnamese_marks(tools, shopping_user):
    c = ctx(shopping_user, "Mua 2 hộp sữa và 1kg táo")
    await add(tools, c, thing("sữa", "dairy_eggs", quantity="2 HỘP"), thing("táo", "produce", quantity="1 kg"))
    assert await stored(shopping_user) == {"sữa": "2 HỘP", "táo": "1 kg"}


async def test_off_a_chat_turn_a_quantity_is_kept(tools, shopping_user):
    await add(tools, ctx(shopping_user), thing("eggs", "dairy_eggs", quantity="6"))
    assert await stored(shopping_user) == {"eggs": "6"}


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
    result = await add(tools, ctx(shopping_user), thing("one more"))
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
    assert listed["more"] == 0
    everything = await tools.shopping_list(c, include_checked=True)
    assert list(everything["aisles"]) == ["produce", "dairy_eggs", "household"]
    assert everything["aisles"]["household"][0]["checked"] is True


async def test_list_returns_at_most_50_and_says_how_many_more(tools, shopping_user):
    m = models()
    await m.ShoppingItem.insert_many([m.ShoppingItem(user_id=shopping_user, name=f"thing {n}") for n in range(53)])
    listed = await tools.shopping_list(ctx(shopping_user))
    assert len(listed["aisles"]["other"]) == 50 and listed["more"] == 3


async def test_check_ticks_items_off_and_back_and_reports_unknown_ids(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"][0]["id"]

    out = await tools.shopping_check(c, item_ids=[milk, milk, ZERO, "garbage"])

    assert out == {"updated": [{"id": milk, "name": "Milk", "quantity": None}], "not_found": [ZERO, "garbage"]}
    assert [i["name"] for i in (await tools.shopping_list(c))["aisles"]["dairy_eggs"]] == ["Eggs"]
    await tools.shopping_check(c, item_ids=[milk], checked=False)
    assert len((await tools.shopping_list(c))["aisles"]["dairy_eggs"]) == 2


async def test_remove_deletes_items_and_reports_unknown_ids(tools, shopping_user):
    c = ctx(shopping_user)
    milk = (await add(tools, c, thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]

    assert await tools.shopping_remove(c, item_ids=[milk, ZERO]) == {
        "removed": [{"id": milk, "name": "Milk", "quantity": None}],
        "not_found": [ZERO],
    }
    assert await tools.shopping_remove(c, item_ids=[milk]) == {"removed": [], "not_found": [milk]}
    assert await stored(shopping_user) == {}


async def test_clear_checked_removes_only_the_callers_bought_items(tools, shopping_user):
    me, other = ctx(shopping_user), ctx(OTHER)
    mine = (await add(tools, me, thing("Milk", "dairy_eggs"), thing("Eggs", "dairy_eggs"))).payload["added"]
    theirs = (await add(tools, other, thing("Milk", "dairy_eggs"))).payload["added"]
    await tools.shopping_check(me, item_ids=[mine[0]["id"]])
    await tools.shopping_check(other, item_ids=[theirs[0]["id"]])

    assert await tools.shopping_clear_checked(me) == {"removed": 1}

    assert await stored(shopping_user) == {"Eggs": None}
    assert await stored(OTHER) == {"Milk": None}


async def test_another_user_can_neither_check_nor_remove_my_items(tools, shopping_user):
    mine = (await add(tools, ctx(shopping_user), thing("Milk", "dairy_eggs"))).payload["added"][0]["id"]
    other = ctx(OTHER)

    assert await tools.shopping_check(other, item_ids=[mine]) == {"updated": [], "not_found": [mine]}
    assert await tools.shopping_remove(other, item_ids=[mine]) == {"removed": [], "not_found": [mine]}
    assert (await tools.shopping_list(other))["aisles"] == {}
    assert [i["checked"] for i in (await tools.shopping_list(ctx(shopping_user)))["aisles"]["dairy_eggs"]] == [False]


async def test_check_and_remove_take_one_to_fifty_ids(tools, shopping_user):
    for ids in ([], [ZERO] * 51):
        for fn in (tools.shopping_check, tools.shopping_remove):
            result = await dispatch(fn.__tool__, ctx(shopping_user), {"item_ids": ids})
            assert result.error_code == "tool_invalid_arguments"


async def test_the_add_description_steers_the_model(tools):
    description = tools.shopping_add.__tool__.description
    assert "Split the user's message into one item per thing to buy" in description
    assert "pick the aisle a supermarket would shelve it in" in description
    assert "exactly as the user typed it" in description
    assert description.isascii()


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


async def test_the_five_tools_are_registered(shopping_client):
    names = {t["name"] for t in (await shopping_client.get("/v1/debug/tools")).json()}
    assert {"shopping.add", "shopping.list", "shopping.check", "shopping.remove", "shopping.clear_checked"} <= names
