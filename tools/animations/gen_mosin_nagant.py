#!/usr/bin/env python3
"""Writes the test Mosin-Nagant's animation file (assets/mosin/tff/animations/mosin_nagant.json).

The hold poses and the fire kick are plain numbers, but the bolt work is easier to get right
in code: the right hand has to stay on the bolt knob while the handle turns up around the bolt
and the bolt slides back, rounds have to sit in the hand and land where the open action shows
them, and the spent case has to leave the bolt face. So this script works out those paths and
writes ordinary keyframes. Retune the numbers below and run it again:

    python3 tools/animations/gen_mosin_nagant.py
    python3 tools/preview/viewmodel.py mosin:mosin_nagant --sheet cycle --frames 12 --out /tmp/cycle.png

Model coordinates are pixels: x grows to the gun's right (the bolt handle side), y up, and the
muzzle points to -z.
"""
import json
import math
import pathlib

OUT = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/mosin/tff/animations/mosin_nagant.json"

GRIP = (8.0, 3.6, 15.0)           # root pivot: the right hand's grip on the wrist of the stock
RIGHT_PIVOT = (8.3, 3.6, 15.0)    # right hand on the grip
RIGHT_ROT = (58.3, 34.9, 0.0)
LEFT_PIVOT = (8.0, 3.4, 1.0)      # left hand under the fore-end
LEFT_ROT = (48.8, -37.6, 0.0)
BOLT_AXIS = (8.0, 5.875, 14.0)    # the bolt turns around this line (along z)
KNOB = (10.55, 5.85, 14.0)        # centre of the handle's knob, bolt closed
ROUND = (8.0, 5.79, 10.5)         # centre of a round lying in the open action

HANDLE_UP = 65.0                  # degrees the handle turns up
BOLT_BACK = 3.25                  # pixels the bolt slides back
RIM_GAP = 2.75                    # bolt travel left when the bolt face meets a round's rim

GRAB = (1.4, -0.5, 0.5)           # where the hand's pivot sits relative to the knob it holds
HOLD = (-1.8, -1.2, -0.3)         # where a held round sits relative to the hand's pivot
POUCH = (4.5, -10.0, 4.0)         # hand fetching a round, off screen (offset from the grip)
ABOVE = (2.6, 2.2, 0.6)           # hand bringing a round over the action (offset from ROUND)
PRESS_DEPTH = 0.9                 # how far the thumb pushes a round down
TILT_ROT = (6.0, 8.0, 18.0)       # gun turned to show the action while loading
TILT_POS = (-1.2, 1.6, 0.5)
CYCLE_TILT_ROT = (1.5, 0.0, 5.0)  # a lighter turn while working the bolt
CYCLE_AIM_DROP = (2.5, -3.5, -8.0)  # off the sights a little while working the bolt aimed


def r(v):
    return [round(x, 3) for x in v]


def add(a, b):
    return tuple(x + y for x, y in zip(a, b))


def sub(a, b):
    return tuple(x - y for x, y in zip(a, b))


def lerp(a, b, t):
    return tuple(x + (y - x) * t for x, y in zip(a, b))


def in_out_sine(t):
    return -(math.cos(math.pi * t) - 1) / 2


def in_quad(t):
    return t * t


def out_quad(t):
    return 1 - (1 - t) * (1 - t)


def in_out_quad(t):
    return 2 * t * t if t < 0.5 else 1 - (-2 * t + 2) ** 2 / 2


EASINGS = {None: lambda t: t, "linear": lambda t: t, "in_out_sine": in_out_sine, "in_quad": in_quad, "out_quad": out_quad,
           "in_out_quad": in_out_quad}


# ---------------------------------------------------------------- 4x4 matrices (column vectors, like JOML)

def mat_mul(a, b):
    return [[sum(a[i][k] * b[k][j] for k in range(4)) for j in range(4)] for i in range(4)]


def mat_apply(m, p):
    return tuple(m[i][0] * p[0] + m[i][1] * p[1] + m[i][2] * p[2] + m[i][3] for i in range(3))


def translate(v):
    return [[1, 0, 0, v[0]], [0, 1, 0, v[1]], [0, 0, 1, v[2]], [0, 0, 0, 1]]


def rot_x(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[1, 0, 0, 0], [0, c, -s, 0], [0, s, c, 0], [0, 0, 0, 1]]


def rot_y(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[c, 0, s, 0], [0, 1, 0, 0], [-s, 0, c, 0], [0, 0, 0, 1]]


def rot_z(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[c, -s, 0, 0], [s, c, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1]]


def bone_matrix(position, pivot, rotation):
    """A bone's local transform, as Pose.compute builds it (no scale)."""
    m = translate(add(position, pivot))
    for r in (rot_z(rotation[2]), rot_y(rotation[1]), rot_x(rotation[0])):
        m = mat_mul(m, r)
    return mat_mul(m, translate(tuple(-x for x in pivot)))


def rigid_inverse(m):
    rt = [[m[j][i] for j in range(3)] for i in range(3)]
    t = [-sum(rt[i][k] * m[k][3] for k in range(3)) for i in range(3)]
    return [rt[0] + [t[0]], rt[1] + [t[1]], rt[2] + [t[2]], [0, 0, 0, 1]]


def arm_direction(rotation):
    """Where an arm bone with this rotation points from the hand to the shoulder (arms lie along +z)."""
    x, y = math.radians(rotation[0]), math.radians(rotation[1])
    return (math.cos(x) * math.sin(y), -math.sin(x), math.cos(x) * math.cos(y))


def arm_rotation(direction):
    """The inverse of arm_direction: x and y rotation (z stays 0)."""
    d = direction
    n = math.sqrt(sum(c * c for c in d))
    d = tuple(c / n for c in d)
    return (math.degrees(math.asin(-d[1])), math.degrees(math.atan2(d[0], d[2])), 0.0)


def knob(angle, back):
    """The knob's centre with the handle turned up by angle degrees and the bolt slid back."""
    dx, dy = KNOB[0] - BOLT_AXIS[0], KNOB[1] - BOLT_AXIS[1]
    a = math.radians(angle)
    return (BOLT_AXIS[0] + dx * math.cos(a) - dy * math.sin(a),
            BOLT_AXIS[1] + dx * math.sin(a) + dy * math.cos(a),
            KNOB[2] + back)


def hand_on_knob(angle, back):
    return add(knob(angle, back), GRAB)


class Channel:
    def __init__(self):
        self.keys = {}

    def key(self, time, value, easing=None):
        value = r(value)
        self.keys[round(time, 4)] = value if easing in (None, "linear") else {"value": value, "easing": easing}
        return self

    def path(self, t0, t1, fn, easing_fn, steps=4):
        """Linear keyframes along fn(eased progress), so a hand can follow a turning handle."""
        for i in range(1, steps + 1):
            u = i / steps
            self.key(t0 + (t1 - t0) * u, fn(easing_fn(u)))
        return self

    def json(self):
        return {("%g" % t): v for t, v in sorted(self.keys.items())}

    def sample(self, time):
        """The value at time, as Channel.sample in the game does it."""
        keys = sorted(self.keys.items())
        values = [(t, (v["value"], v["easing"]) if isinstance(v, dict) else (v, None)) for t, v in keys]
        if time <= values[0][0]:
            return tuple(values[0][1][0])
        for (t0, (v0, _)), (t1, (v1, easing)) in zip(values, values[1:]):
            if time <= t1:
                u = 0 if t1 <= t0 else (time - t0) / (t1 - t0)
                return lerp(v0, v1, EASINGS[easing](u))
        return tuple(values[-1][1][0])


class Clip:
    def __init__(self, length=None, loop=False):
        self.length = length
        self.loop = loop
        self.bones = {}

    def ch(self, bone, channel):
        return self.bones.setdefault(bone, {}).setdefault(channel, Channel())

    def value(self, bone, channel, time, default=(0.0, 0.0, 0.0)):
        c = self.bones.get(bone, {}).get(channel)
        return default if c is None else c.sample(time)

    def json(self):
        out = {}
        if self.loop:
            out["loop"] = True
        if self.length is not None:
            out["length"] = self.length
        out["bones"] = {bone: {name: c.json() for name, c in channels.items()} for bone, channels in self.bones.items()}
        return out


ARM_LENGTH = 10.0  # pixels from the hand's pivot to the shoulder end of the arm
SAMPLE = 0.04      # seconds between the arm keyframes the reach is sampled at


def reach(clip, hand_path, side="right", base=((0, 0, 0), (0, 0, 0))):
    """
    Keyframes an arm so its hand follows hand_path (a Channel of hand positions in the gun's
    space; None for the left arm, whose hand stays put) while its shoulder end stays where it
    is at rest. The arm turns around the shoulder, as a real one does, instead of sliding
    across the screen, and the gun turning under it (the clip's gun channels) is allowed for.

    base is the arm offset other clips add underneath (the aim clip's, for cycle_aim).
    """
    pivot, rest_rot = (RIGHT_PIVOT, RIGHT_ROT) if side == "right" else (LEFT_PIVOT, LEFT_ROT)
    bone = side + "_arm"
    base_pos, base_rot = base
    rest_hand = add(pivot, base_pos)
    shoulder = add(rest_hand, tuple(ARM_LENGTH * c for c in arm_direction(add(rest_rot, base_rot))))
    pos = clip.ch(bone, "position")
    rot = clip.ch(bone, "rotation")
    steps = max(1, round(clip.length / SAMPLE))
    for i in range(steps + 1):
        t = clip.length * i / steps
        gun = bone_matrix(clip.value("gun", "position", t), GRIP, clip.value("gun", "rotation", t))
        hand = rest_hand if hand_path is None else hand_path.sample(t)
        shoulder_now = mat_apply(rigid_inverse(gun), shoulder)
        turned = arm_rotation(sub(shoulder_now, hand))
        pos.key(t, sub(hand, rest_hand))
        rot.key(t, sub(sub(turned, rest_rot), base_rot))



ZERO = (0.0, 0.0, 0.0)
ONE = (1.0, 1.0, 1.0)
HIDDEN = (0.0, 0.0, 0.0)
REST_HAND = RIGHT_PIVOT
POUCH_HAND = add(RIGHT_PIVOT, POUCH)
ABOVE_HAND = add(ROUND, ABOVE)
PRESSED_HAND = add(ABOVE_HAND, (0, -PRESS_DEPTH, 0))
READY_HAND = add(PRESSED_HAND, (0.2, 0.5, 0.2))

AIM_ROOT = ((0, 0, 8.5), (0, -3, 0))
AIM_RIGHT = ((0, -4, 0), (25, 0, 0))
AIM_LEFT = ((0, -1.5, 0), (10, 0, 0))


def held_round(hand):
    """Round position, in the gun's space, while the hand holds it."""
    return add(hand, HOLD)


def handle_turn(clip, t0, t1, a0, a1):
    clip.ch("handle", "rotation").key(t0, (0, 0, a0)).key(t1, (0, 0, a1), "in_out_sine")


def chamber_round(clip, t0, t1):
    """The bolt, sliding home from BOLT_BACK over t0..t1 (in_quad), pushes the round in the action into the chamber."""
    def back(u):
        return BOLT_BACK * (1 - in_quad(u))
    u_rim = math.sqrt(1 - RIM_GAP / BOLT_BACK)  # bolt face meets the rim
    pos = clip.ch("round", "position")
    pos.key(t0, ZERO)
    pos.key(t0 + (t1 - t0) * u_rim, ZERO)
    for i in range(1, 5):
        u = u_rim + (1 - u_rim) * i / 4
        pos.key(t0 + (t1 - t0) * u, (0, 0, back(u) - RIM_GAP))


def cycle(aimed=False):
    """Working the bolt after a shot. aimed: the version played while aiming (cycle_aim)."""
    c = Clip(length=0.8)
    grab, up, back, hold, fwd, down, end = 0.10, 0.20, 0.34, 0.38, 0.50, 0.58, 0.80
    handle_turn(c, grab, up, 0, HANDLE_UP)
    c.ch("handle", "rotation").key(fwd, (0, 0, HANDLE_UP)).key(down, (0, 0, 0), "in_out_sine")
    c.ch("bolt", "position").key(up, ZERO).key(back, (0, 0, BOLT_BACK), "out_quad").key(hold, (0, 0, BOLT_BACK)).key(fwd, ZERO, "in_quad")

    base_right, base_left = (AIM_RIGHT, AIM_LEFT) if aimed else ((ZERO, ZERO), (ZERO, ZERO))
    rest = add(RIGHT_PIVOT, base_right[0])
    hand = Channel()
    hand.key(0, rest).key(grab, hand_on_knob(0, 0), "out_quad")
    hand.path(grab, up, lambda u: hand_on_knob(HANDLE_UP * u, 0), in_out_sine)
    hand.path(up, back, lambda u: hand_on_knob(HANDLE_UP, BOLT_BACK * u), out_quad, steps=3)
    hand.key(hold, hand_on_knob(HANDLE_UP, BOLT_BACK))
    hand.path(hold, fwd, lambda u: hand_on_knob(HANDLE_UP, BOLT_BACK * (1 - u)), in_quad, steps=3)
    hand.path(fwd, down, lambda u: hand_on_knob(HANDLE_UP * (1 - u), 0), in_out_sine)
    hand.key(end, rest, "in_out_sine")

    # The spent case rides out on the bolt face, then flips away to the right.
    case = c.ch("case", "position")
    case.key(0, ZERO).key(up - 0.001, ZERO).key(up, (0, 0, -RIM_GAP)).key(back, (0, 0, -RIM_GAP))
    case.key(back + 0.07, (4.0, 4.5, -RIM_GAP - 0.8), "out_quad").key(back + 0.14, (7.5, 3.0, -RIM_GAP - 1.6), "in_quad")
    case.key(end - 0.001, (7.5, 3.0, -RIM_GAP - 1.6)).key(end, ZERO)
    c.ch("case", "rotation").key(back, ZERO).key(back + 0.14, (-150, 70, 30)).key(end - 0.001, (-150, 70, 30)).key(end, ZERO)
    c.ch("case", "scale").key(0, ONE).key(back + 0.13, ONE).key(back + 0.14, HIDDEN).key(end - 0.001, HIDDEN).key(end, ONE)

    # The next round shows once the case is out of the way, and the bolt pushes it home.
    c.ch("round", "scale").key(0, HIDDEN).key(back + 0.06, HIDDEN).key(back + 0.07, ONE)
    chamber_round(c, hold, fwd)

    tilt = c.ch("gun", "rotation")
    tilt.key(0, ZERO).key(0.16, CYCLE_TILT_ROT, "out_quad").key(0.56, CYCLE_TILT_ROT).key(end, ZERO, "in_out_sine")
    if aimed:
        # Come off the sights a little so the bolt and hand show.
        c.ch("gun", "position").key(0, ZERO).key(0.16, CYCLE_AIM_DROP, "out_quad").key(0.56, CYCLE_AIM_DROP).key(end, ZERO, "in_out_sine")
    # The bolt's jolts reach the gun: a nudge back at the end of the pull, forward when it closes.
    c.ch("root", "position").key(0, ZERO).key(back, ZERO).key(back + 0.04, (0, 0, 0.3), "out_quad").key(hold + 0.02, ZERO, "in_out_sine") \
        .key(fwd, ZERO).key(fwd + 0.03, (0, 0, -0.25), "out_quad").key(fwd + 0.12, ZERO, "in_out_sine")
    reach(c, hand, "right", base_right)
    reach(c, None, "left", base_left)
    return c


def load_round(c, hand, t_off, t_above, t_press, t_end):
    """Hand goes to the pouch, comes back with a round, presses it in, and lifts."""
    hand.key(t_off, POUCH_HAND, "in_quad").key(t_above, ABOVE_HAND, "out_quad")
    hand.key(t_press, PRESSED_HAND, "in_out_quad").key(t_end, READY_HAND, "out_quad")

    bolt = (0, 0, BOLT_BACK)
    loading = c.ch("loading_round", "position")
    loading.key(t_off, sub(sub(held_round(POUCH_HAND), ROUND), bolt))
    loading.key(t_above, sub(sub(held_round(ABOVE_HAND), ROUND), bolt), "out_quad")
    loading.key(t_press, sub(ZERO, bolt), "in_out_quad")
    scale = c.ch("loading_round", "scale")
    scale.key(0, HIDDEN).key(t_off, HIDDEN).key(t_off + 0.001, ONE).key(t_press, ONE).key(t_press + 0.001, HIDDEN)


def reload_first():
    c = Clip(length=1.2)
    tilt_in, up, back, off, above, press, end = 0.18, 0.28, 0.40, 0.62, 0.92, 1.06, 1.20
    c.ch("gun", "rotation").key(0, ZERO).key(tilt_in, TILT_ROT, "out_quad")
    c.ch("gun", "position").key(0, ZERO).key(tilt_in, TILT_POS, "out_quad")
    handle_turn(c, tilt_in, up, 0, HANDLE_UP)
    c.ch("bolt", "position").key(up, ZERO).key(back, (0, 0, BOLT_BACK), "out_quad")

    hand = Channel()
    hand.key(0, REST_HAND).key(tilt_in, hand_on_knob(0, 0), "out_quad")
    hand.path(tilt_in, up, lambda u: hand_on_knob(HANDLE_UP * u, 0), in_out_sine)
    hand.path(up, back, lambda u: hand_on_knob(HANDLE_UP, BOLT_BACK * u), out_quad, steps=3)
    load_round(c, hand, off, above, press, end)
    # The action shows no round until the first one is pressed in.
    c.ch("round", "scale").key(0, HIDDEN).key(press, HIDDEN).key(press + 0.001, ONE)
    reach(c, hand, "right")
    reach(c, None, "left")
    return c


def reload_round():
    c = Clip(length=0.6)
    off, above, press, end = 0.18, 0.42, 0.54, 0.60
    c.ch("gun", "rotation").key(0, TILT_ROT).key(end, TILT_ROT)
    c.ch("gun", "position").key(0, TILT_POS).key(end, TILT_POS)
    c.ch("handle", "rotation").key(0, (0, 0, HANDLE_UP))
    c.ch("bolt", "position").key(0, (0, 0, BOLT_BACK))
    hand = Channel()
    hand.key(0, READY_HAND)
    load_round(c, hand, off, above, press, end)
    # The new round pushes the last one down into the magazine, then becomes the one on top.
    c.ch("round", "position").key(0, ZERO).key(above, ZERO).key(press, (0, -0.55, 0), "in_out_quad").key(press + 0.001, ZERO)
    reach(c, hand, "right")
    reach(c, None, "left")
    return c


def reload_end():
    c = Clip(length=0.6)
    grab, fwd, down, end = 0.12, 0.26, 0.34, 0.60
    c.ch("gun", "rotation").key(0, TILT_ROT).key(down, TILT_ROT).key(end, ZERO, "in_out_sine")
    c.ch("gun", "position").key(0, TILT_POS).key(down, TILT_POS).key(end, ZERO, "in_out_sine")
    c.ch("bolt", "position").key(0, (0, 0, BOLT_BACK)).key(grab, (0, 0, BOLT_BACK)).key(fwd, ZERO, "in_quad")
    c.ch("handle", "rotation").key(0, (0, 0, HANDLE_UP)).key(fwd, (0, 0, HANDLE_UP)).key(down, ZERO, "in_out_sine")
    hand = Channel()
    hand.key(0, READY_HAND).key(grab, hand_on_knob(HANDLE_UP, BOLT_BACK), "out_quad")
    hand.path(grab, fwd, lambda u: hand_on_knob(HANDLE_UP, BOLT_BACK * (1 - u)), in_quad, steps=3)
    hand.path(fwd, down, lambda u: hand_on_knob(HANDLE_UP * (1 - u), 0), in_out_sine)
    hand.key(end, REST_HAND, "in_out_sine")
    chamber_round(c, grab, fwd)
    reach(c, hand, "right")
    reach(c, None, "left")
    return c


def simple(bones, length=None, loop=False):
    return dict(({"length": length} if length is not None else {}), **({"loop": True} if loop else {}), bones=bones)


def main():
    animation = {
        "bones": {
            "root": {"pivot": list(GRIP), "rotation": [0, 3, 0]},
            "gun": {"parent": "root", "pivot": list(GRIP)},
            "bolt": {"parent": "gun", "pivot": list(BOLT_AXIS)},
            "handle": {"parent": "bolt", "pivot": list(BOLT_AXIS)},
            "case": {"parent": "bolt", "pivot": [8, 5.79, 10.8], "view_only": True},
            "loading_round": {"parent": "bolt", "pivot": list(ROUND), "view_only": True},
            "round": {"parent": "gun", "pivot": list(ROUND), "view_only": True},
            "right_arm": {"parent": "gun", "pivot": list(RIGHT_PIVOT), "rotation": list(RIGHT_ROT)},
            "left_arm": {"parent": "gun", "pivot": list(LEFT_PIVOT), "rotation": list(LEFT_ROT)},
        },
        "clips": {
            "idle": simple({"root": {
                "position": {"0": [0, 0, 0], "2": {"value": [0, -0.15, 0], "easing": "in_out_sine"}, "4": {"value": [0, 0, 0], "easing": "in_out_sine"}},
                "rotation": {"0": [0, 0, 0], "2": {"value": [0.4, 0, 0.2], "easing": "in_out_sine"}, "4": {"value": [0, 0, 0], "easing": "in_out_sine"}},
            }}, length=4, loop=True),
            "aim": simple({
                "root": {"position": list(AIM_ROOT[0]), "rotation": list(AIM_ROOT[1])},
                "right_arm": {"position": list(AIM_RIGHT[0]), "rotation": list(AIM_RIGHT[1])},
                "left_arm": {"position": list(AIM_LEFT[0]), "rotation": list(AIM_LEFT[1])},
            }),
            "sprint": simple({"root": {"position": [0, 1.5, 0], "rotation": [-16, 14, 18]}}),
            # No rounds left: none shows in the open action.
            "empty": simple({"round": {"scale": [0, 0, 0]}}),
            "fire": simple({"root": {
                "position": {"0": [0, 0, 0], "0.04": {"value": [0, 0.35, 2.6], "easing": "out_quad"}, "0.38": {"value": [0, 0, 0], "easing": "out_cubic"}},
                "rotation": {"0": [0, 0, 0], "0.04": {"value": [7, 0.5, -1.5], "easing": "out_quad"}, "0.42": {"value": [0, 0, 0], "easing": "out_back"}},
            }}, length=0.42),
            "fire_aim": simple({"root": {
                "position": {"0": [0, 0, 0], "0.04": {"value": [0, 0.15, 1.6], "easing": "out_quad"}, "0.32": {"value": [0, 0, 0], "easing": "out_cubic"}},
                "rotation": {"0": [0, 0, 0], "0.04": {"value": [3.5, 0, 0], "easing": "out_quad"}, "0.36": {"value": [0, 0, 0], "easing": "out_back"}},
            }}, length=0.36),
            "dry_fire": simple({"root": {
                "rotation": {"0": [0, 0, 0], "0.05": {"value": [0.8, 0, 0], "easing": "out_quad"}, "0.2": {"value": [0, 0, 0], "easing": "out_quad"}},
            }}, length=0.25),
            "cycle": cycle().json(),
            "cycle_aim": cycle(aimed=True).json(),
            "reload": reload_first().json(),
            "reload_round": reload_round().json(),
            "reload_end": reload_end().json(),
        },
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(animation, indent=2) + "\n")
    print(OUT)


if __name__ == "__main__":
    main()
