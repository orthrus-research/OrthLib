"""Independent native cover composition oracles for one explicit finite corpus.

This validates fixture geometry, packing, native emission and retained pixels.
It does not qualify donor artwork, a donor adapter, translucency or the R3 matrix.
"""
from __future__ import annotations

import hashlib
import itertools
import math
import re
import struct

FACES = ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST")
SPINS = ("NORTH", "WEST", "EAST", "SOUTH")
MODES = ("PROXY", "FLUID", "ITEM", "ENERGY", "MACHINE_ON", "MACHINE_OFF")
DATA_PATH = "data/surfaces-cover_composition_native.json"
CAPTURES = {f"screenshots/surfaces-cover_composition_{kind}_{side.lower()}.png": [512, 512] if kind == "adjacency"
            else [512, 192] if kind == "digital" else [256, 64]
            for side in FACES for kind in ("adjacency", "digital", "fluid_base")}
CASE_IDS = tuple(f"adjacency:{side}:{mask:02d}" for side in FACES for mask in range(64)) + tuple(
    f"digital:{side}:{spin}:{mode}" for side in FACES for spin in SPINS for mode in MODES)
CHECKS = ("cover_composition_adjacency_inventory", "cover_composition_digital_inventory",
          "cover_composition_native_packing", "cover_composition_native_emission",
          "cover_composition_fluid_glass_offset", "cover_composition_fluid_glass_pixels",
          "cover_composition_layer_state_restored")
POLICY = "single_matrix_last_transformation_operation_wins"
REFERENCES = {"CoverBase.java:73-77": "33826b2c025a4c8e456fb16e520c09fcc1fb0fd9261a9fcf0dfba82e40a6f744",
              "CoverDigitalInterface.java:981-1017": "61fc7e81bd41ae0f5dad8f6ac92a38863429782dfd9648181fd7f3acd366ad48"}
CCL_REFERENCE = {"artifact": "codechickenlib-3.2.3.358-dev.jar",
                 "sha256": "b7106bc0e4b2fd97c690087b2b049f614ba5b93b630c27059bc26a8f99a69682",
                 "evidence": "Shared Transformation.operationID; CCRenderPipeline.rebuild retains last successful operation; Textures.renderFace appends TransformationList after supplied Rotation"}
LIMITS = ["Verification-only consumer policies; no donor API compatibility",
          "Vanilla iron, stone and glass are fixture resources; donor artwork is not reproduced",
          "Glass uses CUTOUT_MIPPED and is not a translucency claim", "Optional emissive route is not exercised",
          "Direct native renderer on actual WorldClient; no native chunk request ownership is inferred"]
_AXIS = (1, 1, 2, 2, 0, 0)
_COLOR = dict(zip(MODES, (0xff9a7ac4, 0xff3e8bc0, 0xff86aa65, 0xffe7bc4b, 0xff64bc9b, 0xff8c7b70)))
_PLATE, _DIGITAL, _GLASS = ("orthlib:verification/composition-" + name for name in ("plate", "digital", "glass"))
_BACKGROUND = bytes((31, 43, 59, 255))
_COMMON = {"native_quads", "native_emitted_words", "vertices", "foreground", "pixel_sha256", "tile", "view",
           "packing_matches_definition", "restored", "attachment", "expected_quads", "sheet", "requested_layer"}
_ADJACENCY = _COMMON | {"adjacent_cover_mask", "thickness", "source_faces", "argb"}
_DIGITAL_FIELDS = _COMMON | {"spin", "mode", "base_transform", "glass_transform", "incoming_front_offset",
                            "glass_additional_local_offset", "rotation_appended_to_source_ops",
                            "source_rotation_applied_to_translation", "base_argb", "glass_argb"}
_FLUID_FIELDS = {"actual_glass_displacement", "base_only_sheet", "base_only_tile", "base_only_pixel_sha256",
                 "base_only_foreground", "base_only_vertices", "base_only_restored"}


def _require(condition, label):
    if not condition:
        raise ValueError("Cover composition " + label)


def _object(value, fields, label):
    _require(type(value) is dict and set(value) == set(fields), label + " field inventory differs")
    return value


def _integer(value, label, low=0, high=2**63 - 1):
    _require(type(value) is int and low <= value <= high, label + " must be a bounded integer")
    return value


def _number(value, label, low=-4096, high=4096):
    _require(type(value) in (int, float) and low <= value <= high and math.isfinite(value),
             label + " must be finite and bounded")
    return float(value)


def _list(value, count, label):
    _require(type(value) is list and len(value) == count, label + " length differs")
    return value


def _near(value, expected, label, tolerance=1e-12):
    if isinstance(expected, (tuple, list)):
        for actual, wanted in zip(_list(value, len(expected), label), expected):
            _near(actual, wanted, label, tolerance)
    else:
        _require(abs(_number(value, label) - expected) <= tolerance, label + " disagrees with independent oracle")


def _signed(value):
    return value if value < 2**31 else value - 2**32


def _f32(value):
    return struct.unpack(">f", struct.pack(">f", value))[0]


def _word(value):
    return struct.unpack(">i", struct.pack(">f", value))[0]


def _float(word):
    value = struct.unpack(">f", struct.pack(">i", _integer(word, "packed word", -2**31, 2**31 - 1)))[0]
    return _number(value, "packed float")


def _interpolate(low, high, coordinate):
    # Native TextureAtlasSprite performs separate float span/product/divide/add.
    return _f32(_f32(low) + _f32(_f32(_f32(_f32(high) - _f32(low)) * _f32(coordinate * 16)) / 16))


def _normal(side):
    result = [0, 0, 0]
    index = FACES.index(side)
    result[_AXIS[index]] = 1 if index % 2 else -1
    return result


def _bounds(side):
    index = FACES.index(side)
    result = [0., 0., 0., 1., 1., 1.]
    result[_AXIS[index] + (0 if index % 2 else 3)] = .875 if index % 2 else .125
    return result


def _corners(bounds, face):
    index = FACES.index(face)
    axis = _AXIS[index]
    tangent = [candidate for candidate in range(3) if candidate != axis]
    result = []
    for ends in itertools.product((0, 3), repeat=2):
        point = [0., 0., 0.]
        point[axis] = bounds[axis + (3 if index % 2 else 0)]
        for coordinate, end in zip(tangent, ends):
            point[coordinate] = bounds[coordinate + end]
        result.append(point)
    return result


def _transform(side, spin, outward):
    # Rotate the X/Z square about its centre; only vertical attachments spin.
    quarter = {"NORTH": 0, "WEST": 1, "EAST": -1, "SOUTH": 2}[spin] if side in ("DOWN", "UP") else 0
    cosine, sine = {0: (1, 0), 1: (0, 1), -1: (0, -1), 2: (-1, 0)}[quarter]
    normal = _normal(side)
    return [cosine, 0, sine, .5 - .5 * (cosine + sine) + normal[0] * outward,
            0, 1, 0, normal[1] * outward,
            -sine, 0, cosine, .5 - .5 * (cosine - sine) + normal[2] * outward]


def _apply(matrix, point):
    return [sum(matrix[row * 4 + axis] * point[axis] for axis in range(3)) + matrix[row * 4 + 3]
            for row in range(3)]


def _inverse(matrix, point):
    shifted = [point[row] - matrix[row * 4 + 3] for row in range(3)]
    return [sum(matrix[row * 4 + axis] * shifted[row] for row in range(3)) for axis in range(3)]


def _uv(point, face, bounds):
    axis = _AXIS[FACES.index(face)]
    u = point[2] if axis == 0 else point[0]
    # U runs left to right as seen from outside, as the game's default face UVs do: reversed on NORTH and EAST.
    if face in ("NORTH", "EAST"):
        u = 1 - u
    v = point[2] if axis == 1 else 1 - point[1]
    if face == "DOWN":
        v = bounds[2] + bounds[5] - v
    return [u, v]


def _quad(value, side, face, matrix, sprite_id, material, argb, atlas):
    row = _object(value, ("face", "words", "source_xyz", "source_uv", "argb", "sprite", "material", "tint", "diffuse"), "quad")
    _require(row["face"] == face and row["sprite"] == sprite_id and row["diffuse"] is True, "quad face/sprite/diffuse differs")
    _require(_integer(row["material"], "material") == material and _integer(row["tint"], "tint", -1, -1) == -1,
             "quad material/tint differs")
    _require(_integer(row["argb"], "ARGB", -2**31, 2**31 - 1) == _signed(argb), "quad colour differs")
    words = [_integer(word, "ITEM word", -2**31, 2**31 - 1) for word in _list(row["words"], 28, "ITEM words")]
    positions = [[_number(value, "source position") for value in _list(point, 3, "source point")]
                 for point in _list(row["source_xyz"], 4, "source vertices")]
    bounds = _bounds(side)
    remaining = [_apply(matrix, point) for point in _corners(bounds, face)]
    for point in positions:
        match = next((index for index, corner in enumerate(remaining)
                      if all(abs(a - b) <= 1e-12 for a, b in zip(point, corner))), None)
        _require(match is not None, "source geometry differs from registered face corners")
        remaining.pop(match)
    normal = _normal(face)
    for corner in range(4):
        a, b, c = (positions[(corner + offset) % 4] for offset in range(3))
        first = [b[axis] - a[axis] for axis in range(3)]
        second = [c[axis] - b[axis] for axis in range(3)]
        cross = [first[1] * second[2] - first[2] * second[1], first[2] * second[0] - first[0] * second[2],
                 first[0] * second[1] - first[1] * second[0]]
        _require(sum(a * b for a, b in zip(cross, normal)) > 0, "quad winding is not coherently outward")
    color = (argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16)
    normal_word = sum(((component * 127) & 255) << (axis * 8) for axis, component in enumerate(normal))
    for vertex, point in enumerate(positions):
        local_uv = _uv(_inverse(matrix, point), face, bounds)
        _near(_list(row["source_uv"], 4, "source UV")[vertex], local_uv, "source UV")
        expected = [_word(component) for component in point] + [_signed(color),
                    _word(_interpolate(atlas[0], atlas[1], local_uv[0])),
                    _word(_interpolate(atlas[2], atlas[3], local_uv[1])), normal_word]
        _require(words[vertex * 7:vertex * 7 + 7] == expected, "ITEM positions/colour/UV/normal/padding disagree")
    return words


def _emission(row, quads):
    count = len(quads) * 4
    _require(_integer(row["vertices"], "emitted vertices") == count, "native vertex count differs")
    words = [_integer(word, "BLOCK word", -2**31, 2**31 - 1)
             for word in _list(row["native_emitted_words"], count * 7, "native BLOCK words")]
    lit = 0
    for vertex in range(count):
        source, offset = quads[vertex // 4], (vertex % 4) * 7
        block = words[vertex * 7:vertex * 7 + 7]
        for axis in range(3):
            _near(_float(block[axis]), _float(source[offset + axis]), "native emitted position", 1e-6)
        _require(block[4:6] == source[offset + 4:offset + 6], "native emitted UV changed")
        colour, original = block[3] & 0xffffffff, source[offset + 3] & 0xffffffff
        _require(colour >> 24 == 255 and all((colour >> shift & 255) <= (original >> shift & 255)
                 for shift in (0, 8, 16)), "native light colour exceeds its untinted material")
        light = block[6] & 0xffffffff
        _require(light & 0xffff <= 240 and light >> 16 <= 240, "native lightmap exceeds registered world light bounds")
        lit += light != 0
    _require(lit > 0, "native emission contains no observed world light")


def _tile(images, sheet, tile, columns, row, prefix=""):
    path = "screenshots/surfaces-" + sheet + ".png"
    _require(path in CAPTURES and path in images, "capture missing: " + path)
    image = images[path]
    _require([getattr(image, "width", None), getattr(image, "height", None)] == CAPTURES[path]
             and type(getattr(image, "rgba", None)) is bytes and len(image.rgba) == image.width * image.height * 4,
             "capture shape/storage differs")
    x, y = tile % columns * 64, tile // columns * 64
    _require(x + 64 <= image.width and y + 64 <= image.height, "tile outside capture")
    raw = b"".join(image.rgba[((y + line) * image.width + x) * 4:((y + line) * image.width + x + 64) * 4]
                   for line in range(64))
    digest = row.get(prefix + "pixel_sha256")
    _require(type(digest) is str and re.fullmatch(r"[0-9a-f]{64}", digest) is not None
             and hashlib.sha256(raw).hexdigest() == digest, "PNG tile hash differs from native readback")
    foreground = sum(raw[offset:offset + 4] != _BACKGROUND for offset in range(0, len(raw), 4))
    _require(_integer(row.get(prefix + "foreground"), "foreground", 101, 4095) == foreground,
             "PNG foreground differs or is vacuous")
    _require(all(alpha == 255 for alpha in raw[3::4]), "opaque/cutout capture has unexpected alpha")
    return raw


def _row(row, side, faces, materials, atlas, matrices, images, tile, sheet):
    _require(row["attachment"] == side and row["view"] == side and row["sheet"] == sheet
             and row["requested_layer"] == "CUTOUT_MIPPED", "row attachment/view/layer/sheet differs")
    _require(_integer(row["expected_quads"], "quad count") == len(faces)
             and _integer(row["tile"], "tile") == tile, "row quad count or tile differs")
    _require(row["packing_matches_definition"] is True and row["restored"] is True, "native packing/state failed")
    packed = []
    for value, face, (sprite, material, color), matrix in zip(
            _list(row["native_quads"], len(faces), "native quads"), faces, materials, matrices):
        packed.append(_quad(value, side, face, matrix, sprite, material, color, atlas[sprite]))
    _emission(row, packed)
    return _tile(images, sheet, tile, 8, row)


def validate(data, images):
    """Return derived exact cases; all malformed or contradictory evidence rejects."""
    _object(data, ("schema", "tile_size", "columns", "fluid_base_columns", "background_argb", "adjacency_rows", "digital_rows",
                   "sprites", "digital_operation_policy", "ccl_reference", "behavior_references", "limits"), "artifact")
    for field, value in (("schema", 1), ("tile_size", 64), ("columns", 8), ("fluid_base_columns", 4),
                         ("background_argb", _signed(0xff1f2b3b))):
        _require(_integer(data[field], field, -2**31, 2**31 - 1) == value, "capture contract differs")
    _require(data["digital_operation_policy"] == POLICY and data["ccl_reference"] == CCL_REFERENCE
             and data["behavior_references"] == REFERENCES and data["limits"] == LIMITS, "source policy/provenance/scope differs")
    _require(type(images) is dict and set(CAPTURES) <= set(images), "composition capture inventory is incomplete")
    atlas = {}
    for key, name in ((_PLATE, "iron_block"), (_DIGITAL, "stone"), (_GLASS, "glass")):
        sprite = _object(_object(data["sprites"], (_PLATE, _DIGITAL, _GLASS), "sprites")[key],
                         ("name", "min_u", "max_u", "min_v", "max_v"), "sprite")
        _require(sprite["name"] == "minecraft:blocks/" + name, "native sprite selection differs")
        bounds = [_number(sprite[field], field, 0, 1) for field in ("min_u", "max_u", "min_v", "max_v")]
        _require(_f32(bounds[0]) < _f32(bounds[1]) and _f32(bounds[2]) < _f32(bounds[3]), "sprite interval collapsed")
        atlas[key] = bounds
    identity = _transform("NORTH", "NORTH", 0)
    adjacency_pixels = {}
    total_quads = 0
    for row, (side, mask) in zip(_list(data["adjacency_rows"], 384, "adjacency rows"), itertools.product(FACES, range(64))):
        _object(row, _ADJACENCY, "adjacency row")
        _require(_integer(row["adjacent_cover_mask"], "adjacency mask", 0, 63) == mask
                 and _integer(row["argb"], "plate ARGB", -2**31, 2**31 - 1) == _signed(0xff7ca9d3), "adjacency input changed")
        _near(row["thickness"], .125, "plate thickness", 0)
        axis = _AXIS[FACES.index(side)]
        faces = [face for index, face in enumerate(FACES) if _AXIS[index] == axis or not mask & (1 << index)]
        _require(row["source_faces"] == faces, "adjacency suppression removed the wrong source faces")
        sheet = "cover_composition_adjacency_" + side.lower()
        pixels = _row(row, side, faces, [(_PLATE, 0, 0xff7ca9d3)] * len(faces), atlas, [identity] * len(faces), images, mask, sheet)
        effective = mask & ~sum(1 << index for index in range(6) if _AXIS[index] == axis)
        key = side, effective
        _require(key not in adjacency_pixels or adjacency_pixels[key] == pixels,
                 "irrelevant attachment-axis mask bits changed native pixels")
        adjacency_pixels[key] = pixels
        total_quads += len(faces)
    digital_pixels = {}
    changed_glass = preserved_base = 0
    for row, (side, spin, mode) in zip(_list(data["digital_rows"], 144, "digital rows"), itertools.product(FACES, SPINS, MODES)):
        fluid = mode == "FLUID"
        _object(row, _DIGITAL_FIELDS | (_FLUID_FIELDS if fluid else set()), "digital row")
        _require(row["spin"] == spin and row["mode"] == mode, "digital case order differs")
        base = _transform(side, spin, .001)
        glass = _transform(side, spin, .0025)
        _near(row["base_transform"], base, "base transform")
        if fluid:
            _near(row["glass_transform"], glass, "glass transform")
        else:
            _require(row["glass_transform"] is None and row["glass_argb"] is None, "non-fluid case contains glass")
        _near(row["incoming_front_offset"], .001, "front offset", 0)
        _near(row["glass_additional_local_offset"], .0015 if fluid else 0, "glass offset", 0)
        _require(row["rotation_appended_to_source_ops"] is (mode != "PROXY")
                 and row["source_rotation_applied_to_translation"] is (side in ("DOWN", "UP")), "source operation selection differs")
        _require(_integer(row["base_argb"], "base ARGB", -2**31, 2**31 - 1) == _signed(_COLOR[mode]), "mode colour differs")
        materials = [(_DIGITAL, 0, _COLOR[mode])] + ([(_GLASS, 1, 0xffaaddee)] if fluid else [])
        tile = SPINS.index(spin) * 6 + MODES.index(mode)
        pixels = _row(row, side, [side] * len(materials), materials, atlas, [base, glass][:len(materials)], images,
                      tile, "cover_composition_digital_" + side.lower())
        if side not in ("DOWN", "UP"):
            key = side, mode
            _require(key not in digital_pixels or digital_pixels[key] == pixels, "ignored horizontal spin changed native pixels")
            digital_pixels[key] = pixels
        if fluid:
            _require(_integer(row["glass_argb"], "glass ARGB", -2**31, 2**31 - 1) == _signed(0xffaaddee), "glass colour differs")
            _near(row["actual_glass_displacement"], [value * .0015 for value in _normal(side)], "glass displacement")
            sheet = "cover_composition_fluid_base_" + side.lower()
            _require(row["base_only_sheet"] == sheet and _integer(row["base_only_tile"], "control tile") == SPINS.index(spin)
                     and _integer(row["base_only_vertices"], "control vertices") == 4 and row["base_only_restored"] is True,
                     "fluid baseline capture contract differs")
            control = _tile(images, sheet, SPINS.index(spin), 4, row, "base_only_")
            changed_base = sum(pixels[offset:offset + 4] != control[offset:offset + 4] != _BACKGROUND
                               for offset in range(0, len(pixels), 4))
            retained = sum(pixels[offset:offset + 4] == control[offset:offset + 4] != _BACKGROUND for offset in range(0, len(pixels), 4))
            _require(changed_base > 0 and retained > 0, "glass must change base pixels and preserve base through cutout holes")
            changed_glass += changed_base
            preserved_base += retained
        total_quads += len(materials)
    return {"cases": list(CASE_IDS), "adjacencyCases": 384, "digitalCases": 144, "fluidCompositions": 24,
            "nativeQuads": total_quads, "nativeVertices": total_quads * 4, "capturedTiles": 552,
            "controlNativeQuads": 24, "controlNativeVertices": 96,
            "glassChangedPixels": changed_glass, "basePixelsPreserved": preserved_base,
            "operationPolicy": POLICY, "donorArtworkQualified": False, "ownerMigrationQualified": False,
            "translucencyQualified": False, "completeR3MatrixQualified": False}
