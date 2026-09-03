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
