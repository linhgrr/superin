from server.sdk import AppContext, tool


@tool("demo.echo", "Echo lại một chuỗi")
async def demo_echo(ctx: AppContext, text: str) -> dict:
    return {"echo": text}


@tool("demo.whoami", "Report the plugin identity and timezone the platform bound.")
async def demo_whoami(ctx: AppContext) -> dict:
    return {"app_id": ctx.app_id, "timezone": ctx.timezone}


TOOLS = [demo_echo, demo_whoami]
