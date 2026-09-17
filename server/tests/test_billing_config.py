import pytest

from server.config import Settings, assert_billing_config


def test_defaults():
    s = Settings()
    assert s.premium_product_id == "premium_monthly"
    assert s.google_play_package_name == "com.superin.app"
    assert s.google_play_service_account_file is None


def test_stub_and_real_together_is_refused():
    s = Settings(billing_stub_enabled=True, google_play_service_account_file="/x.json")
    with pytest.raises(RuntimeError):
        assert_billing_config(s)


def test_stub_only_ok():
    assert assert_billing_config(Settings(billing_stub_enabled=True)) is None
