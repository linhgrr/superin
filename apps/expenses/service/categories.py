"""The user's own categories (spec §1): seeded defaults, lookup by key or name, and the rules
REST and the tools share."""

import unicodedata
from contextlib import suppress

from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, AppError

from .models import CategoryOut, ExpenseCategory

# ponytail: a rollout switch, not config (spec §1.1, §7). Pre-Phase-1 Android builds decode a
# category as a closed enum, so no custom key may exist until the build that reads strings is
# live on Play. Flip to True then; delete the switch once no older build is in use.
CUSTOM_CATEGORIES = False

# The seven seeded keys in their order, with the English label a tool may match and speak.
# The clients localize these labels themselves (expenses_category_<key>).
DEFAULTS = {
    "food": "Food",
    "transport": "Transport",
    "shopping": "Shopping",
    "bills": "Bills",
    "entertainment": "Entertainment",
    "health": "Health",
    "other": "Other",
}
OTHER = "other"
# ponytail: a flat cap; raise it if someone reaches it.
CATEGORY_CAP = 50


def custom_categories_on() -> bool:
    # Read at call time, so a test's monkeypatch of the module global is seen.
    return CUSTOM_CATEGORIES


def plain(text: str) -> str:
    # Case, diacritics and spacing do not count: "Cà Phê" and "ca phe" are one name.
    folded = unicodedata.normalize("NFKD", text.casefold().replace("đ", "d"))
    return " ".join("".join(c for c in folded if not unicodedata.combining(c)).split())


async def user_categories(ctx: AppContext) -> list[ExpenseCategory]:
    """The user's categories in position order, seeding the defaults on the first read.

    Other is seeded last, so its presence means a seed finished. A concurrent first read loses
    each insert to the unique index and moves on.
    """
    repo = ctx.repo(ExpenseCategory)
    rows = await repo.find().sort("position").to_list()
    if any(r.key == OTHER for r in rows):
        return rows
    for position, key in enumerate(DEFAULTS):
        with suppress(DuplicateKeyError):
            await repo.insert(key=key, position=position)
    return await repo.find().sort("position").to_list()


def find_category(rows: list[ExpenseCategory], text: str) -> ExpenseCategory | None:
    """A key, else a name: the user's own, or a default's English label (spec §1.4)."""
    for row in rows:
        if row.key == text:
            return row
    wanted = plain(text)
    for row in rows:
        names = {row.name, *(v for k, v in DEFAULTS.items() if k == row.key)} - {None}
        if any(plain(n) == wanted for n in names):
            return row
    return None


async def category_keys(ctx: AppContext) -> set[str]:
    return {r.key for r in await user_categories(ctx)}


async def require_key(ctx: AppContext, key: str) -> None:
    if key not in await category_keys(ctx):
        raise AppError("expenses_unknown_category", status_code=422)


def to_category_out(row: ExpenseCategory) -> CategoryOut:
    return CategoryOut(key=row.key, name=row.name, emoji=row.emoji, is_default=row.key in DEFAULTS)
