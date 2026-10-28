"""What the trash puts back for shopping (trash spec §2.1): the REST restore's write, one item at a time."""

from server.sdk import AppContext, TrashItem, TrashKind

from .models import ShoppingItem


async def _restore_item(ctx: AppContext, item: TrashItem) -> dict:
    row = ShoppingItem.model_validate({**item.snapshot, "user_id": ctx.user_id})
    # No cap check, as the REST restore: the row held a place.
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
