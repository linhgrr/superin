from contextlib import asynccontextmanager

from beanie import init_beanie
from fastapi import FastAPI
from motor.motor_asyncio import AsyncIOMotorClient

from server.agent.memory import drain_memory_tasks
from server.config import Settings
from server.models import CORE_DOCUMENTS


@asynccontextmanager
async def db_lifespan(app: FastAPI):
    settings: Settings = app.state.settings
    client = AsyncIOMotorClient(
        settings.mongodb_uri,
        serverSelectionTimeoutMS=settings.mongo_server_selection_timeout_ms,
        connectTimeoutMS=settings.mongo_connect_timeout_ms,
        socketTimeoutMS=settings.mongo_socket_timeout_ms,
    )
    try:
        extra_documents = getattr(app.state, "extra_documents", [])
        await init_beanie(
            database=client[settings.mongo_db],
            document_models=CORE_DOCUMENTS + extra_documents,
        )
    except Exception:
        client.close()
        raise
    app.state.mongo_client = client
    try:
        yield
    finally:
        await drain_memory_tasks()
        client.close()
