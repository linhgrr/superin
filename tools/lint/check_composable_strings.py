"""Fail the build on a user-facing string literal written inline in Compose.

Android lint's HardcodedText does NOT cover this: it inspects `android:text`
in layout XML, and this app has no layouts. No standard Kotlin or Compose
linter has an equivalent rule, so this is the one i18n rule the project has
to check itself — the prefix and missing-translation rules are already
`FATAL` in AGP lint and need no code (see AGENTS.md).

Scope is deliberately one pattern: a string literal as the first argument to
`Text(`. In Compose essentially all visible text passes through `Text(`,
including the labels and placeholders that wrap it, so this covers the
realistic regression — someone typing a message inline — without drowning in
route names, map keys and test tags.

Also deliberately a plain regex, not the pygments lexer that
check_isolation.py uses to strip comments first. There the stakes justify it:
a false negative is an undetected architecture violation. Here a false
negative is one untranslated string and a false positive is a reworded
comment, so a commented-out `Text("…")` is a known, documented false
positive with `# noqa: i18n` as the escape hatch.

Scanned as one string per file, not line by line: ktlint's 120-column wrap
puts most `Text(` calls' first argument on the line after `Text(` itself, so
a regex applied one line at a time never sees `Text(` and its literal in the
same match.
"""

import re
import sys
from pathlib import Path

# Text( followed by a string literal — plain or raw. \s* matches the newline
# ktlint wraps in as readily as the space it would leave on one line.
_TEXT_LITERAL = re.compile(r'\bText\(\s*("""|")')
_ALLOW = "noqa: i18n"
_SKIP_PARTS = ("/build/", "/src/test/", "/src/androidTest/", "/src/sharedTest/", "/generated/")


def check_composable_strings(repo_root: Path) -> list[str]:
    violations: list[str] = []
    for kt in sorted(repo_root.rglob("*.kt")):
        if any(part in kt.as_posix() for part in _SKIP_PARTS):
            continue
        text = kt.read_text(encoding="utf-8")
        lines = text.splitlines()
        for match in _TEXT_LITERAL.finditer(text):
            call_lineno = text.count("\n", 0, match.start()) + 1
            literal_lineno = text.count("\n", 0, match.start(1)) + 1
            # The hatch works from either line -- next to `Text(` reads as
            # covering the call, next to the (possibly wrapped) literal reads
            # as covering the string -- both are where an author would
            # naturally reach for it.
            if _ALLOW in lines[call_lineno - 1] or _ALLOW in lines[literal_lineno - 1]:
                continue
            violations.append(
                f"{kt.relative_to(repo_root)}:{literal_lineno}: Text() nhận chuỗi cứng "
                f"— dùng stringResource(R.string.…): {lines[literal_lineno - 1].strip()}"
            )
    return violations


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    repo_root = Path(__file__).resolve().parents[2]
    violations = check_composable_strings(repo_root)
    for violation in violations:
        print(violation)
    if violations:
        print(f"\n{len(violations)} chuỗi cứng trong Compose")
        return 1
    print("check_composable_strings: OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
