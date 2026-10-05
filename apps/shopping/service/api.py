from typing import Annotated

from fastapi import APIRouter, Depends, Path

from server.sdk import AppContext, AppError, get_app_context

from .items import OUTCOMES, add_items, all_items, clear_checked
from .models import (
    ShoppingAdd,
    ShoppingAddResult,
    ShoppingCleared,
    ShoppingItem,
    ShoppingItemOut,
    ShoppingItemPatch,
    ShoppingItems,
    to_out,
)

router = APIRouter()
# Identity only: the platform gates every route here on install at the mount.
Ctx = Depends(get_app_context)
ItemId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]


@router.get("/items", response_model=ShoppingItems)
async def read_items(ctx: AppContext = Ctx) -> ShoppingItems:
    return ShoppingItems(items=[to_out(i) for i in await all_items(ctx)])


# 200, not 201: an add of names already listed creates nothing.
@router.post("/items", response_model=ShoppingAddResult)
async def add(body: ShoppingAdd, ctx: AppContext = Ctx) -> ShoppingAddResult:
    done = await add_items(ctx, body.items)
    if done is None:
        raise AppError("shopping_list_full", status_code=409)
    return ShoppingAddResult(**{o: [str(item.id) for outcome, item in done if outcome == o] for o in OUTCOMES})


@router.patch("/items/{item_id}", response_model=ShoppingItemOut)
async def update_item(item_id: str, body: ShoppingItemPatch, ctx: AppContext = Ctx) -> ShoppingItemOut:
    # Only what was sent. A null is ignored, except quantity's, which clears it.
    fields = {k: v for k, v in body.model_dump(exclude_unset=True).items() if v is not None or k == "quantity"}
    repo = ctx.repo(ShoppingItem)
    item = await repo.update(item_id, fields) if fields else await repo.get(item_id)
    if item is None:
        raise AppError("shopping_not_found", status_code=404)
    return to_out(item)


@router.delete("/items/{item_id}", response_model=ShoppingItemOut)
async def delete_item(item_id: str, ctx: AppContext = Ctx) -> ShoppingItemOut:
    # The row as it was: the only body a client may send to /restore (spec section 1.4).
    item = await ctx.repo(ShoppingItem).delete(item_id)
    if item is None:
        raise AppError("shopping_not_found", status_code=404)
    return to_out(item)


@router.post("/items/{item_id}/restore", response_model=ShoppingItemOut)
async def restore_item(item_id: ItemId, body: ShoppingItemOut, ctx: AppContext = Ctx) -> ShoppingItemOut:
    # Only an item this user deleted comes back, under its own id (ScopedRepo.restore); any other id
    # is the same 404. The path names the row and body.id is not read. No cap check: the row held a place.
    item = await ctx.repo(ShoppingItem).restore(item_id, **body.model_dump(exclude={"id"}))
    if item is None:
        raise AppError("shopping_not_found", status_code=404)
    return to_out(item)


@router.post("/items/clear-checked", response_model=ShoppingCleared)
async def clear_bought(ctx: AppContext = Ctx) -> ShoppingCleared:
    return ShoppingCleared(removed=await clear_checked(ctx))
