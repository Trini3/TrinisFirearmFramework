#!/usr/bin/env python3
"""
Quick third-person preview of a tff:gun item: a player holding it, seen from the side, the front
and above, without launching the game.

Replays the chain the game uses for an item in the right hand (the player model's arm in the pose
guns use, vanilla's held-item offset and the gun's `thirdperson_righthand` display transform) and
draws the player as flat boxes and the gun's parts at rest, coloured from their textures. Good for
tuning the third-person display transform; check the result in game afterwards.

    python3 tools/preview/thirdperson.py mosin:mosin_nagant --out /tmp/third.png
    python3 tools/preview/thirdperson.py mosin:mosin_nagant --aim --out /tmp/third_aim.png

Guns are held with vanilla's crossbow pose, and with the bow pose while aiming (both arms forward).
Needs numpy and Pillow, and reads files under common/src/main/resources like viewmodel.py.
"""
import argparse
import math
import os
import sys

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from viewmodel import FACE_CORNERS, SHADE, Animation, Gun, Pose, Rx, Ry, Rz, T, apply, box_corners, item_transform  # noqa: E402

PX = 1 / 16
# Player model parts (HumanoidModel / PlayerModel, wide arms): pivot and box, in model pixels, y down.
PARTS = {
    "head": ((0, 0, 0), (-4, -8, -4), (4, 0, 4), (205, 160, 120)),
    "body": ((0, 0, 0), (-4, 0, -2), (4, 12, 2), (70, 150, 170)),
    "right_arm": ((-5, 2, 0), (-3, -2, -2), (1, 10, 2), (90, 175, 190)),
    "left_arm": ((5, 2, 0), (-1, -2, -2), (3, 10, 2), (90, 175, 190)),
    "right_leg": ((-1.9, 12, 0), (-2, 0, -2), (2, 12, 2), (60, 60, 140)),
    "left_leg": ((1.9, 12, 0), (-2, 0, -2), (2, 12, 2), (60, 60, 140)),
}


def arm_angles(aim):
    """(xRot, yRot) in radians of the right and left arm, head looking straight ahead."""
    if aim:  # HumanoidModel BOW_AND_ARROW
        return (-math.pi / 2, -0.1), (-math.pi / 2, 0.5)
    # AnimationUtils.animateCrossbowHold, holding in the right arm
    return (-math.pi / 2 + 0.1, -0.3), (-1.5, 0.6)


def part_matrix(pivot, angles=(0.0, 0.0)):
    """ModelPart.translateAndRotate: translate(pivot / 16), then rotationZYX(0, yRot, xRot)."""
    x_rot, y_rot = angles
    return T(*(c * PX for c in pivot)) @ Ry(math.degrees(y_rot)) @ Rx(math.degrees(x_rot))


def to_world(p):
    """Player model space (blocks, y down, facing -z) to the world, for a player facing south (+z)."""
    return np.array([p[0], 1.501 - p[1], -p[2]])


def scene(gun, aim):
    right, left = arm_angles(aim)
    quads = []
    for name, (pivot, lo, hi, colour) in PARTS.items():
        angles = right if name == "right_arm" else left if name == "left_arm" else (0.0, 0.0)
        m = part_matrix(pivot, angles)
        corners = [apply(m, c) for c in box_corners([v * PX for v in lo], [v * PX for v in hi])]
        for face, idx in FACE_CORNERS.items():
            quads.append(([to_world(corners[i]) for i in idx], colour, face))

    # ItemInHandLayer.submitArmWithItem for the right hand, then the display transform.
    hand = part_matrix(PARTS["right_arm"][0], right) @ Rx(-90) @ Ry(180) @ T(1 * PX, 2 * PX, -10 * PX)
    item = hand @ item_transform(gun.display.get("thirdperson_righthand"))
    pose = Pose(gun.animation)
    pose.reset()
    pose.compute(False)  # view-only bones sit on their parent outside first person
    for part in gun.parts:
        if part.get("flash") or part.get("attachment"):
            continue
        m = item @ pose.world.get(part.get("bone", "gun"), np.eye(4))
        if abs(np.linalg.det(m[:3, :3])) < 1e-12:
            continue
        for corners, colour, face in part["quads"]:
            quads.append(([to_world(apply(m, c)) for c in corners], colour, face))
    return quads


# Orthographic views: (screen x axis, screen y axis, toward the viewer), in world coordinates.
VIEWS = {
    "side (from the right)": ((0, 0, 1), (0, 1, 0), (-1, 0, 0)),
    "front": ((1, 0, 0), (0, 1, 0), (0, 0, 1)),
    "top": ((-1, 0, 0), (0, 0, 1), (0, 1, 0)),
}


def draw_view(quads, axes, title, size=360, scale=110):
    sx, sy, toward = (np.array(a, dtype=float) for a in axes)
    img = Image.new("RGB", (size, size), (120, 160, 210))
    d = ImageDraw.Draw(img)
    centre = np.array([0, 0.9, 0.3]) if sy[1] else np.array([0, 0, 0.4])

    def screen(p):
        q = p - centre
        return (size / 2 + scale * q.dot(sx), size / 2 - scale * q.dot(sy))

    if sy[1]:
        ground = size / 2 + scale * centre[1]
        d.rectangle((0, ground, size, size), fill=(90, 130, 60))
    faces = []
    for corners, colour, face in quads:
        depth = sum(c.dot(toward) for c in corners) / len(corners)
        shade = SHADE.get(face, 0.8)
        faces.append((depth, [screen(c) for c in corners], tuple(int(v * shade) for v in colour)))
    for _, pts, colour in sorted(faces, key=lambda f: f[0]):
        d.polygon(pts, fill=colour, outline=tuple(max(0, v - 40) for v in colour))
    d.text((6, 6), title, fill=(255, 255, 255))
    return img


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("item", help="item id, e.g. mosin:mosin_nagant")
    ap.add_argument("--aim", action="store_true", help="the aiming pose (both arms forward)")
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    gun = Gun(args.item)
    quads = scene(gun, args.aim)
    views = [draw_view(quads, axes, title) for title, axes in VIEWS.items()]
    out = Image.new("RGB", (sum(v.width for v in views), views[0].height))
    x = 0
    for v in views:
        out.paste(v, (x, 0))
        x += v.width
    out.save(args.out)
    print(args.out)


if __name__ == "__main__":
    sys.exit(main())
