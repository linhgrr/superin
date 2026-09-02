from fastapi import APIRouter, Depends

from server.sdk import AppContext, installed_context
from .models import DemoEchoOut

router = APIRouter()


@router.get("/echo", response_model=DemoEchoOut)
async def echo(ctx: AppContext = Depends(installed_context("demo"))) -> DemoEchoOut:
    return DemoEchoOut(message=f"hello {ctx.user_id}")
