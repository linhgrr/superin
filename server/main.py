from pathlib import Path

from fastapi import FastAPI

from server import debug, store
from server.config import Settings
from server.db import db_lifespan
from server.errors import ErrorEnvelope, register_exception_handlers
from server.loader import discover_apps
from server.logging_config import configure_logging
from server.middleware import RequestContextMiddleware

REPO_APPS_DIR = Path(__file__).resolve().parent.parent / "apps"


def create_app(settings: Settings | None = None, apps_dir: Path | None = None) -> FastAPI:
    app = FastAPI(
        title="Superin",
        version="0.1.0",
        lifespan=db_lifespan,
        responses={
            "4XX": {"model": ErrorEnvelope, "description": "Coded client error"},
            "5XX": {"model": ErrorEnvelope, "description": "Coded server error"},
        },
    )
    app.state.settings = settings or Settings()

    configure_logging(
        json_logs=app.state.settings.log_json,
        level=app.state.settings.log_level,
    )
    app.add_middleware(RequestContextMiddleware)
    register_exception_handlers(app)

    registry = discover_apps(apps_dir or REPO_APPS_DIR)
    app.state.registry = registry
    app.state.plugin_documents = registry.all_documents()

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    if app.state.settings.debug_endpoints:
        app.include_router(debug.router)
    app.include_router(store.router)
    for loaded in registry.apps.values():
        if loaded.router is not None:
            app.include_router(
                loaded.router, prefix=f"/v1/apps/{loaded.manifest.id}"
            )

    return app
