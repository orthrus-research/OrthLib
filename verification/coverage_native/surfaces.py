"""Independent numeric and framebuffer reconciliation for the registered surfaces scene."""
from __future__ import annotations

import math
import struct
import hashlib
import itertools
import re
import json
import importlib.util
import sys
from pathlib import Path


_FACES = {
    "DOWN": (1, 0.0), "UP": (1, 1.0),
    "NORTH": (2, 0.0), "SOUTH": (2, 1.0),
    "WEST": (0, 0.0), "EAST": (0, 1.0),
}
FACADE_SIDES = ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST")
FACADE_VECTORS = {
    "full_front": ((0, 0, 0), (1, 0, 0), (1, 1, 0), (0, 1, 0)),
    "full_opposite": ((0, 0, 1), (1, 0, 1), (1, 1, 1), (0, 1, 1)),
    "full_wall": ((0, 0, 0), (0, 1, 0), (0, 1, 1), (0, 0, 1)),
    "inset_wall": ((.25, .125, .25), (.25, .875, .25), (.25, .875, .75), (.25, .125, .75)),
    "partial_plane": ((.25, .125, .5), (.75, .125, .5), (.75, .875, .5), (.25, .875, .5)),
    "sloped_affine": ((.25, .25, .3125), (.75, .25, .4375), (.75, .75, .4375), (.25, .75, .3125)),
    "sloped_threshold_nonplanar": ((.25, .25, 0), (.75, .25, .25), (.75, .75, .5), (.25, .75, .25)),
    "sloped_edge_nonplanar": ((0, .25, .25), (.5, .25, .375), (.75, .75, .4375), (.25, .75, .3125)),
}
_SOURCE_UV = ((.125, .25), (.75, .25), (.75, .875), (.125, .875))
_ARGB = (0x80000000, 0x40ff0000, 0xc000ff00, 0xff0000ff)
_LIGHT = (0, 0x00f00020, 0x002000f0, 0x00f000f0)
_NORMAL = (0x5a00007f, 0x5a007f00, 0x5a7f0000, 0x5a49b749)
_LAYOUT = {"stride_words": 8, "position_word": 0, "rgba_word": 3, "uv0_word": 4,
           "light_word": 6, "normal_padding_word": 7}


def _integer(value, label: str, minimum: int, maximum: int) -> int:
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(f"Surfaces {label} must be an integer in [{minimum},{maximum}]")
    return value


def _number(value, label: str, minimum: float = -4096, maximum: float = 4096) -> float:
    if type(value) not in (int, float) or not minimum <= value <= maximum or not math.isfinite(value):
        raise ValueError(f"Surfaces {label} must be finite and bounded")
    return float(value)


def _mapping(value, label: str) -> dict:
    if type(value) is not dict:
        raise ValueError("Surfaces " + label + " must be an object")
    return value


def _list(value, label: str, count: int) -> list:
    if type(value) is not list or len(value) != count:
        raise ValueError(f"Surfaces {label} must contain exactly {count} entries")
    return value


def _matrix(value, label: str, rows: int, columns: int) -> list[list[float]]:
    return [[_number(component, label) for component in _list(row, label, columns)]
            for row in _list(value, label, rows)]


def _near(actual, expected, label: str, tolerance: float = 2e-7) -> None:
    if type(expected) in (list, tuple):
        for found, wanted in zip(_list(actual, label, len(expected)), expected):
            _near(found, wanted, label, tolerance)
    elif abs(_number(actual, label) - expected) > tolerance:
        raise ValueError("Surfaces numeric oracle disagrees: " + label)


def _signed(value: int) -> int:
    return value if value < 2**31 else value - 2**32


def _point(side: str, value) -> list[float]:
    u, v, depth = value
    # Registered local U,V,inward-depth bases, independent from packed layout.
    return list({"DOWN": (u, depth, v), "UP": (v, 1 - depth, u),
                 "NORTH": (v, u, depth), "SOUTH": (u, v, 1 - depth),
                 "WEST": (depth, v, u), "EAST": (1 - depth, u, v)}[side])


def _plate(side: str) -> list[float]:
    axis, boundary = _FACES[side]
    limits = [0., 0., 0., 1., 1., 1.]
    limits[axis if boundary == 1 else axis + 3] = .875 if boundary == 1 else .125
    return limits


def _normal(points: list[list[float]]) -> list[float]:
    a = [points[1][axis] - points[0][axis] for axis in range(3)]
    b = [points[2][axis] - points[0][axis] for axis in range(3)]
    cross = [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
    length = math.sqrt(sum(value * value for value in cross))
    if not length > 0:
        raise ValueError("Surfaces registered geometry became degenerate")
    return [value / length for value in cross]


def _residual(points: list[list[float]]) -> float:
    normal = _normal(points)
    extent = max(abs(point[axis] - points[0][axis]) for point in points for axis in range(3))
    return sum(normal[axis] * (points[3][axis] - points[0][axis]) for axis in range(3)) / extent


def _facade_source(side: str, case: str, atlas: list[float]) -> list[int]:
    words = []
    for index, point in enumerate(FACADE_VECTORS[case]):
        color = _ARGB[index]
        packed = (color & 0xff00ff00) | ((color >> 16) & 255) | ((color & 255) << 16)
        words += [_float_word(value) for value in _point(side, point)]
        words += [_signed(packed), _float_word(_interpolate(atlas[0], atlas[1], _SOURCE_UV[index][0])),
                  _float_word(_interpolate(atlas[2], atlas[3], _SOURCE_UV[index][1])), _LIGHT[index], _NORMAL[index]]
    return words


def _f32(value: float) -> float:
    try:
        result = struct.unpack(">f", struct.pack(">f", value))[0]
    except (OverflowError, struct.error) as failure:
        raise ValueError("Surfaces value is not representable as float") from failure
    if not math.isfinite(result):
        raise ValueError("Surfaces value is not a finite float")
    return result


def _word_float(value, label: str) -> float:
    value = _integer(value, label, -(2**31), 2**31 - 1)
    result = struct.unpack(">f", struct.pack(">i", value))[0]
    if not math.isfinite(result):
        raise ValueError("Surfaces packed coordinate/UV is nonfinite: " + label)
    return result


def _float_word(value: float) -> int:
    return struct.unpack(">i", struct.pack(">f", _f32(value)))[0]


def _interpolate(minimum: float, maximum: float, coordinate: float) -> float:
    """Minecraft's selected native float arithmetic, including every rounding point.

    The native input is coordinate*16 as double, then cast to float by
    TextureAtlasSprite. Its float span/product/division/addition are separate.
    """
    span = _f32(_f32(maximum) - _f32(minimum))
    product = _f32(span * _f32(coordinate * 16.0))
    return _f32(_f32(minimum) + _f32(product / 16.0))


def _project_words(words: list[int], side: str, plate: list[float], sprite: list[float],
                   stride: int = 7, position: int = 0, uv: int = 4) -> tuple[list[int], bool]:
    """Expected consumer facade policy expressed from original native coordinates.

    All untouched packed attributes retain their source words. Depth projects
    toward the plate interval with a 1/512 residual. Intermediate tangent planes
    select their two texture axes and clear tint; qualified edge adjustments use
    the closed [1/256,255/256] interior. This is a fixture oracle, not a new API.
    """
    if side not in _FACES or type(words) is not list or type(plate) is not list or type(sprite) is not list:
        raise ValueError("Surfaces facade inputs have the wrong shape")
    _integer(stride, "stride", 7, 16)
    _integer(position, "position offset", 0, stride - 3)
    _integer(uv, "UV offset", 0, stride - 2)
    if set(range(position, position + 3)) & set(range(uv, uv + 2)):
        raise ValueError("Surfaces facade attributes overlap")
    if len(words) != 4 * stride or len(plate) != 6 or len(sprite) != 4:
        raise ValueError("Surfaces facade arrays have the wrong lengths")
    result = [_integer(word, "packed word", -(2**31), 2**31 - 1) for word in words]
    limits = [_number(value, "plate bound") for value in plate]
    if any(limits[axis] >= limits[axis + 3] for axis in range(3)):
        raise ValueError("Surfaces plate bounds are not ordered")
    atlas = [_number(value, "sprite bound", 0, 1) for value in sprite]
    if atlas[0] >= atlas[1] or atlas[2] >= atlas[3]:
        raise ValueError("Surfaces sprite bounds are not ordered")
    points = [[_word_float(words[index * stride + position + axis], "source position") for axis in range(3)]
              for index in range(4)]
    if any(abs(coordinate) > 4096 for point in points for coordinate in point):
        raise ValueError("Surfaces source position exceeds its bound")
    axis, front = _FACES[side]
    axis_values = {point[axis] for point in points}
    boundary_plane = axis_values == {front} or axis_values == {1 - front}
    tangent_planes = [candidate for candidate in range(3) if candidate != axis
                      and len({point[candidate] for point in points}) == 1]
    tangent = tangent_planes[0] if tangent_planes and not boundary_plane else None
    inset_edges = not boundary_plane and (len(axis_values) > 1 or tangent is not None and tangent < axis)
    for index, original in enumerate(points):
        point = original.copy()
        depth = original[axis]
        clamped = min(limits[axis + 3], max(limits[axis], depth))
        point[axis] = clamped + (depth - clamped) / 512.0
        if inset_edges and depth != front:
            for other in range(3):
                if other != axis:
                    point[other] = min(255 / 256, max(1 / 256, point[other]))
        for component in range(3):
            result[index * stride + position + component] = _float_word(point[component])
        if tangent is not None:
            texture_axes = {0: (1, 2), 1: (0, 2), 2: (0, 1)}[tangent]
            for component, coordinate_axis in enumerate(texture_axes):
                coordinate = min(1.0, max(0.0, point[coordinate_axis]))
                bounds = atlas[component * 2:component * 2 + 2]
                result[index * stride + uv + component] = _float_word(_interpolate(*bounds, coordinate))
    return result, tangent is not None


def _validate_facade_numeric(data: dict) -> dict:
    data = _mapping(data, "facade numeric artifact")
    if data.get("numeric_tolerance") != 2e-7 or data.get("native_layout") != _LAYOUT:
        raise ValueError("Surfaces facade numeric profile/layout changed")
    for value in data["native_layout"].values():
        _integer(value, "native layout", 0, 8)
    atlas = [_number(value, "source atlas bound", 0, 1)
             for value in _list(data.get("source_atlas_bounds"), "source atlas bounds", 4)]
    if not (atlas[0] < atlas[1] and atlas[2] < atlas[3]):
        raise ValueError("Surfaces facade atlas intervals collapsed")
    rows = _list(data.get("vectors"), "facade numeric vectors", 48)
    cases = [(side, case) for side in FACADE_SIDES for case in FACADE_VECTORS]
    for row, (side, case) in zip(rows, cases):
        row = _mapping(row, "facade vector")
        if (row.get("side"), row.get("case")) != (side, case):
            raise ValueError("Surfaces facade numeric inventory was omitted, reordered or duplicated")
        expected_source = _facade_source(side, case, atlas)
        if row.get("source_packed") != expected_source or row.get("source_after_packed") != expected_source:
            raise ValueError("Surfaces borrowed facade source changed or differs from registered inputs")
        for word in row["source_packed"] + row["source_after_packed"]:
            _integer(word, "facade source packed word", -(2**31), 2**31 - 1)
        if row.get("result_storage_distinct") is not True:
            raise ValueError("Surfaces facade result aliases borrowed storage")
        limits = _plate(side)
        for field, expected in (("plate_minimum", limits[:3]), ("plate_maximum", limits[3:])):
            point = _mapping(row.get(field), field)
            if set(point) != {"x", "y", "z"}:
                raise ValueError("Surfaces facade plate point fields changed")
            _near([point[axis] for axis in ("x", "y", "z")], expected, field, 0)
        projected, clear_tint = _project_words(expected_source, side, limits, atlas, 8)
        actual = _list(row.get("actual_packed"), "facade projected words", 32)
        for word in actual:
            _integer(word, "facade projected word", -(2**31), 2**31 - 1)
        if actual != projected:
            raise ValueError("Surfaces projected facade words disagree with independent arithmetic")
        expected_tint = -1 if clear_tint else 3
        diffuse = FACADE_SIDES.index(side) % 2 == 0
        if (row.get("source_tint") != 3 or row.get("actual_tint") != expected_tint
                or row.get("expected_tint") != expected_tint or row.get("source_face") != side
                or row.get("actual_face") != side or row.get("source_diffuse") is not diffuse
                or row.get("actual_diffuse") is not diffuse):
            raise ValueError("Surfaces facade metadata differs from the registered native policy")
        positions = [[_word_float(projected[vertex * 8 + axis], "projected position") for axis in range(3)]
                     for vertex in range(4)]
        coordinates = [[_word_float(projected[vertex * 8 + 4 + axis], "projected UV") for axis in range(2)]
                       for vertex in range(4)]
        _near(row.get("source_xyz"), [_point(side, point) for point in FACADE_VECTORS[case]], "source XYZ", 0)
        _near(row.get("expected_xyz"), positions, "expected XYZ")
        _near(row.get("actual_xyz"), positions, "actual XYZ", 0)
        _near(row.get("expected_uv"), coordinates, "expected UV")
        _near(row.get("actual_uv"), coordinates, "actual UV", 0)
        _near(row.get("expected_geometric_normal"), _normal(positions), "expected geometric normal", 1e-12)
        _near(row.get("actual_geometric_normal"), _normal(positions), "actual geometric normal", 1e-12)
        residual = _residual(positions)
        _near(row.get("relative_fourth_plane_residual"), residual, "plane residual", 1e-12)
        planar = not case.endswith("_nonplanar")
        if (row.get("mesh_quad_admitted") is not planar or row.get("expected_mesh_quad_admission") is not planar
                or (abs(residual) <= 1e-10) != planar):
            raise ValueError("Surfaces native/nonplanar geometry boundary was misreported")
        if (row.get("expected_argb") != [_signed(value) for value in _ARGB]
                or row.get("expected_packed_light") != list(_LIGHT)
                or row.get("expected_normal_and_padding_bytes") != list(_NORMAL)):
            raise ValueError("Surfaces native attribute fixture inputs changed")
    expected_uv1 = [[0, 0], [64 / 65535, 480 / 65535], [480 / 65535, 64 / 65535], [480 / 65535, 480 / 65535]]
    _near(data.get("native_light_consumer_uv1"), expected_uv1, "native UV1 light conversion", 1e-15)
    _validate_facade_tint(data.get("tint"), atlas)
    _validate_facade_collection(data.get("collection"), atlas)
    _validate_facade_view(data.get("view"))
    return {"numericVectors": 48, "sides": list(FACADE_SIDES), "nonplanarNativeOnlyVectors": 12,
            "packedWordComparisons": 48 * 32, "finalAoColorQualified": False, "productionFacadeApiQualified": False}


def _validate_facade_tint(value: dict, atlas: list[float]) -> None:
    value = _mapping(value, "facade tint")
    source = _facade_source("NORTH", "full_front", atlas)
    expected = source.copy()
    for index, argb in enumerate(_ARGB):
        channels = [((argb >> shift) & 255) * tint // 255 for shift, tint in ((16, 64), (8, 128), (0, 192))]
        expected[index * 8 + 3] = _signed((argb & 0xff000000) | channels[0] | channels[1] << 8 | channels[2] << 16)
    wall, _ = _project_words(_facade_source("NORTH", "full_wall", atlas), "NORTH", _plate("NORTH"), atlas, 8)
    if (value.get("lookup_argb") != 0x004080c0 or value.get("source_tint") != 3 or value.get("result_tint") != 3
            or value.get("source_packed") != source or value.get("source_after_packed") != source
            or value.get("result_packed") != expected or value.get("wall_tint") != -1
            or value.get("wall_source_packed") != wall or value.get("wall_result_packed") != wall):
        raise ValueError("Surfaces facade native tint changed alpha, metadata, input or untinted wall")
    for field in ("lookup_calls_after_tint", "lookup_calls_after_wall"):
        _integer(value.get(field), field, 1, 1)


def _validate_facade_collection(value: dict, atlas: list[float]) -> None:
    value = _mapping(value, "facade collection")
    if (value.get("initial_bucket_requests") != ["GENERAL", *FACADE_SIDES]
            or value.get("initial_tints") != list(range(7)) or value.get("refresh_tints") != [19]
            or value.get("initial_ao") is not True or value.get("refresh_ao") is not False
            or value.get("old_snapshot_retained_original_sprite") is not True
            or value.get("refreshed_sprite_is_replacement") is not True):
        raise ValueError("Surfaces facade native model bucket order or visual-input replacement differs")
    for field, expected in {"initial_quad_count": 7, "refresh_quad_count": 1,
                            "reentrant_rejections": 1, "excess_input_quads": 1025,
                            "excess_rejections": 1, "post_exception_recovery_quad_count": 7}.items():
        _integer(value.get(field), field, expected, expected)
    _near(value.get("old_sprite_bounds"), atlas, "old facade atlas", 0)
    replacement = [_number(bound, "replacement sprite", 0, 1)
                   for bound in _list(value.get("new_sprite_bounds"), "replacement bounds", 4)]
    _near(replacement, [atlas[0] + .125, atlas[1] + .125, atlas[2], atlas[3]], "replacement sprite shift", 1e-7)
    old = _float_word(_interpolate(atlas[0], atlas[1], .125))
    new = _float_word(_interpolate(replacement[0], replacement[1], .125))
    if value.get("old_uv_word") != old or value.get("new_uv_word") != new or new == old:
        raise ValueError("Surfaces facade refreshed UV words did not follow the new sprite")


def _validate_facade_view(value: dict) -> None:
    value = _mapping(value, "facade bounded view")
    base = [-9, 64, -7]
    if value.get("base") != base or value.get("post_exception_recovered_dirt") is not True:
        raise ValueError("Surfaces facade view base/recovery differs")
    def light(position):
        return ((position[1] & 15) << 20) | ((position[0] & 15) << 4)
    previous_calls = 0
    for row, side in zip(_list(value.get("light_rows"), "facade light rows", 6), FACADE_SIDES):
        row = _mapping(row, "facade light row")
        axis, boundary = _FACES[side]
        outward = base.copy(); outward[axis] += 1 if boundary else -1
        inward = base.copy(); inward[axis] -= 1 if boundary else -1
        if (row.get("side") != side or row.get("inward_request") != inward
                or row.get("inward_delegated") != base or row.get("outward_request") != outward
                or row.get("outward_delegated") != outward or row.get("inward_value") != light(base)
                or row.get("outward_value") != light(outward) or row.get("base_value") != light(base)):
            raise ValueError("Surfaces facade light direction/coordinates/values disagree")
        _integer(row.get("minimum_light"), "minimum light", 7, 7)
        before = _integer(row.get("outside_delegate_calls_before"), "outside delegate before", previous_calls + 4, previous_calls + 4)
        _integer(row.get("outside_delegate_calls_after"), "outside delegate after", before, before)
        previous_calls = before
    for field, expected in {"outside_rejections": 6, "budget_admitted_calls": 128,
                            "budget_rejections": 1, "reentrant_rejections": 1}.items():
        _integer(value.get(field), field, expected, expected)


_BOX_SIDES = ("WEST", "EAST", "DOWN", "UP", "NORTH", "SOUTH")
_BACKGROUND = bytes((31, 43, 59, 255))


def _words(value, count: int, label: str) -> list[int]:
    return [_integer(word, label, -(2**31), 2**31 - 1) for word in _list(value, label, count)]


def _sprite(value, label: str) -> list[float]:
    result = [_number(bound, label, 0, 1) for bound in _list(value, label, 4)]
    if not (result[0] < result[1] and result[2] < result[3]):
        raise ValueError("Surfaces sprite interval collapsed: " + label)
    return result


def _hash(value, label: str) -> str:
    if type(value) is not str or not re.fullmatch(r"[0-9a-f]{64}", value):
        raise ValueError("Surfaces invalid SHA-256: " + label)
    return value


def _image(images, path, width, height):
    image = images.get(path)
    if image is None or (image.width, image.height) != (width, height):
        raise ValueError("Surfaces missing or wrongly sized capture: " + path)
    return image


def _tile(image, x: int, y: int, size: int, row: dict, hash_key="pixel_sha256", minimum=0) -> int:
    if x < 0 or y < 0 or x + size > image.width or y + size > image.height:
        raise ValueError("Surfaces tile lies outside the captured image")
    raw = b"".join(image.rgba[((y + dy) * image.width + x) * 4:((y + dy) * image.width + x + size) * 4]
                   for dy in range(size))
    if hashlib.sha256(raw).hexdigest() != _hash(row.get(hash_key), hash_key):
        raise ValueError("Surfaces pixel receipt does not match its actual PNG tile")
    foreground = sum(raw[index:index + 4] != _BACKGROUND for index in range(0, len(raw), 4))
    if _integer(row.get("foreground"), "tile foreground", minimum, size * size) != foreground:
        raise ValueError("Surfaces foreground count differs from its actual PNG tile")
    return foreground


def _normal_for(side):
    axis, high = _FACES[side]
    result = [0, 0, 0]
    result[axis] = 1 if high else -1
    return result


def _face_points(bounds, side):
    """Unordered independent Cartesian corner oracle for an axis-aligned face."""
    axis, high = _FACES[side]
    plane = bounds[axis + (3 if high else 0)]
    tangent = [candidate for candidate in range(3) if candidate != axis]
    result = []
    for a, b in itertools.product((0, 3), repeat=2):
        point = [0., 0., 0.]
        point[axis] = plane
        point[tangent[0]] = bounds[tangent[0] + a]
        point[tangent[1]] = bounds[tangent[1] + b]
        result.append(point)
    return result


def _quad_geometry(words, points, normal, label: str, tolerance=1e-6):
    actual = [[_word_float(words[vertex * 7 + axis], label) for axis in range(3)] for vertex in range(4)]
    remaining = list(points)
    for point in actual:
        match = next((index for index, candidate in enumerate(remaining)
                      if all(abs(a - b) <= tolerance for a, b in zip(point, candidate))), None)
        if match is None:
            raise ValueError("Surfaces quad differs from its independently selected geometry: " + label)
        remaining.pop(match)
    _near(_normal(actual), normal, label + " winding", 1e-6)
    # A bow-tie can share corners and a first-triangle normal. All turns must agree.
    for offset in (1, 2, 3):
        _near(_normal(actual[offset:] + actual[:offset]), normal, label + " convex winding", 1e-6)
    return actual


def _item_quad(words, bounds, side, sprite, argb=-1, point_transform=None, uv_transform=None,
               expected_normal=None):
    words = _words(words, 28, "ITEM quad")
    points = _face_points(bounds, side)
    if point_transform:
        points = [point_transform(point) for point in points]
    normal = expected_normal or _normal_for(side)
    actual = _quad_geometry(words, points, normal, side)
    color = (argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16)
    normal_word = sum((component * 127 & 255) << (axis * 8) for axis, component in enumerate(normal))
    for vertex, point in enumerate(actual):
        base = vertex * 7
        original = uv_transform(point) if uv_transform else point
        axis = _FACES[side][0]
        u, v = (original[2] if axis == 0 else original[0]), (original[2] if axis == 1 else 1 - original[1])
        if side in ("NORTH", "EAST"):  # the source face's U runs as the game's does, left to right from outside
            u = 1 - u
        if (words[base + 3] != _signed(color) or words[base + 6] != normal_word
                or words[base + 4] != _float_word(_interpolate(*sprite[:2], u))
                or words[base + 5] != _float_word(_interpolate(*sprite[2:], v))):
            raise ValueError("Surfaces ITEM packed color, normal, padding or UV disagrees")
    return words


def _cover_inputs():
    for side, thickness, present, layer, admitted, holder, cover, paint in itertools.product(
            FACADE_SIDES, (0., 1 / 64, 1 / 16), (False, True),
            ("SOLID", "CUTOUT_MIPPED", "CUTOUT", "TRANSLUCENT"),
            (False, True), (False, True), (False, True), (0xff3a7cb1, 0xffb26319)):
        yield {"side": side, "thickness": thickness, "present": present, "layer": layer,
               "layerAdmitted": admitted, "holderBacks": holder, "coverBacks": cover, "plateArgb": _signed(paint)}


def _validate_covers(data, images):
    data = _mapping(data, "covers artifact")
    _integer(data.get("schema"), "cover schema", 1, 1)
    if (data.get("schema") != 1 or data.get("tile_size") != 64 or data.get("columns") != 24
            or data.get("rendered") != 576 or data.get("background_argb") != _signed(0xff1f2b3b)):
        raise ValueError("Surfaces cover capture profile changed")
    sprites = []
    for field, name in (("plate_sprite", "iron_block"), ("front_sprite", "stone")):
        entry = _mapping(data.get(field), field)
        if entry.get("name") != "minecraft:blocks/" + name:
            raise ValueError("Surfaces native cover sprite changed")
        sprites.append(_sprite([entry.get(key) for key in ("min_u", "max_u", "min_v", "max_v")], field))
    image = _image(images, "screenshots/surfaces-covers.png", 1536, 1536)
    cases, counts = [], [0, 0, 0, 0]
    for index, (row, expected) in enumerate(zip(_list(data.get("rows"), "cover policy rows", 2304), _cover_inputs())):
        row = _mapping(row, "cover policy row")
        source_id = "cover_case_" + str(index)
        if row.get("id") != source_id or row.get("input") != expected:
            raise ValueError("Surfaces cover policy matrix omitted, duplicated or reordered an input")
        for key in ("present", "layerAdmitted", "holderBacks", "coverBacks"):
            if type(row["input"].get(key)) is not bool:
                raise ValueError("Surfaces cover policy booleans must be explicit")
        side, thickness = expected["side"], expected["thickness"]
        _number(row["input"].get("thickness"), "cover thickness", 0, 1)
        axis, high = _FACES[side]
        bounds = [0., 0., 0., 1., 1., 1.]
        bounds[axis if high else axis + 3] = 1 - thickness if high else thickness
        collision = bounds if expected["present"] and thickness else None
        if row.get("collision") != collision:
            raise ValueError("Surfaces cover collision eligibility/extent disagrees")
        draw = expected["present"] and expected["layerAdmitted"]
        plates, fronts = (6 if draw and thickness else 0), int(draw)
        backs = int(draw and not thickness and expected["holderBacks"] and expected["coverBacks"])
        for field, count in (("expected_plate_quads", plates), ("expected_front_quads", fronts), ("expected_back_quads", backs)):
            _integer(row.get(field), field, count, count)
        counts = [a + b for a, b in zip(counts, (plates, fronts, backs, int(collision is not None)))]
        quads = _list(row.get("native_quads"), "cover native quads", plates + fronts + backs)
        _integer(row.get("vertices"), "cover emitted vertices", len(quads) * 4, len(quads) * 4)
        if not draw:
            if row.get("render_case") is not None or row.get("tile") != -1:
                raise ValueError("Surfaces absent cover was counted as rendered")
            continue
        for qindex, quad in enumerate(quads):
            quad = _mapping(quad, "cover quad")
            role = "plate" if qindex < plates else "front" if qindex == plates else "back"
            face = _BOX_SIDES[qindex] if role == "plate" else side
            transform = inverse = None
            normal = _normal_for(face)
            if role == "front":
                def transform(point, axis=axis, high=high):
                    result = point.copy(); result[axis] += .001 if high else -.001
                    return result
            elif role == "back":
                nx, ny, nz = _normal_for(side)
                def transform(point, axis=axis, nx=nx, ny=ny, nz=nz):
                    x, y, z = point
                    return [x, 1 + ny - y, 1 - z] if axis == 1 else [1 + nx - x, y, 1 + nz - z]
                inverse = transform
                normal = [-component for component in normal]
            expected_face = _BOX_SIDES[qindex] if role == "plate" else (
                FACADE_SIDES[FACADE_SIDES.index(side) ^ 1] if role == "back" else side)
            if quad.get("role") != role or quad.get("face") != expected_face:
                raise ValueError("Surfaces cover quad role/face ordering changed")
            _item_quad(quad.get("words"), bounds if role == "plate" else [0, 0, 0, 1, 1, 1], face,
                       sprites[0 if role == "plate" else 1], expected["plateArgb"] if role == "plate" else -1,
                       transform, inverse, normal)
        tile = len(cases)
        _integer(row.get("tile"), "cover tile", tile, tile)
        if row.get("render_case") != "cover_" + source_id or row.get("tile") != tile or row.get("request_rejection") != "REQUEST_CHANGED":
            raise ValueError("Surfaces cover rendered case, tile or stale request rejection changed")
        if row.get("capture_state_restored") is not True:
            raise ValueError("Surfaces cover capture leaked native state or owned resources")
        _tile(image, tile % 24 * 64, tile // 24 * 64, 64, row, minimum=101)
        lights = row.get("native_light_words")
        if type(lights) is not list or not 1 <= len(lights) <= 32:
            raise ValueError("Surfaces native cover light inventory is empty or unbounded")
        for light in lights:
            _light_word(light)
        if lights != sorted(set(lights)):
            raise ValueError("Surfaces native cover lights must be unique and sorted")
        cases.append(row["render_case"])
    if counts != [2304, 576, 48, 768] or len(cases) != 576:
        raise ValueError("Surfaces full cover matrix totals disagree")
    _validate_cover_exit(data.get("exception_exit"))
    return {"cases": cases, "policyInputs": 2304, "plates": counts[0], "fronts": counts[1], "backs": counts[2],
            "collisions": counts[3], "frontSprite": sprites[1]}


def _light_word(word):
    _integer(word, "native packed light", 0, 0x00f000f0)
    if (word & 0xffff) > 240 or (word >> 16) > 240:
        raise ValueError("Surfaces native packed light lies outside the native lightmap")


_FACADE_FRAMING_SCOPE = (
    "Only face-on inset_wall views fit their projected X/Y bounds independently with one-eighth margins; "
    "diagnostic magnification, not native world appearance. Edge-on views and all other models retain unit-block framing."
)


def _facade_framing(projected, view, variant):
    """Derive the diagnostic camera from the pinned expected quad, never its receipt.

    Cardinal modelview transforms retain the block centre at (.5,.5,.5).
    Only a face-on inset wall uses independent X/Y scaling. The native geometry
    and atlas UVs remain unchanged; this is explicitly a diagnostic view.
    """
    points = []
    for vertex in range(4):
        x, y, z = (_word_float(projected[vertex * 8 + axis], "expected facade camera position") - .5 for axis in range(3))
        points.append({"DOWN": (x, z), "UP": (x, -z), "NORTH": (-x, y),
                       "SOUTH": (x, y), "WEST": (z, y), "EAST": (-z, y)}[view])
    extent = [min(point[0] for point in points), max(point[0] for point in points),
              min(point[1] for point in points), max(point[1] for point in points)]
    width, height = extent[1] - extent[0], extent[3] - extent[2]
    if variant == "inset_wall" and width > 0 and height > 0:
        return "inset_wall_fit_xy", [extent[0] - width / 8, extent[1] + width / 8,
                                    extent[2] - height / 8, extent[3] + height / 8], extent
    return "unit_block", [-.7, .7, -.7, .7], extent


def _facade_inset_pixels(image, tile, foreground, policy, frustum, extent, case):
    if policy == "unit_block":
        if extent[0] != extent[1] and extent[2] != extent[3]:
            raise ValueError("Surfaces face-on inset wall retained the old subpixel camera")
        if foreground != 0:
            raise ValueError("Surfaces edge-on inset wall produced a nonempty raster: " + case)
        return
    left, right, bottom, top = frustum
    # A pixel is sampled at its centre. PNG rows run downward, so Y uses the
    # top frustum edge. These fitted extents are far from half-pixel ties.
    x0 = math.ceil((extent[0] - left) / (right - left) * 64 - .5)
    x1 = math.floor((extent[1] - left) / (right - left) * 64 - .5)
    y0 = math.ceil((top - extent[3]) / (top - bottom) * 64 - .5)
    y1 = math.floor((top - extent[2]) / (top - bottom) * 64 - .5)
    if not 0 <= x0 <= x1 < 64 or not 0 <= y0 <= y1 < 64:
        raise ValueError("Surfaces diagnostic facade projection exceeds its registered tile")
    expected_bounds = [x0, y0, x1, y1]
    expected_count = (x1 - x0 + 1) * (y1 - y0 + 1)
    actual_bounds = [64, 64, -1, -1]
    tile_x, tile_y = tile % 18 * 64, tile // 18 * 64
    for y in range(64):
        start = ((tile_y + y) * image.width + tile_x) * 4
        raw = image.rgba[start:start + 64 * 4]
        for x in range(64):
            if raw[x * 4:x * 4 + 4] != _BACKGROUND:
                actual_bounds[0] = min(actual_bounds[0], x)
                actual_bounds[1] = min(actual_bounds[1], y)
                actual_bounds[2] = max(actual_bounds[2], x)
                actual_bounds[3] = max(actual_bounds[3], y)
    # Exact count plus exact bounds also rejects holes and extra foreground.
    # This is an opaque axis-aligned rectangle; it is not an arbitrary mesh
    # coverage heuristic or a relaxed per-model visibility threshold.
    if foreground != expected_count or actual_bounds != expected_bounds:
        raise ValueError(f"Surfaces magnified inset wall raster disagrees with projection: {case}; "
                         f"count/bounds {foreground}/{actual_bounds}, expected {expected_count}/{expected_bounds}")


def _validate_facade_native(data, images, sprite):
    data = _mapping(data, "native facades artifact")
    _integer(data.get("schema"), "native facade schema", 1, 1)
    if (data.get("schema") != 1 or data.get("tile_size") != 64 or data.get("columns") != 18
            or data.get("background_argb") != _signed(0xff1f2b3b) or data.get("forge_light_pipeline_enabled") is not True):
        raise ValueError("Surfaces native facade capture profile changed")
    if data.get("framing_scope") != _FACADE_FRAMING_SCOPE:
        raise ValueError("Surfaces facade diagnostic framing scope changed")
    image = _image(images, "screenshots/surfaces-facades.png", 1152, 2304)
    rows = _list(data.get("rows"), "native facade cases", 648)
    cases, model_pixels = [], {}
    for side, variant, smooth, view in itertools.product(FACADE_SIDES, (*FACADE_VECTORS, "tinted_front"), (False, True), FACADE_SIDES):
        row = _mapping(rows[len(cases)], "native facade row")
        _integer(row.get("tile"), "native facade tile", len(cases), len(cases))
        model = side.lower() + "_" + variant
        case = "facade_" + model + ("_smooth_" if smooth else "_flat_") + view.lower()
        if (row.get("id") != case or row.get("model") != model or row.get("smooth") is not smooth
                or row.get("view") != view or row.get("tile") != len(cases) or row.get("vertices") != 4):
            raise ValueError("Surfaces native facade inventory omitted, duplicated or reordered a lighting/view case")
        _integer(row.get("view_reads"), "bounded native facade view reads", 1, 128)
        if row.get("capture_state_restored") is not True:
            raise ValueError("Surfaces facade capture leaked native state or owned resources")
        source = _facade_source(side, "full_front" if variant == "tinted_front" else variant, sprite)
        projected, _ = _project_words(source, side, _plate(side), sprite, 8)
        policy, frustum, extent = _facade_framing(projected, view, variant)
        if row.get("framing_policy") != policy:
            raise ValueError("Surfaces native facade camera policy differs from its registered diagnostic view")
        _near(row.get("frustum"), frustum, "native facade diagnostic frustum", 0)
        _near(row.get("projected_extent"), extent, "native facade projected extent", 0)
        actual = _words(row.get("block_words"), 28, "native facade BLOCK words")
        for vertex in range(4):
            for axis in range(3):
                _near(_word_float(actual[vertex * 7 + axis], "native facade position"),
                      _word_float(projected[vertex * 8 + axis], "projected facade position"), "native facade position", 2e-7)
            if actual[vertex * 7 + 4:vertex * 7 + 6] != projected[vertex * 8 + 4:vertex * 8 + 6]:
                raise ValueError("Surfaces native facade UV differs from independently projected attributes")
            # Native lighting owns final RGB and secondary UV. The fixture proves it
            # emitted each path; final AO colour remains explicitly unqualified here.
            if actual[vertex * 7 + 3] >> 24 & 255 != 255:
                raise ValueError("Surfaces native facade unexpectedly lost opaque alpha")
            _light_word(actual[vertex * 7 + 6])
        tile = len(cases)
        pixels = _tile(image, tile % 18 * 64, tile // 18 * 64, 64, row)
        if variant == "inset_wall":
            _facade_inset_pixels(image, tile, pixels, policy, frustum, extent, case)
        model_pixels[model] = model_pixels.get(model, 0) + pixels
        cases.append(case)
    if len(model_pixels) != 54 or min(model_pixels.values()) <= 50:
        raise ValueError("Surfaces native facade model lacks visible framebuffer evidence")
    for index, (row, (model, foreground)) in enumerate(zip(
            _list(data.get("model_diagnostics"), "native facade per-model diagnostics", 54), model_pixels.items())):
        row = _mapping(row, "native facade model diagnostic")
        if set(row) != {"model", "first_tile", "tiles", "foreground", "visible", "emission_valid", "state_restored", "emission_failure_cases"}:
            raise ValueError("Surfaces native facade diagnostic field inventory differs")
        _integer(row.get("first_tile"), "facade diagnostic first tile", index * 12, index * 12)
        _integer(row.get("tiles"), "facade diagnostic tile count", 12, 12)
        _integer(row.get("foreground"), "facade diagnostic foreground", foreground, foreground)
        if (row.get("model") != model or row.get("visible") is not True or row.get("emission_valid") is not True
                or row.get("state_restored") is not True or row.get("emission_failure_cases") != []):
            raise ValueError("Surfaces per-model facade diagnostics disagree with validated native rows")
    for field in ("emission_valid", "visibility_valid", "state_restored"):
        if data.get(field) is not True:
            raise ValueError("Surfaces native facade aggregate diagnostic disagrees: " + field)
    return {"cases": cases, "models": 54, "lightingPaths": ["flat", "smooth"], "views": 6,
            "diagnosticMagnifiedViews": 24, "edgeOnInsetViews": 48, "diagnosticFramingWorldAppearanceQualified": False,
            "finalAoColorQualified": False}


def _int_point(value, label):
    return [_integer(component, label, -30_000_000, 30_000_000) for component in _list(value, label, 3)]


def _validate_transparency(data, images):
    data = _mapping(data, "transparency artifact")
    if data.get("schema") != "orthlib.coverage.transparency/1":
        raise ValueError("Surfaces transparency schema changed")
    owner = _integer(data.get("ownerThread"), "transparency owner", 1, 2**63 - 1)
    origin = _int_point(data.get("chunkOrigin"), "chunk origin")
    block = _int_point(data.get("blockPosition"), "transparent block position")
    if origin != [64, 0, 0] or block != [72, 9, 8]:
        raise ValueError("Surfaces transparency block/native chunk differs from the registered world scene")
    before = _integer(data.get("generationBeforeReload"), "atlas before reload", 1, 15)
    after = _integer(data.get("generationAfterReload"), "atlas after reload", before + 1, before + 1)
    life = _mapping(data.get("lifecycle"), "transparency lifecycle")
    worker_ids, buffer_ids, plan_ids = set(), set(), set()
    for worker in _list(life.get("workers"), "owned workers", 2):
        worker = _mapping(worker, "owned worker")
        worker_id = _integer(worker.get("id"), "owned worker id", 1, 2**63 - 1)
        name = worker.get("name")
        if (worker_id == owner or worker_id in worker_ids or worker.get("aliveAfterClose") is not False
                or type(name) is not str or not re.fullmatch(r"Chunk Batcher \d+", name)):
            raise ValueError("Surfaces owned native worker inventory or shutdown disagrees")
        worker_ids.add(worker_id)
    for buffer in _list(life.get("buffers"), "owned native layer VBOs", 4):
        buffer = _mapping(buffer, "owned VBO")
        buffer_id = _integer(buffer.get("id"), "owned VBO id", 1, 2**31 - 1)
        if buffer_id in buffer_ids or buffer.get("aliveAfterClose") is not False:
            raise ValueError("Surfaces owned native VBO was duplicated or left alive")
        buffer_ids.add(buffer_id)
    for field in ("workersStopped", "buffersDeleted", "retired", "worldAbsentAtPlanRetirement", "atlasRetained"):
        if life.get(field) is not True:
            raise ValueError("Surfaces transparency lifecycle did not finish: " + field)
    _integer(life.get("retirementIncarnation"), "retirement incarnation", 2, 2)
    _integer(life.get("stalePublications"), "stale native publications", 0, 0)
    for field in ("plansCreated", "plansClosed"):
        _integer(life.get(field), field, after * 3, after * 3)
    atlas = _integer(life.get("atlasTextureBeforeClose"), "borrowed atlas", 1, 2**31 - 1)
    _integer(life.get("atlasTextureAfterClose"), "retained atlas", atlas, atlas)
    for plan, (generation, kind) in zip(_list(life.get("plans"), "retained plan generations", after * 3),
            itertools.product(range(1, after + 1), ("SOLID", "CUTOUT", "TRANSLUCENT"))):
        plan = _mapping(plan, "retained native plan")
        identity = _integer(plan.get("identity"), "native plan identity", 1, 2**31 - 1)
        if (plan.get("generation") != generation or plan.get("kind") != kind or identity in plan_ids
                or plan.get("usableBeforeClose") is not True or plan.get("usableAfterClose") is not False):
            raise ValueError("Surfaces retained native plan generation did not retire exactly once")
        plan_ids.add(identity)
    attempts = _list(data.get("attempts"), "native transparency task attempts", 6)
    world_identity, compiled = None, []
    for request, attempt in enumerate(attempts, 1):
        attempt = _mapping(attempt, "native task")
        rebuild, published, held = request != 2, request in (1, 2, 4, 6), request in (3, 5)
        generation = after if request == 6 else before
        identity = _integer(attempt.get("worldIdentity"), "native task world identity", 1, 2**31 - 1)
        if world_identity is None:
            world_identity = identity
        expected = {"request": request, "kind": "REBUILD_CHUNK" if rebuild else "RESORT_TRANSPARENCY",
                    "worldIdentity": world_identity, "worldIncarnation": 1, "atlasGeneration": generation,
                    "captureThread": owner, "publicationThread": owner if published else 0,
                    "publicationRequest": request if published else 0,
                    "publicationGeneration": generation if published else 0,
                    "publicationIncarnation": int(published), "publicationWorldMatches": published,
                    "held": held, "cpuComplete": True, "returned": True, "published": published,
                    "cacheCaptured": rebuild, "cacheCaptureThread": owner if rebuild else 0,
                    "cacheMinimum": [component - 1 for component in origin] if rebuild else None,
                    "cacheMaximum": [component + 16 for component in origin] if rebuild else None,
                    "cachePadding": int(rebuild), "reusedCompiledState": not rebuild, "nativeTaskStatus": "DONE"}
        for field, wanted in expected.items():
            actual = attempt.get(field)
            if actual != wanted or type(wanted) in (bool, int) and type(actual) is not type(wanted):
                raise ValueError("Surfaces native task admission/publication mismatch: " + field)
        worker = _integer(attempt.get("workerThread"), "task worker id", 1, 2**63 - 1)
        if worker not in worker_ids:
            raise ValueError("Surfaces task did not execute on an owned native worker")
        camera = [_f32(component) for component in _matrix([attempt.get("camera")], "native task camera", 1, 3)[0]]
        _near(camera, [block[0] + .5, block[1] + .5, block[2] + (-4 if request == 1 else 5)], "registered native task camera", .04)
        compiled.append(_integer(attempt.get("compiledIdentity"), "compiled native identity", 1, 2**31 - 1))
    if compiled[0] != compiled[1] or len(set(compiled)) != 5 or data.get("publications") != [1, 2, 4, 6]:
        raise ValueError("Surfaces resort did not reuse native compiled state or stale tasks published")
    if data.get("worldCapture") != "screenshots/surfaces-transparency_world.png":
        raise ValueError("Surfaces native transparency world capture is absent")
    _image(images, data["worldCapture"], 960, 540)
    cases, orders = [], []
    for frame, name, request in zip(_list(data.get("frames"), "native transparency frames", 3), ("north", "south", "reload"), (1, 2, 6)):
        frame = _mapping(frame, "native transparency frame")
        generation = after if name == "reload" else before
        _integer(frame.get("request"), "native frame request", request, request)
        _integer(frame.get("generation"), "native frame generation", generation, generation)
        _int_point(frame.get("chunkOrigin"), "frame chunk origin")
        _int_point(frame.get("blockPosition"), "frame block position")
        if (frame.get("id") != name or frame.get("request") != request or frame.get("generation") != generation
                or frame.get("chunkOrigin") != origin or frame.get("blockPosition") != block
                or frame.get("vertexCount") != 32 or frame.get("cpuGpuEqual") is not True):
            raise ValueError("Surfaces native transparency frame inventory/identity differs")
        raw_camera = _matrix([frame.get("camera")], "frame camera", 1, 3)[0]
        if frame.get("camera") != attempts[request - 1].get("camera"):
            raise ValueError("Surfaces frame camera differs from its actual worker task")
        camera = [_f32(component) for component in raw_camera]
        wanted_camera = [block[0] + .5, block[1] + .5, block[2] + (-4 if name == "north" else 5)]
        _near(camera, wanted_camera, "native transparency view", .04)
        cpu, gpu = _words(frame.get("cpuWords"), 224, "CPU translucent words"), _words(frame.get("gpuWords"), 224, "GPU translucent words")
        if cpu != gpu:
            raise ValueError("Surfaces uploaded native VBO differs from CPU sorted data")
        candidates = [(side, [.1, .1, .25, .9, .9, .4], 0x800000ff) for side in _BOX_SIDES]
        candidates += [(side, [0, 0, .65, 1, 1, .651], 0x80ff0000) for side in ("NORTH", "SOUTH")]
        centroids, distances, colors, order = [], [], [], []
        for q in range(8):
            quad = cpu[q * 28:(q + 1) * 28]
            color = quad[3]
            actual_points = [[_word_float(quad[v * 7 + axis], "chunk-local translucent position") for axis in range(3)] for v in range(4)]
            match = None
            for index, (side, bounds, argb) in enumerate(candidates):
                if color != _signed(argb):
                    continue
                expected = [[_f32(_f32(point[axis]) + block[axis] - origin[axis]) for axis in range(3)]
                            for point in _face_points(bounds, side)]
                try:
                    _quad_geometry(quad, expected, _normal_for(side), "sorted transparency quad", 2e-6)
                except ValueError:
                    continue
                match = index
                break
            if match is None:
                raise ValueError("Surfaces sorted native buffer omitted, duplicated or changed a translucent face")
            side, bounds, argb = candidates.pop(match)
            order.append((side, tuple(bounds), argb))
            for v in range(4):
                if quad[v * 7 + 3] != color:
                    raise ValueError("Surfaces translucent native material varies inside a quad")
                for axis in (4, 5):
                    _number(_word_float(quad[v * 7 + axis], "translucent UV"), "translucent UV", 0, 1)
                _light_word(quad[v * 7 + 6])
            centroid = [sum(point[axis] for point in actual_points) / 4 for axis in range(3)]
            distance = sum((centroid[axis] + origin[axis] - camera[axis]) ** 2 for axis in range(3))
            centroids.append(centroid); distances.append(distance)
            colors.append([(color >> shift) & 255 for shift in (0, 8, 16, 24)])
        _near(frame.get("quadCentroids"), centroids, "native quad centroids", 1e-12)
        _near(frame.get("quadDistanceSquared"), distances, "native camera distances", 1e-10)
        if frame.get("rgbaByQuad") != colors or any(b > a + .0001 for a, b in zip(distances, distances[1:])):
            raise ValueError("Surfaces native translucent order is not far-to-near or color report differs")
        for field in ("framebufferDeleted", "framebufferDepthDeleted", "stateRestored"):
            if frame.get(field) is not True:
                raise ValueError("Surfaces transparency capture leaked state or owned framebuffer")
        for field in ("framebufferId", "framebufferTextureId", "framebufferDepthId"):
            _integer(frame.get(field), field, 1, 2**31 - 1)
        _integer(frame.get("glError"), "transparency GL error", 0, 0)
        capture = "screenshots/surfaces-transparency_" + name + ".png"
        if frame.get("capture") != capture or frame.get("coordinateConvention") != "top-left PNG pixels":
            raise ValueError("Surfaces transparency PNG identity/coordinate convention changed")
        image = _image(images, capture, 192, 192)
        coordinates = {"center": [96, 96], "cutout": [166 if name == "north" else 26, 96], "outside": [4, 4]}
        if frame.get("sampleCoordinates") != coordinates:
            raise ValueError("Surfaces transparency samples moved away from the registered oracle")
        pixels = _mapping(frame.get("pixels"), "native transparency pixels")
        # Source-over compositing over opaque green with 128/255 alpha. One
        # outward red cube face and one blue plate face survive native culling.
        a = 128 / 255
        back, front = ((0, 0, 255), (255, 0, 0)) if name == "north" else ((255, 0, 0), (0, 0, 255))
        center = [round(front[c] * a + (back[c] * a + (255 if c == 1 else 0) * (1 - a)) * (1 - a)) for c in range(3)] + [255]
        expected_pixels = {"center": (center, 2), "cutout": ([255, 255, 0, 255], 1), "outside": ([16, 32, 48, 255], 1)}
        if set(pixels) != set(coordinates):
            raise ValueError("Surfaces transparency pixel sample inventory changed")
        for key, coordinate in coordinates.items():
            actual = list(image.pixel(*coordinate))
            reported = [_integer(channel, "pixel channel", 0, 255) for channel in _list(pixels.get(key), "RGBA sample", 4)]
            expected, tolerance = expected_pixels[key]
            if actual != reported or any(abs(c - wanted) > tolerance for c, wanted in zip(actual, expected)):
                raise ValueError("Surfaces native composition PNG does not match the independent color oracle")
        cases.append("transparency_" + name); orders.append(order)
    if orders[0] == orders[1] or orders[1] != orders[2]:
        raise ValueError("Surfaces transparency opposite view/reload ordering disagrees")
    return {"cases": cases, "nativeTasks": 6, "nativePublications": 4, "rejectedStaleTasks": 2,
            "ownedWorkers": 2, "ownedVbos": 4, "plansRetired": after * 3, "clientThreadId": owner,
            "worldIdentity": world_identity, "nativeDepthAttachmentsReportedDeleted": 3, "itemPathQualified": False}


_DAMAGE_BOUNDS = {
    "machine": [[.125, .125, .125, .875, .625, .875], [.25, .625, .25, .75, .875, .75]],
    "cover": [[0, 0, 0, 1, 1, 1 / 16]],
    "pipe": [[.3125, .3125, .3125, .6875, .6875, .6875], [.3125, .3125, 0, .6875, .6875, .3125],
             [.6875, .3125, .3125, 1, .6875, .6875]],
}
_DAMAGE_EXCLUDED = {
    "machine": [[.4375, .875, .4375, .5625, 1.1875, .5625]], "cover": [],
    "pipe": [[0, .3125, .3125, .3125, .6875, .6875], [.3125, 0, .3125, .6875, .3125, .6875],
             [.3125, .6875, .3125, .6875, 1, .6875], [.3125, .3125, .6875, .6875, .6875, 1]],
}


def _validate_damage(data, images):
    data = _mapping(data, "damage artifact")
    _integer(data.get("schema"), "damage schema", 1, 1)
    if (data.get("schema") != 1 or data.get("scope") != "isolated_native_damage_collision_matrix"
            or data.get("tile_size") != 96 or data.get("complete") is not True):
        raise ValueError("Surfaces damage schema/scope/completion differs")
    for geometry, (kind, bounds) in zip(_list(data.get("geometry"), "damage geometry selections", 3), _DAMAGE_BOUNDS.items()):
        geometry = _mapping(geometry, "damage geometry")
        visual = bounds + _DAMAGE_EXCLUDED[kind]
        if (geometry.get("kind") != kind or geometry.get("collision_bounds") != bounds
                or geometry.get("visual_bounds") != visual or geometry.get("collision_quads") != len(bounds) * 6
                or geometry.get("visual_quads") != len(visual) * 6
                or geometry.get("actual_connections") != (36 if kind == "pipe" else 0)
                or geometry.get("visual_connections") != (63 if kind == "pipe" else 0)):
            raise ValueError("Surfaces damage selected visual-only geometry or changed collision extents")
    stage_words = {}
    source_by_kind, sprite_by_stage = {}, {}
    for row, (kind, stage) in zip(_list(data.get("stages"), "damage numeric stages", 30), itertools.product(_DAMAGE_BOUNDS, range(10))):
        row = _mapping(row, "damage stage")
        _integer(row.get("stage"), "damage numeric stage", stage, stage)
        if (row.get("kind") != kind or row.get("stage") != stage or row.get("stride") != 7
                or row.get("destroy_name") != "minecraft:blocks/destroy_stage_" + str(stage)):
            raise ValueError("Surfaces damage stage inventory, native sprite or storage identity changed")
        source_sprite = _sprite(row.get("source_sprite"), "damage source sprite")
        target_sprite = _sprite(row.get("destroy_sprite"), "native destroy sprite")
        if stage in sprite_by_stage and target_sprite != sprite_by_stage[stage]:
            raise ValueError("Surfaces same native destroy stage has different sprite intervals")
        sprite_by_stage[stage] = target_sprite
        count = len(_DAMAGE_BOUNDS[kind]) * 6
        if any(value is not True for value in _list(row.get("result_storage_distinct"), "distinct native damage storage", count)):
            raise ValueError("Surfaces native damage result aliases a borrowed source quad")
        source = _list(row.get("source_packed"), "selected damage source quads", count)
        output = _list(row.get("damage_packed"), "projected damage quads", count)
        after = _list(row.get("source_after_packed"), "borrowed damage source after projection", count)
        if source != after or kind in source_by_kind and source_by_kind[kind] != source:
            raise ValueError("Surfaces borrowed damage source changed during native retexturing")
        source_by_kind[kind] = source
        for q, (bounds, side) in enumerate(itertools.product(_DAMAGE_BOUNDS[kind], _BOX_SIDES)):
            original = _item_quad(source[q], bounds, side, source_sprite)
            projected = _words(output[q], 28, "destroy-stage ITEM quad")
            _words(after[q], 28, "borrowed source after retexturing")
            for vertex in range(4):
                base = vertex * 7
                if original[base:base + 4] != projected[base:base + 4] or original[base + 6] != projected[base + 6]:
                    raise ValueError("Surfaces native destroy projection modified non-UV attributes")
                for component in range(2):
                    old_min, old_max = [_f32(bound) for bound in source_sprite[component * 2:component * 2 + 2]]
                    new_min, new_max = [_f32(bound) for bound in target_sprite[component * 2:component * 2 + 2]]
                    old = _word_float(original[base + 4 + component], "source damage UV")
                    expected = new_min + (old - old_min) / (old_max - old_min) * (new_max - new_min)
                    _near(_word_float(projected[base + 4 + component], "projected damage UV"), expected, "native destroy UV projection", 2e-6)
        stage_words[kind, stage] = output
    if len({tuple(bounds) for bounds in sprite_by_stage.values()}) != 10:
        raise ValueError("Surfaces ten destroy stages reused one sprite interval")
    cases, native_callbacks, preceding_native_frame = [], 0, 0
    for row, (kind, view, stage) in zip(_list(data.get("cases"), "native damage cases", 180),
            itertools.product(_DAMAGE_BOUNDS, FACADE_SIDES, range(10))):
        row = _mapping(row, "native damage case")
        _integer(row.get("stage"), "native damage stage", stage, stage)
        case = f"damage_{kind}_{view.lower()}_stage_{stage}"
        kind_index, view_index = list(_DAMAGE_BOUNDS).index(kind), FACADE_SIDES.index(view)
        position = [-18 + kind_index * 6, 12, -12]
        if (row.get("id") != case or row.get("kind") != kind or row.get("view") != view
                or row.get("stage") != stage or row.get("position") != position
                or row.get("sheet_x") != view_index * 96 or row.get("sheet_y") != stage * 96):
            raise ValueError("Surfaces native damage matrix omitted, duplicated or reordered a stage/view")
        direction = _normal_for(view)
        _near(row.get("client_eye"), [position[axis] + .5 + direction[axis] * 5 for axis in range(3)], "native damage camera", .04)
        rotation = [dict(NORTH=0, SOUTH=180, WEST=-90, EAST=90, UP=0, DOWN=0)[view],
                    90 if view == "UP" else -90 if view == "DOWN" else 0]
        found_rotation = _matrix([row.get("client_rotation")], "native damage camera rotation", 1, 2)[0]
        if abs((found_rotation[0] - rotation[0] + 180) % 360 - 180) > .1 or abs(found_rotation[1] - rotation[1]) > .1:
            raise ValueError("Surfaces damage camera did not face its registered view")
        native_callbacks += _integer(row.get("callbacks"), "actual native TESR callbacks", 1, 100_000)
        armed = _integer(row.get("armed_frame"), "armed damage frame", preceding_native_frame, 1_000_000)
        preceding_native_frame = _integer(row.get("native_frame"), "actual native damage frame", armed + 1, 1_000_000)
        if row.get("native_state_restored") is not True or row.get("capture_state_restored") is not True:
            raise ValueError("Surfaces damage callback/capture failed scoped native cleanup")
        vertices = len(_DAMAGE_BOUNDS[kind]) * 24
        for prefix in ("callback", "capture"):
            _integer(row.get(prefix + "_vertices"), prefix + " damage vertices", vertices, vertices)
            words = _words(row.get(prefix + "_packed"), vertices * 7, prefix + " native damage BLOCK words")
            digest = hashlib.sha256(struct.pack("<" + "i" * len(words), *words)).hexdigest()
            if _hash(row.get(prefix + "_packed_sha256"), prefix + " packed hash") != digest:
                raise ValueError("Surfaces native damage packed SHA does not bind its raw BLOCK words")
            for q, expected in enumerate(stage_words[kind, stage]):
                for vertex in range(4):
                    actual_base, expected_base = q * 28 + vertex * 7, vertex * 7
                    for component in (0, 1, 2, 4, 5):
                        _near(_word_float(words[actual_base + component], "native damage attribute"),
                              _word_float(expected[expected_base + component], "stage damage attribute"), "native damage geometry/UV", 2e-6)
                    if (words[actual_base + 3] >> 24) & 255 != 255:
                        raise ValueError("Surfaces native damage unexpectedly lost opaque vertex alpha")
                    _light_word(words[actual_base + 6])
        image = _image(images, "screenshots/surfaces-damage_" + kind + ".png", 576, 960)
        _tile(image, view_index * 96, stage * 96, 96, row, "tile_sha256", 1)
        cases.append(case)
    _integer(data.get("native_callbacks"), "total native damage callbacks", native_callbacks, 10_000_000)
    generations = _integer(data.get("generations"), "damage atlas generations", 1, 16)
    for field in ("plans_created", "plans_retired"):
        _integer(data.get(field), field, generations * 6, generations * 6)
    for field in ("borrowed_atlas_texture_at_start", "borrowed_atlas_texture_at_teardown"):
        _integer(data.get(field), field, 1, 2**31 - 1)
    if data.get("borrowed_atlas_alive") is not True:
        raise ValueError("Surfaces damage retirement deleted the borrowed native atlas")
    if _hash(data.get("ordinary_before"), "ordinary before damage") != _hash(data.get("ordinary_after"), "ordinary after damage"):
        raise ValueError("Surfaces damage changed the next unrelated native draw")
    exit_data = _mapping(data.get("exit"), "native damage exception exit")
    for field in ("empty_mesh_rejected", "invalid_stage_rejected", "throw_observed", "state_restored"):
        if exit_data.get(field) is not True:
            raise ValueError("Surfaces damage admission/exception boundary failed: " + field)
    for field in ("empty_native_vertices", "buffer_vertices_after"):
        _integer(exit_data.get(field), field, 0, 0)
    _image(images, "screenshots/surfaces-damage_world.png", 960, 540)
    return {"cases": cases, "stageModels": 30, "geometryKinds": 3, "stagesPerKind": 10,
            "viewsPerKind": 6, "minimumNativeCallbacks": native_callbacks, "plansRetired": generations * 6}


_STATE_INTS = (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979, 32969, 32968, 32971, 32970,
               2932, 2885, 3009, 2900, 3333, 3317)
_STATE_ENABLES = (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)
_EXTRA_INTS = (34964, 34965, 34017, 2993)
_EXTRA_ENABLES = (32884, 32885, 32886, 32887, 32889, 32823)


def _state_snapshot(value, extra=False):
    value = _mapping(value, "native state snapshot")
    ints = {("integer:" if extra else "") + str(key) for key in (_EXTRA_INTS if extra else _STATE_INTS)}
    bools = {"enabled:" + str(key) for key in (_EXTRA_ENABLES if extra else _STATE_ENABLES)}
    if extra:
        bools.update(("textureArray:33984", "textureArray:33985"))
        numbers, arrays = {"polygonFactor", "polygonUnits"}, {}
    else:
        ints.update(("texture:33984", "texture:33985"))
        bools.update(("textureEnabled:33984", "textureEnabled:33985", "depthWrite"))
        numbers = {"clearDepth", "alphaReference", "lightmapX", "lightmapY"}
        arrays = {"viewport": 4, "color": 4, "clearColor": 4, "colorMask": 4, "projection": 16, "modelView": 16}
    if set(value) != ints | bools | numbers | set(arrays):
        raise ValueError("Surfaces native state snapshot omitted or added a tracked field")
    for key in ints:
        _integer(value[key], key, -(2**31), 2**31 - 1)
    for key in bools:
        if type(value[key]) is not bool:
            raise ValueError("Surfaces native state enable must be boolean")
    for key in numbers:
        _number(value[key], key, -1e12, 1e12)
    for key, size in arrays.items():
        if type(value[key]) is not str or len(value[key]) > 1024:
            raise ValueError("Surfaces native state array is malformed")
        try:
            decoded = json.loads(value[key])
        except (ValueError, TypeError) as error:
            raise ValueError("Surfaces native state array is malformed") from error
        for component in _list(decoded, key, size):
            if key == "colorMask":
                if type(component) is not bool:
                    raise ValueError("Surfaces color mask is malformed")
            else:
                _number(component, key, -1e12, 1e12)


def _validate_cover_exit(value):
    value = _mapping(value, "cover native exception exit")
    if (value.get("observed") is not True or value.get("restored") is not True
            or value.get("layer_before") not in ("null", "SOLID", "CUTOUT_MIPPED", "CUTOUT", "TRANSLUCENT")
            or value.get("layer_after") != value.get("layer_before")):
        raise ValueError("Surfaces native cover exception/layer cleanup failed")
    for prefix, extra in (("state", False), ("extra", True)):
        before, after = value.get(prefix + "_before"), value.get(prefix + "_after")
        _state_snapshot(before, extra); _state_snapshot(after, extra)
        if before != after:
            raise ValueError("Surfaces native cover exception changed a tracked GL/client-array state")


def _validate_surface_world(data, images):
    data = _mapping(data, "native surface world artifact")
    _integer(data.get("schema"), "surface world schema", 1, 1)
    if data.get("schema") != 1 or data.get("complete") is not True or data.get("atlas_after_retirement_alive") is not True:
        raise ValueError("Surfaces native world did not complete and retain its borrowed atlas")
    observations = []
    for field in ("world_dispatch", "final_models"):
        row = _mapping(data.get(field), "native surface world " + field)
        variants, threads, workers = [_mapping(row.get(key), "native model " + key) for key in ("variants", "native_threads", "workers")]
        if set(variants) != {str(value) for value in range(14)} or not 1 <= len(threads) <= 256 or not set(workers).issubset(threads):
            raise ValueError("Surfaces ordinary native world omitted model variants or native dispatcher threads")
        for count in variants.values():
            _integer(count, "native variant callback count", 1, 100_000_000)
        for name, count in threads.items():
            if type(name) is not str or not 1 <= len(name) <= 256:
                raise ValueError("Surfaces native dispatcher thread name is malformed")
            _integer(count, "native thread callback count", 1, 100_000_000)
        for name, count in workers.items():
            _integer(count, "off-thread native callback count", 1, threads[name])
        generation = _integer(row.get("generations"), "surface model generations", 1, 16)
        by_generation = _mapping(row.get("generation_variants"), "native model generation variants")
        if not 14 <= len(by_generation) <= 16 * 14:
            raise ValueError("Surfaces native generation callback inventory is incomplete or unbounded")
        for key, count in by_generation.items():
            if type(key) is not str or not re.fullmatch(r"([1-9]|1[0-6]):([0-9]|1[0-3])", key) or int(key.split(":")[0]) > generation:
                raise ValueError("Surfaces native callback generation/variant is outside the registered domain")
            _integer(count, "native generation variant callbacks", 1, 100_000_000)
        if not {f"{generation}:{variant}" for variant in range(14)}.issubset(by_generation):
            raise ValueError("Surfaces actual current native generation omitted a model variant")
        # These independently sampled ConcurrentHashMap counters are not an
        # atomic cross-map snapshot. Do not invent equal-total guarantees.
        observations.append(row)
    first, last = observations
    if last["generations"] != first["generations"] + 1 or any(last["variants"][key] < first["variants"][key] for key in first["variants"]):
        raise ValueError("Surfaces native atlas reload/model counter progression disagrees")
    for field in ("plans_created", "plans_retired"):
        _integer(data.get(field), field, last["generations"] * 12, last["generations"] * 12)
    for suffix, field in (("before", "ordinary_before"), ("after", "ordinary_after")):
        image = _image(images, "screenshots/surfaces-unrelated_" + suffix + ".png", 96, 96)
        if hashlib.sha256(image.rgba).hexdigest() != _hash(data.get(field), field):
            raise ValueError("Surfaces unrelated native draw hash differs from its actual PNG")
    if data["ordinary_before"] != data["ordinary_after"]:
        raise ValueError("Surfaces native work changed the next unrelated draw")
    _image(images, "screenshots/surfaces-world_samples.png", 960, 540)
    return {"nativeModelVariants": 14, "modelGenerations": last["generations"],
            "plansRetired": last["generations"] * 12, "forcedWorkerDispatchQualified": False}


def _validate_cover_collision(data):
    data = _mapping(data, "cover collision artifact")
    _integer(data.get("schema"), "cover collision schema", 1, 1)
    epsilon = 1e-5
    if (data.get("schema") != 1 or data.get("epsilon") != epsilon
            or data.get("source_sha256") != "0942fc3d118a0f7eb210a9bf881468cdd8fcc09621b0a6e7677937e03a197d7c"):
        raise ValueError("Surfaces cover collision tolerance/source policy changed")
    first = [-4., 7., -3., -3., 8., -2.]
    samples = (("touching", 0), ("half_epsilon", epsilon / 2), ("epsilon", epsilon), ("twice_epsilon", epsilon * 2))
    for row, (side, (label, depth)) in zip(_list(data.get("rows"), "cover collision boundary rows", 24), itertools.product(FACADE_SIDES, samples)):
        row = _mapping(row, "collision boundary row")
        axis, high = _FACES[side]
        second = first.copy()
        if high:
            second[axis] = second[axis + 3] - depth
            second[axis + 3] = second[axis] + 1
        else:
            second[axis + 3] = second[axis] + depth
            second[axis] = second[axis + 3] - 1
        # Recompute the consumer's six comparisons independently of both its
        # supplied expected flag and native strict intersection result.
        overlap = all(first[a + 3] - epsilon > second[a] and second[a + 3] - epsilon > first[a] for a in range(3))
        strict = all(first[a + 3] > second[a] and second[a + 3] > first[a] for a in range(3))
        if (row.get("id") != "cover_collision_" + side.lower() + "_" + label
                or row.get("face") != side or row.get("depth") != depth or row.get("epsilon") != epsilon
                or row.get("first") != first or row.get("second") != second
                or row.get("expected") is not overlap or row.get("actual") is not overlap
                or row.get("reverse") is not overlap or row.get("native_strict") is not strict
                or overlap != (label == "twice_epsilon") or strict != (depth > 0)):
            raise ValueError("Surfaces cover collision boundary disagrees with the explicit owner tolerance")
    for row, (thickness, count) in zip(_list(data.get("gates"), "cover collision gates", 6), itertools.product((-.125, 0., .0625), (0, 1))):
        expected = thickness > 0 and count == 1
        row = _mapping(row, "cover collision gate")
        _integer(row.get("supplied_count"), "supplied collision boxes", count, count)
        _number(row.get("thickness"), "collision gate thickness", -.125, .0625)
        if (row.get("thickness") != thickness or row.get("supplied_count") != count
                or row.get("expected") is not expected or row.get("actual") is not expected):
            raise ValueError("Surfaces owner collision thickness/supplied-box gate differs")
    return {"boundaryRows": 24, "admissionGates": 6, "epsilon": epsilon, "genericAabbParityQualified": False}


def _validate_facade_reload(data, images):
    data = _mapping(data, "facade native reload artifact")
    _integer(data.get("schema"), "facade reload schema", 1, 1)
    if (data.get("schema") != 1 or data.get("identity_policy") != "Sequential IDs from IdentityHashMap; object reference identity, not identityHashCode"):
        raise ValueError("Surfaces facade native reload schema/identity policy changed")
    for field in ("generation_changed", "model_reference_changed", "sprite_references_changed", "borrowed_source_unchanged", "same_rgba"):
        if data.get(field) is not True:
            raise ValueError("Surfaces facade native reload failed: " + field)
    rows, cases, identities = [], [], set()
    for moment in ("before", "after"):
        row = _mapping(data.get(moment), "facade reload " + moment)
        case = "facade_reload_" + moment
        if (row.get("source_quad_count") != 6 or row.get("vertices") != 24 or row.get("capture") != case
                or row.get("size") != 96 or row.get("view") != "NORTH" or row.get("position") != [0, 9, 0]
                or row.get("background_argb") != _signed(0xff1f2b3b) or row.get("restored") is not True):
            raise ValueError("Surfaces facade reload lost its six-face model or native capture identity")
        generation = _integer(row.get("generation"), "facade reload generation", 1, 16)
        model_id = _integer(row.get("model_identity"), "facade model reference identity", 1, 64)
        sprite_id = _integer(row.get("particle_identity"), "facade particle reference identity", 1, 64)
        if model_id == sprite_id or model_id in identities or sprite_id in identities:
            raise ValueError("Surfaces actual facade reload retained an old model/sprite reference")
        identities.update((model_id, sprite_id))
        native = _words(row.get("native_emitted_words"), 168, "facade reload native BLOCK words")
        for q, (quad, side) in enumerate(zip(_list(row.get("source_quads"), "facade reload source quads", 6), FACADE_SIDES)):
            quad = _mapping(quad, "borrowed facade reload quad")
            quad_id = _integer(quad.get("quad_identity"), "facade quad reference identity", 1, 64)
            if (quad.get("face") != side or quad.get("tint") != -1 or quad.get("diffuse") is not True
                    or quad.get("sprite_name") != "minecraft:blocks/stone" or quad.get("stride_words") != 8
                    or quad.get("sprite_identity") != sprite_id or quad_id in identities):
                raise ValueError("Surfaces native facade reload source metadata/references disagree")
            identities.add(quad_id)
            sprite = _sprite(quad.get("atlas_bounds"), "facade reload sprite")
            source = _facade_source(side, "full_front", sprite)
            normal_word = sum((component * 127 & 255) << (axis * 8) for axis, component in enumerate(_normal_for(side)))
            for vertex in range(4):
                source[vertex * 8 + 3] = -1
                source[vertex * 8 + 6] = 0x00f000f0
                source[vertex * 8 + 7] = normal_word
            expected, _ = _project_words(source, "NORTH", _plate("NORTH"), sprite, 8)
            if _words(quad.get("words"), 32, "borrowed facade reload words") != expected:
                raise ValueError("Surfaces reloaded native facade differs from independent projection")
            for vertex in range(4):
                base, original = q * 28 + vertex * 7, vertex * 8
                for component in (0, 1, 2, 4, 5):
                    _near(_word_float(native[base + component], "facade reload native attribute"),
                          _word_float(expected[original + component], "facade reload source attribute"), "facade reload emission", 2e-7)
                if native[base + 3] >> 24 & 255 != 255:
                    raise ValueError("Surfaces reloaded facade lost vertex alpha")
                _light_word(native[base + 6])
        image = _image(images, "screenshots/surfaces-" + case + ".png", 96, 96)
        _tile(image, 0, 0, 96, row, minimum=101)
        rows.append(row); cases.append(case)
    if (rows[1]["generation"] != rows[0]["generation"] + 1 or rows[0]["pixel_sha256"] != rows[1]["pixel_sha256"]
            or data.get("old_source_after_reload") != [quad["words"] for quad in rows[0]["source_quads"]]):
        raise ValueError("Surfaces facade resource reload mutated borrowed input or changed native appearance")
    return {"cases": cases, "generationBefore": rows[0]["generation"], "generationAfter": rows[1]["generation"],
            "borrowedQuadsUnchanged": 6}


BASE_CASE_IDS = tuple(
    ["cover_cover_case_" + str(index) for index, row in enumerate(_cover_inputs()) if row["present"] and row["layerAdmitted"]]
    + ["facade_" + side.lower() + "_" + variant + ("_smooth_" if smooth else "_flat_") + view.lower()
       for side, variant, smooth, view in itertools.product(FACADE_SIDES, (*FACADE_VECTORS, "tinted_front"), (False, True), FACADE_SIDES)]
    + [f"damage_{kind}_{view.lower()}_stage_{stage}" for kind, view, stage in itertools.product(_DAMAGE_BOUNDS, FACADE_SIDES, range(10))]
    + ["transparency_" + side for side in ("north", "south", "reload")]
    + ["facade_reload_before", "facade_reload_after"])
BASE_CAPTURES = {
    "screenshots/surfaces-covers.png": [1536, 1536],
    "screenshots/surfaces-facades.png": [1152, 2304],
    **{"screenshots/surfaces-damage_" + kind + ".png": [576, 960] for kind in _DAMAGE_BOUNDS},
    "screenshots/surfaces-damage_world.png": [960, 540],
    **{"screenshots/surfaces-transparency_" + side + ".png": [192, 192] for side in ("north", "south", "reload")},
    "screenshots/surfaces-transparency_world.png": [960, 540],
    "screenshots/surfaces-world_samples.png": [960, 540],
    **{"screenshots/surfaces-unrelated_" + moment + ".png": [96, 96] for moment in ("before", "after")},
    **{"screenshots/surfaces-facade_reload_" + moment + ".png": [96, 96] for moment in ("before", "after")},
}
BASE_ARTIFACTS = tuple("data/surfaces-" + name + ".json" for name in
    ("covers_native", "facades_numeric", "facades_native", "damage", "transparency", "surface_world", "facades_reload", "cover_collision"))
BASE_CHECK_IDS = tuple("coverage_surfaces_" + local for local in (
    "cover_native_inventory", "cover_native_packing", "cover_native_extents", "cover_native_colors",
    "cover_native_emission", "cover_request_admission", "cover_layer_state_restored", "cover_exception_exit",
    "facade_projection_vectors", "facade_packed_attribute_preservation", "facade_source_immutable",
    "facade_planarity_boundary", "facade_tint_resolution", "facade_general_and_face_quads",
    "facade_visual_inputs_no_cache", "facade_model_callback_bounds", "facade_bounded_view",
    "facade_light_view_six_axes", "facade_view_reentrant_callback", "facade_native_inventory",
    "facade_native_emission", "facade_native_state_restored", "facade_native_pipeline",
    "damage_collision_selection", "damage_stage_projection", "damage_source_immutable", "damage_exception_exit",
    "damage_native_dispatch", "damage_native_vertices", "damage_negative_world_views", "damage_state_restored",
    "damage_next_unrelated_draw", "damage_plans_retired", "damage_atlas_borrowed",
    "transparency_world_worker", "transparency_resort_worker", "transparency_sorted_north", "transparency_sorted_south",
    "transparency_sort_reversed", "transparency_gpu_matches_cpu", "transparency_fractional_alpha",
    "transparency_pixels_north", "transparency_pixels_south", "transparency_pixels_reload", "transparency_layer_composition",
    "transparency_supersession", "transparency_reload", "transparency_state_restored", "transparency_workers_closed",
    "transparency_vbos_deleted", "transparency_plans_retired", "transparency_atlas_borrowed",
    "surface_world_dispatch", "surface_next_unrelated_draw", "surface_plans_retired", "surface_atlas_borrowed",
    "facade_native_reload", "cover_collision_tolerance"))
_HELPERS = {}


def _helper(name):
    if name not in _HELPERS:
        path = Path(__file__).with_name(name + ".py")
        spec = importlib.util.spec_from_file_location("orthlib_coverage_surfaces_" + name, path)
        if spec is None or spec.loader is None:
            raise ValueError("Surfaces helper is unavailable: " + name)
        module = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = module
        spec.loader.exec_module(module)
        _HELPERS[name] = module
    return _HELPERS[name]


def metadata() -> dict:
    """Frozen profile inventories; artifacts/images follow actual Java emission order."""
    coverextra, dispatch = _helper("coverextra"), _helper("tile_dispatch")
    shapes = {**BASE_CAPTURES, **coverextra.CAPTURES, **dispatch.CAPTURES, "screenshots/main-menu.png": [960, 540]}
    images = ["screenshots/surfaces-unrelated_before.png", "screenshots/surfaces-covers.png"]
    images += ["screenshots/surfaces-cover_composition_" + kind + "_" + side.lower() + ".png"
               for side in FACADE_SIDES for kind in ("adjacency", "digital", "fluid_base")]
    images += ["screenshots/surfaces-facades.png", "screenshots/surfaces-facade_reload_before.png",
               "screenshots/surfaces-world_samples.png", *dispatch.CAPTURES,
               "screenshots/surfaces-damage_world.png"]
    images += ["screenshots/surfaces-damage_" + kind + ".png" for kind in _DAMAGE_BOUNDS]
    images += ["screenshots/surfaces-transparency_" + name + ".png" for name in ("north", "south", "reload", "world")]
    images += ["screenshots/surfaces-facade_reload_after.png", "screenshots/surfaces-unrelated_after.png", "screenshots/main-menu.png"]
    artifacts = ["data/surfaces-" + name + ".json" for name in (
        "covers_native", "cover_collision", "cover_composition_native", "facades_numeric", "facades_native",
        "facades_reload", "damage", "transparency", "tile_dispatch", "surface_world")]
    checks = [*BASE_CHECK_IDS, *("coverage_surfaces_" + name for name in coverextra.CHECKS), *dispatch.CHECK_IDS]
    cases = [*BASE_CASE_IDS, *coverextra.CASE_IDS, *dispatch.CASE_IDS]
    if set(images) != set(shapes) or len(set(images)) != len(images):
        raise ValueError("Surfaces frozen chronological screenshot domain disagrees with its helper profiles")
    prefix = "dev.orthlib.verification.coverage.surfaces."
    classes = [prefix + name for name in (
        "SurfacesScenario", "SurfaceModels", "SurfaceCapture", "CoverNativeChecks", "CoverCollisionChecks", "FacadeNativeChecks",
        "facade.FacadeChecks", "facade.NativeFacadeProjection", "facade.NativeFacadeModel", "facade.BoundedFacadeView", "facade.FacadeReload",
        "damage.DamageScene", "damage.DamageModels", "transparency.TransparentScene", "transparency.TransparentModels",
        "transparency.SortedRenderChunk", "transparency.NativeTransparencyImage", "coverextra.CoverCompositionChecks",
        "dispatch.TileDispatchScene", "dispatch.TileDispatchModels", "dispatch.TileDispatchPixels")]
    classes += ["dev.orthlib.verification.r3.CoverCases", "dev.orthlib.client.mesh.MeshPlan", "dev.orthlib.client.mesh.MeshCapture",
                "net.minecraft.client.renderer.BlockModelRenderer", "net.minecraft.client.renderer.chunk.RenderChunk",
                "net.minecraft.client.renderer.chunk.ChunkRenderWorker", "net.minecraft.client.renderer.VboRenderList",
                "net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher", "net.minecraftforge.client.model.animation.FastTESR"]
    return {"cases": cases, "checks": checks, "screenshots": images, "captureShapes": shapes,
            "artifacts": artifacts, "requiredClasses": classes, "matrixGroups": ["R3-04", "R3-05", "R3-09", "R3-10", "R3-11", "R3-12"],
            "scope": "Finite installed native cover/facade, selected-collision damage, ordinary/FastTESR composition and sorted native chunk scenes. "
                     "Selected inset face-on diagnostic tiles use registered magnification; native world views remain separate. "
                     "Cleanup is reconciled from native scope checks, including explicit framebuffer/color/depth deletion queries. "
                     "No full R3, owner migration, production facade API, donor appearance or final AO-color qualification."}


def validate(profile: dict, scenario: dict, artifacts: dict, images: dict) -> dict:
    """Reconcile only this registered finite native scene; no owner migration claim."""
    profile, scenario = _mapping(profile, "profile"), _mapping(scenario, "scenario observations")
    artifacts, images = _mapping(artifacts, "artifacts"), _mapping(images, "images")
    # Surface observations live in bounded JSON artifacts, with independent PNG
    # payloads. An unexpected parallel observation domain must be registered first.
    if scenario:
        raise ValueError("Surfaces unexpected scenario observation domain")
    helpers = [_helper(name) for name in ("coverextra", "tile_dispatch")]
    frozen = metadata()
    declared_cases, declared_data, declared_images = frozen["cases"], frozen["artifacts"], frozen["captureShapes"]
    if (profile.get("cases") != declared_cases or len(set(declared_cases)) != len(declared_cases)
            or profile.get("artifacts") != declared_data or set(artifacts) != set(declared_data)
            or profile.get("screenshots") != frozen["screenshots"] or profile.get("captureShapes") != declared_images
            or type(profile.get("checks")) is not list or any(type(value) is not str for value in profile["checks"])
            or not set(frozen["checks"]).issubset(profile["checks"])):
        raise ValueError("Surfaces profile truncated or changed its preregistered finite case/artifact/capture inventory")
    numeric = _validate_facade_numeric(artifacts[BASE_ARTIFACTS[1]])
    covers = _validate_covers(artifacts[BASE_ARTIFACTS[0]], images)
    facades = _validate_facade_native(artifacts[BASE_ARTIFACTS[2]], images, covers.pop("frontSprite"))
    damage = _validate_damage(artifacts[BASE_ARTIFACTS[3]], images)
    transparency = _validate_transparency(artifacts[BASE_ARTIFACTS[4]], images)
    world = _validate_surface_world(artifacts[BASE_ARTIFACTS[5]], images)
    reload = _validate_facade_reload(artifacts[BASE_ARTIFACTS[6]], images)
    collision = _validate_cover_collision(artifacts[BASE_ARTIFACTS[7]])
    if (reload["generationAfter"] != world["modelGenerations"]
            or reload["generationBefore"] != artifacts[BASE_ARTIFACTS[4]]["generationBeforeReload"]
            or reload["generationAfter"] != artifacts[BASE_ARTIFACTS[4]]["generationAfterReload"]
            or reload["generationAfter"] != artifacts[BASE_ARTIFACTS[3]]["generations"]):
        raise ValueError("Surfaces model/native task reload generations disagree across independent artifacts")
    extras = [helper.validate(artifacts[helper.DATA_PATH], images) for helper in helpers]
    if (extras[1].get("clientThreadId") != transparency["clientThreadId"]
            or extras[1].get("worldIdentity") != transparency["worldIdentity"]
            or extras[1].get("capturedPlanGeneration") != reload["generationBefore"]
            or extras[1].get("retiredPlanGenerations") != reload["generationAfter"]):
        raise ValueError("Surfaces native tile/chunk owner threads, world identities or captured/retired generations disagree")
    summaries = [covers, facades, damage, transparency, reload, *extras]
    cases = [case for summary in summaries for case in summary.pop("cases")]
    if cases != declared_cases:
        raise ValueError("Surfaces validated native case inventory differs from the complete registered domain")
    return {"cases": cases, "clientThreadId": transparency["clientThreadId"], "covers": covers, "facadeNumeric": numeric, "facades": facades, "damage": damage,
            "transparency": transparency, "world": world, "facadeReload": reload, "coverCollision": collision,
            "coverComposition": extras[0], "tileDispatch": extras[1],
            "fullR3Qualified": False, "ownerMigrationQualified": False, "productionFacadeApiQualified": False}
