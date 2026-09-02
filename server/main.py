from fastapi import FastAPI

from server.config import Settings
from server.db import db_lifespan


def create_app(settings: Settings | None = None, apps_dir=None) -> FastAPI:
    app = FastAPI(title="Superin", version="0.1.0", lifespan=db_lifespan)
    app.state.settings = settings or Settings()
    app.state.plugin_documents = []

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    return app
