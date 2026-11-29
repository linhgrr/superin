# AGENTS.md

Project rules for every agent and contributor. `CLAUDE.md` points here so both read the
same file.

- Versions are fixed: Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`,
  `compileSdk`/`targetSdk 37`, `jvmTarget 17` on JDK 21. Do not bump them incidentally.
  AGP 9 has Kotlin built in: there is no `org.jetbrains.kotlin.android` plugin and no
  `kotlinOptions` block — set the target with `kotlin { compilerOptions { jvmTarget } }`.
- Dependency versions live in `gradle/libs.versions.toml`. Never a version literal in a
  `build.gradle.kts`.
- The working copy path must contain no spaces. Robolectric's native-runtime loader
  round-trips the path through a URL and then uses it as a filesystem path, so a space
  anywhere above the repo breaks every Robolectric test with a percent-encoded
  `NoSuchFileException`. Unfixed upstream as of 4.17-beta-4.
- Kotlin is formatted by ktlint, gated in CI. Run `./gradlew ktlintFormat` before
  committing; rules live in `.editorconfig`, not in a build file. Generated sources are
  excluded -- the codegen owns their formatting and the drift gate would fight ktlint.
- Anything common to every plugin ui module goes in
  `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`, not copied per plugin.
- Design tokens come from `:platform-sdk`'s `ui.theme`: colours from
  `MaterialTheme.colorScheme`, text from `MaterialTheme.typography`, corners from
  `MaterialTheme.shapes`, and gaps from `Spacing`. No raw `Color(0x…)` and no
  bare `dp` literal for a gap in a screen — the palette is checked for WCAG AA
  by `ColorSchemeContrastTest`, and a hard-coded colour escapes that check.
  Regenerate the fonts and icons with
  `uv run python tools/assets/fetch_design_assets.py`.
- `apps/*/service` may import only stdlib, third-party, and `server.sdk`. `apps/*/ui` may
  declare no `project(":` dependency. No plugin references another plugin.
- A plugin's backend tests live in `apps/<id>/tests/`, alongside its service code — not in
  `server/tests`, which must stay green with every plugin deleted. They may import the
  platform (they build a real app to test against); the no-cross-plugin rule still holds
  and `check_isolation.py` enforces it there too. Do not add `__init__.py` under `apps/`:
  the loader imports plugin code as `superin_apps.<id>.service` from a file-location spec,
  and a package chain would make `apps.<id>.service` a second module object for the same
  file — two `@tool` registrations from one decorator.
- Plugin data access goes through `ctx.repo(Model)`, never `Model.find(...)` — a forgotten
  `user_id` filter is a cross-user leak.
- Never hand-edit anything under a `generated/` directory. Run
  `uv run python tools/codegen/generate.py`.
- User-visible strings are resources: `values/` is English, `values-vi/` is Vietnamese, and
  a plugin's names start with `<app_id>_`. No literal in `Text(`. `values/` being English is
  settled by the overseas target market, not a preference. That includes a plugin's own
  Store description — `<app_id>_store_description`, read through `AppEntry.descriptionRes`;
  `app.toml` carries no prose, only `name`, which is a product name.
- **Model-facing text is English; user-facing text is a resource.** Tool names and
  descriptions, the agent system prompt and its labels all go to the LLM alongside
  English JSON schemas, so they are written in English as literals. Anything a user reads
  is a string resource on the client. The backend never emits prose — including in a
  `ChatCard`'s `title`/`subtitle`, which carry data, never a sentence the backend wrote.
- Errors: raise `AppError`, never `HTTPException`. The response envelope is
  `{"error": {"code", "params", "request_id"}}`. The backend never returns prose.
- A `ChatCard`'s `params` are the plugin's own keys, carried uninterpreted to
  `AppEntry.Content(platform, params)`. The platform never reads them, and a plugin
  never parses the route itself — `AppRegistry` owns every route string.
- A `ChatCard`'s `id` is the platform's, stamped once per card and stored with the turn.
  Key a card's ViewModel by it, not by the item the card is about: two cards about one
  task are two cards. It is null on cards stored before 2026-10-04.
- Error codes have an owner. The platform's are `PLATFORM_ERROR_CODES` in
  `server/errors.py`, and the SDK's `toUserMessage` maps exactly that set (pinned by
  `server/tests/test_error_codes.py`). A plugin's codes start with `<app_id>_`, have a
  string resource of the same name in the plugin's own `values/`, and are passed to
  `toUserMessage(pluginMessages)` by the plugin's ViewModel — the SDK never learns them.
- Kotlin work goes through the `kta-*` skills: `kta-compose-developer` for `@Composable`
  code (it refuses non-UI work), `kta-unit-test` for Kotlin tests, `kta-code-review` for
  any Kotlin diff.
- Kotlin packages go by feature, not by layer: **a folder is a ViewModel and what only it
  touches, and the module root is the shell.** `:app` reads `auth/ chat/ store/` plus a root
  holding `SuperinApp`, `MainActivity`, `AppGraph`, the routing files and the two composables
  no feature owns; a plugin's `apps/<id>/ui` is the same shape, flat, because a plugin is one
  feature. No `ui/` layer package, and no folder for a single file — a screen with no
  ViewModel of its own belongs to the root until it earns one. Tests mirror the source, so
  two files that merge into one package can collide: Kotlin reports a redeclaration even
  between two `private` top-level classifiers, and the fix is a shared declaration when the
  two are the same thing and distinct names when they deliberately differ.
- Every screen is a pair: **`<X>Route` does integration, `<X>Screen` is a pure function of
  state.** The Route collects with `collectAsStateWithLifecycle()`, owns navigation and any
  lifecycle effect that touches the ViewModel or a platform global, and calls
  `<X>Screen(state, onFoo = vm::foo)`. **Never pass a ViewModel into a Screen, nor into
  anything a Screen renders** — the moment one does, every preview and every state-literal
  test of that screen needs a live ViewModel, an API and a transport to exist at all. A
  Screen therefore earns `@Preview` from a `ScreenState.Data(…)` literal, which is the point:
  the previews are how a reviewer sees the empty, error-over-content and in-flight branches
  without a device. Routes here *receive* their ViewModel rather than creating it — the
  shell's four because `openTab` forces Activity scope (see its KDoc), a plugin's because
  `viewModel {}` sits at the `AppEntry.Content` call site. `tools/new_app.py` stamps the pair
  and a preview, so a generated plugin starts compliant.
- Conventional commits.
- The four commands that gate a PR — run them before pushing:
  ```
  uv run pytest -v
  uv run python tools/lint/check_isolation.py
  uv run python tools/lint/check_composable_strings.py
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest
  ```
- `:app`'s `androidTest` source set (a handful of emulator-only gesture tests) is a
  local-only gate: `./gradlew :app:connectedDebugAndroidTest`, run against a booted
  device. CI compiles it (`:app:assembleDebugAndroidTest`) so a signature change is
  caught, but does not run it — no KVM/emulator in that environment.
- Screenshot goldens for `:platform-sdk`'s `@Preview`s live in
  `platform/android/sdk/src/test/screenshots/`, and CI verifies them
  (`:platform-sdk:verifyRoborazziDebug`). They are recorded only by
  `.github/workflows/roborazzi-record.yml` on Linux -- push to the `roborazzi-record` branch, or run
  `gh workflow run roborazzi-record.yml --ref <branch>` -- and committed from its `roborazzi-goldens`
  artifact. Never record on Windows: its font rendering differs. A new or changed SDK `@Preview`
  ships with re-recorded goldens, because verify fails on a missing golden.

## Two clients

The Android app (`app/`, `apps/*/ui`) and the web PWA (`web/`) are two clients of one server.

- A behaviour change or bug fix in a feature both clients have lands in both, in the same
  branch — or the commit message names the follow-up for the other one.
- Shared text goes through Android's `strings.xml`; the codegen copies it to
  `web/src/generated/strings`.
- Shared visual tokens go through the generated block: the theme's colours, hues and type
  tiers are read from `ui.theme`'s `Color.kt` and `Type.kt` into `web/src/generated/tokens.css`.
  Change them in Kotlin and regenerate, never in `globals.css`.
- `tools/lint/check_parity.py` stays green: a Kotlin test with a web port keeps its title
  there, or `tools/lint/parity_exceptions.txt` says why not. Port the test or give the reason;
  never add a reason-free line.
- The web ships by hand: `bash tools/local/deploy-web.sh` builds HEAD and deploys `web/out` to Cloudflare
  (Workers static assets, https://superin-web.ngtuanlinh-148.workers.dev). A push deploys nothing. Its build
  config is `web/.env.production.local` (gitignored); response headers live in `web/public/_headers`. A new web
  origin also needs a line in the server's `SUPERIN_CORS_ORIGINS` and in the Google Web client's JavaScript
  origins and redirect URIs.

## Cleaning up

The general rule lives in each agent's own instructions: a finished task removes what it left behind. In this repo
that means:

- Test Mongo runs as `docker run -d --rm --tmpfs /data/db:rw,size=1g mongo:7`, like `tools/local/gate.sh` does, and
  is stopped when the task ends. Keep `superin-mongo-1` and its `superin_mongo-data` volume: that is the local
  dev database.
- `tools/local/deploy-server.sh` keeps only the deployed `superin-api` image and its rollback target. An image you
  built by hand goes when you are done with it.
- Worktrees live in `.claude/worktrees/` or `C:/dev/superin-*`. After a merge, remove the worktree and its branch.
  Copy any `.superpowers/` notes worth keeping to `.superpowers/archive/worktrees/<name>/` in the main checkout
  first. `.env`, `local.properties`, `server/secrets/` and `app/upload-keystore.jks` are copies of the main
  checkout's files: check the main checkout has them, never delete the last copy of the upload keystore.
- Docker Desktop's `docker_data.vhdx` never shrinks by itself. After a large prune, compact it: quit Docker
  Desktop, `wsl --shutdown`, then `diskpart` with `select vdisk file=…`, `attach vdisk readonly`,
  `compact vdisk`, `detach vdisk` (needs admin). Ask first: it stops every container, other projects' too.
