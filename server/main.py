import os
from contextlib import asynccontextmanager
from pathlib import Path

import httpx
from fastapi import Depends, FastAPI
from fastapi.middleware.cors import CORSMiddleware
from pydantic_ai.models import infer_model

from server import account, debug, health, store
from server.agent import api as agent_api
from server.agent.models import AGENT_DOCUMENTS
from server.auth import routes as auth_routes
from server.billing import GooglePlayVerifier, StubPlayVerifier
from server.billing_routes import router as billing_router
from server.billing_rtdn import router as billing_rtdn_router
from server.config import Settings, assert_billing_config, unknown_dotenv_keys
from server.db import db_lifespan
from server.devices_routes import router as devices_router
from server.entitlements import installed_context
from server.errors import ErrorEnvelope, register_exception_handlers
from server.legal_routes import router as legal_router
from server.loader import discover_app_collections, discover_apps
from server.logging_config import configure_logging, get_logger
from server.middleware import RequestContextMiddleware
from server.notifications_routes import router as notifications_router
from server.push import FcmPush, NoopPush

logger = get_logger(__name__)

REPO_APPS_DIR = Path(__file__).resolve().parent.parent / "apps"


@asynccontextmanager
async def _lifespan(app: FastAPI):
    """Wraps `db_lifespan`: fail-fast on contradictory billing config, then
    select `app.state.play_verifier` for the app's whole lifetime.

    No shared httpx client exists elsewhere in `app.state` yet, so the
    Google path gets its own here and closes it on shutdown -- the stub and
    disabled paths need no client at all.
    """
    settings: Settings = app.state.settings
    assert_billing_config(settings)

    http_client: httpx.AsyncClient | None = None
    if settings.billing_stub_enabled:
        app.state.play_verifier = StubPlayVerifier()
    elif settings.google_play_service_account_file:
        http_client = httpx.AsyncClient()
        app.state.play_verifier = GooglePlayVerifier.from_service_account_file(settings, http_client)
    else:
        app.state.play_verifier = None

    try:
        async with db_lifespan(app):
            yield
    finally:
        if http_client is not None:
            await http_client.aclose()


def create_app(settings: Settings | None = None, apps_dir: Path | None = None) -> FastAPI:
    app = FastAPI(
        title="Superin",
        version="0.1.0",
        lifespan=_lifespan,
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
    if unknown := unknown_dotenv_keys():
        logger.warning("unknown_dotenv_keys", keys=unknown)

    app.add_middleware(RequestContextMiddleware)
    register_exception_handlers(app)

    # Resolved once at startup, never per-request: the chat endpoint
    # used to build `Agent(settings.llm_model, ...)` on every turn, so a
    # missing provider key raised INSIDE `run_turn`, after `EventSourceResponse`
    # had already committed the 200 -- the client got zero events, no `done`,
    # no `error`. A superin server is a monolith (auth/store/billing/plugins
    # are all independent of the LLM), so an unconfigured model must not take
    # the whole app down: log it and leave `app.state.model = None`. The chat
    # endpoint's `require_model` dependency turns that into a pre-stream 503.
    # One `LLM_API_KEY` for whichever provider `llm_model` names, exported under
    # the name that provider actually reads. Every pydantic-ai provider follows
    # the same convention -- DeepSeekProvider reads DEEPSEEK_API_KEY,
    # OpenAIProvider reads OPENAI_API_KEY -- so the model prefix is enough to
    # derive it, and no provider-specific branch is needed here.
    # `setdefault`, so a real environment variable set for that provider always
    # wins over ours (same precedence as .env loading in server/config.py).
    provider = app.state.settings.llm_model.partition(":")[0]
    if app.state.settings.llm_api_key and provider:
        os.environ.setdefault(f"{provider.upper()}_API_KEY", app.state.settings.llm_api_key)

    try:
        app.state.model = infer_model(app.state.settings.llm_model)
    except Exception as exc:
        logger.error("llm_model_unavailable", model=app.state.settings.llm_model, error=str(exc))
        app.state.model = None

    try:
        app.state.push = (
            FcmPush.from_service_account_file(app.state.settings.fcm_credentials_path)
            if app.state.settings.fcm_enabled and app.state.settings.fcm_credentials_path
            else NoopPush()
        )
    except Exception:
        logger.exception("push init failed")
        app.state.push = NoopPush()

    if app.state.settings.cors_origins:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=app.state.settings.cors_origins,
            allow_credentials=True,
            allow_methods=["*"],
            allow_headers=["*"],
        )

    resolved_apps_dir = apps_dir or REPO_APPS_DIR
    app.state.app_collections = discover_app_collections(resolved_apps_dir)
    registry = discover_apps(resolved_apps_dir, app.state.settings.disabled_apps)
    app.state.registry = registry
    app.state.extra_documents = registry.all_documents() + AGENT_DOCUMENTS

    app.include_router(health.router)
    app.include_router(legal_router)

    if app.state.settings.debug_endpoints:
        app.include_router(debug.router)
    app.include_router(store.router)
    app.include_router(agent_api.router)
    app.include_router(auth_routes.router)
    app.include_router(account.router)
    app.include_router(billing_router)
    app.include_router(billing_rtdn_router)
    app.include_router(devices_router)
    app.include_router(notifications_router)
    # Install + live entitlement are checked here, on the mount, for every route
    # a plugin router has -- including one that declares no dependency at all.
    # Until now each plugin route had to remember `Depends(installed_context(id))`
    # itself, and `server.sdk` also exported the ungated `get_app_context`, so a
    # route that reached for the wrong one was reachable without an install and
    # no lint could tell. One closure per plugin, created once: FastAPI caches a
    # dependency per request by callable, so a route's own `get_app_context`
    # reuses the verification this one already did.
    for loaded in registry.apps.values():
        if loaded.router is not None:
            app.include_router(
                loaded.router,
                prefix=f"/v1/apps/{loaded.manifest.id}",
                dependencies=[Depends(installed_context(loaded.manifest.id))],
            )

    return app
