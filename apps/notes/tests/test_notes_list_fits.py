import sys

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import AppContext


async def test_notes_list_and_search_at_every_cap_fit_the_dispatchers_cap(notes_client, notes_user):
    # Consistency spec §4: limit 20 asked for, every note at its title, tag and body caps (a row is about 1,460
    # characters): the page is cut at a whole row, and total counts every note.
    tools = sys.modules["superin_apps.notes.service.tools"]
    models = sys.modules["superin_apps.notes.service.models"]
    c = AppContext(user_id=notes_user, app_id="notes")
    await models.Note.insert_many(
        [
            models.Note(
                user_id=notes_user,
                title="T" * 195 + f"{n:05d}",
                body="capacious " + "ệ" * 400,
                tags=["g" * 39 + chr(97 + t) for t in range(20)],
            )
            for n in range(25)
        ]
    )
    for tool, args in ((tools.notes_list, {"limit": 20}), (tools.notes_search, {"q": "capacious", "limit": 20})):
        page = await dispatch(tool.__tool__, c, args)
        assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
        assert 1 <= len(page.payload["notes"]) <= 20 and page.payload["total"] == 25
    # Short notes: the whole 20 come back.
    await models.Note.find(models.Note.user_id == notes_user).delete()
    await models.Note.insert_many([models.Note(user_id=notes_user, title=f"n{n}") for n in range(25)])
    page = await dispatch(tools.notes_list.__tool__, c, {"limit": 20})
    assert len(page.payload["notes"]) == 20 and page.payload["total"] == 25
    assert len((await dispatch(tools.notes_list.__tool__, c, {})).payload["notes"]) == 5
