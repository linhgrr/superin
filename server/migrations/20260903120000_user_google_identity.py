"""Add sparse unique index on users.google_sub and make device_id sparse.

init_beanie builds indexes from Settings on startup, but an existing
deployment's `users` collection already has a non-sparse unique index on
device_id; this migration drops and recreates it as sparse and adds the
google_sub index, so a running deployment converges without a restart-only
window. Run:
    uv run python -m beanie.executors.migrate migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations
"""

from beanie import free_fall_migration

from server.models import User


class Forward:
    @free_fall_migration(document_models=[User])
    async def add_google_identity_indexes(self, session):
        coll = User.get_motor_collection()
        existing = await coll.index_information()
        if "device_id_1" in existing and not existing["device_id_1"].get("sparse"):
            await coll.drop_index("device_id_1")
        await coll.create_index("device_id", unique=True, sparse=True)
        await coll.create_index("google_sub", unique=True, sparse=True)


class Backward:
    @free_fall_migration(document_models=[User])
    async def drop_google_identity_indexes(self, session):
        coll = User.get_motor_collection()
        existing = await coll.index_information()
        if "google_sub_1" in existing:
            await coll.drop_index("google_sub_1")
