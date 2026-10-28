"""What the trash puts back for shopping (trash spec §2.1): the REST restore's write, one item at a time."""

from server.sdk import AppContext, TrashItem, TrashKind

from .items import SHOPPING_CAP
from .models import ShoppingItem


async def _restore_item(ctx: AppContext, item: TrashItem) -> dict:
    # Unlike the REST Undo, a moment after its delete, this one may come weeks later: the list may have filled the
    # place since (a clear of the bought frees many). Past the cap the oldest rows would push the newest off the list
    # (all_items reads SHOPPING_CAP rows), so it stays in the trash with the code POST /items answers.
    if await ctx.repo(ShoppingItem).count() >= SHOPPING_CAP:
        return {"error": "shopping_list_full"}
    row = ShoppingItem.model_validate({**item.snapshot, "user_id": ctx.user_id})
    back = await ctx.repo(ShoppingItem).restore(
        item.item_id,
        name=row.name,
        quantity=row.quantity,
        aisle=row.aisle,
        checked=row.checked,
        created_at=row.created_at,
    )
    if back is None:
        return {"error": "not_found"}
    return {"id": item.item_id, "name": back.name}


TRASH = [TrashKind(collection="shopping.items", kind="item", name=lambda s: s.get("name", ""), restore=_restore_item)]
