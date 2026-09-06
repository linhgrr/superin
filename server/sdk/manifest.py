import tomllib
from pathlib import Path

from pydantic import BaseModel, ConfigDict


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
    # resources behind `AppEntry.descriptionRes` (sub-project 2d). Spec §4b rule 1.
    name: str
    icon: str = "📦"
    # App-side half of the two-part entitlement model (spec §5, "Entitlement
    # — chuẩn production, chống vượt quyền"): premium = higher chat quota +
    # premium mini-apps. Inert until SP3, which gates it server-side —
    # POST /store/apps/{id}/install and a premium app's own routes must check
    # `manifest.premium and not entitlements.premium_apps → 403`, with a
    # mandatory privilege-escalation test. The client-side value is display-
    # only (routes to the purchase screen); never trusted without the server
    # check. Lives here, not in the DB, because apps are file-declared plugins.
    premium: bool = False


def load_manifest(app_dir: Path) -> AppManifest:
    raw = (app_dir / "app.toml").read_bytes()
    return AppManifest.model_validate(tomllib.loads(raw.decode("utf-8")))
