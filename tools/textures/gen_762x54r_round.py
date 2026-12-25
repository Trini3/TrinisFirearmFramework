#!/usr/bin/env python3
"""Draws the 7.62x54R rounds' inventory icons, 16x16 sprites: the ball round
(tff_ammo:item/762x54r_round) and the tracer round in two layers, the round without its bullet tip
(tff_ammo:item/762x54r_tracer_round) and the tip alone in grey (tff_ammo:item/762x54r_tracer_round_tip).
The item model tints the tip with the round's tracer colour (a minecraft:dye tint, so dyed rounds
show their colour), where a real Soviet T-46 tracer has a green tip whatever it burns.

The round lies on the diagonal like vanilla's arrow: rim at the bottom left, bullet at the top
right. It is drawn from a little shape description (distance along and across the diagonal) and
shaded from the top left, so it can be retuned here instead of by hand.

    python3 tools/textures/gen_762x54r_round.py
"""
import math
import pathlib

from PIL import Image

AMMO = pathlib.Path(__file__).resolve().parents[2] / "ammo"

BRASS = [(122, 82, 26), (176, 128, 44), (212, 162, 66), (238, 204, 120)]  # dark to light
COPPER = [(112, 54, 30), (160, 84, 46), (196, 112, 64), (226, 152, 102)]
TIP_GREY = [(140, 140, 140), (190, 190, 190), (228, 228, 228), (255, 255, 255)]  # tinted in game
TIP_START = 11.2  # where the paint starts along the round, in pixels
OUTLINE = (58, 38, 14)

# (start, end, half width at start, half width at end, palette) along the round, in pixels.
SHAPE = [
    (0.0, 1.1, 1.95, 1.95, BRASS),    # rim
    (1.1, 8.6, 1.65, 1.45, BRASS),    # case, tapering a little
    (8.6, 9.6, 1.45, 0.95, BRASS),    # shoulder
    (9.6, 10.6, 0.95, 0.95, BRASS),   # neck
    (10.6, 15.2, 1.0, 0.25, COPPER),  # bullet
]


def draw(layer="ball"):
    """layer: "ball" (the whole ball round), "body" (a tracer round without its tip) or "tip"."""
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    start = (1.9, 14.1)  # rim end, in image pixels (y down)
    along = (1 / math.sqrt(2), -1 / math.sqrt(2))
    across = (1 / math.sqrt(2), 1 / math.sqrt(2))
    filled = {}
    tip_pixels = set()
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
                        if layer != "ball" and palette is COPPER and u >= TIP_START:
                            palette = TIP_GREY
                            tip_pixels.add((x, y))
                        shade = palette[min(3, int(t * 3.999))]
                        if palette is BRASS and u < 1.1:
                            shade = palette[max(0, min(3, int(t * 3.999)) - 1)]
                        filled[(x, y)] = shade
                    break
    for (x, y), colour in filled.items():
        if (layer == "tip") == ((x, y) in tip_pixels):
            img.putpixel((x, y), colour + (255,))
    if layer == "tip":
        return img
    # A dark outline where the round meets empty pixels below and to the right reads better on slots.
    for (x, y) in list(filled):
        for dx, dy in ((1, 0), (0, 1), (1, 1)):
            n = (x + dx, y + dy)
            if 0 <= n[0] < 16 and 0 <= n[1] < 16 and n not in filled:
                img.putpixel(n, OUTLINE + (255,))
    return img


def main():
    for folder, name, layer in (("762x54r", "762x54r_round", "ball"), ("762x54r_tracer", "762x54r_tracer_round", "body"),
                                ("762x54r_tracer", "762x54r_tracer_round_tip", "tip")):
        out = AMMO / folder / "assets/tff_ammo/textures/item" / f"{name}.png"
        draw(layer).save(out)
        print(out)


if __name__ == "__main__":
    main()
