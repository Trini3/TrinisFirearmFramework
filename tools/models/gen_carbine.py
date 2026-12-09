#!/usr/bin/env python3
"""Builds the test carbine (namespace `carbine`): the framework's magazine-fed test gun.

A short, vanilla-style rifle with a detachable box magazine, made of plain boxes so its parts can
be animated: the body, the charging handle (bone `bolt`) and the magazine (bone `magazine`). It is
not modelled on any particular rifle. This script writes:

- textures/item/carbine.png: a 64x64 sheet with one patch per material (blued steel, dark steel,
  oak-coloured wood), drawn with vanilla-like pixel noise. Every face maps one texel to one model
  pixel, so the gun shares the blocky pixel density of vanilla items.
- textures/item/carbine_magazine.png, carbine_magazine_empty.png: the magazine's 16x16
  inventory icons, loaded (brass showing at the top) and empty.
- models/item/carbine.json (whole gun, with the display transforms), carbine_body.json,
  carbine_bolt.json, carbine_magazine_part.json and the magazine item models.

    python3 tools/models/gen_carbine.py

Coordinates are model pixels: x to the gun's right, y up, muzzle toward -z.
"""
import json
import pathlib
import random

from PIL import Image

RES = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/carbine"
MODELS = RES / "models/item"
TEXTURES = RES / "textures/item"
TEX = 64  # sheet size in texels

# Material patches on the sheet: (u, v) of the top left corner, in texels. Each is 32x16.
PATCH = {"steel": (0, 0), "dark": (0, 16), "wood": (32, 0), "wood_dark": (32, 16), "mag": (0, 32), "brass": (32, 32)}
PALETTES = {
    "steel": [(52, 54, 58), (62, 64, 69), (70, 72, 78), (80, 83, 89)],
    "dark": [(32, 33, 36), (39, 40, 44), (45, 46, 50), (52, 53, 58)],
    "wood": [(118, 86, 50), (134, 99, 58), (148, 110, 65), (160, 121, 73)],
    "wood_dark": [(92, 66, 38), (104, 76, 44), (116, 85, 50), (126, 93, 55)],
    "mag": [(40, 42, 46), (48, 50, 55), (56, 58, 63), (64, 66, 72)],
    "brass": [(150, 104, 36), (182, 134, 50), (208, 160, 66), (232, 194, 104)],
}

# (name, from, to, material, part). Parts: body, bolt, magazine.
ELEMENTS = [
    ("receiver", (7.25, 5.0, 0.0), (8.75, 7.0, 10.0), "steel", "body"),
    ("barrel", (7.5, 5.75, -11.0), (8.5, 6.75, 0.0), "dark", "body"),
    ("gas_tube", (7.6, 6.75, -7.0), (8.4, 7.25, 0.0), "dark", "body"),
    ("handguard", (7.0, 4.75, -7.0), (9.0, 6.5, 0.0), "wood", "body"),
    ("front_sight", (7.75, 6.75, -10.0), (8.25, 7.9, -9.25), "dark", "body"),
    ("rear_sight_l", (7.35, 7.0, 7.75), (7.75, 7.75, 8.5), "dark", "body"),
    ("rear_sight_r", (8.25, 7.0, 7.75), (8.65, 7.75, 8.5), "dark", "body"),
    ("grip", (7.35, 1.75, 7.25), (8.65, 5.0, 9.0), "wood_dark", "body"),
    ("trigger_guard", (7.5, 4.0, 4.75), (8.5, 4.5, 7.25), "dark", "body"),
    ("stock_neck", (7.35, 4.25, 10.0), (8.65, 6.5, 13.5), "wood", "body"),
    ("stock", (7.25, 3.25, 13.5), (8.75, 6.5, 18.0), "wood", "body"),
    ("butt_plate", (7.15, 3.15, 18.0), (8.85, 6.6, 18.5), "dark", "body"),
    ("magazine_well", (7.25, 4.5, 1.75), (8.75, 5.0, 4.75), "dark", "body"),
    ("magazine", (7.35, 0.5, 2.0), (8.65, 4.5, 4.5), "mag", "magazine"),
    ("magazine_base", (7.25, 0.0, 1.9), (8.75, 0.5, 4.6), "dark", "magazine"),
    ("charging_handle", (8.75, 6.1, 6.0), (9.75, 6.75, 7.25), "dark", "bolt"),
]


def noise_patch(img, name):
    """A 32x16 patch of vanilla-like noise in four shades, lighter toward the top."""
    rnd = random.Random(name)
    u0, v0 = PATCH[name]
    pal = PALETTES[name]
    for y in range(16):
        for x in range(32):
            base = 2 if y < 6 else 1
            if name.startswith("wood"):
                # Grain runs along the patch.
                streak = (y * 7 + (x // 9) * 3) % 5
                shade = base + (1 if streak == 0 else -1 if streak == 3 else 0)
            else:
                shade = base + rnd.choice([-1, 0, 0, 0, 1])
            img.putpixel((u0 + x, v0 + y), pal[max(0, min(3, shade))] + (255,))


def sheet():
    img = Image.new("RGBA", (TEX, TEX), (0, 0, 0, 0))
    for name in PATCH:
        noise_patch(img, name)
    return img


def face_uv(material, w, h, offset):
    """UV of a w x h pixel face, one texel per pixel, inside the material's patch."""
    u0, v0 = PATCH[material]
    w, h = min(w, 32), min(h, 16)
    ou, ov = offset
    ou = min(ou, 32 - w)
    ov = min(ov, 16 - h)
    scale = 16 / TEX
    return [round((u0 + ou) * scale, 4), round((v0 + ov) * scale, 4), round((u0 + ou + w) * scale, 4), round((v0 + ov + h) * scale, 4)]


def element(frm, to, material, index):
    dx, dy, dz = (to[i] - frm[i] for i in range(3))
    sizes = {"north": (dx, dy), "south": (dx, dy), "east": (dz, dy), "west": (dz, dy), "up": (dx, dz), "down": (dx, dz)}
    faces = {}
    for i, (face, (w, h)) in enumerate(sizes.items()):
        # Spread faces over the patch so neighbouring boxes don't repeat the same pixels.
        offset = ((index * 5 + i * 3) % 24, (index * 3 + i) % 8)
        faces[face] = {"uv": face_uv(material, max(w, 0.25), max(h, 0.25), offset), "texture": "#0"}
    return {"from": list(frm), "to": list(to), "faces": faces}


def model(parts, display=None):
    elements = [element(f, t, m, i) for i, (_, f, t, m, p) in enumerate(ELEMENTS) if p in parts]
    out = {"textures": {"0": "carbine:item/carbine", "particle": "carbine:item/carbine"}, "elements": elements}
    if display:
        out["display"] = display
    return out


# Grip of the right hand: (8, 3.4, 8.25). The shotgun's grip (8, 3.9, 12.8) sits at its display
# translation [0.96, 5.22, -6.88]; this one is shifted by the difference, so both are held alike.
DISPLAY = {
    "thirdperson_righthand": {"rotation": [3, -11, 0], "translation": [0.78, 2.0, 0.6], "scale": [0.85, 0.85, 0.85]},
    "firstperson_righthand": {"rotation": [0, 0, 0], "translation": [0.96, 5.72, -4.3], "scale": [1, 1, 1]},
    "ground": {"translation": [0, 4, 0], "scale": [0.7, 0.7, 0.7]},
    "gui": {"rotation": [0, 90, 0], "translation": [0.25, 1.5, 0], "scale": [0.52, 0.52, 0.52]},
    "fixed": {"rotation": [0, 90, 0], "translation": [-0.5, 2, 0], "scale": [0.9, 0.9, 0.9]},
}


def magazine_icon(loaded):
    """16x16 icon: the magazine standing, slightly curved forward, brass on top when loaded."""
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    pal = PALETTES["mag"]
    outline = (24, 25, 28, 255)
    # Columns of the body per row (rows 3..14), leaning right toward the bottom.
    for y in range(3, 15):
        lean = (y - 3) // 4
        x0, x1 = 5 + lean, 10 + lean
        for x in range(x0, x1 + 1):
            if x in (x0, x1) or y == 14:
                c = outline
            else:
                c = pal[3 if x == x0 + 1 else 2 if x < x1 - 1 else 1] + (255,)
            img.putpixel((x, y), c)
        if y in (6, 10):  # ribs
            for x in range(x0 + 1, x1):
                img.putpixel((x, y), pal[0] + (255,))
    # Feed lips.
    for x in (5, 10):
        img.putpixel((x, 2), outline)
    if loaded:
        brass = PALETTES["brass"]
        for x in range(6, 10):
            img.putpixel((x, 2), brass[2 if x < 8 else 1] + (255,))
            img.putpixel((x, 1), brass[3 if x < 8 else 2] + (255,))
        img.putpixel((9, 1), (96, 52, 30, 255))  # bullet tip
    return img


def main():
    MODELS.mkdir(parents=True, exist_ok=True)
    TEXTURES.mkdir(parents=True, exist_ok=True)
    sheet().save(TEXTURES / "carbine.png")
    magazine_icon(True).save(TEXTURES / "carbine_magazine.png")
    magazine_icon(False).save(TEXTURES / "carbine_magazine_empty.png")
    files = {
        "carbine.json": model({"body", "bolt", "magazine"}, DISPLAY),
        "carbine_body.json": model({"body"}),
        "carbine_bolt.json": model({"bolt"}),
        "carbine_magazine_part.json": model({"magazine"}),
        "carbine_magazine.json": {"parent": "minecraft:item/generated", "textures": {"layer0": "carbine:item/carbine_magazine"}},
        "carbine_magazine_empty.json": {"parent": "minecraft:item/generated", "textures": {"layer0": "carbine:item/carbine_magazine_empty"}},
    }
    for name, data in files.items():
        (MODELS / name).write_text(json.dumps(data, indent=2) + "\n")
    print("wrote", ", ".join(files))


if __name__ == "__main__":
    main()
