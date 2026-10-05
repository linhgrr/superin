import unicodedata
from datetime import UTC, date, datetime, timedelta
from zoneinfo import ZoneInfo

from server.sdk import AppContext, tool

from .entries import insert_entry, month_entries, month_of, update_entry
from .models import Entry, EntryText, Month, Mood, to_out

# A list row's and a card's share of a long entry. ChatCard params are capped at 200 characters
# (server/agent/models.py; a card over the cap is dropped whole), and a list row must stay whole
# inside the dispatcher's result cap -- Notes' EXCERPT_CHARS, for Notes' reason.
EXCERPT_CHARS = 200
# The card's title, what an older client's DefaultChatCard shows: the excerpt's first line.
TITLE_CHARS = 80
# Measured, as Notes' SEARCH_LIMIT: one row at every field's cap serializes to 375 characters, so
# 20 rows are 7,540 of the dispatcher's 8,000 (server/agent/dispatch.py). The spec's general cap of
# 50 would cut the JSON mid-string.
LIST_CAP = 20

_TEXT = (
    " text is the user's own words, verbatim, copied from this message exactly as typed: drop only a"
    ' leading instruction such as "journal:" or "write in my journal that". Never rewrite, summarize,'
    " correct, translate or add to them. The result text_not_verbatim means text is not in the user's"
    " message: call again with their exact words, or, if the entry is not in this message, ask the"
    " user to send it."
)
_MOOD = " mood is how the user seems to feel in that text: great, good, okay, low or bad."
_DAY = " day is the user's local date the entry is about, YYYY-MM-DD; never a future date."
_DAY_DEFAULT = _DAY + " Leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."


def _plain(text: str) -> str:
    # Expenses' _plain shape, minus its diacritic folding: case and spacing do not count, but in
    # Vietnamese a diacritic tells words apart ("ma", "má", "mà"), so "correcting" one is a rewrite.
    # NFC first, so a decomposed and a composed spelling of the same letter compare equal. Models often
    # emit typographic quotes where the user typed plain ones, so those fold too.
    text = text.translate(str.maketrans("\u2019\u2018\u201c\u201d", "''\"\""))
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def _verbatim(text: str, message: str | None) -> bool:
    # ponytail: the haystack is this message only (spec section 1.4), so an entry dictated in an
    # earlier message cannot be saved by "put that in my journal"; widen to this conversation's
    # user lines (run_turn already holds history) if users hit it.
    return message is None or _plain(text) in _plain(message)


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _cut(text: str, limit: int) -> str:
    return text if len(text) <= limit else text[: limit - 1] + "…"


def _row(entry: Entry) -> dict:
    return to_out(entry).model_dump(mode="json")


def _card(entry: Entry, event: str) -> dict:
    # Journal's own keys, read only by its ChatCard (apps/journal/ui). Data and codes, never prose:
    # the client words "Great day" and "Entry saved" in the user's language.
    excerpt = _cut(entry.text, EXCERPT_CHARS)
    return {
        "app_id": "journal",
        "title": _cut(excerpt.splitlines()[0], TITLE_CHARS),
        "params": {
            "entryId": str(entry.id),
            "mood": entry.mood,
            "day": entry.day.isoformat(),
            "excerpt": excerpt,
            "event": event,
        },
    }


@tool("journal.write", "Save one journal entry for the user." + _TEXT + _MOOD + _DAY_DEFAULT)
async def journal_write(ctx: AppContext, text: EntryText, mood: Mood, day: date | None = None) -> dict:
    if not _verbatim(text, ctx.user_message):
        return {"error": "text_not_verbatim"}
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    entry = await insert_entry(ctx, text=text, mood=mood, day=day)
    return _row(entry) | {"display": _card(entry, "saved")}


@tool(
    "journal.list",
    "List the user's journal entries, newest first, each text cut to 200 characters. limit is capped at 20." + _MONTH,
    read_only=True,
)
async def journal_list(ctx: AppContext, month: Month | None = None, limit: int = 10) -> list[dict] | dict:
    if month is None:
        today = _today(ctx)
        if today is None:
            return {"error": "timezone_unknown"}
        month = month_of(today)
    rows = await month_entries(ctx, month, max(1, min(limit, LIST_CAP)))
    return [_row(e) | {"text": _cut(e.text, EXCERPT_CHARS)} for e in rows]


@tool(
    "journal.update",
    "Change a journal entry by its id (from journal.list): any of text, mood, day. Leave out what stays"
    " the same." + _TEXT + _DAY,
)
async def journal_update(
    ctx: AppContext,
    entry_id: str,
    text: EntryText | None = None,
    mood: Mood | None = None,
    day: date | None = None,
) -> dict:
    if text is not None and not _verbatim(text, ctx.user_message):
        return {"error": "text_not_verbatim"}
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    given = {"text": text, "mood": mood, "day": day}
    entry = await update_entry(ctx, entry_id, {k: v for k, v in given.items() if v is not None})
    if entry is None:
        return {"error": "not_found"}
    return _row(entry) | {"display": _card(entry, "updated")}


@tool("journal.delete", "Delete a journal entry by its id (from journal.list).")
async def journal_delete(ctx: AppContext, entry_id: str) -> dict:
    deleted = await ctx.repo(Entry).delete(entry_id)
    if deleted is None:
        return {"error": "not_found"}
    # The stored id, whatever spelling of it the model passed.
    return {"deleted": str(deleted.id)}


TOOLS = [journal_write, journal_list, journal_update, journal_delete]
