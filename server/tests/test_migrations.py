from pathlib import Path

MIGRATIONS_DIR = Path(__file__).resolve().parent.parent / "migrations"


def test_migrations_directory_exists_and_is_importable():
    assert MIGRATIONS_DIR.is_dir()
    assert (MIGRATIONS_DIR / "__init__.py").is_file()


def test_every_migration_declares_forward_and_backward():
    # beanie's runner requires both classes. A migration missing Backward
    # cannot be rolled back, which is exactly when you need it most.
    import ast

    scripts = sorted(p for p in MIGRATIONS_DIR.glob("*.py") if p.name != "__init__.py")
    assert scripts, "expected at least the baseline migration"
    for script in scripts:
        tree = ast.parse(script.read_text(encoding="utf-8"))
        classes = {n.name for n in ast.walk(tree) if isinstance(n, ast.ClassDef)}
        assert "Forward" in classes, f"{script.name} has no Forward"
        assert "Backward" in classes, f"{script.name} has no Backward"


def test_migration_filenames_sort_chronologically():
    # beanie applies migrations in filename order, so a non-sortable name
    # silently reorders history.
    scripts = [p.stem for p in MIGRATIONS_DIR.glob("*.py") if p.name != "__init__.py"]
    for stem in scripts:
        prefix = stem.split("_", 1)[0]
        assert prefix.isdigit() and len(prefix) == 14, (
            f"{stem}: expected a 14-digit YYYYMMDDHHMMSS prefix"
        )
