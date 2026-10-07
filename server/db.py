import asyncio
from contextlib import asynccontextmanager, suppress

from beanie import init_beanie
from fastapi import FastAPI
from motor.motor_asyncio import AsyncIOMotorClient

from server.agent.memory import drain_memory_tasks
from server.config import Settings
from server.models import CORE_DOCUMENTS
from server.scheduler import start_scheduler
from server.schedules import start_schedule_dispatcher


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
    tasks = [task for task in (start_scheduler(app), start_schedule_dispatcher(app)) if task is not None]
    try:
        yield
    finally:
        for task in tasks:
            task.cancel()
            with suppress(asyncio.CancelledError):
                await task
        # Turns first: a finishing turn still hands its memory merge to drain_memory_tasks.
        from server.agent.api import drain_chat_turns

        await drain_chat_turns()
        await drain_memory_tasks()
        client.close()
