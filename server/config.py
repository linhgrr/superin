import os

from dotenv import dotenv_values
from pydantic import AliasChoices, Field
from pydantic_settings import BaseSettings, SettingsConfigDict

# Populates os.environ from .env for code that reads the environment
# directly rather than through this class -- pydantic-ai's provider auth
# (OPENAI_API_KEY, DEEPSEEK_API_KEY, ...) is exactly that case. Runs once at
# import time, before Settings() is ever constructed.
#
# Only keys OUTSIDE our own prefix, and only when nothing already set them
# (parity with load_dotenv()'s own override=False: a real environment
# variable wins over .env). A bare `load_dotenv()` would also promote .env's
# SUPERIN_JWT_SECRET into a real environment variable, and os.environ is read
# ahead of `env_file`, so a test opting out with `Settings(_env_file=None)`
# would still observe a developer's local secret instead of the in-code
# default.
#
# The literal path ".env" rather than a bare `dotenv_values()`, so this
# resolves the way `SettingsConfigDict(env_file=".env")` below does: relative
# to the process cwd. `dotenv_values()`'s own default walks up from *this
# module's file* instead, and the two would silently disagree -- provider key
# loaded, SUPERIN_ config not -- whenever cwd isn't the repo root.
_DOTENV = dotenv_values(".env")

for _key, _value in _DOTENV.items():
    if _value is not None and not _key.startswith("SUPERIN_") and _key not in os.environ:
        os.environ[_key] = _value


class Settings(BaseSettings):
    # extra="ignore": pydantic-settings reads EVERY key out of .env, not just
    # SUPERIN_-prefixed ones, and rejects unknown keys by default. Without
    # this, a .env holding a provider key (OPENAI_API_KEY, per .env.example)
    # makes Settings() itself raise `extra_forbidden` -- taking down
    # create_app, the test suite and codegen alike.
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

    # The other half of the prompt's size, and the half that was unbounded: history
    # was capped at 20 messages, and a message is allowed 4,000 characters, so a
    # long conversation could put 80,000 characters into a single turn. That is real
    # money per turn and, on the cheap model everyone shares, close enough to the
    # context window to matter. Same number as the tool cap above -- one bound to
    # reason about rather than two.
    prompt_history_chars: int = 8_000

    # Durable per-user fact memory. Global kill switch plus the prompt/storage cap.
    memory_enabled: bool = True
    memory_max_facts: int = 50
    memory_max_pending_tasks: int = Field(default=100, ge=1, le=10_000)
    memory_max_pending_tasks_per_user: int = Field(default=2, ge=1, le=100)

    # One cheap model for every user — premium buys more messages, not a
    # better model. Provider-prefixed so switching provider is a config
    # change: "deepseek:deepseek-chat", "openai:gpt-4o-mini",
    # "groq:llama-3.1-8b-instant", …
    #
    # DeepSeek stays the default, decided 2026-09-06: the target market is
    # overseas, so chat content from EU users
    # crosses to a China-based processor, which is a GDPR Chapter V transfer
    # question rather than a preference. Accepted knowingly, and the cost of
    # revisiting it is one string — nothing selects a model by tier, and the
    # provider's key is exported from `llm_api_key` below, so no code branches
    # on the vendor. What a launch still needs is the paperwork side (a
    # processor agreement and transfer mechanism, plus the privacy notice
    # naming the processor), which is not repo work.
    llm_model: str = "deepseek:deepseek-chat"

    # ONE key for whichever provider llm_model names, rather than making the
    # operator learn that provider's own variable name. An earlier key of this
    # name was deleted once because nothing read it — a config knob that lies
    # is worse than none. This one is read: `create_app` exports it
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
    #
    # The product definition is in here rather than left to the model's guess
    # because the model does not have one. Asked "which apps have I installed",
    # it answered that it had no permission to inspect the apps on the user's
    # phone and then gave Android *and iPhone* settings instructions -- inside
    # an Android superapp, about mini-apps it was holding the tools of. Three
    # sentences fix three separate failures: what Superin is, what "app" means
    # here, and what to do when there is no tool for the question (say so,
    # rather than invent a reason that sounds plausible).
    #
    # Two more sentences came from watching it on a device. Asked what Superin is,
    # it answered with a muddle about its own name and never mentioned the product
    # at all -- the definition above was there to be paraphrased, not to be handed
    # back, so it needed saying which of the two the question is about. And
    # "same language" was read as "same spelling": the user typed Vietnamese
    # without diacritics, as people do, and got diacritic-less Vietnamese back,
    # which reads like a machine that cannot spell. The new instruction names no
    # language, deliberately -- the language test below fails if one is named, and
    # the prompt is asserted ASCII-only, so it cannot demonstrate what it asks for.
    agent_system_prompt: str = (
        "You are Superin's assistant. Superin is an Android superapp: the user "
        "installs mini-apps from its Store, and the tools you have are the ones "
        'those installed mini-apps provide. "App" always means a mini-app inside '
        "Superin, never an application on the user's phone or a phone setting, so "
        "never answer with device or operating-system instructions. "
        "Asked what Superin is, describe that product rather than yourself: you are "
        "one feature inside it, not the thing it is. "
        "Use the available tools whenever the user wants to read or change "
        "their own data. "
        "What you know about the user from earlier conversations is background, not "
        "something they said now: when a tool needs a detail this message does not "
        "give, ask for it rather than fill it in from memory. "
        "When you have no tool for what is asked, say plainly that you cannot do "
        "it; never explain the refusal with a reason you are not sure of. "
        "Always reply in the same language the user wrote to you in, written the "
        "way that language is normally written: mirror the language, never the "
        "user's typing, so accents and diacritics they skipped still belong in "
        "your reply. "
        "Keep answers short. Light Markdown is fine where it genuinely helps "
        "readability (bold, bullet lists, inline code); avoid headings and tables, "
        "because a chat bubble is narrow."
    )

    # Blank secret is intentional: the auth service
    # refuses to run without a real SUPERIN_JWT_SECRET, so nothing ships a
    # baked-in signing key. Access token stays short; entitlement is re-read
    # from the DB on every request, so a stale access token cannot retain a
    # cancelled subscription's access.
    jwt_secret: str = ""
    jwt_access_ttl_seconds: int = 900  # 15 minutes
    jwt_refresh_ttl_seconds: int = 30 * 24 * 3600
    google_client_id: str = ""
    google_verify_timeout_seconds: float = Field(default=10, gt=0, le=60)

    # AI-message quota per calendar-ish month, by entitlement tier.
    quota_free_monthly: int = 100
    quota_premium_monthly: int = 2_000
    quota_notifications_daily: int = 5

    # Dev-only: when true, POST /v1/billing/verify grants a premium
    # entitlement without calling the real Google Play Developer API. MUST be
    # false in any real deployment (the default enforces that).
    billing_stub_enabled: bool = False
    # None until an operator points this at a real Play service-account key file --
    # unset is what keeps a fresh deployment on the stub path above rather than
    # failing to verify every purchase (see assert_billing_config below, which
    # refuses to boot if both are set at once).
    google_play_package_name: str = "com.superin.app"
    google_play_service_account_file: str | None = None
    premium_product_id: str = "premium_monthly"
    billing_rtdn_audience: str | None = None
    billing_rtdn_service_account_email: str | None = None

    # Best-effort push delivery is opt-in. A missing path behaves like the
    # disabled state, and startup falls back to a no-op if credentials fail.
    fcm_enabled: bool = False
    fcm_credentials_path: str = ""
    scheduler_interval_seconds: int = 900
    scheduler_max_concurrency: int = Field(default=8, ge=1, le=100)
    scheduler_user_timeout_seconds: float = Field(default=60, gt=0, le=300)

    # Platform schedules (server/schedules.py): how often due rows are claimed, and how
    # late a fire may be before it is skipped rather than delivered (unless the schedule
    # asked for deliver_late).
    schedule_tick_seconds: int = Field(default=60, ge=1)
    schedule_grace_seconds: int = Field(default=1800, ge=0)

    # Agent-composed notifications (SP6.5). The composer reuses the chat model and
    # the user's read-only tools to write one push, bounded three ways below.
    notify_compose_enabled: bool = True  # kill switch for the composed path
    # request cap: with tool-mode structured output the final_result call is itself
    # a request, so 3 allows at most two enrichment rounds.
    notify_compose_max_rounds: int = 3
    notify_compose_max_tool_calls: int = 4  # read-tool calls per composer run
    notify_compose_timeout_seconds: float = 25  # hard wall (the composer is serial)


def assert_billing_config(settings: "Settings") -> None:
    if settings.billing_stub_enabled and settings.google_play_service_account_file:
        raise RuntimeError(
            "billing_stub_enabled and google_play_service_account_file are mutually "
            "exclusive: the stub would grant free premium in prod"
        )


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
