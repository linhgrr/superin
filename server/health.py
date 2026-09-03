"""Liveness and readiness.

Two different questions, deliberately two endpoints:

- `GET /health` — liveness. Is this process running? Must never touch the
  database: a DB blip should not make an orchestrator kill healthy processes.
- `GET /health/ready` — readiness. Can this process serve traffic right now?
  Pings MongoDB, so a load balancer stops sending traffic to a replica whose
  database is unreachable.

Both live at the root rather than under `/v1` because that is where
orchestrators and load balancers look.
"""

from fastapi import APIRouter, Request

from server.errors import AppError
from server.logging_config import get_logger

logger = get_logger(__name__)

router = APIRouter()


@router.get("/health")
async def liveness() -> dict:
    return {"status": "ok"}


@router.get("/health/ready")
async def readiness(request: Request) -> dict:
    try:
        await request.app.state.mongo_client.admin.command("ping")
    except Exception as exc:
        logger.warning("readiness_failed", error=type(exc).__name__)
        raise AppError("not_ready", status_code=503) from exc
    return {"status": "ready"}
