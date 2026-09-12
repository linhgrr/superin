import asyncio
from contextlib import asynccontextmanager, suppress

from beanie import init_beanie
from fastapi import FastAPI
from motor.motor_asyncio import AsyncIOMotorClient

from server.agent.memory import drain_memory_tasks
from server.config import Settings
from server.models import CORE_DOCUMENTS
from server.scheduler import start_scheduler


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
    scheduler_task = start_scheduler(app)
    try:
        yield
    finally:
        if scheduler_task is not None:
            scheduler_task.cancel()
            with suppress(asyncio.CancelledError):
                await scheduler_task
        await drain_memory_tasks()
        client.close()
