import asyncio
from types import SimpleNamespace

import pytest
from pymongo.errors import DuplicateKeyError

from server import ratelimit
from server.errors import AppError
from server.ratelimit import RateCounter, consume


async def test_consume_increments_and_returns_usage(core_db):
    assert await consume("u1", "ai_chat", limit=3, window_seconds=60) == 1
    assert await consume("u1", "ai_chat", limit=3, window_seconds=60) == 2


async def test_consume_raises_once_the_limit_is_reached(core_db):
    for _ in range(2):
        await consume("u1", "ai_chat", limit=2, window_seconds=60)
    with pytest.raises(AppError) as excinfo:
        await consume("u1", "ai_chat", limit=2, window_seconds=60)
    assert excinfo.value.code == "rate_limited"
    assert excinfo.value.status_code == 429
    assert excinfo.value.params["limit"] == 2


async def test_the_refusal_says_when_this_window_resets(core_db, monkeypatch):
    # 100s into a 60s-aligned window: it resets at 120s, 20s from now.
    monkeypatch.setattr(ratelimit, "time", SimpleNamespace(time=lambda: 100.0))
    await consume("u1", "ai_chat", limit=1, window_seconds=60)
    with pytest.raises(AppError) as excinfo:
        await consume("u1", "ai_chat", limit=1, window_seconds=60)
    assert excinfo.value.params["resets_at"] == "1970-01-01T00:02:00+00:00"
    assert excinfo.value.params["retry_after_seconds"] == 20


async def test_try_consume_returns_false_without_raising_at_the_limit(core_db):
    assert await ratelimit.try_consume("u1", "notify", limit=2, window_seconds=86_400) is True
    assert await ratelimit.try_consume("u1", "notify", limit=2, window_seconds=86_400) is True
    assert await ratelimit.try_consume("u1", "notify", limit=2, window_seconds=86_400) is False


async def test_concurrent_consumers_cannot_exceed_the_limit(core_db):
    # The reason this module exists. Twenty callers race for five slots;
    # a read-then-write implementation lets more than five through.
    limit = 5
    results = await asyncio.gather(
        *(consume("u1", "ai_chat", limit=limit, window_seconds=60) for _ in range(20)),
        return_exceptions=True,
    )
    granted = [r for r in results if not isinstance(r, Exception)]
    refused = [r for r in results if isinstance(r, AppError)]
    assert len(granted) == limit
    assert len(refused) == 20 - limit
    # And the granted counts are exactly 1..limit with no duplicates, proving
    # each increment was atomic rather than several readers landing on one value.
    assert sorted(granted) == list(range(1, limit + 1))


async def test_buckets_and_users_are_independent(core_db):
    await consume("u1", "ai_chat", limit=1, window_seconds=60)
    # Same bucket, different user: unaffected.
    assert await consume("u2", "ai_chat", limit=1, window_seconds=60) == 1
    # Same user, different bucket: unaffected.
    assert await consume("u1", "login", limit=1, window_seconds=60) == 1


async def test_a_new_window_resets_the_count(core_db):
    await consume("u1", "ai_chat", limit=1, window_seconds=60)
    # Age the stored window so the next call falls into a fresh one.
    counter = await RateCounter.find_one(RateCounter.user_id == "u1")
    counter.window_key = "expired-window"
    await counter.save()
    assert await consume("u1", "ai_chat", limit=1, window_seconds=60) == 1


async def test_losing_the_cold_start_insert_race_is_not_a_refusal(core_db, monkeypatch):
    # Two upserts racing to create the same unique key: Mongo lets one insert
    # and raises E11000 on the other. The loser must retry as an update and
    # take slot 2, not report "at limit". Simulate the loss deterministically:
    # the first call performs the winner's insert, then raises as the loser.
    real = ratelimit.RateCounter.get_motor_collection()
    calls = 0

    async def lose_then_retry(query, update, **kwargs):
        nonlocal calls
        calls += 1
        if calls == 1:
            keys = {k: query[k] for k in ("user_id", "bucket", "window_key")}
            await real.insert_one({**keys, "used": 1, "expires_at": update["$setOnInsert"]["expires_at"]})
            raise DuplicateKeyError("E11000 simulated insert race")
        return await real.find_one_and_update(query, update, **kwargs)

    monkeypatch.setattr(
        ratelimit.RateCounter,
        "get_motor_collection",
        lambda: SimpleNamespace(find_one_and_update=lose_then_retry),
    )
    assert await ratelimit.consume("u1", "ai_chat", limit=5, window_seconds=60) == 2
    assert calls == 2


async def test_a_refund_gives_one_unit_back_and_never_goes_below_zero(core_db):
    await consume("u1", "ai_chat", limit=1, window_seconds=3600)
    await ratelimit.refund("u1", "ai_chat", window_seconds=3600)
    await ratelimit.refund("u1", "ai_chat", window_seconds=3600)
    assert (await ratelimit.usage("u1", "ai_chat", window_seconds=3600))[0] == 0
    # The unit is spendable again.
    assert await consume("u1", "ai_chat", limit=1, window_seconds=3600) == 1
