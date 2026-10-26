"""Fetch the design's licensed assets: Inter, and the Material Symbols Rounded
the screens use, converted to Android VectorDrawables.

Kept in the repo rather than run once and forgotten: the fonts are OFL-licensed,
so where they came from is part of complying with the licence, and the icon set
changes whenever a screen starts using a new glyph.

Material Symbols SVGs use viewBox "0 -960 960 960" — a 960x960 canvas whose
origin sits at the *bottom* left. A VectorDrawable viewport has no negative
origin, so the path is wrapped in a group translated down by 960 instead.

Run:  uv run python tools/assets/fetch_design_assets.py
"""

import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SDK = ROOT / "platform/android/sdk/src/main"

FONT_URL = "https://raw.githubusercontent.com/google/fonts/main/ofl/inter/Inter%5Bopsz,wght%5D.ttf"
LICENSE_URL = "https://raw.githubusercontent.com/google/fonts/main/ofl/inter/OFL.txt"
SYMBOL_URL = "https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/{n}/{style}/24px.svg"

# The four tab icons' selected state (spec §9: filled when selected), written beside
# their outlined twins as superin_ic_<name>_filled.
FILLED = ["chat", "storefront", "apps", "account_circle"]

ICONS = [
    "chat",
    "storefront",
    "apps",
    "account_circle",
    "arrow_back",
    "more_vert",
    "send",
    "open_in_new",
    "check_circle",
    "progress_activity",
    "add_task",
    "extension",
    "auto_awesome",
    "delete",
    "logout",
    "error",
    "history",
    "add_comment",
    "content_copy",
    "flag",
    "sync",
    "expand_more",
    "add",
    "remove",
    "chevron_left",
    "chevron_right",
    "search",
    "mic",
    "close",
    "more_horiz",
    "add_circle",
    "notifications_off",
    "check",
    "hourglass_empty",
]

# Icons a plugin owns rather than the SDK: an app's own identity, shipped in its
# own module and named for the `<app_id>_` resource prefix superin.plugin-ui sets,
# so it cannot collide with a shell or SDK resource. Keyed by the file it writes
# because that path -- module included -- is the point.
PLUGIN_ICONS = {
    "apps/todo/ui/src/main/res/drawable/todo_ic_app.xml": "task_alt",
    "apps/reminders/ui/src/main/res/drawable/reminders_ic_app.xml": "alarm",
    "apps/notes/ui/src/main/res/drawable/notes_ic_app.xml": "sticky_note_2",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_app.xml": "account_balance_wallet",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_food.xml": "restaurant",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_transport.xml": "directions_car",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_shopping.xml": "shopping_bag",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_bills.xml": "receipt_long",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_entertainment.xml": "movie",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_health.xml": "health_and_safety",
    "apps/expenses/ui/src/main/res/drawable/expenses_ic_other.xml": "category",
    "apps/habits/ui/src/main/res/drawable/habits_ic_app.xml": "local_fire_department",
    "apps/habits/ui/src/main/res/drawable/habits_ic_check.xml": "check",
    "apps/journal/ui/src/main/res/drawable/journal_ic_app.xml": "auto_stories",
    "apps/journal/ui/src/main/res/drawable/journal_ic_great.xml": "sentiment_very_satisfied",
    "apps/journal/ui/src/main/res/drawable/journal_ic_good.xml": "sentiment_satisfied",
    "apps/journal/ui/src/main/res/drawable/journal_ic_okay.xml": "sentiment_neutral",
    "apps/journal/ui/src/main/res/drawable/journal_ic_low.xml": "sentiment_dissatisfied",
    "apps/journal/ui/src/main/res/drawable/journal_ic_bad.xml": "sentiment_very_dissatisfied",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_app.xml": "shopping_cart",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_produce.xml": "nutrition",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_dairy_eggs.xml": "egg",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_meat_fish.xml": "set_meal",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_bakery.xml": "bakery_dining",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_pantry.xml": "kitchen",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_frozen.xml": "ac_unit",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_drinks.xml": "local_drink",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_household.xml": "cleaning_services",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_personal_care.xml": "spa",
    "apps/shopping/ui/src/main/res/drawable/shopping_ic_other.xml": "category",
}

# Icons whose meaning flips in a right-to-left layout. The app ships no RTL
# locale today; the flag costs nothing and is correct the day it does.
MIRRORED = {"arrow_back", "logout", "open_in_new", "send"}

# No android:tint here on purpose: these are drawn by Compose's Icon(), which
# applies LocalContentColor. A ?attr/ tint would need an AppCompat theme the
# library module does not have.
VECTOR = """<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="960"
    android:viewportHeight="960"
    android:autoMirrored="{mirror}">
    <group android:translateY="960">
        <path
            android:fillColor="@android:color/white"
            android:pathData="{d}" />
    </group>
</vector>
"""


def get(url: str) -> bytes:
    with urllib.request.urlopen(url, timeout=30) as response:
        return response.read()


def fetch_fonts() -> None:
    # One variable file, every weight and optical size: Type.kt picks wght and opsz per slot.
    # Renamed on the way in: "Inter[opsz,wght].ttf" is not a legal Android resource name.
    out = SDK / "res/font"
    out.mkdir(parents=True, exist_ok=True)
    (out / "superin_inter_variable.ttf").write_bytes(get(FONT_URL))
    print("font  superin_inter_variable.ttf")
    licences = SDK / "assets/licenses"
    licences.mkdir(parents=True, exist_ok=True)
    (licences / "Inter-OFL.txt").write_bytes(get(LICENSE_URL))
    print("font  Inter-OFL.txt")


def write_vector(target: Path, name: str, style: str = "default") -> None:
    svg = get(SYMBOL_URL.format(n=name, style=style)).decode()
    box = re.search(r'viewBox="([^"]+)"', svg).group(1)
    if box != "0 -960 960 960":
        raise SystemExit(f"{name}: unexpected viewBox {box!r} — check the converter")
    paths = re.findall(r'<path[^>]*\sd="([^"]+)"', svg)
    if len(paths) != 1:
        raise SystemExit(f"{name}: expected one path, got {len(paths)}")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(
        VECTOR.format(d=paths[0], mirror=str(name in MIRRORED).lower()),
        encoding="utf-8",
        newline="\n",
    )
    print(f"icon  {target.relative_to(ROOT).as_posix()}")


def fetch_icons() -> None:
    for name in ICONS:
        write_vector(SDK / "res/drawable" / f"superin_ic_{name}.xml", name)
    for name in FILLED:
        write_vector(SDK / "res/drawable" / f"superin_ic_{name}_filled.xml", name, style="fill1")
    for path, name in PLUGIN_ICONS.items():
        write_vector(ROOT / path, name)


if __name__ == "__main__":
    fetch_fonts()
    fetch_icons()
