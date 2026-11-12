"""Generates the LED bumper block models, blockstate and textures.

Run from the repo root:  python tools/gen_bumper_assets.py

The bumper is authored facing north (screen face toward -z), on the cabinet plane at the
back of the cell (z 13.25..16), like led_panel.json. Units are pixels (1/16 block).
Keep CROWN_* in LedBumperBlock in sync with the shackle bow below (inside of the bow at
x 8, y 7.4, z 14.75).
"""
import json
import os
import random

from PIL import Image

ROOT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "assets", "ndidisplays")
MODELS = os.path.join(ROOT, "models", "block")
TEX = os.path.join(ROOT, "textures", "block")

STEEL = "ndidisplays:block/led_bumper_steel"
ZINC = "ndidisplays:block/led_bumper_zinc"
LOCK = "ndidisplays:block/led_bumper_lock"


def face_uv(face, f, t):
    """A UV rect the size of the face, kept inside the 16x16 texture."""
    x0, y0, z0 = f
    x1, y1, z1 = t
    w, h = {
        "north": (x1 - x0, y1 - y0), "south": (x1 - x0, y1 - y0),
        "east": (z1 - z0, y1 - y0), "west": (z1 - z0, y1 - y0),
        "up": (x1 - x0, z1 - z0), "down": (x1 - x0, z1 - z0),
    }[face]
    w = max(0.25, min(16.0, w))
    h = max(0.25, min(16.0, h))
    # spread small parts over the texture so the noise does not repeat on every bolt
    u = (abs(x0) * 0.37 + abs(z0) * 0.21) % (16 - w) if w < 16 else 0
    v = (abs(y0) * 0.53 + abs(z0) * 0.11) % (16 - h) if h < 16 else 0
    return [round(u, 3), round(v, 3), round(u + w, 3), round(v + h, 3)]


def el(f, t, tex, skip=(), name=None):
    faces = {}
    for face in ("north", "south", "east", "west", "up", "down"):
        if face in skip:
            continue
        faces[face] = {"texture": tex, "uv": face_uv(face, f, t)}
    e = {"from": list(f), "to": list(t), "faces": faces}
    if name:
        e["name"] = name
    return e


def bar():
    """Square tube, base flange, pickup plate with its hole, quick-lock levers."""
    s, z = "#steel", "#zinc"
    parts = [
        # 50 x 50 mm square tube along the cabinet top
        el((0, 0.5, 13.5), (16, 3, 16), s, skip=("east", "west"), name="tube"),
        # flange plate bolted to the cabinet top, a little wider than the tube
        el((0, 0, 13.25), (16, 0.5, 16), s, skip=("east", "west"), name="flange"),
        # pickup plate standing on the tube, one 18 mm hole at the centre of gravity
        el((1, 3, 14.5), (7.4, 5.5, 15.0), s, name="plate_left"),
        el((8.6, 3, 14.5), (15, 5.5, 15.0), s, name="plate_right"),
        el((7.4, 3, 14.5), (8.6, 3.8, 15.0), s, skip=("east", "west"), name="plate_under_hole"),
        el((7.4, 5.0, 14.5), (8.6, 5.5, 15.0), s, skip=("east", "west"), name="plate_over_hole"),
        # two spare pickup holes, drawn as zinc grommets on both faces
        el((3.6, 3.8, 14.45), (4.4, 4.6, 15.05), z, skip=("east", "west", "up", "down"), name="spare_hole_l"),
        el((11.6, 3.8, 14.45), (12.4, 4.6, 15.05), z, skip=("east", "west", "up", "down"), name="spare_hole_r"),
        # quick-lock levers on the screen side, locking the bar to the cabinet
        el((2.5, 0.8, 13.1), (4.0, 2.4, 13.5), "#lock", name="lock_left"),
        el((12.0, 0.8, 13.1), (13.5, 2.4, 13.5), "#lock", name="lock_right"),
        # locating cones into the cabinet top (visible under the flange edge)
        el((4.6, -0.6, 14.4), (5.4, 0, 15.1), z, skip=("up",), name="cone_left"),
        el((10.6, -0.6, 14.4), (11.4, 0, 15.1), z, skip=("up",), name="cone_right"),
    ]
    return parts


def cap(side):
    """End plate and its bolt heads on an open end of the bar (left = +x for a north screen)."""
    s, z = "#steel", "#zinc"
    if side == "left":
        return [el((15.5, 0.3, 13.3), (16, 3.3, 16), s, name="end_plate"),
                el((15.9, 1.2, 14.2), (16.3, 1.9, 14.9), z, name="end_bolt_a"),
                el((15.9, 1.2, 15.0), (16.3, 1.9, 15.7), z, name="end_bolt_b")]
    return [el((0, 0.3, 13.3), (0.5, 3.3, 16), s, name="end_plate"),
            el((-0.3, 1.2, 14.2), (0.1, 1.9, 14.9), z, name="end_bolt_a"),
            el((-0.3, 1.2, 15.0), (0.1, 1.9, 15.7), z, name="end_bolt_b")]


def pin(z):
    """Shackle pin through the centre hole, along z, with its head and its nut."""
    return [
        el((7.6, 4.0, 13.7), (8.4, 4.8, 15.8), z, name="pin"),
        el((7.4, 3.8, 13.35), (8.6, 5.0, 13.7), z, name="pin_head"),
        el((7.45, 3.85, 15.8), (8.55, 4.95, 16.2), z, name="pin_nut"),
        el((7.9, 4.25, 16.2), (8.1, 4.55, 16.5), "#lock", name="cotter"),
    ]


def shackle():
    """Bow shackle, 3.25 t, through the centre hole; the hook bears on the inside of the bow at y 7.4."""
    z = "#zinc"
    return pin(z) + [
        el((7.6, 4.8, 13.7), (8.4, 6.9, 14.2), z, name="ear_front"),
        el((7.6, 4.8, 15.3), (8.4, 6.9, 15.8), z, name="ear_back"),
        el((7.6, 6.9, 13.9), (8.4, 7.4, 14.4), z, name="bow_front"),
        el((7.6, 6.9, 15.1), (8.4, 7.4, 15.6), z, name="bow_back"),
        el((7.6, 7.4, 14.1), (8.4, 8.2, 15.4), z, name="bow_crown"),
    ]


def clamp():
    """Truss adapter: two flat straps from the shackle pin up to a half-coupler on the chord above."""
    s, z = "#steel", "#zinc"
    return pin(z) + [
        el((7.6, 4.0, 14.0), (8.4, 14.5, 14.4), s, name="strap_front"),
        el((7.6, 4.0, 15.1), (8.4, 14.5, 15.5), s, name="strap_back"),
        el((7.6, 13.0, 14.4), (8.4, 14.5, 15.1), s, skip=("east", "west"), name="strap_spacer"),
        # half-coupler around a 48-51 mm chord: body, hinged jaw and its T-bolt
        el((6.4, 14.5, 13.6), (9.6, 15.6, 15.9), z, name="coupler_base"),
        el((6.6, 15.6, 13.6), (9.4, 18.6, 14.3), z, name="coupler_jaw_front"),
        el((6.6, 15.6, 15.2), (9.4, 18.6, 15.9), z, name="coupler_jaw_back"),
        el((6.6, 18.6, 13.6), (9.4, 19.2, 15.9), z, name="coupler_top"),
        el((9.4, 16.6, 15.4), (10.6, 17.4, 16.1), "#lock", name="coupler_bolt"),
    ]


def model(elements, item=False):
    m = {
        "parent": "block/block",
        "ambientocclusion": False,
        "textures": {"steel": STEEL, "zinc": ZINC, "lock": LOCK, "particle": STEEL},
        "elements": elements,
    }
    if item:
        m["display"] = {
            "gui": {"rotation": [30, 225, 0], "translation": [0, 3, 0], "scale": [0.9, 0.9, 0.9]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.4, 0.4, 0.4]},
            "fixed": {"rotation": [0, 180, 0], "translation": [0, 4, -5], "scale": [0.8, 0.8, 0.8]},
            "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, -2], "scale": [0.375, 0.375, 0.375]},
            "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 3, 0], "scale": [0.4, 0.4, 0.4]},
        }
    return m


def write_json(path, data):
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(data, fh, indent=2)
        fh.write("\n")


def blockstate():
    parts = []
    for facing, y in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
        def apply(m):
            a = {"model": "ndidisplays:block/" + m}
            if y:
                a["y"] = y
            return a
        parts.append({"when": {"facing": facing}, "apply": apply("led_bumper_bar")})
        parts.append({"when": {"facing": facing, "joined_left": "false"}, "apply": apply("led_bumper_cap_left")})
        parts.append({"when": {"facing": facing, "joined_right": "false"}, "apply": apply("led_bumper_cap_right")})
        parts.append({"when": {"facing": facing, "clamped": "false"}, "apply": apply("led_bumper_shackle")})
        parts.append({"when": {"facing": facing, "clamped": "true"}, "apply": apply("led_bumper_clamp")})
    return {"multipart": parts}


def noise_texture(path, base, spread, seed, edge=None, sheen=0):
    rnd = random.Random(seed)
    img = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            n = rnd.randint(-spread, spread)
            c = [max(0, min(255, base[i] + n + (sheen if (x + y) % 7 == 0 else 0))) for i in range(3)]
            if edge and (x in (0, 15) or y in (0, 15)):
                c = [max(0, min(255, c[i] + edge)) for i in range(3)]
            img.putpixel((x, y), (*c, 255))
    img.save(path)


def main():
    os.makedirs(MODELS, exist_ok=True)
    write_json(os.path.join(MODELS, "led_bumper_bar.json"), model(bar()))
    write_json(os.path.join(MODELS, "led_bumper_cap_left.json"), model(cap("left")))
    write_json(os.path.join(MODELS, "led_bumper_cap_right.json"), model(cap("right")))
    write_json(os.path.join(MODELS, "led_bumper_shackle.json"), model(shackle()))
    write_json(os.path.join(MODELS, "led_bumper_clamp.json"), model(clamp()))
    write_json(os.path.join(MODELS, "led_bumper_item.json"),
               model(bar() + cap("left") + cap("right") + shackle(), item=True))
    write_json(os.path.join(ROOT, "models", "item", "led_bumper.json"), {"parent": "ndidisplays:block/led_bumper_item"})
    write_json(os.path.join(ROOT, "blockstates", "led_bumper.json"), blockstate())
    # black powder-coated steel, galvanised shackle steel, red-orange lock levers / cotter pins
    noise_texture(os.path.join(TEX, "led_bumper_steel.png"), (34, 35, 38), 4, 11, edge=10)
    noise_texture(os.path.join(TEX, "led_bumper_zinc.png"), (168, 172, 176), 12, 12, sheen=22)
    noise_texture(os.path.join(TEX, "led_bumper_lock.png"), (196, 58, 30), 8, 13)


if __name__ == "__main__":
    main()
