"""Add explicit TTL retention for ephemeral operational records."""

from datetime import UTC, datetime, timedelta

from beanie import free_fall_migration

from server.models import AccountDeletion, NotifiedEvent, RateCounter, RefreshToken


class Forward:
    @free_fall_migration(document_models=[RateCounter, RefreshToken, AccountDeletion, NotifiedEvent])
    async def add_retention_indexes(self, session):
        now = datetime.now(UTC)
        rate_counters = RateCounter.get_motor_collection()
        async for row in rate_counters.find({"expires_at": {"$exists": False}}):
            try:
                seconds, window = (int(part) for part in row["window_key"].split(":", 1))
                expires_at = datetime.fromtimestamp((window + 1) * seconds, UTC) + timedelta(hours=1)
            except (KeyError, TypeError, ValueError):
                expires_at = now
            await rate_counters.update_one({"_id": row["_id"]}, {"$set": {"expires_at": expires_at}})

        notified = NotifiedEvent.get_motor_collection()
        await notified.update_many(
            {"expires_at": {"$exists": False}},
            {"$set": {"expires_at": now + timedelta(days=365)}},
        )
        await rate_counters.create_index("expires_at", expireAfterSeconds=0)
        await RefreshToken.get_motor_collection().create_index("expires_at", expireAfterSeconds=0)
        await AccountDeletion.get_motor_collection().create_index("expires_at", expireAfterSeconds=0)
        await notified.create_index("expires_at", expireAfterSeconds=0)


class Backward:
    @free_fall_migration(document_models=[RateCounter, RefreshToken, AccountDeletion, NotifiedEvent])
    async def drop_retention_indexes(self, session):
        for model in (RateCounter, RefreshToken, AccountDeletion, NotifiedEvent):
            collection = model.get_motor_collection()
            index = await collection.index_information()
            for name, spec in index.items():
                if spec.get("key") == [("expires_at", 1)]:
                    await collection.drop_index(name)
