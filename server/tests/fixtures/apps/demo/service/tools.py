from server.sdk import AppContext, tool


@tool("demo.echo", "Echo lại một chuỗi")
async def demo_echo(ctx: AppContext, text: str) -> dict:
    return {"echo": text}


TOOLS = [demo_echo]
