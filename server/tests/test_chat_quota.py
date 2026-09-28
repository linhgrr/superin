import asyncio
from datetime import UTC, datetime, timedelta
from types import SimpleNamespace

import pytest

from server.agent.protocol import ChatRequest
from server.agent.quota import chat_quota
from server.config import Settings
from server.entitlements import Entitlement
from server.errors import AppError
from server.ratelimit import consume
from server.sdk import AppContext, utc_now


async def _run(dep, settings, user_id):
    """Call the dependency directly, the way pytest calls it once FastAPI's
    own DI is out of the picture: a fake `Request` carrying only what
    `chat_quota` reads (`request.app.state.settings`), a validated body (the
    dependency now declares one — see quota.py's docstring — so this stands
    in for what FastAPI would have parsed), and a hand-built `AppContext`
    standing in for what `get_app_context` would have verified from a bearer
    token."""
    request = SimpleNamespace(app=SimpleNamespace(state=SimpleNamespace(settings=settings)))
    return await dep(request, ChatRequest(message="hi"), AppContext(user_id=user_id))


async def test_a_turn_within_quota_passes(core_db):
    settings = Settings(quota_free_monthly=2)
    ctx = await _run(chat_quota, settings, "u1")
    assert ctx.user_id == "u1"


async def test_the_turn_past_quota_is_a_429_with_the_limit_in_params(core_db):
    settings = Settings(quota_free_monthly=1)
    await _run(chat_quota, settings, "u1")
    with pytest.raises(AppError) as excinfo:
        await _run(chat_quota, settings, "u1")
    assert excinfo.value.code == "quota_exceeded"
    assert excinfo.value.status_code == 429
    # The app shows a paywall; the limit and the reset are what it displays.
    assert excinfo.value.params["limit"] == 1
    assert datetime.fromisoformat(excinfo.value.params["resets_at"]) > datetime.now(UTC)


async def test_quota_is_per_user(core_db):
    settings = Settings(quota_free_monthly=1)
    await _run(chat_quota, settings, "u1")
    await _run(chat_quota, settings, "u2")  # must not raise


async def test_parallel_turns_cannot_exceed_the_limit(core_db):
    # The reason the check and the increment are one atomic update.
    settings = Settings(quota_free_monthly=3)
    results = await asyncio.gather(
        *(_run(chat_quota, settings, "u1") for _ in range(10)),
        return_exceptions=True,
    )
    granted = [r for r in results if not isinstance(r, Exception)]
    assert len(granted) == 3


async def test_the_chat_bucket_is_separate_from_other_buckets(core_db):
    settings = Settings(quota_free_monthly=1)
    await consume("u1", "some_other_bucket", limit=1, window_seconds=60)
    await _run(chat_quota, settings, "u1")  # must not raise


async def test_premium_tier_gets_the_higher_limit(core_db):
    settings = Settings(quota_free_monthly=1, quota_premium_monthly=3)
    await Entitlement(user_id="u1", premium_until=utc_now() + timedelta(days=30)).insert()
    for _ in range(3):
        await _run(chat_quota, settings, "u1")  # would fail at 2 on the free tier


async def test_downgrade_takes_effect_immediately(core_db):
    """A lapsed premium subscription must lose the higher limit at once, not
    on a cached value from an earlier read."""
    settings = Settings(quota_free_monthly=1, quota_premium_monthly=5)
    await Entitlement(user_id="u1", premium_until=utc_now() + timedelta(days=30)).insert()
    for _ in range(3):
        await _run(chat_quota, settings, "u1")  # premium: well under 5

    await Entitlement.find(Entitlement.user_id == "u1").delete()

    with pytest.raises(AppError) as excinfo:
        await _run(chat_quota, settings, "u1")  # already used 3 this window
    assert excinfo.value.code == "quota_exceeded"
    assert excinfo.value.params["limit"] == 1  # the free ceiling, applied at once
