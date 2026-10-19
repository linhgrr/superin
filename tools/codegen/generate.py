"""Generate Kotlin DTOs from OpenAPI via openapi-generator (pinned). Requires a JDK.
Run: uv run python tools/codegen/generate.py"""

import importlib
import json
import os
import pkgutil
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path
from types import ModuleType

# Run directly as a script (per the module docstring above), Python only puts
# this file's own directory on sys.path — not the repo root — so `server`
# and `tools` wouldn't otherwise be importable. Add the repo root explicitly
# so both `python tools/codegen/generate.py` and `python -m tools.codegen.generate`
# work the same way.
_REPO_ROOT = str(Path(__file__).resolve().parents[2])
if _REPO_ROOT not in sys.path:
    sys.path.insert(0, _REPO_ROOT)

from server.config import Settings
from server.main import create_app
from tools.codegen.postprocess import build_owner_map, distribute
from tools.codegen.web import write_web


def _walk_imported(root: ModuleType, *, skip_prefix: str | None = None) -> list[ModuleType]:
    """root plus every submodule reachable under its package path, imported
    if not already. Used to build the *authoritative* owner map (see
    tools/codegen/postprocess.build_owner_map): rather than guessing an
    OpenAPI schema's owner from its class name, we inspect the real
    pydantic.BaseModel subclasses defined across every module a plugin (or
    the core server) actually ships."""
    mods = [root]
    for info in pkgutil.walk_packages(root.__path__, prefix=root.__name__ + "."):
        if skip_prefix and info.name.startswith(skip_prefix):
            continue
        mods.append(importlib.import_module(info.name))
    return mods


def _app_service_modules(app_id: str) -> list[ModuleType]:
    # server/loader.py registers each plugin's service package under this
    # synthetic name (see _import_service), and gives it a real __path__
    # (submodule_search_locations), so pkgutil can walk it like any package.
    root = sys.modules[f"superin_apps.{app_id}.service"]
    return _walk_imported(root)


def _server_platform_modules() -> list[ModuleType]:
    import server as server_pkg

    # server/tests holds test-only fixtures (e.g. TodoIn in test_tools.py) —
    # not core platform-owned DTOs — so they're excluded from the map.
    return _walk_imported(server_pkg, skip_prefix="server.tests")


GEN_VERSION = "7.10.0"
JAR_URL = (
    "https://repo1.maven.org/maven2/org/openapitools/openapi-generator-cli/"
    f"{GEN_VERSION}/openapi-generator-cli-{GEN_VERSION}.jar"
)
REPO = Path(__file__).resolve().parents[2]
BUILD = REPO / "build" / "codegen"


def ensure_jar() -> Path:
    jar = REPO / "build" / "cache" / f"openapi-generator-cli-{GEN_VERSION}.jar"
    if not jar.is_file():
        jar.parent.mkdir(parents=True, exist_ok=True)
        print(f"downloading {JAR_URL}")
        # Download to a temp file in the same directory, then rename onto the
        # final cache path only once the download completes. A partial
        # download (interrupted network, killed process) then never occupies
        # `jar` itself, so a later run can't silently reuse a truncated jar —
        # it either finds no jar at all and retries, or finds a good one.
        tmp = jar.with_name(jar.name + ".part")
        try:
            urllib.request.urlretrieve(JAR_URL, tmp)
            os.replace(tmp, jar)
        except BaseException:
            tmp.unlink(missing_ok=True)
            raise
    return jar


def main() -> None:
    # create_app() now refuses a blank jwt_secret (fail-fast against ever
    # signing a real token with one); this tool only builds an OpenAPI
    # schema in-process — nothing here signs anything — so a placeholder
    # value is enough to get past the startup guard.
    app = create_app(settings=Settings(jwt_secret="codegen-placeholder"))
    spec = app.openapi()
    # FastAPI emits OAS 3.1, where `additionalProperties: false` is a plain JSON Schema
    # boolean. openapi-generator 7.10.0 misreads that boolean `false` as "this schema has
    # additional properties" and makes the model extend HashMap -- exactly backwards from
    # a model whose pydantic `extra="forbid"` (e.g. server/sdk/schedules.py's Repeat) put
    # it there to say the opposite. Dropping the key loses nothing: the generator's default
    # (disallowAdditionalPropertiesIfNotPresent) already treats an absent key as "none
    # allowed", which is the REST semantics extra="forbid" actually has.
    for schema in spec["components"]["schemas"].values():
        if schema.get("additionalProperties") is False:
            del schema["additionalProperties"]
    BUILD.mkdir(parents=True, exist_ok=True)
    spec_file = BUILD / "openapi.json"
    spec_file.write_text(json.dumps(spec), encoding="utf-8")
    # The web client reads the same schema and the same Android resources (spec 2026-10-19 §1).
    for p in write_web(REPO, spec):
        print(f"wrote {p.relative_to(REPO)}")

    out_dir = BUILD / "out"
    if out_dir.exists():
        shutil.rmtree(out_dir)
    # Pass paths relative to REPO (as cwd) with forward slashes: on Windows,
    # openapi-generator's spec loader parses -i as a URI, and it chokes on
    # both an absolute "C:\..." path (drive letter read as a URI scheme) and
    # on backslashes (illegal in a URI path). Posix-style relative paths
    # with the subprocess cwd pinned to REPO avoid both.
    spec_arg = spec_file.relative_to(REPO).as_posix()
    out_arg = out_dir.relative_to(REPO).as_posix()
    subprocess.run(
        [
            "java",
            "-jar",
            str(ensure_jar()),
            "generate",
            "-g",
            "kotlin",
            "-i",
            spec_arg,
            "-o",
            out_arg,
            "--global-property",
            "models,modelDocs=false,modelTests=false",
            "--additional-properties",
            "packageName=com.superin.codegen,serializationLibrary=kotlinx_serialization,dateLibrary=string",
        ],
        check=True,
        cwd=REPO,
    )
    models_dir = out_dir / "src" / "main" / "kotlin" / "com" / "superin" / "codegen" / "models"
    app_ids = list(app.state.registry.apps)
    owner_map = build_owner_map(
        service_modules_by_app={aid: _app_service_modules(aid) for aid in app_ids},
        platform_modules=_server_platform_modules(),
    )
    written = distribute(models_dir, REPO, app_ids, owner_map)
    for p in written:
        print(f"wrote {p.relative_to(REPO)}")


if __name__ == "__main__":
    main()
