"""Lint luật cô lập plugin. Exit 1 nếu có vi phạm."""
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
                        and not name.startswith(own)
                    ):
                        out.append(f"{py}: import chéo app '{name}'")
    return out


def _kt_violations(app_id: str, ui_dir: Path) -> list[str]:
    out: list[str] = []
    pattern = re.compile(r"^import\s+com\.superin\.apps\.([a-z0-9]+)", re.M)
    for kt in ui_dir.rglob("*.kt"):
        for m in pattern.finditer(kt.read_text(encoding="utf-8")):
            if m.group(1) != app_id:
                out.append(f"{kt}: import chéo app 'com.superin.apps.{m.group(1)}'")
    gradle = ui_dir / "build.gradle.kts"
    if gradle.is_file() and 'project(":apps-' in gradle.read_text(encoding="utf-8"):
        out.append(f"{gradle}: depend chéo module app con")
    return out


def check_apps_dir(apps_dir: Path) -> list[str]:
    violations: list[str] = []
    for app_dir in sorted(p for p in apps_dir.iterdir() if p.is_dir()):
        if (app_dir / "service").is_dir():
            violations += _py_violations(app_dir.name, app_dir / "service")
        if (app_dir / "ui").is_dir():
            violations += _kt_violations(app_dir.name, app_dir / "ui")
    return violations


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apps-dir", default="apps")
    args = parser.parse_args()
    violations = check_apps_dir(Path(args.apps_dir))
    for v in violations:
        print(f"ISOLATION VIOLATION: {v}")
    sys.exit(1 if violations else 0)


if __name__ == "__main__":
    main()
