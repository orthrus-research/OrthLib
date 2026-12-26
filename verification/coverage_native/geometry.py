"""Independent numeric and framebuffer reconciliation for the registered geometry scene."""
from __future__ import annotations

import hashlib
import itertools
import math
import re
import struct

POSITION_TOLERANCE = 2e-6
UV_TOLERANCE = 2e-6
NORMAL_TOLERANCE = .5 / 127 + 1e-6
FACES = ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST")
FACE_AXIS = (1, 1, 2, 2, 0, 0)
FACE_SIGN = (-1, 1, -1, 1, -1, 1)
GEOMETRY_FACES = ("min_x", "max_x", "min_y", "max_y", "min_z", "max_z")
BOX_TO_NATIVE = dict(zip(GEOMETRY_FACES, ("WEST", "EAST", "DOWN", "UP", "NORTH", "SOUTH")))
CHANNELS = (0, 1, 127, 128, 254, 255)
WIDTH_BITS = (0x3e000000, 0x3e800000, 0x3ec00000, 0x3f000000,
              0x3f400000, 0x3f600000, 0x3f733333, 0x3f800000)
LOW_BITS = (0x3ee00000, 0x3ec00000, 0x3ea00000, 0x3e800000,
            0x3e000000, 0x3d800000, 0x3cccccd0, 0)
HIGH_BITS = (0x3f100000, 0x3f200000, 0x3f300000, 0x3f400000,
             0x3f600000, 0x3f700000, 0x3f79999a, 0x3f800000)
BORDER_DIRECTIONS = ((2, 3, 4, 5), (2, 3, 4, 5), (1, 0, 5, 4),
                     (1, 0, 4, 5), (1, 0, 2, 3), (1, 0, 3, 2))


def _require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError("Geometry evidence: " + message)


def _integer(value, label: str, low: int = -(2**31), high: int = 2**31 - 1) -> int:
    _require(type(value) is int and low <= value <= high, label + " is not a bounded integer")
    return value


def _number(value, label: str, low: float = -1e9, high: float = 1e9) -> float:
    _require(type(value) in (int, float) and low <= value <= high and math.isfinite(value),
             label + " is not a finite bounded number")
    return float(value)


def _fields(value, expected: set[str], label: str) -> dict:
    _require(isinstance(value, dict) and set(value) == expected, label + " fields differ from the registered protocol")
    return value


def _rows(value, length: int, label: str) -> list:
    _require(isinstance(value, list) and len(value) == length, label + " case count differs")
    return value


def _float_word(value: int) -> float:
    value = _integer(value, "packed float word")
    result = struct.unpack("<f", struct.pack("<I", value & 0xffffffff))[0]
    _require(math.isfinite(result), "nonfinite packed vertex component")
    return result


def _float_bits(value: int) -> float:
    return struct.unpack("<f", struct.pack("<I", value))[0]


def _signed_word(value: int) -> int:
    return value if value < 2**31 else value - 2**32


def _color_word(argb: int) -> int:
    return _signed_word((argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16))


def _normal(face: str) -> tuple[float, float, float]:
    index = FACES.index(face)
    return tuple(FACE_SIGN[index] if axis == FACE_AXIS[index] else 0 for axis in range(3))


def _dominant(normal) -> str:
    axis = max(range(3), key=lambda component: abs(normal[component]))
    return (("WEST", "EAST"), ("DOWN", "UP"), ("NORTH", "SOUTH"))[axis][normal[axis] >= 0]


def _rectangle(face: str, low, high, *, mirror_down: bool = False) -> list[tuple[float, ...]]:
    index = FACES.index(face)
    fixed = FACE_AXIS[index]
    free = [axis for axis in range(3) if axis != fixed]
    points = []
    for first, second in itertools.product((0, 1), repeat=2):
        point = list(low)
        point[fixed] = low[fixed] if FACE_SIGN[index] < 0 else high[fixed]
        point[free[0]] = (low, high)[first][free[0]]
        point[free[1]] = (low, high)[second][free[1]]
        u = point[2] if fixed == 0 else point[0]
        # U runs left to right as seen from outside, as the game's default face UVs do: reversed on NORTH and EAST.
        if face in ("NORTH", "EAST"):
            u = 1 - u
        v = point[2] if fixed == 1 else 1 - point[1]
        if face == "DOWN" and mirror_down:
            v = low[2] + high[2] - v
        points.append((*point, u, v))
    return points


def _cross(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def _dot(a, b):
    return sum(left * right for left, right in zip(a, b))


def _compound_vertex(point):
    x, y, z, u, v = point
    return (-2 * x + .5 * y + 1.25, .5 * y + .25 * z - .125, 1.5 * z + .5, u, v)


def _compound_normal(face):
    # Cross the two transformed plane tangents, then account for the map's
    # negative determinant. This does not reuse the production inverse routine.
    columns = ((-2, 0, 0), (.5, .5, 0), (0, .25, 1.5))
    index = FACES.index(face)
    axis = FACE_AXIS[index]
    raw = _cross(columns[(axis + 1) % 3], columns[(axis + 2) % 3])
    length = math.sqrt(_dot(raw, raw))
    return tuple(-FACE_SIGN[index] * value / length for value in raw)


def _packed_quad(row: dict, vertices, normal, sprite, color: int, label: str) -> list[int]:
    _fields(row, {"face", "words"}, label)
    _require(row["face"] == _dominant(normal), label + " native light face differs")
    words = _rows(row["words"], 28, label + " packed ITEM words")
    for word in words:
        _integer(word, label + " word")
    expected = list(vertices)
    seen = set()
    actual_positions = []
    for index in range(4):
        vertex = words[index * 7:(index + 1) * 7]
        position = tuple(_float_word(word) for word in vertex[:3])
        actual_positions.append(position)
        matches = [candidate for candidate, point in enumerate(expected)
                   if all(abs(position[axis] - point[axis]) <= POSITION_TOLERANCE for axis in range(3))]
        _require(len(matches) == 1 and matches[0] not in seen, label + " missing, duplicated or changed corner")
        seen.add(matches[0])
        reference = expected[matches[0]]
        for channel, minimum, maximum in ((4, sprite[0], sprite[1]), (5, sprite[2], sprite[3])):
            observed = _float_word(vertex[channel])
            desired = minimum + (maximum - minimum) * reference[channel - 1]
            _require(abs(observed - desired) <= UV_TOLERANCE, label + " UV attachment differs")
        _require(vertex[3] == color, label + " native color word differs")
        packed_normal = vertex[6] & 0xffffffff
        _require(packed_normal >> 24 == 0, label + " ITEM padding differs")
        for axis in range(3):
            byte = (packed_normal >> (8 * axis)) & 255
            observed = (byte if byte < 128 else byte - 256) / 127
            _require(abs(observed - normal[axis]) <= NORMAL_TOLERANCE, label + " signed-byte normal differs")
    for index in range(4):
        a, b, c = (actual_positions[(index + shift) % 4] for shift in range(3))
        first = tuple(b[axis] - a[axis] for axis in range(3))
        second = tuple(c[axis] - b[axis] for axis in range(3))
        _require(_dot(_cross(first, second), normal) > 0, label + " native winding is degenerate or reversed")
    return words


def _hash_quads(quads) -> str:
    digest = hashlib.sha256()
    for row in quads:
        for word in row["words"]:
            digest.update(struct.pack("<i", _integer(word, "hash word")))
    return digest.hexdigest()


def _pipe_inputs():
    result = []
    for width in range(8):
        for mask in range(64):
            result.append((f"base_t{width}_m{mask}", width, mask, 0, 0))
        for direction in range(6):
            bit = 1 << direction
            for kind, connected in enumerate((0, bit, 63 ^ bit, 63)):
                for flags in range(4):
                    result.append((f"terminal_t{width}_d{direction}_c{kind}_f{flags}", width, connected,
                                   bit if flags & 1 else 0, bit if flags & 2 else 0))
    return result


def _pipe_rectangles(width: int, connected: int, smaller: int, covered: int):
    low, high = _float_bits(LOW_BITS[width]), _float_bits(HIGH_BITS[width])
    result = []
    for direction, face in enumerate(FACES):
        if not connected & (1 << direction):
            opened = connected == 0 or connected == 1 << (direction ^ 1)
            result.append((face, (low,) * 3, (high,) * 3, opened))
    for direction, face in enumerate(FACES):
        bit = 1 << direction
        if not connected & bit:
            continue
        axis = FACE_AXIS[direction]
        if width != 7:
            minimum, maximum = [low] * 3, [high] * 3
            if FACE_SIGN[direction] < 0:
                minimum[axis], maximum[axis] = 0, low
            else:
                minimum[axis], maximum[axis] = high, 1
            for side, lateral in enumerate(FACES):
                if FACE_AXIS[side] != axis:
                    result.append((lateral, tuple(minimum), tuple(maximum), False))
        closed = bool(smaller & bit)
        shifted = not closed and bool(covered & bit)
        plane = (.001 if shifted else 0) if FACE_SIGN[direction] < 0 else (.999 if shifted else 1)
        minimum, maximum = [low] * 3, [high] * 3
        minimum[axis] = maximum[axis] = plane
        result.append((face, tuple(minimum), tuple(maximum), not closed))
    return result


def _sprite(value) -> tuple[float, ...]:
    values = tuple(_number(component, "atlas bound", 0, 1) for component in _rows(value, 4, "atlas bounds"))
    _require(values[0] < values[1] and values[2] < values[3], "atlas bounds are not ordered")
    return values


def _validate_geometry(rows, sprite) -> int:
    _rows(rows, 12, "native geometry")
    index = 0
    for box_face in GEOMETRY_FACES:
        face = BOX_TO_NATIVE[box_face]
        for kind in ("nonunit", "compound"):
            row = _fields(rows[index], {"id", "quads", "vertices", "nativeFace", "sha256", "nativeQuads"}, "geometry row")
            label = f"geometry_{kind}_{box_face}"
            _require(row["id"] == label and type(row["quads"]) is int and row["quads"] == 1
                     and type(row["vertices"]) is int and row["vertices"] == 4, label + " identity/count differs")
            vertices = _rectangle(face, (-.25, .125, -.5), (.75, .875, .25), mirror_down=True)
            normal = _normal(face)
            if kind == "compound":
                vertices = [_compound_vertex(vertex) for vertex in vertices]
                normal = _compound_normal(face)
            quads = _rows(row["nativeQuads"], 1, label)
            _packed_quad(quads[0], vertices, normal, sprite, -1, label)
            _require(row["nativeFace"] == _dominant(normal), label + " light metadata disagrees")
            _require(row["sha256"] == _hash_quads(quads), label + " packed hash disagrees")
            index += 1
    return index


def _validate_colors(rows) -> int:
    _rows(rows, 1296, "native colors")
    for index, (alpha, red, green, blue) in enumerate(itertools.product(CHANNELS, repeat=4)):
        row = _fields(rows[index], {"id", "red", "green", "blue", "alpha", "observedWord", "tint", "diffuse", "nativeColorWords"}, "color row")
        label = f"rgba_{red}_{green}_{blue}_{alpha}"
        _require(row["id"] == label, "native color case order/identity differs")
        for name, expected in (("red", red), ("green", green), ("blue", blue), ("alpha", alpha)):
            _require(_integer(row[name], label + "." + name, 0, 255) == expected, label + " channel input differs")
        desired = _signed_word(red | green << 8 | blue << 16 | alpha << 24)
        _require(_integer(row["observedWord"], label + " observed word") == desired, label + " packed channel order differs")
        for word in _rows(row["nativeColorWords"], 4, label + " native vertex colors"):
            _require(_integer(word, label + " vertex color") == desired, label + " vertex color differs")
        _require(_integer(row["tint"], label + " tint", -1, 65535) == (-1, 0, 65535)[index % 3], label + " tint policy differs")
        _require(row["diffuse"] is (index % 2 == 0), label + " diffuse policy differs")
    return len(rows)


def _validate_pipes(rows, parts, sprite) -> int:
    _rows(rows, 1280, "native pipe summaries")
    packed = []
    _rows(parts, 4, "native pipe parts")
    for part in parts:
        _fields(part, {"schema", "cases"}, "pipe part")
        _require(type(part["schema"]) is int and part["schema"] == 1, "pipe part schema differs")
        packed.extend(_rows(part["cases"], 320, "pipe part cases"))
    total = 0
    for index, (label, width, connected, smaller, covered) in enumerate(_pipe_inputs()):
        row = _fields(rows[index], {"id", "thicknessBits", "connected", "smaller", "covered", "quads", "openFaces", "sideFaces", "omittedZeroAreaFaces", "sha256"}, "pipe summary")
        count = 6 if width == 7 else 6 + 4 * connected.bit_count()
        opened = 6 if connected == 0 else connected.bit_count() - (connected & smaller).bit_count() + (connected.bit_count() == 1)
        expected = {"thicknessBits": WIDTH_BITS[width], "connected": connected, "smaller": smaller,
                    "covered": covered, "quads": count, "openFaces": opened, "sideFaces": count - opened,
                    "omittedZeroAreaFaces": 4 * connected.bit_count() if width == 7 else 0}
        _require(row["id"] == label, "pipe summary case order/identity differs")
        for field, value in expected.items():
            _require(_integer(row[field], label + "." + field, 0) == value, label + " " + field + " differs")
        data = _fields(packed[index], {"id", "nativeQuads"}, "pipe packed row")
        _require(data["id"] == label, "pipe packed case order/identity differs")
        quads = _rows(data["nativeQuads"], count, label + " native quads")
        rectangles = _pipe_rectangles(width, connected, smaller, covered)
        for quad_index, (quad, (face, low, high, is_open)) in enumerate(zip(quads, rectangles)):
            color = _color_word(0xffe09040 if is_open else 0xff4070b0)
            _packed_quad(quad, _rectangle(face, low, high), _normal(face), sprite, color, label + ":" + str(quad_index))
        _require(row["sha256"] == _hash_quads(quads), label + " native array hash differs")
        total += count
    _require(total == 21120, "complete native pipe matrix quad total differs")
    return total


def _validate_frames(rows, sprite) -> int:
    _rows(rows, 64, "native frame cover masks")
    total = 0
    for covered, row in enumerate(rows):
        _fields(row, {"covered", "quads", "sha256", "nativeQuads"}, "frame row")
        count = 6 - covered.bit_count()
        _require(_integer(row["covered"], "frame covered", 0, 63) == covered
                 and _integer(row["quads"], "frame quad count", 0, 6) == count, "frame identity/count differs")
        quads = _rows(row["nativeQuads"], count, "frame packed quads")
        expected = [face for direction, face in enumerate(FACES) if not covered & (1 << direction)]
        for quad, face in zip(quads, expected):
            _packed_quad(quad, _rectangle(face, (.001,) * 3, (.999,) * 3), _normal(face), sprite,
                         _color_word(0xff4070b0), "frame " + str(covered) + ":" + face)
        _require(row["sha256"] == (_hash_quads(quads) if quads else "empty"), "frame packed hash differs")
        total += count
    _require(total == 192, "frame aggregate faces differ")
    return total


def _validate_machine_masks(rows, sprite) -> int:
    _rows(rows, 128, "machine masks")
    total = 0
    for index, (inset, mask) in enumerate(itertools.product((False, True), range(64))):
        row = _fields(rows[index], {"inset", "mask", "quads", "generalCount", "faceBucketCounts", "nativeQuads"}, "machine mask row")
        count = 6 if inset else mask.bit_count()
        _require(row["inset"] is inset and _integer(row["mask"], "machine mask", 0, 63) == mask,
                 "machine mask identity differs")
        _require(_integer(row["quads"], "machine quads", 0, 6) == count
                 and _integer(row["generalCount"], "general bucket", 0, 6) == (6 if inset else 0), "machine general/cull count differs")
        buckets = _rows(row["faceBucketCounts"], 6, "machine face buckets")
        expected_buckets = [0 if inset or not mask & (1 << direction) else 1 for direction in range(6)]
        _require(all(type(value) is int and value == expected for value, expected in zip(buckets, expected_buckets)),
                 "machine cull buckets differ")
        low, high = ((.125, .25, .375), (.875, .75, .625)) if inset else ((0, 0, 0), (1, 1, 1))
        quads = _rows(row["nativeQuads"], count, "machine native quads")
        expected_faces = [face for direction, face in enumerate(FACES) if inset or mask & (1 << direction)]
        for quad, face in zip(quads, expected_faces):
            _packed_quad(quad, _rectangle(face, low, high, mirror_down=True), _normal(face), sprite, -1,
                         "machine " + str(inset) + ":" + str(mask) + ":" + face)
        total += count
    _require(total == 576, "machine mask aggregate faces differ")
    return total


def _border_vertices(face: str, border: int):
    direction = FACES.index(face)
    normal = _normal(face)
    top = _normal(("NORTH", "NORTH", "UP", "UP", "UP", "UP")[direction])
    right = _normal(("EAST", "EAST", "WEST", "EAST", "SOUTH", "NORTH")[direction])
    low_u, high_u, low_v, high_v = ((-.49, .49, .38, .49), (-.49, .49, -.49, -.38),
                                   (-.49, -.38, -.49, .49), (.38, .49, -.49, .49))[border]
    points = []
    for horizontal, vertical in itertools.product((0, 1), repeat=2):
        u, v = (low_u, high_u)[horizontal], (low_v, high_v)[vertical]
        point = tuple(.5 + normal[axis] * .501 + right[axis] * u + top[axis] * v for axis in range(3))
        points.append((*point, horizontal, 1 - vertical))
    return points


def _validate_borders(rows, sprite) -> int:
    _rows(rows, 96, "native border matrix")
    total = 0
    for index, (direction, mask) in enumerate(itertools.product(range(6), range(16))):
        row = _fields(rows[index], {"id", "face", "connected", "blocked", "desired", "observed", "disconnected", "nativeQuads"}, "border row")
        label = f"face{direction}_b{mask}"
        world = sum(1 << BORDER_DIRECTIONS[direction][border] for border in range(4) if mask & (1 << border))
        connected = world | (1 << direction) | (1 << (direction ^ 1))
        _require(row["id"] == label, "border case identity/order differs")
        expected = {"face": direction, "connected": connected, "blocked": 63,
                    "desired": mask, "observed": mask, "disconnected": 0}
        for field, value in expected.items():
            _require(_integer(row[field], label + "." + field, 0, 63) == value, label + " " + field + " differs")
        selected = [border for border in range(4) if mask & (1 << border)]
        quads = _rows(row["nativeQuads"], len(selected), label + " native strips")
        for quad, border in zip(quads, selected):
            _packed_quad(quad, _border_vertices(FACES[direction], border), _normal(FACES[direction]), sprite,
                         _color_word((0xffff4040, 0xff40ff40, 0xff4040ff, 0xffffff40)[border]), label + ":" + str(border))
        total += len(selected)
    _require(total == 192, "native border aggregate strips differ")
    return total


def _validate_native_inputs(data: dict, parts: list[dict]) -> dict:
    _fields(data, {"schema", "geometry", "colors", "pipes", "frames", "masks", "borders", "positionTolerance",
                   "uvTolerance", "spriteBounds"}, "native input artifact")
    _require(type(data["schema"]) is int and data["schema"] == 1, "native input schema differs")
    _require(_number(data["positionTolerance"], "position tolerance") == POSITION_TOLERANCE
             and _number(data["uvTolerance"], "UV tolerance") == UV_TOLERANCE, "numeric tolerances changed after registration")
    sprite = _sprite(data["spriteBounds"])
    geometry = _validate_geometry(data["geometry"], sprite)
    colors = _validate_colors(data["colors"])
    pipe_quads = _validate_pipes(data["pipes"], parts, sprite)
    frame_quads = _validate_frames(data["frames"], sprite)
    machine_quads = _validate_machine_masks(data["masks"], sprite)
    border_quads = _validate_borders(data["borders"], sprite)
    return {"geometryCases": geometry, "nativeColorCases": colors, "nativePipeCases": 1280,
            "nativePipeQuads": pipe_quads, "nativeFrameCases": 64, "machineMaskCases": 128, "borderCases": 96,
            "nativeFrameQuads": frame_quads, "machineMaskQuads": machine_quads, "nativeBorderQuads": border_quads,
            "vertexByteOrder": "LITTLE_ENDIAN"}


PIXEL_CHECKER_COLORS = (0xffe02b41, 0xff36c977, 0xff385fe1, 0xfff0c331)
PIXEL_ALPHAS = (0, 1, 127, 128, 254, 255)


def _pixels_rgba(argb):
    return ((argb >> 16) & 255, (argb >> 8) & 255, argb & 255, (argb >> 24) & 255)


def _pixels_region(image, x, y, width, height, expected, label):
    # Interior regions stay well away from the deliberately white checker edge,
    # quadrant seams and projected quad boundaries; there is no raster-edge
    # allowance that could admit a missing or shifted interior.
    stats = image.rectangle_stats(x, y, width, height)
    _require(stats["count"] == width * height, label + " region sample count differs")
    for channel in range(4):
        tolerance = 0 if channel == 3 else 1
        _require(stats["channelMin"][channel] >= expected[channel] - tolerance
                 and stats["channelMax"][channel] <= expected[channel] + tolerance,
                 label + " framebuffer region differs from independent channel oracle")


def _pixels_image(images, name):
    path = "screenshots/geometry-" + name + ".png"
    _require(path in images, "finite native framebuffer omitted: " + name)
    image = images[path]
    _require(image.width == 128 and image.height == 128, name + " framebuffer dimensions differ")
    _require(all(alpha == 255 for alpha in image.rgba[3::4]), name + " framebuffer is not opaque")
    return image


def _pixels_state_snapshot(value, label):
    # Exact observations made by CoverageState, independently type checked before
    # equality. Empty or symmetricly truncated maps must never establish cleanup.
    import json
    named = {"depthWrite", "clearDepth", "alphaReference", "viewport", "color", "clearColor", "colorMask",
             "projection", "modelView", "texture:33984", "texture:33985", "textureEnabled:33984",
             "textureEnabled:33985", "lightmapX", "lightmapY"}
    scalar = {str(key) for key in (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979,
                                  32969, 32968, 32971, 32970, 2932, 2885, 3009, 2900, 3333, 3317)}
    flags = {"enabled:" + str(key) for key in (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)}
    _fields(value, named | scalar | flags, label)
    for key in scalar | {"texture:33984", "texture:33985"}:
        _integer(value[key], label + "." + key, 0)
    for key in flags | {"depthWrite", "textureEnabled:33984", "textureEnabled:33985"}:
        _require(type(value[key]) is bool, label + "." + key + " must be boolean")
    for key in ("clearDepth", "alphaReference", "lightmapX", "lightmapY"):
        _number(value[key], label + "." + key)
    for key, size in (("viewport", 4), ("color", 4), ("clearColor", 4), ("colorMask", 4),
                      ("projection", 16), ("modelView", 16)):
        _require(isinstance(value[key], str), label + "." + key + " must retain the native array string")
        try:
            components = json.loads(value[key])
        except (ValueError, TypeError) as failure:
            raise ValueError(label + "." + key + " is not an array") from failure
        _rows(components, size, label + "." + key)
        for component in components:
            if key == "colorMask":
                _require(type(component) is bool, label + ".colorMask has nonboolean component")
            elif key == "viewport":
                _integer(component, label + ".viewport")
            else:
                _number(component, label + "." + key)
        if key == "viewport":
            _require(components[2] > 0 and components[3] > 0, label + ".viewport is empty")
    return value


def _validate_pixels(data, images, scenario):
    _fields(data, {"schema", "scope", "width", "height", "checkerColors", "spriteBounds", "checker", "blend",
                   "channelTolerance", "state", "ownedResources"}, "finite native pixel artifact")
    _require(type(data["schema"]) is int and data["schema"] == 1
             and data["scope"] == "finite-native-ITEM-framebuffer", "finite pixel schema/scope differs")
    for dimension in ("width", "height"):
        _require(_integer(data[dimension], "pixel " + dimension, 1) == 128, "finite pixel size differs")
    _require(_integer(data["channelTolerance"], "pixel channel tolerance", 0) == 1,
             "pixel tolerance changed after registration")
    colors = _rows(data["checkerColors"], 4, "checker colors")
    _require(all(_integer(color, "checker color") == _signed_word(expected)
                 for color, expected in zip(colors, PIXEL_CHECKER_COLORS)), "asymmetric checker colors differ")
    sprite = _sprite(data["spriteBounds"])
    # The selected Cleanroom TextureAtlasSprite.initSprite uses exact X/W and
    # (X+width)/W boundaries. The owned 16x16 sprite fills its 16x16 atlas.
    _require(sprite == (0.0, 1.0, 0.0, 1.0),
             "finite checker sprite atlas bounds differ")
    cases = []
    for row, face_name in zip(_rows(data["checker"], 6, "six checker faces"), GEOMETRY_FACES):
        _fields(row, {"id", "face", "probes", "nativeWords"}, "checker face")
        name = "checker_" + face_name
        face = BOX_TO_NATIVE[face_name]
        _require(row["id"] == name and row["face"] == face_name.upper(),
                 "checker face/orientation inventory differs")
        _packed_quad({"face": face, "words": row["nativeWords"]},
                     _rectangle(face, (0, 0, 0), (1, 1, 1), mirror_down=True), _normal(face), sprite, -1, name)
        image = _pixels_image(images, name)
        for probe, (y, x) in zip(_rows(row["probes"], 4, name + " probes"), itertools.product(range(2), repeat=2)):
            _fields(probe, {"x", "y", "expectedArgb", "actualArgb"}, name + " probe")
            px, py = (32, 96)[x], (32, 96)[y]
            expected = PIXEL_CHECKER_COLORS[y * 2 + x]
            _require(_integer(probe["x"], "checker probe x", 0, 127) == px
                     and _integer(probe["y"], "checker probe y", 0, 127) == py, "checker probe coordinates differ")
            _require(_integer(probe["expectedArgb"], "checker expected ARGB") == _signed_word(expected),
                     "declared checker expectation differs from independent orientation")
            actual = _integer(probe["actualArgb"], "checker observed ARGB")
            _require(image.pixel(px, py) == _pixels_rgba(actual), "declared checker observation differs from retained PNG")
            _pixels_region(image, (24, 72)[x], (24, 72)[y], 32, 32, _pixels_rgba(expected), name)
        for x, y, width, height in ((0, 0, 128, 8), (0, 120, 128, 8), (0, 8, 8, 112), (120, 8, 8, 112)):
            _pixels_region(image, x, y, width, height, (0, 0, 0, 255), name + " outside")
        for x, y, width, height in ((14, 24, 1, 80), (114, 24, 1, 80), (24, 14, 80, 1), (24, 114, 80, 1)):
            _pixels_region(image, x, y, width, height, (255, 255, 255, 255), name + " texture border")
        cases.append("pixel:" + name)
    for row, alpha in zip(_rows(data["blend"], 6, "six alpha boundaries"), PIXEL_ALPHAS):
        _fields(row, {"alpha", "foregroundRgb", "backgroundRgb", "x", "y", "expectedArgb", "actualArgb"}, "alpha blend row")
        _require(_integer(row["alpha"], "material alpha", 0, 255) == alpha, "alpha boundary identity/order differs")
        _require(_integer(row["foregroundRgb"], "blend foreground", 0, 0xffffff) == 0xd34b91
                 and _integer(row["backgroundRgb"], "blend background", 0, 0xffffff) == 0x255395,
                 "blend source/background changed")
        _require(_integer(row["x"], "blend x", 0, 127) == 64 and _integer(row["y"], "blend y", 0, 127) == 64,
                 "blend observation position differs")
        # Integer rational rounding differs from the producer's float formula.
        rgba = tuple((2 * (source * alpha + target * (255 - alpha)) + 255) // 510
                     for source, target in zip((211, 75, 145), (37, 83, 149))) + (255,)
        expected = _signed_word(0xff000000 | rgba[0] << 16 | rgba[1] << 8 | rgba[2])
        _require(_integer(row["expectedArgb"], "blend expected ARGB") == expected, "declared blend expectation differs from independent equation")
        name = "blend_" + str(alpha)
        image = _pixels_image(images, name)
        _require(image.pixel(64, 64) == _pixels_rgba(_integer(row["actualArgb"], "blend observed ARGB")),
                 "declared blend observation differs from retained PNG")
        _pixels_region(image, 18, 18, 92, 92, rgba, name + " interior")
        for x, y, width, height in ((0, 0, 128, 8), (0, 120, 128, 8), (0, 8, 8, 112), (120, 8, 8, 112)):
            _pixels_region(image, x, y, width, height, (37, 83, 149, 255), name + " background")
        cases.append("pixel:" + name)
    # Producer publishes these records after owned resources are deleted and
    # state is restored. Every raw resource/status and stack entry is required.
    state = _fields(data["state"], {"before", "after", "arrayBindingBefore", "arrayBindingAfter",
                                    "frontFaceBefore", "frontFaceAfter", "attributeDepthBefore", "attributeDepthAfter",
                                    "clientDepthBefore", "clientDepthAfter"}, "finite pixel owned state")
    _require(_pixels_state_snapshot(state["before"], "pixel state before")
             == _pixels_state_snapshot(state["after"], "pixel state after"), "finite pixel draw leaked native host state")
    for prefix in ("arrayBinding", "frontFace", "attributeDepth", "clientDepth"):
        before = _integer(state[prefix + "Before"], "pixel " + prefix + " before", 0)
        _require(_integer(state[prefix + "After"], "pixel " + prefix + " after", 0) == before,
                 "finite pixel draw leaked " + prefix)
    _require(state["frontFaceBefore"] in (2304, 2305), "finite pixel front face enum differs")
    _require(state["attributeDepthBefore"] <= 64 and state["clientDepthBefore"] <= 64, "finite pixel stack depth is unbounded")
    resources = _fields(data["ownedResources"], {"textureIds", "framebufferId", "depthBufferId", "liveTextures",
                                                "liveFramebuffer", "liveDepthBuffer"}, "finite pixel owned resources")
    textures = [_integer(value, "pixel owned texture", 1) for value in _rows(resources["textureIds"], 3, "pixel owned textures")]
    _require(len(set(textures)) == 3, "finite pixel texture identities overlap")
    _require(all(value is False for value in _rows(resources["liveTextures"], 3, "pixel texture deletion observations")),
             "finite pixel texture remains live")
    for field in ("framebufferId", "depthBufferId"):
        _integer(resources[field], "pixel owned " + field, 1)
    for field in ("liveFramebuffer", "liveDepthBuffer"):
        _require(resources[field] is False, "finite pixel owned resource remains live: " + field)
    _require(_pixels_state_snapshot(scenario.get("pixelStateBefore"), "pixel scenario state before") == state["before"]
             and _pixels_state_snapshot(scenario.get("pixelStateAfter"), "pixel scenario state after") == state["after"],
             "pixel receipt state differs from artifact state")
    for field in ("checkerViews", "alphaPixelCases"):
        _require(_integer(scenario.get(field), "pixel receipt " + field, 0) == 6, "pixel receipt count differs")
    return {"cases": cases, "checkerViews": 6, "alphaPixelCases": 6,
            "pixelScope": "twelve finite native ITEM framebuffer captures; no world-renderer equivalence inferred"}


MATERIAL_CABLE_ALIASES = (
    ("WIRE_SINGLE", 0, -1), ("WIRE_DOUBLE", 1, -1), ("WIRE_QUADRUPLE", 2, -1),
    ("WIRE_OCTAL", 3, -1), ("WIRE_HEX", 4, -1), ("CABLE_SINGLE", 1, 0),
    ("CABLE_DOUBLE", 2, 1), ("CABLE_QUADRUPLE", 3, 2), ("CABLE_OCTAL", 4, 3),
    ("CABLE_HEX", 7, 4),
)
MATERIAL_FLUID_ALIASES = (("TINY", 1), ("SMALL", 2), ("NORMAL", 3), ("LARGE", 4),
                          ("HUGE", 5), ("QUADRUPLE", 6), ("NONUPLE", 6))
MATERIAL_ITEM_ALIASES = (("SMALL", 2), ("NORMAL", 3), ("LARGE", 4), ("HUGE", 5),
                         ("RESTRICTIVE_SMALL", 2), ("RESTRICTIVE_NORMAL", 3),
                         ("RESTRICTIVE_LARGE", 4), ("RESTRICTIVE_HUGE", 5))


def _material_policy_layers(family, alias, connections, material_rgb, base_rgb, *,
                            tile_present=False, tile_rgb=0xffffff, tile_default=0xffffff,
                            painted=False, active=False, wood=False, prevent=False,
                            effective="BLOOM", current="CUTOUT", admitted=True):
    """Source-derived ordered logical layers; catalogs remain fixture-owned.

    Returns (role, logical sprite, opaque RGB, emissive) without trusting a
    producer-provided layer list. ITEM values establish attributes and routing;
    an emissive policy marker does not prove full-bright BLOCK output.
    """
    if not admitted:
        return []
    if family == "cable":
        insulation = next(value for name, _, value in MATERIAL_CABLE_ALIASES if name == alias)
        wire = tile_rgb if tile_present and tile_rgb != tile_default else material_rgb
        jacket = tile_rgb if tile_present else 0x404040
        if insulation == -1:
            return [("OPEN", "wire", wire, False), ("SIDE", "wire", wire, False)]
        if connections == 0:
            return [("OPEN", "insulation_5", jacket, False)]
        return [("OPEN", "wire", wire, False), ("OPEN", "insulation_" + str(insulation), jacket, False),
                ("SIDE", "insulation_5", jacket, False)]
    if family == "fluid":
        opening = "pipe_" + alias.lower()
        if wood and alias in {"SMALL", "NORMAL", "LARGE"}:
            opening += "_wood"
        return [("OPEN", opening, base_rgb, False), ("SIDE", "pipe_side_wood" if wood else "pipe_side", base_rgb, False)]
    if family == "item":
        result = [("OPEN", "pipe_" + alias.removeprefix("RESTRICTIVE_").lower(), base_rgb, False),
                  ("SIDE", "pipe_side", base_rgb, False)]
        if alias.startswith("RESTRICTIVE_"):
            result.append(("SIDE", "restrictive", 0xffffff, False))
        return result
    if family == "optical":
        overlay = "optical_overlay_active" if tile_present and active and not prevent else "optical_overlay"
        return [("OPEN", "optical_in", base_rgb, False), ("SIDE", "optical_side", 0xffffff, False),
                ("SIDE", overlay, base_rgb, False)]
    _require(family == "laser", "unknown material policy family")
    result = []
    if current == "CUTOUT":
        result.extend((("OPEN", "laser_in", base_rgb, False), ("SIDE", "laser_side", 0xffffff, False)))
        if tile_present and painted:
            result.append(("SIDE", "laser_overlay", base_rgb, False))
    if tile_present and active and not prevent and connections and current != "CUTOUT" and current == effective:
        result.append(("SIDE", "laser_emissive", 0xffffff, True))
    return result


def _material_decode_native(encoded, count, label):
    """Decode canonical bounded native ITEM storage, independently of declarations."""
    import base64
    import binascii

    count = _integer(count, label + " quad count", 0, 180)
    _require(isinstance(encoded, str) and len(encoded) == ((count * 112 + 2) // 3) * 4,
             label + " encoded native byte count differs")
    try:
        raw = base64.b64decode(encoded, validate=True)
    except (ValueError, binascii.Error) as failure:
        raise ValueError("Geometry evidence: " + label + " has invalid native Base64") from failure
    _require(len(raw) == count * 112 and base64.b64encode(raw).decode("ascii") == encoded,
             label + " native Base64 is not the exact canonical quad encoding")
    return tuple(struct.unpack_from("<28i", raw, offset) for offset in range(0, len(raw), 112))


def _blocked_surfaces(width: int, connected: int):
    """Exact fixture surface indices, with independent SIDE/OPEN admission."""
    surfaces = []
    for face in range(6):
        if not connected & (1 << face):
            side = connected != 0 and connected != 1 << (face ^ 1)
            surfaces.append((face, None, side))
    for arm in range(6):
        if connected & (1 << arm):
            if width != 7:
                surfaces.extend((face, arm, True) for face in range(6) if FACE_AXIS[face] != FACE_AXIS[arm])
            surfaces.append((arm, arm, False))
    return surfaces


def _blocked_selection(width: int, connected: int, blocked: int):
    effective = connected & blocked
    borders, full = [], []
    for surface, (face, arm, side) in enumerate(_blocked_surfaces(width, connected)):
        if not side:
            continue
        mask = sum(1 << border for border, direction in enumerate(BORDER_DIRECTIONS[face])
                   if effective & (1 << direction))
        if mask:
            borders.append([surface, mask])
        if arm is not None and effective & (1 << arm):
            laterals = [direction for direction in range(6) if FACE_AXIS[direction] != FACE_AXIS[arm]]
            full.append(width * 24 + arm * 4 + laterals.index(face))
    return borders, full


def _validate_blocked(data, parts, scenario, sprite=None) -> dict:
    """Complete composition table plus native shared templates; no per-row framebuffer claim."""
    _fields(data, {"schema", "spriteBounds", "templates", "sidePassOrder", "scope"}, "blocked native templates")
    _require(type(data["schema"]) is int and data["schema"] == 1, "blocked template schema differs")
    bounds = _sprite(data["spriteBounds"])
    if sprite is not None:
        _require(bounds == tuple(sprite), "blocked template atlas bounds differ")
    _require(data["sidePassOrder"] == ["material", "optional_border", "optional_full_overlay"],
             "blocked material/border/full-overlay precedence differs")
    _require(data["scope"] == "Complete count/admission rows use shared native lateral templates; no per-combination framebuffer claim",
             "blocked native template scope differs")
    templates = _rows(data["templates"], 192, "blocked full lateral templates")
    live_templates = set()
    for width, arm in itertools.product(range(8), range(6)):
        low, high = _float_bits(LOW_BITS[width]), _float_bits(HIGH_BITS[width])
        laterals = [face for face in range(6) if FACE_AXIS[face] != FACE_AXIS[arm]]
        for ordinal, lateral in enumerate(laterals):
            identifier = width * 24 + arm * 4 + ordinal
            row = _fields(templates[identifier], {"id", "widthIndex", "thicknessBits", "arm", "lateral", "omitted", "nativeQuads"},
                          "blocked template " + str(identifier))
            expected_fields = {"id": identifier, "widthIndex": width, "thicknessBits": WIDTH_BITS[width], "arm": arm, "lateral": lateral}
            for field, expected in expected_fields.items():
                _require(_integer(row[field], "blocked template " + field, 0) == expected,
                         "blocked template identity/order differs")
            _require(row["omitted"] is (width == 7), "blocked full-width zero-area admission differs")
            quads = _rows(row["nativeQuads"], 0 if width == 7 else 1, "blocked native lateral quad")
            if width == 7:
                continue
            minimum, maximum = [low] * 3, [high] * 3
            if FACE_SIGN[arm] < 0:
                minimum[FACE_AXIS[arm]], maximum[FACE_AXIS[arm]] = 0, low
            else:
                minimum[FACE_AXIS[arm]], maximum[FACE_AXIS[arm]] = high, 1
            face = FACES[lateral]
            quad = _fields(quads[0], {"face", "words", "tintIndex", "diffuse"}, "blocked native template attributes")
            _require(_integer(quad["tintIndex"], "blocked native tint", -1, -1) == -1 and quad["diffuse"] is False,
                     "blocked native material policy differs")
            _packed_quad({"face": quad["face"], "words": quad["words"]},
                         _rectangle(face, minimum, maximum), _normal(face), bounds, -1,
                         "blocked native lateral " + str(identifier))
            live_templates.add(identifier)
    _require(len(live_templates) == 168, "blocked native template aggregate differs")
    _rows(parts, 8, "blocked width partitions")
    rows_seen = border_references = full_references = 0
    used_templates = set()
    for width, part in enumerate(parts):
        _fields(part, {"schema", "widthIndex", "thicknessBits", "rowColumns", "rows"}, "blocked width partition")
        _require(type(part["schema"]) is int and part["schema"] == 1
                 and _integer(part["widthIndex"], "blocked partition width", 0, 7) == width
                 and _integer(part["thicknessBits"], "blocked partition thickness", 0) == WIDTH_BITS[width],
                 "blocked width partition identity/order differs")
        _require(part["rowColumns"] == ["connected", "blocked", "borderCount", "fullOverlayCount"],
                 "blocked row column contract differs")
        rows = _rows(part["rows"], 4096, "blocked complete mask-pair matrix")
        for index, (connected, blocked) in enumerate(itertools.product(range(64), repeat=2)):
            row = _fields(rows[index], {"values", "borders", "fullTemplates"}, "blocked mask-pair row")
            expected_borders, expected_full = _blocked_selection(width, connected, blocked)
            values = _rows(row["values"], 4, "blocked row values")
            observed_values = [_integer(value, "blocked row value", 0, 63) for value in values]
            _require(observed_values == [connected, blocked, len(expected_borders), len(expected_full)],
                     "blocked row identity or independently computed counts differ")
            borders = _rows(row["borders"], len(expected_borders), "blocked face-relative border references")
            for entry in borders:
                _rows(entry, 2, "blocked border reference")
                _integer(entry[0], "blocked surface index", 0, 29)
                _integer(entry[1], "blocked border mask", 1, 15)
            _require(borders == expected_borders, "blocked face-relative border masks/surface indices differ")
            full = _rows(row["fullTemplates"], len(expected_full), "blocked full-overlay references")
            for identifier in full:
                _integer(identifier, "blocked native template reference", 0, 191)
                _require(identifier in live_templates, "blocked row references an omitted or unbaked template")
            _require(full == expected_full, "blocked native lateral template identity/order differs")
            _require(len(full) == (0 if width == 7 else 4 * (connected & blocked).bit_count()),
                     "blocked full-overlay multiplicity differs")
            rows_seen += 1
            border_references += len(borders)
            full_references += len(full)
            used_templates.update(full)
    _require(rows_seen == 32768 and used_templates == live_templates and full_references == 172032,
             "blocked matrix/template coverage is incomplete")
    for field, expected in {"blockedCases": rows_seen, "blockedTemplates": len(templates),
                             "nativeBlockedTemplates": len(live_templates)}.items():
        _require(_integer(scenario.get(field), "blocked receipt " + field, 0) == expected,
                 "blocked receipt count differs")
    return {"blockedCases": rows_seen, "blockedTemplates": len(templates), "nativeBlockedTemplates": len(live_templates),
            "blockedBorderReferences": border_references, "blockedFullOverlayReferences": full_references,
            "blockedScope": "complete input/admission matrix with shared native templates; no per-combination framebuffer claim"}


MATERIAL_FAMILY_COUNTS = {"cable": 5122, "fluid": 5378, "item": 3074, "optical": 769, "laser": 6401}
MATERIAL_CHECK_IDS = ("material_case_inventory", "material_cable", "material_fluid", "material_item",
                      "material_optical", "material_laser", "material_native_attributes",
                      "material_emission_terminals", "material_plan_retirement")
MATERIAL_SPRITES = dict(zip(
    ("wire", "insulation_0", "insulation_1", "insulation_2", "insulation_3", "insulation_4", "insulation_5",
     "pipe_tiny", "pipe_small", "pipe_normal", "pipe_large", "pipe_huge", "pipe_quadruple", "pipe_nonuple",
     "wood_small", "wood_normal", "wood_large", "side", "side_wood", "restrictive", "optical_in", "optical_side",
     "optical_normal", "optical_active", "laser_in", "laser_side", "laser_overlay", "laser_emissive"),
    ("gold_block", "coal_block", "obsidian", "lapis_block", "redstone_block", "diamond_block", "iron_block",
     "stone", "cobblestone", "stonebrick", "brick", "sandstone_normal", "quartz_block_side", "end_stone",
     "planks_oak", "planks_spruce", "planks_birch", "clay", "log_oak", "gold_block", "emerald_block",
     "quartz_block_side", "diamond_block", "glowstone", "lapis_block", "obsidian", "redstone_block", "sea_lantern")))
MATERIAL_PREFIX = "orthlib:verification/policy/"


def _material_case(index, family, alias, width, mask, context, material=0x215789, paint=0x3e81c7,
                   insulation=-1, wood=False, restrictive=False, prevent=False,
                   effective="BLOOM", current="CUTOUT", valid_material=True, valid_type=True, *, world=False):
    if family == "cable" and context == "explicit_default":
        paint = 0x404040
    active = context.startswith("active")
    painted = context in {"custom", "explicit_default"} or context.endswith("_painted") or (family == "optical" and context != "item")
    inputs = {"context": context, "materialRgb": material, "paintRgb": paint, "insulationLevel": insulation,
              "wood": wood, "restrictive": restrictive, "active": active, "painted": painted,
              "preventAnimated": prevent, "effectiveBloom": effective, "currentLayer": current,
              "validMaterial": valid_material, "validType": valid_type,
              "ownerRouteCompatible": valid_material and valid_type and (context != "item" or (mask == 12 and current == "CUTOUT"))}
    base = paint if context == "custom" or (family in {"optical", "laser"} and painted) else material
    layers = _material_policy_layers(family, alias, mask, material, base,
        tile_present=context != "item", tile_rgb=paint if context == "custom" else 0x404040,
        tile_default=0x404040, painted=painted, active=active, wood=wood, prevent=prevent,
        effective=effective, current=current, admitted=valid_type and (valid_material or family in {"optical", "laser"}))
    rename = {"pipe_side": "side", "pipe_side_wood": "side_wood", "optical_overlay": "optical_normal",
              "optical_overlay_active": "optical_active"}
    normalized = []
    for role, sprite, color, emission in layers:
        sprite = rename.get(sprite, sprite)
        if sprite.startswith("pipe_") and sprite.endswith("_wood"):
            sprite = "wood_" + sprite[5:-5]
        default_tint = family != "cable" and sprite not in {"restrictive", "optical_side", "laser_side", "laser_emissive"}
        normalized.append({"role": role, "spriteId": MATERIAL_PREFIX + sprite,
                           "argb": _signed_word(0xff000000 | color), "defaultTint": default_tint, "emission": emission})
    return {"id": ("world_material_" if world else "material_") + str(index), "family": family, "type": alias,
            "thickness": _float_bits(WIDTH_BITS[width]), "connected": mask, "inputs": inputs, "layers": normalized}


def _material_expected_cases():
    index = 0
    for alias, width, insulation in MATERIAL_CABLE_ALIASES:
        for mask, context, material in itertools.product(range(64), ("item", "default", "explicit_default", "custom"), (0x215789, 0xd4a32f)):
            yield _material_case(index, "cable", alias, width, mask, context, material, insulation=insulation)
            index += 1
    for alias, width in MATERIAL_FLUID_ALIASES:
        for wood, context, material, mask in itertools.product((False, True), ("item", "default", "custom"), (0x215789, 0xd4a32f), range(64)):
            yield _material_case(index, "fluid", alias, width, mask, context, material, wood=wood)
            index += 1
    for alias, width in MATERIAL_ITEM_ALIASES:
        for mask, context, material in itertools.product(range(64), ("item", "default", "custom"), (0x215789, 0xd4a32f)):
            yield _material_case(index, "item", alias, width, mask, context, material, restrictive=alias.startswith("RESTRICTIVE_"))
            index += 1
    for context, prevent, mask, paint in itertools.product(("item", "inactive", "active"), (False, True), range(64), (0x3e81c7, 0xc76a3e)):
        yield _material_case(index, "optical", "NORMAL", 2, mask, context, 0xffffff, paint, prevent=prevent)
        index += 1
    for context, prevent, mask, effective, current in itertools.product(
            ("item", "inactive", "inactive_painted", "active", "active_painted"), (False, True), range(64),
            ("BLOOM", "CUTOUT"), ("CUTOUT", "CUTOUT_MIPPED", "SOLID", "TRANSLUCENT", "BLOOM")):
        yield _material_case(index, "laser", "NORMAL", 2, mask, context, 0xffffff,
                             prevent=prevent, effective=effective, current=current)
        index += 1
    for family in ("cable", "fluid", "item"):
        for valid_material, valid_type in ((False, True), (True, False)):
            yield _material_case(index, family, "GUARD", 2, 12, "default", valid_material=valid_material, valid_type=valid_type)
            index += 1
    for family in ("optical", "laser"):
        yield _material_case(index, family, "GUARD", 2, 12, "inactive", 0xffffff, valid_type=False)
        index += 1
    _require(index == 20744, "internal material oracle inventory differs")


def _material_world_cases():
    return [
        _material_case(0, "cable", "CABLE_SINGLE", 1, 12, "custom", insulation=0, world=True),
        _material_case(1, "fluid", "SMALL", 2, 12, "custom", wood=True, world=True),
        _material_case(2, "item", "RESTRICTIVE_NORMAL", 3, 12, "custom", restrictive=True, world=True),
        _material_case(3, "optical", "NORMAL", 2, 12, "active", 0xffffff, world=True),
        _material_case(4, "laser", "NORMAL", 2, 12, "active_painted", 0xffffff, world=True),
        _material_case(5, "laser", "NORMAL", 2, 12, "active_painted", 0xffffff, current="BLOOM", world=True),
    ]


def _material_case_identity(observed, expected):
    _fields(observed, set(expected), "material policy case")
    for field in ("id", "family", "type"):
        _require(observed[field] == expected[field], "material case identity/order differs: " + field)
    _require(_integer(observed["connected"], "material connection mask", 0, 63) == expected["connected"],
             "material connection mask differs")
    width = _number(observed["thickness"], "material thickness", .125, 1)
    _require(struct.pack("<f", width) == struct.pack("<f", expected["thickness"]), "material thickness alias differs")
    _fields(observed["inputs"], set(expected["inputs"]), "material policy inputs")
    for name, value in expected["inputs"].items():
        _require(type(observed["inputs"][name]) is type(value) and observed["inputs"][name] == value,
                 expected["id"] + " input differs: " + name)
    layers = _rows(observed["layers"], len(expected["layers"]), "material policy layers")
    for actual, reference in zip(layers, expected["layers"]):
        _fields(actual, set(reference), "material layer")
        for name, value in reference.items():
            _require(type(actual[name]) is type(value) and actual[name] == value,
                     expected["id"] + " ordered layer differs: " + name)


def _material_expected_quads(case):
    width_bits = struct.unpack("<I", struct.pack("<f", case["thickness"]))[0]
    width = WIDTH_BITS.index(width_bits)
    for face, low, high, opened in _pipe_rectangles(width, case["connected"], 0, 0):
        for index, layer in enumerate(case["layers"]):
            if layer["role"] == ("OPEN" if opened else "SIDE"):
                yield (face, low, high, index, layer)


def _material_part_case_counts():
    counts, rows, bounded_bytes = [], 0, 0
    for case in _material_expected_cases():
        cost = 2500 + 256 * sum(1 for _ in _material_expected_quads(case))
        if rows and bounded_bytes + cost > 3_500_000:
            counts.append(rows); rows = bounded_bytes = 0
        rows += 1; bounded_bytes += cost
    counts.append(rows)
    _require(len(counts) <= 44, "material preregistered artifact budget exceeded")
    return counts + [0] * (44 - len(counts))


def _material_validate_row(row, expected, catalog):
    _fields(row, {"case", "thicknessBits", "quads", "wordsBase64", "nativeFaceOrdinals", "nativeSpriteIndices",
                  "nativeTintIndices", "nativeDiffuse"}, "material native row")
    _material_case_identity(row["case"], expected)
    width_bits = struct.unpack("<I", struct.pack("<f", expected["thickness"]))[0]
    _require(_integer(row["thicknessBits"], "material thickness bits", 0) == width_bits, "material raw thickness differs")
    references = list(_material_expected_quads(expected))
    count = _integer(row["quads"], "material quad count", 0, 180)
    _require(count == len(references), expected["id"] + " native material face count differs")
    quads = _material_decode_native(row["wordsBase64"], count, expected["id"])
    for name in ("nativeFaceOrdinals", "nativeSpriteIndices", "nativeTintIndices", "nativeDiffuse"):
        _rows(row[name], count, expected["id"] + " " + name)
    emissive = 0
    for index, (words, (face, low, high, layer_index, layer)) in enumerate(zip(quads, references)):
        _require(_integer(row["nativeFaceOrdinals"][index], "native material light face", 0, 5) == FACES.index(face),
                 expected["id"] + " native light face/order differs")
        first_sprite = next(i for i, candidate in enumerate(expected["layers"]) if candidate["spriteId"] == layer["spriteId"])
        _require(_integer(row["nativeSpriteIndices"][index], "native material sprite index", 0, 3) == first_sprite,
                 expected["id"] + " native sprite selection differs")
        _require(_integer(row["nativeTintIndices"][index], "native material tint", -1, -1) == -1
                 and row["nativeDiffuse"][index] is True, expected["id"] + " native tint/diffuse policy differs")
        _packed_quad({"face": face, "words": list(words)}, _rectangle(face, low, high), _normal(face),
                     catalog[layer["spriteId"]], _color_word(layer["argb"]), expected["id"] + ":" + str(index))
        if layer["emission"]:
            emissive += 1
            axis = FACE_AXIS[FACES.index(face)]
            _require(all(0 < _float_word(words[vertex * 7 + axis]) < 1 for vertex in range(4)),
                     expected["id"] + " emission reaches an opening terminal")
    return count, emissive


def _validate_materials(manifest, artifacts):
    _fields(manifest, {"schema", "cases", "familyCounts", "parts", "spriteCatalog", "plansCreated", "plansRetired",
                       "emptySelections", "quads", "emissionQuads", "packing", "scope", "invalidLaserTypeScope",
                       "worldRepresentatives", "partition", "ownerRouteScope"}, "material policy manifest")
    _require(_integer(manifest["schema"], "material schema", 1, 1) == 1
             and _integer(manifest["cases"], "material case count", 20744, 20744) == 20744, "material manifest schema/count differs")
    _fields(manifest["familyCounts"], set(MATERIAL_FAMILY_COUNTS), "material family inventory")
    for family, count in MATERIAL_FAMILY_COUNTS.items():
        _require(_integer(manifest["familyCounts"][family], "material family count", 0) == count,
                 "material family count differs: " + family)
    _require(manifest["packing"] == "quad-major 28 signed int32 words, little-endian, Base64; native ITEM format"
             and manifest["scope"] == "complete bounded native bake matrix; separate six representative world plans; supplied consumer policies, not owner adapter migration"
             and manifest["invalidLaserTypeScope"] == "Fresh rejected fixture admission only; does not reproduce or repair donor singleton active-state leakage"
             and manifest["ownerRouteScope"] == "Input dispatch compatibility only; material/type registration reachability is not qualified",
             "material policy packing or qualification boundary differs")
    partition = {"slots": 44, "maxPartRowBytes": 3500000, "fixedCaseBytes": 2500, "perQuadBytes": 256, "emptyTails": True}
    _fields(manifest["partition"], set(partition), "material partition registration")
    _require(all(type(manifest["partition"][key]) is type(value) and manifest["partition"][key] == value
                 for key, value in partition.items()), "material deterministic partition constants differ")
    catalog_rows = _fields(manifest["spriteCatalog"], {MATERIAL_PREFIX + name for name in MATERIAL_SPRITES}, "material sprite catalog")
    catalog = {}
    native_catalog = {}
    for name, native_name in MATERIAL_SPRITES.items():
        key = MATERIAL_PREFIX + name
        row = _fields(catalog_rows[key], {"nativeName", "minU", "maxU", "minV", "maxV", "width", "height"}, "material sprite row")
        _require(row["nativeName"] == "minecraft:blocks/" + native_name, "material logical/native sprite catalog differs")
        dimensions = (_integer(row["width"], "material sprite width", 1, 4096),
                      _integer(row["height"], "material sprite height", 1, 4096))
        catalog[key] = _sprite([row[field] for field in ("minU", "maxU", "minV", "maxV")])
        identity = (catalog[key], dimensions)
        _require(native_name not in native_catalog or native_catalog[native_name] == identity,
                 "logical aliases disagree on the same borrowed native sprite")
        native_catalog[native_name] = identity
    representatives = _rows(manifest["worldRepresentatives"], 6, "material representative descriptions")
    for actual, expected in zip(representatives, _material_world_cases()):
        _material_case_identity(actual, expected)
    parts = manifest["parts"]
    _rows(parts, 44, "material preregistered part inventory")
    expected_paths = [f"data/geometry-material_part{index}.json" for index in range(44)]
    _require(parts == expected_paths and {key for key in artifacts if re.fullmatch(r"data/geometry-material_part\d+\.json", key)} == set(parts),
             "material part inventory has gaps, extras or reordered paths")
    expected_cases = iter(_material_expected_cases())
    part_counts = _material_part_case_counts()
    counts = {family: 0 for family in MATERIAL_FAMILY_COUNTS}
    total = emission = plans = empty = seen = 0
    for part_index, path in enumerate(parts):
        part = _fields(artifacts[path], {"schema", "part", "rows"}, "material part")
        _require(_integer(part["schema"], "material part schema", 1, 1) == 1
                 and _integer(part["part"], "material part index", 0, 43) == part_index, "material part schema/index differs")
        _rows(part["rows"], part_counts[part_index], "material deterministic part rows")
        for row in part["rows"]:
            expected = next(expected_cases, None)
            _require(expected is not None, "material matrix has excess cases")
            count, emissive = _material_validate_row(row, expected, catalog)
            counts[expected["family"]] += 1
            seen += 1; total += count; emission += emissive
            plans += count > 0; empty += count == 0
    _require(next(expected_cases, None) is None and seen == 20744 and counts == MATERIAL_FAMILY_COUNTS,
             "native material matrix is incomplete")
    for field, expected in (("plansCreated", plans), ("plansRetired", plans), ("emptySelections", empty),
                             ("quads", total), ("emissionQuads", emission)):
        _require(_integer(manifest[field], "material " + field, 0) == expected, "material aggregate differs: " + field)
    _require(emission > 0, "material matrix lacks native emission selection")
    return {"cases": ["material:complete_policy_matrix"], "materialCases": seen, "materialParts": len(parts),
            "materialNativeQuads": total, "materialEmissionQuads": emission,
            "materialPlansCreated": plans, "materialPlansRetired": plans, "materialEmptySelections": empty,
            "materialFamilyCounts": counts, "materialWorldRepresentatives": 6,
            "materialScope": "complete native bake matrix; actual world outputs validated separately",
            "materialOwnerMigrationClaimed": False, "materialItemFullbrightClaimed": False}


def _validate_boundaries(data, scenario) -> dict:
    """Decode all partial/touched and crossed cuboid masks; these are native bake observations."""
    _fields(data, {"schema", "spriteBounds", "cases"}, "partial-boundary native artifact")
    _require(type(data["schema"]) is int and data["schema"] == 1, "partial-boundary schema differs")
    sprite = _sprite(data["spriteBounds"])
    rows = _rows(data["cases"], 768, "partial-boundary complete mask matrix")
    total_quads = general_quads = cull_quads = 0
    for index, (crossing, boundary, mask) in enumerate(itertools.product((False, True), range(6), range(64))):
        label = "partial-boundary " + str(crossing) + ":" + FACES[boundary] + ":" + str(mask)
        row = _fields(rows[index], {"crossing", "boundary", "mask", "bounds", "quads", "generalCount",
                                   "faceBucketCounts", "nativeQuads"}, label)
        _require(row["crossing"] is crossing and row["boundary"] == FACES[boundary]
                 and _integer(row["mask"], label + " mask", 0, 63) == mask,
                 "partial-boundary case identity/order differs")
        low, high = [.125, .25, .375], [.875, .75, .625]
        axis = FACE_AXIS[boundary]
        if FACE_SIGN[boundary] < 0:
            low[axis] = -.25 if crossing else 0
        else:
            high[axis] = 1.25 if crossing else 1
        bounds = [_number(value, label + " bound", -.25, 1.25)
                  for value in _rows(row["bounds"], 6, label + " bounds")]
        _require(bounds == low + high, "partial-boundary declared endpoints differ")
        admitted = 1 if mask & (1 << boundary) else 0
        _require(_integer(row["quads"], label + " quads", 5, 6) == 5 + admitted
                 and _integer(row["generalCount"], label + " general bucket", 5, 5) == 5,
                 "partial-boundary interior/cull multiplicity differs")
        buckets = [_integer(value, label + " face bucket", 0, 1)
                   for value in _rows(row["faceBucketCounts"], 6, label + " face buckets")]
        _require(buckets == [admitted if face == boundary else 0 for face in range(6)],
                 "partial-boundary interior face entered a cull bucket or selected boundary disappeared")
        # NativeAttributeOracles.all returns general faces first, then native
        # side buckets. Every row retains five ordered interior faces.
        expected_faces = [face for face in FACES if face != FACES[boundary]]
        if admitted:
            expected_faces.append(FACES[boundary])
        quads = _rows(row["nativeQuads"], len(expected_faces), label + " native faces")
        for quad, face in zip(quads, expected_faces):
            _packed_quad(quad, _rectangle(face, low, high, mirror_down=True), _normal(face), sprite, -1,
                         label + ":" + face)
        total_quads += len(quads)
        general_quads += 5
        cull_quads += admitted
    _require(total_quads == 4224 and general_quads == 3840 and cull_quads == 384,
             "partial-boundary native matrix totals differ")
    _require(_integer(scenario.get("partialMaskCases"), "partial-boundary receipt count", 0) == len(rows),
             "partial-boundary receipt count differs")
    return {"partialMaskCases": len(rows), "partialNativeQuads": total_quads,
            "partialGeneralQuads": general_quads, "partialCullQuads": cull_quads,
            "partialBoundaryScope": "native baked face/bucket matrix; no per-combination framebuffer claim"}


_ORIENTED_SIMPLE_SLOTS = (
    ("FRONT", "BACK", "LEFT", "RIGHT", "TOP", "BOTTOM"),
    ("BACK", "FRONT", "LEFT", "RIGHT", "TOP", "BOTTOM"),
    ("BOTTOM", "TOP", "FRONT", "BACK", "LEFT", "RIGHT"),
    ("BOTTOM", "TOP", "BACK", "FRONT", "RIGHT", "LEFT"),
    ("BOTTOM", "TOP", "RIGHT", "LEFT", "FRONT", "BACK"),
    ("BOTTOM", "TOP", "LEFT", "RIGHT", "BACK", "FRONT"),
)
_ORIENTED_SPRITES = {
    "FRONT": "minecraft:blocks/iron_block", "BACK": "minecraft:blocks/gold_block",
    "RIGHT": "minecraft:blocks/diamond_block", "LEFT": "minecraft:blocks/emerald_block",
    "TOP": "minecraft:blocks/lapis_block", "BOTTOM": "minecraft:blocks/redstone_block",
    "SIDE": "minecraft:blocks/stone",
}


def _oriented_inputs():
    """Source-derived policy inputs; neither native producer branches nor IDs are trusted."""
    for renderer in ("simple_oriented", "firebox"):
        for front, face in itertools.product(range(6), repeat=2):
            for normal, emissive, enabled, bloom in itertools.product(
                    (True,) if renderer == "simple_oriented" else (False, True), (False, True), (False, True), (False, True)):
                if renderer == "simple_oriented":
                    slot = _ORIENTED_SIMPLE_SLOTS[front][face]
                    identity = f"soc_{FACES[front]}_{FACES[face]}_e{int(emissive)}_l{int(enabled)}_b{int(bloom)}"
                else:
                    slot = "FRONT" if face == front else "BACK" if face == front ^ 1 else (
                        "TOP" if face == 1 else "BOTTOM" if face == 0 else "SIDE")
                    identity = f"fb_{FACES[front]}_{FACES[face]}_n{int(normal)}_e{int(emissive)}_l{int(enabled)}_b{int(bloom)}"
                passes = []
                if normal:
                    passes.append(("normal", "CUTOUT_MIPPED", (0, 0), _ORIENTED_SPRITES[slot]))
                    if emissive and (renderer == "simple_oriented" or (face != front and face >= 2)):
                        if renderer == "simple_oriented":
                            passes.append(("emissive", "BLOOM" if bloom else "CUTOUT",
                                           (240, 240) if enabled else (0, 0), _ORIENTED_SPRITES[slot]))
                        else:
                            passes.append(("emissive", "BLOOM" if bloom and enabled else "CUTOUT_MIPPED",
                                           (240, 240), "minecraft:blocks/glowstone"))
                yield {"id": identity, "renderer": renderer, "front": FACES[front], "face": FACES[face], "slot": slot,
                       "normalPresent": normal, "emissivePresent": emissive, "emissiveEnabled": enabled,
                       "bloomAvailable": bloom}, passes


_ORIENTED_SCOPE = "finite native ITEM-to-BLOCK face-local material/light branches; no bloom FBO, live-world publication or owner composition catalog claim"
_ORIENTED_LIGHT_OVERRIDE = "NativeLightingCases.lightModel supplies UV1 through public BakedQuad.pipe; diffuse=false alone is not emissive"


def _validate_oriented(data, scenario):
    _fields(data, {"schema", "scope", "frontOrder", "faceOrder", "normalSprites", "emissiveSprite", "lightOverride",
                   "position", "bounds", "materialArgb", "diffuse", "mirrorDownV", "nativeByteOrder",
                   "forgeLightPipelineEnabled", "rows", "summary"}, "oriented policy artifact")
    _require(type(data["schema"]) is int and data["schema"] == 1 and data["scope"] == _ORIENTED_SCOPE,
             "oriented policy schema/scope differs")
    _require(data["frontOrder"] == list(FACES) and data["faceOrder"] == list(FACES), "oriented face ordering differs")
    _require(data["normalSprites"] == _ORIENTED_SPRITES and data["emissiveSprite"] == "minecraft:blocks/glowstone",
             "oriented role sprite inventory differs")
    _require(data["lightOverride"] == _ORIENTED_LIGHT_OVERRIDE, "oriented light override contract differs")
    position = [_integer(value, "oriented position", 0, 0) for value in _rows(data["position"], 3, "oriented position")]
    bounds = [_number(value, "oriented bounds", 0, 1) for value in _rows(data["bounds"], 6, "oriented bounds")]
    _require(position == [0, 0, 0] and bounds == [0, 0, 0, 1, 1, 1], "oriented finite geometry bounds differ")
    _require(_integer(data["materialArgb"], "oriented material") == -1 and data["diffuse"] is False
             and data["mirrorDownV"] is False, "oriented material/UV policy differs")
    _require(data["nativeByteOrder"] == "LITTLE_ENDIAN" and data["forgeLightPipelineEnabled"] is True,
             "oriented native word/pipeline contract differs")
    summary = {"rows": 0, "simpleRows": 0, "fireboxRows": 0, "nativePasses": 0, "nativeVertices": 0,
               "simpleOverlays": 0, "simpleDisabledBloom": 0, "fireboxOverlays": 0, "fireboxFallback": 0,
               "missingNormalRows": 0, "plansCreated": 0, "plansRetired": 0}
    routes = {"BLOOM": 0, "CUTOUT": 0, "CUTOUT_MIPPED": 0}
    fullbright = 0
    sprites = {}
    owned_plans = set()
    identities = []
    pass_fields = {"kind", "route", "requestedLight", "nativeSprite", "spriteBounds", "nativeFace",
                   "itemWordsBefore", "itemWordsAfter", "blockWords", "vertices", "strideBytes",
                   "nativeFlatCalls", "nativeReturned", "bufferReset"}
    for row, (expected, expected_passes) in zip(_rows(data["rows"], 864, "oriented complete input matrix"), _oriented_inputs()):
        _fields(row, set(expected) | {"passes"}, "oriented input row")
        for field, value in expected.items():
            if type(value) is bool:
                _require(row[field] is value, expected["id"] + " boolean input differs: " + field)
            else:
                _require(row[field] == value, expected["id"] + " policy identity differs: " + field)
        identities.append(row["id"])
        summary["rows"] += 1
        simple = expected["renderer"] == "simple_oriented"
        summary["simpleRows" if simple else "fireboxRows"] += 1
        summary["missingNormalRows"] += not expected["normalPresent"]
        for native_pass, desired in zip(_rows(row["passes"], len(expected_passes), expected["id"] + " native passes"), expected_passes):
            _fields(native_pass, pass_fields, "oriented native pass")
            kind, route, light, sprite_name = desired
            face = expected["face"]
            label = expected["id"] + ":" + kind
            _require(native_pass["kind"] == kind and native_pass["route"] == route and native_pass["nativeSprite"] == sprite_name
                     and native_pass["nativeFace"] == face, label + " sprite/face/route admission differs")
            requested = tuple(_integer(value, label + " requested light", 0, 240)
                              for value in _rows(native_pass["requestedLight"], 2, label + " requested light"))
            _require(requested == light, label + " native light request differs")
            sprite = _sprite(native_pass["spriteBounds"])
            if sprite_name in sprites:
                _require(sprites[sprite_name] == sprite, label + " borrowed sprite changed within one atlas generation")
            sprites[sprite_name] = sprite
            owned_plans.add((face, sprite_name))
            before = _packed_quad({"face": face, "words": native_pass["itemWordsBefore"]},
                                  _rectangle(face, (0, 0, 0), (1, 1, 1)), _normal(face), sprite, -1, label + " ITEM")
            after = _rows(native_pass["itemWordsAfter"], 28, label + " retained ITEM")
            for word in after:
                _integer(word, label + " retained ITEM word")
            _require(before == after, label + " mutated borrowed native quad storage")
            block = _rows(native_pass["blockWords"], 28, label + " resulting BLOCK")
            for index, word in enumerate(block):
                _integer(word, label + " resulting BLOCK word")
                desired_word = light[0] | light[1] << 16 if index % 7 == 6 else before[index]
                _require(word == desired_word, label + " native ITEM-to-BLOCK color/position/UV/light differs")
            _require(_integer(native_pass["vertices"], label + " vertices", 4, 4) == 4
                     and _integer(native_pass["strideBytes"], label + " stride", 28, 28) == 28
                     and _integer(native_pass["nativeFlatCalls"], label + " native invocation count", 1, 1) == 1,
                     label + " native call/layout count differs")
            _require(native_pass["nativeReturned"] is True and native_pass["bufferReset"] is True,
                     label + " native emission or owned begun-buffer retirement failed")
            summary["nativePasses"] += 1
            summary["nativeVertices"] += 4
            routes[route] += 1
            fullbright += light == (240, 240)
            if kind == "emissive":
                if simple:
                    summary["simpleOverlays"] += 1
                    summary["simpleDisabledBloom"] += not expected["emissiveEnabled"] and route == "BLOOM"
                else:
                    summary["fireboxOverlays"] += 1
                    summary["fireboxFallback"] += route == "CUTOUT_MIPPED"
    _require(set(sprites) == set(_ORIENTED_SPRITES.values()) | {"minecraft:blocks/glowstone"}
             and len(set(sprites.values())) == 8, "oriented native sprite atlas identity inventory differs")
    summary["plansCreated"] = summary["plansRetired"] = len(owned_plans)
    expected_summary = {"rows": 864, "simpleRows": 288, "fireboxRows": 576, "nativePasses": 800,
                        "nativeVertices": 3200, "simpleOverlays": 144, "simpleDisabledBloom": 36,
                        "fireboxOverlays": 80, "fireboxFallback": 60, "missingNormalRows": 288,
                        "plansCreated": 32, "plansRetired": 32}
    _require(summary == expected_summary and routes == {"BLOOM": 92, "CUTOUT": 72, "CUTOUT_MIPPED": 636}
             and fullbright == 152, "complete oriented native matrix aggregate differs")
    _fields(data["summary"], set(expected_summary), "oriented summary")
    for field, expected_value in summary.items():
        _require(_integer(data["summary"][field], "oriented summary " + field, 0) == expected_value,
                 "oriented declared aggregate differs: " + field)
    for field, expected_value in (("orientedPolicyRows", 864), ("orientedNativePasses", 800), ("orientedPlansRetired", 32)):
        _require(_integer(scenario.get(field), "oriented receipt " + field, 0) == expected_value,
                 "oriented receipt aggregate differs: " + field)
    return {"orientedPolicyRows": 864, "orientedNativePasses": 800, "orientedPlansRetired": 32,
            "orientedInputIds": identities, "orientedSummary": summary, "orientedRoutes": routes,
            "orientedFullbrightPasses": fullbright, "orientedSpriteBounds": sprites, "orientedScope": _ORIENTED_SCOPE}


WORLD_CASES = ("full", "inset", "absent", "invalid", "restored", "reloaded")
WORLD_OBJECTS = {"machine": (2, 12, 4), "pipe": (6, 12, 4), "frame": (10, 12, 4),
                 "cable": (2, 12, 9), "fluid": (6, 12, 9), "item": (10, 12, 9),
                 "optical": (2, 12, 13), "laser": (6, 12, 13)}
WORLD_CAMERAS = {
    "north": (6.5, 11, -12, 0, 0), "south": (6.5, 11, 30, 180, 0),
    "west": (-15, 11, 9, -90, 0), "east": (28, 11, 9, 90, 0),
    "up": (6.5, 32, 9, 0, 90), "down": (6.5, 4.25, 9, 0, -90),
}


def _translated(vertices, offset):
    return [(*(point[axis] + offset[axis] for axis in range(3)), *point[3:]) for point in vertices]


def _world_quad(words, expected, label):
    """Reconcile BLOCK geometry/UV against an independently constructed face.

    Native AO is allowed to attenuate RGB uniformly per vertex. This check does
    not substitute a second guessed AO implementation for the shipped renderer.
    """
    face, vertices, sprite, argb = expected
    _rows(words, 28, label)
    material = ((argb >> 16) & 255, (argb >> 8) & 255, argb & 255)
    normalized = list(words)
    normal = _normal(face)
    normal_word = sum((round(value * 127) & 255) << (axis * 8) for axis, value in enumerate(normal))
    for vertex in range(4):
        color = _integer(words[vertex * 7 + 3], label + " color") & 0xffffffff
        channels = tuple((color >> (8 * axis)) & 255 for axis in range(3))
        _require(color >> 24 == (argb >> 24) & 255, label + " alpha differs")
        _require(any(channels), label + " nonzero material was extinguished by a positive native AO/diffuse path")
        for axis in range(3):
            _require(channels[axis] <= material[axis], label + " native lighting amplified material RGB")
        positive = [axis for axis in range(3) if material[axis]]
        if positive:
            scale = sum(channels[axis] / material[axis] for axis in positive) / len(positive)
            _require(all(abs(channels[axis] - material[axis] * scale) <= 2 for axis in range(3)),
                     label + " RGB does not preserve material paint under lighting")
        light = _integer(words[vertex * 7 + 6], label + " light") & 0xffffffff
        _require(light & 65535 <= 240 and light >> 16 <= 240, label + " native light exceeds bounds")
        normalized[vertex * 7 + 3] = -1
        normalized[vertex * 7 + 6] = normal_word
    _packed_quad({"face": face, "words": normalized}, vertices, normal, sprite, -1, label)


def _world_expected(case, kind, layer, sprites):
    if layer == "CUTOUT_MIPPED":
        return []  # The declared flat-world ground belongs to Minecraft.
    if kind in ("cable", "fluid", "item", "optical", "laser"):
        result = []
        for style in _material_world_cases():
            selected_layer = "TRANSLUCENT" if style["inputs"]["currentLayer"] == "BLOOM" else "CUTOUT"
            if style["family"] != kind or layer != selected_layer:
                continue
            for face, low, high, _, material in _material_expected_quads(style):
                result.append((face, _translated(_rectangle(face, low, high), WORLD_OBJECTS[kind]),
                               sprites["catalog"][material["spriteId"]], material["argb"]))
        return result
    if layer == "TRANSLUCENT":
        return []
    if layer == "CUTOUT":
        if kind == "frame":
            return [("SOUTH", _translated(_border_vertices("SOUTH", border), WORLD_OBJECTS["frame"]),
                     sprites["catalog"]["minecraft:blocks/stone"], (0xffff4040, 0xff4040ff)[index])
                    for index, border in enumerate((0, 2))]
        if kind != "machine" or case in ("absent", "invalid"):
            return []
        face, low, high = ("SOUTH", (.2, .3, .626), (.8, .7, .627)) if case == "inset" else (
            "NORTH", (.2, .2, -.003), (.8, .8, -.002))
        return [(face, _translated(_rectangle(face, low, high, mirror_down=True), (2, 12, 4)), sprites["gold"], 0xffffffff)]
    if kind == "machine":
        if case in ("absent", "invalid"):
            return []
        low, high = ((.125, .25, .375), (.875, .75, .625)) if case == "inset" else ((0, 0, 0), (1, 1, 1))
        argb = 0xffd98937 if case == "inset" else 0xff85b6d9
        return [(face, _translated(_rectangle(face, low, high, mirror_down=True), (2, 12, 4)), sprites["iron"], argb)
                for face in FACES]
    if kind == "pipe":
        return [(face, _translated(_rectangle(face, low, high), (6, 12, 4)), sprites["gold" if opened else "iron"],
                 0xffe09040 if opened else 0xff4070b0)
                for face, low, high, opened in _pipe_rectangles(2, 63, 0, 0)]
    return [(face, _translated(_rectangle(face, (.001,) * 3, (.999,) * 3), (10, 12, 4)), sprites["iron"], 0xff4070b0)
            for direction, face in enumerate(FACES) if not 0x15 & (1 << direction)]


def _world_ground(words):
    """Reconcile the declared 16x16 grass-top grid, not native terrain appearance.

    CoverageClient's frozen flat preset is bedrock + two dirt + one grass layer.
    The chunk starts at (0,0,0), so its exposed ground is exactly y=4. Native
    rotated faces incur float32 position rounding; use the registered position
    bound, without replacing it with a tolerance fitted to a retained run.
    """
    _rows(words, 256 * 28, "complete native grass-top grid")
    u_values = [_float_word(words[index]) for index in range(4, len(words), 7)]
    v_values = [_float_word(words[index]) for index in range(5, len(words), 7)]
    rectangle = (min(u_values), max(u_values), min(v_values), max(v_values))
    _sprite(list(rectangle))
    cells = {}
    for offset in range(0, len(words), 28):
        quad = words[offset:offset + 28]
        points = [tuple(_float_word(quad[vertex * 7 + axis]) for axis in range(3)) for vertex in range(4)]
        snapped = []
        for point in points:
            _require(abs(point[1] - 4) <= POSITION_TOLERANCE, "native ground is not the declared y=4 top plane")
            corner = tuple(round(point[axis]) for axis in (0, 2))
            _require(all(0 <= value <= 16 for value in corner)
                     and abs(point[0] - corner[0]) <= POSITION_TOLERANCE
                     and abs(point[2] - corner[1]) <= POSITION_TOLERANCE,
                     "native ground corner is not on the declared chunk grid")
            snapped.append(corner)
        x, z = min(p[0] for p in snapped), min(p[1] for p in snapped)
        _require(0 <= x < 16 and 0 <= z < 16 and set(snapped) == {(x, z), (x + 1, z), (x + 1, z + 1), (x, z + 1)},
                 "native ground cell is missing a corner, enlarged or degenerate")
        _require((x, z) not in cells, "native ground cell is duplicated")
        uv_corners = []
        for vertex in range(4):
            uv = (_float_word(quad[vertex * 7 + 4]), _float_word(quad[vertex * 7 + 5]))
            selected = []
            for coordinate, low, high in ((uv[0], rectangle[0], rectangle[1]), (uv[1], rectangle[2], rectangle[3])):
                candidates = [index for index, endpoint in enumerate((low, high)) if abs(coordinate - endpoint) <= UV_TOLERANCE]
                _require(len(candidates) == 1, "native ground UV is outside its one borrowed atlas rectangle")
                selected.append(candidates[0])
            uv_corners.append(tuple(selected))
        _require(set(uv_corners) == {(0, 0), (0, 1), (1, 0), (1, 1)}, "native ground UV corners are duplicated or incomplete")
        for vertex in range(4):
            a, b, c = (points[(vertex + shift) % 4] for shift in range(3))
            _require(_cross(tuple(b[axis] - a[axis] for axis in range(3)),
                            tuple(c[axis] - b[axis] for axis in range(3)))[1] > 0,
                     "native ground winding is not upward")
        cells[x, z] = tuple(sorted((*position, *uv) for position, uv in zip(snapped, uv_corners)))
    _require(set(cells) == set(itertools.product(range(16), repeat=2)), "native ground grid coverage is incomplete")
    return {"rectangle": rectangle, "topology": tuple((cell, cells[cell]) for cell in sorted(cells))}


def _world_layer(data, case, layer, sprites):
    _fields(data, {"bytes", "vertices", "litVertices", "sha256", "cpuSha256", "objects", "words"}, "world layer")
    size = _integer(data["bytes"], "world bytes", 112, 4 * 1024 * 1024)
    _require(size % 112 == 0, "world upload has a partial quad")
    words = _rows(data["words"], size // 4, "world full uploaded words")
    for word in words:
        _integer(word, "world word")
    digest = hashlib.sha256(struct.pack("<" + "i" * len(words), *words)).hexdigest()
    _require(data["sha256"] == digest and data["cpuSha256"] == digest, "worker/upload hash differs from full native VBO bytes")
    _require(_integer(data["vertices"], "world vertex count", 4) == size // 28, "world vertex count differs")
    objects = {kind: [] for kind in WORLD_OBJECTS}
    lit = 0
    for start in range(0, len(words), 28):
        quad = words[start:start + 28]
        positions = []
        for vertex in range(4):
            base = vertex * 7
            position = tuple(_float_word(word) for word in quad[base:base + 3])
            _require(all(-.01 <= value <= 16.01 for value in position), "native chunk vertex outside bounded chunk")
            positions.append(position)
            for offset in (4, 5):
                _require(-1 <= _float_word(quad[base + offset]) <= 2, "native chunk UV outside bounded atlas domain")
            light = quad[base + 6] & 0xffffffff
            _require(light & 65535 <= 240 and light >> 16 <= 240, "native VBO light outside coordinate bounds")
            lit += bool(light & 65535 or light >> 16)
        for kind, (x, y, z) in WORLD_OBJECTS.items():
            if all(x - .01 <= p[0] <= x + 1.01 and y - .01 <= p[1] <= y + 1.01 and z - .01 <= p[2] <= z + 1.01 for p in positions):
                objects[kind].append(quad)
    _require(_integer(data["litVertices"], "world lit count", 0) == lit and lit > 0,
             "native VBO lit count differs or world is entirely unlit")
    _fields(data["objects"], set(objects), "world classified objects")
    for kind in objects:
        _rows(data["objects"][kind], len(objects[kind]), "declared " + kind + " quads")
        for quad in data["objects"][kind]:
            for word in _rows(quad, 28, "declared object words"):
                _integer(word, "declared native object word")
    _require(data["objects"] == objects, "declared object quads differ from full VBO classification")
    counts = {}
    for kind, quads in objects.items():
        expected = _world_expected(case, kind, layer, sprites)
        _require(len(quads) == len(expected), case + " " + layer + " " + kind + " full geometry count differs")
        # Native general and side buckets may reorder a face list. Match unique
        # full corner/UV/material identities rather than assuming bucket order.
        available = list(expected)
        for quad in quads:
            matched = []
            for index, candidate in enumerate(available):
                try:
                    _world_quad(quad, candidate, case + ":" + kind)
                except ValueError:
                    continue
                matched.append(index)
            _require(len(matched) == 1, case + " " + kind + " missing, duplicated or changed native face")
            available.pop(matched[0])
        counts[kind] = len(quads)
    if layer == "CUTOUT_MIPPED":
        counts["_ground"] = _world_ground(words)
    return counts


def _validate_world(data, scenario, images):
    _fields(data, {"schema", "scope", "cases", "cameras", "actualStateCalls", "extendedStateCalls", "modelCalls"}, "native world artifact")
    _require(type(data["schema"]) is int and data["schema"] == 1
             and data["scope"] == "real-client-world-native-nonempty-chunk", "native world schema/scope differs")
    workers = scenario["ownedWorkerThreadIds"]
    _rows(workers, 2, "owned native worker inventory")
    workers = [_integer(value, "owned worker", 1, 2**63 - 1) for value in workers]
    _require(len(workers) == len(set(workers)), "owned worker IDs duplicated")
    rows = _rows(data["cases"], 6, "native world cases")
    first_generation = None
    owner = None
    initial_catalog = None
    initial_ground = None
    validated = []
    for index, case in enumerate(WORLD_CASES):
        row = _fields(rows[index], {"id", "request", "generation", "captureThread", "workerThread", "publicationThread",
                                   "workerGlAbsent", "layers", "spriteBounds", "styleCases"}, "native world case")
        _require(row["id"] == case and _integer(row["request"], "world request", 1, 6) == index + 1,
                 "native world case/request inventory differs")
        generation = _integer(row["generation"], "world generation", 1, 3)
        if first_generation is None:
            first_generation = generation
            owner = _integer(row["captureThread"], "owner thread", 1, 2**63 - 1)
        _require(generation == first_generation + (index == 5), "native reload generation differs")
        _require(_integer(row["captureThread"], "capture thread", 1, 2**63 - 1) == owner
                 and _integer(row["publicationThread"], "publication thread", 1, 2**63 - 1) == owner,
                 "native capture/publication changed owner thread")
        worker = _integer(row["workerThread"], "worker thread", 1, 2**63 - 1)
        _require(worker != owner and worker in workers and row["workerGlAbsent"] is True, "native worker ownership/GL boundary differs")
        _fields(row["spriteBounds"], {"iron", "gold", "catalog"}, "world atlas bounds")
        sprites = {name: _sprite(row["spriteBounds"][name]) for name in ("iron", "gold")}
        catalog_keys = {MATERIAL_PREFIX + name for name in MATERIAL_SPRITES} | {
            "minecraft:blocks/iron_block", "minecraft:blocks/gold_block", "minecraft:blocks/stone",
            "orthlib:verification/pipe_open", "orthlib:verification/pipe_side"}
        catalog = _fields(row["spriteBounds"]["catalog"], catalog_keys, "world sprite catalog")
        sprites["catalog"] = {name: _sprite(value) for name, value in catalog.items()}
        _require(sprites["iron"] == sprites["catalog"]["minecraft:blocks/iron_block"]
                 == sprites["catalog"]["orthlib:verification/pipe_side"]
                 and sprites["gold"] == sprites["catalog"]["minecraft:blocks/gold_block"]
                 == sprites["catalog"]["orthlib:verification/pipe_open"], "world sprite aliases disagree")
        native_aliases = {name: sprites["catalog"][name] for name in (
            "minecraft:blocks/iron_block", "minecraft:blocks/gold_block", "minecraft:blocks/stone")}
        for logical, native in MATERIAL_SPRITES.items():
            name = "minecraft:blocks/" + native
            bounds = sprites["catalog"][MATERIAL_PREFIX + logical]
            if name in native_aliases:
                _require(native_aliases[name] == bounds, "world aliases of one native sprite disagree")
            native_aliases[name] = bounds
        if initial_catalog is None:
            initial_catalog = sprites["catalog"]
        elif index < 5:
            _require(sprites["catalog"] == initial_catalog, "world atlas moved within one model generation")
        styles = _rows(row["styleCases"], 6, "world style input inventory")
        for actual, expected in zip(styles, _material_world_cases()):
            _material_case_identity(actual, expected)
        expected_layers = {"SOLID", "CUTOUT_MIPPED", "CUTOUT", "TRANSLUCENT"}
        _fields(row["layers"], expected_layers, "world layer inventory")
        for layer, layer_data in row["layers"].items():
            layer_result = _world_layer(layer_data, case, layer, sprites)
            if layer == "CUTOUT_MIPPED":
                ground = layer_result["_ground"]
                if initial_ground is None:
                    initial_ground = ground
                else:
                    _require(ground["topology"] == initial_ground["topology"], "native ground position/UV topology changed between machine states")
                    if index < 5:
                        _require(ground["rectangle"] == initial_ground["rectangle"], "native ground atlas moved within one model generation")
        validated.append("world:" + case)
    for field in ("actualStateCalls", "extendedStateCalls"):
        _integer(data[field], field, 1, 2**63 - 1)
    calls = data["modelCalls"]
    _require(isinstance(calls, dict) and 1 <= len(calls) <= 10000, "native dynamic call inventory missing/unbounded")
    for key, count in calls.items():
        _require(isinstance(key, str) and re.fullmatch(r"[1-3]:(machine|pipe|frame|cable|fluid|item|optical|laser):(-1|[0-3]):(ITEM|SOLID|CUTOUT|CUTOUT_MIPPED|TRANSLUCENT):(owner|worker)", key),
                 "unregistered native model call identity")
        _integer(count, "native model call count", 1, 2**63 - 1)
    for variant in (-1, 0, 1, 3):
        _require(any(key.endswith(f":machine:{variant}:SOLID:worker") for key in calls), "native machine state variant never reached worker")
    for kind in ("pipe", "frame"):
        _require(any(key.endswith(f":{kind}:0:SOLID:worker") for key in calls), "fixed native object never reached worker")
    for kind in ("frame", "cable", "fluid", "item", "optical", "laser"):
        _require(any(key.endswith(f":{kind}:0:CUTOUT:worker") for key in calls), "native material/border never reached its worker layer")
    _require(any(key.endswith(":laser:0:TRANSLUCENT:worker") for key in calls), "fixture laser emission layer never reached worker")
    cameras = _rows(data["cameras"], 6, "native six-camera inventory")
    previous_tick = previous_frame = -1
    image_hashes = set()
    for row, (direction, reference) in zip(cameras, WORLD_CAMERAS.items()):
        _fields(row, {"direction", "width", "height", "tick", "frame", "playerPosition", "yaw", "pitch", "fov"}, "world camera")
        _require(row["direction"] == direction, "world camera order differs")
        _require(_number(row["fov"], "camera field of view", 90, 90) == 90, "world camera field of view differs")
        position = _rows(row["playerPosition"], 3, "camera position")
        for actual, expected in zip((*position, row["yaw"], row["pitch"]), reference):
            _require(abs(_number(actual, "camera pose") - expected) <= .001, "actual world camera pose differs")
        tick = _integer(row["tick"], "camera tick", 1, 12000)
        frame = _integer(row["frame"], "camera frame", 1, 1000000)
        _require(tick - previous_tick >= 12 and frame - previous_frame >= 4, "native camera stabilization interval missing")
        previous_tick, previous_frame = tick, frame
        path = "screenshots/geometry-world_" + direction + ".png"
        _require(path in images, "native world view omitted: " + direction)
        image = images[path]
        _require(_integer(row["width"], "camera width", 1) == image.width == 960
                 and _integer(row["height"], "camera height", 1) == image.height == 540, "world capture dimensions differ")
        digest = hashlib.sha256(image.rgba).hexdigest()
        _require(digest not in image_hashes, "six native views contain duplicate pixels")
        image_hashes.add(digest)
        _require(len(set(image.rgba[0::4])) > 1 or len(set(image.rgba[1::4])) > 1 or len(set(image.rgba[2::4])) > 1,
                 "native world view is uniformly blank")
        validated.append("view:" + direction)
    buffers = scenario["ownedBufferIds"]
    _rows(buffers, 4, "owned native VBOs")
    buffers = [_integer(value, "owned VBO ID", 1) for value in buffers]
    deleted = [_integer(value, "deleted VBO ID", 1) for value in _rows(scenario["deletedBufferIds"], 4, "deleted native VBOs")]
    _require(len(set(buffers)) == 4 and deleted == buffers, "owned VBO deletion inventory differs")
    for field in ("liveBuffers", "liveWorkers", "livePlans"):
        _require(_integer(scenario[field], field, 0) == 0, "owned native resource remains live: " + field)
    generation = first_generation + 1
    _require(_integer(scenario["modelGenerations"], "model generations", 1, 3) == generation, "model generation summary differs")
    plans = _integer(scenario["plansCreated"], "created plans", 1, 10000)
    _require(plans == generation * 13 and _integer(scenario["plansRetired"], "retired plans", 0) == plans,
             "complete model generation plan retirement differs")
    _integer(scenario["borrowedAtlasTexture"], "borrowed atlas", 1)
    _require(scenario["borrowedAtlasAlive"] is True, "borrowed atlas was retired by consumer")
    for field in ("worldCases", "worldViews"):
        _require(_integer(scenario[field], field, 0) == 6, "native world summary count differs")
    return {"cases": validated, "worldCases": 6, "worldViews": 6, "modelGenerations": generation, "clientThreadId": owner,
            "ownedPlansRetired": plans, "nativeWorkerCount": len(workers), "nativeBuffersDeleted": 4,
            "nativeBackgroundCellsPerPublication": 256,
            "nativeBackgroundScope": "complete declared grass-top grid and raw upload reconciliation; native terrain color/texture parity is not claimed",
            "worldCaptureScope": "six actual world camera captures; numeric VBO reconciliation is independent"}


def validate(profile: dict, scenario: dict, artifacts: dict, images: dict) -> dict:
    """Admit only the complete frozen geometry scene and preserve its scope."""
    try:
        return _validate_registered_geometry(profile, scenario, artifacts, images)
    except (KeyError, TypeError, IndexError, AttributeError, OverflowError, struct.error) as failure:
        raise ValueError("Geometry evidence: malformed or incomplete registered observation") from failure


def _validate_registered_geometry(profile, scenario, artifacts, images):
    for value, label in ((profile, "profile"), (scenario, "scenario"), (artifacts, "artifacts"), (images, "images")):
        _require(isinstance(value, dict), label + " is not an object")
    _require(profile.get("cases") == list(NATIVE_CASES), "profile omits or substitutes registered native cases")
    _require(profile.get("artifacts") == list(ARTIFACTS) and set(artifacts) == set(ARTIFACTS),
             "profile/data inventory omits or substitutes a complete native matrix")
    _require(profile.get("screenshots") == list(SCREENSHOTS) and set(images) == set(SCREENSHOTS),
             "profile/image inventory omits or substitutes a registered native capture")
    _require(profile.get("captureShapes") == CAPTURE_SHAPES, "profile capture dimensions differ")
    group_checks = [name for name in profile.get("checks", []) if isinstance(name, str) and name.startswith("coverage_geometry_")]
    _require(len(group_checks) == len(GROUP_CHECKS) and set(group_checks) == set(GROUP_CHECKS),
             "profile omits or substitutes a registered geometry assertion")
    for path, shape in CAPTURE_SHAPES.items():
        _require(images[path].width == shape[0] and images[path].height == shape[1], "registered image dimensions differ")
    main = artifacts["data/geometry-native_inputs.json"]
    sprite = _sprite(main["spriteBounds"])
    numeric = _validate_native_inputs(main, [artifacts[f"data/geometry-pipe_part{index}.json"] for index in range(4)])
    for field in ("geometryCases", "nativeColorCases", "nativePipeCases", "nativePipeQuads", "nativeFrameCases", "machineMaskCases", "borderCases"):
        _require(_integer(scenario[field], "numeric scenario " + field, 0) == numeric[field], "numeric scenario count differs: " + field)
    _require(scenario["vertexByteOrder"] == "LITTLE_ENDIAN", "scenario native byte order differs")
    blocked = _validate_blocked(artifacts["data/geometry-blocked_templates.json"],
                                [artifacts[f"data/geometry-blocked_part{index}.json"] for index in range(8)], scenario, sprite)
    partial_data = artifacts["data/geometry-partial_masks.json"]
    _require(_sprite(partial_data["spriteBounds"]) == sprite, "partial mask atlas differs from main native matrix")
    partial = _validate_boundaries(partial_data, scenario)
    material_data = artifacts["data/geometry-material_policy.json"]
    materials = _validate_materials(material_data, artifacts)
    for field in ("materialCases", "materialParts", "materialNativeQuads", "materialEmissionQuads", "materialPlansCreated", "materialPlansRetired"):
        _require(_integer(scenario[field], "material scenario " + field, 0) == materials[field], "material scenario aggregate differs: " + field)
    oriented = _validate_oriented(artifacts["data/geometry-oriented.json"], scenario)
    pixels = _validate_pixels(artifacts["data/geometry-pixels.json"], images, scenario)
    lighting = _validate_lighting(artifacts["data/geometry-lighting.json"], sprite)
    _require(_integer(scenario["lighting_tint_calls"], "lighting scenario callbacks", 0) == lighting["observedTintCalls"]
             and scenario["lighting_forge_pipeline"] is True, "lighting scenario aggregate differs")
    world_data = artifacts["data/geometry-world.json"]
    world = _validate_world(world_data, scenario, images)
    shared_sprites = {"minecraft:blocks/stone": sprite}
    for row in material_data["spriteCatalog"].values():
        bounds = tuple(row[field] for field in ("minU", "maxU", "minV", "maxV"))
        if row["nativeName"] in shared_sprites:
            _require(shared_sprites[row["nativeName"]] == bounds, "material aliases differ from the shared initial atlas")
        shared_sprites[row["nativeName"]] = bounds
    for name in ("minecraft:blocks/iron_block", "minecraft:blocks/gold_block", "minecraft:blocks/stone"):
        bounds = _sprite(world_data["cases"][0]["spriteBounds"]["catalog"][name])
        if name in shared_sprites:
            _require(shared_sprites[name] == bounds, "world native sprite differs from shared initial atlas")
        shared_sprites[name] = bounds
    for name, bounds in oriented["orientedSpriteBounds"].items():
        if name in shared_sprites:
            _require(bounds == shared_sprites[name], "oriented native sprite differs from shared initial atlas")
    for row in world_data["cases"][:5]:
        catalog = row["spriteBounds"]["catalog"]
        _require(_sprite(catalog["minecraft:blocks/stone"]) == sprite, "initial world stone atlas differs from native matrix")
        for name, material_sprite in material_data["spriteCatalog"].items():
            _require(_sprite(catalog[name]) == tuple(material_sprite[field] for field in ("minU", "maxU", "minV", "maxV")),
                     "initial world material atlas differs from native policy matrix")
    cases = world["cases"] + lighting["cases"] + pixels["cases"]
    _require(cases == list(NATIVE_CASES), "validated native case inventory differs from registration")
    return {"cases": cases, "numeric": numeric, "blocked": blocked, "partialMasks": partial,
            "materials": materials, "oriented": oriented, "pixels": pixels, "lighting": lighting, "world": world,
            "clientThreadId": world["clientThreadId"], "libraryMatrixComplete": False,
            "ownerMigrationQualified": False, "fullPackQualified": False, "cclRemovalQualified": False,
            "scope": "Complete registered native geometry matrices, finite pixel/lighting cases and six actual world publications; consumer migration remains separate"}


LIGHTING_ROW_IDS = (
    "tint_a", "tint_b", "untinted_after_tinted", "axis_16_208", "axis_224_32",
    "emissive_enabled", "emissive_disabled_fallback",
    *(f"local_origin_{index}" for index in range(8)),
    *("direction_" + face for face in GEOMETRY_FACES),
    "asymmetric_flat", "asymmetric_smooth", "automatic_unlit", "automatic_self_lit",
    "actual_world", "deliberate_tint_failure", "untinted_after_tint_failure",
    "fresh_owned_renderer_recovery",
)
LIGHTING_CHECK_IDS = (
    "lighting_forge_pipeline", "lighting_tint_rgb_alpha", "lighting_tint_consecutive",
    "lighting_untinted_after_tinted", "lighting_light_axes", "lighting_fullbright",
    "lighting_emissive_fallback", "lighting_local_origins", "lighting_normal_directions",
    "lighting_ao_asymmetry", "lighting_self_lit_route", "lighting_native_world",
    "lighting_tint_failure_observed", "lighting_failure_reuse_observed",
    "lighting_owned_renderer_recovery",
)
NATIVE_CASES = tuple("world:" + name for name in WORLD_CASES) + tuple("view:" + name for name in WORLD_CAMERAS) \
    + tuple("lighting:" + name for name in LIGHTING_ROW_IDS) \
    + tuple("pixel:checker_" + name for name in GEOMETRY_FACES) \
    + tuple("pixel:blend_" + str(alpha) for alpha in CHANNELS)
ARTIFACTS = tuple(f"data/geometry-pipe_part{index}.json" for index in range(4)) \
    + ("data/geometry-native_inputs.json",) \
    + tuple(f"data/geometry-blocked_part{index}.json" for index in range(8)) \
    + ("data/geometry-blocked_templates.json", "data/geometry-partial_masks.json") \
    + tuple(f"data/geometry-material_part{index}.json" for index in range(44)) \
    + ("data/geometry-material_policy.json", "data/geometry-oriented.json", "data/geometry-pixels.json",
       "data/geometry-lighting.json", "data/geometry-world.json")
SCREENSHOTS = tuple("screenshots/geometry-checker_" + name + ".png" for name in GEOMETRY_FACES) \
    + tuple("screenshots/geometry-blend_" + str(alpha) + ".png" for alpha in CHANNELS) \
    + tuple("screenshots/geometry-world_" + name + ".png" for name in WORLD_CAMERAS) \
    + ("screenshots/main-menu.png",)
CAPTURE_SHAPES = {path: [128, 128] if ("-checker_" in path or "-blend_" in path) else [960, 540] for path in SCREENSHOTS}
REQUIRED_CLASSES = tuple("dev.orthlib.verification.coverage.geometry." + name for name in (
    "BorderMeshes", "GeometryChunk", "GeometryModels", "GeometryScenario", "NativeAttributeOracles",
    "NativeBlockedPolicies", "NativeBoundaryPolicies", "NativeLightingCases", "NativeMaterialPolicies",
    "NativeOrientedPolicies", "NativePixelCases")) + tuple("dev.orthlib.verification.r3." + name for name in (
    "ColorCases", "GeometryCases", "PipeCases"))
MATRIX_GROUPS = ("R3-01", "R3-02", "R3-03", "R3-04", "R3-05", "R3-07", "R3-08")
GROUP_CHECKS = tuple("coverage_geometry_" + name for name in (
    "native_geometry", "native_color_bytes", "native_pipe_matrix", "native_frame_matrix", "machine_side_masks", "border_inputs",
    "blocked_matrix", "blocked_templates", "machine_partial_masks",
    "material_case_inventory", "material_cable", "material_fluid", "material_item", "material_optical", "material_laser",
    "material_native_attributes", "material_emission_terminals", "material_plan_retirement",
    "oriented_face_policy", "oriented_normal_overlay", "oriented_route_policy", "firebox_admission", "firebox_fallback_light",
    "oriented_native_emission", "oriented_native_cleanup", "checker_pixels", "alpha_blend_pixels", "pixel_state_restored",
    *LIGHTING_CHECK_IDS, "owned_workers", *("world_" + name for name in WORLD_CASES), "model_reload",
    "native_publications", "dynamic_state_callbacks", "six_world_views", "world_material_composition", "owned_cleanup",
    "plan_retirement", "borrowed_atlas_alive"))
_LIGHTING_BOUNDARY = (
    "Owned native renderer only; failed preparation is discarded; same-renderer followup is an observed "
    "negative control, not an admitted reuse guarantee; fresh owned renderer recovery is required; "
    "shared native tasks may abort"
)


def _lighting_tinted_word(material: int, tint: int) -> int:
    # Integer nearest rounding avoids repeating the native floating-point path.
    channels = [((material >> shift & 255) * (tint >> shift & 255) * 2 + 255) // 510
                for shift in (16, 8, 0)]
    return _signed_word(channels[0] | channels[1] << 8 | channels[2] << 16 | (material & 0xff000000))


def _lighting_block(row, face, sprite, position, color=None, light=None, *, partial=False):
    """Decode BLOCK data independently; its seventh word contains light, never a normal."""
    label = "lighting " + row["id"]
    vertices = _integer(row["vertices"], label + " vertex count", 0 if partial else 4, 4)
    _require(_integer(row["strideBytes"], label + " stride", 28, 28) == 28, label + " stride differs")
    words = _rows(row["words"], vertices * 7, label + " BLOCK words")
    for word in words:
        _integer(word, label + " word")
    expected = [tuple(point[axis] + position[axis] for axis in range(3)) + point[3:]
                for point in _rectangle(face, (0, 0, 0), (1, 1, 1))]
    seen, actual, colors, lights = set(), [], [], []
    for vertex_index in range(vertices):
        vertex = words[vertex_index * 7:(vertex_index + 1) * 7]
        point = tuple(_float_word(word) for word in vertex[:3])
        candidates = [index for index, reference in enumerate(expected)
                      if all(abs(point[axis] - reference[axis]) <= POSITION_TOLERANCE for axis in range(3))]
        _require(len(candidates) == 1 and candidates[0] not in seen,
                 label + " changed or duplicated native BLOCK corner")
        seen.add(candidates[0]); actual.append(point)
        reference = expected[candidates[0]]
        for offset, minimum, maximum in ((4, sprite[0], sprite[1]), (5, sprite[2], sprite[3])):
            desired = minimum + (maximum - minimum) * reference[offset - 1]
            _require(abs(_float_word(vertex[offset]) - desired) <= UV_TOLERANCE,
                     label + " native BLOCK UV attachment differs")
        colors.append(vertex[3])
        if color is not None:
            _require(vertex[3] == color, label + " native BLOCK color differs")
        packed = vertex[6] & 0xffffffff
        pair = (packed & 65535, packed >> 16)
        _require(all(component <= 240 for component in pair), label + " light outside native coordinates")
        if light is not None:
            _require(pair == light, label + " native block/sky coordinates differ")
        lights.append(pair)
    if vertices == 4:
        normal = _normal(face)
        for index in range(4):
            a, b, c = (actual[(index + shift) % 4] for shift in range(3))
            _require(_dot(_cross(tuple(b[axis] - a[axis] for axis in range(3)),
                                 tuple(c[axis] - b[axis] for axis in range(3))), normal) > 0,
                     label + " reversed or degenerate native BLOCK winding")
    return colors, lights


def _lighting_finite_view(rows):
    _rows(rows, 27, "lighting finite neighborhood")
    for row, offset in zip(rows, itertools.product(range(-1, 2), repeat=3)):
        _fields(row, {"offset", "state", "combinedLight"}, "lighting finite neighborhood row")
        actual_offset = _rows(row["offset"], 3, "lighting neighborhood offset")
        _require(tuple(_integer(value, "lighting neighborhood coordinate", -1, 1)
                       for value in actual_offset) == offset, "lighting finite neighborhood identity/order differs")
        x, y, z = offset
        expected_light = ((15 if z < 0 else 2) << 20) | ((3 if x < 0 else 0) << 4)
        _require(_integer(row["combinedLight"], "lighting neighborhood input", 0, 0xffffff) == expected_light,
                 "lighting finite neighborhood light differs")
        if offset == (0, 0, 0):
            expected_state = "orthlib_coverage_probe:geometry_machine[variant=0]"
        elif y >= 0 and ((x == 1 and z >= 0) or (z == 1 and x == 0)):
            expected_state = "minecraft:stone[variant=stone]"
        else:
            expected_state = "minecraft:air"
        _require(row["state"] == expected_state, "lighting finite neighborhood occluder/state differs")


def _validate_lighting(data, sprite) -> dict:
    """Reconcile direct native buffer observations without claiming framebuffer or worker publication."""
    _fields(data, {"schema", "forgeLightPipelineEnabled", "nativeByteOrder", "position", "spriteBounds",
                   "finiteView", "inputLightConvention", "outputLightConvention", "exceptionBoundary",
                   "tintCallsBeforeA", "tintCallsAfterA", "tintCallsAfterB", "failureCallbackCount",
                   "reusedUnexpectedTintCallbacks", "freshUnexpectedTintCallbacks", "immediateFailureFollowupClean",
                   "reusedRendererClassification", "observedTintCalls", "rows", "checks"}, "native lighting artifact")
    _require(data["schema"] == "orthlib.coverage.native-lighting.v1", "native lighting schema differs")
    _require(data["forgeLightPipelineEnabled"] is True and data["nativeByteOrder"] == "LITTLE_ENDIAN",
             "native lighting pipeline/byte order differs")
    _require(_sprite(data["spriteBounds"]) == tuple(sprite), "native lighting atlas bounds differ")
    position = tuple(_integer(value, "native lighting position", -30_000_000, 30_000_000)
                     for value in _rows(data["position"], 3, "native lighting position"))
    _require(position == (2, 12, 4), "native lighting world position differs")
    _require(data["inputLightConvention"] == "skyLevel << 20 | max(blockLevel, minimum) << 4"
             and data["outputLightConvention"] == "BLOCK UV1 low unsigned short = block coordinate; high = sky coordinate",
             "native lighting channel convention differs")
    _require(data["exceptionBoundary"] == _LIGHTING_BOUNDARY, "native renderer exception admission changed")
    _lighting_finite_view(data["finiteView"])
    base_fields = {"id", "scope", "mode", "vertices", "strideBytes", "words", "materialArgb",
                   "tintArgb", "failure", "flatCalls", "smoothCalls"}
    rows = _rows(data["rows"], len(LIGHTING_ROW_IDS), "native lighting rows")
    indexed = {}
    material, tint_a, tint_b = 0x7f9fc76d, 0x31b347d5, _signed_word(0xcce3af29)
    gray_rows = {"asymmetric_flat", "asymmetric_smooth", "automatic_unlit", "automatic_self_lit", "actual_world"}
    failed_ids = {"deliberate_tint_failure", "untinted_after_tint_failure"}
    origins = (-30_000_000, -17, -16, -1, 0, 15, 16, 29_999_999)
    for row, label in zip(rows, LIGHTING_ROW_IDS):
        extra = set()
        if label.startswith("axis_"):
            extra = {"requestedBlockCoordinate", "requestedSkyCoordinate"}
        elif label.startswith("local_origin_"):
            extra = {"origin", "bufferTranslation"}
        elif label.startswith("direction_"):
            extra = {"face", "itemWords", "expectedRgb"}
        elif label == "actual_world":
            extra = {"nativeWorldState", "worldCombinedLight"}
        elif label in {"untinted_after_tint_failure", "fresh_owned_renderer_recovery"}:
            extra = {"unexpectedTintCallbacks"}
        _fields(row, base_fields | extra, "lighting " + label)
        _require(row["id"] == label, "native lighting case identity/order differs")
        indexed[label] = row
        _require(row["scope"] == ("actual_world" if label == "actual_world" else "finite_view"),
                 "lighting " + label + " scope differs")
        mode = "AUTO" if label in {"automatic_unlit", "automatic_self_lit", "actual_world"} else (
            "SMOOTH" if label == "asymmetric_smooth" else "FLAT")
        _require(row["mode"] == mode, "lighting " + label + " route selection differs")
        smooth = label in {"asymmetric_smooth", "automatic_unlit", "actual_world"}
        _require(_integer(row["flatCalls"], label + " flat calls", 0, 1) == (0 if smooth else 1)
                 and _integer(row["smoothCalls"], label + " smooth calls", 0, 1) == (1 if smooth else 0),
                 "lighting " + label + " native routing differs")
        failure = row["failure"]
        _require(failure is None or (isinstance(failure, str) and 0 < len(failure) <= 8192),
                 "lighting " + label + " failure is malformed")
        if label == "deliberate_tint_failure":
            _require(failure is not None, "deliberate native tint exception was not observed")
        elif label not in failed_ids:
            _require(failure is None, "lighting " + label + " unexpectedly failed")
        expected_material = -1 if label in gray_rows else 0x7fffffff if label.startswith("direction_") else material
        _require(_integer(row["materialArgb"], label + " material") == expected_material,
                 "lighting " + label + " declared material differs")
        expected_tint = tint_a if label in {"tint_a", "deliberate_tint_failure"} else tint_b if label == "tint_b" else None
        _require(row["tintArgb"] is None if expected_tint is None else
                 type(row["tintArgb"]) is int and row["tintArgb"] == expected_tint,
                 "lighting " + label + " declared tint differs")
        face, row_position = "UP", position
        color = None if label in gray_rows or label in failed_ids else _color_word(expected_material)
        light = None if label in gray_rows or label in failed_ids else (0, 0)
        if label in {"tint_a", "tint_b"}:
            color = _lighting_tinted_word(material, expected_tint)
        if label.startswith("axis_"):
            light = (16, 208) if label == "axis_16_208" else (224, 32)
            _require((_integer(row["requestedBlockCoordinate"], label + " block", 0, 240),
                      _integer(row["requestedSkyCoordinate"], label + " sky", 0, 240)) == light,
                     label + " declared light axes differ")
        elif label == "emissive_enabled":
            light = (240, 240)
        elif label.startswith("direction_"):
            box_face = label.removeprefix("direction_")
            face = BOX_TO_NATIVE[box_face]
            intensity = {"DOWN": 128, "UP": 255, "NORTH": 204, "SOUTH": 204, "WEST": 153, "EAST": 153}[face]
            _require(row["face"] == box_face.upper()
                     and _integer(row["expectedRgb"], label + " expected diffuse byte", 0, 255) == intensity,
                     label + " expected normal/diffuse factor differs")
            color = intensity | intensity << 8 | intensity << 16 | 127 << 24
            _packed_quad({"face": face, "words": row["itemWords"]},
                         _rectangle(face, (0, 0, 0), (1, 1, 1)), _normal(face), sprite, 0x7fffffff,
                         label + " source ITEM attributes")
        elif label.startswith("local_origin_"):
            coordinate = origins[int(label.removeprefix("local_origin_"))]
            origin = (coordinate, 64, -coordinate)
            _require(tuple(_integer(value, label + " origin", -30_000_000, 30_000_000)
                           for value in _rows(row["origin"], 3, label + " origin")) == origin,
                     label + " declared local origin differs")
            _require(tuple(_number(value, label + " translation")
                           for value in _rows(row["bufferTranslation"], 3, label + " translation"))
                     == tuple(-value for value in origin), label + " borrowed-buffer translation differs")
            row_position = (0, 0, 0)
        elif label == "actual_world":
            _require(row["nativeWorldState"] == "orthlib_coverage_probe:geometry_machine[variant=0]",
                     "lighting actual client world state differs")
            combined = _integer(row["worldCombinedLight"], "lighting actual world light", 0, 0xffffff)
            _require(combined & ~0xf000f0 == 0, "lighting actual world light has bits outside native input levels")
        colors, lights = _lighting_block(row, face, sprite, row_position, color, light,
                                         partial=failure is not None)
        if label in gray_rows:
            for word in colors:
                rgba = word & 0xffffffff
                _require(rgba >> 24 == 255 and (rgba & 255) == (rgba >> 8 & 255) == (rgba >> 16 & 255),
                         label + " native grayscale/alpha differs")
        if label.startswith("local_origin_"):
            expected_positions = ((0, 1, 0), (0, 1, 1), (1, 1, 1), (1, 1, 0))
            _require(all(tuple(_float_word(row["words"][vertex * 7 + axis]) for axis in range(3)) == point
                         for vertex, point in enumerate(expected_positions)),
                     label + " native local float conversion/order differs")
    fallback = indexed["emissive_disabled_fallback"]["words"]
    fullbright = indexed["emissive_enabled"]["words"]
    _require(all(first == second for index, (first, second) in enumerate(zip(fallback, fullbright)) if index % 7 != 6),
             "emissive fallback changes geometry, color or texture")
    for label in ("untinted_after_tinted", "fresh_owned_renderer_recovery"):
        _require(indexed[label]["words"] == fallback, label + " does not restore exact native untinted baseline")
    for index in range(8):
        words = indexed[f"local_origin_{index}"]["words"]
        _require(all(words[vertex * 7 + offset] == fallback[vertex * 7 + offset]
                     for vertex in range(4) for offset in (3, 4, 5, 6)), "local origin changes native nonposition data")
    flat, smooth = indexed["asymmetric_flat"]["words"], indexed["asymmetric_smooth"]["words"]
    _require(flat != smooth and len(set(smooth[3::7])) > 1,
             "asymmetric native AO output lacks the declared per-corner response")
    _require(indexed["automatic_unlit"]["words"] == smooth,
             "native AUTO unlit route differs from explicit smooth baseline")
    before = _integer(data["tintCallsBeforeA"], "tint calls before A", 0, 1_000_000)
    after_a = _integer(data["tintCallsAfterA"], "tint calls after A", 0, 1_000_000)
    after_b = _integer(data["tintCallsAfterB"], "tint calls after B", 0, 1_000_000)
    _require(after_a == before + 1 and after_b == after_a + 1,
             "native successful tint callbacks do not reconcile to one per quad")
    failed_calls = _integer(data["failureCallbackCount"], "failed native tint callbacks", 1, 1)
    reuse_calls = _integer(data["reusedUnexpectedTintCallbacks"], "reused renderer callback count", 0, 4)
    fresh_calls = _integer(data["freshUnexpectedTintCallbacks"], "fresh renderer callback count", 0, 0)
    observed = _integer(data["observedTintCalls"], "total native tint callbacks", 3, 7)
    _require(observed == after_b - before + failed_calls + reuse_calls + fresh_calls,
             "native tint callback aggregate differs from recorded draws")
    reuse = indexed["untinted_after_tint_failure"]
    recovery = indexed["fresh_owned_renderer_recovery"]
    _require(_integer(reuse["unexpectedTintCallbacks"], "reuse row callback count", 0, 4) == reuse_calls
             and _integer(recovery["unexpectedTintCallbacks"], "fresh row callback count", 0, 0) == fresh_calls,
             "native recovery callback counts disagree")
    clean = reuse["failure"] is None and reuse["words"] == fallback and reuse_calls == 0
    classification = "failed" if reuse["failure"] is not None else "clean" if clean else "residue"
    _require(data["immediateFailureFollowupClean"] is clean and data["reusedRendererClassification"] == classification,
             "native failed-renderer followup classification disagrees with raw observations")
    checks = _rows(data["checks"], len(LIGHTING_CHECK_IDS), "native lighting check inventory")
    for check, label in zip(checks, LIGHTING_CHECK_IDS):
        _fields(check, {"id", "passed", "detail"}, "native lighting assertion")
        _require(check["id"] == label and check["passed"] is True
                 and isinstance(check["detail"], str) and 0 < len(check["detail"]) <= 4096,
                 "native lighting assertion inventory/result differs")
    return {"cases": ["lighting:" + row["id"] for row in rows], "lightingRows": len(rows),
            "finiteViewLightingRows": len(rows) - 1, "actualWorldLightingRows": 1,
            "localOriginRows": len(origins), "observedTintCalls": observed,
            "reusedRendererClassification": classification, "failedRendererReuseAdmitted": False,
            "freshOwnedRendererRecovery": True, "chunkWorkerPublicationClaimed": False}
