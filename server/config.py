from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="SUPERIN_", env_file=".env")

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

    # Cap on a tool result's serialized size before it goes into the model's
    # context (server/agent/dispatch.py). A tool can return an unbounded
    # list; feeding it all to the model costs money and can blow the window.
    tool_max_result_chars: int = 8_000

    # One cheap model for every user — premium buys more messages, not a
    # better model (spec section 5). Provider-prefixed so switching provider
    # is a config change: "openai:gpt-4o-mini", "groq:llama-3.1-8b-instant", …
    llm_model: str = "openai:gpt-4o-mini"
    llm_api_key: str = ""
    agent_max_rounds: int = 10
    agent_system_prompt: str = (
        "Bạn là trợ lý của Superin. Dùng tool khi cần thao tác dữ liệu của user. "
        "Trả lời ngắn gọn."
    )
