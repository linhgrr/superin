from datetime import UTC, date, datetime, timedelta
from zoneinfo import ZoneInfo

from pydantic import TypeAdapter, ValidationError

from server.sdk import CONFIRM_RULE, SEARCH_MISS, AppContext, SearchQuery, confirm_gate, matches, not_found, tool

from .entries import entries_between, insert_entry, month_entries, month_of, month_range, update_entry
from .models import Entry, EntryText, Month, Mood, to_out

# A list row's and a card's share of a long entry. ChatCard params are capped at 200 characters
# (server/agent/models.py; a card over the cap is dropped whole), and a list row must stay whole
# inside the dispatcher's result cap -- Notes' EXCERPT_CHARS, for Notes' reason.
EXCERPT_CHARS = 200
# The card's title, what an older client's DefaultChatCard shows: the excerpt's first line.
TITLE_CHARS = 80
# Measured (test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap): one row at every field's cap, truncated
# included, serializes to about 395 characters, so 20 rows are about 7,900 of the dispatcher's 8,000
# (server/agent/dispatch.py). The spec's general cap of 50 would cut the JSON mid-string.
LIST_CAP = 20
# What a search reads before it filters (tool contract v2 §6): the newest entries of its months, then q in Python.
SEARCH_READ = 400
# A search with no month looks this many months back, this one included.
SEARCH_MONTHS = 12
# A miss's candidates (audit A1 §1.4): 19, not NEWEST_CANDIDATES' 20. The miss's envelope takes 20 such rows to about
# 8,120 characters, past the cap; 19 are about 7,725. Lowered here, never the platform's NEWEST_CANDIDATES.
MISS_ROWS = 19
# The entry cap, checked on the appended whole: `append` alone fitting says nothing about the sum (Notes' _BODY).
_ENTRY_TEXT = TypeAdapter(EntryText)
_EXCERPT_SENT = (
    "That is the list's excerpt, not the whole entry. Read it with journal.get and send the whole new text, or use"
    " append."
)

_TEXT = (
    " text is the user's own words, as typed: drop only a leading instruction such as"
    ' "journal:" or "write in my journal that". Never rewrite, summarize, correct, translate or add to them.'
)
_MOOD = " mood is how the user seems to feel in that text: great, good, okay, low or bad."
_DAY = " day is the user's local date the entry is about, YYYY-MM-DD; never a future date."
_DAY_DEFAULT = _DAY + " Leave it out for today."
_MONTH = " month is YYYY-MM and defaults to the user's current month."
_MISS = (
    " not_found lists the newest entries as candidates (name is the text excerpt): pick the one the user meant and"
    " call again with its id, or ask them."
)


def _today(ctx: AppContext) -> date | None:
    return datetime.now(ZoneInfo(ctx.timezone)).date() if ctx.timezone else None


def _is_future(ctx: AppContext, day: date) -> bool:
    # Without a zone the bound is UTC today + 1 day, which covers UTC+14.
    return day > (_today(ctx) or datetime.now(UTC).date() + timedelta(days=1))


def _cut(text: str, limit: int) -> str:
    return text if len(text) <= limit else text[: limit - 1] + "…"


def _row(entry: Entry) -> dict:
    return to_out(entry).model_dump(mode="json")


def _list_row(entry: Entry) -> dict:
    """journal.list's row: the text cut to its excerpt, and truncated when the cut shortened it (audit A1 §1.4)."""
    return _row(entry) | {"text": _cut(entry.text, EXCERPT_CHARS), "truncated": len(entry.text) > EXCERPT_CHARS}


def _candidate(entry: Entry) -> dict:
    # A large entity's candidate (tool contract v2 §1.1): journal.list's row, its excerpt under name.
    row = _list_row(entry)
    return {"id": row.pop("id"), "name": row.pop("text"), **row}


async def _miss(ctx: AppContext, hint: str | None = None) -> dict:
    """An entry id that is no entry of the user's: the newest entries in any month, in journal.list's order."""
    repo = ctx.repo(Entry)
    rows = await repo.find().sort("-day", "-created_at", "-_id").limit(MISS_ROWS).to_list()
    return not_found("entry", [_candidate(e) for e in rows], total=await repo.count(), hint=hint)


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


@tool(
    "journal.write",
    "Save one new journal entry for the user. When they add to an entry they already wrote and point at it"
    ' ("them vao bai vua roi", "add to that entry"), use journal.update with append instead.'
    + _TEXT
    + _MOOD
    + _DAY_DEFAULT,
)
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
    " journal.get, journal.update and journal.delete need. A row with truncated true is an excerpt; journal.get has"
    " the whole text. limit is capped at 20." + _MONTH + " q keeps only the entries whose whole text contains it,"
    " ignoring case and Vietnamese marks ('da lat' finds 'Di Da Lat'): use it to find the entry the user means."
    " With q and no month it searches the last 12 months, this one included, up to 400 entries; with a month, that"
    " month. It returns matches (at most limit, in the same order) and total, how many matched. When nothing"
    " matches q, not_found lists the newest entries as candidates.",
    read_only=True,
)
async def journal_list(
    ctx: AppContext, month: Month | None = None, limit: int = 10, q: SearchQuery | None = None
) -> list[dict] | dict:
    capped = max(1, min(limit, LIST_CAP))
    if month is None:
        today = _today(ctx)
        if today is None:
            return {"error": "timezone_unknown"}
        if q is None:
            month = month_of(today)
    if q is None:
        return [_list_row(e) for e in await month_entries(ctx, month, capped)]
    if month is None:
        back = today.year * 12 + today.month - SEARCH_MONTHS
        start, end = date(back // 12, back % 12 + 1, 1), month_range(month_of(today))[1]
    else:
        start, end = month_range(month)
    found = [e for e in await entries_between(ctx, start, end, SEARCH_READ) if matches(q, e.text)]
    if not found:
        return await _miss(ctx, hint=SEARCH_MISS)
    return {"matches": [_list_row(e) for e in found[:capped]], "total": len(found)}


@tool(
    "journal.get",
    "Read one journal entry in full by its id (from journal.list or journal.write's result): its whole text (up to"
    " 5000 characters), mood, day and times. Call it before changing the text of an entry whose list row is"
    " truncated." + _MISS,
    read_only=True,
)
async def journal_get(ctx: AppContext, entry_id: str) -> dict:
    entry = await ctx.repo(Entry).get(entry_id)
    if entry is None:
        return await _miss(ctx)
    return _row(entry)


@tool(
    "journal.update",
    "Change an existing journal entry by its id (from journal.list): any of text, append, mood, day; to add a new"
    " entry use journal.write. text replaces the whole entry. When the entry's list row is truncated, read it with"
    " journal.get first and send the whole new text, never the excerpt. To add to an entry, use append (the user's"
    ' added words; it goes at the end on a new line). A word the user asks to change in the entry ("sua chu met'
    ' thanh vui", "change tired to happy") is a text edit, not a mood: send the whole text with that word changed;'
    " change mood only when the user talks about how they felt. Leave out what stays the same. Returns the updated"
    " entry."
    " excerpt_sent means text was the list's excerpt and nothing changed; text_and_append means both were sent;"
    " too_long means the entry with append would pass 5000 characters; future_date means day is after the user's"
    " today." + _MISS + _TEXT + _DAY,
)
async def journal_update(
    ctx: AppContext,
    entry_id: str,
    text: EntryText | None = None,
    append: EntryText | None = None,
    mood: Mood | None = None,
    day: date | None = None,
) -> dict:
    # Audit A1 §1.2's order: future_date, text_and_append, the miss, excerpt_sent, too_long.
    if day is not None and _is_future(ctx, day):
        return {"error": "future_date"}
    if text is not None and append is not None:
        return {"error": "text_and_append"}
    # ponytail: read-then-write, as notes.update: an edit on the screen landing in between is lost.
    entry = await ctx.repo(Entry).get(entry_id)
    if entry is None:
        return await _miss(ctx)
    if text is not None and len(entry.text) > EXCERPT_CHARS and text == _cut(entry.text, EXCERPT_CHARS):
        # Only the server writes this excerpt (U+2026 at position 200), so this guesses at nothing the user said.
        return {"error": "excerpt_sent", "hint": _EXCERPT_SENT}
    if append is not None:
        try:
            text = _ENTRY_TEXT.validate_python(f"{entry.text}\n{append}" if entry.text else append)
        except ValidationError:
            return {"error": "too_long"}
    given = {"text": text, "mood": mood, "day": day}
    updated = await update_entry(ctx, str(entry.id), {k: v for k, v in given.items() if v is not None})
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    return _row(updated) | {"display": _card(updated, "updated")}


@tool(
    "journal.delete",
    "Delete a journal entry for good, by its id (from journal.list), only when the user asks. Returns the deleted"
    " id. "
    + CONFIRM_RULE
    + " not_found lists the newest entries as candidates: pick the one the user meant and call again with its id, or"
    " ask them.",
)
async def journal_delete(ctx: AppContext, entry_id: str, confirm: str | None = None) -> dict:
    entry = await ctx.repo(Entry).get(entry_id)
    if entry is None:
        return await _miss(ctx)
    target = _candidate(entry)
    asked = await confirm_gate(
        ctx, tool="journal.delete", key={"entry_id": target["id"]}, target=target, confirm=confirm
    )
    if asked is not None:
        return asked
    if await ctx.repo(Entry).delete(target["id"]) is None:
        return await _miss(ctx)
    # The stored id, whatever spelling of it the model passed.
    return {"deleted": target["id"]}


TOOLS = [journal_write, journal_list, journal_get, journal_update, journal_delete]
