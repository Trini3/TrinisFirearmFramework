#!/usr/bin/env python3
"""Builds the test Mosin-Nagant's part models.

The rifle comes from Trini3's "Simpleguns Mosin" resource pack as one item model
(assets/shotgun/models/item/rifle/idle.json, texture shotgun:item/rifle_bolt). The
tff:gun item model draws a gun as several models, one per moving part, so this
script copies the pack's elements, unchanged, into one model per part:

    mosin_nagant_body    stock, barrel, receiver and sights
    mosin_nagant_bolt    bolt body and cocking piece: slides back
    mosin_nagant_handle  bolt handle and knob: turns up around the bolt, then slides with it

and copies the texture to mosin:item/mosin_nagant. It also writes the framework's
own cartridge models (not from the pack), drawn with mosin:item/cartridge:

    mosin_nagant_round   a 7.62x54R round, for the reload and the open action
    mosin_nagant_case    a fired case, thrown out when the bolt is worked

Run it with the pack (zip or unpacked folder) after changing the model there:

    python3 tools/models/gen_mosin_parts.py path/to/Simpleguns-Mosin-Resourcepack.zip

The model is Trini3's own, so its part models and texture are in the repository.
"""
import io
import json
import pathlib
import sys
import zipfile

from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSETS = ROOT / "common/src/main/resources/assets/mosin"
MODELS = ASSETS / "models/item"
TEXTURES = ASSETS / "textures/item"

MODEL_IN_PACK = "assets/shotgun/models/item/rifle/idle.json"
TEXTURE_IN_PACK = "assets/shotgun/textures/item/rifle_bolt.png"
TEXTURE = "mosin:item/mosin_nagant"

# Element indices in idle.json, by part.
PARTS = {
    "mosin_nagant_body": list(range(0, 26)),
    "mosin_nagant_bolt": [26, 27],
    "mosin_nagant_handle": [28, 29],
}

# mosin:item/cartridge is a 16x16 sheet of flat colours, 4x4 pixels each.
CARTRIDGE_COLOURS = {
    "brass": (204, 152, 58),
    "brass_dark": (156, 108, 38),
    "copper": (186, 100, 56),
    "brass_light": (230, 190, 100),
}


def swatch(name):
    i = list(CARTRIDGE_COLOURS).index(name)
    x = 4 * i + 1
    return [x, 1, x + 1, 2]


def box(frm, to, colour, light_top=False):
    faces = {}
    for face in ("north", "east", "south", "west", "up", "down"):
        faces[face] = {"uv": swatch("brass_light" if light_top and face == "up" else colour), "texture": "#0"}
    return {"from": frm, "to": to, "faces": faces}


# A 7.62x54R round lying in the open action, bullet toward the muzzle (-Z). It sits where the
# pack's loading frames show one: hidden inside the bolt while the bolt is closed.
TIP = box([7.84, 5.6, 9.25], [8.16, 5.96, 9.85], "copper")
NECK = box([7.8, 5.56, 9.85], [8.2, 6.0, 10.15], "brass", light_top=True)
CASE = box([7.75, 5.52, 10.15], [8.25, 6.05, 11.6], "brass", light_top=True)
RIM = box([7.72, 5.51, 11.6], [8.28, 6.07, 11.75], "brass_dark")


def read_pack(pack):
    path = pathlib.Path(pack)
    if path.is_dir():
        return json.loads((path / MODEL_IN_PACK).read_text()), (path / TEXTURE_IN_PACK).read_bytes()
    with zipfile.ZipFile(path) as z:
        names = {n.lstrip("./"): n for n in z.namelist()}

        def member(name):
            # Packs are sometimes zipped with their folder on top.
            for key, real in names.items():
                if key == name or key.endswith("/" + name):
                    return z.read(real)
            raise SystemExit(f"{name} not found in {pack}")

        return json.loads(member(MODEL_IN_PACK)), member(TEXTURE_IN_PACK)


def write_model(name, model):
    (MODELS / f"{name}.json").write_text(json.dumps(model, indent=2) + "\n")


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    source, texture = read_pack(sys.argv[1])
    elements = source["elements"]
    used = sorted(i for indices in PARTS.values() for i in indices)
    assert used == list(range(len(elements))), f"every element must belong to exactly one part: {used} of {len(elements)}"
    MODELS.mkdir(parents=True, exist_ok=True)
    TEXTURES.mkdir(parents=True, exist_ok=True)
    for name, indices in PARTS.items():
        write_model(name, {"textures": {"0": TEXTURE, "particle": TEXTURE}, "elements": [elements[i] for i in indices]})
    Image.open(io.BytesIO(texture)).save(TEXTURES / "mosin_nagant.png")

    sheet = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for i, colour in enumerate(CARTRIDGE_COLOURS.values()):
        for x in range(4 * i, 4 * i + 4):
            for y in range(4):
                sheet.putpixel((x, y), colour + (255,))
    sheet.save(TEXTURES / "cartridge.png")
    textures = {"0": "mosin:item/cartridge", "particle": "mosin:item/cartridge"}
    write_model("mosin_nagant_round", {"textures": textures, "elements": [TIP, NECK, CASE, RIM]})
    write_model("mosin_nagant_case", {"textures": textures, "elements": [NECK, CASE, RIM]})
    print("wrote", ", ".join(list(PARTS) + ["mosin_nagant_round", "mosin_nagant_case", "mosin_nagant.png", "cartridge.png"]))


if __name__ == "__main__":
    main()
