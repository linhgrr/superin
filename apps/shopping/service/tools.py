from server.sdk import AppContext, tool

from .models import ShoppingItem, to_out


# English, and a literal rather than a resource: the name and the description go to the
# model beside an English JSON schema. Anything a *user* reads is a string resource on
# the client instead. The name must start with "shopping." and be unique within this
# plugin -- server/loader.py raises at import time otherwise, not at the first chat turn.
@tool("shopping.list", "List the user's Shopping items. limit is capped at 50.")
async def shopping_list(ctx: AppContext, limit: int = 20) -> list[dict]:
    # Bounded on purpose: an unbounded list goes straight into the model's context
    # on every turn that calls this.
    capped = max(1, min(limit, 50))
    items = await ctx.repo(ShoppingItem).find().sort("-created_at", "-_id").limit(capped).to_list()
    return [to_out(i).model_dump(mode="json") for i in items]


TOOLS = [shopping_list]
