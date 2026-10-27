from collections.abc import Awaitable, Callable
from datetime import date, timedelta
from typing import Annotated

from fastapi import APIRouter, Depends, Query, Response

from server.sdk import AppContext, AppError, get_app_context, utc_now

from .models import CheckIn, Habit, HabitIn, HabitPatch, HabitStats, HabitSummary
from .streaks import (
    add_day,
    all_habits,
    create_habit,
    delete_habit,
    in_window,
    remove_day,
    rename_habit,
    set_pause,
    streak,
    summaries,
    summary,
)

router = APIRouter()
# Identity only: the platform gates every route here on install at the mount.
Ctx = Depends(get_app_context)
# The detail sheet's grid: 12 weeks (spec §3.5).
STATS_DAYS = 84


def _client_today(today: Annotated[date, Query()]) -> date:
    """The client's local date. REST carries no zone, so the client says what day it is; within a
    day of the server's UTC date covers every zone from UTC-12 to UTC+14 (spec §1.2)."""
    if abs((today - utc_now().date()).days) > 1:
        raise AppError("habits_bad_day", status_code=422)
    return today


Today = Annotated[date, Depends(_client_today)]


async def _habit(ctx: AppContext, habit_id: str) -> Habit:
    habit = await ctx.repo(Habit).get(habit_id)
    if habit is None:
        raise AppError("habits_not_found", status_code=404)
    return habit


@router.get("/habits", response_model=list[HabitSummary])
async def get_habits(today: Today, ctx: AppContext = Ctx) -> list[HabitSummary]:
    return await summaries(ctx, await all_habits(ctx), today)


@router.post("/habits", response_model=HabitSummary, status_code=201)
async def post_habit(body: HabitIn, today: Today, ctx: AppContext = Ctx) -> HabitSummary:
    habit = await create_habit(ctx, body.name)
    if habit is None:
        raise AppError("habits_limit_reached", status_code=409)
    return await summary(ctx, habit, today)


@router.patch("/habits/{habit_id}", response_model=HabitSummary)
async def patch_habit(habit_id: str, body: HabitPatch, today: Today, ctx: AppContext = Ctx) -> HabitSummary:
    if body.name is None and body.paused is None and body.resume_on is None:
        raise AppError("habits_nothing_to_change", status_code=422)
    habit: Habit | None = await _habit(ctx, habit_id)
    # The pause first: a refused one (not_paused, invalid_resume_on) then leaves the name as it was too.
    if body.paused is not None or body.resume_on is not None:
        paused = await set_pause(ctx, habit, today, body.paused, body.resume_on)
        # Literal codes, so tools/lint/check_isolation.py sees each one and asks the clients for its string.
        if paused == {"error": "not_paused"}:
            raise AppError("habits_not_paused", status_code=422)
        if paused == {"error": "invalid_resume_on"}:
            raise AppError("habits_invalid_resume_on", status_code=422)
        # set_pause answers no other error.
        assert not isinstance(paused, dict), paused
        habit = paused
    if habit is not None and body.name is not None:
        habit = await rename_habit(ctx, habit_id, body.name)
    if habit is None:  # deleted while this ran
        raise AppError("habits_not_found", status_code=404)
    return await summary(ctx, habit, today)


@router.delete("/habits/{habit_id}", status_code=204)
async def remove_habit(habit_id: str, ctx: AppContext = Ctx) -> Response:
    if await delete_habit(ctx, habit_id) is None:
        raise AppError("habits_not_found", status_code=404)
    return Response(status_code=204)


@router.get("/habits/{habit_id}/stats", response_model=HabitStats)
async def get_stats(habit_id: str, today: Today, ctx: AppContext = Ctx) -> HabitStats:
    habit = await _habit(ctx, habit_id)
    start = today - timedelta(days=STATS_DAYS - 1)
    rows = (
        await ctx.repo(CheckIn)
        .find(CheckIn.habit_id == str(habit.id), CheckIn.day >= start, CheckIn.day <= today)
        .sort("day")
        .to_list()
    )
    return HabitStats(
        streak=streak(habit, today),
        best_streak=habit.best,
        total=habit.total,
        days=[r.day for r in rows],
    )


async def _write(
    ctx: AppContext,
    habit_id: str,
    day: date,
    today: date,
    write: Callable[[AppContext, Habit, date], Awaitable[Habit | None]],
) -> HabitSummary:
    # The 7-dot window is the only place a past day can be toggled (spec §3.1).
    if not in_window(day, today):
        raise AppError("habits_bad_day", status_code=422)
    habit = await write(ctx, await _habit(ctx, habit_id), day)
    if habit is None:
        raise AppError("habits_not_found", status_code=404)
    return await summary(ctx, habit, today)


@router.put("/habits/{habit_id}/checkins/{day}", response_model=HabitSummary)
async def put_checkin(habit_id: str, day: date, today: Today, ctx: AppContext = Ctx) -> HabitSummary:
    return await _write(ctx, habit_id, day, today, add_day)


@router.delete("/habits/{habit_id}/checkins/{day}", response_model=HabitSummary)
async def delete_checkin(habit_id: str, day: date, today: Today, ctx: AppContext = Ctx) -> HabitSummary:
    return await _write(ctx, habit_id, day, today, remove_day)
