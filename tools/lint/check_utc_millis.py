"""Require response DTO datetimes to normalize through ``UtcMillis``."""

import ast
import sys
from pathlib import Path


def _qualified_name(node: ast.expr) -> str | None:
    if isinstance(node, ast.Name):
        return node.id
    if isinstance(node, ast.Attribute):
        prefix = _qualified_name(node.value)
        if prefix is not None:
            return f"{prefix}.{node.attr}"
    return None


def _is_datetime(node: ast.expr) -> bool:
    return _qualified_name(node) in {"datetime", "datetime.datetime"}


def _is_none(node: ast.expr) -> bool:
    return isinstance(node, ast.Constant) and node.value is None


def _union_members(node: ast.expr) -> list[ast.expr]:
    if isinstance(node, ast.BinOp) and isinstance(node.op, ast.BitOr):
        return _union_members(node.left) + _union_members(node.right)
    return [node]


def _is_bare_datetime(annotation: ast.expr) -> bool:
    if _is_datetime(annotation):
        return True

    if isinstance(annotation, ast.Subscript):
        wrapper = _qualified_name(annotation.value)
        if wrapper in {"Optional", "typing.Optional"}:
            return _is_datetime(annotation.slice)
        if wrapper in {"Union", "typing.Union"}:
            members = annotation.slice.elts if isinstance(annotation.slice, ast.Tuple) else [annotation.slice]
            return any(_is_datetime(member) for member in members) and all(
                _is_datetime(member) or _is_none(member) for member in members
            )

    members = _union_members(annotation)
    return (
        len(members) > 1
        and any(_is_datetime(member) for member in members)
        and all(_is_datetime(member) or _is_none(member) for member in members)
    )


def check_utc_millis(repo_root: Path) -> list[str]:
    """Return bare-datetime fields declared by ``*Out`` response DTOs."""
    violations: list[str] = []
    for source_root in (repo_root / "server", repo_root / "apps"):
        if not source_root.is_dir():
            continue
        for py in sorted(source_root.rglob("*.py")):
            tree = ast.parse(py.read_text(encoding="utf-8"))
            for model in (node for node in ast.walk(tree) if isinstance(node, ast.ClassDef)):
                if not model.name.endswith("Out"):
                    continue
                for field in model.body:
                    if (
                        isinstance(field, ast.AnnAssign)
                        and isinstance(field.target, ast.Name)
                        and _is_bare_datetime(field.annotation)
                    ):
                        violations.append(
                            f"{py}:{field.lineno}: {model.name}.{field.target.id} uses bare datetime; use UtcMillis"
                        )
    return violations


def main() -> None:
    violations = check_utc_millis(Path("."))
    for violation in violations:
        print(violation)
    sys.exit(1 if violations else 0)


if __name__ == "__main__":
    main()
