from pathlib import Path

from tools.lint.check_isolation import check_apps_dir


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
    _write(tmp_path, "good/ui/build.gradle.kts", 'implementation(project(":platform-sdk"))\n')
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
