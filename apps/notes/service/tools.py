from pydantic import TypeAdapter, ValidationError

from server.sdk import CONFIRM_RULE, AppContext, confirm_gate, not_found, tool, utc_now

from .models import Note, NoteBody, NoteQuery, NoteTags, NoteTitle, to_out

# The body cap, checked on the appended whole: `append` alone fitting says nothing about the sum.
_BODY = TypeAdapter(NoteBody)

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


_MISS = (
    " The result not_found lists the most recently edited notes as candidates: pick the one the user meant and call"
    " again with its id, or ask them."
)


def _candidate(note: Note) -> dict:
    """A note as a miss lists it and a delete names it: notes.list's row, the title under name."""
    row = _rows([note])[0]
    return {"id": row.pop("id"), "name": row.pop("title"), **row}


async def _miss(ctx: AppContext) -> dict:
    """A note id that is no note of the user's: notes.list's rows, SEARCH_LIMIT of them for SEARCH_LIMIT's reason
    (plan ruling 4), the title under name."""
    repo = ctx.repo(Note)
    notes = await repo.find().sort("-updated_at", "-_id").limit(SEARCH_LIMIT).to_list()
    return not_found("note", [_candidate(n) for n in notes], total=await repo.count())


@tool(
    "notes.search",
    "Search the user's notes by words in the title or body. "
    f"Returns at most {SEARCH_LIMIT} notes, newest first, with the body shortened. Each row has its id, which"
    " notes.update and notes.delete need.",
    read_only=True,
)
async def notes_search(ctx: AppContext, q: NoteQuery) -> list[dict]:
    # A raw query dict through the scoped repo, which still applies `user_id == caller`.
    # Its own test rather than leaning on the REST one: this builds a second query dict,
    # so it could lose the scope on its own -- see
    # test_notes_search_tool_excludes_another_users_note.
    #
    # Sorted the way the REST list is, not by textScore, so the tool and the screen agree
    # on what "newest" means; see list_notes for why relevance ordering is not used.
    rows = (
        await ctx.repo(Note).find({"$text": {"$search": q}}).sort("-updated_at", "-_id").limit(SEARCH_LIMIT).to_list()
    )
    return _rows(rows)


@tool(
    "notes.list",
    f"List the user's {SEARCH_LIMIT} most recently edited notes, newest first, with the body shortened. Each row"
    " has its id, which notes.update and notes.delete need;"
    " tag narrows it to notes with that tag. To find a note by its words, use notes.search.",
    read_only=True,
)
async def notes_list(ctx: AppContext, tag: str | None = None) -> list[dict]:
    query = ctx.repo(Note).find(Note.tags == tag) if tag else ctx.repo(Note).find()
    return _rows(await query.sort("-updated_at", "-_id").limit(SEARCH_LIMIT).to_list())


@tool(
    "notes.update",
    "Change a note by its id (from notes.list or notes.search): a new title, a new set of tags, or"
    " append, which adds text to the end of the body on a new line. Leave out what stays the same."
    " Returns the updated note and a card; too_long means the whole body would pass 20000 characters." + _MISS,
)
async def notes_update(
    ctx: AppContext,
    note_id: str,
    title: NoteTitle | None = None,
    append: NoteBody | None = None,
    tags: NoteTags | None = None,
) -> dict:
    # Append, never a replacement body: the model only ever sees an excerpt of a body, so a
    # rewrite from it would silently drop everything past EXCERPT_CHARS.
    # ponytail: read-then-write, so an edit on the screen landing in between is lost; a
    # $concat pipeline update if that ever shows.
    repo = ctx.repo(Note)
    note = await repo.get(note_id)
    if note is None:
        return await _miss(ctx)
    fields: dict = {"updated_at": utc_now()}  # bumped on every edit, as update_note does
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
    updated = await repo.update(note_id, fields)
    if updated is None:  # deleted while this ran
        return await _miss(ctx)
    return _rows([updated])[0] | {"display": _display(updated)}


@tool(
    "notes.delete",
    "Delete a note by its id (from notes.list or notes.search). Only when the user asks. Returns the deleted id. "
    + CONFIRM_RULE
    + _MISS,
)
async def notes_delete(ctx: AppContext, note_id: str, confirm: str | None = None) -> dict:
    note = await ctx.repo(Note).get(note_id)
    if note is None:
        return await _miss(ctx)
    target = _candidate(note)
    asked = await confirm_gate(ctx, tool="notes.delete", key={"note_id": target["id"]}, target=target, confirm=confirm)
    if asked is not None:
        return asked
    if await ctx.repo(Note).delete(target["id"]) is None:
        return await _miss(ctx)
    return {"deleted": target["id"]}


TOOLS = [notes_add, notes_search, notes_list, notes_update, notes_delete]
