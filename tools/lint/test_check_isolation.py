from pathlib import Path

import pytest

from tools.lint.check_isolation import check_apps_dir, check_non_plugin_build_files, check_web_sources


def _write(base: Path, rel: str, content: str) -> None:
    p = base / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def test_clean_app_passes(tmp_path):
    _write(tmp_path, "good/service/__init__.py", "from server.sdk import tool\n")
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        "import com.superin.platform.sdk.AppEntry\n",
    )
    # A plugin's own build.gradle.kts should need no project() dependency at
    # all — the shared platform-sdk dependency lives in the convention plugin.
    _write(
        tmp_path,
        "good/ui/build.gradle.kts",
        'plugins { id("superin.plugin-ui") }\n\nandroid { namespace = "com.superin.apps.good" }\n',
    )
    assert check_apps_dir(tmp_path) == []


def test_python_forbidden_imports(tmp_path):
    _write(tmp_path, "bad/service/__init__.py", "from server.store import router\n")
    _write(tmp_path, "bad2/service/__init__.py", "import superin_apps.other.service\n")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 2


def test_kotlin_cross_app_import(tmp_path):
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        "import com.superin.apps.other.Thing\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1


def test_gradle_cross_app_dependency(tmp_path):
    _write(tmp_path, "bad/ui/build.gradle.kts", 'implementation(project(":apps-other-ui"))\n')
    assert len(check_apps_dir(tmp_path)) == 1


def test_gradle_any_project_dependency_forbidden(tmp_path):
    """A plugin's own build.gradle.kts must declare NO project(":...")
    dependency at all — not just ones matching ":apps-*". Since the shared
    project(":platform-sdk") dependency now lives in the superin.plugin-ui
    convention plugin, a plugin declaring project(":app") (or any other
    project dependency) directly is a violation even though it never
    matches the ":apps-" prefix the old rule looked for. This is the
    regression this test guards: if the rule were narrowed back to only
    matching ":apps-", this dependency would pass silently."""
    _write(tmp_path, "bad/ui/build.gradle.kts", 'implementation(project(":app"))\n')
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "project" in violations[0]


def test_server_prefix_not_overmatch(tmp_path):
    """Verify that modules starting with 'server' but not being 'server.*' are not flagged."""
    _write(tmp_path, "app1/service/__init__.py", "import serverless\n")
    _write(tmp_path, "app2/service/__init__.py", "from server.store import router\n")
    violations = check_apps_dir(tmp_path)
    # Only the server.store violation should be reported
    assert len(violations) == 1
    assert "server.store" in violations[0]


def test_apps_prefix_self_import_allowed(tmp_path):
    """Verify that absolute self-imports under the 'apps' prefix are allowed."""
    _write(tmp_path, "mytodo/service/__init__.py", "import apps.mytodo.something\n")
    _write(tmp_path, "other/service/__init__.py", "import apps.mytodo.something\n")
    violations = check_apps_dir(tmp_path)
    # Only the cross-app violation from 'other' should be reported
    assert len(violations) == 1
    assert "other" in violations[0]
    assert "apps.mytodo" in violations[0]


def test_apps_prefix_prefix_collision_is_cross_app(tmp_path):
    """A plugin whose id is a strict prefix of another plugin's id (e.g.
    'mine' vs 'minefield') must not be able to import the other plugin's
    package undetected. The own-app check must require a real boundary
    (exact match or '.'-separated prefix), not a bare str.startswith —
    otherwise 'apps.minefield.something'.startswith('apps.mine') is True
    and the cross-app import from 'mine' into 'minefield' is silently
    treated as a self-import."""
    _write(tmp_path, "mine/service/__init__.py", "import apps.minefield.something\n")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "mine" in violations[0]
    assert "apps.minefield" in violations[0]


def test_apps_prefix_prefix_collision_self_import_still_allowed(tmp_path):
    """Companion to the above: with the same prefix-colliding ids ('mine'
    and 'minefield'), a plugin's genuine self-import must still be allowed
    once the own-app boundary check is fixed."""
    _write(tmp_path, "mine/service/__init__.py", "import apps.mine.something\n")
    _write(tmp_path, "minefield/service/__init__.py", "import apps.minefield.something\n")
    violations = check_apps_dir(tmp_path)
    assert violations == []


def test_superin_apps_prefix_prefix_collision_is_cross_app(tmp_path):
    """Same prefix-collision boundary bug, but for the 'superin_apps' prefix
    checked in the same loop."""
    _write(tmp_path, "mine/service/__init__.py", "import superin_apps.minefield.something\n")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "mine" in violations[0]
    assert "superin_apps.minefield" in violations[0]


# --- 1d: check_apps_dir must not crash on a missing apps/ directory -------


def test_apps_dir_missing_is_clean_not_a_crash(tmp_path):
    """discover_apps in server/loader.py guards a missing apps/ directory
    and returns an empty registry; check_apps_dir must do the same instead
    of letting iterdir() raise FileNotFoundError."""
    assert check_apps_dir(tmp_path / "does-not-exist") == []


# --- 1c: app ids containing '_' must not false-positive on self-imports ---


def test_underscore_app_id_self_import_allowed_python(tmp_path):
    _write(tmp_path, "my_app/service/__init__.py", "import apps.my_app.something\n")
    assert check_apps_dir(tmp_path) == []


def test_underscore_app_id_self_import_allowed_kotlin(tmp_path):
    """Must catch: without the [a-z0-9_]+ fix, the regex's [a-z0-9]+ class
    stops at the underscore, captures 'my' instead of 'my_app', and the
    plugin's own import is misreported as a cross-app import into 'my'."""
    _write(
        tmp_path,
        "my_app/ui/src/main/kotlin/A.kt",
        "import com.superin.apps.my_app.Thing\n",
    )
    assert check_apps_dir(tmp_path) == []


def test_underscore_app_id_cross_app_still_caught_kotlin(tmp_path):
    """Must catch: the underscore fix must not become so permissive that a
    genuine cross-app import between two underscored ids stops being
    detected."""
    _write(
        tmp_path,
        "my_app/ui/src/main/kotlin/A.kt",
        "import com.superin.apps.other_app.Thing\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "other_app" in violations[0]


# --- 1b: fully-qualified cross-app references outside import lines --------


def test_kotlin_fully_qualified_reference_without_import_is_caught(tmp_path):
    """Must catch: _kt_violations used to only match '^import com.superin.apps.',
    so a fully-qualified reference with no import line at all defeated it
    completely."""
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        "class A {\n    fun make() = com.superin.apps.other.Thing()\n}\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "com.superin.apps.other" in violations[0]


def test_kotlin_cross_app_mention_in_comment_is_not_a_violation(tmp_path):
    """Must pass: apps/todo/ui/src/main/kotlin/TodoApi.kt (and others) refer
    to other packages inside prose // comments — broadening the reference
    scan to the whole file body must not start flagging those. Comments are
    stripped before the cross-app scan runs."""
    _write(
        tmp_path,
        "todo/ui/src/main/kotlin/TodoApi.kt",
        "package com.superin.apps.todo\n\n"
        "// See com.superin.apps.other.SomeUnrelatedThing for prior art.\n"
        "/* also mentions com.superin.apps.other in a block comment */\n"
        "class TodoApiImpl\n",
    )
    assert check_apps_dir(tmp_path) == []


def test_kotlin_reference_inside_string_literal_not_caught(tmp_path):
    """Deliberate choice (see `_kt_code_text` docstring): a cross-app package
    name spelled out *inside* a Kotlin string literal is treated like a
    comment — excluded from scanning, not flagged. It cannot itself perform
    a static import/link, and this keeps the gate from flagging things like
    log messages or fixture data that merely mention another plugin's
    package name as text."""
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        'val className = "com.superin.apps.other.Thing"\n',
    )
    assert check_apps_dir(tmp_path) == []


def test_kotlin_reflective_cross_app_reference_not_caught(tmp_path):
    """dynamic/reflective references (Class.forName("com.superin.apps.other..."))
    are not statically visible — the string argument is excluded from
    scanning by the same string-literal rule as the test above. Documented
    non-goal, see module docstring."""
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        'val clazz = Class.forName("com.superin.apps.other.Thing")\n',
    )
    assert check_apps_dir(tmp_path) == []


def test_kotlin_http_url_string_no_longer_swallows_following_code(tmp_path):
    """Regression test for the reviewer-confirmed false negative: the old
    `_LINE_COMMENT_PATTERN = re.compile(r"//[^\\n]*")` stripper had no notion
    of string literals, so the `//` inside an `http://` string deleted
    everything to end-of-line — including a genuine cross-app reference
    sitting right after it on the same line. A real Kotlin tokeniser
    (pygments' KotlinLexer) must still see the code after the string."""
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        'val x = "http://example.com" + com.superin.apps.other.Thing()\n',
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "com.superin.apps.other" in violations[0]


def test_kotlin_https_url_string_no_longer_swallows_following_code(tmp_path):
    """Same false negative, `https://` variant, and with the reference on
    its own following line rather than the same line — the deleted `//`
    stripper would still have swallowed to end of the first line only, so
    this variant already passed under the old code; kept as a companion
    case pinning the fixed behaviour."""
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        'val x = "https://example.com"\ncom.superin.apps.other.Thing()\n',
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "com.superin.apps.other" in violations[0]


def test_kotlin_own_package_reference_still_passes_after_tokeniser_fix(tmp_path):
    """Guard against overcorrection: the plugin's own fully-qualified
    package reference (in both the `package` declaration and in code) must
    still pass once comment/string exclusion is done via a real tokeniser
    instead of the old regex stripper."""
    _write(
        tmp_path,
        "todo/ui/src/main/kotlin/A.kt",
        "package com.superin.apps.todo\n\nclass A {\n    fun make() = com.superin.apps.todo.Thing()\n}\n",
    )
    assert check_apps_dir(tmp_path) == []


def test_kotlin_raw_triple_quoted_string_reference_not_caught(tmp_path):
    """Pin the implemented behaviour for raw/triple-quoted strings: like a
    regular string literal, a cross-app-looking mention inside a `\"\"\"...\"\"\"`
    raw string is excluded from scanning (same deliberate choice as
    `test_kotlin_reference_inside_string_literal_not_caught`), rather than
    being the "next counterexample" a naive string-stripping regex would
    have missed."""
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        'val doc = """\n    Example: com.superin.apps.other.Thing\n"""\n',
    )
    assert check_apps_dir(tmp_path) == []


# --- 1e: plugins must not construct their own Ktor HttpClient -------------


def test_http_client_construction_in_main_is_caught(tmp_path):
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        "import io.ktor.client.HttpClient\n\nval client = HttpClient()\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "HttpClient" in violations[0]


def test_fully_qualified_http_client_construction_in_main_is_caught(tmp_path):
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        "val client = io.ktor.client.HttpClient(OkHttp)\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "HttpClient" in violations[0]


def test_http_client_construction_in_test_sources_is_allowed(tmp_path):
    """Must pass: a plugin's own test sources legitimately build a
    MockEngine-backed HttpClient today (see apps/todo/ui/src/test's
    TodoViewModelTest.kt) — the rule is scoped to src/main so tests keep
    passing."""
    _write(
        tmp_path,
        "good/ui/src/test/kotlin/ATest.kt",
        "import io.ktor.client.HttpClient\nimport io.ktor.client.engine.mock.MockEngine\n\n"
        "private fun client() = HttpClient(MockEngine) {}\n",
    )
    assert check_apps_dir(tmp_path) == []


def test_http_client_as_constructor_parameter_type_is_allowed(tmp_path):
    """Must pass: referencing the HttpClient *type* (no construction call)
    — the real pattern used by apps/todo/ui's TodoApiImpl, which takes an
    already-built platform client as a constructor parameter — must not be
    flagged. Only a construction call (HttpClient(...)) is forbidden."""
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        "import io.ktor.client.HttpClient\n\nclass A internal constructor(private val client: HttpClient)\n",
    )
    assert check_apps_dir(tmp_path) == []


def test_http_client_mentioned_only_in_comment_is_allowed(tmp_path):
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        "// never call HttpClient() directly here\nclass A\n",
    )
    assert check_apps_dir(tmp_path) == []


# --- 1a: non-plugin build files must not depend on a specific plugin ------


def test_platform_sdk_build_file_cross_app_dependency_is_caught(tmp_path):
    """Must catch: this is the worst place for the hole the review flagged —
    platform/android/sdk/build.gradle.kts uses `api(...)`, so a single
    api(project(":apps-notes-ui")) there would put one plugin's classes on
    *every* plugin's compile classpath, with both existing rules (_kt_violations
    and the old build-logic-only check) green."""
    _write(
        tmp_path,
        "platform/android/sdk/build.gradle.kts",
        'dependencies { api(project(":apps-notes-ui")) }\n',
    )
    violations = check_non_plugin_build_files(tmp_path)
    assert len(violations) == 1
    assert "sdk" in violations[0]


def test_build_logic_cross_app_dependency_is_caught(tmp_path):
    """If a convention plugin under build-logic/ referenced a specific
    plugin's module (project(":apps-<id>-ui")), that dependency would be
    invisible to _kt_violations, which only reads a plugin's own
    build.gradle.kts."""
    _write(
        tmp_path,
        "build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts",
        'dependencies { add("implementation", project(":apps-other-ui")) }\n',
    )
    violations = check_non_plugin_build_files(tmp_path)
    assert len(violations) == 1
    assert "superin.plugin-ui.gradle.kts" in violations[0]


def test_build_logic_clean_passes(tmp_path):
    """build-logic's own build files may reference project(":platform-sdk")
    (the shared dependency the convention plugin centralizes) without being
    flagged — only a reference to a specific plugin's own module is a
    violation."""
    _write(
        tmp_path,
        "build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts",
        'dependencies { add("implementation", project(":platform-sdk")) }\n',
    )
    assert check_non_plugin_build_files(tmp_path) == []


def test_app_module_real_interpolated_loop_passes(tmp_path):
    """Must pass: `:app` legitimately depends on every plugin, via
    project(":apps-${dir.name}-ui") inside a for-each loop — not a
    project(":apps-<literal id>") string. The interpolated expression's
    literal prefix (":apps-", before the "${") textually matches
    _APPS_MODULE_DEP_PATTERN just as well as a hardcoded dependency would
    (the check works on raw source text, not evaluated Kotlin), so
    app/build.gradle.kts is exempted explicitly rather than relying on the
    pattern happening to miss it. This test proves the real file's actual
    loop construct still results in a clean run."""
    _write(
        tmp_path,
        "app/build.gradle.kts",
        "dependencies {\n"
        '    implementation(project(":platform-sdk"))\n'
        '    rootDir.resolve("apps").listFiles()?.sortedBy { it.name }?.forEach { dir ->\n'
        '        if (dir.resolve("ui/build.gradle.kts").exists()) {\n'
        '            add("implementation", project(":apps-${dir.name}-ui"))\n'
        "        }\n"
        "    }\n"
        "}\n",
    )
    assert check_non_plugin_build_files(tmp_path) == []


def test_app_module_hardcoded_cross_plugin_dependency_still_caught(tmp_path):
    """Must catch: the app/build.gradle.kts exemption must not become a
    blanket pass for that file — a hardcoded, non-loop dependency on one
    plugin's module must still be flagged everywhere else app/ might put
    such a line. Exercised against a *different* file under app/ (a
    hypothetical extra build script) so the exemption (which names exactly
    app/build.gradle.kts) doesn't swallow it."""
    _write(
        tmp_path,
        "app/extra.gradle.kts",
        'dependencies { implementation(project(":apps-notes-ui")) }\n',
    )
    violations = check_non_plugin_build_files(tmp_path)
    assert len(violations) == 1
    assert "extra.gradle.kts" in violations[0]


def test_non_plugin_build_files_missing_dirs_is_clean(tmp_path):
    """No build-logic/, platform/, or app/ directory at all must not be
    treated as a violation (mirrors discover_apps's guard for a missing
    apps/ directory)."""
    assert check_non_plugin_build_files(tmp_path) == []


# --- A plugin must query its collections through ctx.repo() ---------------


def test_raw_document_query_in_plugin_is_caught(tmp_path):
    _write(
        tmp_path,
        "todo/service/api.py",
        "from .models import TodoTask\n"
        "async def f(ctx):\n"
        "    return await TodoTask.find(TodoTask.user_id == ctx.user_id).to_list()\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "ctx.repo(TodoTask)" in violations[0]


def test_scoped_repo_query_passes(tmp_path):
    # The sanctioned form must not be flagged, or the rule is unusable.
    _write(
        tmp_path,
        "todo/service/api.py",
        "from .models import TodoTask\nasync def f(ctx):\n    return await ctx.repo(TodoTask).find().to_list()\n",
    )
    assert check_apps_dir(tmp_path) == []


def test_query_method_in_a_comment_or_string_is_not_flagged(tmp_path):
    # The rule is AST-based, so a Document query method that appears only in a
    # comment or a string literal is not a real call and must not be flagged.
    _write(
        tmp_path,
        "todo/service/api.py",
        "from .models import TodoTask\n"
        "# historically this did TodoTask.find(...) directly\n"
        'EXAMPLE = "call TodoTask.get(x) to fetch"\n'
        "async def f(ctx):\n"
        "    return await ctx.repo(TodoTask).find().to_list()\n",
    )
    assert check_apps_dir(tmp_path) == []


@pytest.mark.skip(
    reason="a Groovy build.gradle (non-.kts) is not scanned at all — this "
    "repo has none today; documented non-goal, see module docstring"
)
def test_groovy_build_file_not_scanned(): ...


def test_plugin_tests_may_import_the_platform_but_not_another_plugin(tmp_path):
    # apps/*/tests is scanned with service=False: a plugin's tests build a real
    # app to test against, so `server.main` is legitimate there while it would be
    # a violation in `service/`. Cross-app isolation is not relaxed.
    _write(tmp_path, "good/tests/test_it.py", "from server.main import create_app\n")
    _write(tmp_path, "bad/tests/test_it.py", "import superin_apps.other.service\n")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "import chéo app 'superin_apps.other.service'" in violations[0]


def test_a_plugin_test_querying_a_document_directly_is_allowed(tmp_path):
    # The ctx.repo rule guards production data access. A test asserting on
    # stored state is not a forgotten user_id filter, and flagging it would
    # push plugin authors into not asserting on their own persistence.
    _write(tmp_path, "good/tests/test_it.py", "async def t():\n    await Task.find_one()\n")
    assert check_apps_dir(tmp_path) == []


STRINGS = '<resources><string name="good_thing_missing">Gone.</string></resources>'


def test_prefixed_error_code_with_its_string_passes(tmp_path):
    _write(tmp_path, "good/service/api.py", 'raise AppError("good_thing_missing", status_code=404)')
    _write(tmp_path, "good/ui/src/main/res/values/strings.xml", STRINGS)
    assert check_apps_dir(tmp_path) == []


def test_error_code_without_the_app_prefix_is_flagged(tmp_path):
    # The exact leak this rule exists for: Todo raised `task_not_found` and the
    # platform SDK grew an arm for it.
    _write(tmp_path, "good/service/api.py", 'raise AppError("thing_missing", status_code=404)')
    _write(tmp_path, "good/ui/src/main/res/values/strings.xml", STRINGS)
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "good_" in violations[0]


def test_error_code_without_a_string_resource_is_flagged(tmp_path):
    _write(tmp_path, "good/service/api.py", 'raise AppError("good_other", status_code=404)')
    _write(tmp_path, "good/ui/src/main/res/values/strings.xml", STRINGS)
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "strings.xml" in violations[0]


def test_error_code_rule_is_prefix_only_for_a_plugin_without_a_ui(tmp_path):
    # A backend-only plugin has no strings.xml to check against; the prefix rule
    # still holds because it is what keeps the code out of the platform's set.
    _write(tmp_path, "good/service/api.py", 'raise AppError("good_thing", status_code=404)')
    assert check_apps_dir(tmp_path) == []
    _write(tmp_path, "bad/service/api.py", 'raise AppError("thing", status_code=404)')
    assert len(check_apps_dir(tmp_path)) == 1


SERVICE_REL = "ui/src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry"
ROBOLECTRIC_REL = "ui/src/test/resources/robolectric.properties"


def _write_entry(base, app_id: str, *, declared: str | None = None, fqn: str | None = None) -> None:
    """A plugin ui module that registers itself the way Todo does.

    Including the Robolectric pin, which every plugin ui module carries and
    `_robolectric_pin_violations` requires: without it here, every test built on this
    helper would report a violation about a file none of them are about.
    """
    _write(base, f"{app_id}/{ROBOLECTRIC_REL}", "sdk=36" + chr(10))
    if declared is not None:
        _write(
            base,
            f"{app_id}/ui/src/main/kotlin/Entry.kt",
            f'class Entry : AppEntry {{ override val appId = "{declared}" }}' + chr(10),
        )
    if fqn is not None:
        _write(base, f"{app_id}/{SERVICE_REL}", fqn + chr(10))


def test_a_correctly_registered_entry_passes(tmp_path):
    _write_entry(tmp_path, "good", declared="good", fqn="com.superin.apps.good.Entry")
    assert check_apps_dir(tmp_path) == []


def test_an_app_id_that_disagrees_with_the_directory_is_flagged(tmp_path):
    # The backend serves the manifest under the directory name; the client
    # registers its route under appId. Disagreeing means the two never meet.
    _write_entry(tmp_path, "good", declared="notes", fqn="com.superin.apps.good.Entry")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "appId" in violations[0]


def test_a_missing_service_file_is_flagged(tmp_path):
    # ServiceLoader finds nothing, so the plugin is simply absent from the
    # build with no error anywhere.
    _write_entry(tmp_path, "good", declared="good")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "META-INF/services" in violations[0]


def test_a_service_file_naming_another_package_is_flagged(tmp_path):
    _write_entry(tmp_path, "good", declared="good", fqn="com.superin.apps.other.Entry")
    # The service file is not a .kt, so the cross-app source scan never sees it —
    # this rule is the only thing that does.
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "com.superin.apps.good" in violations[0]


def test_a_service_file_with_no_kotlin_entry_behind_it_is_flagged(tmp_path):
    _write_entry(tmp_path, "good", fqn="com.superin.apps.good.Entry")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "implement AppEntry" in violations[0]


def test_a_ui_module_that_implements_appentry_without_declaring_an_id_still_needs_the_file(tmp_path):
    # The `: AppEntry` half of the scoping: this module clearly means to be a
    # plugin even though the regex finds no appId literal to compare.
    _write(tmp_path, "good/ui/src/main/kotlin/E.kt", "class E : AppEntry" + chr(10))
    # The pin is present so the single violation below is the missing service file,
    # which is what this test is about.
    _write(tmp_path, f"good/{ROBOLECTRIC_REL}", "sdk=36" + chr(10))
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "META-INF/services" in violations[0]


def test_a_ui_module_with_unrelated_kotlin_is_not_treated_as_a_plugin(tmp_path):
    # Scaffolding, not a broken plugin: nothing here implements AppEntry.
    _write(tmp_path, "good/ui/src/main/kotlin/Util.kt", "fun helper() = 1" + chr(10))
    assert check_apps_dir(tmp_path) == []


def test_a_plugin_ui_module_without_the_robolectric_pin_is_flagged(tmp_path):
    # Without it, Robolectric resolves an android-all artifact for targetSdk 37 that
    # does not exist, so the module's first Compose test fails on dependency
    # resolution -- an error a long way from its cause.
    _write(tmp_path, "good/ui/src/main/kotlin/E.kt", "class E : AppEntry" + chr(10))
    _write(tmp_path, f"good/{SERVICE_REL}", "com.superin.apps.good.E" + chr(10))
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "robolectric.properties" in violations[0]


def test_a_plugin_ui_module_with_the_robolectric_pin_is_not_flagged(tmp_path):
    # Same fixture, one file added. Presence only: what the file has to say is
    # visible in the generator's template and in the three modules that ship it.
    _write(tmp_path, "good/ui/src/main/kotlin/E.kt", "class E : AppEntry" + chr(10))
    _write(tmp_path, f"good/{SERVICE_REL}", "com.superin.apps.good.E" + chr(10))
    _write(tmp_path, f"good/{ROBOLECTRIC_REL}", "sdk=36" + chr(10))
    assert check_apps_dir(tmp_path) == []


def test_a_ui_module_declaring_an_app_id_without_the_supertype_needs_the_pin_too(tmp_path):
    # The appId half of _implements_entry. Both rules scope on that one predicate, so a
    # module it recognises owes both of a plugin's two files -- scoping the pin on the
    # `: AppEntry` supertype alone would have let this module off with only the services
    # file, which is the mismatch the shared predicate exists to prevent.
    _write(tmp_path, "good/ui/src/main/kotlin/E.kt", 'class E { override val appId = "good" }' + chr(10))
    _write(tmp_path, f"good/{SERVICE_REL}", "com.superin.apps.good.E" + chr(10))
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "robolectric.properties" in violations[0]


def test_an_empty_service_file_is_flagged(tmp_path):
    _write_entry(tmp_path, "good", declared="good")
    _write(tmp_path, f"good/{SERVICE_REL}", chr(10))
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1 and "rỗng" in violations[0]


# --- web/src: plugins and platform ----------------------------------------


def _web(tmp_path, rel: str, content: str) -> list[str]:
    _write(tmp_path, f"web/src/{rel}", content)
    return check_web_sources(tmp_path / "web/src")


def test_web_plugin_importing_platform_generated_and_packages_passes(tmp_path):
    src = (
        'import { x } from "@/platform/a";\nimport g from "@/generated/b";\n'
        'import React from "react";\nimport "./local";\nimport y from "@/apps/todo/y";\n'
    )
    assert _web(tmp_path, "apps/todo/x.ts", src) == []


def test_web_plugin_importing_shell_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/todo/x.ts", 'import { s } from "@/shell/s";\n')) == 1


def test_web_plugin_importing_app_route_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/todo/z.tsx", 'import p from "@/app/page";\n')) == 1


def test_web_plugin_relative_escape_into_shell_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/todo/ui/x.ts", 'import s from "../../../shell/s";\n')) == 1


def test_web_plugin_importing_another_plugin_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/todo/x.ts", 'import o from "@/apps/notes/o";\n')) == 1


def test_web_plugin_prefix_collision_is_cross_app(tmp_path):
    assert len(_web(tmp_path, "apps/todo/x.ts", 'import o from "@/apps/todo2/x";\n')) == 1


def test_web_plugin_own_folder_relative_import_passes(tmp_path):
    src = 'import a from "../model";\nimport b from "../../../platform/p";\n'
    assert _web(tmp_path, "apps/todo/ui/y.ts", src) == []


def test_web_import_mention_in_comment_is_not_a_violation(tmp_path):
    # only the real import after the URL string is caught: `//` in a string starts no comment
    src = (
        '// import s from "@/shell/s";\n/* import "@/apps/other/x" */\n'
        'const u = "http://x.test";\nimport s from "@/shell/s";\n'
    )
    assert len(_web(tmp_path, "apps/todo/x.ts", src)) == 1


def test_web_dynamic_import_and_reexport_are_checked(tmp_path):
    src = 'const m = await import("@/shell/s");\nexport { a } from "@/apps/other/a";\nconst r = require("@/shell/r");\n'
    assert len(_web(tmp_path, "apps/todo/x.ts", src)) == 3


def test_web_platform_importing_shell_or_apps_is_caught(tmp_path):
    _write(tmp_path, "web/src/platform/a.ts", 'import s from "@/shell/s";\n')
    _write(tmp_path, "web/src/platform/b.ts", 'import s from "@/apps/todo/x";\n')
    _write(tmp_path, "web/src/platform/sub/c.ts", 'import s from "../../shell/s";\n')
    _write(tmp_path, "web/src/platform/d.ts", 'import ok from "./a";\nimport g from "@/generated/g";\n')
    assert len(check_web_sources(tmp_path / "web/src")) == 3


def test_web_missing_dirs_are_clean(tmp_path):
    assert check_web_sources(tmp_path / "web/src") == []


def test_web_plugin_relative_escape_into_another_plugin_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/todo/ui/x.ts", 'import o from "../../notes/o";\n')) == 1


def test_web_type_only_multiline_and_star_forms_are_checked(tmp_path):
    src = (
        'import type { A } from "@/shell/a";\n'
        'import {\n  b,\n  c,\n} from\n  "@/shell/b";\n'
        'export * from "@/shell/c";\n'
    )
    assert len(_web(tmp_path, "apps/todo/x.ts", src)) == 3


def test_web_registry_importing_plugins_and_platform_passes(tmp_path):
    src = (
        'import { todoEntry } from "@/apps/todo/TodoAppEntry";\nimport type { AppEntry } from "@/platform/AppEntry";\n'
        'import en from "@/generated/strings/en.json";\n'
        'import { readFileSync } from "node:fs";\nimport { PLUGINS } from "./registry";\n'
    )
    assert _web(tmp_path, "apps/registry.test.ts", src) == []


def test_web_registry_importing_shell_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/registry.ts", 'import { BUNDLED } from "@/shell/bundled";\n')) == 1


def test_web_stray_file_directly_under_apps_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/helpers.ts", "export const x = 1;\n")) == 1
