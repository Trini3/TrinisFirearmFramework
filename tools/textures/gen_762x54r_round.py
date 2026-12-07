#!/usr/bin/env python3
"""Draws the 7.62x54R rounds' inventory icons, 16x16 sprites: the ball round
(mosin:item/762x54r_round) and the tracer round (mosin:item/762x54r_tracer_round), whose bullet
tip is painted green like the Soviet T-46 tracer's.

The round lies on the diagonal like vanilla's arrow: rim at the bottom left, bullet at the top
right. It is drawn from a little shape description (distance along and across the diagonal) and
shaded from the top left, so it can be retuned here instead of by hand.

    python3 tools/textures/gen_762x54r_round.py
"""
import math
import pathlib

from PIL import Image

TEXTURES = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/mosin/textures/item"

BRASS = [(122, 82, 26), (176, 128, 44), (212, 162, 66), (238, 204, 120)]  # dark to light
COPPER = [(112, 54, 30), (160, 84, 46), (196, 112, 64), (226, 152, 102)]
TIP_GREEN = [(28, 72, 30), (44, 104, 44), (62, 136, 58), (98, 172, 88)]  # the tracer's painted tip
TIP_START = 12.5  # where the paint starts along the round, in pixels
OUTLINE = (58, 38, 14)

# (start, end, half width at start, half width at end, palette) along the round, in pixels.
SHAPE = [
    (0.0, 1.1, 1.95, 1.95, BRASS),    # rim
    (1.1, 8.6, 1.65, 1.45, BRASS),    # case, tapering a little
    (8.6, 9.6, 1.45, 0.95, BRASS),    # shoulder
    (9.6, 10.6, 0.95, 0.95, BRASS),   # neck
    (10.6, 15.2, 1.0, 0.25, COPPER),  # bullet
]


def draw(tip=None):
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    start = (1.9, 14.1)  # rim end, in image pixels (y down)
    along = (1 / math.sqrt(2), -1 / math.sqrt(2))
    across = (1 / math.sqrt(2), 1 / math.sqrt(2))
    filled = {}
    for x in range(16):
        for y in range(16):
            cx, cy = x + 0.5 - start[0], y + 0.5 - start[1]
            u = cx * along[0] + cy * along[1]
            v = cx * across[0] + cy * across[1]
            for (u0, u1, w0, w1, palette) in SHAPE:
                if u0 <= u < u1:
                    w = w0 + (w1 - w0) * (u - u0) / (u1 - u0)
                    if abs(v) <= w:
                        # Light from the top left: negative v is the upper side.
                        t = (-v / max(w, 0.01) + 1) / 2
                        if tip is not None and palette is COPPER and u >= TIP_START:
                            palette = tip
                        shade = palette[min(3, int(t * 3.999))]
                        if palette is BRASS and u < 1.1:
                            shade = palette[max(0, min(3, int(t * 3.999)) - 1)]
                        filled[(x, y)] = shade
                    break
    for (x, y), colour in filled.items():
        img.putpixel((x, y), colour + (255,))
    # A dark outline where the round meets empty pixels below and to the right reads better on slots.
    for (x, y) in list(filled):
        for dx, dy in ((1, 0), (0, 1), (1, 1)):
            n = (x + dx, y + dy)
            if 0 <= n[0] < 16 and 0 <= n[1] < 16 and n not in filled:
                img.putpixel(n, OUTLINE + (255,))
    return img


def main():
    TEXTURES.mkdir(parents=True, exist_ok=True)
    for name, tip in (("762x54r_round", None), ("762x54r_tracer_round", TIP_GREEN)):
        out = TEXTURES / f"{name}.png"
        draw(tip).save(out)
        print(out)


if __name__ == "__main__":
    main()
