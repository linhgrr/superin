# Sub-project 4 — Notes plugin

Spec: `docs/superpowers/specs/2026-09-02-superin-platform-design.md` §10 item 4.

**This plan is deliberately short.** Its predecessors run 1100–2850 lines because they
built platform machinery. This one builds a plugin on machinery that already exists, and
the spec's own claim is that doing so requires no platform change ("thêm app mà phải sửa
platform = kiến trúc fail"). A long plan here would itself be the failure report.

Notes is not wanted as a product. It is the **exam**: the platform has shipped exactly one
plugin (Todo), so nothing yet distinguishes "isolated architecture" from "architecture
shaped around its only tenant".

## Global Constraints

- Same as every plan: no dead code, no compatibility shims, conventional commits, gates
  green before each commit. Kotlin goes through the `kta-*` skills.
- **No file outside `apps/notes/` may be modified.** That is the whole point. If a task
  cannot be done without touching `server/`, `platform/`, `app/`, `build-logic/` or
  `settings.gradle.kts`, **stop and report it** — that is a finding about the platform,
  not a step to push through. Docs and the spec are the only exceptions, at the end.
- **Notes gets a finished screen, not a placeholder** — corrected 2026-09-09. This plan
  originally said to build it plainly because a UI redesign was live in a separate
  worktree and would restyle it. That is no longer true: `feat/ui-redesign` merged (only
  the `pre-merge-ui-redesign` tag remains), `git worktree list` shows one working copy,
  and `C:\dev\superin-ui` was an empty directory, now deleted. Nothing is coming to
  restyle Notes, so plain here means plain in the product.
  Design it to the standard of the other surfaces. **This is part of the exam, not a
  detour from it:** a plugin that cannot produce a decent screen from inside the
  `apps/notes/` boundary — only SDK theme tokens, its own resources, no `project(":")` —
  is a finding about the platform, which is exactly what this sub-project is for.
- **Route/Screen is a hard rule now** (`AGENTS.md`, merge `7a9536e`): `NotesRoute` does
  integration, `NotesScreen` is a pure function of state and takes no ViewModel, and the
  screen earns `@Preview` from a `ScreenState.Data(…)` literal. `tools/new_app.py` stamps
  that shape, so following README step 1 produces it — the task text below predates the
  rule; the generator is the authority where they disagree. This sub-project is also the
  first end-to-end use of that template, so a defect in it is a finding worth reporting.

## What a probe already established — do not re-derive

Run against Mongo on 2026-09-06, with a throwaway `ProbeNote` document:

1. **A plugin can declare its own compound text index** in `Settings.indexes` and Beanie
   creates it: `IndexModel([("user_id", 1), ("title", "text"), ("body", "text")])` became
   `user_id_1_title_text_body_text` with key
   `[('user_id', 1), ('_fts', 'text'), ('_ftsx', 1)]`. An equality prefix in front of the
   text keys is legal, and is what keeps a per-user search index-covered.
2. **`ScopedRepo.find()` accepts a raw Mongo query dict and still scopes it.** `$text`,
   `$regex` and array-containment all work through `ctx.repo(Model).find({...})`, and the
   `user_id == caller` clause is still applied: a `$text` search for a word present in
   another user's note returned only the caller's rows. So a plugin needing a non-trivial
   query does **not** have to reach around the scoped repo — verified, not assumed.
3. The default text index reports `default_language: 'english'`.

Point 3 is a decision, not a detail. **The target is overseas markets** (established
2026-09-06), so English stemming is worth having: `english` makes "meetings" match
"meeting", which `none` does not. Keep `default_language="english"`.

If note content in other languages ever matters, MongoDB already has the answer and it
costs no new machinery: a per-document field named by `language_override` overrides the
index default per row. Do **not** build language detection for it — add the field when a
real requirement names a second language.

## File structure

```
apps/notes/
├── app.toml
├── service/
│   ├── __init__.py        # router, TOOLS, DOCUMENTS  (the three exports the loader reads)
│   ├── models.py          # Note document + DTOs + indexes  -- SOURCE OF TRUTH for codegen
│   ├── api.py             # REST router mounted at /v1/apps/notes
│   └── tools.py           # @tool functions for the agent
├── tests/
│   ├── conftest.py        # notes_client fixture
│   ├── test_notes.py      # REST + scoping + premium
│   └── test_notes_chat.py # this plugin's tools through a real chat turn
└── ui/
    ├── build.gradle.kts   # `id("superin.plugin-ui")` + namespace, nothing else
    └── src/main/
        ├── kotlin/{NotesApi,NotesAppEntry,NotesScreen,NotesViewModel}.kt
        │       # NotesScreen.kt holds NotesRoute and NotesScreen both -- the
        │       # generator writes them into one file; see Task 5
        ├── kotlin/generated/   # codegen output -- never hand-edited
        └── res/values{,-vi}/strings.xml   # every key prefixed `notes_`
```

---

### Task 1: Manifest, models, and the index decision

`app.toml`:

```toml
id = "notes"
name = "Notes"
icon = "📝"
premium = true
```

No `description` key: sub-project 2d moves plugin descriptions out of the manifest and
into each plugin's own string resources, because a manifest string is unlocalized prose
served from the backend. Notes' description lives in
`apps/notes/ui/src/main/res/values{,-vi}/strings.xml` as `notes_store_description`, and
`NotesEntry` exposes it through `AppEntry.descriptionRes`. **Confirm 2d has landed before
starting this task** — if the manifest still takes a `description`, 2d is not done and
this plan is ahead of it.

`premium = true` is chosen on purpose. Premium entitlement has only ever been exercised
against a fixture app in `server/tests/fixtures/apps`; this makes a *shipping* plugin
premium, so the install refusal and the chat-toolset filtering are proven against the real
registry for the first time.

`models.py` — mirror `apps/todo/service/models.py`'s shape: a shared `Annotated` type for
any field two entry points both accept, a `to_out`, a `Page` subclass, `DOCUMENTS`. New
here:

```python
class Note(Document):
    user_id: str
    title: str
    body: str = ""
    tags: list[str] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "notes.notes"
        indexes = [
            IndexModel([("user_id", 1), ("created_at", -1), ("_id", -1)]),
            IndexModel([("user_id", 1), ("tags", 1)]),
            IndexModel([("user_id", 1), ("title", "text"), ("body", "text")]),
        ]
```

`english` is the MongoDB default, so the index needs no explicit `default_language` —
but write a comment saying the default was *chosen*, not merely inherited, and naming
`language_override` as the escape hatch. Otherwise the next reader cannot tell an
intentional default from an unexamined one.

Cap `tags` — both list length and per-tag length — in the DTOs. An uncapped list on a
user-writable document is an unbounded write.

**Gate:** `uv run python tools/codegen/generate.py`, then confirm the generated Kotlin
appears under `apps/notes/ui/.../generated/`. That is codegen picking the plugin up with
no wiring.

---

### Task 2: REST API

`api.py`, mounted automatically at `/v1/apps/notes`. Endpoints:

- `POST /notes` → 201
- `GET /notes` → cursor-paginated (reuse `server/sdk`'s `Page` and the keyset helper the
  way `apps/todo/service/api.py` does; do not hand-roll pagination)
- `GET /notes?q=<text>` → text search, same page shape
- `GET /notes?tag=<tag>` → tag filter
- `PATCH /notes/{id}`, `DELETE /notes/{id}`

Every handler takes `AppContext` through the platform dependency and reaches data only via
`ctx.repo(Note)`. `q` and `tag` are additional clauses on the same scoped `find`.

Two things to decide while writing, and to record in comments:

- **`q` combined with cursor pagination.** Sorting a `$text` query by `-created_at, -_id`
  keeps the keyset tiebreaker working, but that sort is not served by the text index.
  Prefer keeping the existing sort (consistent paging) over `textScore` relevance
  ordering, and say so — relevance ordering needs a different pagination scheme, and the
  paging contract is repo-wide.
- **`q` and `tag` together.** Either support the combination or reject it explicitly. Do
  not let one silently win.

---

### Task 3: Tools for the agent

`tools.py`, following `apps/todo/service/tools.py` exactly: `@tool("notes.<verb>", "<mô tả
tiếng Việt>")`, exported in `TOOLS`, first parameter `AppContext`, a `display` key on the
result so the chat card is produced by the platform.

- `notes.add(ctx, title, body="", tags=None)`
- `notes.search(ctx, q)` — cap the result count. A tool result is truncated at
  `SUPERIN_TOOL_MAX_RESULT_CHARS` regardless, so return few complete rows rather than many
  that get cut mid-JSON.

Reuse the validation types from `models.py` so tool and REST cannot drift — Todo does this
with `TaskTitle` and `test_todo_add_tool_schema_shares_rest_title_constraint` pins it.
Write the equivalent test here.

`notes.add` / `notes.search` wire to `notes__add` / `notes__search`. With Todo also loaded,
this is the first time two real plugins share the wire-name namespace, which is what
`build_toolset`'s collision check exists for.

---

### Task 4: The plugin's own tests

In `apps/notes/tests/` — **not** `server/tests`. `conftest.py` gets a `notes_client`
fixture modelled on `apps/todo/tests/conftest.py` (no `apps_dir` override; `create_app`
already defaults to the real `apps/`). Shared fixtures come from the root `conftest.py`.
No `__init__.py` anywhere under `apps/` — see `AGENTS.md` for why.

Must cover:

- CRUD, and per-user scoping: another user cannot read, patch or delete a note by id, and
  all three answer 404 rather than 403 so an id cannot be probed for existence
- text search returns matches and **excludes another user's matching note** — the exact
  regression a raw query dict could have introduced
- tag filter; an over-cap tag list is rejected
- pagination walks without gaps, including notes sharing a `created_at`
- **premium refusal**: a user without entitlement is refused at install *and* their chat
  turn is offered no `notes__*` tool, while an entitled user gets both
- a chat turn that creates a note and reads it back through the plugin's own REST endpoint
  (`test_notes_chat.py`, mirroring `apps/todo/tests/test_todo_chat.py`)

---

### Task 5: UI module

`build.gradle.kts` is `plugins { id("superin.plugin-ui") }` plus `android { namespace }`
and nothing else — `check_isolation.py` fails any `project(":")` here.

`NotesAppEntry` registers through ServiceLoader.

**The naming sentence that was here is now wrong and would cost an hour.** It said
`NotesViewModel` exposes a `NotesUiState`, "the convention settled on the `UiState` suffix
(see `StoreUiState`)". `StoreUiState` no longer exists — the SDK's `ScreenState<T>`
replaced it, and the payload inside it is named `<Id>Content`: `StoreContent`,
`TodoContent`, and `__ID__Content` in the generator. So `NotesViewModel` exposes
`StateFlow<ScreenState<NotesContent>>`. `ChatUiState` keeps the old suffix because Chat is
the one screen that does not use `ScreenState` at all.

`NotesRoute` collects that flow with `collectAsStateWithLifecycle()`, owns the
`LaunchedEffect(Unit) { refreshIfUnloaded() }` and hands `NotesScreen` state plus
callbacks. `NotesScreen` takes no ViewModel and is previewed from a
`ScreenState.Data(NotesContent(…))` literal — at minimum loaded, empty, and
error-over-content. `AGENTS.md` has the rule; `tools/new_app.py` stamps it.

Strings live in `res/values{,-vi}/strings.xml` with every key prefixed `notes_`;
`check_composable_strings.py` fails a literal inside `Text(`. `values/` is English and is
the fallback for every unmatched locale — that is settled by the overseas target, not a
preference (spec §4b rule 3).

**Design the screen properly** — see the Global Constraints. Nothing is queued to restyle
it, and doing it well from inside `apps/notes/` using only SDK theme tokens is part of
what this sub-project is testing. A thing the plugin genuinely cannot express within its
boundary is a finding to report, not a corner to cut quietly.

---

### Task 6: The exam itself

The task this sub-project exists for. Run it and **write the answer down**:

1. Physically move `apps/notes` aside (not `git rm --cached` — that proves nothing), then
   check: the backend boots, `GET /v1/store/apps` returns without Notes,
   `./gradlew :app:assembleDebug` succeeds, the full suite is green. Restore afterwards.
   Repeat for `apps/todo`, which the spec claimed at the end of sub-project 1 and which
   nothing has re-checked since the plugin count changed.
2. List every file this sub-project touched outside `apps/notes/` and the docs. If the
   list is empty, the spec's claim held. If it is not, each entry is a finding worth more
   than the plugin.
3. `uv run python tools/lint/check_isolation.py` with two plugins present.

---

### Task 7: Docs and spec

- README: add Notes wherever Todo is listed. If the "Thêm một app con" section needed
  correcting while following it, correct it — that section is now load-bearing, and this
  is the first time anyone has followed it end to end.
- Spec §10 item 4: record Task 6's outcome, including the file list.
- Spec §3: if anything in the plugin-anatomy section proved wrong or incomplete, fix it.

## Self-Review

**Scope honesty.** The spec pairs Notes with Expense. Only Notes is here; Expense stays
open. One additional plugin answers the isolation question, and Expense earns its place
later alongside sub-project 6's triggers, where a spending threshold is the natural first
trigger.

**What this plan does not test.** Two plugins is not many. Nothing here approaches the
~50-tool threshold at which the spec says to move to subagent-per-app, and nothing
exercises two app ids that collide on the wire (`my_app.x` vs `my.app_x`) — `build_toolset`
raises for that and `test_agent_registry.py` covers it synthetically, which is adequate.

**Deliberately not built.** Note sharing, attachments, rich text, offline editing. All
product features; none would say anything about isolation.

**Risk.** The one place this plausibly needs a platform change is pagination combined with
`$text`, if the keyset helper assumes its sort is index-covered. Task 2 is where that
surfaces, and it is named there rather than discovered at Task 6.
