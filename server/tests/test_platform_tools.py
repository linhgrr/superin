from types import SimpleNamespace

import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai import ModelRetry
from pydantic_ai.messages import ModelResponse, ToolCallPart

from server.agent.models import ChatAskOption
from server.agent.platform_tools import (
    ASK_RULE,
    AppOffers,
    Offer,
    ask_output,
    install_tool,
    offers_prompt,
    suggest_tool,
)
from server.config import Settings
from server.models import UserApp
from server.sdk import AppContext
from server.tests.conftest import TEST_DB

CTX = AppContext(user_id="u1")


@pytest.fixture
async def apps_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(database=client[TEST_DB], document_models=[UserApp])
    yield
    client.close()


def _offers(premium_active=False, **kw) -> AppOffers:
    return AppOffers(
        offers={
            "habits": Offer("habits", "Habits", False, False, ["Track a habit."]),
            "expenses": Offer("expenses", "Expenses", True, False, ["Log an expense."]),
            "notes": Offer("notes", "Notes", True, True, ["Save a note."]),
        },
        premium_active=premium_active,
        live=frozenset({"todo"}),
        **kw,
    )


async def _call(tool_def, **args):
    return await tool_def.fn(CTX, **args)


async def test_suggest_a_free_app():
    offers = _offers()
    out = await _call(suggest_tool(offers), app_id="habits")
    assert out == {"suggested": "habits", "name": "Habits", "premium": False, "needs_premium": False}
    assert offers.offered_now == {"habits"}


async def test_suggest_a_premium_app_to_a_free_user_offers_the_upgrade():
    out = await _call(suggest_tool(_offers()), app_id="expenses")
    assert out["needs_premium"] is True
    assert out["hint"].isascii() and "price" in out["hint"]


async def test_a_second_offer_in_the_conversation_draws_no_card():
    offers = _offers(offered_before={"expenses"})
    out = await _call(suggest_tool(offers), app_id="expenses")
    assert out["already_offered"] is True and "error" not in out
    out = await _call(suggest_tool(offers), app_id="habits")
    again = await _call(suggest_tool(offers), app_id="habits")
    assert again["already_offered"] is True


async def test_suggest_never_raises_on_a_bad_id():
    out = await _call(suggest_tool(_offers()), app_id="bogus")
    assert out["error"] == "not_found" and out["entity"] == "app"
    assert {c["id"] for c in out["candidates"]} == {"habits", "expenses", "notes"}
    live = await _call(suggest_tool(_offers()), app_id="todo")
    assert live["error"] == "already_installed"


async def test_suggesting_an_app_installed_earlier_this_turn_says_already_installed(apps_db):
    offers = _offers()
    await _call(install_tool(offers), app_id="habits")
    out = await _call(suggest_tool(offers), app_id="habits")
    assert out["error"] == "already_installed" and offers.offered_now == set()


async def test_a_premium_install_payload_has_no_loop_flag(apps_db):
    offers = _offers()
    await _call(suggest_tool(offers), app_id="expenses")
    out = await _call(install_tool(offers), app_id="expenses")
    assert out["error"] == "needs_premium" and "already_carded" not in out


async def test_install_adds_the_app_and_unlocks_its_tools(apps_db):
    offers = _offers()
    out = await _call(install_tool(offers), app_id="habits")
    assert out["installed"] == "habits" and "already" not in out
    assert offers.unlocked == {"habits"}
    assert await UserApp.find(UserApp.user_id == "u1", UserApp.app_id == "habits").count() == 1


async def test_install_racing_a_tap_is_ok_and_still_unlocks(apps_db):
    await UserApp(user_id="u1", app_id="habits").insert()
    offers = _offers()
    out = await _call(install_tool(offers), app_id="habits")
    assert out["already"] is True and out["hint"]
    assert offers.unlocked == {"habits"}


async def test_install_of_a_premium_app_for_a_free_user_adds_nothing(apps_db):
    offers = _offers()
    for app_id in ("expenses", "notes"):  # never installed, and installed with Premium lapsed
        out = await _call(install_tool(offers), app_id=app_id)
        assert out["error"] == "needs_premium" and out["upgrade"] == "premium"
    assert await UserApp.find(UserApp.user_id == "u1").count() == 0
    assert offers.unlocked == set()


async def test_install_of_a_premium_app_for_a_premium_user(apps_db):
    out = await _call(install_tool(_offers(premium_active=True)), app_id="expenses")
    assert out["installed"] == "expenses"


async def test_install_never_raises_on_a_bad_id(apps_db):
    out = await _call(install_tool(_offers()), app_id="bogus")
    assert out["error"] == "not_found"


def test_the_prompt_block_for_a_free_user():
    text = offers_prompt(_offers())
    assert text.startswith("Apps the user can add (not usable yet). The user is on the free plan;")
    assert "- habits: Track a habit." in text
    assert "- expenses (Premium): Log an expense." in text
    assert "- notes (Premium, already installed; Premium lapsed): Save a note." in text
    assert "Premium, honestly:" in text and "never call Premium free" in text
    assert "or present it as a deal, an offer or a promotion" in text
    assert "call apps.suggest for that app in the same turn" in text
    assert "never describe one without it" in text
    # The card draws under the reply; a reply that points "above" sends the user looking the wrong way.
    assert "The card shows right under your reply" in text
    assert text.isascii()


def test_the_prompt_block_names_apps_already_offered_here():
    text = offers_prompt(_offers(offered_before={"expenses", "gone"}))
    assert "Already offered in this conversation: expenses. Do not offer these again" in text
    assert "call apps.install with its id" in text
    assert text.isascii()
    assert "Already offered" not in offers_prompt(_offers())


def test_the_prompt_block_for_a_premium_user_drops_the_pitch():
    offers = _offers(premium_active=True)
    offers.offers.pop("notes")  # a Premium user has no lapsed app
    text = offers_prompt(offers)
    assert "The user has Premium." in text
    assert "- expenses (Premium): Log an expense." in text
    assert "Premium, honestly:" not in text


def test_nothing_to_offer_is_no_block():
    assert offers_prompt(AppOffers(offers={}, premium_active=False)) is None


def test_both_descriptions_follow_the_contract():
    for tool_def in (suggest_tool(_offers()), install_tool(_offers())):
        assert tool_def.description.isascii()
        assert "Apps the user can add" in tool_def.description
        assert "not_found" in tool_def.description
    assert "already_installed" in suggest_tool(_offers()).description
    assert "already true" in install_tool(_offers()).description


def test_the_ask_tool_follows_the_contract():
    output = ask_output()
    assert (output.name, output.max_retries) == ("chat__ask", 2)
    for phrase in (
        "a currency you cannot tell",
        "not_found",
        "confirm_needed",
        "ends your turn",
        "1-300",
        "2-6",
        "1-40",
        "1-128",
        "unique",
        "destructive",
        "multi",
        "plain text",
    ):
        assert phrase in output.description, phrase
    assert output.description.isascii() and ASK_RULE.isascii()


def _run(*parts: ToolCallPart) -> SimpleNamespace:
    """The two RunContext fields chat.ask reads: the run's messages so far and its own call's id."""
    return SimpleNamespace(messages=[ModelResponse(parts=list(parts))] if parts else [], tool_call_id="ask-1")


def test_a_repeated_label_or_value_is_sent_back_to_the_model():
    fn = ask_output().output
    a, b = ChatAskOption(label="A", value="a"), ChatAskOption(label="B", value="b")
    with pytest.raises(ModelRetry, match="same label"):
        fn(_run(), "Q?", [a, ChatAskOption(label="A", value="z")])
    with pytest.raises(ModelRetry, match="same value"):
        fn(_run(), "Q?", [a, ChatAskOption(label="Z", value="a")])
    assert [o.value for o in fn(_run(), "Q?", [a, b], multi=True).options] == ["a", "b"]


def test_an_ask_in_the_same_response_as_another_tool_is_sent_back():
    # Final review: a delete beside an ask puts a made-up token in the ask, so the model asks after the result.
    fn = ask_output().output
    a, b = ChatAskOption(label="A", value="a"), ChatAskOption(label="B", value="b")
    ask = ToolCallPart("chat__ask", {}, tool_call_id="ask-1")
    with pytest.raises(ModelRetry, match="same response as another tool"):
        fn(_run(ToolCallPart("todo__delete", {"task_id": "t1"}, tool_call_id="del-1"), ask), "Q?", [a, b])
    # Alone, or beside another chat.ask (pydantic-ai keeps the first good one), it stands.
    assert fn(_run(ask, ToolCallPart("chat__ask", {}, tool_call_id="ask-2")), "Q?", [a, b]).question == "Q?"
