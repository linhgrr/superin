"""Copies what the web client shares with Android into web/: strings, icons, font, mascot, schema.

The Android resources stay the single source of truth; the web client never keeps its own copy of
a translation, an icon path or a colour of the mascot. Run through tools/codegen/generate.py.
"""

import json
import re
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
_ESCAPES = {"n": "\n", "t": "\t", "'": "'", '"': '"', "\\": "\\", "@": "@", "?": "?"}

# Same order the Android build merges in: SDK, shell, then each plugin.
_STRING_ROOTS = ["platform/android/sdk/src/main/res", "app/src/main/res"]


def android_text(raw: str) -> str:
    """Android's resource-string rules: unquoted whitespace collapses, quotes preserve it, \\ escapes."""
    quoted = len(raw) >= 2 and raw.strip().startswith('"') and raw.strip().endswith('"')
    text = raw.strip()[1:-1] if quoted else re.sub(r"\s+", " ", raw).strip()
    return re.sub(r"\\(.)", lambda m: _ESCAPES.get(m.group(1), m.group(1)), text)


def read_strings(path: Path) -> tuple[dict[str, str], dict[str, dict[str, str]]]:
    root = ET.parse(path).getroot()
    strings = {el.get("name"): android_text("".join(el.itertext())) for el in root.findall("string")}
    plurals = {
        el.get("name"): {item.get("quantity"): android_text("".join(item.itertext())) for item in el.findall("item")}
        for el in root.findall("plurals")
    }
    return strings, plurals


def _res_dirs(repo: Path) -> list[Path]:
    plugin_roots = sorted(p / "ui/src/main/res" for p in (repo / "apps").glob("*") if p.is_dir())
    return [repo / r for r in _STRING_ROOTS] + plugin_roots


def build_tables(repo: Path) -> dict[str, dict]:
    tables: dict[str, dict] = {}
    for locale, folder in (("en", "values"), ("vi", "values-vi")):
        strings: dict[str, str] = {}
        plurals: dict[str, dict[str, str]] = {}
        for res in _res_dirs(repo):
            xml = res / folder / "strings.xml"
            if not xml.is_file():
                continue
            s, p = read_strings(xml)
            for name in (s.keys() & strings.keys()) | (p.keys() & plurals.keys()):
                raise ValueError(f"duplicate string resource {name!r} in {xml}")
            strings |= s
            plurals |= p
        tables[locale] = {"strings": strings, "plurals": plurals}
    return tables


def icon_table(repo: Path) -> dict[str, dict]:
    files = sorted((repo / "platform/android/sdk/src/main/res/drawable").glob("superin_ic_*.xml"))
    files += sorted((repo / "apps").glob("*/ui/src/main/res/drawable/*_ic_*.xml"))
    table = {}
    for xml in files:
        root = ET.parse(xml).getroot()
        paths = root.findall(".//path")
        group = root.find("group")
        # Material Symbols' native space: the web renders these with viewBox="0 -960 960 960".
        if (
            len(paths) != 1
            or group is None
            or group.get(f"{ANDROID_NS}translateY") != "960"
            or root.get(f"{ANDROID_NS}viewportWidth") != "960"
            or root.get(f"{ANDROID_NS}viewportHeight") != "960"
        ):
            raise ValueError(f"{xml}: expected one <path> in a 960x960 viewport under a translateY=960 group")
        path = paths[0]
        table[xml.stem] = {
            "d": path.get(f"{ANDROID_NS}pathData"),
            "mirror": root.get(f"{ANDROID_NS}autoMirrored") == "true",
        }
    return table


_THEME = "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme"
_COLOR = r"Color\(0x([0-9A-Fa-f]{8})\)"
# The web's shorter names for a few SuperinColors fields; the rest are the field in kebab case.
_CSS_NAMES = {
    "groupedBackground": "grouped",
    "sheetSurface": "sheet",
    "elevatedCard": "elevated",
    "sentBubble": "sent",
    "receivedBubble": "received",
}
_WEIGHTS = {"Normal": 400, "Medium": 500, "SemiBold": 600, "Bold": 700}


def _kebab(name: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "-", name).lower()


def _css_hex(argb: str) -> str:
    argb = argb.lower()
    return f"#{argb[2:]}" if argb[:2] == "ff" else f"#{argb[2:]}{argb[:2]}"


def theme_css(repo: Path) -> str:
    """Color.kt's SuperinColors and hues and Type.kt's tiers as the web's CSS custom properties.

    Reads only the plain `name = Color(0x…)` / `name = Ident` / `slot = tier(…)` lines those files are
    made of, and fails when a field does not read, rather than guessing.
    """
    color_kt = (repo / _THEME / "Color.kt").read_text(encoding="utf-8")
    type_kt = (repo / _THEME / "Type.kt").read_text(encoding="utf-8")
    named = dict(re.findall(rf"^(?:private |internal )?val (\w+) = {_COLOR}$", color_kt, re.M))

    def value(src: str, where: str) -> str:
        m = re.fullmatch(_COLOR, src)
        if m is None and src not in named:
            raise ValueError(f"Color.kt {where}: cannot read {src!r}")
        return _css_hex(m[1] if m else named[src])

    fields = re.findall(r"val (\w+): Color", re.search(r"data class SuperinColors\((.*?)\n\)", color_kt, re.S)[1])
    blocks = {}
    for theme in ("Light", "Dark"):
        body = re.search(rf"val {theme}SuperinColors = SuperinColors\((.*?)\n\)", color_kt, re.S)[1]
        got = dict(re.findall(r"^\s*(\w+) = ([\w()]+),$", body, re.M))
        if list(got) != fields:
            raise ValueError(f"Color.kt {theme}SuperinColors: read {list(got)}, expected {fields}")
        blocks[theme] = "".join(
            f"  --c-{_CSS_NAMES.get(k) or _kebab(k)}: {value(v, f'{theme}.{k}')};\n" for k, v in got.items()
        )
    hues = re.findall(r"AppAccent\.(\w+) to ([\w()]+),", color_kt)
    tiers = re.findall(r"^\s*(\w+) = tier\((\d+), (\d+), FontWeight\.(\w+), (-?[\d.]+)f\),$", type_kt, re.M)
    if len(hues) != color_kt.count("AppAccent.") or len(tiers) != type_kt.count("= tier("):
        raise ValueError(f"read only {len(hues)} hues from Color.kt and {len(tiers)} tiers from Type.kt")

    css = "/* GENERATED by tools/codegen/generate.py from SuperinTheme's Color.kt and Type.kt — DO NOT EDIT. */\n"
    css += f":root {{\n{blocks['Light']}  color-scheme: light;\n}}\n"
    css += f':root[data-theme="dark"] {{\n{blocks["Dark"]}  color-scheme: dark;\n}}\n'
    css += "/* Dark-system users get dark colours before JS sets data-theme. */\n"
    css += "@media (prefers-color-scheme: dark) {\n  :root:not([data-theme]) {\n"
    css += "".join(f"  {line}\n" for line in blocks["Dark"].splitlines()) + "    color-scheme: dark;\n  }\n}\n"
    css += "@theme inline {\n"
    for k in fields:
        name = _CSS_NAMES.get(k) or _kebab(k)
        css += f"  --color-{name}: var(--c-{name});\n"
    css += "}\n@theme {\n"
    css += "".join(f"  --color-accent-{k.lower()}: {value(v, f'Hues.{k}')};\n" for k, v in hues)
    for slot, size, line, weight, track in tiers:
        t = f"--text-{_kebab(slot)}"
        css += f"  {t}: {size}px; {t}--line-height: {line}px; {t}--letter-spacing: {float(track):g}em;"
        css += f" {t}--font-weight: {_WEIGHTS[weight]};\n"
    return css + "}\n"


def write_web(repo: Path, spec: dict) -> list[Path]:
    web = repo / "web"
    written: list[Path] = []

    def text(path: Path, content: str) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8", newline="\n")
        written.append(path)

    text(web / "openapi.json", json.dumps(spec, indent=1, ensure_ascii=False) + "\n")
    for locale, table in build_tables(repo).items():
        text(web / f"src/generated/strings/{locale}.json", json.dumps(table, indent=1, ensure_ascii=False) + "\n")
    icons = json.dumps(icon_table(repo), indent=1)
    text(
        web / "src/generated/icons.ts",
        "// GENERATED by tools/codegen/generate.py — DO NOT EDIT.\n"
        '// Paths are in Material Symbols\' native space: render with viewBox="0 -960 960 960".\n'
        f"export const ICONS = {icons} as const;\n"
        "export type IconName = keyof typeof ICONS;\n",
    )
    text(web / "src/generated/tokens.css", theme_css(repo))
    sdk_res = repo / "platform/android/sdk/src/main/res"
    copies = {sdk_res / "font/superin_inter_variable.ttf": web / "public/fonts/Inter.ttf"}
    for webp in sorted((sdk_res / "drawable-nodpi").glob("superin_mascot_*.webp")):
        copies[webp] = web / "public/mascot" / webp.name.removeprefix("superin_mascot_")
    for src, dst in copies.items():
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dst)
        written.append(dst)
    return written
