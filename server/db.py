from contextlib import asynccontextmanager

from beanie import init_beanie
from fastapi import FastAPI
from motor.motor_asyncio import AsyncIOMotorClient

from server.config import Settings
from server.models import CORE_DOCUMENTS


@asynccontextmanager
async def db_lifespan(app: FastAPI):
    settings: Settings = app.state.settings
    client = AsyncIOMotorClient(settings.mongodb_uri)
    app.state.mongo_client = client
    plugin_documents = getattr(app.state, "plugin_documents", [])
    await init_beanie(
        database=client[settings.mongo_db],
        document_models=CORE_DOCUMENTS + plugin_documents,
    )
    yield
    client.close()
