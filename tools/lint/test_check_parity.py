from pathlib import Path

import pytest

from tools.lint.check_parity import check_parity, read_exceptions


def _write(base: Path, rel: str, content: str) -> Path:
    path = base / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


def test_a_missing_title_fails_unless_excepted_and_a_stale_exception_fails_too(tmp_path):
    _write(
        tmp_path,
        "apps/todo/ui/src/test/kotlin/TodoFilterTest.kt",
        "@Test fun `all keeps every task`() {}\n@Test fun `open keeps the unfinished`() {}\n"
        "@Test fun `done keeps the finished`() {}\n",
    )
    _write(tmp_path, "apps/todo/ui/src/test/kotlin/TodoScreenTest.kt", "@Test fun `unpaired`() {}\n")
    _write(
        tmp_path,
        "web/src/apps/todo/todoLogic.test.ts",
        '// TodoFilterTest.kt\ntest("all keeps every task", () => {});\n'
        "it(\n  'open keeps the unfinished', () => {});\n",
    )
    gap = ("TodoFilterTest.kt", "done keeps the finished")
    assert check_parity(tmp_path, set(), {}) == ["TodoFilterTest.kt: done keeps the finished"]
    assert check_parity(tmp_path, {gap}, {}) == []
    stale = ("TodoFilterTest.kt", "gone")
    assert check_parity(tmp_path, {gap, stale}, {}) == ["stale exception, drop it: TodoFilterTest.kt: gone"]


def test_an_exception_needs_a_reason(tmp_path):
    path = _write(tmp_path, "x.txt", "# comment\n\nA.kt: a title — why\n")
    assert read_exceptions(path) == {("A.kt", "a title")}
    _write(tmp_path, "x.txt", "A.kt: a title\n")
    with pytest.raises(ValueError, match="reason"):
        read_exceptions(path)
