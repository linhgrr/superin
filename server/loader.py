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
    spec.loader.exec_module(module)
    return module


def discover_apps(apps_dir: Path) -> AppRegistry:
    registry = AppRegistry()
    if not apps_dir.is_dir():
        return registry
    for app_dir in sorted(apps_dir.iterdir()):
        if not (app_dir / "app.toml").is_file():
            continue
        manifest = load_manifest(app_dir)
        module = _import_service(manifest.id, app_dir / "service")
        tools = [
            fn.__tool__ for fn in getattr(module, "TOOLS", []) if hasattr(fn, "__tool__")
        ]
        registry.apps[manifest.id] = LoadedApp(
            manifest=manifest,
            router=getattr(module, "router", None),
            tools=tools,
            documents=list(getattr(module, "DOCUMENTS", [])),
        )
    return registry
