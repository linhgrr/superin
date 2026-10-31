import sys

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import AppContext


async def test_a_full_list_at_the_name_and_quantity_caps_fits_the_dispatchers_cap(shopping_client):
    tools = sys.modules["superin_apps.shopping.service.tools"]
    models = sys.modules["superin_apps.shopping.service.models"]
    c = AppContext(user_id="dev-shopping-size", app_id="shopping")
    await models.ShoppingItem.insert_many(
        [
            models.ShoppingItem(user_id=c.user_id, name="ệ" * 75 + f"{n:05d}", quantity="ệ" * 40, aisle="dairy_eggs")
            for n in range(60)
        ]
    )
    page = await dispatch(tools.shopping_list.__tool__, c, {})
    assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
    assert page.payload["total"] == 60
