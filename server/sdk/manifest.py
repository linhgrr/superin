import tomllib
from pathlib import Path

from pydantic import BaseModel


class AppManifest(BaseModel):
    id: str
    name: str
    description: str
    icon: str = "📦"
    premium: bool = False


def load_manifest(app_dir: Path) -> AppManifest:
    raw = (app_dir / "app.toml").read_bytes()
    return AppManifest.model_validate(tomllib.loads(raw.decode("utf-8")))
