#!/usr/bin/env python3
"""Draws the ammo display's GUI sprites (assets/tff/textures/gui/sprites/hud/ammo/), in the style of
vanilla's HUD icons: a black outline, flat colours lit from the top left, and dark "empty" versions
like the empty heart and food containers.

Every round comes as three sprites of the same size:
  <name>.png        the round as loaded
  <name>_empty.png  an empty place in the gun or magazine
  <name>_tip.png    the bullet tip alone in greys; the game tints it with the tracer colour and draws
                    it over the round (only for tracer ammo)
Ammo picks its round with "hud_sprite" (docs/GUNS.md). The frame behind the display
(background.png, nine-sliced) and the marker over the next round (next.png) are shared.

    python3 tools/textures/gen_hud_ammo.py [out_dir]
"""
import json
import pathlib
import sys

from PIL import Image

OUT = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/tff/textures/gui/sprites/hud/ammo"

K = (0, 0, 0, 255)  # outline
E = (40, 40, 40, 255)  # inside an empty place, like vanilla's empty containers
E2 = (64, 64, 64, 255)  # a lighter edge inside an empty place
PALETTE = {
    ".": None,
    "K": K,
    # brass case: light, mid, dark, rim
    "h": (246, 214, 128, 255),
    "B": (214, 164, 66, 255),
    "s": (150, 104, 34, 255),
    "r": (122, 82, 26, 255),
    # copper bullet
    "c": (236, 162, 110, 255),
    "C": (196, 112, 64, 255),
    "d": (130, 66, 36, 255),
    # red shotgun hull and its crimp
    "p": (228, 76, 64, 255),
    "R": (184, 36, 36, 255),
    "q": (120, 20, 24, 255),
    "f": (92, 14, 18, 255),
    # greys of the tip layer (tinted in game)
    "1": (255, 255, 255, 255),
    "2": (214, 214, 214, 255),
    "3": (150, 150, 150, 255),
}

# A rifle round, bullet up: a pointed copper bullet on a long brass case.
RIFLE_ROUND = [
    "..K..",
    ".KcK.",
    ".KCK.",
    "KcCdK",
    "KcCdK",
    "KhBsK",
    "KhBsK",
    "KhBsK",
    "KhBsK",
    "KhBsK",
    "KhBsK",
    "KhBsK",
    "KrrrK",
    "KKKKK",
]
# The part of the bullet a tracer round has painted, in tip greys; "." leaves the round showing.
RIFLE_TIP = [
    ".....",
    "..1..",
    "..2..",
    ".123.",
    ".....",
    ".....",
    ".....",
    ".....",
    ".....",
    ".....",
    ".....",
    ".....",
    ".....",
    ".....",
]

# A shotgun shell: red hull with a folded crimp on top, brass head below.
SHOTGUN_SHELL = [
    ".KKKKK.",
    "KfqfqfK",
    "KpRRRqK",
    "KpRRRqK",
    "KpRRRqK",
    "KpRRRqK",
    "KpRRRqK",
    "KpRRRqK",
    "KpRRRqK",
    "KhBBBsK",
    "KhBBBsK",
    "KrrrrrK",
    "KKKKKKK",
    ".......",
]
SHOTGUN_TIP = [
    ".......",
    ".12121.",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
    ".......",
]

# Points down at the next round to fire, from the top edge of the frame.
NEXT = [
    "KKKKKKK",
    "K11111K",
    ".K121K.",
    "..K1K..",
    "...K...",
]


def grid(rows):
    w, h = len(rows[0]), len(rows)
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    for y, row in enumerate(rows):
        assert len(row) == w, row
        for x, ch in enumerate(row):
            color = PALETTE[ch]
            if color:
                img.putpixel((x, y), color)
    return img


def empty(rows):
    """The round's outline, filled dark like vanilla's empty containers."""
    w, h = len(rows[0]), len(rows)
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch == "K":
                img.putpixel((x, y), K)
            elif ch != ".":
                # A lighter edge on the top left of the hollow, like vanilla's empty air bubble.
                above = rows[y - 1][x] if y > 0 else "."
                left = row[x - 1] if x > 0 else "."
                img.putpixel((x, y), E2 if above == "K" and left == "K" else E)
    return img


def background():
    """A frame like the hotbar's and the off hand slot's: rounded black edge, grey bevel, dark glass."""
    size = 16
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    last = size - 1
    for y in range(size):
        for x in range(size):
            edge = min(x, y, last - x, last - y)
            corner = (x in (0, last)) and (y in (0, last))
            if corner:
                continue
            if edge == 0:
                img.putpixel((x, y), K)
            elif edge == 1:
                light = x == 1 or y == 1
                if (x == 1 and y == last - 1) or (y == 1 and x == last - 1):
                    light = False
                img.putpixel((x, y), (176, 176, 176, 255) if light and not (x == last - 1 or y == last - 1) else (88, 88, 88, 255))
            elif edge == 2:
                dark_side = x == last - 2 or y == last - 2
                img.putpixel((x, y), (120, 120, 120, 255) if dark_side else (96, 96, 96, 255))
            else:
                img.putpixel((x, y), (12, 12, 10, 186))
    # The bevel's inner corner pixels look better dark.
    for (x, y) in ((1, 1), (last - 1, 1), (1, last - 1), (last - 1, last - 1)):
        img.putpixel((x, y), (32, 32, 32, 255))
    return img


def write(out, name, img, meta=None):
    out.mkdir(parents=True, exist_ok=True)
    img.save(out / f"{name}.png")
    if meta is not None:
        (out / f"{name}.png.mcmeta").write_text(json.dumps(meta, indent=2) + "\n")


def main():
    out = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else OUT
    for name, rows, tip in (("rifle_round", RIFLE_ROUND, RIFLE_TIP), ("shotgun_shell", SHOTGUN_SHELL, SHOTGUN_TIP)):
        write(out, name, grid(rows))
        write(out, f"{name}_empty", empty(rows))
        write(out, f"{name}_tip", grid(tip))
    write(out, "next", grid(NEXT))
    write(out, "background", background(), {"gui": {"scaling": {"type": "nine_slice", "width": 16, "height": 16, "border": 4}}})
    print("wrote", out)


if __name__ == "__main__":
    main()
