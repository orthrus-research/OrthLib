"""Independent reconciliation of actual ordinary TESR and FastTESR dispatch.

The registered two world frames qualify these bounded consumer compositions,
not general staging performance, donor callback order or owner migration.
"""
from __future__ import annotations

import json
import math
import struct


DATA_PATH = "data/surfaces-tile_dispatch.json"
CAPTURES = {"screenshots/surfaces-tile_dispatch_" + phase + ".png": [960, 540]
            for phase in ("front", "repeat")}
CASE_IDS = tuple("tile_dispatch/" + phase + "/" + route + "/" + part
                 for phase in ("front", "repeat") for route in ("normal", "fast") for part in ("body", "cover"))
CHECK_IDS = tuple("coverage_surfaces_tile_dispatch_" + name for name in (
    "native_tiles", "normal_callback", "fast_callback", "body_cover", "borrowed_append",
    "batch_consumed", "native_light", "owner_state", "world_pixels", "repeat", "plans_retired", "atlas_borrowed"))
SCOPE = ("Real ordinary TESR and native FastTESR batch callbacks; consumer-owned bounded native staging preserves borrowed translation. "
         "No production staging performance claim or donor callback-order parity claim.")
_SCENE = "dev.orthlib.verification.coverage.surfaces.dispatch.TileDispatchScene"
_KINDS = ("normal_body", "normal_cover", "fast_body", "fast_cover")
_RGB = {("normal", "body"): (220, 48, 48), ("normal", "cover"): (255, 208, 48),
        ("fast", "body"): (48, 96, 220), ("fast", "cover"): (208, 48, 208)}
_POINT = {"body": (.2, .5, .1), "cover": (.5, .5, -.01)}


def _require(condition, label):
    if not condition:
        raise ValueError("Tile dispatch " + label)


def _object(value, label, fields=None):
    _require(type(value) is dict, label + " must be an object")
    if fields is not None:
        _require(set(value) == set(fields), label + " fields changed")
    return value


def _integer(value, label, low=0, high=2**31 - 1):
    _require(type(value) is int and low <= value <= high, label + " must be a bounded integer")
    return value


def _number(value, label, low=-1e9, high=1e9):
    _require(type(value) in (int, float), label + " must be numeric")
    try:
        result = float(value)
    except (OverflowError, ValueError) as failure:
        raise ValueError("Tile dispatch " + label + " must be finite") from failure
    _require(math.isfinite(result) and low <= result <= high, label + " must be finite and bounded")
    return result


def _list(value, label, count):
    _require(type(value) is list and len(value) == count, label + " has the wrong entry count")
    return value


def _vector(value, label, count=3):
    return [_number(component, label) for component in _list(value, label, count)]


def _position(value, label):
    return [_integer(component, label, -(2**31), 2**31 - 1) for component in _list(value, label, 3)]


def _words(value, label, count):
    return [_integer(component, label, -(2**31), 2**31 - 1) for component in _list(value, label, count)]


def _float_word(word):
    return _number(struct.unpack("<f", struct.pack("<I", word & 0xffffffff))[0], "native float", -4096, 4096)


def _state(value, label, extra=False):
    state = _object(value, label)
    if extra:
        integers = {"integer:" + str(key) for key in (34964, 34965, 34017, 2993)}
        flags = {"enabled:" + str(key) for key in (32884, 32885, 32886, 32887, 32889, 32823)} | {"textureArray:33984", "textureArray:33985"}
        numbers, arrays = {"polygonFactor", "polygonUnits"}, {}
    else:
        integers = {str(key) for key in (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979,
                                         32969, 32968, 32971, 32970, 2932, 2885, 3009, 2900, 3333, 3317)} | {"texture:33984", "texture:33985"}
        flags = {"enabled:" + str(key) for key in (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)} | {"depthWrite", "textureEnabled:33984", "textureEnabled:33985"}
        numbers = {"clearDepth", "alphaReference", "lightmapX", "lightmapY"}
        arrays = {"viewport": 4, "color": 4, "clearColor": 4, "colorMask": 4, "projection": 16, "modelView": 16}
    _require(set(state) == integers | flags | numbers | set(arrays), label + " native state inventory changed")
    for key in integers:
        _integer(state[key], label + "." + key)
    for key in flags:
        _require(type(state[key]) is bool, label + "." + key + " must be boolean")
    for key in numbers:
        _number(state[key], label + "." + key)
    decoded = {}
    for key, count in arrays.items():
        _require(type(state[key]) is str, label + "." + key + " must retain the native array string")
        try:
            values = json.loads(state[key])
        except (ValueError, TypeError) as failure:
            raise ValueError("Tile dispatch invalid native state array") from failure
        _list(values, label + "." + key, count)
        for component in values:
            if key == "colorMask":
                _require(type(component) is bool, label + " color mask type changed")
            else:
                _number(component, label + "." + key)
        decoded[key] = values
    return decoded


def _matches(rgba, rgb):
    red, green, blue, alpha = rgba
    scale = sum(component * expected for component, expected in zip((red, green, blue), rgb)) / sum(component * component for component in rgb)
    residual = max(abs(component - scale * expected) for component, expected in zip((red, green, blue), rgb))
    return .3 <= scale <= 1.1 and residual <= 16 and alpha >= 250


def _cuboid_vertices(part):
    # Explicit outward corners in the registered API face order X-,X+,Y-,Y+,Z-,Z+.
    x0, y0, z0, x1, y1, z1 = (.1, .1, .1, .9, .9, .9) if part == "body" else (.3, .3, -.01, .7, .7, .01)
    return (
        ((x0,y0,z0),(x0,y0,z1),(x0,y1,z1),(x0,y1,z0)),
        ((x1,y0,z0),(x1,y1,z0),(x1,y1,z1),(x1,y0,z1)),
        ((x0,y0,z0),(x1,y0,z0),(x1,y0,z1),(x0,y0,z1)),
        ((x0,y1,z0),(x0,y1,z1),(x1,y1,z1),(x1,y1,z0)),
        ((x0,y0,z0),(x0,y1,z0),(x1,y1,z0),(x1,y0,z0)),
        ((x0,y0,z1),(x1,y0,z1),(x1,y1,z1),(x0,y1,z1)),
    )


def _light(value, label):
    value = _integer(value, label, 0, 0x00f000f0)
    low, high = value & 65535, value >> 16
    _require(low <= 240 and high <= 240 and low % 16 == high % 16 == 0 and low + high > 0,
             label + " is not a nonzero native BLOCK lightmap sample")


def _geometry(row, route):
    words = _words(row["nativeWords"], "native BLOCK words", 336)
    _integer(row["bodyVertices"], "body vertices", 24, 24)
    _integer(row["coverVertices"], "cover vertices", 24, 24)
    callback = _vector(row["callback"], "callback translation")
    for part_index, part in enumerate(("body", "cover")):
        for face_index, face in enumerate(_cuboid_vertices(part)):
            colors = []
            for corner, expected in enumerate(face):
                offset = (part_index * 24 + face_index * 4 + corner) * 7
                position = [_float_word(word) for word in words[offset:offset + 3]]
                # Native bake/emission rounds positions through float, then applies
                # the observed callback translation; this tolerance is below a pixel.
                _require(all(abs(actual - origin - local) <= 2e-6 for actual, origin, local in zip(position, callback, expected)),
                         "native body/cover vertices differ from registered geometry or callback translation")
                packed = words[offset + 3] & 0xffffffff
                rgba = tuple((packed >> shift) & 255 for shift in (0, 8, 16, 24))
                _require(_matches(rgba, _RGB[route, part]), "native vertex material differs from its body/cover input")
                colors.append(rgba)
                # The registered cover has source UVs through 1.01; an atlas-edge
                # sprite may therefore interpolate slightly beyond normalized 1.
                _require(all(0 <= _float_word(word) <= 1.01 for word in words[offset + 4:offset + 6]), "native sprite UV exceeds the registered interpolation bound")
                _light(words[offset + 6], "native vertex light")
            _require(len(set(colors)) == 1, "flat native face has inconsistent supplied material color")
    return words


def _callback(row, route, frame, owner, position, plan_index):
    common = {"frame", "route", "thread", "tileIdentity", "tileClass", "rendererClass", "hasFastRenderer", "registryMatches",
              "stackClasses", "worldIdentity", "worldMatches", "position", "bodyLightingPosition", "coverLightingPosition",
              "bodyCombinedLight", "coverCombinedLight", "destroyStage", "renderPass", "partialTicks", "alpha", "callback",
              "projection", "modelView", "viewport", "ownedStagingIdentity", "nativeWords", "bodyVertices", "coverVertices",
              "bodyPlanIdentity", "coverPlanIdentity", "atlasGeneration", "stateBefore", "stateAfter", "extraStateBefore", "extraStateAfter", "stateRestored"}
    fast_fields = {"borrowedIdentity", "singletonIdentity", "privateNativeBatch", "borrowedBefore", "borrowedAfter", "prefixBefore",
                   "prefixAfter", "appendedWords", "prefixPreserved", "suffixExact", "borrowedFormatPreserved"}
    _object(row, route + " callback", common | (fast_fields if route == "fast" else {"ownedVerticesAfterUpload"}))
    _integer(row["frame"], "callback frame", frame, frame)
    _integer(row["thread"], "callback owner", owner, owner)
    _require(row["route"] == route, "callback route was substituted")
    tile_class = _SCENE + ("$FastTile" if route == "fast" else "$NormalTile")
    renderer_class = _SCENE + ("$BatchRenderer" if route == "fast" else "$NormalRenderer")
    _require(row["tileClass"] == tile_class and row["rendererClass"] == renderer_class and row["hasFastRenderer"] is (route == "fast")
             and row["registryMatches"] is True and row["worldMatches"] is True, "native tile/renderer registry or owner differs")
    stack = row["stackClasses"]
    _require(type(stack) is list and 5 <= len(stack) <= 32 and all(type(value) is str and len(value) <= 256 for value in stack),
             "bounded actual dispatcher stack is required")
    _require(len(set(stack)) == len(stack), "native class stack must retain distinct entries")
    required = (_SCENE, renderer_class, "net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher",
                "net.minecraft.client.renderer.RenderGlobal", "net.minecraft.client.renderer.EntityRenderer")
    _require(all(value in stack for value in required), "callback lacks actual native world dispatcher witnesses")
    _require([stack.index(value) for value in required] == sorted(stack.index(value) for value in required), "native route stack ordering differs")
    for key in ("tileIdentity", "worldIdentity", "ownedStagingIdentity"):
        _integer(row[key], key, 1)
    _require(_position(row["position"], "tile position") == position and _position(row["bodyLightingPosition"], "body light position") == position,
             "native body lighting used another world position")
    _require(_position(row["coverLightingPosition"], "cover light position") == [position[0], position[1], position[2] - 1],
             "cover light did not use the actual north neighbor")
    for key in ("bodyCombinedLight", "coverCombinedLight"):
        _light(row[key], key)
    _integer(row["destroyStage"], "world destroy stage", -1, -1)
    _integer(row["renderPass"], "native render pass", 0, 0)
    _number(row["partialTicks"], "callback partial tick", 0, 1)
    _number(row["alpha"], "callback alpha", 1, 1)
    for key in ("projection", "modelView"):
        _vector(row[key], key, 16)
    viewport = [_integer(value, "viewport", 0, 4096) for value in _list(row["viewport"], "viewport", 4)]
    _require(viewport == [0, 0, 960, 540], "callback did not retain the full native world viewport")
    before = _state(row["stateBefore"], "stateBefore")
    _state(row["stateAfter"], "stateAfter")
    _state(row["extraStateBefore"], "extraStateBefore", True)
    _state(row["extraStateAfter"], "extraStateAfter", True)
    _require(row["stateRestored"] is True and row["stateBefore"] == row["stateAfter"] and row["extraStateBefore"] == row["extraStateAfter"],
             "native callback leaked GL/client-array state")
    for key in ("projection", "modelView", "viewport"):
        _require(before[key] == row[key], "projection evidence differs from actual native state: " + key)
    generation = _integer(row["atlasGeneration"], "plan generation", 1, 16)
    for part in ("body", "cover"):
        identity = _integer(row[part + "PlanIdentity"], part + " plan identity", 1)
        _require(plan_index.get((generation, route + "_" + part)) == identity, "callback plan differs from retired generation inventory")
    _require(row["bodyPlanIdentity"] != row["coverPlanIdentity"], "body and cover did not compose separate plans")
    words = _geometry(row, route)
    if route == "normal":
        _integer(row["ownedVerticesAfterUpload"], "ordinary upload retirement", 0, 0)
    else:
        for key in ("borrowedIdentity", "singletonIdentity"):
            _integer(row[key], key, 1)
        _require(len({row["borrowedIdentity"], row["singletonIdentity"], row["ownedStagingIdentity"]}) == 3
                 and row["privateNativeBatch"] is True, "fast callback did not borrow the actual private native batch")
        count = _integer(row["borrowedBefore"], "borrowed prefix vertices", 0, 4096)
        _integer(row["borrowedAfter"], "borrowed appended count", count + 48, count + 48)
        prefix = _words(row["prefixBefore"], "borrowed existing prefix", count * 7)
        _require(_words(row["prefixAfter"], "borrowed preserved prefix", count * 7) == prefix,
                 "fast callback changed a prior native batch contribution")
        _require(_words(row["appendedWords"], "borrowed exact suffix", 336) == words, "fast callback appended altered or translated staging vertices")
        for key in ("prefixPreserved", "suffixExact", "borrowedFormatPreserved"):
            _require(row[key] is True, "fast native append assertion differs: " + key)
    return row


def _multiply(matrix, vector):
    return [sum(matrix[column * 4 + row] * vector[column] for column in range(4)) for row in range(4)]


def _screen(callback, local, image):
    position = [callback["callback"][axis] + local[axis] for axis in range(3)] + [1]
    clip = _multiply(callback["projection"], _multiply(callback["modelView"], position))
    for value in clip:
        _number(value, "projected clip coordinate")
    _require(clip[3] > 0 and all(abs(value / clip[3]) <= 1 for value in clip[:3]), "sample is outside the native clip volume")
    vx, vy, width, height = callback["viewport"]
    x = math.floor(vx + (clip[0] / clip[3] + 1) * .5 * width)
    bottom_y = math.floor(vy + (clip[1] / clip[3] + 1) * .5 * height)
    y = image.height - 1 - bottom_y
    _require(x - 2 >= vx and x + 2 < vx + width and bottom_y - 2 >= vy and bottom_y + 2 < vy + height
             and 2 <= x < image.width - 2 and 2 <= y < image.height - 2, "sample patch leaves the native capture")
    return x, y


def _pixels(data, callbacks, phase, images):
    _object(data, "world pixels", {"name", "capture", "width", "height", "samples", "passed"})
    name = "tile_dispatch_" + phase
    path = "screenshots/surfaces-" + name + ".png"
    _require(data["name"] == name and data["capture"] == path and path in images, "world capture identity changed")
    image = images[path]
    _require((image.width, image.height) == (960, 540), "world capture dimensions changed")
    _integer(data["width"], "capture width", 960, 960)
    _integer(data["height"], "capture height", 540, 540)
    samples = _list(data["samples"], "actual world samples", 4)
    cases, centers = [], []
    for row, (route, part) in zip(samples, _RGB):
        _object(row, "native world patch", {"route", "part", "local", "screen", "expectedRgb", "rgba", "matchingPixels", "passed"})
        _require((row["route"], row["part"]) == (route, part), "native world patch is missing, duplicated or reordered")
        _require(_vector(row["local"], "sample local") == list(_POINT[part]), "sample does not cover the registered interior point")
        _require(_position(row["expectedRgb"], "sample material") == list(_RGB[route, part]), "sample changed its registered material")
        x, y = _screen(callbacks[route], _POINT[part], image)
        _require(_list(row["screen"], "sample screen", 2) == [x, y] and all(type(value) is int for value in row["screen"]),
                 "sample coordinates differ from independent native projection")
        actual = [list(image.rgba[((y + dy) * image.width + x + dx) * 4:((y + dy) * image.width + x + dx) * 4 + 4])
                  for dy in range(-2, 3) for dx in range(-2, 3)]
        for rgba in _list(row["rgba"], "sample RGBA patch", 25):
            for component in _list(rgba, "sample RGBA", 4):
                _integer(component, "sample channel", 0, 255)
        _require(row["rgba"] == actual, "sample patch differs from actual PNG bytes")
        matched = sum(_matches(rgba, _RGB[route, part]) for rgba in actual)
        _require(matched >= 21, "native world output lacks independently expected body/cover pixels")
        _integer(row["matchingPixels"], "matching actual pixels", matched, matched)
        _require(row["passed"] is True, "world sample assertion differs")
        centers.append((x, y))
        cases.append("tile_dispatch/" + phase + "/" + route + "/" + part)
    _require(all(abs(a[0] - b[0]) > 4 or abs(a[1] - b[1]) > 4 for index, a in enumerate(centers) for b in centers[index + 1:]),
             "body and cover samples must independently occupy separate native patches")
    _require(data["passed"] is True, "world capture assertion differs")
    return cases


def validate(data: dict, images: dict) -> dict:
    """Validate all eight native part cases and derive bounded ownership evidence."""
    fields = {"schema", "ownerThread", "normalPosition", "fastPosition", "frames", "plans", "plansCreated", "plansClosed",
              "worldAbsentAtRetirement", "normalStagingVerticesAtClose", "fastStagingVerticesAtClose", "atlasTextureBeforeClose",
              "atlasTextureAfterClose", "atlasAlive", "scope"}
    _object(data, "data", fields)
    _object(images, "images")
    _require(data["schema"] == "orthlib.coverage.tile-dispatch/1" and data["scope"] == SCOPE, "schema or bounded scope changed")
    owner = _integer(data["ownerThread"], "owner thread", 1, 2**63 - 1)
    normal_position, fast_position = _position(data["normalPosition"], "normal position"), _position(data["fastPosition"], "fast position")
    # CoverageClient fixes the world origin to (0,4,0); dispatch places the
    # two actual tiles at offsets (8,5,-8) and (11,5,-8).
    _require(normal_position == [8, 9, -8] and fast_position == [11, 9, -8], "native tiles changed their registered world positions")
    count = _integer(data["plansCreated"], "created plans", 4, 64)
    _require(count % 4 == 0, "plan generations must contain four separate compositions")
    _integer(data["plansClosed"], "retired plans", count, count)
    plan_index, identities = {}, set()
    for index, row in enumerate(_list(data["plans"], "retired plan inventory", count)):
        _object(row, "retired plan", {"generation", "kind", "identity", "quadCount", "usableBeforeClose", "usableAfterClose"})
        generation, kind = index // 4 + 1, _KINDS[index % 4]
        _integer(row["generation"], "retired generation", generation, generation)
        _require(row["kind"] == kind, "retired plan is missing, repeated or reordered")
        identity = _integer(row["identity"], "retired identity", 1)
        _require(identity not in identities, "retired plan identity is duplicated")
        identities.add(identity); plan_index[generation, kind] = identity
        _integer(row["quadCount"], "retired plan quad count", 6, 6)
        _require(row["usableBeforeClose"] is True and row["usableAfterClose"] is False, "plan retirement did not close an active generation")
    _require(data["worldAbsentAtRetirement"] is True and data["atlasAlive"] is True, "world retirement or borrowed atlas ownership failed")
    for key in ("normalStagingVerticesAtClose", "fastStagingVerticesAtClose"):
        _integer(data[key], key, 0, 0)
    atlas = _integer(data["atlasTextureBeforeClose"], "borrowed atlas", 1)
    _integer(data["atlasTextureAfterClose"], "preserved borrowed atlas", atlas, atlas)
    cases, rows = [], []
    previous_frame = 0
    for frame, phase in zip(_list(data["frames"], "native frames", 2), ("front", "repeat")):
        _object(frame, "native frame", {"frame", "normal", "fast", "normalCallbacks", "fastCallbacks", "afterBatch", "pixels"})
        number = _integer(frame["frame"], "increasing native frame", previous_frame + 1)
        previous_frame = number
        callbacks = {route: _callback(frame[route], route, number, owner, position, plan_index)
                     for route, position in (("normal", normal_position), ("fast", fast_position))}
        for route in callbacks:
            _integer(frame[route + "Callbacks"], "actual " + route + " callbacks", 1, 1)
        normal, fast = callbacks["normal"], callbacks["fast"]
        _require(normal["worldIdentity"] == fast["worldIdentity"] and normal["tileIdentity"] != fast["tileIdentity"], "native tile world identity differs")
        _require(normal["ownedStagingIdentity"] not in {fast["ownedStagingIdentity"], fast["borrowedIdentity"], fast["singletonIdentity"]}, "ordinary staging aliases native borrowed ownership")
        # The subsequent transparency scene reloads resources. Its later plan
        # generation must also retire, while these earlier captured callbacks
        # remain bound to their own still-live generation in plan_index.
        _require(normal["atlasGeneration"] == fast["atlasGeneration"] <= count // 4, "native callbacks used different or undeclared plan generations")
        _require(all(abs((fast["callback"][axis] - normal["callback"][axis]) - (3 if axis == 0 else 0)) <= 1e-7 for axis in range(3)),
                 "ordinary/fast callbacks do not share the actual world camera origin")
        _require(normal["partialTicks"] == fast["partialTicks"] and normal["projection"] == fast["projection"] and normal["modelView"] == fast["modelView"],
                 "native callbacks belong to different view frames")
        batch = _object(frame["afterBatch"], "consumed native batch", {"thread", "bufferIdentity", "vertices", "drawMode", "blockFormat", "partialTicks"})
        _integer(batch["thread"], "batch owner", owner, owner)
        _integer(batch["bufferIdentity"], "consumed buffer identity", fast["borrowedIdentity"], fast["borrowedIdentity"])
        _integer(batch["vertices"], "consumed batch vertices", 0, 0)
        _integer(batch["drawMode"], "native batch mode", 7, 7)
        _require(batch["blockFormat"] is True and _number(batch["partialTicks"], "batch partial tick", 0, 1) == fast["partialTicks"], "native batch format/frame differs")
        cases.extend(_pixels(frame["pixels"], callbacks, phase, images))
        rows.append(callbacks)
    for route in ("normal", "fast"):
        for key in ("tileIdentity", "worldIdentity", "ownedStagingIdentity", "bodyPlanIdentity", "coverPlanIdentity", "atlasGeneration"):
            _require(rows[0][route][key] == rows[1][route][key], "repeat frame substituted native route ownership: " + key)
    _require(rows[0]["fast"]["borrowedIdentity"] == rows[1]["fast"]["borrowedIdentity"], "repeat frame substituted the native batch buffer")
    _require(cases == list(CASE_IDS), "registered tile dispatch cases are incomplete")
    return {"cases": cases, "clientThreadId": owner, "worldIdentity": rows[0]["normal"]["worldIdentity"],
            "capturedPlanGeneration": rows[0]["normal"]["atlasGeneration"], "retiredPlanGenerations": count // 4,
            "nativeFrames": 2, "nativeCallbacks": 4, "nativeVertices": 192,
            "projectedPatches": 8, "patchSamples": 200, "plansRetired": count, "borrowedAtlasPreserved": True,
            "productionStagingPerformanceQualified": False, "donorCallbackOrderQualified": False, "ownerMigrationQualified": False,
            "scope": SCOPE}
