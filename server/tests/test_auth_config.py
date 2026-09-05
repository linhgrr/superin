import os

from server import config
from server.config import Settings


def test_auth_settings_have_safe_defaults():
    s = Settings(_env_file=None)  # in-code defaults, not a developer's local .env
    # A blank signing secret must never silently sign real tokens; the auth
    # service refuses to start on it (Task 3), but the default is blank so a
    # real value must be provided by env, not baked into the image.
    assert s.jwt_secret == ""
    assert 0 < s.jwt_access_ttl_seconds <= 3600      # short access token
    assert s.jwt_refresh_ttl_seconds >= 7 * 24 * 3600
    assert s.google_client_id == ""
    assert s.quota_free_monthly > 0
    assert s.quota_premium_monthly > s.quota_free_monthly
    # Stub billing must default OFF so a real deployment cannot accidentally
    # grant free premium; local/dev turns it on explicitly.
    assert s.billing_stub_enabled is False


def test_settings_ignores_non_superin_keys_in_env_file(tmp_path):
    # N1 (fix round 2, blocking): a .env written exactly per .env.example's
    # own instructions -- SUPERIN_ keys plus a bare provider key such as
    # OPENAI_API_KEY (R-T7e) -- used to make Settings() itself raise
    # `extra_forbidden`, since pydantic-settings reads EVERY key out of a
    # dotenv file, not just SUPERIN_-prefixed ones, and rejects unknown keys
    # by default. That took down every entrypoint: create_app, the test
    # suite, codegen. It was invisible until now because the repo's own real
    # .env happens to hold nothing but SUPERIN_ keys, so this exact path had
    # never actually run against a real non-prefixed key.
    env_file = tmp_path / ".env"
    env_file.write_text("SUPERIN_MONGO_DB=isolated_test_db\nOPENAI_API_KEY=sk-fake-not-real\n")
    s = Settings(_env_file=str(env_file))
    assert s.mongo_db == "isolated_test_db"


def test_misspelled_superin_key_in_env_file_is_still_reported(monkeypatch):
    # The cost of the `extra="ignore"` above: a misspelled setting of ours no
    # longer raises `extra_forbidden`, it loads the default in silence --
    # SUPERIN_QUOTA_PREMIUM_MONTHLY typo'd would meter every premium user at
    # the free limit and nothing would say so. `unknown_dotenv_keys()` puts
    # that check back as a startup warning, scoped to our own prefix so a
    # provider key stays legal.
    monkeypatch.setattr(
        config,
        "_DOTENV",
        {
            "SUPERIN_MONGO_DB": "fine",
            "SUPERIN_QUOTA_PREMIUM_MONTLY": "2000",  # typo: MONTLY
            "OPENAI_API_KEY": "sk-fake-not-real",
        },
    )
    assert config.unknown_dotenv_keys() == ["SUPERIN_QUOTA_PREMIUM_MONTLY"]


def test_llm_api_key_accepts_the_bare_and_prefixed_names(monkeypatch):
    # It names a third party's credential, not a superin setting, so an operator
    # holding a DeepSeek key should not have to discover our SUPERIN_ prefix.
    monkeypatch.setenv("LLM_API_KEY", "bare-form")
    assert Settings(_env_file=None).llm_api_key == "bare-form"

    monkeypatch.setenv("SUPERIN_LLM_API_KEY", "prefixed-form")
    assert Settings(_env_file=None).llm_api_key == "prefixed-form"


def test_llm_api_key_is_exported_under_the_name_the_provider_reads(monkeypatch):
    # The whole point of re-introducing this setting after R-T7e deleted it as
    # dead config: it must actually reach the provider. pydantic-ai's
    # DeepSeekProvider reads DEEPSEEK_API_KEY and nothing else, so create_app
    # deriving that name from the model prefix is what makes one LLM_API_KEY
    # work for whichever provider llm_model names.
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS

    monkeypatch.delenv("DEEPSEEK_API_KEY", raising=False)
    settings = Settings(
        _env_file=None,
        jwt_secret="s",
        llm_model="deepseek:deepseek-chat",
        llm_api_key="k-from-settings",
    )
    create_app(settings=settings, apps_dir=FIXTURE_APPS)
    assert os.environ["DEEPSEEK_API_KEY"] == "k-from-settings"


def test_a_real_provider_env_var_outranks_our_setting(monkeypatch):
    # setdefault, not assignment: an operator who has already exported the
    # provider's own variable must not have it silently replaced.
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS

    monkeypatch.setenv("DEEPSEEK_API_KEY", "already-in-the-environment")
    create_app(
        settings=Settings(
            _env_file=None,
            jwt_secret="s",
            llm_model="deepseek:deepseek-chat",
            llm_api_key="k-from-settings",
        ),
        apps_dir=FIXTURE_APPS,
    )
    assert os.environ["DEEPSEEK_API_KEY"] == "already-in-the-environment"


def test_auth_libs_importable():
    import jwt  # PyJWT
    from google.oauth2 import id_token  # google-auth

    assert hasattr(jwt, "encode") and hasattr(jwt, "decode")
    assert hasattr(id_token, "verify_oauth2_token")
