from typing import NamedTuple

from beanie import PydanticObjectId

from server.sdk import AppContext, same_name

from .models import ShoppingItem, ShoppingItemIn

# ponytail: one unpaginated list per user, capped; paginate if real lists approach it (spec section 4.1).
SHOPPING_CAP = 300
# What became of each item an add asked for (spec section 4.2), in the order the result names them.
OUTCOMES = ("added", "already_listed", "restored")


class Done(NamedTuple):
    """What became of one item an add asked for. requested is the quantity this add gave for an item already listed
    with a different one (audit A2 §2.1): nothing was written, and the user decides. None otherwise."""

    outcome: str
    item: ShoppingItem
    requested: str | None = None


def _find(rows: list[ShoppingItem], name: str) -> ShoppingItem | None:
    # The duplicate rule (spec section 4.1; tool contract v2 §3.3): the SDK's same_name, in Python, over the loaded
    # list, so "dau phu" is the "Đậu phụ" already listed but "Bò" is not "Bơ". No normalised column, no unique index,
    # no collation; a concurrent duplicate is acceptable.
    return next((row for row in rows if same_name(name, row.name)), None)


async def all_items(ctx: AppContext) -> list[ShoppingItem]:
    """The caller's whole list, oldest first."""
    return await ctx.repo(ShoppingItem).find().sort("created_at", "_id").limit(SHOPPING_CAP).to_list()


async def add_items(ctx: AppContext, wanted: list[ShoppingItemIn]) -> list[Done] | None:
    """What became of each item asked for, in the order asked; None when the new ones would pass the cap.

    A name already on the list to buy is reported, not added again: a quantity this add gives fills one it has
    none of, and one that differs from its stored quantity comes back as requested, never written. One bought
    before comes back unchecked, keeping its aisle and taking a quantity only when this add gives one. The same
    name twice in one add is one item, as first spelt. Quantities are free text and are never summed.
    """
    rows = await all_items(ctx)
    # A duplicate already stored (a race, a rename) is settled in favour of the one still to buy.
    listed = sorted(rows, key=lambda row: row.checked)
    asked: list[ShoppingItemIn] = []
    for item in wanted:
        if not any(same_name(item.name, other.name) for other in asked):
            asked.append(item)
    # ponytail: read then insert, so two racing adds can pass the cap by one batch; a counter
    # document with a conditional increment if that ever matters.
    if len(rows) + sum(_find(listed, item.name) is None for item in asked) > SHOPPING_CAP:
        return None
    repo = ctx.repo(ShoppingItem)
    done: list[Done] = []
    for item in asked:
        found = _find(listed, item.name)
        if found is not None and not found.checked:
            if found.quantity is None and item.quantity:
                # Nothing to overwrite: the add's amount fills the blank, as a restore's does (audit A2 §2.1).
                found = await repo.update(str(found.id), {"quantity": item.quantity})
            elif item.quantity and item.quantity != found.quantity:
                # Two amounts: the stored one stays, and the user decides between them (shopping.update).
                done.append(Done("already_listed", found, item.quantity))
                continue
            # None: deleted since the read above; then it is simply added again.
            if found is not None:
                done.append(Done("already_listed", found))
                continue
        elif found is not None:
            fields = {"checked": False} | ({"quantity": item.quantity} if item.quantity else {})
            back = await repo.update(str(found.id), fields)
            # None: deleted since the read above; then it is simply added again.
            if back is not None:
                done.append(Done("restored", back))
                continue
        done.append(Done("added", await repo.insert(name=item.name, quantity=item.quantity, aisle=item.aisle)))
    return done


async def edit_item(ctx: AppContext, item_id: str, fields: dict) -> ShoppingItem | None:
    """Set these fields; with nothing to set, just read the item. The one edit path, shared by PATCH and
    shopping.update (audit A2 §2.3). None for a missing, malformed or another user's id (ScopedRepo's collapse)."""
    repo = ctx.repo(ShoppingItem)
    return await repo.update(item_id, fields) if fields else await repo.get(item_id)


async def clear_checked(ctx: AppContext, only: list[str] | None = None) -> int:
    """Deletes the bought items, or only those of them that `only` names (a chat's confirmed clear, chat-ask spec
    §3.3); how many. Row by row, so each one has its restore marker and its place in the trash (trash spec §2.1);
    the screen has no Undo for it, the chat's trash.restore is the way back."""
    query: dict = {"checked": True}
    if only is not None:
        query["_id"] = {"$in": [PydanticObjectId(i) for i in only]}
    repo = ctx.repo(ShoppingItem)
    rows = await repo.find(query).to_list()
    # delete() answers None for a row someone removed since the read, so only this call's deletes are counted.
    return sum([await repo.delete(str(row.id)) is not None for row in rows])
