import unicodedata

from server.sdk import AppContext, tool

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


def _squash(text: str) -> str:
    # Case, Vietnamese marks, the d-stroke and all spacing do not count: "2 HỘP" is the "2 hộp" typed.
    folded = unicodedata.normalize("NFKD", text.casefold().replace("đ", "d"))
    return "".join(c for c in folded if not unicodedata.combining(c) and not c.isspace())


def _typed(quantity: str | None, message: str | None) -> bool:
    # The evidence rule (spec section 1.4) for the one field here the model could invent ("milk" ->
    # "1 litre"): a quantity counts only when the user typed it. Off a chat turn there is no message.
    # ponytail: substring evidence, so a bare digit matches any digit in the message; require a word
    # boundary around the quantity if an invented "1" ever shows up on device.
    return quantity is None or message is None or _squash(quantity) in _squash(message)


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
    # Dropped rather than asked about: a missing quantity costs nothing, an invented one is wrong.
    wanted = [i if _typed(i.quantity, ctx.user_message) else i.model_copy(update={"quantity": None}) for i in items]
    done = await add_items(ctx, wanted)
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


def _report(key: str, results: list[tuple[str, ShoppingItem | None]]) -> dict:
    # Per id, never one error for the batch: "got the milk and the eggs" with one stale id still
    # ticks the other. An unknown id is not_found, as spec section 1.4 has it, per item.
    return {
        key: [_row(item) for _, item in results if item is not None],
        "not_found": [item_id for item_id, item in results if item is None],
    }


@tool(
    "shopping.check",
    "Tick items off the shopping list as bought, by their ids (from shopping.list); checked=false puts"
    " them back on the list to buy.",
)
async def shopping_check(ctx: AppContext, item_ids: ItemIds, checked: bool = True) -> dict:
    repo = ctx.repo(ShoppingItem)
    return _report("updated", [(i, await repo.update(i, {"checked": checked})) for i in dict.fromkeys(item_ids)])


@tool("shopping.remove", "Remove items from the shopping list, by their ids (from shopping.list).")
async def shopping_remove(ctx: AppContext, item_ids: ItemIds) -> dict:
    repo = ctx.repo(ShoppingItem)
    return _report("removed", [(i, await repo.delete(i)) for i in dict.fromkeys(item_ids)])


@tool("shopping.clear_checked", "Remove every bought (checked) item from the shopping list. Returns how many.")
async def shopping_clear_checked(ctx: AppContext) -> dict:
    return {"removed": await clear_checked(ctx)}


TOOLS = [shopping_add, shopping_list, shopping_check, shopping_remove, shopping_clear_checked]
