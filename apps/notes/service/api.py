from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, Query, Response

from server.sdk import (
    DEFAULT_LIMIT,
    MAX_LIMIT,
    AppContext,
    AppError,
    decode_cursor,
    encode_cursor,
    get_app_context,
    utc_now,
)

from .models import Note, NoteCreate, NoteOut, NotePage, NoteQuery, NoteUpdate, to_out

router = APIRouter()
# Identity only. The platform gates every route of this router on install + entitlement at
# mount time (server/main.py); a plugin cannot skip that check and has nothing to add.
Ctx = Depends(get_app_context)


@router.get("/notes", response_model=NotePage)
async def list_notes(
    ctx: AppContext = Ctx,
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
    q: NoteQuery | None = Query(default=None),
    tag: str | None = Query(default=None, min_length=1, max_length=40),
) -> NotePage:
    """List, search and tag-filter, all one route because they are one page shape.

    `q` and `tag` **combine** rather than one winning: they are independent clauses on the
    same scoped query, "search my #work notes" is the obvious thing to want, and rejecting
    the pair would be a restriction with nothing behind it. Both are also optional, so the
    bare route is the plain list.

    Ordering is `-updated_at, -_id` in every mode, including `q`. A `$text` query *can* be
    sorted by `{"$meta": "textScore"}` and that would be better relevance -- but relevance
    ordering cannot be keyset-paginated, because a score is not a stable cursor position,
    and the paging contract is repo-wide (server/pagination.py). Consistent paging beats
    better ranking here; a search that needs ranking needs a different pagination scheme
    first, and that is a platform decision rather than this plugin's.
    """
    repo = ctx.repo(Note)
    clauses: list[dict] = []
    if q:
        # A raw query dict through the scoped repo, which still applies
        # `user_id == caller`. The case that matters -- a $text search for a word that
        # appears only in another user's note returns nothing -- is
        # test_search_excludes_another_users_matching_note, which was calibrated by
        # taking the scope away and watching it fail.
        clauses.append({"$text": {"$search": q}})
    if tag:
        # Equality against a list field is containment in Mongo; no $elemMatch needed for
        # a scalar.
        clauses.append({"tags": tag})
    if cursor:
        at, doc_id = decode_cursor(cursor)
        # Strictly "older than the last row seen", with _id breaking ties on identical
        # timestamps so no row is returned twice or skipped.
        clauses.append(
            {
                "$or": [
                    {"updated_at": {"$lt": at}},
                    {"updated_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
                ]
            }
        )
    # Fetch one extra to learn whether another page exists without a count().
    rows = await repo.find(*clauses).sort("-updated_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    # `has_more` already implies a non-empty page: it is `len(rows) > limit` and `limit`
    # is at least 1, so a second `and rows` guard would be dead.
    next_cursor = encode_cursor(rows[-1].updated_at, str(rows[-1].id)) if has_more else None
    return NotePage(items=[to_out(n) for n in rows], next_cursor=next_cursor)


@router.post("/notes", response_model=NoteOut, status_code=201)
async def create_note(body: NoteCreate, ctx: AppContext = Ctx) -> NoteOut:
    # One timestamp for both, so a fresh note reports created_at == updated_at by
    # construction rather than by two reads landing in the same millisecond -- which,
    # measured, two adjacent utc_now() calls do. What this forecloses is a later second
    # read placed after an await, which does not. `notes.add` does the same, so the
    # invariant holds on both write paths.
    now = utc_now()
    note = await ctx.repo(Note).insert(
        title=body.title,
        body=body.body,
        tags=body.tags,
        created_at=now,
        updated_at=now,
    )
    return to_out(note)


async def _owned_or_404(note_id: str, ctx: AppContext) -> Note:
    note = await ctx.repo(Note).get(note_id)
    if note is None:
        raise AppError("notes_note_not_found", status_code=404)
    return note


@router.patch("/notes/{note_id}", response_model=NoteOut)
async def update_note(note_id: str, body: NoteUpdate, ctx: AppContext = Ctx) -> NoteOut:
    note = await _owned_or_404(note_id, ctx)
    if body.title is not None:
        note.title = body.title
    if body.body is not None:
        note.body = body.body
    if body.tags is not None:
        note.tags = body.tags
    # Bumped on every accepted PATCH, which is what puts the note back at the top of a
    # list ordered by it. Not conditional on anything having actually changed: "the user
    # touched this note" is the fact the ordering is about.
    note.updated_at = utc_now()
    await note.save()
    return to_out(note)


@router.delete("/notes/{note_id}", status_code=204)
async def delete_note(note_id: str, ctx: AppContext = Ctx) -> Response:
    note = await _owned_or_404(note_id, ctx)
    await note.delete()
    return Response(status_code=204)
