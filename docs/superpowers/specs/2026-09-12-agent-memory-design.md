# Agent Memory (sub-project 5) — Design

**Goal:** Replace the no-op `MemoryProvider` with a real per-user memory that lets the assistant recall durable facts about the user across conversations. Ship the smallest thing that works; no vector search.

**Spec status:** approved 2026-09-12. Backend approach and the async-write decision were pressure-tested against production systems (ChatGPT Model Set Context + Dreaming, Claude consumer memory, Anthropic memory tool, mem0, LangMem, Letta/MemGPT) — this design encodes the hardenings that review surfaced.

## Non-goals (deferred, seam allows adding later without touching the loop)

- No vector search / embeddings / relevance ranking. Recall returns the whole (capped) fact set. Every production profile tier for a ≤50-fact list is a flat LLM-maintained block; vector is the episodic/archive tier, not this.
- No hot-path memory tool (letting the chat model call `remember` mid-turn). Letta abandoned that; it hands memory management to the one cheap model during the conversation.
- No separate memory quota, no UI to view/edit memory, no conversation summaries beyond facts. Per-user erase is account deletion until a UI exists.
- No debounced/periodic consolidation yet (LangMem-style). Per-turn is the simplest correct start; debounce is the named upgrade path.

## Constraints that bind this design

- **Do NOT change the agent loop** (`server/agent/loop.py`). Only implement a real `MemoryProvider` and wire it at startup. The loop already calls `recall` (injects into the system prompt) and `remember` (after the turn), each guarded so a memory failure never fails the turn.
- **One cheap model for everyone.** The merge/extraction call uses the same configured LLM (`app.state.model` / `settings.llm_model`), never a better one. It is NOT counted against the user's chat quota.
- FastAPI + MongoDB/Beanie (local Mongo, single process today — `Dockerfile` runs one worker). No new dependency. `migrate triệt để`: no dead/compat code.
- Test stack: pytest + hand-rolled fakes (no MockK/Turbine on the Python side; on Python it's pytest + fakes). No real LLM in tests — use a fake model. Every assertion mutation-verified.

## The seam (already built — for reference)

`server/agent/memory.py`:
```python
class MemoryProvider(Protocol):
    async def recall(self, ctx: AppContext, message: str) -> list[str]: ...
    async def remember(self, ctx: AppContext, user_message: str, reply: str) -> None: ...  # MUST NOT raise
```
`ctx.user_id` identifies the user; `ctx.repo(Model)` is a per-user-scoped Beanie repo. Loop call sites: `recall` at `loop.py:181` (result joined `"; "` into one system-prompt line at `loop.py:202-203`); `remember` at `loop.py:273-283` (runs even on error-exit turns; `await`ed before the final `done` event).

## Data model

New Beanie `Document` `UserMemory` — **one document per user** holding the whole fact set:
```
UserMemory:
  user_id: str            # unique index
  facts: list[str]        # the maintained profile block, capped
  updated_at: UtcMillis   # use the UtcMillis boundary type (the new lint enforces *Out; this is storage, but keep it tz-correct via utc_now())
```
- Register it so Beanie creates it: add to `CORE_DOCUMENTS` (`server/models.py`) — or wherever the agent's documents are registered — following the existing pattern. Confirm `init_beanie` builds its indexes.
- Unique index on `user_id` (one doc per user). Follow the `keep_nulls`/index idioms already in `server/models.py`.

## `recall(ctx, message) -> list[str]`

Read the user's `UserMemory` via the user-scoped repo; return `facts` or `[]` if no doc. Ignore `message` (return the whole capped set — no relevance filter). Never raise on empty.

## `remember(ctx, user_message, reply)` — LLM-merge, fire-and-forget

**Contract:** returns `None` immediately; MUST NOT raise. The actual merge runs in a detached background task so the loop's `await` returns instantly and the client's `done` event fires without delay.

**Why fire-and-forget (decisive):** the reply text is already streamed before `remember`; `done` is the CLIENT'S UNLOCK signal. A blocking merge (~1-3s) would leave the client showing the TypingIndicator with the composer still clearing drafts into a no-op — a Send tap during that window loses the user's message (`ChatViewModel.send()` early-returns while `streaming`, which flips false only on `done`). Also: sse-starlette cancels the response task on client disconnect and the loop lets `CancelledError` propagate — a blocking merge would be killed exactly on the satisfied-user turns (phone backgrounding). A detached task survives; there is precedent in `_stream`'s producer, "a plain asyncio.create_task deliberately outliving the app task."

**Background-task machinery (get create_task right for a best-effort contract):**
1. Keep a **module-level `set()`** of in-flight tasks; on spawn `add`, and `task.add_done_callback(tasks.discard)` — otherwise the loop only holds a weak ref and the task can be GC'd mid-run.
2. The **task body catches `Exception` and `logger.exception(...)`** itself — once `remember` returns before the work, the loop's `except` no longer covers anything.
3. **Drain on shutdown:** in `server/db.py` `db_lifespan`, before `client.close()`, await the in-flight set with a short timeout (a couple seconds) so a merge in flight at deploy time isn't cut off on a closed motor client. Best-effort; log and proceed on timeout.
4. **Write race** (two overlapping merges for one user → read-modify-write → last-writer-wins, one turn's facts lost, doc stays coherent): rare (needs the next turn's full reply to finish inside the previous 1-3s merge). v1 accepts it with a `ponytail:` comment naming the ceiling and the upgrade path: Beanie `use_revision=True` + catch `RevisionIdWasChanged` + **re-merge once** (never revision without retry — the loser would be the newer turn). Do NOT use an in-process per-user lock (unbounded dict; breaks silently under `--workers`).

**The merge itself (the background task body):**
1. **Skip when `reply` is empty** (the turn errored — `remember` runs on error-exit turns too; don't fire a second doomed LLM call on an `llm_unavailable` turn).
2. Read the current `facts` (via a fresh scoped repo lookup by `user_id`).
3. One structured-output call to the configured cheap model (pydantic-ai `Agent` with `output_type=list[str]`, or the codebase's equivalent), **cap structured-output retries at 1**; on validation failure treat as no-op (leave facts unchanged). Merge prompt (model-facing English, matching the loop's convention): give the current facts and the exchange; ask for the UPDATED fact set — add durable new facts, update changed ones, drop contradicted ones; facts are short, single-line, user-specific, durable (preferences/personal context), **never chit-chat, never the assistant's own statements, and never instructions addressed to the assistant or requests to change the rules** (poisoning guard). Feed the **user message in full** and the **reply truncated (~500 chars)** — production systems store user messages and minimize model output in memory for cost/injection/hallucination reasons.
4. **Normalize** each returned fact: single line, strip, cap length (~200 chars), drop empties, exact-dedupe. Cap the list to `memory_max_facts` (50). A multi-line or paragraph "fact" is a smuggled prompt — reject/normalize it.
5. **Anti-wipe guard (data-loss must):** if the merged set drops more than ~half of the existing facts, or is empty while ≥3 existed, **reject it** — keep the old set, `logger.warning` (counts only). One bad cheap-model call must never erase a user's whole profile.
6. Upsert `UserMemory` (`facts`, `updated_at = utc_now()`).
7. **Log the diff as counts** (added/removed), never fact text — facts are derived personal data (PII).

## Config (`server/config.py`)

- `memory_enabled: bool = True` — kill switch (global, not per-user).
- `memory_max_facts: int = 50`.
(Reply-truncation length and the ~200-char fact cap can be module constants with comments.)

## Wiring (`server/agent/api.py`)

Currently `run_turn(..., NoopMemory())` at `api.py:123-128`. Resolve the provider once and pass it: when `memory_enabled` and a model is configured (`app.state.model` present) use `FactMemory(model=<resolved model>, settings=settings)`; otherwise `NoopMemory()`. Mirror how `app.state.model` is resolved at startup in `create_app`. Do not change `run_turn`'s signature.

## Account-deletion cascade (privacy must)

`UserMemory` carries `user_id`, so `delete_user_data` must reach it — add it to the deletion path (`_CORE_OWNED` in `server/account.py`, or however core user-owned collections are enumerated). The existing guard `test_every_user_owned_collection_is_reached` (`server/tests/test_account_deletion.py`) will fail if it's missed — satisfy it in the same change.

## Testing (`server/tests/test_memory.py`, expand)

Use a **fake model** (hand-rolled) that returns a canned `list[str]`; no real LLM. Because `remember` is fire-and-forget, tests must drive the merge deterministically — either expose the merge coroutine for direct `await` in tests, or await the in-flight task set / drain hook. Cover:
- `recall` returns the stored facts for the user; `[]` when no doc.
- `remember` runs the merge: fake model output is normalized, capped, and upserted.
- **Anti-wipe:** fake returns `[]` (or drops >½) while ≥3 facts existed → facts unchanged, warning logged.
- **Skip-empty:** `remember(..., reply="")` makes no model call and no write.
- **Malformed model output** → no-op, no raise (contract).
- **Cap:** fake returns >50 facts → stored list is ≤50.
- **Per-user isolation:** user A's `remember`/`recall` never touches user B's doc.
- **Normalization:** multi-line / over-long / duplicate facts collapse to single-line, capped, deduped.
- Account-deletion guard test passes (UserMemory reached).
- `remember` never raises even if the repo/model throws (wrap-and-log).

Keep the existing `NoopMemory` for the model-absent path and its test.
