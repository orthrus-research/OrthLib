"""Independent semantic checks for the registered installed item-context fixture."""
from __future__ import annotations

import hashlib
import math
import struct

MODELS = ("machine", "pipe", "facade")
HOSTS = ("first_person", "third_person", "dropped")
CASES = ("gui", *(model + "_" + host for model in MODELS for host in HOSTS), "gui_reload")
TRANSFORMS = (
    "NONE", "THIRD_PERSON_LEFT_HAND", "THIRD_PERSON_RIGHT_HAND", "FIRST_PERSON_LEFT_HAND",
    "FIRST_PERSON_RIGHT_HAND", "HEAD", "GUI", "GROUND", "FIXED",
)
DATA_ARTIFACT = "data/items-contexts.json"
MATRIX_TOLERANCE = 2e-6
CHECKS = tuple("coverage_items_" + name for name in (
    "baked_attributes", "transform_matrix", "tint_provider", "tint_immutable", "builtin_dispatch", "builtin_fast",
    "builtin_invalid", "builtin_exception", "borrowed_cleanup", "next_unrelated", "actual_gui", "actual_first_person",
    "actual_third_person", "actual_dropped", "actual_inventory", "resource_reload", "plan_retirement", "borrowed_atlas",
    "context_empty", "gl_error"))
CAPTURE_NAMES = ("next_baseline", "tint_a", "next_tint_a", "tint_b", "next_tint_b",
    *(name for policy in ("builtin", "fast", "invalid", "exception") for name in ("fbo_" + policy, "next_" + policy)),
    *(name for case in CASES for name in (case, "next_" + case)))
CAPTURE_SHAPES = {"screenshots/items-" + name + ".png": [960, 540] if name in CASES else [256, 256]
                  for name in CAPTURE_NAMES}
BOUNDS = {"machine": (0.08, 0.08, 0.08, 0.92, 0.92, 0.92),
          "pipe": (0.3, 0.3, 0.0, 0.7, 0.7, 1.0), "facade": (0.05, 0.05, 0.42, 0.95, 0.95, 0.58)}
FACES = ("WEST", "EAST", "DOWN", "UP", "NORTH", "SOUTH")
NORMALS = {"WEST": (-1, 0, 0), "EAST": (1, 0, 0), "DOWN": (0, -1, 0),
           "UP": (0, 1, 0), "NORTH": (0, 0, -1), "SOUTH": (0, 0, 1)}
CAPTURE_FIELDS = {
    "width", "height", "foregroundPixels", "hash", "hashEncoding", "backgroundArgb", "completed",
    "exceptionObserved", "expectedFailureCaught", "exceptionType", "stateRestored", "clientArraysRestored",
    "lightingRestored", "zLevelBefore", "zLevelAfterNative", "zLevelRestored", "atlasFiltersBefore",
    "atlasFiltersAfter", "atlasFiltersRestored", "framebufferDeleted", "textureDeleted", "depthBufferDeleted",
    "clientArrayStateBefore", "clientArrayStateAfter",
}


def _object(value, context: str) -> dict:
    if not isinstance(value, dict):
        raise ValueError(context + " must be an object")
    return value


def _array(value, context: str, count: int | None = None) -> list:
    if not isinstance(value, list) or (count is not None and len(value) != count):
        raise ValueError(context + " has the wrong array shape")
    return value


def _integer(value, context: str, minimum: int = 0, maximum: int = 2**63 - 1) -> int:
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(context + " is outside its integer bound")
    return value


def _finite(value, context: str) -> float:
    if type(value) not in (int, float):
        raise ValueError(context + " must be finite numeric data")
    try:
        result = float(value)
    except OverflowError as error:
        raise ValueError(context + " is outside numeric bounds") from error
    if not math.isfinite(result):
        raise ValueError(context + " must be finite numeric data")
    return result


def _same(actual, expected, context: str) -> None:
    if type(actual) is not type(expected) or actual != expected:
        raise ValueError(context + " differs from the registered value")


def _f32(value: float) -> float:
    return struct.unpack("!f", struct.pack("!f", value))[0]


def _native_float(value, context: str) -> float:
    number = _finite(value, context)
    try:
        return _f32(number)
    except (OverflowError, struct.error) as error:
        raise ValueError(context + " is outside native float bounds") from error


def expected_matrix(transform: str, mirrored: bool) -> tuple[float, ...]:
    """Column-major OpenGL matrix from the frozen fixture input, using Java float rounding."""
    if transform not in TRANSFORMS or type(mirrored) is not bool:
        raise ValueError("Unknown item transform or mirroring mode")
    ordinal = TRANSFORMS.index(transform)
    scale = 1.0 if ordinal == 0 else _f32(_f32(0.35) + _f32(_f32(0.025) * ordinal))
    translation = [0.0, 0.0, 0.0] if ordinal == 0 else [
        _f32(_f32(coefficient) * ordinal) for coefficient in (0.01, 0.015, -0.005)]
    if mirrored:
        translation[0] = -translation[0]
    return (scale, 0.0, 0.0, 0.0, 0.0, scale, 0.0, 0.0,
            0.0, 0.0, scale, 0.0, *translation, 1.0)


def _matrix(actual, transform: str, mirrored: bool, context: str) -> None:
    values = _array(actual, context, 16)
    for index, (value, expected) in enumerate(zip(values, expected_matrix(transform, mirrored), strict=True)):
        if abs(_native_float(value, context + "." + str(index)) - expected) > MATRIX_TOLERANCE:
            raise ValueError(context + " differs from the independently derived transform")


def validate_transform_rows(value) -> list[dict]:
    """Require every model/context/mirroring row, including raw native matrix values."""
    rows = _array(value, "items.transforms", 54)
    expected = [(model, transform, mirrored) for model in MODELS for transform in TRANSFORMS
                for mirrored in (False, True)]
    seen = set()
    result = []
    fields = {"model", "transform", "ordinal", "leftHand", "actual", "expected", "maxError", "returnedSameModel"}
    for row in rows:
        row = _object(row, "items.transform")
        if set(row) != fields or type(row["leftHand"]) is not bool:
            raise ValueError("Item transform row fields or mirroring type differ")
        key = row["model"], row["transform"], row["leftHand"]
        if key not in expected or key in seen:
            raise ValueError("Missing, duplicated or unknown item transform case")
        seen.add(key)
        ordinal = TRANSFORMS.index(row["transform"])
        _same(row["ordinal"], ordinal, "items.transform.ordinal")
        _same(row["returnedSameModel"], True, "items.transform.returnedSameModel")
        _matrix(row["actual"], row["transform"], row["leftHand"], "items.transform.actual")
        _matrix(row["expected"], row["transform"], row["leftHand"], "items.transform.expected")
        if tuple(_native_float(value, "items.transform.expected") for value in row["expected"]) != expected_matrix(row["transform"], row["leftHand"]):
            raise ValueError("Native fixture expected matrix differs from its frozen inputs")
        actual_error = max(abs(_native_float(a, "items.transform.actual") - b) for a, b in zip(row["actual"],
            expected_matrix(row["transform"], row["leftHand"]), strict=True))
        reported_error = _finite(row["maxError"], "items.transform.maxError")
        if not 0 <= reported_error <= MATRIX_TOLERANCE or abs(reported_error - actual_error) > 1e-12:
            raise ValueError("Item transform error does not reconcile with its raw matrix")
        result.append({"model": key[0], "transform": key[1], "leftHand": key[2], "maximumError": actual_error})
    if seen != set(expected):
        raise ValueError("Item transform matrix did not cover all 54 registered rows")
    return result


def validate_transforms(value) -> dict:
    value = _object(value, "items.transforms")
    if set(value) != {"rows", "rowsCount", "maxError", "tolerance", "stateRestored", "returnedSameModels"}:
        raise ValueError("Transform summary fields differ")
    rows = validate_transform_rows(value["rows"])
    _same(value["rowsCount"], 54, "items.transforms.rowsCount")
    _same(value["stateRestored"], True, "items.transforms.stateRestored")
    _same(value["returnedSameModels"], True, "items.transforms.returnedSameModels")
    if _finite(value["tolerance"], "items.transforms.tolerance") != MATRIX_TOLERANCE:
        raise ValueError("Item transform tolerance changed")
    maximum = max(row["maximumError"] for row in rows)
    if abs(_finite(value["maxError"], "items.transforms.maxError") - maximum) > 1e-12:
        raise ValueError("Item matrix summary does not reconcile")
    return {"rows": 54, "maximumError": maximum, "tolerance": MATRIX_TOLERANCE}


def validate_tints(value) -> dict:
    value = _object(value, "items.tints")
    fields = {"rows", "callbacksDelta", "quadUnchanged", "vertexCounts", "allColorsMatch", "sourceQuadCount", "format", "byteOrder",
              "sourceRawBefore", "sourceRawAfter"}
    if set(value) != fields:
        raise ValueError("Tint summary fields differ")
    _same(value["sourceQuadCount"], 6, "items.tints.sourceQuadCount")
    _same(value["format"], "ITEM", "items.tints.format")
    _same(value["byteOrder"], "LITTLE_ENDIAN", "items.tints.byteOrder")
    for count in _array(value["vertexCounts"], "items.tints.vertexCounts", 2):
        _same(count, 24, "items.tints.vertexCounts")
    _same(value["quadUnchanged"], True, "items.tints.quadUnchanged")
    _same(value["allColorsMatch"], True, "items.tints.allColorsMatch")
    before = _array(value["sourceRawBefore"], "items.tints.sourceRawBefore", 6)
    after = _array(value["sourceRawAfter"], "items.tints.sourceRawAfter", 6)
    for left, right in zip(before, after, strict=True):
        left = _words(left, "items.tints.sourceRawBefore")
        right = _words(right, "items.tints.sourceRawAfter")
        _same(left, right, "items.tints.sourceRawUnchanged")
    callbacks = 0
    rows = _array(value["rows"], "items.tints.rows", 2)
    for row, argb in zip(rows, (0xff3791cd, 0xffd26327), strict=True):
        row = _object(row, "items.tint")
        if set(row) != {"logicalArgb", "expectedAbgr", "actualColorWords", "vertices", "callbacksDelta", "colorsMatch", "quadUnchanged"}:
            raise ValueError("Tint row fields differ")
        expected = (argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16)
        _same(row["logicalArgb"], argb, "items.tint.logicalArgb")
        _same(row["expectedAbgr"], expected, "items.tint.expectedAbgr")
        _same(row["vertices"], 24, "items.tint.vertices")
        _same(row["colorsMatch"], True, "items.tint.colorsMatch")
        _same(row["quadUnchanged"], True, "items.tint.quadUnchanged")
        words = _array(row["actualColorWords"], "items.tint.actualColorWords", 24)
        if any(type(word) is not int or word != expected for word in words):
            raise ValueError("Native ITEM tint channels differ from the logical input")
        callbacks += _integer(row["callbacksDelta"], "items.tint.callbacksDelta", 6, 6)
    _same(value["callbacksDelta"], callbacks, "items.tints.callbacksDelta")
    return {"logicalArgb": [0xff3791cd, 0xffd26327], "vertices": 48, "callbacks": callbacks}


def _words(value, context: str) -> list[int]:
    words = _array(value, context, 28)
    for word in words:
        _integer(word, context, -(2**31), 2**31 - 1)
    return words


def _word_float(value: int) -> float:
    result = struct.unpack("!f", struct.pack("!I", value & 0xffffffff))[0]
    if not math.isfinite(result):
        raise ValueError("Native ITEM vertex contains a nonfinite float")
    return result


def _signed(value: int, bits: int) -> int:
    value &= (1 << bits) - 1
    return value - (1 << bits) if value & (1 << (bits - 1)) else value


def _quad_hash(quads: list[list[int]]) -> int:
    result = 1
    for words in quads:
        item = 1
        for word in words:
            item = _signed(31 * item + word, 32)
        result = _signed(31 * result + item, 64)
    return result


def _corners(model: str, face: str) -> list[tuple[float, float, float]]:
    x0, y0, z0, x1, y1, z1 = BOUNDS[model]
    return {
        "WEST": [(x0, y0, z0), (x0, y0, z1), (x0, y1, z1), (x0, y1, z0)],
        "EAST": [(x1, y0, z0), (x1, y1, z0), (x1, y1, z1), (x1, y0, z1)],
        "DOWN": [(x0, y0, z0), (x1, y0, z0), (x1, y0, z1), (x0, y0, z1)],
        "UP": [(x0, y1, z0), (x0, y1, z1), (x1, y1, z1), (x1, y1, z0)],
        "NORTH": [(x0, y0, z0), (x0, y1, z0), (x1, y1, z0), (x1, y0, z0)],
        "SOUTH": [(x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)],
    }[face]


def validate_attributes(value) -> dict:
    value = _object(value, "items.attributes")
    if set(value) != {"models", "modelCount", "wordsPerVertex", "wordsPerQuad"}:
        raise ValueError("Native ITEM attribute summary fields differ")
    _same(value["modelCount"], 3, "items.attributes.modelCount")
    _same(value["wordsPerVertex"], 7, "items.attributes.wordsPerVertex")
    _same(value["wordsPerQuad"], 28, "items.attributes.wordsPerQuad")
    rows = _array(value["models"], "items.attributes.models", 3)
    hashes = {}
    for row, model in zip(rows, MODELS, strict=True):
        row = _object(row, "items.attributes.model")
        if set(row) != {"model", "quads", "vertices", "format", "finitePositions", "normals", "spriteUvs", "quadHash", "rawQuads"}:
            raise ValueError("Native ITEM attribute model fields differ")
        for field, expected in (("model", model), ("quads", 6), ("vertices", 24), ("format", "ITEM"),
                                ("finitePositions", True), ("normals", True), ("spriteUvs", True)):
            _same(row[field], expected, "items.attributes." + field)
        raw = _array(row["rawQuads"], "items.attributes.rawQuads", 6)
        all_words = []
        for quad, face in zip(raw, FACES, strict=True):
            quad = _object(quad, "items.attributes.quad")
            if set(quad) != {"face", "vertexWords", "spriteBounds"}:
                raise ValueError("Native ITEM quad fields differ")
            _same(quad["face"], face, "items.attributes.face")
            words = _words(quad["vertexWords"], "items.attributes.vertexWords")
            all_words.append(words)
            bounds = [_native_float(number, "items.attributes.spriteBounds") for number in
                      _array(quad["spriteBounds"], "items.attributes.spriteBounds", 4)]
            u0, u1, v0, v1 = bounds
            if not (0 <= u0 < u1 <= 1 and 0 <= v0 < v1 <= 1):
                raise ValueError("Native ITEM sprite bounds are invalid")
            normal = sum(((component * 127) & 255) << (axis * 8) for axis, component in enumerate(NORMALS[face]))
            for index, corner in enumerate(_corners(model, face)):
                vertex = words[index * 7:(index + 1) * 7]
                if tuple(_word_float(word) for word in vertex[:3]) != tuple(_f32(number) for number in corner):
                    raise ValueError("Native ITEM position differs from the independently declared model bounds")
                if vertex[3] != -1 or vertex[6] != normal:
                    raise ValueError("Native ITEM white color or packed outward normal differs")
                x, y, z = corner
                local_u, local_v = (z, 1 - y) if face in ("WEST", "EAST") else (x, z) if face in ("DOWN", "UP") else (x, 1 - y)
                if face in ("NORTH", "EAST"):  # U runs as the game's default face UVs do, left to right from outside
                    local_u = 1 - local_u
                expected_uv = (u0 + (u1 - u0) * local_u, v0 + (v1 - v0) * local_v)
                if any(abs(_word_float(word) - expected) > 1e-5 for word, expected in zip(vertex[4:6], expected_uv, strict=True)):
                    raise ValueError("Native ITEM UV corner differs from its declared sprite/local geometry")
        if row["quadHash"] != _quad_hash(all_words):
            raise ValueError("Native ITEM raw quad hash does not reconcile")
        hashes[model] = _integer(row["quadHash"], "items.attributes.quadHash", -(2**63), 2**63 - 1)
    return {"models": 3, "quads": 18, "vertices": 72, "quadHashes": hashes}


def _image(images: dict, path: str, shape: tuple[int, int]):
    if path not in images:
        raise ValueError("Missing decoded item capture: " + path)
    image = images[path]
    if (image.width, image.height) != shape or not isinstance(image.rgba, bytes) or len(image.rgba) != shape[0] * shape[1] * 4:
        raise ValueError("Decoded item capture shape differs: " + path)
    return image


def _pixel_hash(image) -> str:
    return hashlib.sha256(image.rgba).hexdigest()


def _client_arrays(value) -> dict:
    value = _object(value, "items.clientArrayState")
    fields = {"activeTexture", "arrayBuffer", "elementBuffer", "clientStackDepth"}
    fields.update("pointer:" + str(number) for number in (32910, 32911, 32912))
    fields.update("pointerBuffer:" + str(number) for number in (34966, 34967, 34968))
    fields.update("enabled:" + str(number) for number in (32884, 32885, 32886))
    fields.update("layout:" + str(number) for number in (32890, 32891, 32892, 32897, 32898, 32899, 32894, 32895))
    fields.update(prefix + str(unit) for unit in (33984, 33985) for prefix in
                  ("textureEnabled:", "textureSize:", "textureType:", "textureStride:", "texturePointer:", "texturePointerBuffer:"))
    if set(value) != fields:
        raise ValueError("Native item client-array snapshot omits or adds attributes")
    for key, field in value.items():
        if key.startswith(("enabled:", "textureEnabled:")):
            if type(field) is not bool:
                raise ValueError("Native client-array enable is not boolean")
        else:
            _integer(field, "items.clientArrayState." + key)
    _integer(value["activeTexture"], "items.clientArrayState.activeTexture", 33984, 34015)
    return value


def validate_capture(value, image, *, exception: bool = False, empty: bool = False, next_case: str | None = None,
                     baseline=None) -> dict:
    value = _object(value, "items.capture")
    fields = CAPTURE_FIELDS | ({"caseId", "baselineHash", "equal", "differingPixels"} if next_case is not None else set())
    if set(value) != fields or (image.width, image.height) != (256, 256):
        raise ValueError("Item capture fields or dimensions differ")
    for field in ("width", "height"):
        _same(value[field], 256, "items.capture." + field)
    _same(value["backgroundArgb"], 0xff1f2b3b, "items.capture.backgroundArgb")
    _same(value["hashEncoding"], "SHA-256 of top-left row-major RGBA bytes", "items.capture.hashEncoding")
    _same(value["hash"], _pixel_hash(image), "items.capture.hash")
    foreground = sum(any(abs(channel - background) > 1 for channel, background in zip(image.rgba[index:index + 3],
        (31, 43, 59), strict=True)) for index in range(0, len(image.rgba), 4))
    _same(value["foregroundPixels"], foreground, "items.capture.foregroundPixels")
    if (empty and foreground != 0) or (not empty and foreground <= 0):
        raise ValueError("Item capture foreground differs from the declared draw outcome")
    for field, expected in (("completed", not exception), ("exceptionObserved", exception), ("expectedFailureCaught", exception)):
        _same(value[field], expected, "items.capture." + field)
    exception_type = value["exceptionType"]
    if (not isinstance(exception_type, str) or len(exception_type) > 512
            or bool(exception_type) != exception):
        raise ValueError("Item capture exception type contradicts the outcome")
    if exception_type != ("net.minecraft.util.ReportedException" if exception else ""):
        raise ValueError("Controlled native item failure returned an unexpected outer exception")
    for field in ("stateRestored", "clientArraysRestored", "lightingRestored", "zLevelRestored",
                  "atlasFiltersRestored", "framebufferDeleted", "textureDeleted", "depthBufferDeleted"):
        _same(value[field], True, "items.capture." + field)
    before = _native_float(value["zLevelBefore"], "items.capture.zLevelBefore")
    after = _native_float(value["zLevelAfterNative"], "items.capture.zLevelAfterNative")
    if after != (_f32(before + 50.0) if exception else before):
        raise ValueError("Native GUI z-level outcome differs from the declared ordinary/injected path")
    filters_before = _array(value["atlasFiltersBefore"], "items.capture.atlasFiltersBefore", 2)
    filters_after = _array(value["atlasFiltersAfter"], "items.capture.atlasFiltersAfter", 2)
    if (type(filters_before[0]) is not int or filters_before[0] not in (9728, 9729, 9984, 9985, 9986, 9987)
            or type(filters_before[1]) is not int or filters_before[1] not in (9728, 9729)
            or filters_before != filters_after or any(type(number) is not int for number in filters_after)):
        raise ValueError("Native GUI item atlas filters were not restored")
    arrays_before = _client_arrays(value["clientArrayStateBefore"])
    arrays_after = _client_arrays(value["clientArrayStateAfter"])
    if arrays_before != arrays_after:
        raise ValueError("Native GUI item client-array state was not restored")
    if next_case is not None:
        if baseline is None or baseline.rgba != image.rgba:
            raise ValueError("Next unrelated native item differs from the original baseline pixels")
        _same(value["caseId"], next_case, "items.capture.caseId")
        _same(value["baselineHash"], _pixel_hash(baseline), "items.capture.baselineHash")
        _same(value["equal"], True, "items.capture.equal")
        _same(value["differingPixels"], 0, "items.capture.differingPixels")
    return {"hash": value["hash"], "foregroundPixels": foreground, "exceptionObserved": exception,
            "stateRestored": True, "ownedFramebufferRetired": True}


def _capture_path(name: str) -> str:
    return "screenshots/items-" + name + ".png"


def _expected_witnesses(model: str, host: str) -> tuple[set[tuple[str, str]], str]:
    prefix = "dev.orthlib.verification.coverage.items.ItemsScenario"
    if host == "gui":
        return {(kind, "GUI") for kind in (*MODELS, "builtin")}, prefix + "$ActualGuiScreen"
    if host == "dropped":
        return {(model, "GROUND")}, "net.minecraft.client.renderer.entity.RenderEntityItem"
    transform = "FIRST_PERSON_" if host == "first_person" else "THIRD_PERSON_"
    caller = "net.minecraft.client.renderer.ItemRenderer" if host == "first_person" else "net.minecraft.client.renderer.entity.layers.LayerHeldItem"
    return {(model, transform + side + "_HAND") for side in ("LEFT", "RIGHT")}, caller


def _gui_state(value) -> None:
    value = _object(value, "items.guiState")
    if set(value) != {"stateRestored", "lightingRestored", "clientArraysBefore", "clientArraysAfter",
                      "atlasFiltersBefore", "atlasFiltersAfter", "zLevelBefore", "zLevelAfter", "clean"}:
        raise ValueError("Native GUI state snapshot fields differ")
    for field in ("stateRestored", "lightingRestored", "clean"):
        _same(value[field], True, "items.guiState." + field)
    if _client_arrays(value["clientArraysBefore"]) != _client_arrays(value["clientArraysAfter"]):
        raise ValueError("Native GUI screen leaked client-array state")
    before = _array(value["atlasFiltersBefore"], "items.guiState.atlasFiltersBefore", 2)
    after = _array(value["atlasFiltersAfter"], "items.guiState.atlasFiltersAfter", 2)
    if (any(type(number) is not int for number in before + after) or before != after
            or before[0] not in (9728, 9729, 9984, 9985, 9986, 9987) or before[1] not in (9728, 9729)):
        raise ValueError("Native GUI screen leaked atlas filter state")
    if _native_float(value["zLevelBefore"], "items.guiState.zLevelBefore") != _native_float(value["zLevelAfter"], "items.guiState.zLevelAfter"):
        raise ValueError("Native GUI screen leaked renderer z level")


def validate_cases(value, images: dict, world: int, initial: int, final: int) -> list[str]:
    rows = _array(value, "items.cases", len(CASES))
    observed = []
    dropped_entities = set()
    previous_tick = previous_frame = 0
    for row, case in zip(rows, CASES, strict=True):
        row = _object(row, "items.case")
        gui = case in ("gui", "gui_reload")
        model = "all" if gui else case.split("_", 1)[0]
        host = "gui" if gui else case.split("_", 1)[1]
        fields = {"caseId", "model", "host", "cameraMode", "worldIdentity", "generation", "ticksWaited", "witnesses",
                  "mainHandItem", "offHandItem", "primaryHand", "playerPosition", "playerAngles", "entityId", "capture",
                  "width", "height", "hash", "pixelSamples"}
        if host == "dropped":
            fields |= {"entityClass", "entityItem", "entityPosition", "entityAge", "entityNoGravity"}
        if gui:
            fields |= {"guiState", "nativeGuiFrames"}
        if set(row) != fields:
            raise ValueError("Native item case fields differ")
        if gui:
            _integer(row["nativeGuiFrames"], "items.case.nativeGuiFrames", 24, 100000)
            _gui_state(row["guiState"])
        generation = final if case == "gui_reload" else initial
        for field, expected in (("caseId", case), ("model", model), ("host", host), ("worldIdentity", world),
                                ("generation", generation), ("cameraMode", 2 if host == "third_person" else 0),
                                ("primaryHand", "RIGHT"), ("width", 960), ("height", 540), ("capture", _capture_path(case))):
            _same(row[field], expected, "items.case." + field)
        _integer(row["ticksWaited"], "items.case.ticksWaited", 24, 400)
        held = "orthlib_coverage_probe:item_" + model if host in ("first_person", "third_person") else "empty"
        for hand in ("mainHandItem", "offHandItem"):
            _same(row[hand], held, "items.case." + hand)
        position = _array(row["playerPosition"], "items.case.playerPosition", 3)
        angles = _array(row["playerAngles"], "items.case.playerAngles", 2)
        if any(abs(_finite(a, "items.case.playerPosition") - e) > 0.1 for a, e in zip(position, (0.5, 5, -4.5), strict=True)):
            raise ValueError("Native item case player moved outside its controlled scene")
        expected_pitch = 5 if host == "dropped" or case == "gui_reload" else 0
        if any(abs(_finite(a, "items.case.playerAngles") - e) > 0.1 for a, e in zip(angles, (0, expected_pitch), strict=True)):
            raise ValueError("Native item camera direction differs from its scene")
        if host == "dropped":
            entity = _integer(row["entityId"], "items.case.entityId", 1, 2**31 - 1)
            if entity in dropped_entities:
                raise ValueError("Dropped item cases reused an entity identity")
            dropped_entities.add(entity)
            _same(row["entityClass"], "net.minecraft.entity.item.EntityItem", "items.case.entityClass")
            _same(row["entityItem"], "orthlib_coverage_probe:item_" + model, "items.case.entityItem")
            _same(row["entityNoGravity"], True, "items.case.entityNoGravity")
            _integer(row["entityAge"], "items.case.entityAge", -(2**31), 2**31 - 1)
            entity_position = _array(row["entityPosition"], "items.case.entityPosition", 3)
            if any(abs(_finite(a, "items.case.entityPosition") - e) > 0.1 for a, e in zip(entity_position, (0.5, 6.1, -1), strict=True)):
                raise ValueError("Native dropped item moved outside its controlled scene")
        else:
            _same(row["entityId"], -1, "items.case.entityId")
        expected_witnesses, caller = _expected_witnesses(model, host)
        witnesses = _array(row["witnesses"], "items.case.witnesses", len(expected_witnesses))
        seen = set()
        case_ticks, case_frames = [], []
        for witness in witnesses:
            witness = _object(witness, "items.case.witness")
            if set(witness) != {"model", "transform", "requiredClass", "stack", "tick", "frame", "generation", "ownerThread"}:
                raise ValueError("Native item witness fields differ")
            if not isinstance(witness["model"], str) or not isinstance(witness["transform"], str):
                raise ValueError("Native item witness identifiers must be strings")
            key = witness["model"], witness["transform"]
            if key not in expected_witnesses or key in seen:
                raise ValueError("Native item host lacks its distinct perspective witnesses")
            seen.add(key)
            _same(witness["requiredClass"], caller, "items.witness.requiredClass")
            _same(witness["generation"], generation, "items.witness.generation")
            _same(witness["ownerThread"], True, "items.witness.ownerThread")
            case_ticks.append(_integer(witness["tick"], "items.witness.tick", 1, 12000))
            case_frames.append(_integer(witness["frame"], "items.witness.frame", 1, 100000))
            stack = _array(witness["stack"], "items.witness.stack")
            if not 1 <= len(stack) <= 30:
                raise ValueError("Native item witness stack is empty or unbounded")
            classes = set()
            for frame in stack:
                frame = _object(frame, "items.witness.stack.frame")
                if set(frame) != {"class", "method"} or any(not isinstance(frame[key], str) or not 1 <= len(frame[key]) <= 512 for key in frame):
                    raise ValueError("Native item witness stack frame is malformed")
                classes.add(frame["class"])
            if caller not in classes or "dev.orthlib.verification.coverage.items.ItemsScenario" not in classes:
                raise ValueError("Enum-only transform calls do not prove the actual native item host")
        if seen != expected_witnesses:
            raise ValueError("Native item host witness inventory is incomplete")
        if min(case_ticks) < previous_tick or min(case_frames) <= previous_frame:
            raise ValueError("Native item host witness chronology contradicts the ordered scene sequence")
        previous_tick, previous_frame = max(case_ticks), max(case_frames)
        image = _image(images, row["capture"], (960, 540))
        _same(row["hash"], _pixel_hash(image), "items.case.hash")
        samples = _array(row["pixelSamples"], "items.case.pixelSamples", 9)
        coordinates = [(x, y) for y in (135, 270, 405) for x in (240, 480, 720)]
        for sample, (x, y) in zip(samples, coordinates, strict=True):
            sample = _object(sample, "items.case.pixelSample")
            if set(sample) != {"x", "y", "argb"}:
                raise ValueError("Native scene sample fields differ")
            _same(sample["x"], x, "items.case.pixelSample.x")
            _same(sample["y"], y, "items.case.pixelSample.y")
            offset = (y * image.width + x) * 4
            red, green, blue, alpha = image.rgba[offset:offset + 4]
            _same(sample["argb"], alpha << 24 | red << 16 | green << 8 | blue, "items.case.pixelSample.argb")
        observed.append(row["caseId"])
    return observed


def validate(profile: dict, scenario: dict, artifacts: dict[str, dict], images: dict) -> dict:
    """Reconcile the exact registered item scenes; this does not close the whole R3 matrix."""
    profile, scenario = _object(profile, "items.profile"), _object(scenario, "items.scenario")
    artifacts, images = _object(artifacts, "items.artifacts"), _object(images, "items.images")
    _same(profile.get("cases"), list(CASES), "items.profile.cases")
    profile_checks = _array(profile.get("checks"), "items.profile.checks")
    if any(not isinstance(check, str) for check in profile_checks) or not set(CHECKS) <= set(profile_checks):
        raise ValueError("Item profile omits required native checks")
    shapes = _object(profile.get("captureShapes"), "items.profile.captureShapes")
    if any(shapes.get(path) != shape for path, shape in CAPTURE_SHAPES.items()):
        raise ValueError("Item profile capture dimensions or inventory differ")
    if set(artifacts) != {DATA_ARTIFACT}:
        raise ValueError("Item data artifact inventory differs")
    data = _object(artifacts[DATA_ARTIFACT], "items.data")
    expected_fields = {"schemaVersion", "scope", "worldIdentity", "attributes", "initialGeneration", "baseline", "transforms", "tints",
        "builtin", "cases", "nextDraws", "ownedDraws", "finalGeneration", "guiFrames", "guiStateClean", "postReloadAttributes",
        "plansCreated", "plansClosed", "borrowedAtlasAlive", "worldRetired", "activeItemContextEmpty", "glError", "hashEncoding"}
    if set(data) != expected_fields:
        raise ValueError("Item data fields differ from the registered protocol")
    _same(data["schemaVersion"], 1, "items.schemaVersion")
    _same(data["scope"], "bounded native item routes; no consumer migration or full-pack qualification", "items.scope")
    _same(data["hashEncoding"], "SHA-256 of top-left row-major RGBA bytes", "items.hashEncoding")
    world = _integer(data["worldIdentity"], "items.worldIdentity", 0, 2**32 - 1)
    initial = _integer(data["initialGeneration"], "items.initialGeneration", 1, 2)
    final = _integer(data["finalGeneration"], "items.finalGeneration", initial + 1, initial + 1)
    plans = _integer(data["plansCreated"], "items.plansCreated", final * 4, final * 4)
    _same(data["plansClosed"], plans, "items.plansClosed")
    _integer(data["guiFrames"], "items.guiFrames", 48, 100000)
    for field in ("guiStateClean", "borrowedAtlasAlive", "worldRetired", "activeItemContextEmpty"):
        _same(data[field], True, "items." + field)
    _same(data["glError"], 0, "items.glError")
    attribute_summary = validate_attributes(data["attributes"])
    validate_attributes(data["postReloadAttributes"])
    transform_summary = validate_transforms(data["transforms"])
    tint_summary = validate_tints(data["tints"])
    facade_raw = [row["vertexWords"] for row in data["attributes"]["models"][2]["rawQuads"]]
    if data["tints"]["sourceRawBefore"] != facade_raw:
        raise ValueError("Tint evidence did not use the declared native facade mesh")
    cases = validate_cases(data["cases"], images, world, initial, final)
    _same(data["guiFrames"], sum(row["nativeGuiFrames"] for row in data["cases"] if row["host"] == "gui"), "items.guiFrames")
    owned_names = ("next_baseline", "tint_a", "tint_b", "fbo_builtin", "fbo_fast", "fbo_invalid", "fbo_exception")
    owned = _array(data["ownedDraws"], "items.ownedDraws", len(owned_names))
    captures = {}
    for row, name in zip(owned, owned_names, strict=True):
        row = _object(row, "items.ownedDraw")
        if set(row) != CAPTURE_FIELDS | {"capture"}:
            raise ValueError("Owned item capture fields differ")
        _same(row["capture"], _capture_path(name), "items.ownedDraw.capture")
        image = _image(images, row["capture"], (256, 256))
        result = validate_capture({key: value for key, value in row.items() if key != "capture"}, image,
            exception=name == "fbo_exception", empty=name == "fbo_invalid")
        captures[name] = result
    if data["baseline"] != owned[0]:
        raise ValueError("Next-item baseline does not match the original owned capture")
    if captures["fbo_builtin"]["foregroundPixels"] <= 100 or captures["fbo_fast"]["hash"] == captures["fbo_builtin"]["hash"]:
        raise ValueError("Optional built-in fast geometry lacks distinct visible output")
    if captures["tint_a"]["hash"] == captures["tint_b"]["hash"]:
        raise ValueError("Sequential native GUI tint draws have identical pixels")
    builtins = _array(data["builtin"], "items.builtin", 4)
    for row, policy, owned_row in zip(builtins, ("builtin", "fast", "invalid", "exception"), owned[3:], strict=True):
        row = _object(row, "items.builtin.row")
        extra = {"policy", "callsDelta", "fastDelta", "invalidDelta", "thrownDelta", "activeEmpty"}
        if set(row) != CAPTURE_FIELDS | {"capture"} | extra:
            raise ValueError("Built-in item policy fields differ")
        if {key: value for key, value in row.items() if key not in extra} != owned_row:
            raise ValueError("Built-in policy result does not match its actual captured draw")
        for key, expected in (("policy", policy), ("callsDelta", 1), ("fastDelta", int(policy == "fast")),
                              ("invalidDelta", int(policy == "invalid")), ("thrownDelta", int(policy == "exception")), ("activeEmpty", True)):
            _same(row[key], expected, "items.builtin." + key)
    next_cases = ("tint_a", "tint_b", "builtin", "fast", "invalid", "exception", *CASES)
    following = _array(data["nextDraws"], "items.nextDraws", len(next_cases))
    baseline_image = _image(images, _capture_path("next_baseline"), (256, 256))
    for row, case in zip(following, next_cases, strict=True):
        row = _object(row, "items.nextDraw")
        _same(row.get("capture"), _capture_path("next_" + case), "items.nextDraw.capture")
        image = _image(images, row["capture"], (256, 256))
        validate_capture({key: value for key, value in row.items() if key != "capture"}, image,
                         next_case=case, baseline=baseline_image)
    if set(scenario) != {"itemCases", "itemTransformRows", "itemPlansClosed", "itemModelGenerations"}:
        raise ValueError("Item scenario summary fields differ")
    for field, expected in (("itemCases", len(cases)), ("itemTransformRows", 54), ("itemPlansClosed", plans), ("itemModelGenerations", final)):
        _same(scenario[field], expected, "items.scenario." + field)
    return {"cases": cases, "actualNativeCases": len(cases), "transforms": transform_summary,
            "attributes": attribute_summary, "tints": tint_summary, "nextUnrelatedDraws": len(following),
            "ownedFramebufferDraws": len(owned) + len(following), "retiredPlans": plans,
            "screenshotsRequireVisualReview": True, "itemSilhouetteLocalizationClaimed": False,
            "stateEvidence": {"clientArraysAtlasFiltersAndZLevel": "raw before/after reconciliation",
                              "otherDeclaredGlAndLighting": "native fixture checks",
                              "nextUnrelatedPixels": "fixture-configured framebuffer comparison"},
            "arbitraryInheritedStateRestorationClaimed": False,
            "fullR3MatrixQualified": False, "consumerMigrationQualified": False}
