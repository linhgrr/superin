from pathlib import Path

from tools.lint.check_isolation import check_apps_dir, check_build_logic_dir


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
    assert check_build_logic_dir(tmp_path / "build-logic") == []


def test_build_logic_cross_app_dependency(tmp_path):
    """If a convention plugin under build-logic/ referenced a specific
    plugin's module (project(":apps-<id>-ui")), that dependency would be
    invisible to _kt_violations, which only reads a plugin's own
    build.gradle.kts. check_build_logic_dir must catch it directly."""
    _write(
        tmp_path,
        "build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts",
        'dependencies { add("implementation", project(":apps-other-ui")) }\n',
    )
    violations = check_build_logic_dir(tmp_path / "build-logic")
    assert len(violations) == 1
    assert "superin.plugin-ui.gradle.kts" in violations[0]


def test_build_logic_missing_dir_is_clean(tmp_path):
    """No build-logic/ directory at all (e.g. before this refactor existed)
    must not be treated as a violation."""
    assert check_build_logic_dir(tmp_path / "does-not-exist") == []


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
