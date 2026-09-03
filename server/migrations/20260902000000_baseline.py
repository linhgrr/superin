"""Baseline: history anchor for the sub-project 1 schema.

Empty on purpose. `init_beanie` already creates each Document's indexes from
its `Settings.indexes` on startup, so this migration does not create or
record anything — it only marks the point in `beanie`'s own
`migrations_log` collection (see `beanie/migrations/models.py`,
`MigrationLog`) that later migrations build on.

New migrations: `uv run beanie new-migration -n <name> -p server/migrations`
Apply:          `uv run beanie migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations`
"""


class Forward: ...


class Backward: ...
