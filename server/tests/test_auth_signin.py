from server.auth.service import sign_in_with_google
from server.auth.tokens import verify_access_token
from server.config import Settings
from server.models import User

SETTINGS = Settings(jwt_secret="s3cr3t", google_client_id="cid", quota_free_monthly=100)


def _verifier(sub, email, verified=True):
    def verify(token, request, audience):
        return {"sub": sub, "email": email, "email_verified": verified, "aud": "cid"}

    return verify


async def test_first_sign_in_creates_user_and_issues_tokens(core_db):
    pair = await sign_in_with_google("tok", SETTINGS, device_id=None, _verifier=_verifier("g-1", "a@b.com"))
    assert verify_access_token(pair.access_token, "s3cr3t")
    u = await User.find_one(User.google_sub == "g-1")
    assert u is not None and u.email_normalized == "a@b.com"
    assert pair.user_id == str(u.id)


async def test_returning_user_is_matched_by_sub_not_email(core_db):
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "old@b.com"))
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "new@b.com"))
    assert await User.find(User.google_sub == "g-1").count() == 1
    u = await User.find_one(User.google_sub == "g-1")
    assert u.email_normalized == "new@b.com"  # email updated, no conflict


async def test_email_change_conflict_keeps_old_email_no_merge(core_db):
    # Another user already owns new@b.com.
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-other", "new@b.com"))
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "old@b.com"))
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "new@b.com"))
    u = await User.find_one(User.google_sub == "g-1")
    assert u.email_normalized == "old@b.com"  # kept; never merged onto g-other
    assert await User.find(User.google_sub == "g-other").count() == 1
