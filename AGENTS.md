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
  a plugin's names start with `<app_id>_`. No literal in `Text(`.
- Errors: raise `AppError`, never `HTTPException`. The response envelope is
  `{"error": {"code", "params", "request_id"}}`. The backend never returns prose.
- Kotlin work goes through the `kta-*` skills: `kta-compose-developer` for `@Composable`
  code (it refuses non-UI work), `kta-unit-test` for Kotlin tests, `kta-code-review` for
  any Kotlin diff.
- Conventional commits.
- The four commands that gate a PR — run them before pushing:
  ```
  uv run pytest -v
  uv run python tools/lint/check_isolation.py
  uv run python tools/lint/check_composable_strings.py
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest
  ```
