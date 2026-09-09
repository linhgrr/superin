from typing import Annotated

from beanie import Document
from pydantic import BaseModel, Field
from pymongo import IndexModel

from server.sdk import Page, UtcMillis, utc_now

# Single source of truth for each field two entry points both accept. The REST create
# path and the notes.add tool write the same collection, so a cap that lives on only one
# of them is a cap the other silently ignores -- the same argument as todo's TaskTitle.
#
# A note has a body, so the title is the line you scan a list by, not the content: 200 is
# a generous heading and still short enough that the list stays readable.
NoteTitle = Annotated[str, Field(min_length=1, max_length=200)]
# The content, and the only field a user has a real reason to make long. Capped anyway:
# an uncapped string on a user-writable document is an unbounded write, and 20k
# characters is around 4000 words -- past what this plugin's single-screen UI can show.
NoteBody = Annotated[str, Field(max_length=20_000)]
# Both bounds matter. Without the per-tag cap a single 20k-character "tag" walks straight
# past the body cap; without the list cap the document grows without limit. Twenty is
# what the chip row can show before it stops being a filter and starts being a wall.
NoteTags = Annotated[
    list[Annotated[str, Field(min_length=1, max_length=40)]],
    Field(max_length=20),
]
# What may be searched for. Shared for the same reason as the fields above, and it was
# the one user-writable input that had a cap on the REST path and none on the tool path:
# `notes.search` took a bare `str`, so the AI route accepted an empty query and an
# arbitrarily long one that MongoDB would then tokenise. 200 is the title cap -- a query
# longer than the longest thing it can match is not a query.
NoteQuery = Annotated[str, Field(min_length=1, max_length=200)]


class Note(Document):
    # user_id is not optional: ScopedRepo (server/sdk/context.py) filters and inserts on
    # it, and server/loader.py refuses a DOCUMENTS entry without it at import time.
    user_id: str
    title: str
    body: str = ""
    tags: list[str] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)
    # Set on every write, not only on create: the list sorts by it, so a note the user
    # just edited has to come back to the top.
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        # One namespace per plugin in the shared database. The loader refuses a name that
        # does not start with "notes." -- without it Beanie falls back to the class name
        # and this collection lands beside the platform's own.
        name = "notes.notes"
        indexes = [
            # list_notes filters on user_id and sorts by -updated_at, -_id. Without this
            # the list is a collection scan plus an in-memory sort that additionally
            # *errors* once the sort set passes MongoDB's 32MB limit. The _id component
            # keeps the keyset tiebreaker (server/pagination.py) index-covered.
            IndexModel([("user_id", 1), ("updated_at", -1), ("_id", -1)]),
            # Multikey, for filtering a user's notes by tag. The user_id prefix is what
            # keeps the scan inside one user's rows.
            IndexModel([("user_id", 1), ("tags", 1)]),
            # Search. MongoDB allows exactly one text index per collection, so this is
            # the only one and it has to cover both fields worth searching.
            #
            # The equality prefix in front of the text keys is deliberate: it is legal
            # (Mongo builds it as `[('user_id', 1), ('_fts', 'text'), ('_ftsx', 1)]`), and
            # it is what keeps a per-user search index-covered rather than searching every
            # user's notes and filtering afterwards. The cost of the prefix is that a
            # $text query *must* then carry a user_id equality predicate -- which
            # `ctx.repo(Note).find()` adds. Both halves are load-bearing and both are
            # tested: deleting this index fails every search test in the plugin.
            #
            # default_language stays MongoDB's own `english`, and that is a choice rather
            # than an inherited default: the target market is overseas (2026-09-06), and
            # english stemming makes "meetings" match "meeting", which `none` does not.
            # If note content in a second language ever matters, the escape hatch is a
            # per-document field named by `language_override` -- add the field then, and
            # do not build language detection for it.
            IndexModel([("user_id", 1), ("title", "text"), ("body", "text")]),
        ]


class NoteOut(BaseModel):
    id: str
    title: str
    body: str
    tags: list[str]
    created_at: UtcMillis
    updated_at: UtcMillis


class NoteCreate(BaseModel):
    title: NoteTitle
    body: NoteBody = ""
    tags: NoteTags = []


class NoteUpdate(BaseModel):
    # All optional: a partial update must be able to change the body without resending a
    # title, and `None` here means "leave it alone" rather than "clear it".
    title: NoteTitle | None = None
    body: NoteBody | None = None
    tags: NoteTags | None = None


def to_out(note: Note) -> NoteOut:
    return NoteOut(
        id=str(note.id),
        title=note.title,
        body=note.body,
        tags=note.tags,
        created_at=note.created_at,
        updated_at=note.updated_at,
    )


class NotePage(Page[NoteOut]):
    pass


DOCUMENTS = [Note]
