#!/usr/bin/env python3
"""Writes the test carbine's animation file (assets/carbine/tff/animations/carbine.json).

The magazine swap moves the left hand and the magazine together, so the hand's keyframes are
worked out from the magazine's here rather than typed twice. Two reloads share most of their
keys: `reload` (a round still chambered: out with the old magazine, in with the new one) and
`reload_empty` (the same, then the left hand reaches over and pulls the charging handle, which
the `empty` pose holds back).

    python3 tools/animations/gen_carbine.py
    python3 tools/preview/viewmodel.py carbine:carbine --reload-sheet 12 --out /tmp/reload.png

Model pixels: x to the gun's right, y up, muzzle toward -z.
"""
import json
import pathlib

OUT = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/carbine/tff/animations/carbine.json"

GRIP = [8, 3.4, 8.25]          # right hand on the pistol grip, root pivot
LEFT = [8, 4.0, -3.5]          # left hand under the handguard
MAG_TOP = [8, 4.5, 3.25]       # magazine pivot: where it seats in the well
HAND_ON_MAG = [0.3, -2.6, 6.75]  # left hand offset from its rest when it holds the magazine near its base
HAND_ON_HANDLE = [2.4, 2.2, 10.0]  # left hand offset from its rest when it holds the charging handle
BOLT_BACK = 2.0                # how far the charging handle locks back on an empty gun

TILT = {"rotation": [10, 14, -28], "position": [-3.0, 2.5, 0.0]}  # gun turned to show the magazine well


def add(a, b):
    return [round(x + y, 3) for x, y in zip(a, b)]


def key(value, easing=None):
    v = [round(x, 3) for x in value]
    return v if easing is None else {"value": v, "easing": easing}


def channel(frames):
    """frames: list of (time, value, easing)."""
    return {str(round(t, 3)): key(v, e) for t, v, e in frames}


def reload_clip(length, empty):
    """The magazine swap. Times in seconds; the empty reload adds the charging handle at the end."""
    z = [0, 0, 0]
    # Shared timing of the swap.
    grab, pull, gone, back, seat, tap = 0.3, 0.55, 0.62, 1.0, 1.3, 1.4
    hand_mag = HAND_ON_MAG
    hand_low = add(HAND_ON_MAG, [0.4, -8, 1.5])     # hand pulling the old magazine down and away
    hand_pouch = add(HAND_ON_MAG, [1.5, -12, 3])     # off screen, fetching the new one
    mag_low = [0, -8, 1.5]
    mag_pouch = [0, -12, 3]

    if empty:
        reach, pull_h, release, rest, untilt = 1.62, 1.82, 1.9, 2.15, 2.4
    else:
        rest, untilt = 1.65, length

    left = [
        (0, z, None),
        (grab, hand_mag, "in_out_sine"),
        (pull, hand_low, "in_quad"),
        (gone, hand_pouch, "out_quad"),
        (back, hand_pouch, None),
        (seat, add(hand_mag, [0, -0.6, 0]), "out_quad"),
        (tap, hand_mag, "out_back"),
    ]
    mag = [
        (0, z, None),
        (grab, z, None),
        (pull, mag_low, "in_quad"),
        (gone, mag_pouch, "out_quad"),
        (back, mag_pouch, None),
        (seat, [0, -0.6, 0], "out_quad"),
        (tap, z, "out_back"),
    ]
    mag_scale = [(0, [1, 1, 1], None), (gone - 0.01, [1, 1, 1], None), (gone, [0, 0, 0], "step"),
                 (back, [0, 0, 0], None), (back + 0.01, [1, 1, 1], "step")]
    bolt = []
    if empty:
        # The empty pose holds the handle back and fades out over the first 0.2 s: hold it there.
        left += [
            (reach, HAND_ON_HANDLE, "in_out_sine"),
            (pull_h, add(HAND_ON_HANDLE, [0, 0, 0.6]), "out_quad"),
            (release, add(HAND_ON_HANDLE, [0.6, 0.6, 1.4]), "out_quad"),
            (rest, z, "in_out_sine"),
        ]
        bolt = [
            (0, z, None),
            (0.2, [0, 0, BOLT_BACK], None),
            (reach, [0, 0, BOLT_BACK], None),
            (pull_h, [0, 0, BOLT_BACK + 0.6], "out_quad"),
            (release, z, "in_quad"),
        ]
    else:
        left.append((rest, z, "in_out_sine"))
    gun_rot = [(0, z, None), (0.25, TILT["rotation"], "out_quad"), (untilt - 0.35, TILT["rotation"], None), (untilt, z, "in_out_sine")]
    gun_pos = [(0, z, None), (0.25, TILT["position"], "out_quad"), (untilt - 0.35, TILT["position"], None), (untilt, z, "in_out_sine")]
    # A small nod when the magazine seats.
    root_rot = [(0, z, None), (seat, z, None), (tap - 0.04, [-2.5, 0, 0], "out_quad"), (tap + 0.2, z, "out_quad")]

    bones = {
        "gun": {"rotation": channel(gun_rot), "position": channel(gun_pos)},
        "root": {"rotation": channel(root_rot)},
        "left_arm": {"position": channel(left)},
        "magazine": {"position": channel(mag), "scale": channel(mag_scale)},
    }
    if bolt:
        bones["bolt"] = {"position": channel(bolt)}
    return {"length": length, "bones": bones}


def animation():
    z = [0, 0, 0]
    return {
        "bones": {
            "root": {"pivot": GRIP, "rotation": [0, 3, 0]},
            "gun": {"parent": "root", "pivot": GRIP},
            "bolt": {"parent": "gun", "pivot": [9.25, 6.4, 6.6]},
            "magazine": {"parent": "gun", "pivot": MAG_TOP},
            "right_arm": {"parent": "gun", "pivot": add(GRIP, [0.3, 0, 0]), "rotation": [58.3, 34.9, 0]},
            "left_arm": {"parent": "gun", "pivot": LEFT, "rotation": [48.8, -37.6, 0]},
        },
        "clips": {
            "idle": {"loop": True, "length": 4, "bones": {"root": {
                "position": channel([(0, z, None), (2, [0, -0.15, 0], "in_out_sine"), (4, z, "in_out_sine")]),
                "rotation": channel([(0, z, None), (2, [0.4, 0, 0.2], "in_out_sine"), (4, z, "in_out_sine")])}}},
            "aim": {"bones": {"root": {"position": [0, 0, 4], "rotation": [3.5, -3, 0]},
                              "right_arm": {"position": [0, -3, 0], "rotation": [20, 0, 0]}}},
            "sprint": {"bones": {"root": {"position": [0, 1.5, 0], "rotation": [-16, 14, 18]}}},
            "empty": {"bones": {"bolt": {"position": [0, 0, BOLT_BACK]}}},
            "fire": {"length": 0.3, "bones": {
                "root": {"position": channel([(0, z, None), (0.03, [0, 0.3, 1.6], "out_quad"), (0.25, z, "out_cubic")]),
                         "rotation": channel([(0, z, None), (0.03, [5, 0, -1], "out_quad"), (0.3, z, "out_back")])},
                "bolt": {"position": channel([(0, z, None), (0.03, [0, 0, BOLT_BACK], "out_quad"), (0.1, z, "in_quad")])}}},
            "fire_aim": {"length": 0.3, "bones": {
                "root": {"position": channel([(0, z, None), (0.03, [0, 0.1, 1.0], "out_quad"), (0.22, z, "out_cubic")]),
                         "rotation": channel([(0, z, None), (0.03, [2.5, 0, -0.5], "out_quad"), (0.3, z, "out_back")])},
                "bolt": {"position": channel([(0, z, None), (0.03, [0, 0, BOLT_BACK], "out_quad"), (0.1, z, "in_quad")])}}},
            "dry_fire": {"length": 0.2, "bones": {"root": {"rotation": channel([(0, z, None), (0.04, [0.8, 0, 0], "out_quad"), (0.2, z, "in_out_sine")])}}},
            "reload": reload_clip(1.8, False),
            "reload_empty": reload_clip(2.4, True),
        },
    }


def main():
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(animation(), indent=2) + "\n")
    print("wrote", OUT)


if __name__ == "__main__":
    main()
