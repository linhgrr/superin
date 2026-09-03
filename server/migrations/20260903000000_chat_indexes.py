"""Create the chat indexes on an existing deployment.

Beanie creates a Document's declared indexes on `init_beanie`, so a fresh
deployment needs nothing. This exists for one that is already running: the
index build on a populated `messages` collection should be a deliberate,
observable step rather than a side effect of the next deploy's startup.
"""

from beanie import free_fall_migration

from server.agent.models import Conversation, Message


class Forward:
    @free_fall_migration(document_models=[Conversation, Message])
    async def create_indexes(self, session):
        await Conversation.get_motor_collection().create_index(
            [("user_id", 1), ("updated_at", -1), ("_id", -1)]
        )
        await Message.get_motor_collection().create_index(
            [("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]
        )


class Backward:
    @free_fall_migration(document_models=[Conversation, Message])
    async def drop_indexes(self, session):
        await Conversation.get_motor_collection().drop_index(
            [("user_id", 1), ("updated_at", -1), ("_id", -1)]
        )
        await Message.get_motor_collection().drop_index(
            [("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]
        )
