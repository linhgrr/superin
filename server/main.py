from pathlib import Path

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from server import debug, health, store
from server.agent import api as agent_api
from server.agent.models import AGENT_DOCUMENTS
from server.auth import routes as auth_routes
from server.billing_routes import router as billing_router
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

    if not app.state.settings.jwt_secret:
        raise ValueError("SUPERIN_JWT_SECRET must be set; refusing to sign tokens with an empty key")

    configure_logging(
        json_logs=app.state.settings.log_json,
        level=app.state.settings.log_level,
    )
    app.add_middleware(RequestContextMiddleware)
    register_exception_handlers(app)

    if app.state.settings.cors_origins:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=app.state.settings.cors_origins,
            allow_credentials=True,
            allow_methods=["*"],
            allow_headers=["*"],
        )

    registry = discover_apps(apps_dir or REPO_APPS_DIR)
    app.state.registry = registry
    app.state.extra_documents = registry.all_documents() + AGENT_DOCUMENTS

    app.include_router(health.router)

    if app.state.settings.debug_endpoints:
        app.include_router(debug.router)
    app.include_router(store.router)
    app.include_router(agent_api.router)
    app.include_router(auth_routes.router)
    app.include_router(billing_router)
    for loaded in registry.apps.values():
        if loaded.router is not None:
            app.include_router(
                loaded.router, prefix=f"/v1/apps/{loaded.manifest.id}"
            )

    return app
