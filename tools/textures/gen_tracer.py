#!/usr/bin/env python3
"""Draws the tracer glow texture (tff:textures/entity/tracer.png), 64x32, white with soft alpha.

The left half is a round glow, drawn at a tracer's head; the right half is a band that is
brightest along its middle and fades to its top and bottom edges, stretched along the streak. The
renderer tints both with the tracer's colours. tracer.png.mcmeta turns on smooth filtering, so the
small texture has no visible steps however large it is drawn.

    python3 tools/textures/gen_tracer.py
"""
import math
import pathlib

from PIL import Image

OUT = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/tff/textures/entity/tracer.png"


def glow(d, core, halo):
    """Bright core plus a wide soft halo; d is 0 in the middle and 1 at the edge, where it reaches 0."""
    if d >= 1.0:
        return 0.0
    a = 0.62 * math.exp(-(d / core) ** 2) + 0.38 * math.exp(-(d / halo) ** 2)
    return a * (1.0 - d * d)


def main():
    img = Image.new("RGBA", (64, 32), (255, 255, 255, 0))
    for y in range(32):
        for x in range(32):
            d = math.hypot(x + 0.5 - 16, y + 0.5 - 16) / 16
            img.putpixel((x, y), (255, 255, 255, round(255 * glow(d, 0.22, 0.55))))
        d = abs(y + 0.5 - 16) / 16
        a = round(255 * glow(d, 0.3, 0.7))
        for x in range(32, 64):
            img.putpixel((x, y), (255, 255, 255, a))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.save(OUT)
    print(OUT)


if __name__ == "__main__":
    main()
