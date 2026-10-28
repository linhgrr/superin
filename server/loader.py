import importlib.util
import sys
from collections.abc import Iterable
from dataclasses import dataclass, field
from pathlib import Path

from fastapi import APIRouter

from server.logging_config import get_logger
from server.sdk import AppManifest, ContextHook, ToolDef, TrashKind, load_manifest
from server.sdk import trash as trash_registry
from server.sdk.trash import SCHEDULED_JOBS

logger = get_logger(__name__)


@dataclass
class LoadedApp:
    manifest: AppManifest
    router: APIRouter | None
    tools: list[ToolDef]
    documents: list
    triggers: list
    # The lists this app preloads into every chat turn (tool contract v2 §5); None when it preloads nothing.
    context: ContextHook | None = None
    # What this app can put back from the trash (trash spec §2); discover_apps registers them.
    trash: list[TrashKind] = field(default_factory=list)


@dataclass
class AppRegistry:
    apps: dict[str, LoadedApp] = field(default_factory=dict)

    def all_tools(self) -> list[ToolDef]:
        return [t for a in self.apps.values() for t in a.tools]

    def all_documents(self) -> list:
        return [d for a in self.apps.values() for d in a.documents]

    def all_triggers(self) -> list:
        return [trigger for app in self.apps.values() for trigger in app.triggers]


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


def _tools(app_id: str, module) -> list[ToolDef]:
    tools: list[ToolDef] = []
    seen: set[str] = set()
    for fn in getattr(module, "TOOLS", []):
        tool_def = getattr(fn, "__tool__", None)
        if tool_def is None:
            # Skipping it silently was the old behaviour: a forgotten @tool
            # meant a tool that quietly never reached the model.
            raise TypeError(f"{app_id}: TOOLS entry {getattr(fn, '__name__', fn)!r} is not decorated with @tool")
        # Mirrors what _documents does for a collection name, and for the same
        # reason: the prefix is the plugin's namespace, and a name without it is
        # one plugin away from colliding. registry.py catches the collision when
        # the toolset is built -- that is a user's first chat turn, not boot.
        if not tool_def.name.startswith(f"{app_id}."):
            raise TypeError(f"{app_id}: tool {tool_def.name!r} must be named '{app_id}.<something>'")
        if tool_def.name in seen:
            raise TypeError(f"{app_id}: tool {tool_def.name!r} must be unique within the plugin")
        seen.add(tool_def.name)
        tools.append(tool_def)
    return tools


def _documents(app_id: str, module) -> list:
    documents = list(getattr(module, "DOCUMENTS", []))
    for doc in documents:
        # ScopedRepo (server/sdk/context.py) filters and inserts on `user_id`;
        # a Document without it would 500 on first use instead of failing here.
        if "user_id" not in doc.model_fields:
            raise TypeError(f"{app_id}: {doc.__name__} has no `user_id` field")
        # One namespace per plugin in the shared database. Beanie falls back to
        # the class name when Settings.name is absent, which is how a plugin
        # collection would land beside the platform's own.
        name = getattr(getattr(doc, "Settings", None), "name", None)
        if not (isinstance(name, str) and name.startswith(f"{app_id}.")):
            raise TypeError(f"{app_id}: {doc.__name__} must set Settings.name = '{app_id}.<collection>', got {name!r}")
    return documents


def _triggers(app_id: str, module) -> list:
    triggers = list(getattr(module, "TRIGGERS", []))
    for trigger in triggers:
        if not callable(trigger):
            raise TypeError(f"{app_id}: TRIGGERS entry {trigger!r} is not callable")
    return triggers


def _context(app_id: str, module) -> ContextHook | None:
    hook = getattr(module, "CONTEXT", None)
    if hook is not None and not callable(hook):
        raise TypeError(f"{app_id}: CONTEXT {hook!r} is not callable")
    return hook


def _trash(app_id: str, module, collections: Iterable[str]) -> list[TrashKind]:
    kinds = list(getattr(module, "TRASH", []))
    # Its own collections, or the platform's schedule rows a reminder lives in (trash spec §2): a kind on another
    # app's collection would put that app's rows back with this app's code.
    allowed = {*collections, SCHEDULED_JOBS}
    seen: set[str] = set()
    for kind in kinds:
        if not isinstance(kind, TrashKind):
            raise TypeError(f"{app_id}: TRASH entry {kind!r} is not a TrashKind")
        if kind.collection not in allowed:
            raise TypeError(f"{app_id}: TRASH kind {kind.kind!r} names {kind.collection!r}, not one of its collections")
        if kind.collection in seen:
            raise TypeError(f"{app_id}: TRASH names {kind.collection!r} twice")
        if not (callable(kind.name) and callable(kind.restore)):
            raise TypeError(f"{app_id}: TRASH kind {kind.kind!r} needs a callable name and restore")
        seen.add(kind.collection)
    return kinds


def _load_app(app_dir: Path) -> LoadedApp:
    # No separate "duplicate app id" check here: discover_apps() iterates
    # apps_dir.iterdir(), whose entries are necessarily distinct directory
    # names, and the id != directory-name check right below requires each
    # app's id to equal its own directory name. Two apps can therefore never
    # reach this point with the same id — a duplicate id is structurally
    # impossible, not merely unlikely.
    manifest = load_manifest(app_dir)
    if manifest.id != app_dir.name:
        raise ValueError(f"app id {manifest.id!r} != directory name {app_dir.name!r}")
    module = _import_service(manifest.id, app_dir / "service")
    loaded = LoadedApp(
        manifest=manifest,
        router=getattr(module, "router", None),
        tools=_tools(manifest.id, module),
        documents=_documents(manifest.id, module),
        triggers=_triggers(manifest.id, module),
        context=_context(manifest.id, module),
        trash=_trash(manifest.id, module, manifest.collections),
    )
    if loaded.triggers and not manifest.notifications:
        raise TypeError(f"{manifest.id}: exports TRIGGERS, so app.toml must set notifications = true")
    actual_collections = {document.Settings.name for document in loaded.documents}
    declared_collections = set(manifest.collections)
    if actual_collections != declared_collections:
        raise TypeError(
            f"{manifest.id}: app.toml collections must match DOCUMENTS; "
            f"declared={sorted(declared_collections)!r}, actual={sorted(actual_collections)!r}"
        )
    return loaded


def discover_apps(apps_dir: Path, disabled: Iterable[str] = ()) -> AppRegistry:
    """Load every plugin under `apps_dir`, except those named in `disabled`.

    A disabled app is skipped *before* its service module is imported, not
    filtered out afterwards: that is what lets the switch disable a plugin whose
    import itself is what breaks the server. Everything downstream reads the
    registry (store catalogue, install, the agent's toolset, the mounted
    routers), so one skip removes the app from all of them.

    Matched on directory name rather than manifest id, because the manifest is
    only read for an app that is being loaded — and the two are required to be
    equal anyway (`_load_app`).
    """
    disabled = set(disabled)
    registry = AppRegistry()
    if not apps_dir.is_dir():
        return registry
    for app_dir in sorted(apps_dir.iterdir()):
        if not (app_dir / "app.toml").is_file():
            continue
        if app_dir.name in disabled:
            # warning, not info: an app being switched off is an operational
            # state someone must be able to find in the logs when a user asks
            # where their data went.
            logger.warning("app_disabled", app_id=app_dir.name)
            disabled.discard(app_dir.name)
            continue
        try:
            loaded = _load_app(app_dir)
        except Exception as e:
            raise RuntimeError(f"failed to load app at {app_dir}") from e
        registry.apps[loaded.manifest.id] = loaded
    # The registry ScopedRepo.delete reads (trash spec §2): replaced whole, so an app disabled since keeps no kind.
    trash_registry.load({app_id: loaded.trash for app_id, loaded in registry.apps.items()})
    # Whatever is left named nothing. Same reasoning as unknown_dotenv_keys: a
    # typo'd kill switch reads as "the app is fine" and is invisible otherwise.
    if disabled:
        logger.warning("disabled_apps_not_found", app_ids=sorted(disabled))
    return registry


def discover_app_collections(apps_dir: Path) -> set[str]:
    """Read the data-erasure inventory without importing plugin code."""
    collections: set[str] = set()
    if not apps_dir.is_dir():
        return collections
    for app_dir in sorted(apps_dir.iterdir()):
        if not (app_dir / "app.toml").is_file():
            continue
        manifest = load_manifest(app_dir)
        for name in manifest.collections:
            if not name.startswith(f"{manifest.id}."):
                raise ValueError(f"{manifest.id}: collection {name!r} must start with '{manifest.id}.'")
            collections.add(name)
    return collections
