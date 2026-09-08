from pathlib import Path

from tools.lint.check_composable_strings import check_composable_strings


def _write(root: Path, rel: str, body: str) -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(body, encoding="utf-8")


def test_literal_in_text_is_caught(tmp_path):
    _write(tmp_path, "app/src/main/kotlin/S.kt", 'fun a() { Text("Thêm") }\n')
    violations = check_composable_strings(tmp_path)
    assert len(violations) == 1
    assert "Thêm" in violations[0]


def test_string_resource_passes(tmp_path):
    _write(
        tmp_path,
        "app/src/main/kotlin/S.kt",
        "fun a() { Text(stringResource(R.string.action_add)) }\n",
    )
    assert check_composable_strings(tmp_path) == []


def test_a_property_or_variable_passes(tmp_path):
    # Emoji icons and server-provided text arrive as values, not literals.
    _write(tmp_path, "app/src/main/kotlin/S.kt", "fun a() { Text(tab.icon) }\n")
    assert check_composable_strings(tmp_path) == []


def test_raw_string_literal_in_text_is_caught(tmp_path):
    _write(tmp_path, "app/src/main/kotlin/S.kt", 'fun a() { Text("""Xin chào""") }\n')
    assert len(check_composable_strings(tmp_path)) == 1


def test_test_sources_are_out_of_scope(tmp_path):
    # Tests legitimately assert on literal text.
    _write(tmp_path, "app/src/test/kotlin/S.kt", 'fun a() { Text("literal") }\n')
    assert check_composable_strings(tmp_path) == []


def test_shared_test_sources_are_out_of_scope(tmp_path):
    # Compiled into both `test` and `androidTest` (see app/build.gradle.kts) -- a test
    # helper here legitimately asserts on literal text same as the other two.
    _write(tmp_path, "app/src/sharedTest/kotlin/S.kt", 'fun a() { Text("literal") }\n')
    assert check_composable_strings(tmp_path) == []


def test_generated_sources_are_out_of_scope(tmp_path):
    _write(
        tmp_path,
        "apps/todo/ui/src/main/kotlin/generated/S.kt",
        'fun a() { Text("literal") }\n',
    )
    assert check_composable_strings(tmp_path) == []


def test_a_commented_out_example_is_a_known_false_positive(tmp_path):
    # Documented, not fixed: stripping comments properly needs the lexer
    # machinery check_isolation.py carries, and the cost of this false
    # positive is rewording a comment. The escape hatch is the marker below.
    _write(tmp_path, "app/src/main/kotlin/S.kt", '// Text("example")  # noqa: i18n\n')
    assert check_composable_strings(tmp_path) == []


def test_literal_on_the_line_after_text_is_caught(tmp_path):
    # ktlint's 120-column wrap puts most calls in this shape -- the case a
    # per-line scan cannot see.
    _write(
        tmp_path,
        "app/src/main/kotlin/S.kt",
        'fun a() {\n    Text(\n        "Thêm"\n    )\n}\n',
    )
    violations = check_composable_strings(tmp_path)
    assert len(violations) == 1
    assert "S.kt:3:" in violations[0]  # the literal's line, not Text('s (line 2)
    assert "Thêm" in violations[0]


def test_noqa_next_to_text_suppresses_a_wrapped_literal(tmp_path):
    _write(
        tmp_path,
        "app/src/main/kotlin/S.kt",
        'fun a() {\n    Text( // noqa: i18n\n        "Thêm"\n    )\n}\n',
    )
    assert check_composable_strings(tmp_path) == []


def test_noqa_next_to_the_literal_suppresses_a_wrapped_literal(tmp_path):
    _write(
        tmp_path,
        "app/src/main/kotlin/S.kt",
        'fun a() {\n    Text(\n        "Thêm" // noqa: i18n\n    )\n}\n',
    )
    assert check_composable_strings(tmp_path) == []


def test_a_wrapped_string_resource_call_stays_clean(tmp_path):
    _write(
        tmp_path,
        "app/src/main/kotlin/S.kt",
        "fun a() {\n    Text(\n        stringResource(R.string.action_add)\n    )\n}\n",
    )
    assert check_composable_strings(tmp_path) == []
