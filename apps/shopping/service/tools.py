from server.sdk import (
    CONFIRM_RULE,
    NEWEST_CANDIDATES,
    SEARCH_MISS,
    AppContext,
    SearchQuery,
    confirm_gate,
    exists,
    fit,
    matches,
    not_found,
    same_name,
    tool,
)

from .items import OUTCOMES, Done, add_items, all_items, clear_checked, edit_item
from .models import AISLES, AddItems, ItemIds, ItemName, Quantity, ShoppingItem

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
    " An already_listed item keeps a quantity it already had; one listed without a quantity takes this add's."
    " When its row has requested, the user asked for a different amount: ask with chat.ask, naming what is listed,"
    " whether they mean that many in all or that many more, then change it with shopping.update. Never add the"
    " amounts together yourself. list_full means the list holds 300"
    " items and nothing was added: ask the user to clear bought items."
)


def _row(item: ShoppingItem) -> dict:
    return {"id": str(item.id), "name": item.name, "quantity": item.quantity}


def _outcome_row(done: Done) -> dict:
    # requested only on an already_listed row whose add asked for another amount (audit A2 §2.2).
    return _row(done.item) | ({"requested": done.requested} if done.requested else {})


def _card(done: list[Done]) -> dict:
    # Shopping's own keys, read only by its ChatCard (apps/shopping/ui). Data and codes, never prose.
    # The rows are what this add put on the list to buy; when it put nothing there, the names it found
    # already listed, so the card still shows them.
    fresh = [d.item for d in done if d.outcome != "already_listed"]
    shown = fresh or [d.item for d in done]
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
    out: dict = {o: [_outcome_row(d) for d in done if d.outcome == o] for o in OUTCOMES}
    out["display"] = _card(done)
    return out


@tool(
    "shopping.list",
    "List the user's shopping list by aisle: each item's id, name, quantity and checked (bought)."
    " Bought items are left out unless include_checked is true. Returns aisles (the items by aisle, at most 50) and"
    " total (how many items match in all, so total above what the aisles hold means some were not shown; a list of"
    " very long names shows fewer). q keeps only the items whose name contains it, ignoring case and Vietnamese"
    ' marks ("trung" finds "Trung ga"): use it to find one or a few items the user named, above all on a long list.'
    " It searches the whole list of up to 300 items. When nothing matches q, not_found lists the newest items still"
    " to buy as candidates.",
    read_only=True,
)
async def shopping_list(ctx: AppContext, include_checked: bool = False, q: SearchQuery | None = None) -> dict:
    rows = [i for i in await all_items(ctx) if (include_checked or not i.checked) and (q is None or matches(q, i.name))]
    if q is not None and not rows:
        return await _miss(ctx, hint=SEARCH_MISS)
    # A stable sort: oldest first within an aisle, as the screen shows it.
    rows.sort(key=lambda i: AISLES.index(i.aisle))
    shown = rows[:LIST_CAP]

    def page(count: int) -> dict:
        aisles: dict[str, list[dict]] = {}
        for item in shown[:count]:
            aisles.setdefault(item.aisle, []).append(_row(item) | {"checked": item.checked})
        return {"aisles": aisles, "total": len(rows)}

    return fit(page, len(shown))


async def _to_buy(ctx: AppContext) -> tuple[list[dict], int]:
    """A miss's candidates (tool contract v2 §3.2): the newest items still to buy, as shopping.list shows them, and
    how many there are."""
    rows = [i for i in await all_items(ctx) if not i.checked]
    return [_row(i) | {"checked": False} for i in rows[::-1][:NEWEST_CANDIDATES]], len(rows)


async def _miss(ctx: AppContext, hint: str | None = None) -> dict:
    """An item id that is no item of the user's (audit A2 §2.3), or a q that matched none: the newest items still to
    buy."""
    candidates, total = await _to_buy(ctx)
    return not_found("item", candidates, total=total, hint=hint)


@tool(
    "shopping.update",
    "Change one item on the shopping list by its id (from shopping.list or shopping.add's result): its name or its"
    " quantity. name is the thing to buy without the amount. quantity is the amount exactly as the user typed it,"
    ' such as "2 hop" or "1 kg"; clear_quantity=true removes it. Leave out what stays the same. Returns the item: id,'
    " name, quantity, checked. quantity_and_clear means both were sent and nothing changed. exists means another"
    " item still to buy already has that name and nothing changed: tell the user. not_found lists the newest items"
    " still to buy as candidates: pick the one the user meant and call again with its id, or ask them. Set a quantity"
    ' only to what the user said it should be ("doi thanh 2 hop", "make it 3"). When they asked to add an item'
    ' that is already listed with another amount ("them 2 hop sua" with 1 hop listed), first ask whether they mean'
    " that many in all or that many more; never pick for them. An empty quantity changes nothing; use"
    " clear_quantity. To take an item off the list use shopping.delete; to mark it bought use shopping.check.",
)
async def shopping_update(
    ctx: AppContext,
    item_id: str,
    name: ItemName | None = None,
    quantity: Quantity = None,
    clear_quantity: bool = False,
) -> dict:
    if quantity is not None and clear_quantity:
        return {"error": "quantity_and_clear"}
    item = await ctx.repo(ShoppingItem).get(item_id)
    if item is None:
        return await _miss(ctx)
    if name is not None:
        # A rename onto another item still to buy would list one thing twice: the add guard's compare (audit A2 §2.3).
        rows = await all_items(ctx)
        twin = next((r for r in rows if not r.checked and r.id != item.id and same_name(name, r.name)), None)
        if twin is not None:
            return exists("item", _row(twin))
    fields: dict = {} if name is None else {"name": name}
    if quantity is not None or clear_quantity:
        fields["quantity"] = quantity  # None clears it, as PATCH's null does
    updated = await edit_item(ctx, str(item.id), fields)
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    # No card: a small edit, and its trace row is enough (audit A2 §2.3).
    return _row(updated) | {"checked": updated.checked}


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
    "shopping.delete",
    "Delete items from the shopping list for good, by their ids (from shopping.list), when the user no longer wants"
    " them; use shopping.check for items bought. A bought item's id is in shopping.list with include_checked=true."
    " Returns deleted; deleted lists only the items this call deleted."
    " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the items. When any id matches no"
    " item, nothing changed: the result is the not_found error with candidates (the newest items still to buy) and"
    " the missed ids under ids; match the user's words to a candidate's name yourself and call again, or ask them.",
)
async def shopping_delete(ctx: AppContext, item_ids: ItemIds, confirm: str | None = None) -> dict:
    repo = ctx.repo(ShoppingItem)
    found = {item_id: await repo.get(item_id) for item_id in dict.fromkeys(item_ids)}
    missed = [item_id for item_id, item in found.items() if item is None]
    if missed:
        # Nothing is asked about or deleted while any id misses (plan ruling 13): the platform's miss, with the ids.
        candidates, total = await _to_buy(ctx)
        return not_found("item", candidates, total=total) | {"ids": missed}
    # Two spellings of one id are one item.
    items = list({str(item.id): item for item in found.values()}.values())
    asked = await confirm_gate(
        ctx,
        tool="shopping.delete",
        key={"item_ids": sorted(str(item.id) for item in items)},
        target={"items": [_row(item) for item in items]},
        confirm=confirm,
    )
    if asked is not None:
        return asked
    deleted = [_row(item) for item in items if await repo.delete(str(item.id)) is not None]
    if not deleted:
        # Every item went between the yes and the delete: nothing was deleted, so it is the miss, not a success.
        candidates, total = await _to_buy(ctx)
        return not_found("item", candidates, total=total) | {"ids": [str(item.id) for item in items]}
    return {"deleted": deleted}


@tool(
    "shopping.clear_checked",
    "Remove every bought (checked) item from the shopping list, only when the user asks. Returns deleted, how many;"
    " deleted 0 means nothing was bought and nothing was asked."
    " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " confirm_needed's target has count and the bought items; if the list changed since, the call asks again.",
)
async def shopping_clear_checked(ctx: AppContext, confirm: str | None = None) -> dict:
    bought = [item for item in await all_items(ctx) if item.checked]
    if not bought:
        return {"deleted": 0}
    # The bought items at ask time: a yes clears those, and an item bought since makes it ask again (plan ruling 14).
    ids = sorted(str(item.id) for item in bought)
    asked = await confirm_gate(
        ctx,
        tool="shopping.clear_checked",
        key={"_ids": ids},
        target={"count": len(bought), "items": [_row(item) for item in bought[:LIST_CAP]]},
        confirm=confirm,
    )
    if asked is not None:
        return asked
    return {"deleted": await clear_checked(ctx, only=ids)}


TOOLS = [shopping_add, shopping_list, shopping_update, shopping_check, shopping_delete, shopping_clear_checked]
