import unicodedata
from typing import Annotated

from pydantic import Field, StringConstraints, TypeAdapter, ValidationError

from server.sdk import (
    CONFIRM_RULE,
    MISS_RETRY,
    PARTIAL_RULE,
    AppContext,
    DeleteIds,
    delete_set,
    fit,
    locate,
    not_found,
    shorten,
    tool,
    utc_now,
)

from .models import Note, NoteBody, NoteQuery, NoteTags, NoteTitle, to_out

# The body cap, checked on the appended whole: `append` alone fitting says nothing about the sum.
_BODY = TypeAdapter(NoteBody)
# The same cap as a number, read off NoteBody so the two cannot drift: notes.replace checks a result's length against
# it before building the result.
_BODY_CAP = next(m.max_length for m in NoteBody.__metadata__[0].metadata if hasattr(m, "max_length"))
# notes.replace's old and new, as journal.replace's: the model's copy of a passage, never stripped (a space can be
# the edit). 5000, not the body's 20000: a passage is a sentence or a paragraph, and a rewrite that long is not one.
Passage = Annotated[str, StringConstraints(min_length=1, max_length=5000)]
Replacement = Annotated[str, StringConstraints(max_length=5000)]
_NOT_IN_NOTE = (
    "old is not in the note's body. Read it with notes.get and copy the words as they are stored, or ask the user."
    " A word in the title is changed with notes.update title, not here."
)
# notes.get's page of a body. Measured (test_a_full_get_page_fits_the_dispatchers_cap_with_every_field_at_its_cap):
# with the title and all 20 tags at their caps and a body JSON writes at two characters each (quotes, newlines), a
# full page serializes to about 6,300 of the dispatcher's 8,000. 3000 would reach about 7,300, too near the edge.
BODY_PAGE = 2500
# How far back from the page edge notes.get looks for whitespace to cut at, so a word is not split.
WORD_SLACK = 40
_AMBIGUOUS = "old is in the note more than once. Send a longer old that is there once, or all=true to change every one."

# What a search row shows of a body it found the match in. A tool result is serialized and
# then truncated at DEFAULT_MAX_RESULT_CHARS (server/agent/dispatch.py, 8000) -- and a
# single body may be 20000 characters on its own, so returning whole bodies would blow the
# budget on one row and hand the model JSON cut mid-string. An excerpt keeps every row
# complete, which is the trade the cap is there to force.
EXCERPT_CHARS = 200
# Five, not ten, and measured rather than estimated: at every field's cap one row
# serializes to about 1,460 characters -- 880 of which is `tags`, twenty of them at forty
# characters each -- so ten rows reach 14,570 against the 8,000 cap and the dispatcher
# would cut the JSON mid-string, which is the exact failure EXCERPT_CHARS exists to
# prevent. Five worst-case rows are 7,285 and fit. Trimming `tags` instead would buy ten
# rows, but tags are what let the model answer "which of my #work notes" from one call,
# and five hits is enough to answer from.
SEARCH_LIMIT = 5
# notes.list's and notes.search's limit: the default is SEARCH_LIMIT, this is the most a call may ask for. Rows at
# every cap are about 1,460 characters, so a page of them is cut by `fit` at a whole row; usual notes all fit.
LIST_CAP = 20


# ChatCard.params values are capped at 200 characters (server/agent/protocol.py); a card
# that breaks the cap is dropped whole, so cut here rather than lose the card.
CARD_PARAM_CHARS = 200


def _card_excerpt(body: str) -> str:
    return body if len(body) <= CARD_PARAM_CHARS else body[: CARD_PARAM_CHARS - 1] + "…"


def _card_tags(tags: list[str]) -> str:
    # ponytail: comma-joined, so a tag that itself contains a comma reads as two on the card;
    # switch to a JSON list if a user ever reports it.
    joined = ""
    for tag in tags:
        candidate = f"{joined},{tag}" if joined else tag
        if len(candidate) > CARD_PARAM_CHARS:
            break
        joined = candidate
    return joined


def _excerpt(body: str) -> str:
    return body if len(body) <= EXCERPT_CHARS else body[:EXCERPT_CHARS] + "…"


# English, like todo's, and deliberately not the "mô tả tiếng Việt" the plan asked for: a
# tool description is read by the model, never by the user, so this is about comprehension
# rather than localization -- and the plan's own instruction to follow todo's tools exactly
# points the same way.
@tool("notes.add", "Save a new note for the user. Use tags to group related notes.")
async def notes_add(
    ctx: AppContext,
    title: NoteTitle,
    body: NoteBody = "",
    tags: NoteTags | None = None,
) -> dict:
    # The validation types come from models.py, so this tool and the REST create path
    # cannot drift apart on what a valid note is -- the same reason todo shares TaskTitle,
    # pinned there by a test that compares the two schemas.
    # One timestamp for both, exactly as create_note does it: the REST path holds
    # created_at == updated_at for a note nobody has edited, and an invariant held on
    # one of two write paths is not an invariant.
    now = utc_now()
    note = await ctx.repo(Note).insert(title=title, body=body, tags=tags or [], created_at=now, updated_at=now)
    out = to_out(note).model_dump(mode="json")
    out["display"] = _display(note)
    # The whole row, body included, unlike search below: the user just dictated this body
    # through the model, so it is already in context and the platform's truncation is only
    # a backstop for a pathological case.
    return out


def _display(note: Note) -> dict:
    # `display` is stripped by the platform before the model sees this and rendered as a
    # card in chat; tapping it opens the Notes screen on this note. No `subtitle`: a
    # subtitle must carry data, never a sentence the backend wrote in one language.
    params = {"noteId": str(note.id)}
    if note.body:
        params["excerpt"] = _card_excerpt(note.body)
    if note.tags:
        params["tags"] = _card_tags(note.tags)
    return {"app_id": "notes", "title": note.title, "params": params}


def _rows(notes: list[Note]) -> list[dict]:
    return [to_out(note).model_dump(mode="json") | {"body": _excerpt(note.body)} for note in notes]


async def _page(query, limit: int) -> dict:
    """notes.list's and notes.search's answer: the newest `limit` notes (1..LIST_CAP) and how many match."""
    total = await query.count()
    notes = await query.sort("-updated_at", "-_id").limit(max(1, min(limit, LIST_CAP))).to_list()
    return fit(lambda k: {"notes": _rows(notes[:k]), "total": total}, len(notes))


_MISS = (
    " The result not_found lists the most recently edited notes as candidates: pick the one the user meant and call"
    " again with its id, or ask them."
)


def _candidate(note: Note) -> dict:
    """A note as a miss lists it and a delete names it: notes.list's row, the title under name."""
    row = _rows([note])[0]
    return {"id": row.pop("id"), "name": row.pop("title"), **row}


def _named(note: Note) -> dict:
    """A note as a delete names it and reports it: the title cut, so 20 rows fit dispatch's 8,000 characters (a
    candidate row, body excerpt and tags, is about 1,460)."""
    return {"id": str(note.id), "name": shorten(note.title)}


async def _miss(ctx: AppContext) -> dict:
    """A note id that is no note of the user's: notes.list's rows, SEARCH_LIMIT of them for SEARCH_LIMIT's reason
    (plan ruling 4), the title under name."""
    repo = ctx.repo(Note)
    notes = await repo.find().sort("-updated_at", "-_id").limit(SEARCH_LIMIT).to_list()
    return not_found("note", [_candidate(n) for n in notes], total=await repo.count())


@tool(
    "notes.search",
    "Search the user's notes by words in the title or body. "
    f"Returns notes (the rows, newest first, with the body shortened; {SEARCH_LIMIT} unless limit asks for more, at"
    f" most {LIST_CAP}) and total (how many notes match in all). Notes with a very long body or many tags take more"
    " room, so fewer rows may come back than limit. When total is above the rows shown, narrow with a more specific"
    f" q, or ask for a larger limit (up to {LIST_CAP}). Each row has its id, which notes.get, notes.update,"
    " notes.replace and notes.delete need; notes.get has the whole body.",
    read_only=True,
)
async def notes_search(ctx: AppContext, q: NoteQuery, limit: int = SEARCH_LIMIT) -> dict:
    # A raw query dict through the scoped repo, which still applies `user_id == caller`.
    # Its own test rather than leaning on the REST one: this builds a second query dict,
    # so it could lose the scope on its own -- see
    # test_notes_search_tool_excludes_another_users_note.
    #
    # Sorted the way the REST list is, not by textScore, so the tool and the screen agree
    # on what "newest" means; see list_notes for why relevance ordering is not used.
    query = ctx.repo(Note).find({"$text": {"$search": q}})
    return await _page(query, limit)


@tool(
    "notes.list",
    "List the user's most recently edited notes, newest first, with the body shortened. Returns notes (the rows;"
    f" {SEARCH_LIMIT} unless limit asks for more, at most {LIST_CAP}) and total (how many notes there are in all, or"
    " with that tag). Notes with a very long body or many tags take more room, so fewer rows may come back than"
    " limit. When total is above the rows shown, narrow with tag or notes.search, or ask for a larger limit (up to"
    f" {LIST_CAP}). Each row has its id, which notes.get, notes.update, notes.replace and"
    " notes.delete need; notes.get has the whole body. tag narrows it to notes with that tag. To find a note by its"
    " words, use notes.search.",
    read_only=True,
)
async def notes_list(ctx: AppContext, tag: str | None = None, limit: int = SEARCH_LIMIT) -> dict:
    query = ctx.repo(Note).find(Note.tags == tag) if tag else ctx.repo(Note).find()
    return await _page(query, limit)


def _page_end(body: str, start: int) -> int:
    """Where the page from `start` ends: after the last whitespace in its final WORD_SLACK characters, so no word is
    split; with none there, at the page edge, stepped back off any combining mark so a decomposed letter stays whole.
    Python slices code points, so a surrogate pair is never split."""
    end = start + BODY_PAGE
    if end >= len(body):
        return len(body)
    for cut in range(end, max(start, end - WORD_SLACK), -1):
        if body[cut - 1].isspace():
            return cut
    while end > start + 1 and unicodedata.combining(body[end]):
        end -= 1
    return end


@tool(
    "notes.get",
    "Read one note by its id (from notes.list, notes.search or notes.add's result): its title, tags, times and"
    f" body. The body comes in pages of up to {BODY_PAGE} characters: body is the text from body_start (start,"
    " default 0), body_length the whole body's length, and more_from where the next page starts, or null when this"
    " page reaches the end. When you need the whole body, call again with start=more_from until more_from is null."
    " Call it before changing the words of a note whose list row is shortened, to copy them as stored; you can stop"
    " at the page that holds them, and for a word edit notes.replace needs no full read."
    " start_past_end means start is at or past body_length, which it gives." + _MISS,
    read_only=True,
)
async def notes_get(ctx: AppContext, note_id: str, start: Annotated[int, Field(ge=0)] = 0) -> dict:
    note = await ctx.repo(Note).get(note_id)
    if note is None:
        return await _miss(ctx)
    length = len(note.body)
    if start and start >= length:
        return {"error": "start_past_end", "body_length": length}
    end = _page_end(note.body, start)
    # The row as to_out gives it, the body paged: this is the one read that hands the model the body past
    # EXCERPT_CHARS, and a whole 20000-character body would pass the dispatcher's cap.
    return to_out(note).model_dump(mode="json") | {
        "body": note.body[start:end],
        "body_start": start,
        "body_length": length,
        "more_from": end if end < length else None,
    }


@tool(
    "notes.update",
    "Change a note by its id (from notes.list, notes.search or notes.get): a new title, a new set of tags, or"
    ' append, which adds text to the end of the body on a new line. To change words inside the body ("sua chu met'
    ' thanh vui", "change tired to happy"), use notes.replace; notes.get reads the whole body when the list row is'
    " shortened. Leave out what stays the same. Returns the updated note, its body shortened, and a card; too_long"
    " means the whole body would pass 20000 characters." + _MISS,
)
async def notes_update(
    ctx: AppContext,
    note_id: str,
    title: NoteTitle | None = None,
    append: NoteBody | None = None,
    tags: NoteTags | None = None,
) -> dict:
    # Append, never a replacement body: the model often sees only an excerpt of a body, so a
    # rewrite from it would silently drop everything past EXCERPT_CHARS. Words inside the
    # body change through notes.replace, which never needs the whole of it.
    # ponytail: read-then-write, so an edit on the screen landing in between is lost; a
    # $concat pipeline update if that ever shows.
    note = await ctx.repo(Note).get(note_id)
    if note is None:
        return await _miss(ctx)
    fields: dict = {}
    if title is not None:
        fields["title"] = title
    if tags is not None:
        fields["tags"] = tags
    if append:
        body = f"{note.body}\n{append}" if note.body else append
        try:
            fields["body"] = _BODY.validate_python(body)
        except ValidationError:
            return {"error": "too_long"}
    return await _save(ctx, note_id, fields)


async def _save(ctx: AppContext, note_id: str, fields: dict) -> dict:
    """notes.update's write and answer, which notes.replace shares: the row as notes.list shows it, and a card."""
    # updated_at bumped on every edit, as update_note does, so an edited note comes back to the top.
    updated = await ctx.repo(Note).update(note_id, fields | {"updated_at": utc_now()})
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    return _rows([updated])[0] | {"display": _display(updated)}


@tool(
    "notes.replace",
    "Change some words inside a note's body by its id (from notes.list, notes.search or notes.get): old is the"
    " passage as it stands in the body, new what goes in its place (empty to cut it; a note may be left with a title"
    ' only). Use it for any edit of a word or a sentence in a note ("sua chu met thanh vui", "change tired to'
    ' happy"), above all in a long one: it never needs the whole body. old is matched exactly; written without any'
    ' Vietnamese marks, it also finds the marked words, ignoring case ("met" finds "Met", stored with its marks).'
    " old must be in the body once; all=true changes every place it is. The title is not searched: change it with"
    " notes.update title. Returns the updated note, its body shortened, replaced (how many places changed) and a"
    " card. not_in_note means old is not in the body: read it with notes.get and copy the words as stored;"
    " ambiguous means old is there count times: send a longer old or all=true; too_long means the body would pass"
    " 20000 characters." + _MISS,
)
async def notes_replace(ctx: AppContext, note_id: str, old: Passage, new: Replacement, all: bool = False) -> dict:
    # ponytail: read-then-write, as notes.update: an edit on the screen landing in between is lost.
    note = await ctx.repo(Note).get(note_id)
    if note is None:
        return await _miss(ctx)
    # Composed, all three, as journal.replace: a keyboard can store decomposed marks the model copies back
    # composed. The body is saved composed, which shows the same.
    body, old, new = (unicodedata.normalize("NFC", part) for part in (note.body, old, new))
    spans = locate(body, old)
    if not spans:
        return {"error": "not_in_note", "hint": _NOT_IN_NOTE}
    if len(spans) > 1 and not all:
        return {"error": "ambiguous", "count": len(spans), "hint": _AMBIGUOUS}
    # The length first, from the real span widths (a folded span can be wider or narrower than old): building a body
    # the cap then refuses could take hundreds of millions of characters (a one-letter old, all=true, a long new).
    if len(body) + sum(len(new) - (end - start) for start, end in spans) > _BODY_CAP:
        return {"error": "too_long"}
    parts, at = [], 0
    for start, end in spans:
        parts += (body[at:start], new)
        at = end
    body = "".join([*parts, body[at:]])
    try:
        # A backstop, NoteBody being the rule: the length is checked above, and an empty body is a valid note (a title
        # alone), unlike an empty journal entry.
        body = _BODY.validate_python(body)
    except ValidationError:
        return {"error": "too_long"}
    saved = await _save(ctx, str(note.id), {"body": body})
    if "error" in saved:  # deleted while this ran
        return saved
    return saved | {"replaced": len(spans)}


@tool(
    "notes.delete",
    "Delete notes by their ids (from notes.list or notes.search), one to 20. Only when the user asks. Returns"
    " deleted: id and name (the title, cut to 80 characters) of each note this call deleted."
    " They stay in the trash for 30 days: trash.restore puts them back. "
    + CONFIRM_RULE
    + " One token covers every id in the call, and confirm_needed's target lists the notes. When any id matches no"
    " note, nothing changed: the result is the not_found error with the missed ids under ids and the most recently"
    " edited notes as candidates:" + MISS_RETRY + PARTIAL_RULE,
)
async def notes_delete(ctx: AppContext, note_ids: DeleteIds, confirm: str | None = None) -> dict:
    repo = ctx.repo(Note)

    async def remove(note: Note) -> dict | None:
        # None: gone since the read.
        return _named(note) if await repo.delete(str(note.id)) is not None else None

    return await delete_set(
        ctx,
        tool="notes.delete",
        arg="note_ids",
        plural="notes",
        ids=note_ids,
        confirm=confirm,
        get=repo.get,
        remove=remove,
        show=_named,
        miss=lambda: _miss(ctx),
    )


TOOLS = [notes_add, notes_search, notes_list, notes_get, notes_update, notes_replace, notes_delete]
