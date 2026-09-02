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
