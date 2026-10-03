"""Slice, clean and export mascot art.

Raw generations in source/ -> clean square PNGs in clean/ (transparent, trimmed,
10% padding). Alpha below CUT is dropped, which removes the faint ground shadows the
model adds despite the prompt; the character's own pixels are opaque.
"""

import sys
from pathlib import Path

from PIL import Image

CUT = 150  # ground shadows sit well below this alpha; the art itself is ~255


def clean(part: Image.Image, pad: float = 0.10) -> Image.Image:
    part = part.convert("RGBA")
    a = part.split()[3].point(lambda v: 0 if v < CUT else v)
    part.putalpha(a)
    part = part.crop(a.getbbox())
    s = max(part.size)
    p = int(s * pad)
    sq = Image.new("RGBA", (s + 2 * p, s + 2 * p), (0, 0, 0, 0))
    sq.paste(part, ((sq.width - part.width) // 2, (sq.height - part.height) // 2), part)
    return sq


def head(im: Image.Image, frac: float) -> Image.Image:
    x0, y0, x1, y1 = im.split()[3].getbbox()
    return clean(im.crop((x0, y0, x1, y0 + int((y1 - y0) * frac))), pad=0.06)


def grid(path: str, cols: int, rows: int, names: list[str | None]) -> None:
    im = Image.open(path).convert("RGBA")
    w, h = im.width // cols, im.height // rows
    for i, name in enumerate(names):
        if name:
            r, c = divmod(i, cols)
            clean(im.crop((c * w, r * h, (c + 1) * w, (r + 1) * h))).save(f"clean/{name}.png")
            print("wrote", name)


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
SDK_ART = ROOT / "platform/android/sdk/src/main/res/drawable-nodpi"
LAUNCHER = ROOT / "app/src/main/res"
HEROES = ["idle", "listen", "think", "happy", "present", "oops", "rest"]
AVATARS = ["avatar", "avatar_think"]
# Adaptive-icon canvas is 108 dp; only the central 66 dp survives every mask, so the
# head is drawn at 60% of the canvas width to clear circle, squircle and rounded square.
DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
HEAD_SHARE = 0.60
SCREEN_LUMA = 70  # the face screen is deep navy; anything darker than this is "screen"


def webp(name: str, limit: int) -> None:
    im = Image.open(HERE / "clean" / f"{name}.png").convert("RGBA")
    im.thumbnail((limit, limit), Image.LANCZOS)
    im.save(SDK_ART / f"superin_mascot_{name}.webp", "WEBP", quality=90, method=6)
    print("wrote", f"superin_mascot_{name}.webp", im.size)


def launcher() -> None:
    head = Image.open(HERE / "clean" / "avatar.png").convert("RGBA")
    for density, px in DENSITIES.items():
        out = LAUNCHER / f"mipmap-{density}"
        out.mkdir(parents=True, exist_ok=True)
        side = int(px * HEAD_SHARE)
        h = head.resize((side, side), Image.LANCZOS)
        canvas = Image.new("RGBA", (px, px), (0, 0, 0, 0))
        canvas.alpha_composite(h, ((px - side) // 2, (px - side) // 2))
        canvas.save(out / "ic_launcher_foreground.png")
        # Themed icon: one white shape, the face screen cut out so the eyes read.
        mono_alpha = canvas.split()[3]
        mono_alpha.paste(0, mask=canvas.convert("L").point(lambda v: 255 if v < SCREEN_LUMA else 0))
        mono = Image.new("RGBA", (px, px), (255, 255, 255, 0))
        mono.putalpha(mono_alpha)
        mono.save(out / "ic_launcher_monochrome.png")
        print("wrote launcher", density, px)


if __name__ == "__main__":
    import os

    os.makedirs("clean", exist_ok=True)
    job = sys.argv[1]
    if job == "master":
        clean(Image.open("source/mascot-master-raw.png")).save("clean/idle.png")
        print("wrote idle")
    elif job == "poses":
        grid("source/mascot-poses-raw.png", 3, 2, [None, "happy", "present", None, "rest", "listen"])
    elif job == "fix":
        grid("source/mascot-poses-fix-raw.png", 2, 1, [None, "oops"])
    elif job == "think":
        clean(Image.open("source/mascot-think-raw.png")).save("clean/think.png")
        print("wrote think")
    elif job == "wave":
        clean(Image.open("source/mascot-wave-raw.png")).save("clean/wave.png")
        print("wrote wave")
    elif job == "skills":
        clean(Image.open("source/mascot-skills-raw.png"), pad=0.06).save("clean/skills.png")
        print("wrote skills")
    elif job == "heads":
        # No head-only generation survived the free quota; the heads are cropped from
        # the full-body art (visor bottom sits at ~69% of the body height; the thinking
        # crop stops at 64% so only the tip of the chin hand shows).
        head(Image.open("clean/idle.png"), 0.69).save("clean/avatar.png")
        print("wrote avatar")
        head(Image.open("clean/think.png"), 0.64).save("clean/avatar_think.png")
        print("wrote avatar_think")
    elif job == "export":
        SDK_ART.mkdir(parents=True, exist_ok=True)
        for name in HEROES:
            webp(name, 720)
        for name in AVATARS:
            webp(name, 192)
        launcher()
