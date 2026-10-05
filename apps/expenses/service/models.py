from datetime import date
from typing import Annotated, Literal

from beanie import DecimalAnnotation, Document
from beanie.odm.utils.encoder import Encoder
from pydantic import BaseModel, Field, WithJsonSchema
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
# Adding a value breaks every installed client older than the change (the generated Kotlin enum is
# closed): ship the client first, or make the output models' `category` a plain `str`.
Category = Literal["food", "transport", "shopping", "bills", "entertainment", "health", "other"]
MONTH_PATTERN = r"^\d{4}-(0[1-9]|1[0-2])$"
Month = Annotated[str, Field(pattern=MONTH_PATTERN)]


class Expense(Document):
    user_id: str
    amount: Amount
    currency: str
    title: str
    category: Category
    # The user's local calendar date. Beanie stores a date as midnight UTC, and its
    # encoder converts query values the same way, so range queries compare like with like.
    spent_on: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.expenses"
        # A month read filters on user_id + a spent_on range and sorts by -spent_on, -_id.
        indexes = [IndexModel([("user_id", 1), ("spent_on", -1), ("_id", -1)])]


class ExpenseIn(BaseModel):
    amount: Amount
    currency: Currency
    title: ExpenseTitle
    category: Category
    spent_on: date


class ExpenseUpdate(BaseModel):
    # None means "leave it alone"; every stored field is non-null, so there is nothing to clear.
    amount: Amount | None = None
    currency: Currency | None = None
    title: ExpenseTitle | None = None
    category: Category | None = None
    spent_on: date | None = None


class ExpenseOut(BaseModel):
    id: str
    amount: Money
    currency: str
    title: str
    category: Category
    spent_on: date
    created_at: UtcMillis


class CategoryTotal(BaseModel):
    category: Category
    total: Money


class CurrencyTotal(BaseModel):
    currency: str
    total: Money
    by_category: list[CategoryTotal]


class ExpenseMonth(BaseModel):
    items: list[ExpenseOut]
    totals: list[CurrencyTotal]
    previous_totals: list[CurrencyTotal]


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


DOCUMENTS = [Expense]
