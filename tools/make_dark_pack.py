"""Generate the built-in "AE2 Dark Mode" resource pack of the 1.21.1 port from upstream's dark mode (AE2 26.4.1 or newer).

Usage: python tools/make_dark_pack.py <checkout of upstream AE2 v26.4.1-alpha>

Upstream split its GUI sheets into sprites, each with an optional "<name>_darkmode" twin. This script
- learns which dark colour replaces each light colour from those twins and recolours the 1.21.1 sheets with it;
- finds upstream's light sprites on the 1.21.1 sheets and pastes their dark twins there, for hand-made dark icons;
- copies upstream's dark text colours into the palette of the 1.21.1 screens.
Needs Pillow. The images are AE2's, licensed CC BY-NC-SA 3.0.
"""
import json
import re
import shutil
import sys
from collections import Counter, defaultdict
from pathlib import Path

from PIL import Image

RESOURCES = Path(__file__).resolve().parent.parent / "port/src/main/resources"
TEXTURES = RESOURCES / "assets/ae2/textures"
PALETTE = "assets/ae2/screens/common/palette.json"
PACK = RESOURCES / "resourcepacks/ae2_dark"
# Not AE2's light style: the sky chest is dark already, the others are recipe viewer, guide or unused images
SKIPPED = {"skychest.png", "interfacefluid.png", "jei.png", "entropy_cool.png", "entropy_heat.png",
           "inscriber_arrows_bg.png"}


def load(path):
    return Image.open(path).convert("RGBA")


def find(sheet, index, sprite):
    """All positions of the sprite on the sheet, ignoring what is under its transparent pixels."""
    w, h = sprite.size
    pixels, sheet_pixels = sprite.load(), sheet.load()
    points = [(x, y, pixels[x, y]) for y in range(h) for x in range(w) if pixels[x, y][3]]
    if not points or any(p[2] not in index for p in points):
        return []
    # Only try the places where the sprite's rarest colour occurs
    points.sort(key=lambda p: len(index[p[2]]))
    ax, ay, color = points[0]
    return [(x - ax, y - ay) for x, y in index[color]
            if 0 <= x - ax <= sheet.width - w and 0 <= y - ay <= sheet.height - h
            and all(sheet_pixels[x - ax + px, y - ay + py] == c for px, py, c in points)]


def paste(sheet, light, dark, x, y, icon):
    """Replace the light sprite on the sheet. What shows through its transparent pixels belongs to something else."""
    for py in range(light.height):
        for px in range(light.width):
            was, now = light.getpixel((px, py)), dark.getpixel((px, py))
            # A window background goes on behind the sprite, so it must not get a hole
            if now[3] or (was[3] and icon):
                sheet.putpixel((x + px, y + py), now)


def main(upstream):
    sprites = upstream / "src/main/resources/assets/ae2/textures/gui/sprites"
    twins, colors = [], defaultdict(Counter)
    for dark_path in sorted(sprites.rglob("*_darkmode.png")):
        light = load(dark_path.with_name(dark_path.name.replace("_darkmode", "")))
        dark = load(dark_path)
        if not dark.getbbox():
            continue  # Upstream's dark "suspended" icon is an empty image, the light one is readable on dark too
        twins.append((light, dark))
        for a, b in zip(light.getdata(), dark.getdata()):
            if a[3] and b[3]:
                colors[a[:3]][b[:3]] += 1
    if not twins:
        sys.exit(f"No dark sprites in {sprites}")
    recolor = {light: dark.most_common(1)[0][0] for light, dark in colors.items()}

    shutil.rmtree(PACK, ignore_errors=True)
    sheets = pasted = 0
    for path in sorted([*(TEXTURES / "guis").rglob("*.png"), *(TEXTURES / "gui").rglob("*.png")]):
        if path.name in SKIPPED:
            continue
        sheet = load(path)
        index = defaultdict(list)
        for i, c in enumerate(sheet.getdata()):
            index[c].append((i % sheet.width, i // sheet.width))
        result = sheet.copy()
        # The icon sheet has light icons that upstream keeps in dark mode, so only its known sprites change
        icons = path.name == "states.png"
        if not icons:
            result.putdata([(*recolor.get(p[:3], p[:3]), p[3]) for p in sheet.getdata()])
        for light, dark in twins:
            if icons and max(light.size) > 32:
                continue
            if not icons and (min(light.size) < 8 or len(set(light.getdata())) < 4):
                continue
            for x, y in find(sheet, index, light):
                paste(result, light, dark, x, y, icons)
                pasted += 1
        target = PACK / path.relative_to(RESOURCES)
        target.parent.mkdir(parents=True, exist_ok=True)
        result.save(target, optimize=True)
        meta = path.with_name(path.name + ".mcmeta")
        if meta.exists():
            shutil.copy(meta, target.with_name(meta.name))
        sheets += 1

    dark_palette = json.loads((upstream / "src/main/resources" / PALETTE).read_text(encoding="utf-8"))["darkPalette"]
    palette = re.sub(r'"(\w+)": "#[0-9a-fA-F]+"',
                     lambda m: f'"{m[1]}": "{dark_palette[m[1]]}"' if m[1] in dark_palette else m[0],
                     (RESOURCES / PALETTE).read_text(encoding="utf-8"))
    (PACK / PALETTE).parent.mkdir(parents=True)
    (PACK / PALETTE).write_text(palette, encoding="utf-8", newline="\n")
    (PACK / "pack.mcmeta").write_text(json.dumps({"pack": {
        "pack_format": 34,
        "description": {"translate": "resourcePack.ae2.dark.description"},
    }}, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"{sheets} images recoloured, {pasted} dark sprites pasted")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
