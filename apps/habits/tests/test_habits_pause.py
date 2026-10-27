"""Pausing a habit (plan 2c): the pure rule over pauses, then set_pause and the recompute against Mongo."""

import sys
from datetime import date, timedelta
from types import SimpleNamespace

from server.sdk import AppContext

D = date(2026, 10, 5)
ZONE = "Asia/Ho_Chi_Minh"


def streaks():
    # Through sys.modules, as test_habits_streaks.py does: the loader imports the plugin once the app is up.
    return sys.modules["superin_apps.habits.service.streaks"]


def models():
    return sys.modules["superin_apps.habits.service.models"]


def day(offset: int) -> date:
    return D + timedelta(days=offset)


def span(first: int, last: int) -> list[date]:
    """Every day from D+first through D+last."""
    return [day(o) for o in range(first, last + 1)]


def pause(start: int, end: int | None = None):
    return models().Pause(start=day(start), end=None if end is None else day(end))


def _habit(run_len: int, run_end: date | None, *pauses) -> SimpleNamespace:
    return SimpleNamespace(run_len=run_len, run_end=run_end, pauses=list(pauses))


# runs ------------------------------------------------------------------------------------------------------------


async def test_runs_without_pauses_is_as_before(habits_client):
    days = span(-2, 0)
    assert streaks().runs(days) == streaks().runs(days, []) == (3, D, 3, 3)


async def test_a_fully_paused_gap_joins_the_runs(habits_client):
    # Ten days, three paused, then today: 10 + 1 = 11, counting check-in days only.
    days = [*span(-13, -4), D]
    assert streaks().runs(days, [pause(-3, 0)]) == (11, D, 11, 11)


async def test_a_partly_paused_gap_does_not_join(habits_client):
    days = [*span(-13, -4), D]
    assert streaks().runs(days, [pause(-3, -1)]) == (1, D, 10, 11)


async def test_a_pause_at_either_end_of_the_history_changes_nothing(habits_client):
    days = [*span(-13, -4), D]
    plain = streaks().runs(days)
    assert streaks().runs(days, [pause(-30, -14), pause(1)]) == plain == (1, D, 10, 11)


async def test_best_counts_the_joined_run(habits_client):
    # Five days, two paused, one day: a run of six. Then an unpaused gap and the latest run of four.
    days = [*span(-20, -16), day(-13), *span(-3, 0)]
    assert streaks().runs(days, [pause(-15, -13)]) == (4, D, 6, 10)


async def test_pauses_merge_before_the_gap_test(habits_client):
    # Fable gate item 1: two touching pauses, an overlapping one, and an empty one cover the gap together.
    days = [day(-5), D]
    touching = [pause(-4, -2), pause(-2, 0)]
    assert streaks().runs(days, touching).run_len == 2
    assert streaks().runs(days, [pause(-4, -1), pause(-3, 0), pause(-1, -1)]).run_len == 2
    assert streaks().runs(days, [pause(-4, -2), pause(-1, -1)]).run_len == 1


async def test_an_open_pause_covers_every_day_after_its_start(habits_client):
    assert streaks().runs([day(-400), D], [pause(-399)]).run_len == 2


async def test_a_check_in_on_a_paused_day_counts(habits_client):
    assert streaks().runs(span(-2, 0), [pause(-1, 1)]) == (3, D, 3, 3)


# paused_on and current_pause ---------------------------------------------------------------------------------------


async def test_a_pause_ending_today_does_not_cover_today(habits_client):
    paused_on = streaks().paused_on
    pauses = [pause(-3, 0)]
    assert [paused_on(pauses, day(o)) for o in (-4, -3, -1, 0)] == [False, True, True, False]
    assert paused_on([pause(-3)], day(400))


async def test_the_current_pause_covers_today_or_starts_later(habits_client):
    current = streaks().current_pause
    assert current([pause(-9, -5), pause(-2, 3)], D) == pause(-2, 3)
    assert current([pause(-9, -5), pause(1)], D) == pause(1)
    assert current([pause(-9, -5), pause(-3, 0)], D) is None
    assert current([], D) is None


# streak ------------------------------------------------------------------------------------------------------------


async def test_a_streak_lives_through_a_pause_over_yesterday_and_today(habits_client):
    streak = streaks().streak
    assert streak(_habit(5, day(-3), pause(-2)), D) == 5
    assert streak(_habit(5, day(-3), pause(-2, 1)), D) == 5


async def test_a_streak_lives_when_the_pause_ended_yesterday_and_today_is_unchecked(habits_client):
    assert streaks().streak(_habit(5, day(-4), pause(-3, 0)), D) == 5


async def test_the_resume_day_is_a_normal_day(habits_client):
    # Leaving the first day back unchecked kills the run the day after (Fable gate item 10).
    assert streaks().streak(_habit(5, day(-4), pause(-3, 0)), day(1)) == 0


async def test_an_unpaused_day_after_the_run_kills_the_streak(habits_client):
    assert streaks().streak(_habit(5, day(-4), pause(-3, -1)), D) == 0


async def test_pausing_today_does_not_revive_yesterdays_break(habits_client):
    # Ruling 2: yesterday unchecked and unpaused already broke the run; a pause from today rewrites no history.
    assert streaks().streak(_habit(5, day(-2), pause(0)), D) == 0


async def test_without_pauses_a_streak_is_as_before(habits_client):
    streak = streaks().streak
    assert streak(_habit(4, D), D) == 4
    assert streak(_habit(4, day(-1)), D) == 4
    assert streak(_habit(4, day(-2)), D) == 0
    assert streak(_habit(0, None), D) == 0


# set_pause against Mongo -------------------------------------------------------------------------------------------


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="habits", timezone=ZONE)


async def new_habit(c: AppContext, *pauses):
    habit = await streaks().create_habit(c, "Run")
    if pauses:
        habit = await c.repo(models().Habit).update(
            str(habit.id), models().to_mongo({"pauses": [p.model_dump() for p in pauses]})
        )
    return habit


async def stored(c: AppContext, habit):
    return await c.repo(models().Habit).get(str(habit.id))


async def test_pausing_appends_a_pause_from_today(habits_client, habits_user):
    c = ctx(habits_user)
    habit = await new_habit(c, pause(-9, -5))
    out = await streaks().set_pause(c, habit, D, True, None)
    assert out.pauses == [pause(-9, -5), pause(0)]
    assert (await stored(c, habit)).pauses == [pause(-9, -5), pause(0)]


async def test_pausing_with_resume_on_ends_the_pause_that_day(habits_client, habits_user):
    c = ctx(habits_user)
    out = await streaks().set_pause(c, await new_habit(c), D, True, day(7))
    assert out.pauses == [pause(0, 7)]


async def test_pausing_a_paused_habit_sets_the_end_and_without_resume_on_makes_it_open(habits_client, habits_user):
    c = ctx(habits_user)
    habit = await new_habit(c, pause(-2, 3))
    assert (await streaks().set_pause(c, habit, D, True, day(9))).pauses == [pause(-2, 9)]
    assert (await streaks().set_pause(c, habit, D, True, None)).pauses == [pause(-2)]


async def test_pausing_when_a_pause_starts_tomorrow_pulls_it_back_to_today(habits_client, habits_user):
    # The client's today ran a day ahead and stored a pause from tomorrow: pausing again must pause today.
    c = ctx(habits_user)
    out = await streaks().set_pause(c, await new_habit(c, pause(1)), D, True, day(5))
    assert out.pauses == [pause(0, 5)]
    assert streaks().paused_on(out.pauses, D)


async def test_resuming_ends_the_pause_today_and_today_is_active(habits_client, habits_user):
    c = ctx(habits_user)
    out = await streaks().set_pause(c, await new_habit(c, pause(-3)), D, False, None)
    assert out.pauses == [pause(-3, 0)]
    assert not streaks().paused_on(out.pauses, D)


async def test_resuming_a_pause_that_starts_today_or_later_removes_it(habits_client, habits_user):
    # Fable gate item 2: the client's today may be a day ahead, so a pause can start tomorrow; end=today would
    # put its end before its start.
    c = ctx(habits_user)
    for start in (0, 1):
        out = await streaks().set_pause(c, await new_habit(c, pause(-9, -5), pause(start)), D, False, None)
        assert out.pauses == [pause(-9, -5)], start


async def test_resuming_or_moving_with_no_current_pause_is_not_paused(habits_client, habits_user):
    c = ctx(habits_user)
    habit = await new_habit(c, pause(-9, 0))
    assert await streaks().set_pause(c, habit, D, False, None) == {"error": "not_paused"}
    assert await streaks().set_pause(c, habit, D, None, day(3)) == {"error": "not_paused"}
    assert (await stored(c, habit)).pauses == [pause(-9, 0)]


async def test_resume_on_alone_moves_the_day_back(habits_client, habits_user):
    c = ctx(habits_user)
    out = await streaks().set_pause(c, await new_habit(c, pause(-2, 3)), D, None, day(10))
    assert out.pauses == [pause(-2, 10)]


async def test_resume_on_must_be_after_today_and_never_comes_with_resuming(habits_client, habits_user):
    c = ctx(habits_user)
    habit = await new_habit(c, pause(-2))
    for paused, resume_on in ((True, D), (True, day(-1)), (None, D), (False, day(3))):
        out = await streaks().set_pause(c, habit, D, paused, resume_on)
        assert out == {"error": "invalid_resume_on"}, (paused, resume_on)
    assert (await stored(c, habit)).pauses == [pause(-2)]


async def test_the_fiftieth_pause_drops_the_oldest(habits_client, habits_user):
    c = ctx(habits_user)
    cap = streaks().PAUSES_CAP
    old = [pause(-200 + 2 * i, -199 + 2 * i) for i in range(cap)]
    out = await streaks().set_pause(c, await new_habit(c, *old), D, True, None)
    assert len(out.pauses) == cap == 50
    assert out.pauses == [*old[1:], pause(0)]


async def test_the_cap_never_cuts_a_live_run_joined_across_its_pauses(habits_client, habits_user):
    # A weekend pauser: a run joined across PAUSES_CAP one-day pauses keeps every one of them, and its streak.
    c = ctx(habits_user)
    cap = streaks().PAUSES_CAP
    habit = await new_habit(c, *(pause(-2 * i - 2, -2 * i - 1) for i in range(cap)))
    for i in range(cap + 1):
        habit = await streaks().add_day(c, habit, day(-2 * i - 1))
    assert habit.run_len == cap + 1

    out = await streaks().set_pause(c, habit, D, True, None)

    assert len(out.pauses) == cap + 1
    assert out.run_len == cap + 1


async def test_past_the_cap_only_pauses_before_the_live_run_are_dropped(habits_client, habits_user):
    c = ctx(habits_user)
    cap = streaks().PAUSES_CAP
    old = [pause(-300, -299), pause(-298, -297)]
    joins = [pause(-2 * i - 2, -2 * i - 1) for i in range(cap - 2)]
    habit = await new_habit(c, *old, *joins)
    for i in range(cap - 1):
        habit = await streaks().add_day(c, habit, day(-2 * i - 1))

    out = await streaks().set_pause(c, habit, D, True, None)

    # One over the cap: the oldest pause before the run goes; the other one before it stays, as do the run's own.
    assert len(out.pauses) == cap
    assert out.pauses[0] == pause(-298, -297)
    assert out.run_len == cap - 1


async def test_a_pause_change_recomputes_the_counters(habits_client, habits_user):
    c = ctx(habits_user)
    habit = await new_habit(c)
    for o in (-6, -5, -1):
        habit = await streaks().add_day(c, habit, day(o))
    assert (habit.run_len, habit.best) == (1, 2)
    # A past pause over the gap, written without a recompute: the next pause change rewrites the counters.
    habit = await c.repo(models().Habit).update(
        str(habit.id), models().to_mongo({"pauses": [pause(-4, -1).model_dump()]})
    )
    out = await streaks().set_pause(c, habit, D, True, None)
    assert (out.run_len, out.run_end, out.best, out.total) == (3, day(-1), 3, 3)
    assert streaks().streak(out, D) == 3


async def test_a_check_in_recomputes_with_the_pauses(habits_client, habits_user):
    c = ctx(habits_user)
    habit = await new_habit(c, pause(-2, 1))
    habit = await streaks().add_day(c, habit, day(-3))
    out = await streaks().add_day(c, habit, D)  # a paused day: it counts, and the gap before it is paused
    assert (out.run_len, out.best, out.total) == (2, 2, 2)
