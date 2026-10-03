from datetime import UTC, datetime

import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient

from server.agent.models import AGENT_DOCUMENTS, Conversation, Message, ToolCallRecord
from server.config import Settings
from server.models import AccountDeletion
from server.sdk import AppContext
from server.tests.conftest import TEST_DB


@pytest.fixture
async def agent_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(database=client[TEST_DB], document_models=[AccountDeletion, *AGENT_DOCUMENTS])
    yield
    client.close()


async def test_a_conversation_is_scoped_to_its_owner(agent_db):
    alice = AppContext(user_id="alice")
    bob = AppContext(user_id="bob")
    await alice.repo(Conversation).insert(title="mine")
    await bob.repo(Conversation).insert(title="theirs")

    mine = await alice.repo(Conversation).find().to_list()
    assert [c.title for c in mine] == ["mine"]


async def test_messages_carry_the_owner_so_they_can_be_scoped(agent_db):
    # Denormalizing user_id onto Message is what lets ctx.repo(Message)
    # work at all — without it, reading a conversation's messages would
    # require trusting a conversation_id supplied by the caller.
    alice = AppContext(user_id="alice")
    conversation = await alice.repo(Conversation).insert(title=None)
    await alice.repo(Message).insert(conversation_id=str(conversation.id), role="user", content="hi")
    found = await alice.repo(Message).find().to_list()
    assert found[0].user_id == "alice"


async def test_another_users_conversation_id_yields_no_messages(agent_db):
    bob_conversation = await AppContext(user_id="bob").repo(Conversation).insert(title=None)
    await (
        AppContext(user_id="bob")
        .repo(Message)
        .insert(conversation_id=str(bob_conversation.id), role="user", content="secret")
    )
    leaked = (
        await AppContext(user_id="alice")
        .repo(Message)
        .find(Message.conversation_id == str(bob_conversation.id))
        .to_list()
    )
    assert leaked == []


async def test_tool_calls_are_stored_structurally_not_as_text(agent_db):
    # This is a memory provider's raw material; a rendered string would be
    # useless for that.
    alice = AppContext(user_id="alice")
    conversation = await alice.repo(Conversation).insert(title=None)
    await alice.repo(Message).insert(
        conversation_id=str(conversation.id),
        role="assistant",
        content="done",
        tool_calls=[ToolCallRecord(tool="todo.add", args={"title": "milk"}, ok=True, result_summary="{...}")],
    )
    stored = (await alice.repo(Message).find().to_list())[0]
    assert stored.tool_calls[0].tool == "todo.add"
    assert stored.tool_calls[0].args == {"title": "milk"}


async def test_created_at_is_utc_aware(agent_db):
    conversation = await AppContext(user_id="alice").repo(Conversation).insert(title=None)
    assert conversation.created_at.tzinfo is not None


async def test_a_message_stored_before_cards_existed_reads_with_no_cards(agent_db):
    await Message.get_motor_collection().insert_one(
        {
            "user_id": "u1",
            "conversation_id": "c1",
            "role": "assistant",
            "content": "x",
            "tool_calls": [],
            "created_at": datetime.now(UTC),
        }
    )

    stored = await AppContext(user_id="u1").repo(Message).find().to_list()

    assert stored[0].cards == []
    assert stored[0].suggested_apps == []
