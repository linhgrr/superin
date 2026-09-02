from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="SUPERIN_", env_file=".env")

    mongodb_uri: str = "mongodb://localhost:27017"
    mongo_db: str = "superin"
    debug_endpoints: bool = False
    log_level: str = "INFO"
    log_json: bool = True
