from pathlib import Path

MIGRATIONS_DIR = Path(__file__).resolve().parent.parent / "migrations"


def test_migrations_directory_exists_and_is_importable():
    assert MIGRATIONS_DIR.is_dir()
    assert (MIGRATIONS_DIR / "__init__.py").is_file()


def test_every_migration_declares_forward_and_backward():
    # beanie's runner requires both classes. A migration missing Backward
    # cannot be rolled back, which is exactly when you need it most.
    import ast

    scripts = sorted(p for p in MIGRATIONS_DIR.glob("*.py") if p.name != "__init__.py")
    assert scripts, "expected at least the baseline migration"
    for script in scripts:
        tree = ast.parse(script.read_text(encoding="utf-8"))
        classes = {n.name for n in ast.walk(tree) if isinstance(n, ast.ClassDef)}
        assert "Forward" in classes, f"{script.name} has no Forward"
        assert "Backward" in classes, f"{script.name} has no Backward"


def test_migration_filenames_sort_chronologically():
    # beanie applies migrations in filename order, so a non-sortable name
    # silently reorders history.
    scripts = [p.stem for p in MIGRATIONS_DIR.glob("*.py") if p.name != "__init__.py"]
    for stem in scripts:
        prefix = stem.split("_", 1)[0]
        assert prefix.isdigit() and len(prefix) == 14, f"{stem}: expected a 14-digit YYYYMMDDHHMMSS prefix"


async def test_forward_migrations_run_against_a_seeded_database(clean_db):
    """Run the real migration chain, over data shaped like a deployment's.

    The three tests above read the scripts; none of them executes one, so a migration
    could be well-formed and still fail on the first row it meets. The seed is
    deliberately *old* data -- a `NotifiedEvent` under the unscoped key a scan wrote
    before event keys carried their app id, and a `RateCounter` from before the
    retention migration added `expires_at` -- because "runs on an empty database" is
    the one case a migration never has to survive in production.

    Against `superin_test` only: `clean_db` drops that database, the URI comes from the
    same test settings every other test uses, and nothing here reads a deployment URI.
    """
    from beanie import init_beanie
    from beanie.migrations.database import DBHandler
    from beanie.migrations.models import RunningDirections, RunningMode
    from beanie.migrations.runner import MigrationNode
    from motor.motor_asyncio import AsyncIOMotorClient

    from server.models import CORE_DOCUMENTS, NotifiedEvent, RateCounter
    from server.notifications import already_notified
    from server.tests.conftest import TEST_DB, make_settings

    settings = make_settings()
    client = AsyncIOMotorClient(settings.mongodb_uri)
    try:
        await init_beanie(database=client[TEST_DB], document_models=CORE_DOCUMENTS)
        legacy = await NotifiedEvent(user_id="u1", event_key="todo-due:7").insert()
        await NotifiedEvent.get_motor_collection().update_one({"_id": legacy.id}, {"$unset": {"expires_at": ""}})
        await RateCounter.get_motor_collection().insert_one(
            {"user_id": "u1", "bucket": "notify", "window_key": "86400:20000", "used": 1}
        )

        DBHandler.set_db(settings.mongodb_uri, TEST_DB)
        try:
            root = await MigrationNode.build(MIGRATIONS_DIR)
            await root.run(
                mode=RunningMode(direction=RunningDirections.FORWARD),
                allow_index_dropping=False,
                # Standalone mongod in CI and on a dev box: a transaction needs a replica set.
                use_transaction=False,
            )
        finally:
            DBHandler.get_cli().close()
        # `free_fall_migration` re-inits Beanie against the runner's own client, which
        # has just been closed -- rebind the Documents before reading anything back.
        await init_beanie(database=client[TEST_DB], document_models=CORE_DOCUMENTS)

        # The retention migration gives the old row a TTL, which is what eventually
        # retires the legacy spelling -- and it leaves the key alone, because nothing
        # in a migration can know which app wrote `todo-due:7`.
        migrated = await NotifiedEvent.get_motor_collection().find_one({"_id": legacy.id})
        assert migrated["event_key"] == "todo-due:7"
        assert migrated["expires_at"] is not None
        counter = await RateCounter.get_motor_collection().find_one({"bucket": "notify"})
        assert counter["expires_at"] is not None
        # And the read side is what makes the un-renamed row still count, so the user
        # is not told about `todo-due:7` a second time after the upgrade.
        assert await already_notified("u1", "todo:todo-due:7", "todo-due:7") is True
        assert await already_notified("u1", "todo:todo-due:8", "todo-due:8") is False
    finally:
        client.close()
