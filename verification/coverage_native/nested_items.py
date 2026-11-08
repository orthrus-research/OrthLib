"""Independent oracles for the supplemental native nested-item qualification."""
from __future__ import annotations

import math
import struct
import hashlib
import json
import importlib.util
from pathlib import Path
import re
import sys


# Supplying resources read from the exact selected client-extra.jar, independent
# of the runtime receipt. The fixture's own child model is bound separately.
HANDHELD_SHA256 = "8fe990d1c011429e27df2d49d35cf8571946370eac8d0fb7497aacede4ff20f5"
GENERATED_SHA256 = "84ddcde65b0fbd83fe26c94fd2dfbbe32e35458f5392aa1f5950781b395b2b99"
TRANSFORMS = ("NONE", "THIRD_PERSON_LEFT_HAND", "THIRD_PERSON_RIGHT_HAND",
              "FIRST_PERSON_LEFT_HAND", "FIRST_PERSON_RIGHT_HAND", "HEAD", "GUI", "GROUND", "FIXED")
MATRIX_TOLERANCE = 2e-6
SHELL_SHA256 = "99079bb164e85b2c4261d15fd650b7c51419513fca9982902f5bd7af7b83377e"
COLORS = {"red": (255, 32, 32), "blue": (32, 32, 255), "green": (32, 255, 32), "other": (31, 43, 59)}
GEOMETRY = {"z": .5, "doubleSided": True, "selectedRectangle": [.25, .25, .75, .75],
            "storedRectangles": [[.1, .1, .3, .9], [.7, .1, .9, .9], [.3, .1, .7, .3], [.3, .7, .7, .9]],
            "rectangleOrder": "minX,minY,maxX,maxY"}
_POINTS = {"center": [.5, .5, .5], "frame": [.2, .5, .5], "overlap": [.275, .5, .5]}
_TOOL_INPUTS = {
    "NONE": ((0, 0, 0), (0, 0, 0), 1),
    "THIRD_PERSON_LEFT_HAND": ((0, 90, -55), (0, 4, .5), .85),
    "THIRD_PERSON_RIGHT_HAND": ((0, -90, 55), (0, 4, .5), .85),
    "FIRST_PERSON_LEFT_HAND": ((0, 90, -25), (1.13, 3.2, 1.13), .68),
    "FIRST_PERSON_RIGHT_HAND": ((0, -90, 25), (1.13, 3.2, 1.13), .68),
    "HEAD": ((0, 180, 0), (0, 13, 7), 1),
    "GUI": ((0, 0, 0), (0, 0, 0), 1),
    "GROUND": ((0, 0, 0), (0, 2, 0), .5),
    "FIXED": ((0, 180, 0), (0, 0, 0), 1),
}

CASES = ("gui_empty", "gui_selected_a", "gui_selected_b", "first_person", "third_person", "dropped", "gui_reload")
FAULTS = ("override_failure", "post_selected_failure")
NATIVE_CASES = tuple("contexts/" + name for name in CASES) + tuple("faults/" + name for name in FAULTS)
ARTIFACT = "data/nested_items-contexts.json"
BUCKETS = ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST", "GENERAL")
PREFIX = "dev.orthlib.verification.coverage.items."


def _ordinary_items():
    name = "orthlib_nested_ordinary_items"
    if name not in sys.modules:
        spec = importlib.util.spec_from_file_location(name, Path(__file__).with_name("items.py"))
        value = importlib.util.module_from_spec(spec)
        sys.modules[name] = value
        spec.loader.exec_module(value)
    return sys.modules[name]


def _fields(value, names, label):
    value = _object(value, label)
    if set(value) != set(names):
        raise ValueError(label + " fields changed")
    return value


def _stack(value, item, selection=0, variant=0, fault=False):
    value = _fields(value, ("item", "count", "selection", "variant", "postSelectedFailure", "nbt", "nbtSha256"), "nested stack")
    for key, expected in (("item", item), ("count", 0 if item == "empty" else 1), ("selection", selection),
                          ("variant", variant), ("postSelectedFailure", fault)):
        _same(value[key], expected, "nested stack." + key)
    nbt = value["nbt"]
    if type(nbt) is not str or len(nbt) > 256:
        raise ValueError("Nested stack NBT is not bounded text")
    _same(value["nbtSha256"], hashlib.sha256(nbt.encode("utf-8")).hexdigest(), "nested stack NBT hash")
    expected = {} if item == "empty" else ({"selection": (selection, ""), "postSelectedFailure": (int(fault), "b")}
        if item.endswith(":nested_shell") else {"variant": (variant, "")})
    parsed = {}
    if nbt:
        if not nbt.startswith("{") or not nbt.endswith("}"):
            raise ValueError("Nested stack NBT is not the registered flat compound")
        for field in nbt[1:-1].split(","):
            match = re.fullmatch(r"(selection|variant|postSelectedFailure):(-?\d+)(b?)", field.strip())
            if not match or match[1] in parsed:
                raise ValueError("Nested stack NBT contains an unexpected or duplicate field")
            parsed[match[1]] = (int(match[2]), match[3])
    if parsed != expected or (item == "empty" and nbt != ""):
        raise ValueError("Nested stack facts disagree with its actual NBT")


def _generations(value, initial, final):
    rows = _array(value, final, "nested model generations")
    output, seen = {}, set()
    ids = ("storedOriginalModelId", "outerWrapperModelId", "selectedEntryModelId", "selectedAModelId", "selectedBModelId")
    for number, row in enumerate(rows, 1):
        _fields(row, (*ids, "generation", "storedRetainedModelId", "storedOriginalBuiltIn",
                      "storedRegisteredBeforeWrap", "outerRegisteredAfterWrap"), "nested generation")
        _same(row["generation"], number, "nested generation sequence")
        found = [_integer(row[key], 1, 2**31-1, "nested model identity") for key in ids]
        if len(set(found)) != 5 or seen.intersection(found):
            raise ValueError("Nested generations alias distinct owned model identities")
        seen.update(found)
        for key, expected in (("storedRetainedModelId", row["storedOriginalModelId"]), ("storedOriginalBuiltIn", False),
                              ("storedRegisteredBeforeWrap", True), ("outerRegisteredAfterWrap", True)):
            _same(row[key], expected, "nested retained model." + key)
        output[number] = row
    if final != initial + 1:
        raise ValueError("Nested actual reload must advance one model generation")
    return output


def _event_names(selection, failure):
    names = ["outer_enter"]
    if selection:
        names.append("override_enter")
        if failure == "override":
            return names + ["override_throw", "outer_finally"]
        names += ["override_return", "selected_begin"] + ["selected_quads"] * 7 + ["selected_end"]
        if failure == "post_selected":
            return names + ["post_selected_throw", "outer_finally"]
    return names + ["stored_begin"] + ["stored_quads"] * 7 + ["stored_end", "outer_finally"]


def _transaction(value, case, selection, transform, generation, frame, failure="none", host=None):
    fields = ("transactionId", "caseId", "transform", "threadId", "ownerThread", "generation", "drawFrame", "drawTick",
              "outerModelId", "storedModelId", "selectedModelId", "selection", "postSelectedFailure", "outerStackBefore",
              "outerStackAfter", "selectedStackBefore", "selectedStackAfter", "events", "contextEmpty", "completed",
              "exceptionStage", "innerPerspectiveCalls", "stateRestored", "lightingRestored", "clientArraysBefore",
              "clientArraysAfter", "components")
    value = _fields(value, fields, "nested transaction")
    _integer(value["transactionId"], 1, 2**63-1, "nested transaction id")
    owner = _integer(value["threadId"], 1, 2**63-1, "nested owner thread")
    selected_id = 0 if not selection or failure == "override" else generation["selectedAModelId" if selection == 1 else "selectedBModelId"]
    for key, expected in (("caseId", case), ("selection", selection), ("transform", transform),
                          ("generation", generation["generation"]), ("drawFrame", frame), ("ownerThread", True),
                          ("outerModelId", generation["outerWrapperModelId"]), ("storedModelId", generation["storedOriginalModelId"]),
                          ("selectedModelId", selected_id), ("postSelectedFailure", failure == "post_selected"),
                          ("contextEmpty", True), ("completed", failure == "none"), ("exceptionStage", failure),
                          ("innerPerspectiveCalls", 0), ("stateRestored", True), ("lightingRestored", True)):
        _same(value[key], expected, "nested transaction." + key)
    _integer(value["drawTick"], 0, 2**31-1, "nested draw tick")
    ordinary = _ordinary_items()
    if ordinary._client_arrays(value["clientArraysBefore"]) != ordinary._client_arrays(value["clientArraysAfter"]):
        raise ValueError("Nested composition leaked native client-array state")
    for moment in ("Before", "After"):
        _stack(value["outerStack" + moment], "orthlib_coverage_probe:nested_shell", selection=selection, fault=failure == "post_selected")
        _stack(value["selectedStack" + moment], "orthlib_coverage_probe:nested_selected" if selection else "empty", variant=selection)
    _same(value["outerStackBefore"], value["outerStackAfter"], "borrowed outer stack")
    _same(value["selectedStackBefore"], value["selectedStackAfter"], "borrowed selected stack")
    names = _event_names(selection, failure)
    events = _array(value["events"], len(names), "nested ordered events")
    role_indices = {"selected": 0, "stored": 0}
    for ordinal, (event, name) in enumerate(zip(events, names, strict=True), 1):
        extras = ("worldNull", "entityNull", "originalModelId", "selectedStack") if name == "override_enter" else (
            ("bucket", "quads", "nativeState") if name.endswith("_quads") else ())
        _fields(event, ("event", "sequence", "modelId", "nativeStack", *extras), "nested event")
        _same(event["event"], name, "nested event order")
        _same(event["sequence"], ordinal, "nested event sequence")
        model = generation["outerWrapperModelId"] if name.startswith("outer_") else generation["selectedEntryModelId"] if name in (
            "override_enter", "override_throw") else generation["storedOriginalModelId"] if name.startswith("stored_") else selected_id
        _same(event["modelId"], model, "nested event model identity")
        stack = event["nativeStack"]
        if type(stack) is not list or not 1 <= len(stack) <= 32:
            raise ValueError("Nested callback stack has no bounded native witness")
        for call in stack:
            _fields(call, ("class", "method"), "native stack frame")
            if any(type(call[key]) is not str or not 1 <= len(call[key]) <= 512 for key in call):
                raise ValueError("Nested callback stack frame is invalid")
        if name == "outer_enter" and host and not any(call["class"] == host for call in stack):
            raise ValueError("Nested draw did not originate in its registered native host")
        if name == "override_enter":
            for key, expected in (("worldNull", True), ("entityNull", True), ("originalModelId", generation["selectedEntryModelId"])):
                _same(event[key], expected, "nested override." + key)
            _stack(event["selectedStack"], "orthlib_coverage_probe:nested_selected", variant=selection)
        if name.endswith("_quads"):
            role = name.split("_", 1)[0]
            bucket = BUCKETS[role_indices[role]]
            role_indices[role] += 1
            _same(event["bucket"], bucket, "native item bucket order")
            _same(event["quads"], (2 if role == "selected" else 8) if bucket == "GENERAL" else 0, "native item bucket count")
            expected_state = {"lighting": False, "fog": False, "blend": False, "program": 0, "srgb": False,
                              "depthFunc": 515, "depthWrite": True, "lightmapTexture": False, "defaultTexture": False}
            _fields(event["nativeState"], expected_state, "native nested emission state")
            for key, expected in expected_state.items():
                _same(event["nativeState"][key], expected, "nested emission." + key)
            if not any(call["class"] == "net.minecraft.client.renderer.RenderItem" for call in stack):
                raise ValueError("Nested component bypassed the native item renderer")
    roles = ([] if failure == "override" else ["selected"] if failure == "post_selected" else
             ["selected", "stored"] if selection else ["stored"])
    components = _array(value["components"], len(roles), "nested emitted component matrices")
    for component, role in zip(components, roles, strict=True):
        _fields(component, ("role", "modelView", "projection", "viewport"), "nested component")
        _same(component["role"], role, "nested component order")
        _values(component["modelView"], 16, "nested component modelview")
        _values(component["projection"], 16, "nested component projection")
        for axis, number in enumerate(_array(component["viewport"], 4, "nested viewport")):
            _integer(number, 0 if axis < 2 else 1, 4096, "nested viewport component")
    return owner


def _number(value, label):
    if type(value) not in (int, float):
        raise ValueError(label + " must be numeric")
    try:
        result = float(value)
    except OverflowError as error:
        raise ValueError(label + " exceeds numeric bounds") from error
    if not math.isfinite(result):
        raise ValueError(label + " must be finite")
    return result


def _f32(value):
    value = _number(value, "native float")
    try:
        result = struct.unpack("!f", struct.pack("!f", value))[0]
    except (OverflowError, struct.error) as error:
        raise ValueError("Native float exceeds its bounds") from error
    if not math.isfinite(result):
        raise ValueError("Native float must be finite")
    return result


def _values(value, count, label):
    if type(value) is not list or len(value) != count:
        raise ValueError(label + " has the wrong shape")
    return [_number(component, label) for component in value]


def _object(value, label):
    if type(value) is not dict:
        raise ValueError(label + " must be an object")
    return value


def _array(value, count, label):
    if type(value) is not list or len(value) != count:
        raise ValueError(label + " has the wrong array shape")
    return value


def _integer(value, minimum, maximum, label):
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(label + " must be a bounded integer")
    return value


def _same(actual, expected, label):
    if type(actual) is not type(expected) or actual != expected:
        raise ValueError(label + " differs from the registered value")


def _near(actual, expected, label, tolerance=1e-10):
    if isinstance(expected, (list, tuple)):
        for found, wanted in zip(_array(actual, len(expected), label), expected, strict=True):
            _near(found, wanted, label, tolerance)
    elif abs(_number(actual, label) - expected) > tolerance:
        raise ValueError(label + " differs from independently calculated arithmetic")


def validate_resources(value):
    value = _object(value, "nested native resource chain")
    if set(value) != {"source", "encoding", "entries", "terminalParent"}:
        raise ValueError("Nested native resource fields changed")
    for key, wanted in (("source", "current Minecraft resource manager"), ("encoding", "UTF-8"), ("terminalParent", "builtin/generated")):
        _same(value[key], wanted, "nested resources." + key)
    specifications = (("orthlib_coverage_probe:models/item/nested_shell.json", SHELL_SHA256, "item/handheld"),
                      ("minecraft:models/item/handheld.json", HANDHELD_SHA256, "item/generated"),
                      ("minecraft:models/item/generated.json", GENERATED_SHA256, "builtin/generated"))
    for row, (resource, digest, parent) in zip(_array(value["entries"], 3, "native source entries"), specifications, strict=True):
        row = _object(row, "native resource entry")
        if set(row) != {"resource", "utf8", "sha256", "byteLength"}:
            raise ValueError("Native resource entry fields changed")
        _same(row["resource"], resource, "native resource name")
        if type(row["utf8"]) is not str:
            raise ValueError("Native resource bytes must be retained as UTF-8")
        try:
            raw = row["utf8"].encode("utf-8", "strict")
        except UnicodeError as error:
            raise ValueError("Invalid native resource UTF-8") from error
        _integer(row["byteLength"], 1, 65536, "native resource byte length")
        _same(row["byteLength"], len(raw), "native resource byte length")
        _same(row["sha256"], digest, "pinned native resource hash")
        _same(hashlib.sha256(raw).hexdigest(), digest, "retained native resource hash")
        if _object(json.loads(row["utf8"]), "native model JSON").get("parent") != parent:
            raise ValueError("Native handheld model parent changed")
    return {"resources": 3, "nativeHandheldTransformsQualified": True, "cclDefaultToolCompatibilityQualified": False}


def validate_transforms(value):
    value = _object(value, "nested native transforms")
    if set(value) != {"rows", "rowsCount", "matrixOrder", "stateRestored", "returnedSameModels", "oracle"}:
        raise ValueError("Nested transform fields changed")
    for key, wanted in (("rowsCount", 18), ("matrixOrder", "column-major"), ("stateRestored", True), ("returnedSameModels", True),
                        ("oracle", "independent collector derives transforms from retained native resource JSON")):
        _same(value[key], wanted, "nested transforms." + key)
    maximum = 0.
    for row, (transform, hand) in zip(_array(value["rows"], 18, "nested transform rows"),
                                     ((name, hand) for name in TRANSFORMS for hand in (False, True)), strict=True):
        row = _object(row, "native transform row")
        if set(row) != {"transform", "ordinal", "leftHand", "actual", "returnedSameModel", "returnedModelClass"}:
            raise ValueError("Native transform row fields changed")
        for key, wanted in (("transform", transform), ("ordinal", TRANSFORMS.index(transform)), ("leftHand", hand),
                            ("returnedSameModel", True), ("returnedModelClass", "dev.orthlib.verification.coverage.items.NestedItemModels$OuterModel")):
            _same(row[key], wanted, "nested transform." + key)
        actual = [_f32(component) for component in _values(row["actual"], 16, "native transform matrix")]
        error = max(abs(found - wanted) for found, wanted in zip(actual, expected_tool_matrix(transform, hand), strict=True))
        if error > MATRIX_TOLERANCE:
            raise ValueError("Native tool matrix differs from the pinned parent chain")
        maximum = max(maximum, error)
    return {"rows": 18, "maximumError": maximum, "tolerance": MATRIX_TOLERANCE}


def expected_tool_matrix(transform: str, left_hand: bool) -> tuple[float, ...]:
    """Independent T*Rx*Ry*Rz*S from the pinned native handheld parent chain.

    Source JSON translations are divided by sixteen in native float arithmetic.
    The supplied default perspective bridge exposes this direct TRS matrix. Its
    left-hand adjustment conjugates the complete matrix with an X reflection.
    Trigonometry here is independent double arithmetic; the registered absolute
    tolerance accommodates the native float quaternion/matrix implementation.
    """
    if type(transform) is not str or transform not in _TOOL_INPUTS or type(left_hand) is not bool:
        raise ValueError("Unknown native handheld transform or hand")
    rotation, translation, scale = _TOOL_INPUTS[transform]
    if rotation[0] != 0:
        raise ValueError("Pinned handheld source unexpectedly acquired an X rotation")
    y, z = (math.radians(_f32(angle)) for angle in rotation[1:])
    cy, sy, cz, sz = math.cos(y), math.sin(y), math.cos(z), math.sin(z)
    s = _f32(scale)
    tx, ty, tz = (_f32(_f32(coordinate) / 16) for coordinate in translation)
    matrix = [cy * cz * s, sz * s, -sy * cz * s, 0.,
              -cy * sz * s, cz * s, sy * sz * s, 0.,
              sy * s, 0., cy * s, 0., tx, ty, tz, 1.]
    if left_hand:
        for column in range(4):
            for row in range(4):
                if (column == 0) != (row == 0):
                    matrix[column * 4 + row] *= -1
    return tuple(matrix)


def project_point(point, model_view, projection, viewport, image_height):
    """Project a supplied local point into top-left PNG coordinates.

    Both matrices are column-major OpenGL values observed during the component
    draw. This helper does not infer the matrix from the screenshot it checks.
    """
    point = _values(point, 3, "component point") + [1.]
    model_view = [_f32(value) for value in _values(model_view, 16, "component modelview")]
    projection = [_f32(value) for value in _values(projection, 16, "component projection")]
    if type(viewport) is not list or len(viewport) != 4 or any(type(value) is not int for value in viewport):
        raise ValueError("Component viewport must contain four integers")
    x, y, width, height = viewport
    if not (0 <= x <= 16384 and 0 <= y <= 16384 and 1 <= width <= 16384 and 1 <= height <= 16384):
        raise ValueError("Component viewport exceeds its bounds")
    if type(image_height) is not int or not 1 <= image_height <= 16384 or y + height > image_height:
        raise ValueError("Component viewport does not fit its image")
    def multiply(matrix, vector):
        return [sum(matrix[column * 4 + row] * vector[column] for column in range(4)) for row in range(4)]
    clip = multiply(projection, multiply(model_view, point))
    if not all(math.isfinite(value) for value in clip) or clip[3] <= 1e-12:
        raise ValueError("Component sample is behind or on the camera plane")
    ndc = [value / clip[3] for value in clip[:3]]
    if any(not -1 <= value <= 1 for value in ndc):
        raise ValueError("Component sample is outside the observed clip volume")
    return x + (ndc[0] + 1) * width / 2, image_height - (y + (ndc[1] + 1) * height / 2)


def _projection(component, point, image):
    component = _object(component, "observed nested component")
    if set(component) != {"role", "modelView", "projection", "viewport"} or component["role"] not in ("selected", "stored"):
        raise ValueError("Nested component projection fields changed")
    _same(component["viewport"], [0, 0, image.width, image.height], "nested component viewport")
    project_point(point, component["modelView"], component["projection"], component["viewport"], image.height)
    def multiply(matrix, vector):
        return [sum(_f32(matrix[column * 4 + row]) * vector[column] for column in range(4)) for row in range(4)]
    clip = multiply(component["projection"], multiply(component["modelView"], [*point, 1.]))
    ndc = [coordinate / clip[3] for coordinate in clip[:3]]
    window = [(ndc[0] + 1) * image.width / 2, (ndc[1] + 1) * image.height / 2, (ndc[2] + 1) / 2]
    x, y = math.floor(window[0]), image.height - 1 - math.floor(window[1])
    if not 1 <= x < image.width - 1 or not 1 <= y < image.height - 1:
        raise ValueError("Nested interior sample lacks its registered 3x3 neighborhood")
    return clip, window, x, y


def _pixel(image, x, y):
    offset = (y * image.width + x) * 4
    return tuple(image.rgba[offset:offset + 4])


def _argb(pixel):
    r, g, b, a = pixel
    return a << 24 | r << 16 | g << 8 | b


def _classify(pixel):
    r, g, b, a = pixel
    if a >= 128:
        if r >= 160 and g <= 100 and b <= 100: return "red"
        if b >= 160 and r <= 100 and g <= 100: return "blue"
        if g >= 160 and r <= 100 and b <= 100: return "green"
    return "other"


def validate_regions(value, image, components, selection, mode):
    """Recompute projected pixels from native component matrices and fixed geometry."""
    value = _object(value, "nested composition regions")
    required = {"mode", "width", "height", "hash", "hashEncoding", "matrixOrder", "pixelConvention", "components", "samples",
                "selectedArgb", "storedArgb", "classCounts", "coloredPixelCount", "classification", "rgbTolerance", "backgroundRgb",
                "overlapAlignmentPixels", "overlapDepthError", "alignmentTolerancePixels", "depthTolerance", "matches", "geometry"}
    if set(value) != required or mode not in ("COMPLETE", "EMPTY", "SELECTED_ONLY", "NONE") or selection not in (0, 1, 2, 3):
        raise ValueError("Nested composition region fields or mode changed")
    selected_class = "blue" if selection == 2 else "red"
    for key, wanted in (("mode", mode), ("width", image.width), ("height", image.height),
                        ("hash", hashlib.sha256(image.rgba).hexdigest()), ("hashEncoding", "SHA-256 of top-left row-major RGBA bytes"),
                        ("matrixOrder", "column-major"), ("pixelConvention", "GL window coordinates; x=floor(windowX), top-left y=height-1-floor(windowY)"),
                        ("selectedArgb", 0xff2020ff if selection == 2 else 0xffff2020), ("storedArgb", 0xff20ff20),
                        ("rgbTolerance", 1), ("matches", True)):
        _same(value[key], wanted, "nested regions." + key)
    _same(value["geometry"], GEOMETRY, "nested geometry")
    _same(value["classification"], {"minimumAlpha": 128, "minimumStrongChannel": 160, "maximumOtherChannels": 100}, "nested classification")
    _same(value["backgroundRgb"], list(COLORS["other"]), "nested background")
    _near(value["alignmentTolerancePixels"], 1e-4, "nested alignment tolerance", 0)
    _near(value["depthTolerance"], 1e-7, "nested depth tolerance", 0)
    _same(value["components"], components, "nested actual component projection binding")
    roles = {"COMPLETE": ["selected", "stored"], "EMPTY": ["stored"], "SELECTED_ONLY": ["selected"], "NONE": []}[mode]
    if type(components) is not list or [component.get("role") for component in components] != roles:
        raise ValueError("Nested actual component order differs from its composition mode")
    by_role = dict(zip(roles, components, strict=True))
    counts = {key: 0 for key in COLORS}
    for offset in range(0, len(image.rgba), 4):
        counts[_classify(image.rgba[offset:offset + 4])] += 1
    observed_counts = _object(value["classCounts"], "nested pixel classes")
    if set(observed_counts) != set(counts):
        raise ValueError("Nested pixel classification inventory differs")
    for key, count in counts.items(): _same(observed_counts[key], count, "nested pixel class count")
    _same(value["coloredPixelCount"], sum(counts[key] for key in ("red", "green", "blue")), "nested colored pixel count")
    samples = _array(value["samples"], 0 if mode == "NONE" else 3, "nested projected samples")
    if mode == "NONE" and image.rgba != bytes((*COLORS["other"], 255)) * (image.width * image.height):
        raise ValueError("Override failure rendered pixels before a component could draw")
    alignment = depth_error = 0.
    for sample, name in zip(samples, _POINTS, strict=False):
        sample = _object(sample, "nested projected sample")
        wanted_class = ("other" if mode == "EMPTY" else selected_class) if name == "center" else (
            "other" if mode == "SELECTED_ONLY" and name == "frame" else selected_class if mode == "SELECTED_ONLY" else "green")
        role = ("selected" if "selected" in by_role else "stored") if name == "center" else ("stored" if "stored" in by_role else "selected")
        clip, window, x, y = _projection(by_role[role], _POINTS[name], image)
        pixel = _pixel(image, x, y)
        expected = COLORS[wanted_class]
        error = max(abs(pixel[channel] - expected[channel]) for channel in range(3))
        if error > 1 or pixel[3] != 255:
            raise ValueError("Nested actual interior pixel differs from the registered opaque composition")
        for key, wanted in (("name", name), ("point", _POINTS[name]), ("projectionRole", role), ("x", x), ("y", y),
                            ("inside", True), ("argb", _argb(pixel)), ("classification", _classify(pixel)),
                            ("expectedClassification", wanted_class), ("expectedRgb", list(expected)), ("maxRgbError", error),
                            ("rgbTolerance", 1), ("matches", True), ("matchingNeighborhoodPixels", 9)):
            _same(sample.get(key), wanted, "nested sample." + key)
        _near(sample.get("clip"), clip, "nested sample clip")
        _near(sample.get("window"), window, "nested sample window")
        for neighbor, (nx, ny) in zip(_array(sample.get("neighborhood"), 9, "nested sample neighborhood"),
                                      ((nx, ny) for ny in range(y - 1, y + 2) for nx in range(x - 1, x + 2)), strict=True):
            neighbor = _object(neighbor, "nested sample neighbor")
            raw = _pixel(image, nx, ny)
            delta = max(abs(raw[channel] - expected[channel]) for channel in range(3))
            if delta > 1 or raw[3] != 255:
                raise ValueError("Nested interior neighborhood does not match its independently projected color")
            for key, wanted in (("x", nx), ("y", ny), ("argb", _argb(raw)), ("classification", _classify(raw)), ("maxRgbError", delta)):
                _same(neighbor.get(key), wanted, "nested neighbor." + key)
    if mode == "COMPLETE":
        _, first, _, _ = _projection(by_role["selected"], _POINTS["overlap"], image)
        _, second, _, _ = _projection(by_role["stored"], _POINTS["overlap"], image)
        alignment = max(abs(first[axis] - second[axis]) for axis in (0, 1))
        depth_error = abs(first[2] - second[2])
        if alignment > 1e-4 or depth_error > 1e-7:
            raise ValueError("Nested overlap lacks coplanarity or matching projected geometry")
    _near(value["overlapAlignmentPixels"], alignment, "nested component alignment")
    _near(value["overlapDepthError"], depth_error, "nested component coplanarity")
    return {"mode": mode, "projectedInteriorSamples": len(samples), "neighborhoodPixels": len(samples) * 9,
            "textureParityQualified": False}


def _definitions(value, generations):
    value = _fields(value, ("models", "selectedBounds", "storedBounds", "policy"), "nested definitions")
    _same(value["policy"], "opaque unlit untextured coplanar component composition; not texture parity", "nested definition scope")
    _near(value["selectedBounds"], [.25, .25, .5, .75, .75, .5], "selected bounds", 0)
    pieces = GEOMETRY["storedRectangles"]
    _near(value["storedBounds"], [[a, b, .5, c, d, .5] for a, b, c, d in pieces], "stored bounds", 0)
    rows = _array(value["models"], len(generations) * 3, "nested model definitions")
    for offset, generation in enumerate(generations.values()):
        for slot, (key, role, argb) in enumerate((("storedOriginalModelId", "stored", 0xff20ff20),
                ("selectedAModelId", "selected", 0xffff2020), ("selectedBModelId", "selected", 0xff2020ff))):
            row = _fields(rows[offset * 3 + slot], ("generation", "modelId", "role", "argb", "quads"), "nested model")
            for field, expected in (("generation", generation["generation"]), ("modelId", generation[key]),
                                    ("role", role), ("argb", argb - 2**32)):
                _same(row[field], expected, "nested model." + field)
            bounds = pieces if role == "stored" else [GEOMETRY["selectedRectangle"]]
            quads = _array(row["quads"], len(bounds) * 2, "nested native quads")
            for index, (low_x, low_y, high_x, high_y) in enumerate(bounds):
                vertices = ((low_x, low_y), (high_x, low_y), (high_x, high_y), (low_x, high_y))
                for reverse in (False, True):
                    quad = _fields(quads[index * 2 + int(reverse)], ("face", "words", "tint", "diffuse"), "nested native quad")
                    for field, expected in (("face", "NORTH" if reverse else "SOUTH"), ("tint", -1), ("diffuse", False)):
                        _same(quad[field], expected, "nested native quad." + field)
                    words = _array(quad["words"], 28, "nested ITEM words")
                    for word in words:
                        _integer(word, -(2**31), 2**31-1, "native signed word")
                    order = (0, 3, 2, 1) if reverse else (0, 1, 2, 3)
                    rgba = (argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16)
                    normal = 0x810000 if reverse else 0x7f0000
                    for vertex, original in enumerate(order):
                        chunk = words[vertex * 7:(vertex + 1) * 7]
                        position = [struct.unpack('<f', struct.pack('<I', word & 0xffffffff))[0] for word in chunk[:3]]
                        _near(position, [_f32(vertices[original][0]), _f32(vertices[original][1]), .5], "native component position", 0)
                        _same(chunk[3] & 0xffffffff, rgba, "native component color")
                        _same(chunk[6], normal, "native component normal and padding")
                        for word in chunk[4:6]:
                            uv = struct.unpack('<f', struct.pack('<I', word & 0xffffffff))[0]
                            if not math.isfinite(uv) or not 0 <= uv <= 1:
                                raise ValueError("Nested native UV escaped its borrowed atlas")
    return {"models": len(rows), "quads": len(generations) * 12, "textureParityQualified": False}


def _capture_name(name):
    return "screenshots/nested_items-" + name + ".png"


def metadata():
    captures = [_capture_name("next_baseline")]
    for name in (*FAULTS, *CASES):
        captures.extend((_capture_name(name), _capture_name("next_" + name)))
    captures.append("screenshots/main-menu.png")
    shapes = {path: ([960, 540] if path == "screenshots/main-menu.png" or path in {_capture_name(name) for name in CASES}
                     else [256, 256]) for path in captures}
    return {"cases": list(NATIVE_CASES), "screenshots": captures, "captureShapes": shapes, "artifacts": [ARTIFACT]}


def _image_evidence(row, image):
    _fields(row, ("capture", "width", "height", "hash", "pixelSamples"), "nested host image")
    for key, expected in (("width", image.width), ("height", image.height), ("hash", hashlib.sha256(image.rgba).hexdigest())):
        _same(row[key], expected, "nested image." + key)
    points = [(x, y) for y in (image.height // 4, image.height // 2, image.height * 3 // 4)
              for x in (image.width // 4, image.width // 2, image.width * 3 // 4)]
    for sample, (x, y) in zip(_array(row["pixelSamples"], 9, "host image samples"), points, strict=True):
        _fields(sample, ("x", "y", "argb"), "host image sample")
        for key, expected in (("x", x), ("y", y), ("argb", _argb(_pixel(image, x, y)))):
            _same(sample[key], expected, "host image sample." + key)


def validate(profile, scenario, artifacts, images):
    """Validate C08's native composition; transparent-item C13 remains separate."""
    meta = metadata()
    for key in ("cases", "screenshots", "captureShapes", "artifacts"):
        _same(profile.get(key), meta[key], "nested profile." + key)
    _fields(artifacts, (ARTIFACT,), "nested data inventory")
    data = _fields(artifacts[ARTIFACT], ("schemaVersion", "scope", "worldIdentity", "initialGeneration", "resources",
        "transforms", "definitions", "baseline", "cases", "faults", "nextDraws", "finalGeneration", "generations",
        "guiFrames", "guiStateClean", "plansCreated", "plansClosed", "borrowedAtlasAlive", "worldRetired",
        "activeContextEmpty", "glError", "hashEncoding"), "nested context data")
    _same(data["schemaVersion"], 1, "nested schema")
    _same(data["scope"], "native nested item override and retained-model composition; GUI pixel regions and actual host routes; no owner selection policy or CCL transform compatibility claim", "nested scope")
    _same(data["hashEncoding"], "SHA-256 of top-left row-major RGBA bytes", "nested pixel encoding")
    initial = _integer(data["initialGeneration"], 1, 2, "initial nested generation")
    final = _integer(data["finalGeneration"], initial + 1, initial + 1, "reloaded nested generation")
    world = _integer(data["worldIdentity"], 0, 2**32-1, "nested world identity")
    generations = _generations(data["generations"], initial, final)
    resources = validate_resources(data["resources"])
    transforms = validate_transforms(data["transforms"])
    definitions = _definitions(data["definitions"], generations)
    ordinary = _ordinary_items()
    if set(images) != set(meta["screenshots"]):
        raise ValueError("Nested image inventory differs from the registered native cases")
    for name, shape in meta["captureShapes"].items():
        _same([images[name].width, images[name].height], shape, "nested image dimensions")
    baseline_name = _capture_name("next_baseline")
    _same(data["baseline"].get("capture"), baseline_name, "nested baseline path")
    ordinary.validate_capture({key: value for key, value in data["baseline"].items() if key != "capture"}, images[baseline_name])
    owners, ids = set(), set()
    gui_frames, previous_frame, previous_tick = 0, -1, -1
    for index, row in enumerate(_array(data["cases"], len(CASES), "nested host cases")):
        name = CASES[index]
        host = "gui" if name.startswith("gui_") else name
        expected_fields = {"caseId", "host", "selection", "capturePhase", "captureFrame", "captureTick", "generation",
            "cameraMode", "ticksWaited", "worldIdentity", "mainHandItem", "offHandItem", "primaryHand", "playerPosition",
            "playerAngles", "transactions", "entityId", "capture"}
        if host == "gui": expected_fields.update(("nativeGuiFrames", "guiState", "regions"))
        if host == "dropped": expected_fields.update(("entityClass", "entityItem", "entityPosition", "entityAge", "entityNoGravity"))
        _fields(row, expected_fields, "nested host case")
        selection = 0 if index == 0 else 2 if index in (2, 6) else 1
        generation = final if name == "gui_reload" else initial
        for key, expected in (("caseId", name), ("host", host), ("selection", selection), ("capturePhase", "actual_native_frame"),
                              ("generation", generation), ("worldIdentity", world), ("primaryHand", "RIGHT"),
                              ("cameraMode", 2 if host == "third_person" else 0)):
            _same(row[key], expected, "nested host." + key)
        frame = _integer(row["captureFrame"], 1, 2**31-1, "nested capture frame")
        _integer(row["captureTick"], 0, 2**31-1, "nested capture tick")
        if frame <= previous_frame or row["captureTick"] <= previous_tick:
            raise ValueError("Nested host captures did not advance in registered order")
        previous_frame, previous_tick = frame, row["captureTick"]
        _integer(row["ticksWaited"], 24, 400, "nested host settle ticks")
        _near(row["playerPosition"], [.5, 5, -4.5], "nested host player pose", .1)
        _near(row["playerAngles"], [0, 5 if host == "dropped" or name == "gui_reload" else 0], "nested host player angles", 0)
        held = "orthlib_coverage_probe:nested_shell" if host in ("first_person", "third_person") else "empty"
        for key in ("mainHandItem", "offHandItem"): _same(row[key], held, "nested held stack")
        transforms_for_host, native_host = {
            "gui": (("GUI",), PREFIX + "NestedItemsScenario$ActualGuiScreen"),
            "first_person": (("FIRST_PERSON_RIGHT_HAND", "FIRST_PERSON_LEFT_HAND"), "net.minecraft.client.renderer.ItemRenderer"),
            "third_person": (("THIRD_PERSON_RIGHT_HAND", "THIRD_PERSON_LEFT_HAND"), "net.minecraft.client.renderer.entity.layers.LayerHeldItem"),
            "dropped": (("GROUND",), "net.minecraft.client.renderer.entity.RenderEntityItem")}[host]
        traces = _array(row["transactions"], len(transforms_for_host), "nested actual host transactions")
        for trace, transform in zip(traces, transforms_for_host, strict=True):
            owners.add(_transaction(trace, name, selection, transform, generations[generation], frame - 1, host=native_host))
            if trace["drawTick"] > row["captureTick"] or trace["transactionId"] in ids:
                raise ValueError("Nested host reused a transaction or captured a future tick")
            ids.add(trace["transactionId"])
        path = _capture_name(name)
        _same(row["capture"].get("capture"), path, "nested host image path")
        _image_evidence(row["capture"], images[path])
        if host == "gui":
            gui_frames += _integer(row["nativeGuiFrames"], 24, 4096, "nested native GUI frames")
            ordinary._gui_state(row["guiState"])
            validate_regions(row["regions"], images[path], traces[0]["components"], selection, "EMPTY" if not selection else "COMPLETE")
        if host == "dropped":
            _integer(row["entityId"], 1, 2**31-1, "nested dropped entity id")
            for key, expected in (("entityClass", "net.minecraft.entity.item.EntityItem"),
                                  ("entityItem", "orthlib_coverage_probe:nested_shell"), ("entityNoGravity", True)):
                _same(row[key], expected, "nested dropped." + key)
            _near(row["entityPosition"], [.5, 6.1, -1], "nested dropped position", 1e-6)
            # The server's native setNoDespawn starts at -6000; the client
            # creates its separately observed entity through the spawn packet.
            _integer(row["entityAge"], -6000, 10000, "nested dropped age")
        else:
            _same(row["entityId"], -1, "nested absent dropped entity")
    for index, row in enumerate(_array(data["faults"], 2, "nested native faults")):
        _fields(row, ("caseId", "selection", "postSelectedFailure", "capturePhase", "captureFrame", "capture", "transaction", "regions"), "nested fault")
        name, selection, failure, mode = (FAULTS[0], 3, "override", "NONE") if index == 0 else (FAULTS[1], 1, "post_selected", "SELECTED_ONLY")
        for key, expected in (("caseId", name), ("selection", selection), ("postSelectedFailure", bool(index)), ("capturePhase", "direct_owned_fbo")):
            _same(row[key], expected, "nested fault." + key)
        frame = _integer(row["captureFrame"], 0, 2**31-1, "nested fault frame")
        trace = row["transaction"]
        owners.add(_transaction(trace, name, selection, "GUI", generations[initial], frame, failure))
        if trace["transactionId"] in ids: raise ValueError("Nested fault reused a native host transaction")
        ids.add(trace["transactionId"])
        path = _capture_name(name)
        _same(row["capture"].get("capture"), path, "nested fault image path")
        ordinary.validate_capture({key: value for key, value in row["capture"].items() if key != "capture"}, images[path],
                                  exception=True, empty=index == 0)
        validate_regions(row["regions"], images[path], trace["components"], selection, mode)
    for row, name in zip(_array(data["nextDraws"], 9, "nested next-item comparisons"), (*FAULTS, *CASES), strict=True):
        path = _capture_name("next_" + name)
        _same(row.get("capture"), path, "nested next-item path")
        ordinary.validate_capture({key: value for key, value in row.items() if key != "capture"}, images[path],
                                  next_case=name, baseline=images[baseline_name])
    if len(owners) != 1 or len(ids) != 11:
        raise ValueError("Nested callbacks did not retain one owner and eleven distinct native transactions")
    for key in ("guiStateClean", "borrowedAtlasAlive", "worldRetired", "activeContextEmpty"):
        _same(data[key], True, "nested final." + key)
    for key in ("plansCreated", "plansClosed"): _same(data[key], final * 3, "nested owned plan ledger")
    _same(data["glError"], 0, "nested final GL error")
    _same(data["guiFrames"], gui_frames, "nested actual GUI frame ledger")
    for key, expected in (("nestedCases", 7), ("nestedFaults", 2), ("nestedTransformRows", 18),
                          ("nestedPlansClosed", final * 3), ("nestedModelGenerations", final)):
        _same(scenario.get(key), expected, "nested observation." + key)
    return {"cases": list(NATIVE_CASES), "clientThreadId": owners.pop(), "actualHostCases": 7, "actualTransactions": 11,
            "overrideFailures": 1, "postSelectedFailures": 1, "unchangedNextItemComparisons": 9,
            "resources": resources, "transforms": transforms, "definitions": definitions,
            "guiCompositionPixelOracle": True, "textureParityQualified": False, "itemTransparencyQualified": False,
            "ownerSelectionPolicyQualified": False, "cclDefaultToolCompatibilityQualified": False, "completeR3MatrixQualified": False}
