"""Baseline: history anchor for the sub-project 1 schema.

Empty on purpose. `init_beanie` already creates each Document's indexes from
its `Settings.indexes` on startup, so this migration does not create or
record anything — it only marks the point in `beanie`'s own
`migrations_log` collection (see `beanie/migrations/models.py`,
`MigrationLog`) that later migrations build on.

New migrations: `uv run python -m beanie.executors.migrate new-migration -n <name> -p server/migrations`
Apply:          `uv run python -m beanie.executors.migrate migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations`

Run via `python -m`, not the console-script `beanie`: a migration may
`import server.*` (a later one imports `server.agent.models`), and only the
`-m` form puts the repo root on `sys.path` — the bare `beanie` script raises
`ModuleNotFoundError: No module named 'server'`.
"""


class Forward: ...


class Backward: ...
