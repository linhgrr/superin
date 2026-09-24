from server.sdk import AppContext, TriggerEvent

from .models import DemoThing


async def demo_flagged(ctx: AppContext) -> list[TriggerEvent]:
    """One event per flagged thing: the platform's trigger-scan tests drive this."""
    things = await ctx.repo(DemoThing).find(DemoThing.flagged == True).to_list()  # noqa: E712
    return [
        TriggerEvent(key=f"demo:{thing.id}", type="demo_flagged", params={"label": thing.label}) for thing in things
    ]


TRIGGERS = [demo_flagged]
