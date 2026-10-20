from datetime import date
from typing import Annotated

from beanie import DecimalAnnotation, Document
from beanie.odm.utils.encoder import Encoder
from pydantic import BaseModel, Field, StringConstraints, WithJsonSchema
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

# Money is a decimal string on the wire in both directions (spec §2.1). Left alone, pydantic
# describes a Decimal as anyOf[number, string] when validating, which openapi-generator turns
# into kotlin.Any. FastAPI would also split -Input/-Output schemas and break codegen's owner
# map. DecimalAnnotation is Beanie's: it reads Decimal128 back into a Decimal, and Beanie's
# encoder writes a Decimal as Decimal128.
_STRING = (
    WithJsonSchema({"type": "string"}, mode="validation"),
    WithJsonSchema({"type": "string"}, mode="serialization"),
)
Money = Annotated[DecimalAnnotation, *_STRING]
# ponytail: two decimal places, so BHD/KWD/OMR (three) are out; widen decimal_places if a user from one shows up.
Amount = Annotated[DecimalAnnotation, Field(gt=0, max_digits=12, decimal_places=2), *_STRING]
Currency = Annotated[str, Field(pattern=r"^[A-Z]{3}$")]
ExpenseTitle = Annotated[str, Field(min_length=1, max_length=120)]
# A category is the user's own (spec §1): a stable key into expenses.categories. Output models
# carry it as a plain str. Pre-Phase-1 Android builds decode it as a closed enum, which is why
# categories.CUSTOM_CATEGORIES keeps every key one of the seven defaults until their successor ships.
CategoryKey = Annotated[str, Field(pattern=r"^[a-z0-9_]{1,32}$")]
# What a tool may say instead of a key: the user's name for it (categories.find_category).
CategoryRef = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
CategoryName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# One grapheme, which the clients check; the server only bounds the length.
CategoryEmoji = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=16)]
MONTH_PATTERN = r"^\d{4}-(0[1-9]|1[0-2])$"
Month = Annotated[str, Field(pattern=MONTH_PATTERN)]


class Expense(Document):
    user_id: str
    amount: Amount
    currency: str
    title: str
    category: str
    # The user's local calendar date. Beanie stores a date as midnight UTC, and its
    # encoder converts query values the same way, so range queries compare like with like.
    spent_on: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.expenses"
        # A month read filters on user_id + a spent_on range and sorts by -spent_on, -_id.
        indexes = [IndexModel([("user_id", 1), ("spent_on", -1), ("_id", -1)])]


class ExpenseCategory(Document):
    user_id: str
    key: str
    # None: the default's label, which the clients localize (expenses_category_<key>).
    name: str | None = None
    # None: the default's glyph, or Other's for a custom category.
    emoji: str | None = None
    position: int
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.categories"
        # One row per key per user: it also makes a concurrent first-read seed insert each default once.
        indexes = [IndexModel([("user_id", 1), ("key", 1)], unique=True)]


class CategoryIn(BaseModel):
    # Both keys required, either may be null: the edit sheet always sends both, so null can mean
    # "back to the default" (spec §1.3).
    name: CategoryName | None
    emoji: CategoryEmoji | None


class CategoryOut(BaseModel):
    key: str
    name: str | None
    emoji: str | None
    is_default: bool


class MovedLimit(BaseModel):
    currency: str
    from_month: str
    amount: Money


ObjectIdStr = Annotated[str, Field(pattern=r"^[0-9a-f]{24}$")]


class CategoryDeleted(BaseModel):
    """What DELETE /categories/{key} answers and the only body its restore takes (wave-2 §1.4).

    Every field required: it is both a response and a request body, and a defaulted field would
    split it into -Input/-Output schemas.
    """

    id: ObjectIdStr
    position: int
    category: CategoryOut
    moved_expense_ids: list[ObjectIdStr]
    # Always empty until plan 2 folds limits into Other.
    moved_limits: list[MovedLimit]


class ExpenseIn(BaseModel):
    amount: Amount
    currency: Currency
    title: ExpenseTitle
    category: CategoryKey
    spent_on: date


class ExpenseUpdate(BaseModel):
    # None means "leave it alone"; every stored field is non-null, so there is nothing to clear.
    amount: Amount | None = None
    currency: Currency | None = None
    title: ExpenseTitle | None = None
    category: CategoryKey | None = None
    spent_on: date | None = None


class ExpenseOut(BaseModel):
    id: str
    amount: Money
    currency: str
    title: str
    category: str
    spent_on: date
    created_at: UtcMillis


class CategoryTotal(BaseModel):
    category: str
    total: Money


class CurrencyTotal(BaseModel):
    currency: str
    total: Money
    by_category: list[CategoryTotal]


class ExpenseMonth(BaseModel):
    items: list[ExpenseOut]
    totals: list[CurrencyTotal]
    previous_totals: list[CurrencyTotal]
    categories: list[CategoryOut]
    custom_categories: bool


def to_out(expense: Expense) -> ExpenseOut:
    return ExpenseOut(
        id=str(expense.id),
        amount=expense.amount,
        currency=expense.currency,
        title=expense.title,
        category=expense.category,
        spent_on=expense.spent_on,
        created_at=expense.created_at,
    )


def to_mongo(fields: dict) -> dict:
    """Encode a partial update for ScopedRepo.update's raw $set. bson cannot encode a Decimal
    or a date on its own. Beanie's encoder turns them into Decimal128 and midnight UTC, the
    same encoding it uses when it inserts."""
    return Encoder().encode(fields)


DOCUMENTS = [Expense, ExpenseCategory]
