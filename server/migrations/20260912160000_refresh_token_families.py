"""Create durable refresh-token family state for existing sessions."""

from beanie import free_fall_migration

from server.models import RefreshToken, RefreshTokenFamily


class Forward:
    @free_fall_migration(document_models=[RefreshToken, RefreshTokenFamily])
    async def create_refresh_token_families(self, session):
        tokens = RefreshToken.get_motor_collection()
        families = RefreshTokenFamily.get_motor_collection()
        pipeline = [
            {
                "$group": {
                    "_id": "$family_id",
                    "user_id": {"$first": "$user_id"},
                    "revoked": {"$max": "$revoked"},
                    "expires_at": {"$max": "$expires_at"},
                }
            }
        ]
        async for family in tokens.aggregate(pipeline):
            await families.update_one(
                {"family_id": family["_id"]},
                {
                    "$setOnInsert": {
                        "user_id": family["user_id"],
                        "family_id": family["_id"],
                        "revoked": family["revoked"],
                        "expires_at": family["expires_at"],
                    }
                },
                upsert=True,
            )
        await families.create_index("family_id", unique=True)
        await families.create_index("user_id")
        await families.create_index("expires_at", expireAfterSeconds=0)


class Backward:
    @free_fall_migration(document_models=[RefreshTokenFamily])
    async def drop_refresh_token_families(self, session):
        await RefreshTokenFamily.get_motor_collection().drop()
