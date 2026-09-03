# AGENTS.md

Project rules for every agent and contributor. `CLAUDE.md` points here so both read the
same file.

- Versions are fixed: Kotlin 2.1.0, AGP 8.7.3, Gradle 8.10.2, `minSdk 26`,
  `compileSdk`/`targetSdk 35`, `jvmTarget 17` on JDK 21. Do not bump them incidentally.
- Dependency versions live in `gradle/libs.versions.toml`. Never a version literal in a
  `build.gradle.kts`.
- Anything common to every plugin ui module goes in
  `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`, not copied per plugin.
- `apps/*/service` may import only stdlib, third-party, and `server.sdk`. `apps/*/ui` may
  declare no `project(":` dependency. No plugin references another plugin.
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
