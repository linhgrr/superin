"""The id contract (tool contract v2 spec §1.1).

A tool that acts on an existing thing takes an id, never a name: the model matches the user's words to a row itself.
A bad id, whether malformed, missing or another user's, answers `not_found` with candidates, in one shape for every
plugin. `fold` is data hygiene on a string the model wrote and the create-time duplicate guards' compare; nothing here
reads the user's message.
"""

import unicodedata
from typing import Annotated

from pydantic import StringConstraints

# A large entity's candidates (spec §1.1): its newest rows, with `total` when there are more.
NEWEST_CANDIDATES = 20

_ASK = "Pick the right one from candidates and call again with its id; if none is what the user meant, ask them."
# One fixed sentence per entity, all in one voice. ASCII: the model reads them, as it reads the descriptions.
HINTS: dict[str, str] = {
    "app": (
        "No app has that id. Pick the right one from candidates and call again with its id; if none does what the"
        " user asked, say so."
    ),
    "category": (
        "No category has that key. Pick the right one from candidates and call again with its key; to make a new one"
        " use expenses.category_create."
    ),
    "account": f"No account has that id. {_ASK}",
    "fund": f"No fund has that id. {_ASK}",
    "loan": f"No loan has that id. {_ASK}",
    "habit": (
        "No habit has that id. Pick the right one from candidates and call again with its id; to start tracking"
        " something new use habits.create."
    ),
    "expense": f"No expense has that id. {_ASK}",
    "income": f"No income has that id. {_ASK}",
    "item": f"No item has that id. {_ASK}",
    "task": f"No task has that id. {_ASK}",
    "entry": f"No journal entry has that id. {_ASK}",
    "note": f"No note has that id. {_ASK}",
    "reminder": f"No reminder has that id. {_ASK}",
}
# The one hint besides an entity's own (spec §1.1): a search whose q matched no row (spec §6).
SEARCH_MISS = "Nothing matches q; widen q or the date range, or ask the user."
# A search's q: what the model wrote to look for, never the user's message. Blank would match every row.
SearchQuery = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=100)]
_EXISTS = "The user already has one with that name. Offer to use or change that one; never create a second one unasked."


def fold(text: str) -> str:
    """Case, Vietnamese marks, the d-stroke and spacing do not count: "Cà Phê" and " ca  phe" fold alike.

    Two uses only (spec §1.1): a search `q` the model wrote (plan 3) and the create-time duplicate guards.
    """
    folded = unicodedata.normalize("NFKD", text.casefold().replace("đ", "d"))
    return " ".join("".join(c for c in folded if not unicodedata.combining(c)).split())


def matches(q: str, text: str | None) -> bool:
    """A search's whole match (spec §6): `q` folded is somewhere in `text` folded. No tokens, stemming or ranking."""
    return text is not None and fold(q) in fold(text)


def _plain(text: str) -> str:
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def same_name(asked: str, stored: str) -> bool:
    """The create-time twin guards' compare: is `asked` the name `stored` already holds?

    Exact after NFC, case and spacing. Only a name typed with no Vietnamese marks at all ("dau phu") also finds its
    accented twin ("Đậu phụ"): marks tell words apart ("Bò" beef, "Bơ" butter), so a marked name never matches another
    mark. A property of the name's characters, not a word list.
    """
    if _plain(asked) == _plain(stored):
        return True
    bare = unicodedata.normalize("NFKD", asked.casefold())
    if "đ" in bare or any(unicodedata.combining(c) for c in bare):
        return False
    return fold(asked) == fold(stored)


def not_found(entity: str, candidates: list[dict], *, total: int | None = None, hint: str | None = None) -> dict:
    """The answer to an id that is no row of the user's. Each candidate is `{"id", "name", ...}` with the extras the
    entity's list tool shows; `total` is added only when the user has more rows than are listed."""
    if entity not in HINTS:
        raise ValueError(f"not_found: unknown entity {entity!r}")
    out = {"error": "not_found", "entity": entity, "candidates": candidates, "hint": hint or HINTS[entity]}
    if total is not None and total > len(candidates):
        out["total"] = total
    return out


def exists(entity: str, row: dict, *, hint: str | None = None) -> dict:
    """A create whose twin would be harmful (spec §3.3): the row the user already has, its `id` and `name` first."""
    if entity not in HINTS:
        raise ValueError(f"exists: unknown entity {entity!r}")
    return {"error": "exists", "entity": entity, **row, "hint": hint or _EXISTS}
