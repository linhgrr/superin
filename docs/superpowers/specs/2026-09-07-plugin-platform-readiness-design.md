# Plugin Platform Readiness — Design

Pre-work for sub-project 4 (Notes + Expense). Sub-project 4 is the spec's own
isolation test — "thêm app mà phải sửa platform = kiến trúc fail" (§10) — and this
sub-project makes that a test of the architecture rather than a test of whether the
plugin author remembered what Todo did.

The trigger was an audit of "is the platform ready to write mini-apps against". The
answer split cleanly: the wiring is ready and needs nothing, the UI contract is not.

## What the audit found ready — do not touch

Adding `apps/<id>/` requires **zero** platform edits today, and that property is not
to be regressed by anything here:

- `settings.gradle.kts` auto-includes `apps/<id>/ui` as `:apps-<id>-ui`;
  `app/build.gradle.kts` auto-depends on every such module.
- `server/loader.py::discover_apps()` scans `apps/`, reads `app.toml`, imports
  `service/`, and collects `router` + `@tool`s + Beanie documents. Routers are mounted
  with install + entitlement gating at the platform layer, so a plugin cannot skip the
  check and has nothing to add to it.
- Android discovery is `ServiceLoader` via `AppRegistry.load()`. The shell owns every
  route string, decodes card params, and draws the plugin's `TopAppBar` + back button.
  `SuperinTheme` wraps all of `setContent`.
- A plugin's `build.gradle.kts` is five lines; `superin.plugin-ui` derives
  `resourcePrefix` from the parent directory name so the author cannot forget it.
- `tools/lint/check_isolation.py` enforces no cross-plugin or `server.*` imports (only
  `server.sdk`), mandatory `ctx.repo(Model)`, `<app_id>_`-prefixed error codes with a
  matching string resource, `AppEntry` registerability, no `project(":")` in plugin
  build files, and no `apps/` references from non-plugin build files.

## The defect this sub-project exists to fix

The SDK ships design *tokens* and no composables. There is no `@grafana/ui`
equivalent, so every screen re-derives the same state machine — and they have
converged on it independently three times:

| | `Loading` | `Data` payload | `Data.error` | first-load `Error` |
|---|---|---|---|---|
| `StoreUiState` (`StoreViewModel.kt:22`) | yes | `apps` + `pending` | yes | yes |
| `ChatHistory` (`ChatViewModel.kt:178`) | yes | `items` + `nextCursor` | yes | yes |
| `TodoViewModel` — four flows | **no** | `tasks` + `hasMore` | yes, as a flow | **no** |

Three independent copies is the duplication argument. The third row is the correctness
argument, and it is the reason this is a contract and not a widget library.

`StoreUiState.Data.error` carries the semantics the whole design turns on, already
written down at `StoreViewModel.kt:26`:

> the last install/uninstall failure, if any. Carried *with* the list rather than
> replacing it with `[Error]`: one failed install must not blank a catalog the user is
> still reading. `[Error]` is for a first load that produced no list to keep.

Two error positions, deliberately distinguished. `TodoViewModel` has only the second
and none of the first, and that is a shipped user-visible defect, not a hypothetical:

- `TodoViewModel` (92 lines) exposes exactly `tasks`, `hasMore`, `error` — no loading
  state anywhere.
- `_tasks` starts `emptyList()`, and `TodoScreen.kt:86` fires `vm.refresh()` from
  `LaunchedEffect(Unit)`.
- `TodoScreen.kt:111` is `if (tasks.isEmpty())` → "Chưa có việc nào".

So from entering the screen until the response lands — and **permanently if the
request fails** — the plugin tells the user they have no tasks, when the truth is that
it does not know. `todo_action_retry` does not exist, so after a failed first load the
only recovery is leaving the screen and coming back. (Read from source; not reproduced
on a device, because the emulator reaches the dev server over an `adb reverse` tunnel
that a network toggle does not interrupt.)

A widget library would not have prevented this. The author would still have had to
remember that a `Loading` state ought to exist before there was anything to render a
spinner for. Only a contract that refuses to hand over the content slot until the
state is `Data` makes the mistake unrepresentable — which is the same move
`AppEntry` already makes by refusing to hand a plugin a `NavGraphBuilder`
(`AppEntry.kt`: "The platform owns every route string; a plugin supplies only a
composable").

## Two further holes the audit turned up

**Tool names are not validated, and cannot collide safely.** `server/loader.py:77`
requires a plugin's Beanie collection to be prefixed `{app_id}.`. Nothing does the
equivalent for tools: `_tools()` checks only that `@tool` was applied, and
`AppRegistry.all_tools()` flattens every plugin's tools into one list with no
duplicate-name check. `todo.add` / `todo.list` / `todo.complete` are prefixed by
convention alone. Notes and Expense both declaring `@tool("list", ...)` reaches the
model with two identically-named tools, silently. This is the same class of defect
sub-project 2b fixed for routes, still open for tools.

**Ruling R36 is still unverified, and the test that would verify it cannot exist where
it was put.** R36 concluded from AGP 8.7.3 bytecode that AGP merges
`META-INF/services/**` by default, and therefore that `superin.plugin-ui` must *not*
add a `packaging { resources { merges += ... } }` line. The repo is now on AGP 9.4.0.
`TodoEntryDiscoveryTest` lives in the Todo module, where Todo is the only plugin on
the classpath, so it can never observe a merge failure. The decisions doc already
names this "the single highest-value thing to re-verify when the second plugin lands",
and a silent drop presents as "the plugin wasn't discovered" rather than as a
packaging problem.

## Global constraints

- `apps/*/ui` may depend on nothing but `:platform-sdk`, so the SDK is the only
  possible home for shared UI.
- No leftover technical debt, no compatibility shims, no dead code: the migration
  deletes the old types outright rather than aliasing or deprecating them.
- SDK resources are prefixed `superin_`; plugin resources `<app_id>_`; no literal
  strings in `Text(`; ktlint `max_line_length = 120`.
- Every new test is mutation-verified. Comments explain why, never what.
- Kotlin work routes through the `kta-*` skills (AGENTS.md).

## Non-goals (deliberately deferred)

- **A base `PagedListViewModel<T>` in the SDK.** The right shape of shared
  fetch/paginate/retry machinery is not knowable from one plugin, and sub-project 4's
  two plugins are precisely the evidence that would settle it. Revisit after sp4.
- **Migrating `ChatUiState`.** See the binding decision below.
- **Anything in sub-project 3's remainder** (username/password, real Play Billing,
  email provider) — blocked on external accounts, not on code.

## Binding decisions

**1. `ScreenState<T>` replaces all three existing copies, and lives in the SDK.**

```kotlin
sealed interface ScreenState<out T> {
    data object Loading : ScreenState<Nothing>
    /** [error]: an action failed and the content still stands. */
    data class Data<T>(val value: T, val error: UserMessage? = null) : ScreenState<T>
    /** [message]: a first load that produced nothing to keep. */
    data class Error(val message: UserMessage) : ScreenState<Nothing>
}

@Composable
fun <T> ScreenContent(
    state: ScreenState<T>,
    onRetry: () -> Unit,
    content: @Composable (T) -> Unit,   // called only for Data
)
```

`T` is the payload, so screen-specific companions travel inside it —
`StoreContent(apps, pending)`, `ChatHistoryContent(items, nextCursor)`,
`TodoContent(tasks, hasMore)`. An earlier draft of this design claimed `pending` could
not survive a generic `T` and that the shell should therefore keep `StoreUiState`;
that was wrong, and keeping it would have left exactly the parallel vocabulary this
sub-project exists to remove.

Named `ScreenState`, not `PluginUiState`, because the shell uses it too.

**2. `ChatUiState` stays flat, and this is a rule with a reason, not an omission.**

`ChatUiState` has no `Loading`/`Error` pair to model: it carries `messages`,
`streaming`, `error`, `quotaExhausted` and `history` in one snapshot, and
`ChatViewModel.kt`'s own comment records why — "one emission makes that combination
unrepresentable", after four separate flows allowed a render to pair `streaming = true`
with a `quotaExhausted` the same `send` was clearing. A streaming screen is not a
fetch, and forcing it through `ScreenState` would destroy that. The chat *history
sheet* is a fetch and does migrate.

Anyone later tempted to "unify" the chat screen into `ScreenState` should read this
paragraph first: the boundary is fetch-shaped versus stream-shaped, not shell versus
plugin.

**3. Empty state belongs to the caller, inside the `Data` slot.**

`ScreenContent` renders only the three states it can know. "Empty" is not one of them —
`Data(emptyList())` is legitimately `Data`, and the copy for it is caller-specific
("Chưa có việc nào" vs "Chưa có app nào"). Callers render it with the SDK's
`SuperinEmpty` leaf. This is also what fixes Todo: while loading, the state is
`Loading`, the slot is never called, and the empty check cannot run.

**4. Conformance asserts only what the lint cannot see.**

`check_isolation.py` already covers the static rules. A conformance check that
restates one is maintenance noise; every check must be able to name the defect it
prevents, and the ones that qualify are all runtime facts (a route missing its
gate, a tool that accepts bad arguments, a `ServiceLoader` that came up short).

## Architecture & components

### platform-sdk (`platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/`)

- `ScreenState.kt` — the sealed interface above.
- `ScreenContent.kt` — renders `Loading` and `Error` itself, delegates `Data`.
- `ScreenChrome.kt` — the leaves `ScreenContent` is built from, also called directly
  by screens that are not fetch-shaped: `SuperinLoading()`, `SuperinErrorRetry(message,
  onRetry)`, `SuperinEmpty(text)`, `SuperinLoadMoreRow(onLoadMore)`.
- `res/values{,-vi}/strings.xml` — `superin_error_prefix`, `superin_action_retry`,
  `superin_action_load_more`. These replace `error_prefix` / `action_retry` /
  `action_load_more` in `:app` and `todo_error_prefix` / `todo_action_load_more` in the
  plugin, which is four copies across two locales today and would be eight after sp4.

### app (`app/src/main/kotlin/com/superin/app/`)

`StoreUiState` and `ChatHistory` are deleted. Blast radius, from the audit:

- main: `StoreViewModel.kt` (21 references), `ui/StoreScreen.kt` (5),
  `ui/AppsScreen.kt` (5), `CardRouting.kt` (2), `ChatViewModel.kt` (12 for
  `ChatHistory`, 1 for `StoreUiState`), `ui/ChatScreen.kt` (7), `MainActivity.kt` (1),
  `PluginDestinations.kt` (1).
- tests: `StoreViewModelTest.kt` (21), `StoreUiStateTest.kt` (4),
  `ChatCardRoutingTest.kt` (3), `ChatViewModelTest.kt` (4), `PluginRouteParamsTest.kt`
  (1), `ui/StoreScreenTest.kt` (1).

`installedApps(state)` keeps its contract exactly: `Loading` and `Error` both yield
`null`, never `emptyList()`, because "the Store request hasn't answered" and "the user
has installed nothing" are different facts that `routeForCard`'s `entitledAppIds`
depends on distinguishing. Under the new type it reads
`(state as? ScreenState.Data)?.value?.apps?.filter { it.installed }`.

### apps/todo

`TodoViewModel`'s three flows become one `StateFlow<ScreenState<TodoContent>>`, with
`TodoContent(tasks, hasMore)`. `hasMore` moves inside the payload for the reason
`StoreViewModel` already records for `pending`: as two flows, nothing in the types
stops a render pairing this emission's list with the previous emission's flag.

Behaviour changes — the point of the exercise, each pinned by its own test:

| | before | after |
|---|---|---|
| entering the screen, load in flight | "Chưa có việc nào" | spinner |
| first load fails | "Chưa có việc nào" + error line, no retry | `Error` + retry |
| `add`/`toggle`/`remove` fails | error line | `Data.error`, list intact, not confusable with a first-load failure |

One adjacent defect is fixed in the same pass because the migration rewrites the exact
code that carries it: `add()` runs `launchGuarded { reload() }`, so adding a task after
three `loadMore()` pages drops the user back to one page. Separate commit, separate
test.

### Build (`build-logic/`)

`app/build.gradle.kts:98-114` carries a bespoke offline-Robolectric setup — a
`robolectricRuntime` configuration, a `copyRobolectricRuntime` task, and
`robolectric.offline` / `robolectric.dependency.dir` system properties — with its
reasoning already in comments, including that a working-copy path containing a space
breaks Robolectric 4.16.1 (it percent-encodes the path and the load fails).

That block has **three** consumers under this design, not two. `:app` has it today;
every `apps/*/ui` module needs it so plugin screens can be tested; and
`:platform-sdk` needs it too, because `ScreenContent` is a composable that must be
tested where it lives and the SDK has never rendered one in a test — its whole test
source set is JVM-only, `ui/theme/ColorSchemeContrastTest.kt` included, which asserts
on the palette rather than on rendering. Three consumers is what makes extracting it
into a shared convention in `build-logic` correct rather than merely tidy: copying a
block that needed a comment to explain itself, twice, is how the comment stops being
true somewhere.

`superin.plugin-ui` and `:platform-sdk` then add `robolectric` and `compose-ui-test`
to `testImplementation`.

Net effect: plugin screens become testable at all. Today a plugin can test only its
ViewModel and pure functions, which is why this session's `todo_progress_cd` plurals
fix shipped with no test.

### tools/new_app.py

Stamps `apps/<id>/` from a minimal template: `app.toml`, `service/` (`__init__`,
`models`, `api`, `tools`), `tests/`, `ui/build.gradle.kts`, four Kotlin files,
`values{,-vi}/strings.xml`, the `META-INF/services/com.superin.platform.sdk.AppEntry`
line, and an `<Id>EntryDiscoveryTest`.

A generator rather than better prose because every failure mode here is silent: a
missing or misspelled services file presents as "plugin not discovered", and a
mistyped directory name silently breaks `resourcePrefix`. The template is written
fresh rather than copied from Todo, because Todo will keep growing features a new
plugin should not inherit. Acceptance criterion: a freshly generated app passes the
whole gate immediately — ktlint, lint, both custom lints, conformance, and tests.

README §"Thêm một app con (plugin) mới" then documents the generator instead of twenty
manual steps. Sub-project 2d flagged that section as load-bearing precisely because
sp4 follows it.

## Data flow

Unchanged in shape; only the type crossing the boundary changes.

```
API (Ktor, PlatformHttp)
  -> ViewModel: catch -> toUserMessage() -> ScreenState.Error        (first load)
                      -> ScreenState.Data(payload, error = ...)      (action failed)
  -> StateFlow<ScreenState<T>>
  -> ScreenContent(state, onRetry) { payload -> ... }
       Loading -> SuperinLoading()
       Error   -> SuperinErrorRetry(message, onRetry)
       Data    -> caller's slot; caller renders Data.error and its own empty state
```

## Error handling

The two positions stay distinct and are now enforced by the type rather than by
discipline: a failure with nothing to show becomes `Error`, a failure over standing
content becomes `Data.error`. `UserMessage` remains the only currency — no screen
invents prose, and `toUserMessage()` remains the single mapping from `ApiError.code`.

`CancellationException` continues to be rethrown, never converted into either error
position (the existing rule in `AuthService` / `TodoViewModel` / `ChatViewModel`).

## Security

`ScreenState` is a rendering concern and must not become an authorisation one: the
entitlement decision stays server-side, re-read from the database on every request.
The conformance suite strengthens that rather than moving it — asserting that every
plugin route is refused without install and entitlement is a runtime check on the
property that prevents privilege escalation, and no static lint can make it.

The tool-namespace fix is also a security-adjacent one: two plugins sharing a tool
name means the model can be routed to a different plugin's handler than the one the
tool description promised.

## Testing

**SDK.** `ScreenContent` gets Robolectric Compose tests: each state renders its own
chrome, `Data` receives the payload, the content slot is not invoked for `Loading` or
`Error` (the assertion that pins the Todo fix), and `onRetry` fires from the error
state.

**Shell.** The existing `StoreViewModelTest` coherence test — which fails the moment a
suspension point opens between the two writes in `mutate` — must keep failing for the
same reason after the migration. `StoreUiStateTest`'s null-vs-`emptyList` assertions
carry over unchanged in meaning.

**Todo.** The first Compose screen tests for a plugin, one per row of the behaviour
table, plus a ViewModel test that `loadMore` pages survive an `add`.

**Conformance (Python, parametrised over the real `apps/`, not `FIXTURE_APPS`).** Every
plugin route requires `get_app_context`; every plugin route is refused without install
and entitlement; every `@tool` has a `params_model` and rejects bad arguments; every
tool name is prefixed `<app_id>.` and no two plugins share one. The prefix rule is
additionally enforced at load time in `_tools()`, mirroring what `loader.py:77`
already does for collections — the conformance test is the second net, not the first.

**Conformance (Kotlin, in `:app`).** `ServiceLoader` sees exactly as many entries as
there are `apps/*/ui` modules. It must live in `:app` because that is the only module
with every plugin on the classpath. This is the R36 re-verification, and it is
currently impossible to fail anywhere in the repo.

## Risks

1. **`ScreenState` becomes SDK public API and is then expensive to change.** Mitigated
   by keeping it to three branches with no screen-specific fields on any of them;
   `pending` and `nextCursor` living inside `T` is the first test of that rule.
2. **The migration touches shipped, tested behaviour in three screens.** Mitigated by
   pinning each intended behaviour change to its own test, so "changed" and "broke"
   stay distinguishable, and by the existing coherence and null-vs-empty tests being
   required to survive with their meaning intact.
3. **The conformance suite could decay into trivia.** Mitigated by decision 4: no
   check that restates a lint, and every check must name the defect it prevents.
4. **The scaffold could drift from what a real plugin needs.** Mitigated by the
   acceptance criterion — a generated app must pass the full gate — and by sp4 being
   the immediate consumer, so drift surfaces within days rather than at the next
   plugin.

## Follow-ups (tracked, not this sub-project)

- `PagedListViewModel<T>` in the SDK, once sp4's two plugins show what it should be.
- The datetime-UTC item carried in platform design §11 remains open and untouched.
- `superin-mongo-1` has no Docker restart policy.
