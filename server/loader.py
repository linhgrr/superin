import importlib.util
import sys
from dataclasses import dataclass, field
from pathlib import Path

from fastapi import APIRouter

from server.sdk import AppManifest, ToolDef, load_manifest


@dataclass
class LoadedApp:
    manifest: AppManifest
    router: APIRouter | None
    tools: list[ToolDef]
    documents: list


@dataclass
class AppRegistry:
    apps: dict[str, LoadedApp] = field(default_factory=dict)

    def all_tools(self) -> list[ToolDef]:
        return [t for a in self.apps.values() for t in a.tools]

    def all_documents(self) -> list:
        return [d for a in self.apps.values() for d in a.documents]


def _import_service(app_id: str, service_dir: Path):
    module_name = f"superin_apps.{app_id}.service"
    spec = importlib.util.spec_from_file_location(
        module_name,
        service_dir / "__init__.py",
        submodule_search_locations=[str(service_dir)],
    )
    module = importlib.util.module_from_spec(spec)
    sys.modules[module_name] = module
    try:
        spec.loader.exec_module(module)
    except Exception:
        # CPython's own import machinery discards a module that failed to
        # exec rather than leaving a half-initialised one registered; do the
        # same so a retry (or a differently-named app) doesn't observe it.
        sys.modules.pop(module_name, None)
        raise
    return module


def _load_app(app_dir: Path, registry: AppRegistry) -> LoadedApp:
    # No separate "duplicate app id" check here: discover_apps() iterates
    # apps_dir.iterdir(), whose entries are necessarily distinct directory
    # names, and the id != directory-name check right below requires each
    # app's id to equal its own directory name. Two apps can therefore never
    # reach this point with the same id — a duplicate id is structurally
    # impossible, not merely unlikely. (Previously there *was* such a check,
    # but it could never fire: any pair of directories with the same id
    # necessarily has at least one directory whose name differs from its id,
    # which raises the error below first. See git history / task 18 report
    # for the test that used to assert on this.)
    manifest = load_manifest(app_dir)
    if manifest.id != app_dir.name:
        raise ValueError(
            f"app id {manifest.id!r} != directory name {app_dir.name!r}"
        )
    module = _import_service(manifest.id, app_dir / "service")
    tools = [
        fn.__tool__ for fn in getattr(module, "TOOLS", []) if hasattr(fn, "__tool__")
    ]
    return LoadedApp(
        manifest=manifest,
        router=getattr(module, "router", None),
        tools=tools,
        documents=list(getattr(module, "DOCUMENTS", [])),
    )


def discover_apps(apps_dir: Path) -> AppRegistry:
    registry = AppRegistry()
    if not apps_dir.is_dir():
        return registry
    for app_dir in sorted(apps_dir.iterdir()):
        if not (app_dir / "app.toml").is_file():
            continue
        try:
            loaded = _load_app(app_dir, registry)
        except Exception as e:
            raise RuntimeError(f"failed to load app at {app_dir}") from e
        registry.apps[loaded.manifest.id] = loaded
    return registry
