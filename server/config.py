import os

from dotenv import dotenv_values
from pydantic import AliasChoices, Field
from pydantic_settings import BaseSettings, SettingsConfigDict

# Populates os.environ from .env for code that reads the environment
# directly rather than through this class -- pydantic-ai's provider auth
# (OPENAI_API_KEY, GROQ_API_KEY, ...) is exactly that case (R-T7e). Runs
# once at import time, before Settings() is ever constructed.
#
# Deliberately NOT a bare `load_dotenv()`: that copies every key from .env
# into os.environ, including our own SUPERIN_-prefixed ones -- but pydantic-
# settings already loads those for Settings' own fields via
# `SettingsConfigDict(env_file=".env")` below, and it reads os.environ
# *first*, ahead of that file, regardless of the `_env_file` override a test
# uses to opt out of .env (see test_auth_config.py's
# `Settings(_env_file=None)`). A bare `load_dotenv()` would have promoted a
# local .env's SUPERIN_JWT_SECRET into a real environment variable and that
# test would start observing a developer's own local secret instead of the
# in-code default -- not what this fix was for. So only keys OUTSIDE our own
# prefix are copied, and only if nothing already set them (parity with
# load_dotenv()'s own default override=False: a real environment variable
# always wins over .env).
#
# The literal path ".env" (not a bare `dotenv_values()`), so this resolves
# the same way `SettingsConfigDict(env_file=".env")` below does: relative to
# the process cwd. `dotenv_values()`'s own default instead walks up from
# *this module's file*, which always finds the repo-root .env regardless of
# cwd -- the two would silently disagree (provider key loaded, SUPERIN_
# config not, or vice versa) whenever the process cwd isn't the repo root
# (fix round 2, C1/N2).
_DOTENV = dotenv_values(".env")

for _key, _value in _DOTENV.items():
    if _value is not None and not _key.startswith("SUPERIN_") and _key not in os.environ:
        os.environ[_key] = _value


class Settings(BaseSettings):
    # extra="ignore": pydantic-settings reads EVERY key out of .env, not just
    # SUPERIN_-prefixed ones, and rejects unknown keys by default. Without
    # this, a .env holding a provider key (OPENAI_API_KEY, per .env.example
    # and R-T7e) makes Settings() itself raise `extra_forbidden` -- taking
    # down create_app, the test suite and codegen alike (fix round 2, N1).
    model_config = SettingsConfigDict(env_prefix="SUPERIN_", env_file=".env", extra="ignore")

    mongodb_uri: str = "mongodb://localhost:27017"
    mongo_db: str = "superin"
    debug_endpoints: bool = False
    log_level: str = "INFO"
    log_json: bool = True

    # Motor defaults to 30s server selection and an unbounded socket timeout,
    # which lets one unreachable primary or one hung socket tie up a worker.
    mongo_server_selection_timeout_ms: int = 5_000
    mongo_connect_timeout_ms: int = 5_000
    mongo_socket_timeout_ms: int = 10_000

    # Empty means deny: no CORS middleware is installed at all. Set explicit
    # origins to enable it — never "*", which with credentials is an open door.
    cors_origins: list[str] = []

    # The kill switch a superapp needs and this one lacked: a mini-app's code
    # ships inside the APK, so a plugin that turns out to be broken cannot be
    # withdrawn by releasing a new client — users update on their own schedule.
    # An app named here is never even imported (see server/loader.py), so it
    # leaves the store catalogue, refuses install, drops out of the agent's
    # toolset and vanishes from the Apps tab, and its routes stop existing.
    # Strong enough to disable a plugin whose service module raises at import,
    # which would otherwise take the whole server down with it.
    disabled_apps: list[str] = []

    # Cap on a tool result's serialized size before it goes into the model's
    # context (server/agent/dispatch.py). A tool can return an unbounded
    # list; feeding it all to the model costs money and can blow the window.
    tool_max_result_chars: int = 8_000

    # One cheap model for every user — premium buys more messages, not a
    # better model (spec section 5). Provider-prefixed so switching provider
    # is a config change: "deepseek:deepseek-chat", "openai:gpt-4o-mini",
    # "groq:llama-3.1-8b-instant", …
    #
    # DeepSeek stays the default, decided 2026-09-06 after sub-project 2d
    # raised it: the target market is overseas, so chat content from EU users
    # crosses to a China-based processor, which is a GDPR Chapter V transfer
    # question rather than a preference. Accepted knowingly, and the cost of
    # revisiting it is one string — nothing selects a model by tier, and the
    # provider's key is exported from `llm_api_key` below, so no code branches
    # on the vendor. What a launch still needs is the paperwork side (a
    # processor agreement and transfer mechanism, plus the privacy notice
    # naming the processor), which is not repo work.
    llm_model: str = "deepseek:deepseek-chat"

    # ONE key for whichever provider llm_model names, rather than making the
    # operator learn that provider's own variable name. Task 7 deleted an
    # earlier `llm_api_key` because nothing read it (R-T7e) — a config knob
    # that lies is worse than none. This one is read: `create_app` exports it
    # as the provider's conventional `<PROVIDER>_API_KEY` before resolving the
    # model, which is the name every pydantic-ai provider looks for
    # (DEEPSEEK_API_KEY, OPENAI_API_KEY, GROQ_API_KEY, …). So the finding that
    # killed the old field stands; only the remedy changed.
    #
    # Accepts the bare `LLM_API_KEY` as well as the prefixed form: it names a
    # third party's credential rather than a superin setting, and an operator
    # holding a DeepSeek key should not have to discover our prefix to use it.
    llm_api_key: str = Field(
        default="",
        validation_alias=AliasChoices("SUPERIN_LLM_API_KEY", "LLM_API_KEY"),
    )
    agent_max_rounds: int = 10
    # English, and not because the users are: this is model-facing text, like the
    # tool names and descriptions it sits beside, and English is the language the
    # tool schemas and every provider's own documentation are written in. What the
    # *user* reads is decided by the next line, not by this one.
    #
    # Mirroring the user's own language beats sending the client's locale up: the
    # model already has the user's message, so this needs no extra data path. The one
    # weakness is a first message too short to identify ("hi"), which fixes itself on
    # the following turn. If that ever matters, the upgrade is an Accept-Language
    # header from PlatformHttp injected here -- not built until it does.
    #
    # Markdown is welcome: the client renders it (ChatScreen's assistant bubbles), so
    # lists and emphasis are how a reply stays readable rather than noise on the
    # screen. Kept modest deliberately — a chat bubble is narrow, so headings and
    # tables read worse there than plain paragraphs.
    agent_system_prompt: str = (
        "You are Superin's assistant. Use the available tools whenever the user "
        "wants to read or change their own data. "
        "Always reply in the same language the user wrote to you in. "
        "Keep answers short. Light Markdown is fine where it genuinely helps "
        "readability (bold, bullet lists, inline code); avoid headings and tables, "
        "because a chat bubble is narrow."
    )

    # Auth (sub-project 3). Blank secret is intentional: the auth service
    # refuses to run without a real SUPERIN_JWT_SECRET, so nothing ships a
    # baked-in signing key. Access token stays short; entitlement is re-read
    # from the DB on every request, so a stale access token cannot retain a
    # cancelled subscription's access.
    jwt_secret: str = ""
    jwt_access_ttl_seconds: int = 900          # 15 minutes
    jwt_refresh_ttl_seconds: int = 30 * 24 * 3600
    google_client_id: str = ""

    # AI-message quota per calendar-ish month, by entitlement tier.
    quota_free_monthly: int = 100
    quota_premium_monthly: int = 2_000

    # Dev-only: when true, POST /v1/billing/verify grants a premium
    # entitlement without calling the real Google Play Developer API. MUST be
    # false in any real deployment (the default enforces that).
    billing_stub_enabled: bool = False


def unknown_dotenv_keys() -> list[str]:
    """`SUPERIN_`-prefixed keys in .env that match no field on Settings.

    `extra="ignore"` above is what lets a provider key live in .env, but it
    bought that at a real cost: a MISSPELLED setting of ours used to raise
    `extra_forbidden` and now loads the default in silence. Getting
    SUPERIN_QUOTA_PREMIUM_MONTHLY wrong would quietly meter every premium
    user at the free limit, which is exactly the class of bug this project
    cannot afford to discover in production. So the check comes back, scoped
    to our own prefix -- a warning rather than a hard failure, because
    unlike the old behaviour it must never be able to stop a server booting
    over a stale line in someone's local .env. Only .env is checked; a
    misspelled real environment variable was never caught, before or now.
    """
    known = {f"SUPERIN_{name.upper()}" for name in Settings.model_fields}
    return sorted(k for k in _DOTENV if k.startswith("SUPERIN_") and k.upper() not in known)
