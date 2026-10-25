from server.sdk import NEWEST_CANDIDATES, AppContext, not_found, tool

from .items import OUTCOMES, add_items, all_items, clear_checked
from .models import AISLES, AddItems, ItemIds, ShoppingItem

# The card's rows: with event and count, exactly the 10 params a card may carry (spec section 4.2).
CARD_ROWS = 8
# ChatCard.title's cap; the title is what an older client's DefaultChatCard shows.
TITLE_CHARS = 200
# Every list tool's cap (spec section 1.4).
LIST_CAP = 50

_ADD = (
    "Add things to buy to the user's shopping list."
    ' Split the user\'s message into one item per thing to buy: "eggs, milk and bread" is three items.'
    " name is the thing to buy as the user wrote it, without the amount."
    ' quantity is the amount exactly as the user typed it, such as "2 dozen" or "1 kg"; leave it out'
    " when the user gave none, and never make one up."
    " aisle: pick the aisle a supermarket would shelve it in; other when none fits."
    " A name already on the list is not added twice: the result says which items were added, which"
    " were already_listed (still to buy) and which were restored (bought before, back on the list now)."
)


def _row(item: ShoppingItem) -> dict:
    return {"id": str(item.id), "name": item.name, "quantity": item.quantity}


def _card(done: list[tuple[str, ShoppingItem]]) -> dict:
    # Shopping's own keys, read only by its ChatCard (apps/shopping/ui). Data and codes, never prose.
    # The rows are what this add put on the list to buy; when it put nothing there, the names it found
    # already listed, so the card still shows them.
    fresh = [item for outcome, item in done if outcome != "already_listed"]
    shown = fresh or [item for _, item in done]
    # Each row is "<24-hex id>:<name>": the client splits at index 24, so a ':' in a name is safe.
    rows = {f"i{n}": f"{item.id}:{item.name}" for n, item in enumerate(shown[:CARD_ROWS])}
    return {
        "app_id": "shopping",
        "title": ", ".join(item.name for item in shown)[:TITLE_CHARS],
        "params": {"event": "added", "count": str(len(fresh))} | rows,
    }


@tool("shopping.add", _ADD)
async def shopping_add(ctx: AppContext, items: AddItems) -> dict:
    # The quantity the model passed, as it passed it (contract v2 §3.4): the description says never make one up.
    done = await add_items(ctx, items)
    if done is None:
        return {"error": "list_full"}
    out: dict = {o: [_row(item) for outcome, item in done if outcome == o] for o in OUTCOMES}
    out["display"] = _card(done)
    return out


@tool(
    "shopping.list",
    "List the user's shopping list by aisle: each item's id, name, quantity and checked (bought)."
    " Bought items are left out unless include_checked is true. At most 50 items; more is how many"
    " further items were not shown.",
    read_only=True,
)
async def shopping_list(ctx: AppContext, include_checked: bool = False) -> dict:
    rows = [i for i in await all_items(ctx) if include_checked or not i.checked]
    # A stable sort: oldest first within an aisle, as the screen shows it.
    rows.sort(key=lambda i: AISLES.index(i.aisle))
    aisles: dict[str, list[dict]] = {}
    for item in rows[:LIST_CAP]:
        aisles.setdefault(item.aisle, []).append(_row(item) | {"checked": item.checked})
    return {"aisles": aisles, "more": max(0, len(rows) - LIST_CAP)}


async def _to_buy(ctx: AppContext) -> tuple[list[dict], int]:
    """A miss's candidates (tool contract v2 §3.2): the newest items still to buy, as shopping.list shows them, and
    how many there are."""
    rows = [i for i in await all_items(ctx) if not i.checked]
    return [_row(i) | {"checked": False} for i in rows[::-1][:NEWEST_CANDIDATES]], len(rows)


async def _report(ctx: AppContext, key: str, results: list[tuple[str, ShoppingItem | None]]) -> dict:
    # Per id, never one error for the batch: "got the milk and the eggs" with one stale id still ticks the other.
    done = [_row(item) for _, item in results if item is not None]
    missed = [item_id for item_id, item in results if item is None]
    if not missed:
        return {key: done, "not_found": []}
    # Read after the write (plan ruling 10), so an item this call just ticked is not offered again.
    candidates, total = await _to_buy(ctx)
    miss = not_found("item", candidates, total=total)
    if not done:
        # Nothing was written: the platform's miss, with the ids that missed.
        return miss | {"ids": missed}
    return {key: done, "not_found": missed} | {k: v for k, v in miss.items() if k in ("candidates", "hint", "total")}


_STALE = (
    " Ids that match no item come back in not_found, with candidates (the newest items still to buy) and a hint:"
    " match the user's words to a candidate's name yourself and call again with its id, or ask them. When no id"
    " matches, nothing changed: the result is the not_found error, with the missed ids under ids."
)


@tool(
    "shopping.check",
    "Tick items off the shopping list as bought, by their ids (from shopping.list); checked=false puts"
    " them back on the list to buy. Returns updated (id, name, quantity) and not_found (ids that matched nothing)."
    + _STALE
    + " To restore a bought item with checked=false, get its id from shopping.list with include_checked=true.",
)
async def shopping_check(ctx: AppContext, item_ids: ItemIds, checked: bool = True) -> dict:
    repo = ctx.repo(ShoppingItem)
    results = [(i, await repo.update(i, {"checked": checked})) for i in dict.fromkeys(item_ids)]
    return await _report(ctx, "updated", results)


@tool(
    "shopping.remove",
    "Delete items from the shopping list for good, by their ids (from shopping.list), when the user no longer"
    " wants them; use shopping.check for items bought. Returns removed and not_found."
    + _STALE
    + " A bought item's id is in shopping.list with include_checked=true.",
)
async def shopping_remove(ctx: AppContext, item_ids: ItemIds) -> dict:
    repo = ctx.repo(ShoppingItem)
    return await _report(ctx, "removed", [(i, await repo.delete(i)) for i in dict.fromkeys(item_ids)])


@tool("shopping.clear_checked", "Remove every bought (checked) item from the shopping list. Returns how many.")
async def shopping_clear_checked(ctx: AppContext) -> dict:
    return {"removed": await clear_checked(ctx)}


TOOLS = [shopping_add, shopping_list, shopping_check, shopping_remove, shopping_clear_checked]
