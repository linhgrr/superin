package com.superin.app

import java.time.OffsetDateTime

// Read by Chat and by Activity, so owned by neither: the module root (AGENTS.md).

/**
 * A server timestamp (`created_at` / `updated_at`) as epoch milliseconds.
 *
 * [java.time.OffsetDateTime], not `Instant.parse`: the backend's `UtcMillis` fields
 * serialize with an explicit `+00:00` offset (server/sdk/datetime_utils.py), and API 26's
 * `Instant.parse` accepts only the `Z` spelling of the same instant.
 *
 * Deliberately strict, with no fallback. A value this cannot parse is our own backend
 * breaking its own contract, and every alternative lies: `now()` re-stamps history with
 * the moment it was fetched — the exact bug this function exists to prevent — and epoch 0
 * dates every bubble 1970.
 *
 * The throw is safe because every caller is inside a load's `try`: a malformed stamp fails
 * the request that carried it, which is a state the sheet already renders. Nothing parses
 * a server string during composition, where a throw would take the screen down.
 */
fun serverTimeMillis(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
