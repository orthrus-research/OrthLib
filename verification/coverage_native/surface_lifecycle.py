"""Independent C09/C10/C12 native depth, concrete state and reload oracles.

The scene is a bounded consumer fixture. Its evidence does not promote a donor
adapter, arbitrary inherited GL state, or stale admission across a generation.
"""
from __future__ import annotations

import hashlib
import json
import math
import re
import struct


def _require(condition, label):
    if not condition:
        raise ValueError("Surface lifecycle: " + label)


def _object(value, label, fields=None):
    _require(type(value) is dict, label + " must be an object")
    if fields is not None:
        _require(set(value) == set(fields), label + " field inventory differs")
    return value


def _rows(value, count, label):
    _require(type(value) is list and len(value) == count, label + " row count differs")
    return value


def _integer(value, label, low=0, high=2**63 - 1):
    _require(type(value) is int and low <= value <= high, label + " must be a bounded integer")
    return value


def _number(value, label, low=-4096, high=4096):
    # Bound before float conversion so an arbitrarily large JSON integer fails
    # with ValueError, rather than escaping through math.isfinite overflow.
    _require(type(value) in (int, float) and low <= value <= high and math.isfinite(value),
             label + " must be a finite bounded number")
    return float(value)


def _same(actual, expected, label):
    try:
        a = json.dumps(actual, sort_keys=True, allow_nan=False, separators=(",", ":"))
        b = json.dumps(expected, sort_keys=True, allow_nan=False, separators=(",", ":"))
    except (TypeError, ValueError, OverflowError, RecursionError) as error:
        raise ValueError("Surface lifecycle: invalid finite JSON observation") from error
    _require(a == b, label + " differs")


def _words(value, count, label):
    return [_integer(word, label, -(2**31), 2**31 - 1) for word in _rows(value, count, label)]


def _float(word):
    word = _integer(word, "packed native float word", -(2**31), 2**31 - 1)
    value = struct.unpack("<f", struct.pack("<i", word))[0]
    _require(math.isfinite(value), "nonfinite packed native float")
    return value


def _f32(value):
    try:
        result = struct.unpack("<f", struct.pack("<f", value))[0]
    except (OverflowError, struct.error) as error:
        raise ValueError("Surface lifecycle: value is not representable as float") from error
    _require(math.isfinite(result), "value is not a finite native float")
    return result


def _words_hash(words):
    return hashlib.sha256(struct.pack("<" + "i" * len(words), *words)).hexdigest()


def _digest(value, label):
    _require(type(value) is str and re.fullmatch(r"[0-9a-f]{64}", value) is not None,
             label + " must be a lowercase SHA-256")
    return value


def _rgba(argb):
    _integer(argb, "ARGB", -(2**31), 2**32 - 1)
    return (argb >> 16 & 255, argb >> 8 & 255, argb & 255, argb >> 24 & 255)


def _color_word(argb):
    red, green, blue, alpha = _rgba(argb)
    value = red | green << 8 | blue << 16 | alpha << 24
    return value - 2**32 if value >= 2**31 else value


def _image(images, path, width, height):
    image = images.get(path)
    _require(image is not None and image.width == width and image.height == height
             and type(image.rgba) is bytes and len(image.rgba) == width * height * 4,
             "capture dimensions/storage differ: " + path)
    return image


def _pixel(image, x, y):
    _integer(x, "pixel X", 0, image.width - 1)
    _integer(y, "pixel Y", 0, image.height - 1)
    offset = (y * image.width + x) * 4
    return tuple(image.rgba[offset:offset + 4])


def _region(image, rectangle, expected, label, tolerance=1):
    x, y, width, height = _rows(rectangle, 4, label + " rectangle")
    for component in (x, y, width, height):
        _integer(component, label + " rectangle component", 0, max(image.width, image.height))
    _require(width > 0 and height > 0 and x + width <= image.width and y + height <= image.height,
             label + " region is outside capture")
    for py in range(y, y + height):
        for px in range(x, x + width):
            observed = _pixel(image, px, py)
            _require(all(abs(observed[channel] - expected[channel]) <= (0 if channel == 3 else tolerance)
                         for channel in range(4)), label + " independently expected pixel differs")


_DEPTH_SIZE = 128
_BACKGROUND = (31, 43, 59, 255)
_DEPTH_COLORS = {"base": 0xffcc3030, "frame": 0xff3060dc, "border": 0xffffd030, "cap": 0xff30d070}
_DEPTH_RECTANGLES = {
    "base": ((0, 0, 1, 1, .6),),
    "frame": ((0, 0, .125, 1, .4), (.875, 0, 1, 1, .4),
              (.125, 0, .875, .125, .4), (.125, .875, .875, 1, .4)),
    "border": ((.375, 0, .625, 1, .2),),
    "cap": ((.025, .375, .75, .625, .05),),
}
_COVER_RECTANGLES = {0: (.125, .125, .875, .875, -.02), 2: (.25, .2, .75, .8, -.04)}
_COVER_COLORS = {0: 0xffa050d0, 2: 0xff30b8c8}
_WHITE_SPRITE = "orthlib_coverage_probe:blocks/surface_lifecycle_white"
_DEPTH_PATCHES = (
    ("base", .25, .25), ("frame", .0625, .25), ("border", .5, .25),
    ("cap_over_border", .5, .5), ("cap_over_frame", .0625, .5),
    ("border_over_frame", .5, .0625), ("outside", -.05, .5),
)


def _depth_pixel(x, y):
    """Independent analytic C09 winner at a top-left PNG pixel centre.

    The registered view uses ortho [-.1,1.1] on both image axes and reflects
    local Z, giving window depth .5+Z/20. All materials are opaque; smaller Z
    wins regardless of the fixture's near-first/far-first submission order.
    """
    _integer(x, "depth pixel X", 0, _DEPTH_SIZE - 1)
    _integer(y, "depth pixel Y", 0, _DEPTH_SIZE - 1)
    px = -.1 + (x + .5) * 1.2 / _DEPTH_SIZE
    py = -.1 + (_DEPTH_SIZE - y - .5) * 1.2 / _DEPTH_SIZE
    if not 0 <= px <= 1 or not 0 <= py <= 1:
        return "outside", 1.0
    if .025 <= px <= .75 and .375 <= py <= .625:
        return "cap", .5 + .05 / 20
    if .375 <= px <= .625:
        return "border", .5 + .2 / 20
    if px <= .125 or px >= .875 or py <= .125 or py >= .875:
        return "frame", .5 + .4 / 20
    return "base", .5 + .6 / 20


def _depth_patch_center(x, y):
    """Project the preregistered continuous sample point to a native PNG pixel."""
    px = math.floor((x + .1) / 1.2 * _DEPTH_SIZE)
    py = _DEPTH_SIZE - 1 - math.floor((y + .1) / 1.2 * _DEPTH_SIZE)
    _require(2 <= px < _DEPTH_SIZE - 2 and 2 <= py < _DEPTH_SIZE - 2,
             "depth sample patch leaves its native framebuffer")
    return px, py


def _sprite_bounds(value, label):
    bounds = [_number(component, label, 0, 1) for component in _rows(value, 4, label)]
    _require(bounds[0] < bounds[1] and bounds[2] < bounds[3], label + " contains an empty atlas interval")
    return bounds


def _interpolate(minimum, maximum, coordinate):
    """Selected native sprite interpolation with all float-rounding points."""
    span = _f32(_f32(maximum) - _f32(minimum))
    product = _f32(span * _f32(coordinate * 16.))
    return _f32(_f32(minimum) + _f32(product / 16.))


def _float_word(value):
    return struct.unpack("<i", struct.pack("<f", _f32(value)))[0]


def _rectangle_source(words, rectangle, argb, sprite):
    """Pinned MIN_Z rectangle: native ITEM XYZ, ABGR, UV0, normal/padding."""
    words = _words(words, 28, "native ITEM rectangle")
    x0, y0, x1, y1, z = rectangle
    expected = ((x0, y0, z), (x0, y1, z), (x1, y1, z), (x1, y0, z))
    for vertex, point in enumerate(expected):
        base = vertex * 7
        _require(words[base:base + 3] == [_float_word(component) for component in point],
                 "native source rectangle differs from declared coordinates/winding")
        _require(words[base + 3] == _color_word(argb), "native source rectangle material differs")
        u = _interpolate(sprite[0], sprite[1], 1 - point[0])  # MIN_Z: U runs as the game's, 1 - x
        v = _interpolate(sprite[2], sprite[3], 1 - point[1])
        _require(words[base + 4:base + 6] == [_float_word(u), _float_word(v)],
                 "native source rectangle UV orientation/interpolation differs")
        _require(words[base + 6] == 0x00810000, "native source MIN_Z normal/padding differs")
    return words


def _block_from_source(words, source, label, *, preserve_color=True, uv_tolerance=0):
    """Validate local native BLOCK emission against already admitted ITEM data.

    BLOCK's last word is native light, never the source packed normal. Explicit
    source geometry and UVs remain separate from independently read final light.
    """
    words = _words(words, len(source), label)
    _require(len(source) % 28 == 0, label + " does not contain complete quads")
    for vertex in range(len(source) // 7):
        base = vertex * 7
        for axis in range(3):
            _require(abs(_float(words[base + axis]) - _float(source[base + axis])) <= 2e-6,
                     label + " native local position differs")
        if preserve_color:
            _require(words[base + 3] == source[base + 3], label + " native material differs")
        else:
            _require(words[base + 3] >> 24 & 255 == 255, label + " native alpha differs")
        for axis in (4, 5):
            if uv_tolerance == 0:
                _require(words[base + axis] == source[base + axis], label + " native UV differs")
            else:
                _require(abs(_float(words[base + axis]) - _float(source[base + axis])) <= uv_tolerance,
                         label + " native UV differs")
        light = _integer(words[base + 6], label + " packed BLOCK light", 0, 0x00f000f0)
        _require(light & 0xffff <= 240 and light >> 16 <= 240, label + " lightmap axes exceed native bounds")
    return words


def _depth_image(image, depths):
    """Reconstruct every opaque C09 pixel and window depth independently."""
    _require(image.width == image.height == _DEPTH_SIZE, "depth image dimensions differ")
    _rows(depths, _DEPTH_SIZE * _DEPTH_SIZE, "native top-left depth samples")
    counts = {role: 0 for role in ("outside", *_DEPTH_COLORS)}
    for y in range(_DEPTH_SIZE):
        for x in range(_DEPTH_SIZE):
            role, wanted_depth = _depth_pixel(x, y)
            rgba = _BACKGROUND if role == "outside" else _rgba(_DEPTH_COLORS[role])
            actual = _pixel(image, x, y)
            _require(all(abs(actual[channel] - rgba[channel]) <= (0 if channel == 3 else 1) for channel in range(4)),
                     f"C09 depth winner/color differs at pixel ({x},{y}): expected {role}")
            actual_depth = _number(depths[y * _DEPTH_SIZE + x], "native depth sample", 0, 1)
            _require(abs(actual_depth - wanted_depth) <= 2e-6,
                     f"C09 depth value differs at pixel ({x},{y}): expected {role}")
            counts[role] += 1
    return counts


_STATE_INTS = (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979, 32969, 32968, 32971, 32970,
               2932, 2885, 3009, 2900, 3333, 3317)
_STATE_ENABLES = (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)
_EXTRA_INTS = (34964, 34965, 34017, 2993)
_EXTRA_ENABLES = (32884, 32885, 32886, 32887, 32889, 32823)


def _native_state(value, extra=False):
    value = _object(value, "native state snapshot")
    ints = {("integer:" if extra else "") + str(key) for key in (_EXTRA_INTS if extra else _STATE_INTS)}
    booleans = {"enabled:" + str(key) for key in (_EXTRA_ENABLES if extra else _STATE_ENABLES)}
    if extra:
        booleans.update(("textureArray:33984", "textureArray:33985"))
        numbers, arrays = {"polygonFactor", "polygonUnits"}, {}
    else:
        ints.update(("texture:33984", "texture:33985"))
        booleans.update(("textureEnabled:33984", "textureEnabled:33985", "depthWrite"))
        numbers = {"clearDepth", "alphaReference", "lightmapX", "lightmapY"}
        arrays = {"viewport": 4, "color": 4, "clearColor": 4, "colorMask": 4, "projection": 16, "modelView": 16}
    _require(set(value) == ints | booleans | numbers | set(arrays), "native tracked state field inventory differs")
    for key in ints:
        _integer(value[key], key, -(2**31), 2**31 - 1)
    for key in booleans:
        _require(type(value[key]) is bool, "native state enable must be boolean")
    for key in numbers:
        _number(value[key], key, -1e12, 1e12)
    for key, size in arrays.items():
        _require(type(value[key]) is str and len(value[key]) <= 1024, "native state array must be bounded text")
        try:
            decoded = json.loads(value[key])
        except (ValueError, TypeError) as error:
            raise ValueError("Surface lifecycle: malformed native state array") from error
        for component in _rows(decoded, size, key):
            if key == "colorMask":
                _require(type(component) is bool, "native color mask must contain booleans")
            else:
                _number(component, key, -1e12, 1e12)
    return value


def _cleanup(row):
    for key in ("framebuffer", "texture", "depth_buffer"):
        _integer(row.get(key), "owned " + key, 1, 2**31 - 1)
    for key in ("framebuffer_deleted", "texture_deleted", "depth_deleted", "state_restored"):
        _require(row.get(key) is True, "owned capture cleanup failed: " + key)
    for prefix, extra in (("state", False), ("extra", True)):
        before, after = _native_state(row.get(prefix + "_before"), extra), _native_state(row.get(prefix + "_after"), extra)
        _same(after, before, "native scoped " + prefix + " restoration")


def _depth_rows(rows, images, before_generation, after_generation):
    expected_fields = {"pixel_sha256", "samples", "id", "generation", "sprite_identity", "sprite_name", "sprite_bounds",
                       "order", "sources", "vertices", "emitted_words", "depth", "capture", "size", "framebuffer", "texture",
                       "depth_buffer", "framebuffer_deleted", "texture_deleted", "depth_deleted", "state_before", "state_after",
                       "extra_before", "extra_after", "state_restored"}
    cases, sprite_ids, phase_pixels, phase_depths, phase_bounds = [], {}, {}, {}, {}
    for row, (phase, order_name) in zip(_rows(rows, 4, "C09 native depth rows"),
            ((phase, order) for phase in ("before", "after") for order in ("far_first", "near_first"))):
        row = _object(row, "native depth row", expected_fields)
        case = "depth_" + phase + "_" + order_name
        generation = before_generation if phase == "before" else after_generation
        _require(row["id"] == row["capture"] == case, "native depth row/capture identity differs")
        _integer(row["generation"], "native depth generation", generation, generation)
        _integer(row["vertices"], "native depth vertices", 28, 28)
        _integer(row["size"], "native depth image size", _DEPTH_SIZE, _DEPTH_SIZE)
        _require(row["sprite_name"] == _WHITE_SPRITE, "native depth source sprite differs")
        sprite = _sprite_bounds(row["sprite_bounds"], "native depth sprite")
        if phase in phase_bounds:
            _same(sprite, phase_bounds[phase], "same native sprite object's atlas bounds")
        phase_bounds[phase] = sprite
        sprite_id = _integer(row["sprite_identity"], "native depth sprite object identity", 1, 2**31 - 1)
        if phase in sprite_ids:
            _require(sprite_ids[phase] == sprite_id, "same generation selected a different depth sprite")
        sprite_ids[phase] = sprite_id
        order = list(_DEPTH_RECTANGLES)
        if order_name == "near_first": order.reverse()
        _same(row["order"], order, "actual depth submission order")
        expected_emitted = []
        for source, part in zip(_rows(row["sources"], 4, "native depth part sources"), order):
            source = _object(source, "native depth part", {"part", "argb", "rectangles", "source_words"})
            _require(source["part"] == part, "native depth part order differs")
            expected_argb = _DEPTH_COLORS[part] - 2**32
            _integer(source["argb"], "native depth material ARGB", expected_argb, expected_argb)
            expected_rectangles = _DEPTH_RECTANGLES[part]
            for actual, expected in zip(_rows(source["rectangles"], len(expected_rectangles), "declared native depth rectangles"), expected_rectangles):
                values = [_number(value, "depth rectangle component") for value in _rows(actual, 5, "depth rectangle")]
                _require(values == list(expected), "native source rectangle declaration differs")
            for words, rectangle in zip(_rows(source["source_words"], len(expected_rectangles), "native depth source quads"), expected_rectangles):
                expected_emitted.extend(_rectangle_source(words, rectangle, _DEPTH_COLORS[part], sprite))
        _block_from_source(row["emitted_words"], expected_emitted, "actual native depth BLOCK output")
        path = "screenshots/surface_lifecycle-" + case + ".png"
        image = _image(images, path, _DEPTH_SIZE, _DEPTH_SIZE)
        digest = hashlib.sha256(image.rgba).hexdigest()
        _require(digest == _digest(row["pixel_sha256"], "native depth pixel hash"), "native depth pixel hash differs from PNG")
        counts = _depth_image(image, row["depth"])
        for sample, (name, x, y) in zip(_rows(row["samples"], 7, "native depth sample regions"), _DEPTH_PATCHES):
            sample = _object(sample, "native depth sample", {"name", "point", "coordinate", "rgba", "depth"})
            _require(sample["name"] == name, "native depth sample inventory differs")
            point = [_number(value, "native depth sample point") for value in _rows(sample["point"], 2, "native depth point")]
            _require(point == [x, y], "native depth sample moved from its registered point")
            cx, cy = _depth_patch_center(x, y)
            _same(sample["coordinate"], [cx, cy], "native depth sample coordinate")
            colors = _rows(sample["rgba"], 25, "native depth RGBA patch")
            distances = _rows(sample["depth"], 25, "native depth patch values")
            for index, (py, px) in enumerate((py, px) for py in range(cy - 2, cy + 3) for px in range(cx - 2, cx + 3)):
                _same(colors[index], list(_pixel(image, px, py)), "reported native patch RGBA")
                value = _number(distances[index], "native patch depth", 0, 1)
                _require(value == row["depth"][py * _DEPTH_SIZE + px], "reported native patch depth differs from actual depth map")
        _cleanup(row)
        if phase in phase_pixels:
            _require(phase_pixels[phase] == image.rgba and phase_depths[phase] == row["depth"],
                     "native near-first/far-first submissions produced different pixels or depth")
        phase_pixels[phase], phase_depths[phase] = image.rgba, row["depth"]
        cases.append(case)
    _require(sprite_ids["before"] != sprite_ids["after"], "actual atlas reload retained the old depth sprite object")
    _require(phase_pixels["before"] == phase_pixels["after"] and phase_depths["before"] == phase_depths["after"],
             "fresh native sprite generation changed the declared depth scene")
    return {"cases": cases, "rgbaPixels": 4 * _DEPTH_SIZE * _DEPTH_SIZE, "depthSamples": 4 * _DEPTH_SIZE * _DEPTH_SIZE,
            "sampleRegions": 28, "pixelsPerRole": counts, "spriteBefore": sprite_ids["before"], "spriteAfter": sprite_ids["after"]}


_POSITION = [24, 12, 0]
_COVER_CASES = ('present_written', 'old_present_absent_rejected', 'absence_omitted',
                'old_present_replacement_rejected', 'replacement_written')
_DEPTH_CASES = tuple('depth_' + phase + '_' + order for phase in ('before', 'after') for order in ('far_first', 'near_first'))
_CASE_IDS = (*_DEPTH_CASES, *_COVER_CASES, 'damage_before', 'damage_after', 'stale_atlas_rejected')
_DATA_PATH = 'data/surface_lifecycle-cases.json'
_SCENE_CLASS = 'dev.orthlib.verification.coverage.surface_lifecycle.SurfaceLifecycleScenario'
_READER_SCOPE = ('Only fixture client TESR and synchronous direct captures borrow these private plans; no plan is published to a native chunk model. '
                 'Old CPU references survive reload, with no stale admitted use; retirement follows native world teardown and disabled readers.')


def metadata():
    captures = {'screenshots/surface_lifecycle-' + name + '.png': shape for name, shape in (
        ('depth_before_far_first', [128, 128]), ('depth_before_near_first', [128, 128]),
        ('damage_before', [128, 128]), ('damage_world_before', [960, 540]),
        ('depth_after_far_first', [128, 128]), ('depth_after_near_first', [128, 128]),
        ('damage_after', [128, 128]), ('damage_world_after', [960, 540]))}
    captures['screenshots/main-menu.png'] = [960, 540]
    checks = ('depth_inventory', 'depth_order', 'depth_regions', 'depth_state', 'cover_transitions',
              'cover_stale', 'cover_outputs', 'damage_callbacks', 'damage_fresh', 'damage_state',
              'stale_atlas', 'reload_identity', 'reader_retirement', 'plan_retirement', 'atlas_borrowed')
    return dict(cases=list(_CASE_IDS), screenshots=list(captures), captureShapes=captures, artifacts=[_DATA_PATH],
                checks=['coverage_surface_lifecycle_lifecycle_' + check for check in checks],
                requiredClasses=[_SCENE_CLASS, _SCENE_CLASS + '$LifecycleTile', _SCENE_CLASS + '$Renderer',
                    'dev.orthlib.verification.coverage.surface_lifecycle.LifecycleModels',
                    'dev.orthlib.verification.coverage.surface_lifecycle.LifecycleModels$Generation',
                    'dev.orthlib.verification.coverage.surface_lifecycle.DepthCapture',
                    'dev.orthlib.client.mesh.MeshPlan', 'net.minecraft.client.renderer.BlockModelRenderer',
                    'net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher'],
                matrixGroups=['R3-08', 'R3-09', 'R3-11', 'R3-13'],
                scope='C09/C10/C12 finite consumer supplement: independently reconstructed opaque depth/color overlap before and after one native reload; concrete cover-state admission and destroy-stage-six native dispatch. Private client readers and all plans retire after world teardown. Native world captures are separate from owned diagnostic FBOs; arbitrary inherited state, final lighting-color parity, donor migration and full R3 completion remain unqualified.')


def _identity(value, label):
    return _integer(value, label, 1, 2**31 - 1)


def _sentinel():
    result = []
    for x, y, z in ((3, 3, 3), (4, 3, 3), (4, 4, 3), (3, 4, 3)):
        # Native BufferBuilder.lightmap(32,48), SHORT branch: argument two
        # occupies offset+0 and argument one offset+2. Little-endian bytes are
        # 30 00 20 00; this differs from assigning arguments in packed-word order.
        result += [_float_word(x), _float_word(y), _float_word(z), _color_word(0xff112233), 0, 0, 48 | 32 << 16]
    return result


_ADMISSION_FIELDS = set(('id captured_meta current_meta captured_state_identity current_state_identity same_state_reference '
    'captured_state_text current_state_text world_identity current_atlas_identity captured_world_identity captured_atlas_identity '
    'plan_identity captured_generation plan_usable_captured_atlas plan_usable_current_atlas sink_identity draw_mode format translation '
    'prefix_before sink_after vertices_before vertices_after result reason emitted_vertices prefix_preserved unchanged absence thread block_format stride_bytes').split())


def _admission(row, case, captured_meta, current_meta, generation, owner, sprite, *, stale_atlas=False):
    row = _object(row, 'native admission', _ADMISSION_FIELDS)
    absence = case == 'absence_omitted'
    written = case in ('present_written', 'replacement_written')
    same_state = captured_meta == current_meta
    for key, value in (('id', case), ('captured_meta', captured_meta), ('current_meta', current_meta),
                       ('same_state_reference', same_state), ('captured_generation', generation), ('draw_mode', 7),
                       ('vertices_before', 4), ('vertices_after', 8 if written else 4), ('block_format', True), ('stride_bytes', 28),
                       ('result', 'WRITTEN' if written else 'ABSENT_OWNER_OMISSION' if absence else 'REJECTED'),
                       ('reason', None if written or absence else 'ATLAS_CHANGED' if stale_atlas else 'REQUEST_CHANGED'),
                       ('emitted_vertices', 4 if written else 0), ('prefix_preserved', True),
                       ('unchanged', not written), ('absence', absence), ('thread', owner),
                       ('plan_usable_captured_atlas', not absence), ('plan_usable_current_atlas', not absence and not stale_atlas)):
        _same(row[key], value, 'admission ' + key)
    _require([_number(v, 'sink translation') for v in _rows(row['translation'], 3, 'sink translation')] == [0., 0., 0.], 'admission sink translation differs')
    _require(type(row['format']) is str and 1 <= len(row['format']) <= 500, 'native format diagnostic is absent or unbounded')
    for key in ('captured_state_identity', 'current_state_identity', 'world_identity', 'captured_world_identity',
                'current_atlas_identity', 'captured_atlas_identity', 'sink_identity'):
        _identity(row[key], key)
    _require((row['captured_state_identity'] == row['current_state_identity']) == same_state, 'native state identity disagrees with concrete state')
    _same(row['world_identity'], row['captured_world_identity'], 'captured world object')
    _require((row['captured_atlas_identity'] == row['current_atlas_identity']) != stale_atlas, 'captured atlas object admission differs')
    if absence: _require(row['plan_identity'] is None, 'absence has a synthetic empty plan')
    else: _identity(row['plan_identity'], 'admitted plan identity')
    for prefix, meta in (('captured', captured_meta), ('current', current_meta)):
        _require(row[prefix + '_state_text'] == 'orthlib_coverage_probe:surface_lifecycle_scene[cover=' + str(meta) + ']', 'native state description differs')
    _same(_words(row['prefix_before'], 28, 'nonempty sink prefix'), _sentinel(), 'native BLOCK sentinel')
    after = _words(row['sink_after'], 56 if written else 28, 'admission sink after')
    _same(after[:28], row['prefix_before'], 'admission preserved sink prefix')
    if written:
        rectangle, argb = _COVER_RECTANGLES[captured_meta], _COVER_COLORS[captured_meta]
        x0, y0, x1, y1, z = rectangle
        expected = []
        for x, y in ((x0, y0), (x0, y1), (x1, y1), (x1, y0)):
            expected += [_float_word(x + _POSITION[0]), _float_word(y + _POSITION[1]), _float_word(z),
                         _color_word(argb), _float_word(_interpolate(*sprite[:2], 1-x)),  # MIN_Z: U is 1 - x
                         _float_word(_interpolate(*sprite[2:], 1-y)), 0]
        _block_from_source(after[28:], expected, 'new concrete cover native output')
    return row


def _cover_rows(rows, transitions, stale, owner, before, after, sprite):
    checked = [_admission(row, case, captured, current, before, owner, sprite)
               for row, case, (captured, current) in zip(_rows(rows, 5, 'concrete cover cases'), _COVER_CASES,
                                                        ((0, 0), (0, 1), (1, 1), (0, 2), (2, 2)))]
    stale = _admission(stale, 'stale_atlas_rejected', 2, 2, before, owner, sprite, stale_atlas=True)
    all_rows = [*checked, stale]
    _require(len({row['world_identity'] for row in all_rows}) == 1, 'admission world changed')
    _require(len({row['sink_identity'] for row in all_rows}) == 6, 'admission sink identities alias')
    states = {meta: {row[prefix + '_state_identity'] for row in all_rows for prefix in ('captured', 'current') if row[prefix + '_meta'] == meta} for meta in range(3)}
    _require(all(len(values) == 1 for values in states.values()) and len(set.union(*states.values())) == 3, 'concrete native state references were reused or replaced inconsistently')
    _require(len({row['captured_atlas_identity'] for row in all_rows}) == 1 and len({row['current_atlas_identity'] for row in checked}) == 1, 'cover paths changed atlas before native reload')
    _require(checked[0]['plan_identity'] == checked[1]['plan_identity'] == checked[3]['plan_identity'], 'stale capture stopped using its original present plan')
    _require(len({checked[0]['plan_identity'], checked[4]['plan_identity'], stale['plan_identity']}) == 3, 'cover/collision plan identities alias')
    server_threads = set()
    for row, desired in zip(_rows(transitions, 2, 'server-to-client cover transitions'), (1, 2)):
        row = _object(row, 'native state transition', ('requested', 'before', 'after', 'changed', 'server_thread', 'server_thread_name', 'client_meta', 'client_state_identity', 'client_thread'))
        for key, value in (('requested', desired), ('before', desired-1), ('after', desired), ('changed', True),
                           ('client_meta', desired), ('client_state_identity', next(iter(states[desired]))), ('client_thread', owner)):
            _same(row[key], value, 'actual native state transition ' + key)
        server_threads.add(_integer(row['server_thread'], 'native server owner', 1))
        _require(row['server_thread_name'] == 'Server thread', 'state transition lacks actual integrated-server owner')
    _require(len(server_threads) == 1 and owner not in server_threads, 'state mutation ran on client owner')
    return dict(cases=list(_COVER_CASES), worldIdentity=checked[0]['world_identity'], stateIdentities={key: next(iter(value)) for key, value in states.items()},
                oldAtlas=stale['captured_atlas_identity'], newAtlas=stale['current_atlas_identity'],
                planA=checked[0]['plan_identity'], planB=checked[4]['plan_identity'], collisionPlan=stale['plan_identity'])


_CUBE_POINTS = (
    ((0,0,0),(0,0,1),(0,1,1),(0,1,0)), ((1,0,0),(1,1,0),(1,1,1),(1,0,1)),
    ((0,0,0),(1,0,0),(1,0,1),(0,0,1)), ((0,1,0),(0,1,1),(1,1,1),(1,1,0)),
    ((0,0,0),(0,1,0),(1,1,0),(1,0,0)), ((0,0,1),(1,0,1),(1,1,1),(0,1,1)))
_CUBE_NORMALS = (0x81, 0x7f, 0x8100, 0x7f00, 0x810000, 0x7f0000)


def _collision_source(rows, sprite):
    result = []
    for face, row in enumerate(_rows(rows, 6, 'collision source faces')):
        words = _words(row, 28, 'collision ITEM face')
        for vertex, corner in enumerate(_CUBE_POINTS[face]):
            point = [.125 + component * .75 for component in corner]
            u, v = (point[2], 1-point[1]) if face < 2 else (point[0], point[2]) if face < 4 else (point[0], 1-point[1])
            if face in (1, 4):  # EAST and NORTH: U runs as the game's default face UVs do, left to right from outside
                u = 1 - u
            expected = [_float_word(value) for value in point] + [-1, _float_word(_interpolate(*sprite[:2], u)),
                        _float_word(_interpolate(*sprite[2:], v)), _CUBE_NORMALS[face]]
            _same(words[vertex*7:vertex*7+7], expected, 'pinned collision geometry/UV/normal')
        result.extend(words)
    return result


def _damage_projection(rows, source, old, new):
    result = sum([_words(row, 28, 'native destroy-stage ITEM face') for row in _rows(rows, 6, 'destroy-stage faces')], [])
    for vertex in range(24):
        start = vertex * 7
        for component in (0, 1, 2, 3, 6):
            _same(result[start + component], source[start + component], 'native destroy projection preserved non-UV attribute')
        for component in range(2):
            old_min, old_max = old[component*2:component*2+2]
            new_min, new_max = new[component*2:component*2+2]
            expected = new_min + (_float(source[start+4+component]) - old_min) / (old_max-old_min) * (new_max-new_min)
            _require(abs(_float(result[start+4+component]) - expected) <= 2e-6, 'native destroy UV remap differs')
    return result


def _damage_pixels(image, row):
    _require(hashlib.sha256(image.rgba).hexdigest() == _digest(row['capture_pixel_sha256'], 'damage pixel hash'), 'damage PNG differs from native pixel hash')
    foreground = sum(_pixel(image, x, y) != _BACKGROUND for y in range(128) for x in range(128))
    _integer(row['capture_foreground'], 'damage foreground', foreground, foreground)
    _require(foreground > 100, 'destroy composite has no native foreground')
    # Fixed unit orthographic view: the .75-wide cube spans pixel centres 30..97.
    # Ignore one boundary pixel on each side; independently constrain support and
    # visible crack variation without claiming final native lighting RGB parity.
    interior = set()
    for y in range(128):
        for x in range(128):
            color = _pixel(image, x, y)
            _require(color[3] == 255, 'damage composite alpha differs')
            if x < 29 or x > 98 or y < 29 or y > 98:
                _require(color == _BACKGROUND, 'damage output leaves registered collision silhouette')
            elif 31 <= x <= 96 and 31 <= y <= 96:
                _require(color != _BACKGROUND, 'damage composite has a hole inside collision support')
                interior.add(color)
    _require(len(interior) >= 2, 'destroy-stage texture produced no visible interior variation')
    return foreground


_DAMAGE_FIELDS = set(('generation stage thread frame armed_frame partial_ticks world_identity position tile_identity destroy_identity '
    'callback_vertices callback_words callback_number stack_classes state_before state_after extra_before extra_after state_restored '
    'capture_words capture_vertices capture_foreground capture_state_restored capture_pixel_sha256 id selected_model_identity '
    'source_model_identity source_words damage_words quad_sprite_identities fresh_selection source_sprite_bounds destroy_sprite_bounds destroy_name '
    'callback_source_model_identity callback_damage_model_identity callback_sprite_identities callback_atlas_identity callback_request_identity').split())


def _damage_rows(rows, images, owner, before, after, cover, destroy_ids, depth_rows):
    frames, model_ids, tile_ids, pictures = [], [], [], []
    previous_frame, previous_callback = -1, 0
    callback_models = []
    for row, phase, generation, destroy_id in zip(_rows(rows, 2, 'native destroy reload cases'), ('before', 'after'), (before, after), destroy_ids):
        row = _object(row, 'native destroy case', _DAMAGE_FIELDS)
        for key, value in (('id', 'damage_' + phase), ('generation', generation), ('stage', 6), ('thread', owner),
                           ('world_identity', cover['worldIdentity']), ('position', _POSITION), ('destroy_identity', destroy_id),
                           ('callback_vertices', 24), ('capture_vertices', 24), ('fresh_selection', True),
                           ('state_restored', True), ('capture_state_restored', True), ('destroy_name', 'minecraft:blocks/destroy_stage_6')):
            _same(row[key], value, 'native damage ' + key)
        armed = _integer(row['armed_frame'], 'native destroy armed frame', 0)
        frame = _integer(row['frame'], 'native destroy observed frame', armed+1)
        _require(armed >= previous_frame, 'native reload damage cases are not sequential')
        previous_frame = frame
        previous_callback = _integer(row['callback_number'], 'native destroy callback ordinal', previous_callback+1)
        _number(row['partial_ticks'], 'native partial ticks', 0, 1)
        model = _identity(row['source_model_identity'], 'collision model identity')
        _same(row['selected_model_identity'], model, 'fresh admitted native model')
        _same(row['callback_source_model_identity'], model, 'actual callback freshly admitted source model')
        callback_models.append(_identity(row['callback_damage_model_identity'], 'actual callback damage model'))
        _require(callback_models[-1] != model, 'callback reused source as its damage model')
        _same(row['callback_sprite_identities'], [destroy_id]*6, 'actual callback destroy sprite identities')
        _same(row['callback_atlas_identity'], cover['oldAtlas' if phase == 'before' else 'newAtlas'], 'actual callback atlas admission')
        _same(row['callback_request_identity'], cover['stateIdentities'][2], 'actual callback concrete request admission')
        model_ids.append(model); tile_ids.append(_identity(row['tile_identity'], 'actual native tile identity'))
        stack = row['stack_classes']
        _require(type(stack) is list and 5 <= len(stack) <= 32
                 and all(type(value) is str and len(value) < 250 for value in stack)
                 and len(set(stack)) == len(stack), 'native damage stack inventory differs')
        required = [_SCENE_CLASS + '$Renderer', 'net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher',
                    'net.minecraft.client.renderer.RenderGlobal', 'net.minecraft.client.renderer.EntityRenderer', 'net.minecraft.client.Minecraft']
        indices = [stack.index(name) if name in stack else -1 for name in required]
        _require(indices[0] == 0 and all(a < b for a, b in zip(indices, indices[1:])), 'damage draw lacks actual ordered native TESR/RenderGlobal route')
        for kind in ('state', 'extra'):
            _same(_native_state(row[kind+'_before'], kind == 'extra'), _native_state(row[kind+'_after'], kind == 'extra'), 'native damage state restoration')
        source_sprite = _sprite_bounds(row['source_sprite_bounds'], 'damage source atlas bounds')
        _same(source_sprite, depth_rows[0 if phase == 'before' else 2]['sprite_bounds'], 'shared actual white atlas sprite interval')
        destroy_sprite = _sprite_bounds(row['destroy_sprite_bounds'], 'native stage-six atlas bounds')
        _require(source_sprite != destroy_sprite, 'damage still uses source white sprite')
        _same(row['quad_sprite_identities'], [destroy_id]*6, 'native destroy quad sprite identities')
        source = _collision_source(row['source_words'], source_sprite)
        projected = _damage_projection(row['damage_words'], source, source_sprite, destroy_sprite)
        _block_from_source(row['callback_words'], projected, 'real native destroy callback', preserve_color=False, uv_tolerance=2e-6)
        _block_from_source(row['capture_words'], projected, 'native destroy composite', preserve_color=False, uv_tolerance=2e-6)
        image = _image(images, 'screenshots/surface_lifecycle-damage_' + phase + '.png', 128, 128)
        _damage_pixels(image, row); pictures.append(image.rgba)
        _image(images, 'screenshots/surface_lifecycle-damage_world_' + phase + '.png', 960, 540)
        frames.append((armed, frame))
    _require(model_ids[0] != model_ids[1], 'reload retained old admitted collision model')
    _require(callback_models[0] != callback_models[1], 'reload reused the old native destroy model')
    _require(tile_ids[0] == tile_ids[1], 'actual reload replaced the scene tile')
    _require(pictures[0] == pictures[1], 'unchanged-resource reload changed native destroy composite pixels')
    return dict(cases=['damage_before', 'damage_after'], callbackFrames=frames, modelIdentities=model_ids,
                nativeCallbackVertices=48, nativeCaptureVertices=48, destroyStage=6)


def _retirement(data, owner, before, after, cover, damage):
    _same(data['reader_scope'], _READER_SCOPE, 'private reader ownership boundary')
    _same(data['readers_at_reload'], 0, 'reader count at native reload')
    _same(data['readers_at_retirement'], 0, 'reader count at plan retirement')
    events = data['reader_events']
    _require(type(events) is list and 24 <= len(events) <= 2046 and len(events) % 2 == 0, 'native reader inventory bound differs')
    counts, last_frame, seen_after, direct_routes = {}, -1, False, []
    allowed = {'native_damage', 'native_ordinary', 'depth_before', 'depth_after', 'damage_capture_before', 'damage_capture_after',
               *('admission_'+case for case in (*_COVER_CASES, 'stale_atlas_rejected'))}
    for enter, leave in zip(events[::2], events[1::2]):
        for row, event, active in ((enter, 'enter', 1), (leave, 'leave', 0)):
            _object(row, 'private native reader event', ('event', 'route', 'generation', 'active', 'thread', 'frame'))
            for key, value in (('event', event), ('active', active), ('thread', owner)):
                _same(row[key], value, 'private reader ' + key)
            _require(type(row['route']) is str and row['route'] in allowed, 'unregistered private reader route')
            _integer(row['generation'], 'reader generation', 1, after)
            last_frame = _integer(row['frame'], 'ordered reader frame', last_frame)
        _same(leave['route'], enter['route'], 'paired reader route')
        _same(leave['generation'], enter['generation'], 'paired reader generation')
        _same(leave['frame'], enter['frame'], 'synchronous reader frame')
        route, generation = enter['route'], enter['generation']
        expected_generation = after if route in ('depth_after', 'damage_capture_after') else before
        if route.startswith('native_'):
            _require(generation in (before, after), 'native reader used an unrelated generation')
            if seen_after: _same(generation, after, 'native reader after reload')
        else:
            _same(generation, expected_generation, 'registered capture reader generation')
            direct_routes.append(route)
        if generation == after: seen_after = True
        counts[route, generation] = counts.get((route, generation), 0) + 1
    _same(direct_routes, ['depth_before']*2 + ['admission_'+case for case in _COVER_CASES] +
          ['damage_capture_before', 'admission_stale_atlas_rejected', 'depth_after', 'depth_after', 'damage_capture_after'],
          'actual capture/admission chronology')
    route_frames = {}
    for row in events[::2]: route_frames.setdefault(row['route'], []).append(row['frame'])
    for routes, frame in (
        (('depth_before', 'admission_present_written'), route_frames['depth_before'][0]),
        (('admission_old_present_absent_rejected', 'admission_absence_omitted'), route_frames['admission_absence_omitted'][0]),
        (('admission_old_present_replacement_rejected', 'admission_replacement_written'), damage['callbackFrames'][0][0]),
        (('damage_capture_before', 'admission_stale_atlas_rejected', 'depth_after'), damage['callbackFrames'][0][1])):
        _require(all(value == frame for route in routes for value in route_frames[route]), 'synchronous native state-machine frame group differs')
    reload_frame = _integer(data['reload_frame'], 'actual resource reload frame', 0)
    _same(reload_frame, damage['callbackFrames'][0][1], 'reload at completed before-damage frame')
    _same(data['after_ordinary_generation'], after, 'observed ordinary callback generation after reload')
    ordinary_frame = _integer(data['after_ordinary_frame'], 'observed post-reload ordinary completed frame', reload_frame+1, reload_frame+1200)
    _same(damage['callbackFrames'][1][0], ordinary_frame, 'after-reload damage arming follows actual ordinary callback')
    ordinary_frames = [row['frame']+1 for row in events[::2] if row['route'] == 'native_ordinary' and row['generation'] == after]
    _require(ordinary_frames and min(ordinary_frames) == ordinary_frame,
             'post-reload arming does not match the first actual completed ordinary reader')
    for route, generation, count in [('depth_before', before, 2), ('depth_after', after, 2),
                                    ('damage_capture_before', before, 1), ('damage_capture_after', after, 1),
                                    *(('admission_'+case, before, 1) for case in (*_COVER_CASES, 'stale_atlas_rejected'))]:
        _require(counts.get((route, generation)) == count, 'private reader log omitted/duplicated a registered capture')
    for phase, generation, (_, frame) in zip(('before', 'after'), (before, after), damage['callbackFrames']):
        _require(any(row['event'] == 'enter' and row['route'] == 'native_damage' and row['generation'] == generation and row['frame'] == frame-1 for row in events),
                 'native destroy callback lacks matching tracked reader frame')
        _require(counts.get(('native_ordinary', generation), 0) > 0, 'native ordinary reader generation missing')
        _require(any(row['event'] == 'enter' and row['route'] == 'damage_capture_' + phase and row['frame'] == frame for row in events),
                 'native damage composite was not captured at its matching completed callback frame')
        ordinal = sum(row['route'] == 'native_damage' and row['frame'] <= frame-1 for row in events[::2])
        _same(data['damage'][0 if phase == 'before' else 1]['callback_number'], ordinal, 'actual native damage callback count through observed frame')
    plans = {}
    for row, (generation, index) in zip(_rows(data['retirement'], after*7, 'all generation plans'),
                                       ((generation, index) for generation in range(1, after+1) for index in range(7))):
        _object(row, 'retired native plan', ('generation', 'plan_index', 'plan_identity', 'usable_before', 'usable_after', 'readers', 'world_absent'))
        for key, value in (('generation', generation), ('plan_index', index), ('usable_before', True), ('usable_after', False), ('readers', 0), ('world_absent', True)):
            _same(row[key], value, 'native plan retirement ' + key)
        plans[generation, index] = _identity(row['plan_identity'], 'retired plan identity')
    _require(len(set(plans.values())) == len(plans), 'retirement plan identities alias')
    for index, key in ((4, 'planA'), (5, 'planB'), (6, 'collisionPlan')):
        _same(plans[before, index], cover[key], 'admitted old plan retained until world retirement')
    _identity(data['atlas_texture'], 'borrowed native atlas texture')
    _same(data['atlas_alive'], True, 'borrowed native atlas retirement')
    return dict(events=len(events), plansRetired=len(plans), ordinaryWaitFrames=ordinary_frame-reload_frame,
                readerRoutes={route+'@'+str(gen): count for (route, gen), count in counts.items()})


def validate(profile, scenario, artifacts, images):
    meta = metadata()
    # Common runtime owns its common check prefix; this collector owns all scene
    # cases, capture/data inventories and their independently derived semantics.
    for key in ('cases', 'screenshots', 'captureShapes', 'artifacts'):
        _same(profile.get(key), meta[key], 'registered profile ' + key)
    _object(artifacts, 'surface lifecycle data inventory', [_DATA_PATH])
    _object(images, 'surface lifecycle capture inventory', meta['screenshots'])
    for path, shape in meta['captureShapes'].items(): _image(images, path, *shape)
    data = _object(artifacts[_DATA_PATH], 'surface lifecycle receipt', ('schema', 'complete', 'owner_thread', 'position', 'depth', 'cover', 'transitions',
        'damage', 'stale_atlas', 'reader_events', 'readers_at_reload', 'readers_at_retirement', 'retirement', 'generation_before', 'generation_after',
        'sprite_before', 'sprite_after', 'destroy_before', 'destroy_after', 'atlas_texture', 'atlas_alive', 'reader_scope',
        'reload_frame', 'after_ordinary_generation', 'after_ordinary_frame'))
    _same(data['schema'], 1, 'schema'); _same(data['complete'], True, 'completed native scene'); _same(data['position'], _POSITION, 'registered native scene position')
    owner = _integer(data['owner_thread'], 'native client owner', 1)
    before = _integer(data['generation_before'], 'initial atlas generation', 1, 3)
    after = _integer(data['generation_after'], 'reloaded atlas generation', before+1, before+1)
    identities = [_identity(data[key], key) for key in ('sprite_before', 'sprite_after', 'destroy_before', 'destroy_after')]
    _require(len(set(identities)) == 4, 'actual reload/source/destroy sprite identities alias')
    depth = _depth_rows(data['depth'], images, before, after)
    _same([depth['spriteBefore'], depth['spriteAfter']], identities[:2], 'depth native sprite reload identities')
    cover = _cover_rows(data['cover'], data['transitions'], data['stale_atlas'], owner, before, after, data['depth'][0]['sprite_bounds'])
    damage = _damage_rows(data['damage'], images, owner, before, after, cover, identities[2:], data['depth'])
    retirement = _retirement(data, owner, before, after, cover, damage)
    # Every identity is assigned by the same producer IdentityHashMap. Different
    # Java roles below cannot be the same object, even when numbers agree in JSON.
    partitions = [set(identities), {cover['oldAtlas'], cover['newAtlas']}, {cover['worldIdentity']},
                  set(cover['stateIdentities'].values()), {row['sink_identity'] for row in [*data['cover'], data['stale_atlas']]},
                  {row['plan_identity'] for row in data['retirement']}, set(damage['modelIdentities']),
                  {row['callback_damage_model_identity'] for row in data['damage']}, {row['tile_identity'] for row in data['damage']}]
    _require(sum(len(values) for values in partitions) == len(set.union(*partitions)), 'distinct native object roles alias in the shared identity map')
    cases = depth['cases'] + cover['cases'] + damage['cases'] + ['stale_atlas_rejected']
    _same(cases, meta['cases'], 'independently validated native cases')
    return dict(cases=cases, clientThreadId=owner, worldIdentity=cover['worldIdentity'], depth=depth, cover=cover, damage=damage,
                retirement=retirement, nativeResourceReloads=1, completeR3MatrixQualified=False, donorAdapterQualified=False,
                finalLightingColorParityQualified=False, arbitraryInheritedGlStateQualified=False)
