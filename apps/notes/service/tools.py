from server.sdk import AppContext, tool

from .models import Note, NoteBody, NoteTags, NoteTitle, to_out

# What a search row shows of a body it found the match in. A tool result is serialized and
# then truncated at DEFAULT_MAX_RESULT_CHARS (server/agent/dispatch.py, 8000) -- and a
# single body may be 20000 characters on its own, so returning whole bodies would blow the
# budget on one row and hand the model JSON cut mid-string. An excerpt keeps every row
# complete, which is the trade the cap is there to force.
EXCERPT_CHARS = 200
# Ten complete rows at roughly 500 characters each leaves headroom under the 8000 cap.
SEARCH_LIMIT = 10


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
    note = await ctx.repo(Note).insert(title=title, body=body, tags=tags or [])
    out = to_out(note).model_dump(mode="json")
    # `display` is stripped by the platform before the model sees this and rendered as a
    # card in chat; tapping it opens the Notes screen on this note. No `subtitle`: a
    # subtitle must carry data, never a sentence the backend wrote in one language.
    out["display"] = {"app_id": "notes", "title": note.title, "params": {"noteId": str(note.id)}}
    # The whole row, body included, unlike search below: the user just dictated this body
    # through the model, so it is already in context and the platform's truncation is only
    # a backstop for a pathological case.
    return out


@tool(
    "notes.search",
    "Search the user's notes by words in the title or body. "
    f"Returns at most {SEARCH_LIMIT} notes, newest first, with the body shortened.",
)
async def notes_search(ctx: AppContext, q: str) -> list[dict]:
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
    out = []
    for note in rows:
        row = to_out(note).model_dump(mode="json")
        row["body"] = _excerpt(note.body)
        out.append(row)
    return out


TOOLS = [notes_add, notes_search]
