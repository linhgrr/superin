from server.sdk import AppContext, fold

from .models import ShoppingItem, ShoppingItemIn

# ponytail: one unpaginated list per user, capped; paginate if real lists approach it (spec section 4.1).
SHOPPING_CAP = 300
# What became of each item an add asked for (spec section 4.2), in the order the result names them.
OUTCOMES = ("added", "already_listed", "restored")


def _key(name: str) -> str:
    # The duplicate rule (spec section 4.1; tool contract v2 §3.3): the SDK's fold, in Python, over the loaded list,
    # so "dau phu" is the "Đậu phụ" already listed. No normalised column, no unique index, no collation; a concurrent
    # duplicate is acceptable.
    return fold(name)


async def all_items(ctx: AppContext) -> list[ShoppingItem]:
    """The caller's whole list, oldest first."""
    return await ctx.repo(ShoppingItem).find().sort("created_at", "_id").limit(SHOPPING_CAP).to_list()


async def add_items(ctx: AppContext, wanted: list[ShoppingItemIn]) -> list[tuple[str, ShoppingItem]] | None:
    """What became of each item asked for, in the order asked; None when the new ones would pass the cap.

    A name already on the list to buy is reported, not added again. One bought before comes back
    unchecked, keeping its aisle and taking a quantity only when this add gives one. The same name
    twice in one add is one item, as first spelt.
    """
    rows = await all_items(ctx)
    listed: dict[str, ShoppingItem] = {}
    for row in rows:
        # A duplicate already stored (a race, a rename) is settled in favour of the one still to buy.
        if not row.checked or _key(row.name) not in listed:
            listed[_key(row.name)] = row
    asked: dict[str, ShoppingItemIn] = {}
    for item in wanted:
        asked.setdefault(_key(item.name), item)
    # ponytail: read then insert, so two racing adds can pass the cap by one batch; a counter
    # document with a conditional increment if that ever matters.
    if len(rows) + sum(key not in listed for key in asked) > SHOPPING_CAP:
        return None
    repo = ctx.repo(ShoppingItem)
    done: list[tuple[str, ShoppingItem]] = []
    for key, item in asked.items():
        found = listed.get(key)
        if found is not None and not found.checked:
            done.append(("already_listed", found))
            continue
        if found is not None:
            fields = {"checked": False} | ({"quantity": item.quantity} if item.quantity else {})
            back = await repo.update(str(found.id), fields)
            # None: deleted since the read above; then it is simply added again.
            if back is not None:
                done.append(("restored", back))
                continue
        done.append(("added", await repo.insert(name=item.name, quantity=item.quantity, aisle=item.aisle)))
    return done


async def clear_checked(ctx: AppContext) -> int:
    """Deletes every bought item; how many. No restore markers: there is no Undo, the screen asks first."""
    result = await ctx.repo(ShoppingItem).find({"checked": True}).delete()
    return result.deleted_count if result is not None else 0
