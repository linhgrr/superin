from fastapi import APIRouter, Request

router = APIRouter()


@router.get("/v1/debug/tools")
async def list_tools(request: Request) -> list[dict]:
    registry = request.app.state.registry
    return [
        {"name": t.name, "description": t.description, "parameters": t.params_schema}
        for t in registry.all_tools()
    ]
