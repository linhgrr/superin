"""Lint luật cô lập plugin. Exit 1 nếu có vi phạm.

WHAT THIS GATE DOES NOT CATCH (accepted boundaries for an accident-catching
gate, not something a future change here is expected to close):

- Dynamic imports. `importlib.import_module("server.store")` or
  `importlib.import_module(f"apps.{other_id}.service")` never appears as a
  static `ast.Import`/`ast.ImportFrom` node, so `_py_violations` cannot see
  it. Likewise a Kotlin equivalent built via reflection (`Class.forName(...)`)
  is invisible to the Kotlin checks below (a genuine class name spelled out
  inside a string literal is deliberately not scanned at all — see
  `_kt_code_text`).
- References hidden behind string concatenation or a local alias/typealias,
  e.g. building a package path piece by piece, or
  `typealias Other = com.superin.apps.other.Thing` used bare afterwards.
- Non-`.kts` Gradle build files (this repo has none today, but a Groovy
  `build.gradle` would not be scanned by the checks below, which only walk
  `*.kts`).
- Anything not expressed in source text at all — e.g. a cross-plugin
  dependency introduced purely through a runtime classpath/service-loader
  trick rather than an `import`/`project(...)` declaration.
- Web (`check_web_sources`): a dynamic specifier (`import(someVar)`,
  `require(`${x}`)`), and anything that changes what a path means without
  appearing in the specifier text -- a tsconfig `paths` alias other than
  `@/*`, a symlink, a bundler alias. Only literal specifiers are resolved.
  A template-literal specifier (`import(`@/shell/x`)`) is not read either.
- Web file types: only `*.ts` and `*.tsx` are scanned; `.js`, `.jsx`, `.mts`
  and `.cts` are not. Files directly under `web/src/apps/` are limited to
  `registry.ts` and `registry.test.ts` by name, and those two may import
  `@/apps/**`, `@/platform/**`, `@/generated/**` and packages.
- Web false positives: specifier-looking text inside a string literal
  (`"import x from '@/shell/s'"`) is read as an import.

This is a best-effort static gate against accidental coupling, not a
sandbox. It is meant to catch the mistakes a plugin author makes by not
noticing they've reached outside their folder — not a determined attempt to
bypass isolation.
"""

import ast
import posixpath
import re
import sys
from pathlib import Path

from pygments.lexers.jvm import KotlinLexer
from pygments.token import Comment, String

ALLOWED_SERVER_PREFIX = "server.sdk"

# A plugin must reach its own collections only through `ctx.repo(Model)`
# (server/sdk/context.py's ScopedRepo), which always filters by user_id — a
# direct `SomeDocument.find(...)`/`.get(...)` call is a forgotten filter away
# from a cross-user data leak. Detected on the AST (not raw source text) so a
# mention inside a comment or string literal is never a real ast.Call node
# and is never flagged — matching the Kotlin checks' use of a real tokeniser
# for the same reason (see _kt_code_text above). `aggregate` and friends are
# out of scope: this is a best-effort accident-catching lint, not a sandbox.
_BANNED_QUERY_METHODS = {"find", "find_one", "find_all", "get"}


def _py_violations(app_id: str, py_dir: Path, *, service: bool = True) -> list[str]:
    """Scan a plugin's Python for isolation violations.

    `service=False` for `apps/*/tests`: a plugin's own tests must still never
    reach into another plugin, but they legitimately import the platform to
    build an app under test and may assert on stored documents directly, so the
    server-import and `ctx.repo` rules are service-code rules only.
    """
    out: list[str] = []
    for py in py_dir.rglob("*.py"):
        tree = ast.parse(py.read_text(encoding="utf-8"))
        for node in ast.walk(tree):
            names: list[str] = []
            if isinstance(node, ast.Import):
                names = [a.name for a in node.names]
            elif isinstance(node, ast.ImportFrom) and node.level == 0 and node.module:
                names = [node.module]
            for name in names:
                if (
                    service
                    and (name == "server" or name.startswith("server."))
                    and not (name == ALLOWED_SERVER_PREFIX or name.startswith(ALLOWED_SERVER_PREFIX + "."))
                ):
                    out.append(f"{py}: import '{name}' (chỉ được server.sdk)")
                for prefix in ("superin_apps", "apps"):
                    own = f"{prefix}.{app_id}"
                    if name == prefix or (
                        name.startswith(prefix + ".") and not (name == own or name.startswith(own + "."))
                    ):
                        out.append(f"{py}: import chéo app '{name}'")

            if (
                service
                and isinstance(node, ast.Call)
                and isinstance(node.func, ast.Attribute)
                and node.func.attr in _BANNED_QUERY_METHODS
                and isinstance(node.func.value, ast.Name)
                and node.func.value.id[:1].isupper()
            ):
                doc_name = node.func.value.id
                out.append(
                    f"{py}: truy vấn thẳng {doc_name}.{node.func.attr}() — "
                    f"phải đi qua ctx.repo({doc_name}) để luôn scope theo user_id"
                )
    return out


_STRING_NAME_PATTERN = re.compile(r'<string\s+name="([^"]+)"')


def _error_code_violations(app_id: str, service_dir: Path, ui_dir: Path | None) -> list[str]:
    """A plugin's error codes carry its id, and the plugin renders them itself.

    The client SDK maps exactly the platform's codes (server/errors.py's
    PLATFORM_ERROR_CODES) and nothing else, so a plugin code it has never heard
    of would reach the user as a bare "Server error (404)". Two mechanical
    halves close that: the code starts with `<app_id>_`, so it can never be
    mistaken for a platform code or another plugin's; and the plugin's own
    `res/values/strings.xml` has a string of the same name, so the message
    exists in every language the plugin ships (Android lint's FATAL
    MissingTranslation covers `values-vi/`). Whether the plugin's ViewModel
    actually passes that string to `toUserMessage` is left to review: the
    failure is a visible wrong message, not a silent one.

    Only a literal first argument is checked; a code built at runtime is out
    of scope for an accident-catching lint.
    """
    strings_xml = ui_dir / "src/main/res/values/strings.xml" if ui_dir is not None else None
    names: set[str] | None = None
    if strings_xml is not None and strings_xml.is_file():
        names = set(_STRING_NAME_PATTERN.findall(strings_xml.read_text(encoding="utf-8")))

    out: list[str] = []
    for py in service_dir.rglob("*.py"):
        for node in ast.walk(ast.parse(py.read_text(encoding="utf-8"))):
            if not (isinstance(node, ast.Call) and node.args and isinstance(node.args[0], ast.Constant)):
                continue
            func = node.func
            callee = func.id if isinstance(func, ast.Name) else getattr(func, "attr", None)
            code = node.args[0].value
            if callee != "AppError" or not isinstance(code, str):
                continue
            if not code.startswith(f"{app_id}_"):
                out.append(
                    f"{py}: mã lỗi {code!r} phải bắt đầu bằng '{app_id}_' — "
                    f"SDK chỉ map mã của platform, mã plugin phải tự nhận diện được"
                )
            elif names is not None and code not in names:
                out.append(
                    f'{py}: mã lỗi {code!r} chưa có <string name="{code}"> trong {strings_xml} — '
                    f"plugin tự render mã của nó, nên phải ship chuỗi cho nó"
                )
    return out


_PROJECT_DEP_PATTERN = re.compile(r'project\(\s*":')

# App ids are directory names, which may contain digits and underscores
# (e.g. "my_app") — the character class must allow '_' or a plugin's own
# reference to itself (com.superin.apps.my_app...) is misread as a
# cross-app reference to "my" (see 1c).
_CROSS_APP_REF_PATTERN = re.compile(r"\bcom\.superin\.apps\.([a-z0-9_]+)")

# A plugin must reach the network only through the platform-provided HTTP
# client (which sets X-Device-Id, expectSuccess, base URL, etc.) — never by
# constructing its own. Matches both a bare `HttpClient(` (after an import)
# and the fully-qualified `io.ktor.client.HttpClient(` construction.
_HTTP_CLIENT_PATTERN = re.compile(r"(?:\bHttpClient|\bio\.ktor\.client\.HttpClient)\s*\(")

_KOTLIN_LEXER = KotlinLexer()


def _kt_code_text(source: str) -> str:
    """Return `source` with every comment token and every string-literal
    token (double-quoted, raw/triple-quoted, and their escape sequences)
    replaced by a single space, using a real Kotlin tokeniser (pygments'
    `KotlinLexer`) rather than a hand-rolled regex.

    This exists so that `//`/`/* */` mentioned in prose documentation, and
    text that merely looks like a package reference inside a string literal
    (e.g. logging a class name, or a URL containing `//`), don't trip
    cross-app / http-client detection below — while a *genuine* `//` inside
    a string literal (e.g. `"http://example.com"`) no longer swallows real
    code that follows it on the same line the way a text-level `//...`
    regex would. A regex-based stripper cannot tell "`//` that starts a
    comment" from "`//` that happens to sit inside a string", which is
    exactly the false negative this function replaces.

    Deliberate choice: a cross-app reference spelled out *inside* a string
    literal (e.g. `"com.superin.apps.other.Thing"` passed to
    `Class.forName`) is treated the same as a comment — excluded from
    scanning, not flagged. It cannot itself perform a static import/link,
    and reflective construction from a string is already a documented
    non-goal (see module docstring); flagging arbitrary string contents
    would also make the gate flag things like log messages or test fixture
    data that merely mention another plugin's package name as text, with no
    coupling at all.

    Removed comment/string tokens are replaced by a single space rather
    than deleted outright — deleting them could silently splice the token
    before a comment/string into the token after it (e.g. `x/* c */com....`
    becoming the single identifier `xcom....`), which would defeat the
    `\\b` word-boundary anchor in `_CROSS_APP_REF_PATTERN` and reintroduce a
    false negative of the same shape as the one this function fixes.
    """
    parts: list[str] = []
    for tok_type, value in _KOTLIN_LEXER.get_tokens(source):
        if tok_type in Comment or tok_type in String:
            parts.append(" ")
        else:
            parts.append(value)
    return "".join(parts)


_APP_ID_PATTERN = re.compile(r'\boverride\s+val\s+appId\s*(?::\s*String\s*)?=\s*"([^"]*)"')
_SERVICE_FILE = "META-INF/services/com.superin.platform.sdk.AppEntry"
_IMPLEMENTS_ENTRY_PATTERN = re.compile(r":\s*AppEntry\b")


def _implements_entry(ui_dir: Path) -> bool:
    """Does this ui module mean to be a plugin?

    Either half is enough: an `appId` literal, or an `: AppEntry` supertype. Two rules
    scope themselves on this question -- `_entry_violations` and
    `_robolectric_pin_violations` -- and they have to answer it the same way, or a module
    ends up required to ship one of the two files a plugin needs and not the other. One
    predicate rather than two spellings is what stops that drifting apart.

    `appId` is read from the raw source and the supertype from `_kt_code_text`, for the
    reasons `_entry_violations` documents: the appId value *is* a string literal, while
    an `: AppEntry` inside a comment or a string literal is not a declaration.
    """
    for kt in ui_dir.rglob("*.kt"):
        source = kt.read_text(encoding="utf-8")
        if _APP_ID_PATTERN.search(source) or _IMPLEMENTS_ENTRY_PATTERN.search(_kt_code_text(source)):
            return True
    return False


def _entry_violations(app_id: str, ui_dir: Path) -> list[str]:
    """A plugin UI that implements AppEntry must actually be registerable.

    `AppRegistry.load()` is a `ServiceLoader` over the classpath, so a plugin
    whose service file is missing or names the wrong class simply is not there:
    the Store row loses its description and its Install button, the Apps row
    stops being tappable (`routeForApp` returns null), and nothing raises. An
    `appId` that disagrees with the directory name is worse than absent -- the
    backend serves the manifest under one id and the client registers a route
    under another, so the two halves of the same plugin never meet.

    Scoped to a module that implements AppEntry, so an empty or partial `ui/`
    is not treated as a broken plugin. The remaining hole is a `ui/` with
    Kotlin but no AppEntry at all, deliberately left ungated: the whole plugin
    is then missing from Store and Apps, which is the most visible failure
    possible -- a gate is worth spending on what is invisible instead.

    `appId` is read from the raw source, not `_kt_code_text`: the value being
    checked *is* a string literal. A commented-out `override val appId = "..."`
    would therefore be flagged -- the accepted trade for reading the value at
    all, and a shape nobody writes by accident.
    """
    declared = sorted(
        (kt, m.group(1))
        for kt in ui_dir.rglob("*.kt")
        for m in _APP_ID_PATTERN.finditer(kt.read_text(encoding="utf-8"))
    )
    # bool(declared) is _implements_entry's appId half, already computed just above, so
    # the call only runs -- and only re-reads the files -- for the supertype half.
    implements = bool(declared) or _implements_entry(ui_dir)

    out: list[str] = []
    for kt, value in declared:
        if value != app_id:
            out.append(
                f"{kt}: appId {value!r} != tên thư mục {app_id!r} — "
                f"backend serve manifest theo tên thư mục, client đăng ký route theo appId"
            )

    service_file = ui_dir / "src/main/resources" / _SERVICE_FILE
    if not service_file.is_file():
        if implements:
            out.append(
                f"{ui_dir}: thiếu {_SERVICE_FILE} — ServiceLoader không thấy plugin, "
                f"app biến mất khỏi Store/Apps mà không có lỗi nào"
            )
        return out

    classes = [line.strip() for line in service_file.read_text(encoding="utf-8").splitlines() if line.strip()]
    if not classes:
        out.append(f"{service_file}: rỗng — phải ghi tên đầy đủ của class implement AppEntry")
    for fqn in classes:
        if not fqn.startswith(f"com.superin.apps.{app_id}."):
            out.append(f"{service_file}: {fqn!r} không nằm trong package com.superin.apps.{app_id}")
        elif not implements:
            out.append(f"{ui_dir}: service file trỏ tới {fqn!r} nhưng không file .kt nào implement AppEntry")
    return out


_ROBOLECTRIC_PROPERTIES = "src/test/resources/robolectric.properties"


def _robolectric_pin_violations(ui_dir: Path) -> list[str]:
    """A plugin UI that implements AppEntry pins Robolectric's SDK, or its first
    Compose test fails somewhere else entirely.

    Robolectric defaults to `targetSdk`, now 37, for which no `android-all` artifact
    exists; the module's first Robolectric test then fails while *resolving that
    dependency*, which reads as a broken build rather than a missing one-line file.
    `:app`, `:platform-sdk` and every plugin ui module carry the same four-line file, and
    `tools/new_app.py` stamps a new plugin's by copying `:app`'s, so the only way to be
    without it is to have written the module by hand.

    Presence only, not contents: the generator copies the canonical file rather than
    re-declaring it, so the four lines are the same four lines by construction, and
    parsing them to confirm `sdk=36` would gate the value rather than the mistake this
    catches.

    Scoped through the same `_implements_entry` predicate `_entry_violations` uses, for
    the same reason: an empty or partial `ui/` is scaffolding, not a broken plugin. The
    shared predicate is the point -- scoping on the supertype alone would have left a
    module that declares an `appId` without a literal `: AppEntry` needing its services
    file but not its pin.
    """
    if not _implements_entry(ui_dir) or (ui_dir / _ROBOLECTRIC_PROPERTIES).is_file():
        return []
    return [
        f"{ui_dir}: thiếu {_ROBOLECTRIC_PROPERTIES} (sdk=36) — "
        f"test Robolectric đầu tiên của module sẽ fail ở bước resolve dependency, "
        f"cách xa nguyên nhân thật"
    ]


def _kt_violations(app_id: str, ui_dir: Path) -> list[str]:
    out: list[str] = []
    for kt in ui_dir.rglob("*.kt"):
        body = _kt_code_text(kt.read_text(encoding="utf-8"))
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
            f'{gradle}: không được khai báo project(":...") — '
            "mọi dependency chung phải nằm trong build-logic convention plugin"
        )
    main_dir = ui_dir / "src" / "main"
    if main_dir.is_dir():
        for kt in main_dir.rglob("*.kt"):
            body = _kt_code_text(kt.read_text(encoding="utf-8"))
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
            ui_dir = app_dir / "ui" if (app_dir / "ui").is_dir() else None
            violations += _error_code_violations(app_dir.name, app_dir / "service", ui_dir)
        if (app_dir / "tests").is_dir():
            violations += _py_violations(app_dir.name, app_dir / "tests", service=False)
        if (app_dir / "ui").is_dir():
            violations += _kt_violations(app_dir.name, app_dir / "ui")
            violations += _entry_violations(app_dir.name, app_dir / "ui")
            violations += _robolectric_pin_violations(app_dir / "ui")
    return violations


# Every way a TS/TSX file names another module, as a literal: `from "x"` (import and
# re-export alike), a bare `import "x"`, `import("x")` and `require("x")`.
_WEB_SPECIFIER_PATTERN = re.compile(r"""\b(?:from\s*|import\s*\(?\s*|require\s*\(\s*)(["'])([^"'\n]+)\1""")
# Comments and strings in one pass, so a `//` inside a string is not a comment.
_WEB_TOKEN_PATTERN = re.compile(
    r"""//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`""", re.S
)


def _web_specifiers(source: str) -> list[str]:
    body = _WEB_TOKEN_PATTERN.sub(lambda m: " " if m.group(0).startswith("/") else m.group(0), source)
    return [m.group(2) for m in _WEB_SPECIFIER_PATTERN.finditer(body)]


def _within(target: str, prefix: str) -> bool:
    return target == prefix or target.startswith(prefix + "/")


# The only files directly under web/src/apps/: the list of plugins this build ships, and its conformance test.
_WEB_REGISTRY_FILES = {"registry.ts", "registry.test.ts"}


def check_web_sources(web_src: Path) -> list[str]:
    """web/src/apps/<id>/ reaches only platform, generated and itself (plus npm
    packages); the registry directly under web/src/apps/ reaches every plugin, platform
    and generated, never the shell; web/src/platform/ reaches neither the shell nor a
    plugin. Paths are compared by component, so `apps/todo` never matches `apps/todo2`."""
    out: list[str] = []
    for area in ("apps", "platform"):
        for src in sorted(p for ext in ("*.ts", "*.tsx") for p in (web_src / area).rglob(ext)):
            rel = src.relative_to(web_src).as_posix()
            parts = rel.split("/")
            registry = area == "apps" and len(parts) == 2
            if registry and parts[1] not in _WEB_REGISTRY_FILES:
                out.append(f"{src}: file nằm thẳng trong web/src/apps — chỉ registry.ts và registry.test.ts được ở đây")
                continue
            own = f"apps/{parts[1]}"
            for spec in _web_specifiers(src.read_text(encoding="utf-8")):
                if spec.startswith("@/"):
                    target = spec[2:]
                elif spec.startswith("."):
                    target = posixpath.normpath(posixpath.join(posixpath.dirname(rel), spec))
                else:
                    continue  # bare package
                if registry:
                    if not any(_within(target, ok) for ok in ("apps", "platform", "generated")):
                        out.append(
                            f"{src}: registry web import '{spec}' — registry chỉ được @/apps, @/platform và @/generated"
                        )
                elif area == "apps":
                    if not any(_within(target, ok) for ok in ("platform", "generated", own)):
                        out.append(
                            f"{src}: plugin web '{parts[1]}' import '{spec}' — "
                            f"chỉ được @/platform, @/generated và thư mục của chính nó"
                        )
                elif any(_within(target, bad) for bad in ("shell", "apps")):
                    out.append(f"{src}: platform web import '{spec}' — platform không được phụ thuộc shell hay plugin")
    return out


def main() -> None:
    # Windows consoles often default to a legacy codepage (e.g. cp1252) that
    # cannot encode all Vietnamese diacritics used in violation messages.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    violations = check_apps_dir(Path("apps"))
    violations += check_non_plugin_build_files(Path("."))
    violations += check_web_sources(Path("web/src"))
    for v in violations:
        print(f"ISOLATION VIOLATION: {v}")
    sys.exit(1 if violations else 0)


if __name__ == "__main__":
    main()
