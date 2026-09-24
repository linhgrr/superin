import tomllib
from pathlib import Path

from pydantic import BaseModel, ConfigDict, Field


class AppManifest(BaseModel):
    # `premuim = true` or a leftover `description` must fail the boot, the same
    # way unknown_dotenv_keys guards .env: a typo here silently changes what a
    # plugin is entitled to.
    model_config = ConfigDict(extra="forbid")

    id: str
    # A product name, not prose: "Todo", "Notes". App stores do not translate one,
    # and this is the one string the backend still serves for display. Its
    # description used to live here too and did not survive the same argument --
    # a sentence has a language, so it belongs in the plugin's own string
    # resources behind `AppEntry.descriptionRes`.
    name: str
    icon: str = "📦"
    # App-side half of the entitlement model: premium buys a higher chat quota
    # and access to premium mini-apps. Enforced server-side by
    # `server/entitlements.py`'s `require_entitled`, which both the install
    # route and every premium app's own routes go through, so a cancelled
    # subscription loses access immediately rather than at the next install.
    # The client-side value is display-only (it routes to the purchase
    # screen), never trusted without that check. Lives here rather than in the
    # DB because apps are file-declared plugins.
    premium: bool = False
    # Persistent collections owned by the plugin. This inventory remains
    # readable even when the plugin code is disabled or cannot be imported.
    collections: list[str] = Field(default_factory=list)
    # This app may send proactive pushes -- through TRIGGERS or AppContext.schedule --
    # so it gets a per-app toggle in /v1/notifications/prefs. The loader refuses an app
    # that exports TRIGGERS without it, so the prefs list cannot silently miss one.
    notifications: bool = False


def load_manifest(app_dir: Path) -> AppManifest:
    raw = (app_dir / "app.toml").read_bytes()
    return AppManifest.model_validate(tomllib.loads(raw.decode("utf-8")))
