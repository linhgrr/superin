from fastapi import APIRouter, Depends

from server.sdk import AppContext, get_app_context

from .models import DemoEchoOut

router = APIRouter()


@router.get("/echo", response_model=DemoEchoOut)
async def echo(ctx: AppContext = Depends(get_app_context)) -> DemoEchoOut:
    return DemoEchoOut(message=f"hello {ctx.user_id}")


# Declares no dependency at all: the route a forgetful plugin author writes.
# test_privilege_escalation proves it is gated anyway, by the mount.
@router.get("/open")
async def open_route() -> dict:
    return {"ok": True}


@router.get("/whoami")
async def whoami(ctx: AppContext = Depends(get_app_context)) -> dict:
    # The platform binds ctx.app_id at the mount (server/entitlements.installed_context);
    # this route only reads it back.
    return {"app_id": ctx.app_id}
