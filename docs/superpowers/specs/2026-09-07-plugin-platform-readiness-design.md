# Plugin Platform Readiness — Design

Pre-work for sub-project 4 (Notes + Expense). Sub-project 4 is the spec's own
isolation test — "thêm app mà phải sửa platform = kiến trúc fail" (§10) — and this
sub-project makes that a test of the architecture rather than a test of whether the
plugin author remembered what Todo did.

Revision note: the first draft of this spec carried three factual errors, all found by
review and all corrected below. They are recorded rather than quietly fixed, because a
spec that hides a corrected mistake invites the next reader to re-derive it. See
"Corrections to the first draft" at the end.

## What the audit found ready — do not touch

Adding `apps/<id>/` requires **zero** platform edits today, and that property is not to
be regressed by anything here:

- `settings.gradle.kts` auto-includes `apps/<id>/ui` as `:apps-<id>-ui`;
  `app/build.gradle.kts` auto-depends on every such module.
- `server/loader.py::discover_apps()` scans `apps/`, reads `app.toml`, imports
  `service/`, and collects `router` + `@tool`s + Beanie documents. Routers are mounted
  with install + entitlement gating at the platform layer (`server/main.py:104-109`,
  `installed_context`), so a plugin cannot skip the check and has nothing to add to it —
  a route that declares no dependency at all is still gated, which
  `test_privilege_escalation.py` pins.
- Android discovery is `ServiceLoader` via `AppRegistry.load()`. The shell owns every
  route string, decodes card params, and draws the plugin's `TopAppBar` + back button.
  `SuperinTheme` wraps all of `setContent`.
- A plugin's `build.gradle.kts` is five lines; `superin.plugin-ui` derives
  `resourcePrefix` from the parent directory name, and with `abortOnError = true` a
  mistyped prefix is a fatal lint rather than a silent one.
- `tools/lint/check_isolation.py` enforces no cross-plugin or `server.*` imports (only
  `server.sdk`), mandatory `ctx.repo(Model)`, `<app_id>_`-prefixed error codes with a
  matching string resource, `AppEntry` registerability including the presence of
  `META-INF/services/com.superin.platform.sdk.AppEntry` (`_entry_violations`), no
  `project(":")` in plugin build files, and no `apps/` references from non-plugin build
  files.
- `server/tests/test_plugin_conformance.py` already parametrises over the **real**
  `apps/` and asserts, per route: 401 `missing_token` unauthenticated, 403
  `app_not_installed` without an install, and not-refused once installed. Per tool: the
  name starts `<app_id>.`, and the description is ASCII and non-empty.
- `server/agent/registry.py:52-58` refuses to build a toolset with a wire-name
  collision, naming both tools; `test_agent_registry.py::test_duplicate_wire_names_raise_loudly_naming_both_tools`
  pins it.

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
and none of the first, and that is a shipped user-visible defect:

- `TodoViewModel` (92 lines) exposes exactly `tasks`, `hasMore`, `error` — no loading
  state anywhere.
- `_tasks` starts `emptyList()`, and `TodoScreen.kt:86` fires `vm.refresh()` from
  `LaunchedEffect(Unit)`.
- `TodoScreen.kt:111` is `if (tasks.isEmpty())` → "Chưa có việc nào".

So from entering the screen until the response lands — and **permanently if the request
fails** — the plugin tells the user they have no tasks, when the truth is that it does
not know. `todo_action_retry` does not exist, so after a failed first load the only
recovery is leaving the screen and coming back. (Read from source; not reproduced on a
device, because the emulator reaches the dev server over an `adb reverse` tunnel that a
network toggle does not interrupt.)

A widget library would not have prevented this. The author would still have had to
remember that a `Loading` state ought to exist before there was anything to render a
spinner for. Only a contract that refuses to hand over the content slot until the state
is `Data` makes the mistake unrepresentable — the same move `AppEntry` already makes by
refusing to hand a plugin a `NavGraphBuilder` ("The platform owns every route string; a
plugin supplies only a composable").

## The second defect: refresh over standing content

`StoreViewModel` contains both the bug and its fix, thirty-five lines apart.

`mutate` (`:185-187`) does the right thing:

```kotlin
catalog.update { current ->
    if (current is StoreUiState.Data) current.copy(error = message) else StoreUiState.Error(message)
}
```

`loadCatalog` (`:220-227`) does not — it assigns `StoreUiState.Error(...)` on **any**
failure, so a refresh that fails over a catalogue the user is reading blanks it,
contradicting the comment at `:26` that the type exists to honour. `Shell` calls
`refresh()` on sign-in, and the comment at `:142-150` already names pull-to-refresh as
the moment it starts to bite.

Todo, meanwhile, gets this **right** today: `launchGuarded` (`TodoViewModel.kt:35-52`)
keeps `_tasks` and sets `_error`. And the case is reachable now, not at plugin three —
`TodoScreen.kt:86` refreshes from `LaunchedEffect(Unit)`, so a rotation while offline is
exactly "refresh over content fails". **A literal migration that mirrored `loadCatalog`
would regress Todo**, which is the single largest risk in this sub-project.

Prior art says the same thing from the other direction. TanStack Query models "do we
have data?" (`status`) and "is a request running?" (`fetchStatus`) as two orthogonal
axes, because background refetch and stale-while-revalidate make every combination
reachable. A single three-branch enum collapses those axes. The repo has already half
-discovered this: `StoreUiState.Data.pending` *is* the second axis, screen-specific, and
`ChatHistory`/Todo have no in-flight flag at all, so a load-more in flight is invisible
in both.

The fix is not a fourth state and not a flag — see binding decision 3.

## Global constraints

- `apps/*/ui` may depend on nothing but `:platform-sdk`, so the SDK is the only possible
  home for shared UI.
- No leftover technical debt, no compatibility shims, no dead code: the migration
  deletes the old types outright rather than aliasing or deprecating them.
- SDK resources are prefixed `superin_`; plugin resources `<app_id>_`; no literal
  strings in `Text(`; ktlint `max_line_length = 120`.
- Every new test is mutation-verified. Comments explain why, never what.
- Kotlin work routes through the `kta-*` skills (AGENTS.md).

## Non-goals (deliberately deferred)

- **A base `PagedListViewModel<T>` in the SDK.** Both sp4 plugins are paged lists, and
  `TodoViewModel.loadMore` (`:62-72`) and `ChatViewModel.loadMoreHistory` (`:433-458`)
  are already the same dedupe-by-id function. That makes sp4 the evidence, not the
  moment to act: `<Id>Content(items, nextCursor)` plus a per-plugin `messages` map for
  `toUserMessage` will be stamped four times and *then* the right shape is knowable.
  Revisit after sp4.
- **A `refreshing` flag on `Data`.** Source-compatible to add later as a defaulted
  parameter. Defer until a pull-to-refresh or a visible load-more spinner actually
  exists to drive it.
- **Migrating `ChatUiState`.** See binding decision 2.
- **Sub-project 3's remainder** (username/password, real Play Billing, email provider) —
  blocked on external accounts, not on code.

## Binding decisions

**1. `ScreenState<T>` replaces all three existing copies, and lives in the SDK.**

```kotlin
@Immutable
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
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,   // called only for Data
)
```

`@Immutable` because `ChatHistory` is and because `ChatUiState` (itself `@Immutable`,
`ChatViewModel.kt:258`) will nest a `ScreenState`. `modifier` because both known callers
need to position it: `TodoScreen` puts its content column under `weight(1f)` with the
composer as the last child, and the chat history sheet nests inside a
`ModalBottomSheet`'s column. Without it the composable cannot be placed.

`T` is the payload, so screen-specific companions travel inside it —
`StoreContent(apps, pending)`, `ChatHistoryContent(items, nextCursor)`,
`TodoContent(tasks, hasMore)`.

Named `ScreenState`, not `PluginUiState`, because the shell uses it too.

**2. `ChatUiState` stays flat, and this is a rule with a reason, not an omission.**

`ChatUiState` has no `Loading`/`Error` pair to model: it carries `messages`, `streaming`,
`error`, `quotaExhausted` and `history` in one snapshot, and `ChatViewModel.kt`'s own
comment records why — "one emission makes that combination unrepresentable", after four
separate flows allowed a render to pair `streaming = true` with a `quotaExhausted` the
same `send` was clearing. A streaming screen is not a fetch. The chat *history sheet* is
a fetch and does migrate, nesting as `history: ScreenState<ChatHistoryContent>?`.

The boundary is **fetch-shaped versus stream-shaped**, not shell versus plugin. Anyone
later tempted to "unify" the chat screen into `ScreenState` should read this paragraph
first.

**3. One transition helper carries the two-error-position rule, and every `catch` uses it.**

```kotlin
fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = message) else ScreenState.Error(message)
```

Lifted verbatim from the shape `StoreViewModel.mutate` already uses. This is what stops
the migration regressing Todo, and it fixes `loadCatalog` in passing. It is a helper
rather than a fourth state because the rule it encodes — "a failure with content
standing is `Data.error`; a failure with nothing to keep is `Error`" — is a *transition*
rule, and putting it in the type would require a state nobody renders differently.

Honest limit, so nobody over-claims the design: `ScreenState` enforces the rule on the
**render** side only. Nothing stops a ViewModel assigning `Error` over standing `Data` —
`loadCatalog` does exactly that today. `failing()` is the one place that decision is
made, and its tests are what hold it.

**4. Empty state belongs to the caller, inside the `Data` slot.**

`ScreenContent` renders only the three states it can know. "Empty" is not one of them —
`Data(emptyList())` is legitimately `Data`, and the copy is caller-specific ("Chưa có
việc nào" vs "Chưa có app nào"). Callers render it with the SDK's `SuperinEmpty` leaf.
This is also what fixes Todo: while loading, the state is `Loading`, the slot is never
called, and the empty check cannot run.

**5. Conformance adds one load-time check and nothing else.**

`test_plugin_conformance.py` already covers the runtime gate and the tool prefix, and
`registry.py` already refuses a wire-name collision. What remains genuinely open is
*when*: both are caught at the first chat turn, not at boot, and a **within-plugin**
duplicate (`todo.add` declared twice) is caught nowhere before that. So `_tools()` gains
a prefix assertion and a seen-set — roughly four lines, mirroring what `loader.py:77`
already does for collection names — plus one `test_loader.py` case. Everything else the
first draft proposed here is deleted; see the corrections section.

## Architecture & components

### platform-sdk (`platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/`)

- `ScreenState.kt` — the sealed interface and `failing()`.
- `ScreenContent.kt` — renders `Loading` and `Error` itself, delegates `Data`.
- `ScreenChrome.kt` — the leaves `ScreenContent` is built from, also called directly by
  screens that are not fetch-shaped: `SuperinLoading()`, `SuperinErrorRetry(message,
  onRetry)`, `SuperinEmpty(text)`, `SuperinInlineError(message)`,
  `SuperinLoadMoreRow(onLoadMore)`.

  `SuperinInlineError` is the leaf every `Data` caller needs and the first draft
  omitted: `StoreScreen`, `ChatScreen` and `TodoScreen` each draw the identical
  `Data.error` line today ("Inline and above the list"), which sp4 turns into five.
- `res/values{,-vi}/strings.xml` — `superin_error_prefix`, `superin_action_retry`,
  `superin_action_load_more`. These replace `error_prefix` / `action_retry` /
  `action_load_more` in `:app` and `todo_error_prefix` / `todo_action_load_more` in the
  plugin: four copies across two locales today, eight after sp4.

### app (`app/src/main/kotlin/com/superin/app/`)

`StoreUiState` and `ChatHistory` are deleted. Blast radius, from the audit:

- main: `StoreViewModel.kt` (21 references), `ui/StoreScreen.kt` (5), `ui/AppsScreen.kt`
  (5), `CardRouting.kt` (2), `ChatViewModel.kt` (12 for `ChatHistory`, 1 for
  `StoreUiState`), `ui/ChatScreen.kt` (7), `MainActivity.kt` (1),
  `PluginDestinations.kt` (1).
- tests: `StoreViewModelTest.kt` (21), `StoreUiStateTest.kt` (4),
  `ChatCardRoutingTest.kt` (3), `ChatViewModelTest.kt` (4), `PluginRouteParamsTest.kt`
  (1), `ui/StoreScreenTest.kt` (1).

`installedApps(state)` keeps its contract exactly: `Loading` and `Error` both yield
`null`, never `emptyList()`, because "the Store request hasn't answered" and "the user
has installed nothing" are different facts that `routeForCard`'s `entitledAppIds`
depends on distinguishing. Under the new type it reads
`(state as? ScreenState.Data)?.value?.apps?.filter { it.installed }`.

The `combine` at `:100-102` gains one `.copy`, and the `inFlight` lifetime reasoning at
`:64-79` is untouched because `pending` still arrives through `combine`. The KDoc at
`:25-32` moves to `ScreenState.Data.error`, which is where the rule now lives.

### apps/todo

`TodoViewModel`'s three flows become one `StateFlow<ScreenState<TodoContent>>`, with
`TodoContent(tasks, hasMore)`. `hasMore` moves inside the payload for the reason
`StoreViewModel` already records for `pending`: as two flows, nothing in the types stops
a render pairing this emission's list with the previous emission's flag.

Behaviour changes — the point of the exercise, each pinned by its own test:

| | before | after |
|---|---|---|
| entering the screen, first load in flight | "Chưa có việc nào" | spinner |
| first load fails | "Chưa có việc nào" + error line, no retry | `Error` + retry |
| `add`/`toggle`/`remove` fails | error line | `Data.error`, list intact, not confusable with a first-load failure |
| refresh over content, in flight | *(no state)* | stays `Data` — never `Loading` |
| refresh over content fails | error line, list intact | `Data.error`, list intact — unchanged, and now guaranteed by `failing()` |

The last two rows are a **no-regression** requirement, not an improvement: Todo already
behaves correctly there and the migration must not take it away.

The same two rows are added to the Store's behaviour, where they *are* a fix:
`loadCatalog` routes through `failing()` and stops blanking the catalogue on a failed
refresh.

One adjacent defect is fixed in the same pass because the migration rewrites the exact
code that carries it: `add()` runs `launchGuarded { reload() }`, so adding a task after
three `loadMore()` pages drops the user back to one page. Separate commit, separate test.

### Build (`build-logic/`)

`app/build.gradle.kts` carries six pieces of Compose-test setup, not two: `robolectric`,
`platform(compose-bom)` and `compose-ui-test-junit4` on `testImplementation`,
`compose-ui-test-manifest` on `debugImplementation` (`:137-145`),
`testOptions.unitTests.isIncludeAndroidResources = true` (`:52`), and the bespoke
offline-Robolectric wiring at `:98-114` — a `robolectricRuntime` configuration, a
`copyRobolectricRuntime` task, and `robolectric.offline` /
`robolectric.dependency.dir` system properties, whose comments record that a
working-copy path containing a space breaks Robolectric 4.16.1 (it percent-encodes the
path and the load fails).

All six have **three** consumers under this design. `:app` has them; every `apps/*/ui`
module needs them so plugin screens can be tested; and `:platform-sdk` needs them too,
because `ScreenContent` is a composable that must be tested where it lives and the SDK
has never rendered one — its whole test source set is JVM-only,
`ui/theme/ColorSchemeContrastTest.kt` included, which asserts on the palette rather than
on rendering. Three consumers is what makes extracting this into a shared convention
correct rather than merely tidy: copying a block that needed a comment to explain
itself, twice, is how the comment stops being true somewhere.

One change while extracting: `copyRobolectricRuntime` currently stages the android-all
jar into the module's own build directory. Per-module that is N copies of a large jar at
N plugins, so the shared version stages once under `rootProject.layout.buildDirectory`.

Net effect: plugin screens become testable at all. Today a plugin can test only its
ViewModel and pure functions, which is why this session's `todo_progress_cd` plurals fix
shipped with no test.

### tools/new_app.py

Stamps `apps/<id>/` from a minimal template: `app.toml`, `service/` (`__init__`,
`models`, `api`, `tools`), `tests/`, `ui/build.gradle.kts`, four Kotlin files, and
`values{,-vi}/strings.xml`.

**Why, stated honestly.** The first draft claimed "every failure mode here is silent".
That was wrong: a missing or misspelled services file is caught by
`check_isolation.py::_entry_violations` ("thiếu … — ServiceLoader không thấy plugin"),
and a mistyped directory name breaks `resourcePrefix`, which is a fatal AGP lint under
`abortOnError = true`. The one genuinely silent mode — a `ui/` with Kotlin but no
`AppEntry` — the lint's own docstring accepts as "the most visible failure possible".

So the generator is not a safety net; it is a *time* argument and a *consistency* one.
It stamps a plugin that already uses `ScreenState`, already has the services file,
already has a screen test, and already passes every gate, so the twenty-step README walk
becomes one command and a new plugin starts from the contract instead of from whatever
Todo looks like that month. That is worth having, and `@grafana/create-plugin` exists
for the same reason — but the justification is convenience and drift-resistance, not
catching silent failures.

**What keeps the template honest.** A Python test generates into `tmp_path` and runs
`check_isolation.check_apps_dir` plus `check_composable_strings` over the output. That is
cheap and needs no Gradle. Gradle-side drift (a template that no longer compiles) is
*not* covered by CI and is caught only by the next real plugin — recorded here so the
plan does not pretend otherwise.

**Do not stamp a per-plugin `<Id>EntryDiscoveryTest`.** The `:app` ServiceLoader test
below covers every plugin at once, and stamping a copy per plugin is the duplication this
sub-project is removing. `TodoEntryDiscoveryTest`'s three tests are retired into it.

README §"Thêm một app con (plugin) mới" then documents the generator instead of twenty
manual steps. Sub-project 2d flagged that section as load-bearing precisely because sp4
follows it.

## Data flow

Unchanged in shape; only the type crossing the boundary changes.

```
API (Ktor, PlatformHttp)
  -> ViewModel: catch -> state.failing(e.toUserMessage())
                           Data  -> Data(value, error = ...)   content stands
                           other -> Error(message)             nothing to keep
  -> StateFlow<ScreenState<T>>
  -> ScreenContent(state, onRetry, modifier) { payload -> ... }
       Loading -> SuperinLoading()
       Error   -> SuperinErrorRetry(message, onRetry)
       Data    -> caller's slot; caller draws SuperinInlineError(Data.error) and its
                  own empty state
```

## Error handling

The two positions stay distinct, and `failing()` is the single place the choice between
them is made. `UserMessage` remains the only currency — no screen invents prose, and
`toUserMessage()` remains the single mapping from `ApiError.code`.

`CancellationException` continues to be rethrown, never converted into either error
position (the existing rule in `AuthService` / `TodoViewModel` / `ChatViewModel`).

## Security

`ScreenState` is a rendering concern and must not become an authorisation one: the
entitlement decision stays server-side, re-read from the database on every request.
`test_plugin_conformance.py` already asserts that property over the real `apps/`, and
this sub-project neither weakens nor duplicates it.

The `_tools()` load-time check is security-adjacent: two tools sharing a name means the
model can be routed to a handler other than the one its description promised. Today that
is caught when the toolset is built for the first chat turn; moving it to boot means a
mis-declared plugin cannot reach a user at all.

## Testing

**SDK.** `ScreenContent` gets the SDK's first Robolectric Compose tests: each state
renders its own chrome, `Data` receives the payload, the content slot is **not** invoked
for `Loading` or `Error` (the assertion that pins the Todo fix), and `onRetry` fires from
the error state. `failing()` gets JVM tests for both branches.

**Shell.** The existing `StoreViewModelTest` coherence test — which fails the moment a
suspension point opens between the two writes in `mutate` — must keep failing for the
same reason after the migration. `StoreUiStateTest`'s null-vs-`emptyList` assertions
carry over unchanged in meaning. A new test covers `loadCatalog` keeping the catalogue on
a failed refresh.

**Todo.** The first Compose screen tests for a plugin, one per row of the behaviour
table — including the two no-regression rows — plus a ViewModel test that `loadMore`
pages survive an `add`.

**Conformance, Python.** One `test_loader.py` case for the `_tools()` check: a plugin
declaring a tool without its `<app_id>.` prefix, and a plugin declaring the same tool
name twice, both fail at load.

**Conformance, Kotlin, in `:app`.** One test over `AppRegistry.load()` that asserts the
entry count equals the number of `apps/*/ui` modules — the expected ids injected as a
`systemProperty` from the `rootDir.resolve("apps")` loop already at
`app/build.gradle.kts:118-122` — and that every entry's `titleRes`, `iconRes` and
`descriptionRes` resolve to a resource whose entry name starts with `${appId}_`. It must
live in `:app` because that is the only module with every plugin on the classpath:
`TodoEntryDiscoveryTest` runs where Todo is the sole plugin and so can never observe a
merge failure. Only `MainActivity.kt:130` calls `AppRegistry.load()` in `:app` today and
no test does, so nothing in the repo can currently observe a dropped plugin.

On Ruling R36 specifically: it is **no longer an open risk**. Inspecting
`PackagingOptionsUtilsKt.class` in the AGP **9.4.0** jar shows `/META-INF/services/**`
and `jacoco-agent.properties` in a `SetsKt.setOf(...)` immediately after the excludes
list — the same structure R36 read in 8.7.3, so its conclusion carries over and
`superin.plugin-ui` still must not add a `packaging { resources { merges += ... } }`
line. That is the same class of inference R36 made (constant-pool adjacency), not a
stronger one, which is why the `:app` count test is still the real net rather than a
formality.

## Risks

1. **The migration regresses Todo's refresh-over-content behaviour.** The largest risk
   here, because Todo currently behaves *better* than the shell code the migration would
   naturally be copied from. Mitigated by `failing()` being the only transition path and
   by the two no-regression rows in the behaviour table having their own tests.
2. **`ScreenState` becomes SDK public API and is then expensive to change.** Mitigated by
   three branches with no screen-specific fields on any of them; `pending` and
   `nextCursor` living inside `T` is the first test of that rule, and `refreshing` is
   source-compatible to add later.
3. **The migration touches shipped, tested behaviour in three screens.** Mitigated by
   pinning each intended behaviour change to its own test, so "changed" and "broke" stay
   distinguishable, and by the coherence and null-vs-empty tests being required to
   survive with their meaning intact.
4. **The template rots.** Only partly mitigated: the generation test covers the lints,
   not the build. Named rather than solved.

## Corrections to the first draft

1. **"Tool names are not validated and can collide silently across plugins" — wrong.**
   `server/agent/registry.py:52-58` raises on a wire-name collision and
   `test_agent_registry.py` pins it; `test_plugin_conformance.py` already asserts the
   `<app_id>.` prefix over the real `apps/`. The narrower thing that *is* open is
   timing — both fire at the first chat turn — and a within-plugin duplicate. Hence
   decision 5.
2. **"There is no runtime conformance suite" — wrong.**
   `server/tests/test_plugin_conformance.py` has existed since 2026-09-06 and covers the
   route gate and tool naming. The audit missed it by reading a `grep` output truncated
   at ten lines and concluding from the truncation. Most of the first draft's Python
   conformance section was therefore a proposal to rewrite something that already
   existed, and is deleted.
3. **"Every failure mode in creating a plugin is silent" — wrong.** The services file is
   linted and the resource prefix is a fatal lint. The generator's justification is
   restated on the ground it actually stands on.

Also reversed during design, and worth recording because the reasoning is reusable: an
earlier draft kept `StoreUiState` on the grounds that `pending` could not survive a
generic payload. It can — `T` is the payload — and keeping it would have left exactly the
parallel vocabulary this sub-project exists to remove.

## Follow-ups (tracked, not this sub-project)

- `PagedListViewModel<T>` in the SDK, once sp4's two plugins show what it should be.
- A `refreshing` flag on `Data`, when a pull-to-refresh or visible load-more spinner
  needs one.
- Gradle-side template drift has no CI cover.
- The datetime-UTC item carried in platform design §11 remains open and untouched.
- `superin-mongo-1` has no Docker restart policy.
