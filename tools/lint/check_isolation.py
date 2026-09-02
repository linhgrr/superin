"""Lint luật cô lập plugin. Exit 1 nếu có vi phạm.

WHAT THIS GATE DOES NOT CATCH (accepted boundaries for an accident-catching
gate, not something a future change here is expected to close):

- Dynamic imports. `importlib.import_module("server.store")` or
  `importlib.import_module(f"apps.{other_id}.service")` never appears as a
  static `ast.Import`/`ast.ImportFrom` node, so `_py_violations` cannot see
  it. Likewise a Kotlin equivalent built via reflection (`Class.forName(...)`)
  is invisible to the regex-based Kotlin checks.
- References hidden behind string concatenation or a local alias/typealias,
  e.g. building a package path piece by piece, or
  `typealias Other = com.superin.apps.other.Thing` used bare afterwards.
- Non-`.kts` Gradle build files (this repo has none today, but a Groovy
  `build.gradle` would not be scanned by the checks below, which only walk
  `*.kts`).
- Anything not expressed in source text at all — e.g. a cross-plugin
  dependency introduced purely through a runtime classpath/service-loader
  trick rather than an `import`/`project(...)` declaration.

This is a best-effort static gate against accidental coupling, not a
sandbox. It is meant to catch the mistakes a plugin author makes by not
noticing they've reached outside their folder — not a determined attempt to
bypass isolation.
"""
import argparse
import ast
import re
import sys
from pathlib import Path

ALLOWED_SERVER_PREFIX = "server.sdk"


def _py_violations(app_id: str, service_dir: Path) -> list[str]:
    out: list[str] = []
    for py in service_dir.rglob("*.py"):
        tree = ast.parse(py.read_text(encoding="utf-8"))
        for node in ast.walk(tree):
            names: list[str] = []
            if isinstance(node, ast.Import):
                names = [a.name for a in node.names]
            elif isinstance(node, ast.ImportFrom) and node.level == 0 and node.module:
                names = [node.module]
            for name in names:
                if (name == "server" or name.startswith("server.")) and not (
                    name == ALLOWED_SERVER_PREFIX
                    or name.startswith(ALLOWED_SERVER_PREFIX + ".")
                ):
                    out.append(f"{py}: import '{name}' (chỉ được server.sdk)")
                for prefix in ("superin_apps", "apps"):
                    own = f"{prefix}.{app_id}"
                    if name == prefix or (
                        name.startswith(prefix + ".")
                        and not (name == own or name.startswith(own + "."))
                    ):
                        out.append(f"{py}: import chéo app '{name}'")
    return out


_PROJECT_DEP_PATTERN = re.compile(r'project\(\s*":')

# App ids are directory names, which may contain digits and underscores
# (e.g. "my_app") — the character class must allow '_' or a plugin's own
# reference to itself (com.superin.apps.my_app...) is misread as a
# cross-app reference to "my" (see 1c).
_CROSS_APP_REF_PATTERN = re.compile(r"\bcom\.superin\.apps\.([a-z0-9_]+)")

_BLOCK_COMMENT_PATTERN = re.compile(r"/\*.*?\*/", re.S)
_LINE_COMMENT_PATTERN = re.compile(r"//[^\n]*")

# A plugin must reach the network only through the platform-provided HTTP
# client (which sets X-Device-Id, expectSuccess, base URL, etc.) — never by
# constructing its own. Matches both a bare `HttpClient(` (after an import)
# and the fully-qualified `io.ktor.client.HttpClient(` construction.
_HTTP_CLIENT_PATTERN = re.compile(r"(?:\bHttpClient|\bio\.ktor\.client\.HttpClient)\s*\(")


def _strip_kt_comments(source: str) -> str:
    """Strip // line comments and /* */ block comments so a mention of
    another app's package (or of HttpClient) inside prose documentation
    doesn't trip cross-app / http-client detection. Best-effort: does not
    attempt to distinguish comment-like sequences that appear inside string
    literals — see module docstring."""
    source = _BLOCK_COMMENT_PATTERN.sub("", source)
    source = _LINE_COMMENT_PATTERN.sub("", source)
    return source


def _kt_violations(app_id: str, ui_dir: Path) -> list[str]:
    out: list[str] = []
    for kt in ui_dir.rglob("*.kt"):
        body = _strip_kt_comments(kt.read_text(encoding="utf-8"))
        # Cross-app reference: search the whole (comment-stripped) file body,
        # not just import lines — a fully-qualified reference with no import
        # line at all (`val x = com.superin.apps.other.Thing()`) is just as
        # much a violation as an `import` statement would be.
        for m in _CROSS_APP_REF_PATTERN.finditer(body):
            if m.group(1) != app_id:
                out.append(f"{kt}: tham chiếu chéo app 'com.superin.apps.{m.group(1)}'")
    gradle = ui_dir / "build.gradle.kts"
    if gradle.is_file() and _PROJECT_DEP_PATTERN.search(gradle.read_text(encoding="utf-8")):
        out.append(
            f"{gradle}: không được khai báo project(\":...\") — "
            "mọi dependency chung phải nằm trong build-logic convention plugin"
        )
    main_dir = ui_dir / "src" / "main"
    if main_dir.is_dir():
        for kt in main_dir.rglob("*.kt"):
            body = _strip_kt_comments(kt.read_text(encoding="utf-8"))
            if _HTTP_CLIENT_PATTERN.search(body):
                out.append(
                    f"{kt}: không được tự khởi tạo HttpClient — "
                    "phải dùng platform-provided HTTP client (X-Device-Id, "
                    "expectSuccess, base URL đều thiếu nếu tự tạo)"
                )
    return out


_APPS_MODULE_DEP_PATTERN = re.compile(r'project\(\s*":apps-')

# Non-plugin build files that a cross-plugin dependency could hide inside —
# invisible to _kt_violations, which only ever reads a plugin's own
# build.gradle.kts. platform/android/sdk/build.gradle.kts is the worst of
# these: that module uses `api(...)`, so a single
# `api(project(":apps-notes-ui"))` there would put one plugin's classes on
# *every* plugin's compile classpath with both existing rules green.
_NON_PLUGIN_BUILD_DIRS = ("build-logic", "platform", "app")

# app/build.gradle.kts legitimately depends on *every* plugin ui module, via
# `project(":apps-${dir.name}-ui")` inside a Kotlin for-each loop over
# apps/ subdirectories — not a hardcoded reference to one plugin. It is
# exempted explicitly rather than relying on the loop "just not matching":
# the interpolated expression's literal prefix (`":apps-`, before the `${`)
# textually matches _APPS_MODULE_DEP_PATTERN just as well as a hardcoded
# `project(":apps-notes-ui")` would, since the check works on raw source
# text and knows nothing about Kotlin string interpolation.
_EXEMPT_BUILD_FILES = {"app/build.gradle.kts"}


def check_non_plugin_build_files(repo_root: Path) -> list[str]:
    """Non-plugin build files (build-logic/, platform/, app/) must never
    reference a specific plugin's module directly. See _APPS_MODULE_DEP_PATTERN
    and _NON_PLUGIN_BUILD_DIRS above for why."""
    out: list[str] = []
    for rel_dir in _NON_PLUGIN_BUILD_DIRS:
        d = repo_root / rel_dir
        if not d.is_dir():
            continue
        for src in sorted(d.rglob("*.kts")):
            rel = src.relative_to(repo_root).as_posix()
            if rel in _EXEMPT_BUILD_FILES:
                continue
            if _APPS_MODULE_DEP_PATTERN.search(src.read_text(encoding="utf-8")):
                out.append(f"{src}: build ngoài apps/ không được depend chéo module app con")
    return out


def check_apps_dir(apps_dir: Path) -> list[str]:
    violations: list[str] = []
    if not apps_dir.is_dir():
        return violations
    for app_dir in sorted(p for p in apps_dir.iterdir() if p.is_dir()):
        if (app_dir / "service").is_dir():
            violations += _py_violations(app_dir.name, app_dir / "service")
        if (app_dir / "ui").is_dir():
            violations += _kt_violations(app_dir.name, app_dir / "ui")
    return violations


def main() -> None:
    # Windows consoles often default to a legacy codepage (e.g. cp1252) that
    # cannot encode all Vietnamese diacritics used in violation messages.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--apps-dir", default="apps")
    parser.add_argument("--repo-root", default=".")
    args = parser.parse_args()
    repo_root = Path(args.repo_root)
    violations = check_apps_dir(Path(args.apps_dir))
    violations += check_non_plugin_build_files(repo_root)
    for v in violations:
        print(f"ISOLATION VIOLATION: {v}")
    sys.exit(1 if violations else 0)


if __name__ == "__main__":
    main()
