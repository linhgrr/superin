from server.models import User


def test_user_supports_google_identity_fields(core_db):
    # Beanie's Document.__init__ calls get_motor_collection(), which raises
    # CollectionWasNotInitialized without init_beanie having run — hence the
    # core_db fixture rather than a bare construction, per the brief's note
    # that this is a real gap only if it isn't an init/API-shape issue.
    u = User(google_sub="sub-123", email_normalized="a@b.com", email_original="A@b.com")
    assert u.google_sub == "sub-123"
    assert u.device_id is None  # no longer required


def test_google_sub_index_is_unique_and_sparse():
    # Sparse: many device-only users (google_sub=None) must not collide on a
    # unique index over a null field.
    # User.Settings.indexes (not get_settings().indexes) — get_settings()
    # raises CollectionWasNotInitialized until init_beanie has run against a
    # real db, which this unit test has no reason to spin up.
    names = {tuple(k for k, _ in ix.document["key"].items()): ix.document
             for ix in User.Settings.indexes}
    gsub = names[("google_sub",)]
    assert gsub.get("unique") is True
    assert gsub.get("sparse") is True
