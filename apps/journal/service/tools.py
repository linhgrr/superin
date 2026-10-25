from datetime import UTC, date, datetime, timedelta
from zoneinfo import ZoneInfo

from server.sdk import NEWEST_CANDIDATES, AppContext, not_found, tool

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
    " text is the user's own words, as typed: drop only a leading instruction such as"
    ' "journal:" or "write in my journal that". Never rewrite, summarize, correct, translate or add to them.'
)
_MOOD = " mood is how the user seems to feel in that text: great, good, okay, low or bad."
_DAY = " day is the user's local date the entry is about, YYYY-MM-DD; never a future date."
_DAY_DEFAULT = _DAY + " Leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _cut(text: str, limit: int) -> str:
    return text if len(text) <= limit else text[: limit - 1] + "…"


def _row(entry: Entry) -> dict:
    return to_out(entry).model_dump(mode="json")


def _candidate(entry: Entry) -> dict:
    # A large entity's candidate (tool contract v2 §1.1): journal.list's row, its excerpt under name. One row at every
    # field's cap is LIST_CAP's 375 characters, so 20 of them with the miss's envelope stay inside the result cap.
    row = _row(entry)
    return {"id": row.pop("id"), "name": _cut(row.pop("text"), EXCERPT_CHARS), **row}


async def _miss(ctx: AppContext) -> dict:
    """An entry id that is no entry of the user's: the newest entries in any month, in journal.list's order."""
    repo = ctx.repo(Entry)
    rows = await repo.find().sort("-day", "-created_at", "-_id").limit(NEWEST_CANDIDATES).to_list()
    return not_found("entry", [_candidate(e) for e in rows], total=await repo.count())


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
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    day = day or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    entry = await insert_entry(ctx, text=text, mood=mood, day=day)
    return _row(entry) | {"display": _card(entry, "saved")}


@tool(
    "journal.list",
    "List the user's journal entries, newest first, each text cut to 200 characters. Each row has its id, which"
    " journal.update and journal.delete need. limit is capped at 20." + _MONTH,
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
    "Change an existing journal entry by its id (from journal.list): any of text, mood, day; to add a new entry"
    " use journal.write. Leave out what stays the same. Returns the updated entry. not_found lists the newest"
    " entries as candidates (name is the text excerpt): pick the one the user meant and call again with its id, or"
    " ask them." + _TEXT + _DAY,
)
async def journal_update(
    ctx: AppContext,
    entry_id: str,
    text: EntryText | None = None,
    mood: Mood | None = None,
    day: date | None = None,
) -> dict:
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    given = {"text": text, "mood": mood, "day": day}
    entry = await update_entry(ctx, entry_id, {k: v for k, v in given.items() if v is not None})
    if entry is None:
        return await _miss(ctx)
    return _row(entry) | {"display": _card(entry, "updated")}


@tool(
    "journal.delete",
    "Delete a journal entry for good, by its id (from journal.list), only when the user asks. Returns the deleted"
    " id. not_found lists the newest entries as candidates: pick the one the user meant, or ask them.",
)
async def journal_delete(ctx: AppContext, entry_id: str) -> dict:
    deleted = await ctx.repo(Entry).delete(entry_id)
    if deleted is None:
        return await _miss(ctx)
    # The stored id, whatever spelling of it the model passed.
    return {"deleted": str(deleted.id)}


TOOLS = [journal_write, journal_list, journal_update, journal_delete]
