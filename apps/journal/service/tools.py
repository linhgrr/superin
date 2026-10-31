import unicodedata
from datetime import UTC, date, datetime, timedelta
from typing import Annotated, get_args
from zoneinfo import ZoneInfo

from pydantic import StringConstraints, TypeAdapter, ValidationError

from server.sdk import (
    CONFIRM_RULE,
    RANGE,
    SEARCH_MISS,
    AppContext,
    DeleteIds,
    SearchQuery,
    day_range,
    delete_set,
    locate,
    matches,
    not_found,
    one_period,
    shorten,
    span,
    tool,
)

from .entries import entries_between, insert_entry, month_of, month_range, mood_counts, update_entry
from .models import ENTRY_CHARS, Entry, EntryText, Month, Mood, to_out

# A list row's and a card's share of a long entry. ChatCard params are capped at 200 characters
# (server/agent/models.py; a card over the cap is dropped whole), and a list row must stay whole
# inside the dispatcher's result cap -- Notes' EXCERPT_CHARS, for Notes' reason.
EXCERPT_CHARS = 200
# The card's title, what an older client's DefaultChatCard shows: the excerpt's first line.
TITLE_CHARS = 80
# Measured (test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap): one row at every field's cap, truncated
# included, serializes to about 395 characters, and the envelope (days, total, moods, days_written) about 230, so
# 20 rows pass the dispatcher's 8,000 (server/agent/dispatch.py) and 19 are about 7,750 (range-reads spec §3).
# The spec's general cap of 50 would cut the JSON mid-string.
LIST_CAP = 19
# What a search reads before it filters (tool contract v2 §6, range-reads spec §3): the newest entries of its
# period, then q in Python; complete is false when the read stopped here.
SCAN_CAP = 1000
# A search with no month looks this many months back, this one included.
SEARCH_MONTHS = 12
# A miss's candidates (audit A1 §1.4): 19, not NEWEST_CANDIDATES' 20. The miss's envelope takes 20 such rows to about
# 8,120 characters, past the cap; 19 are about 7,725. Lowered here, never the platform's NEWEST_CANDIDATES.
MISS_ROWS = 19
# The entry cap, checked on the appended whole: `append` alone fitting says nothing about the sum (Notes' _BODY).
_ENTRY_TEXT = TypeAdapter(EntryText)
# journal.replace's old and new: the model's copy of a passage, never stripped (a space can be the edit).
Passage = Annotated[str, StringConstraints(min_length=1, max_length=5000)]
Replacement = Annotated[str, StringConstraints(max_length=5000)]
_NOT_IN_ENTRY = (
    "old is not in the entry. Read it with journal.get and copy the words as they are stored, or ask the user."
)
_AMBIGUOUS = (
    "old is in the entry more than once. Send a longer old that is there once, or all=true to change every one."
)
_EMPTY = "That would leave the entry empty. To remove the entry, use journal.delete."
_EXCERPT_SENT = (
    "That is the list's excerpt, not the whole entry. To change some words use journal.replace; to rewrite it, read"
    " it with journal.get and send the whole new text; to add to it, use append."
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


def _named(entry: Entry) -> dict:
    """An entry as a delete names it and reports it: the text cut, so 20 rows fit dispatch's 8,000 characters."""
    return {"id": str(entry.id), "name": shorten(entry.text), "day": entry.day.isoformat()}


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
    "List the user's journal entries, newest first, each text cut to 200 characters. Every answer has from_day and"
    " to_day (the days it covered, YYYY-MM-DD, both included), entries (the rows, at most limit), total (how many"
    " entries matched), moods (how many entries had each of great, good, okay, low and bad) and days_written (on"
    " how many different days the user wrote). moods and days_written count every entry in the period: use them"
    " for 'how was my week/month'; read the rows to quote or explain. Each row has its id, which journal.get,"
    " journal.update, journal.replace and journal.delete need. A row with truncated true is an excerpt;"
    " journal.get has the whole text. limit is capped at "
    + str(LIST_CAP)
    + "."
    + _MONTH
    + " For a week or any other span give from_day/to_day instead; month and from_day/to_day together answer"
    " invalid_range."
    + RANGE
    + " q keeps only the entries whose whole text contains it, ignoring case and Vietnamese marks ('da lat' finds"
    " 'Di Da Lat'): use it to find the entry the user means. With q and no period it searches the last 12 months,"
    " this one included (from_day and to_day say which); it reads up to 1000 entries of the period, total, moods"
    " and days_written then count the matches, and complete is false when the search stopped at that cap. When"
    " nothing matches q, not_found lists the newest entries as candidates.",
    read_only=True,
)
async def journal_list(
    ctx: AppContext,
    month: Month | None = None,
    limit: int = 10,
    q: SearchQuery | None = None,
    from_day: date | None = None,
    to_day: date | None = None,
) -> dict:
    # Range-reads spec §3: one shape; the server counts moods and days over every match, not over the rows shown.
    if refused := one_period(month, from_day or to_day):
        return refused
    capped = max(1, min(limit, LIST_CAP))
    today = _today(ctx)
    if from_day is not None or to_day is not None:
        window = day_range(today, from_day, to_day)
        if isinstance(window, dict):
            return window
        start, end = window
    elif month is not None:
        start, end = month_range(month)
    elif today is None:
        return {"error": "timezone_unknown"}
    elif q is None:
        start, end = month_range(month_of(today))
    else:
        back = today.year * 12 + today.month - SEARCH_MONTHS
        start, end = date(back // 12, back % 12 + 1, 1), month_range(month_of(today))[1]
    out = span(start, end)
    if q is None:
        rows = await entries_between(ctx, start, end, capped)
        moods, days = await mood_counts(ctx, start, end)
        total = sum(moods.values())
    else:
        scanned = await entries_between(ctx, start, end, SCAN_CAP + 1)
        if len(scanned) > SCAN_CAP:
            out["complete"] = False
            scanned = scanned[:SCAN_CAP]
        found = [e for e in scanned if matches(q, e.text)]
        if not found:
            return await _miss(ctx, hint=SEARCH_MISS)
        rows, total, days = found[:capped], len(found), len({e.day for e in found})
        moods = {mood: sum(e.mood == mood for e in found) for mood in get_args(Mood)}
    return {**out, "entries": [_list_row(e) for e in rows], "total": total, "moods": moods, "days_written": days}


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
    " entry use journal.write. text replaces the whole entry: use it only to rewrite all of it. To change a word or a"
    ' sentence in it ("sua chu met thanh vui", "change tired to happy"), use journal.replace: that is a text edit,'
    " not a mood. When the entry's list row is truncated, read it with journal.get first and send the whole new"
    " text, never the excerpt. To add to an entry, use append (the user's added words; it goes at the end on a new"
    " line). Change mood only when the user talks about how they felt. Leave out what stays the same. Returns the"
    " updated entry."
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
    "journal.replace",
    "Change some words inside an existing journal entry by its id (from journal.list): old is the passage as it"
    " stands in the entry, new what goes in its place (empty to cut it). Use it for any edit of a word or a sentence"
    ' ("sua chu met thanh vui", "change tired to happy"), above all in a long entry: it never needs the whole text.'
    " old is matched exactly; written without any Vietnamese marks, it also finds the marked words, ignoring case"
    ' ("met" finds "Met", stored with its marks). old must be in the entry once; all=true changes every place it is.'
    " Returns the updated entry and replaced, how many places changed."
    " not_in_entry means old is not in the entry: read it with journal.get and copy the words as stored;"
    " ambiguous means old is there count times: send a longer old or all=true; empty means the entry would be left"
    " empty (use journal.delete); too_long means the entry would pass 5000 characters." + _MISS,
)
async def journal_replace(ctx: AppContext, entry_id: str, old: Passage, new: Replacement, all: bool = False) -> dict:
    # ponytail: read-then-write, as journal.update: an edit on the screen landing in between is lost.
    entry = await ctx.repo(Entry).get(entry_id)
    if entry is None:
        return await _miss(ctx)
    # Composed, all three: a keyboard can store decomposed marks the model copies back composed. The entry is saved
    # composed, which shows the same.
    text, old, new = (unicodedata.normalize("NFC", part) for part in (entry.text, old, new))
    spans = locate(text, old)
    if not spans:
        return {"error": "not_in_entry", "hint": _NOT_IN_ENTRY}
    if len(spans) > 1 and not all:
        return {"error": "ambiguous", "count": len(spans), "hint": _AMBIGUOUS}
    # The result's length before it is built: a one-letter old found everywhere with all=true and a long new would
    # otherwise build millions of characters only to be refused. A folded span can be wider than old.
    if len(text) + sum(len(new) - (end - start) for start, end in spans) > ENTRY_CHARS:
        return {"error": "too_long"}
    edges = [0, *(edge for span in spans for edge in span), len(text)]
    text = new.join(text[edges[i] : edges[i + 1]] for i in range(0, len(edges), 2))
    try:
        text = _ENTRY_TEXT.validate_python(text)
    except ValidationError as error:
        if error.errors()[0]["type"] == "string_too_long":
            return {"error": "too_long"}
        return {"error": "empty", "hint": _EMPTY}
    updated = await update_entry(ctx, str(entry.id), {"text": text})
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    return _row(updated) | {"replaced": len(spans), "display": _card(updated, "updated")}


@tool(
    "journal.delete",
    "Delete journal entries for good, by their ids (from journal.list), one to 20, only when the user asks."
    " Returns deleted: id, name (the text, cut to 80 characters) and day of each entry this call deleted."
    " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the entries. When any id matches no"
    " entry, nothing changed: the result is the not_found error with the missed ids under ids and the newest"
    " entries as candidates: pick the one the user meant and call again with its id, or ask them.",
)
async def journal_delete(ctx: AppContext, entry_ids: DeleteIds, confirm: str | None = None) -> dict:
    repo = ctx.repo(Entry)

    async def remove(entry: Entry) -> dict | None:
        # None: gone since the read.
        return _named(entry) if await repo.delete(str(entry.id)) is not None else None

    return await delete_set(
        ctx,
        tool="journal.delete",
        arg="entry_ids",
        plural="entries",
        ids=entry_ids,
        confirm=confirm,
        get=repo.get,
        remove=remove,
        show=_named,
        miss=lambda: _miss(ctx),
    )


TOOLS = [journal_write, journal_list, journal_get, journal_update, journal_replace, journal_delete]
