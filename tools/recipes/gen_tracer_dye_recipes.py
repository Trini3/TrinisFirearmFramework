#!/usr/bin/env python3
"""Writes the recipes that colour 7.62x54R tracer rounds: eight tracer rounds around a dye give
eight rounds that burn in that colour. The colour is the result's minecraft:dyed_color component,
which the framework reads as the round's tracer colour. Red dye takes the colour off again, back to
the ammo's own red-orange.

    python3 tools/recipes/gen_tracer_dye_recipes.py
"""
import json
import pathlib

RECIPES = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/data/mosin/recipe"
ROUND = "mosin:762x54r_tracer_round"

# Name, dyes that make it, colour (None = the ammo's own colour). Bright, saturated colours read
# best as a glow; the ammo file offers some of them in the creative tab too.
COLOURS = [
    ("green", ["green", "lime"], 0x3AFF4A),
    ("yellow", ["yellow"], 0xFFD83A),
    ("orange", ["orange"], 0xFF8C1A),
    ("white", ["white"], 0xF4F6FF),
    ("blue", ["blue", "light_blue"], 0x3A6AFF),
    ("cyan", ["cyan"], 0x2EF0FF),
    ("purple", ["purple"], 0xA64AFF),
    ("pink", ["pink", "magenta"], 0xFF7AB8),
    ("red", ["red"], None),
]


def recipe(dye, colour):
    result = {"id": ROUND, "count": 8}
    if colour is not None:
        result["components"] = {"minecraft:dyed_color": colour}
    return {
        "type": "minecraft:crafting_shaped",
        "category": "equipment",
        "group": "762x54r_tracer_round_dyed",
        "key": {"#": ROUND, "D": f"minecraft:{dye}_dye"},
        "pattern": ["###", "#D#", "###"],
        "result": result,
    }


def main():
    for old in RECIPES.glob("762x54r_tracer_round_*.json"):
        old.unlink()
    for name, dyes, colour in COLOURS:
        for dye in dyes:
            suffix = name if dye == dyes[0] else f"{name}_from_{dye}"
            out = RECIPES / f"762x54r_tracer_round_{suffix}.json"
            out.write_text(json.dumps(recipe(dye, colour), indent=2) + "\n")
            print(out)


if __name__ == "__main__":
    main()
