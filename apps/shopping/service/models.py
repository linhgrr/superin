from typing import Annotated, Literal, get_args

from beanie import Document
from pydantic import AfterValidator, BaseModel, Field, StringConstraints
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

# Comments, not docstrings, on every model the tool schema names: a docstring becomes the
# "description" of its $defs entry, which the model reads beside the tool's own description.

ItemName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]
# Free text as typed ("2 dozen", "1 kg"); a blank one is no quantity.
Quantity = Annotated[
    Annotated[str, StringConstraints(strip_whitespace=True, max_length=40)] | None,
    AfterValidator(lambda q: q or None),
]
# Spec section 4.1, in shelf order: the screen shows aisles in this order. Codegen turns it into a
# closed Kotlin enum, and the client's ShoppingAisle mirrors it, so a new aisle ships in the app first.
Aisle = Literal[
    "produce",
    "dairy_eggs",
    "meat_fish",
    "bakery",
    "pantry",
    "frozen",
    "drinks",
    "household",
    "personal_care",
    "other",
]
AISLES: tuple[str, ...] = get_args(Aisle)


class ShoppingItem(Document):
    # user_id is not optional: ScopedRepo (server/sdk/context.py) filters and inserts on it, and
    # server/loader.py refuses a DOCUMENTS entry without it at import time.
    user_id: str
    name: str
    quantity: str | None = None
    aisle: Aisle = "other"
    checked: bool = False
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "shopping.items"
        # The spec's index (section 4.1). ponytail: every read today is the whole list (<= 300 rows,
        # sorted in Mongo's memory); the index serves a filtered or paginated read once lists outgrow the cap.
        indexes = [IndexModel([("user_id", 1), ("checked", 1), ("aisle", 1), ("created_at", 1)])]


class ShoppingItemIn(BaseModel):
    name: ItemName
    quantity: Quantity = None
    aisle: Aisle


# One add takes 1..30 items (spec section 4.2).
AddItems = Annotated[list[ShoppingItemIn], Field(min_length=1, max_length=30)]
# The ids shopping.check and shopping.delete take, from shopping.list.
ItemIds = Annotated[list[str], Field(min_length=1, max_length=50)]


class ShoppingAdd(BaseModel):
    items: AddItems


class ShoppingAddResult(BaseModel):
    # Item ids, in the order the add asked for them.
    added: list[str]
    already_listed: list[str]
    restored: list[str]


class ShoppingItemOut(BaseModel):
    # No defaults, so the response and /restore's body (this row, sent back whole) are one schema.
    id: str
    name: ItemName
    quantity: Quantity
    aisle: Aisle
    checked: bool
    created_at: UtcMillis


class ShoppingItemPatch(BaseModel):
    # Only what is sent changes. A quantity sent as null or blank clears it.
    name: ItemName | None = None
    quantity: Quantity = None
    aisle: Aisle | None = None
    checked: bool | None = None


class ShoppingItems(BaseModel):
    items: list[ShoppingItemOut]


class ShoppingCleared(BaseModel):
    removed: int


def to_out(item: ShoppingItem) -> ShoppingItemOut:
    return ShoppingItemOut(
        id=str(item.id),
        name=item.name,
        quantity=item.quantity,
        aisle=item.aisle,
        checked=item.checked,
        created_at=item.created_at,
    )


DOCUMENTS = [ShoppingItem]
