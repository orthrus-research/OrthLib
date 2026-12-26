"""C07: explicit native dispatcher failures and the immediately following world frames.

Failure calls execute after world rendering through the public native dispatcher.
Recovery is separately witnessed in automatic RenderGlobal traversal. These are
consumer-owned staging/cleanup cases, not native renderer transactions.
"""
from __future__ import annotations

import importlib.util
import json
from pathlib import Path


_SPEC = importlib.util.spec_from_file_location("tile_failures_dispatch_math", Path(__file__).with_name("tile_dispatch.py"))
dispatch = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(dispatch)

CASES = ("normal_body", "normal_cover", "fast_body", "fast_cover")
DATA = "data/tile_failures-tile_failures.json"
CHECKS = ("coverage_tile_failures_native_tiles",) + tuple(
    "coverage_tile_failures_" + case + "_" + suffix for case in CASES for suffix in
    ("dispatch", "stage", "prefix", "state", "batch", "recovery_callbacks", "recovery_geometry", "recovery_pixels", "recovery_state")) \
    + ("coverage_tile_failures_plans_retired", "coverage_tile_failures_atlas_borrowed")
REQUIRED_CLASSES = tuple("dev.orthlib.verification.coverage.tilefailures." + name for name in
                         ("TileFailuresScenario", "FailureModels", "FailurePixels", "BatchLightingState"))
SCOPE = ("Four explicit public native dispatcher failure calls; four subsequent automatic world recovery frames. "
         "Consumer staging prevents partial append, native dispatcher owns batch lifecycle. No native transactional renderer or owner migration claim.")
OBSERVED_SCOPE = ("Explicit public dispatcher failure calls after world rendering; the following automatic RenderGlobal frame separately proves "
                  "ordinary/FastTESR recovery. Consumer-owned staging, not native transaction support.")
SCENE = REQUIRED_CLASSES[0]
DISPATCHER = "net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher"
_POSITIONS = {"normal": [8,9,-8], "fast": [11,9,-8], "prefix": [8,9,-12]}
_KINDS = ("normal_body", "normal_cover", "fast_body", "fast_cover")
_BASE_FIELDS = {"frame", "route", "thread", "tileIdentity", "tileClass", "rendererClass", "hasFastRenderer", "registryMatches",
                "stack", "stackClasses", "worldIdentity", "worldMatches", "position", "bodyLightingPosition", "coverLightingPosition",
                "bodyCombinedLight", "coverCombinedLight", "destroyStage", "renderPass", "partialTicks", "alpha", "callback",
                "projection", "modelView", "viewport", "ownedStagingIdentity"}
_PLAN_FIELDS = {"bodyPlanIdentity", "coverPlanIdentity", "atlasGeneration"}
_EMISSION_FIELDS = _PLAN_FIELDS | {"nativeWords", "bodyVertices", "coverVertices"}
_STATE_FIELDS = {"stateBefore", "stateAfter", "extraStateBefore", "extraStateAfter", "stateRestored"}
_CLEANUP_FIELDS = {"stagingVerticesAfterCleanup", "stagingWordsAfterCleanup"}
_BORROWED_FIELDS = {"borrowedIdentity", "singletonIdentity", "privateNativeBatch", "borrowedBefore", "borrowedAfter", "prefixBefore",
                    "prefixAfter", "appendedWords", "prefixPreserved", "suffixExact", "borrowedFormatPreserved"}
_FAILURE_FIELDS = {"failurePoint", "stagingVerticesAtFailure", "stagingWordsAtFailure", "stagingBodyVerticesAtFailure",
                   "stagingCoverVerticesAtFailure", "stateAtFailure", "extraStateAtFailure"}


def capture(case):
    return "screenshots/tile_failures-recovery_" + case + ".png"


def metadata():
    shapes = {capture(case): [960,540] for case in CASES}
    shapes["screenshots/main-menu.png"] = [960,540]
    return {"cases": list(CASES), "screenshots": list(shapes), "captureShapes": shapes, "artifacts": [DATA]}


def _require(condition, label):
    if not condition:
        raise ValueError("Tile failures: " + label)


def _fields(value, fields, label):
    _require(type(value) is dict and set(value) == set(fields), label + " field inventory differs")
    return value


def _same(actual, expected, label):
    try:
        equal = json.dumps(actual, sort_keys=True, allow_nan=False) == json.dumps(expected, sort_keys=True, allow_nan=False)
    except (TypeError, ValueError, OverflowError, RecursionError) as failure:
        raise ValueError("Tile failures: invalid finite JSON in " + label) from failure
    _require(equal, label + " differs")


_integer, _number, _array, _vector, _words = dispatch._integer, dispatch._number, dispatch._list, dispatch._vector, dispatch._words


def _state_pair(row):
    before = dispatch._state(row["stateBefore"], "callback stateBefore")
    dispatch._state(row["stateAfter"], "callback stateAfter")
    dispatch._state(row["extraStateBefore"], "callback extraBefore", True)
    dispatch._state(row["extraStateAfter"], "callback extraAfter", True)
    _same(row["stateBefore"], row["stateAfter"], "immediate native GL restoration")
    _same(row["extraStateBefore"], row["extraStateAfter"], "immediate client-array restoration")
    _require(row["stateRestored"] is True, "state restoration assertion differs")
    return before


def _lighting(value, gl_state, label):
    flags = {"lightingEnabled", "light0Enabled", "light1Enabled", "colorMaterialEnabled"}
    integers = {"colorMaterialFace", "colorMaterialParameter", "shadeModel"}
    vectors = {"currentColor", "globalAmbient"} | {"light" + str(index) + name for index in (0,1) for name in ("Position", "Diffuse", "Ambient", "Specular")} \
        | {side + name for side in ("front", "back") for name in ("Ambient", "Diffuse", "Specular", "Emission")}
    _fields(value, flags | integers | vectors, label)
    for key in flags:
        _require(type(value[key]) is bool, label + " boolean type differs")
    for key in integers:
        _integer(value[key], label + " enum")
    for key in vectors:
        _vector(value[key], label + " vector", 4)
    _require(value["colorMaterialFace"] in (1028,1029,1032) and value["colorMaterialParameter"] in (4608,4609,4610,5632,5634)
             and value["shadeModel"] in (7424,7425), label + " native lighting enum is invalid")
    _same(value["lightingEnabled"], gl_state["enabled:2896"], label + " common lighting state")
    _same(value["shadeModel"], gl_state["2900"], label + " common shade model")
    _same(value["currentColor"], json.loads(gl_state["color"]), label + " common current color")


def _buffer(value, count, identity=None):
    _fields(value, {"bufferIdentity", "vertices", "drawMode", "blockFormat", "words", "privateNativeBatch"}, "native batch snapshot")
    found = _integer(value["bufferIdentity"], "native batch identity", 1)
    if identity is not None:
        _integer(found, "same native batch", identity, identity)
    _integer(value["vertices"], "native batch vertices", count, count)
    _integer(value["drawMode"], "native batch GL_QUADS", 7, 7)
    _require(value["blockFormat"] is True and value["privateNativeBatch"] is True, "snapshot does not describe the dispatcher-private BLOCK batch")
    _words(value["words"], "native batch raw words", count * 7)
    return found


def _stack(row, route, direct):
    values = row["stack"]
    _require(type(values) is list and 3 <= len(values) <= 48, "actual native stack is missing or unbounded")
    for frame in values:
        _fields(frame, {"class", "method"}, "native stack frame")
        _require(type(frame["class"]) is str and 1 <= len(frame["class"]) <= 512
                 and type(frame["method"]) is str and 1 <= len(frame["method"]) <= 128, "invalid native stack witness")
    classes = [frame["class"] for frame in values]
    _same(row["stackClasses"], classes, "stack class projection")
    renderer = SCENE + {"normal": "$NormalRenderer", "fast": "$BatchRenderer", "prefix": "$PrefixRenderer"}[route]
    method = "func_192841_a" if route == "normal" else "renderTileEntityFast"
    renderer_indices = [index for index, frame in enumerate(values) if frame == {"class": renderer, "method": method}]
    dispatcher_indices = [index for index, frame in enumerate(values) if frame == {"class": DISPATCHER, "method": "func_192854_a"}]
    _require(renderer_indices and dispatcher_indices and renderer_indices[0] < dispatcher_indices[0], "selected SRG native renderer/dispatcher method witnesses are absent")
    if direct:
        callers = [index for index, frame in enumerate(values) if frame == {"class": SCENE, "method": "runFailure"}]
        _require(callers and dispatcher_indices[0] < callers[0] and "net.minecraft.client.renderer.RenderGlobal" not in classes,
                 "explicit failure-dispatch boundary was replaced with another route")
    else:
        names = ("net.minecraft.client.renderer.RenderGlobal", "net.minecraft.client.renderer.EntityRenderer")
        _require(all(name in classes for name in names) and dispatcher_indices[0] < classes.index(names[0]) < classes.index(names[1]),
                 "recovery was not an actual automatic world-renderer callback")
        _require(not any(frame == {"class": SCENE, "method": "runFailure"} for frame in values), "recovery substituted an explicit dispatcher call")


def _base(row, route, frame, owner, world, direct, identities):
    _integer(row["frame"], "callback native frame", frame, frame)
    _integer(row["thread"], "callback owner thread", owner, owner)
    _integer(row["worldIdentity"], "callback actual world", world, world)
    _require(row["route"] == route and row["worldMatches"] is True and row["registryMatches"] is True, "native callback route/world/registry differs")
    tile_name, renderer_name = {"normal": ("NormalTile", "NormalRenderer"), "fast": ("FastTile", "BatchRenderer"), "prefix": ("PrefixTile", "PrefixRenderer")}[route]
    _require(row["tileClass"] == SCENE + "$" + tile_name and row["rendererClass"] == SCENE + "$" + renderer_name
             and row["hasFastRenderer"] is (route != "normal"), "actual tile or registered renderer type differs")
    for key in ("tileIdentity", "ownedStagingIdentity"):
        value = _integer(row[key], "native " + key, 1)
        identity_key = (route, key)
        if identity_key in identities:
            _integer(value, "stable " + key, identities[identity_key], identities[identity_key])
        identities[identity_key] = value
    position = _POSITIONS[route]
    _same(row["position"], position, "actual registered tile position")
    _same(row["bodyLightingPosition"], position, "actual body lighting position")
    _same(row["coverLightingPosition"], [position[0], position[1], position[2] - 1], "actual neighbor cover lighting position")
    dispatch._light(row["bodyCombinedLight"], "native body light")
    dispatch._light(row["coverCombinedLight"], "native cover light")
    _integer(row["destroyStage"], "native destroy stage", -1, -1)
    expected_pass = -1 if direct else 0
    _integer(row["renderPass"], "native END/world render pass", expected_pass, expected_pass)
    _number(row["partialTicks"], "native partial ticks", 0, 0 if direct else 1)
    _number(row["alpha"], "native callback alpha", 1, 1)
    callback = _vector(row["callback"], "native callback coordinates")
    if direct:
        _require(callback == [0,0,0], "explicit dispatcher coordinates differ")
    for key in ("projection", "modelView"):
        _vector(row[key], "native " + key, 16)
    _same(row["viewport"], [0,0,32,32] if direct else [0,0,960,540], "actual callback viewport")
    _stack(row, route, direct)


def _plan(row, route, plans, identities):
    kind = "fast" if route == "prefix" else route
    generation = _integer(row["atlasGeneration"], "plan generation", 1, 16)
    for part in ("body", "cover"):
        value = _integer(row[part + "PlanIdentity"], "plan identity", 1)
        _require(plans.get((generation, kind + "_" + part)) == value, "native emission plan does not bind its retired generation")
        key = (kind, part + "PlanIdentity")
        if key in identities:
            _integer(value, "same captured CPU plan", identities[key], identities[key])
        identities[key] = value
    _require(row["bodyPlanIdentity"] != row["coverPlanIdentity"], "body and cover require distinct immutable plans")


def _geometry(words, row, route, count, sprite):
    _words(words, "native BLOCK output", count * 7)
    material_route = "fast" if route == "prefix" else route
    face_colors = []
    for vertex in range(count):
        part = "body" if vertex < 24 else "cover"
        face_index, corner = (vertex % 24) // 4, vertex % 4
        position = dispatch._cuboid_vertices(part)[face_index][corner]
        offset = vertex * 7
        actual = [dispatch._float_word(word) for word in words[offset:offset + 3]]
        _require(all(abs(found - origin - expected) <= 2e-6 for found, origin, expected in zip(actual, row["callback"], position)),
                 "native stage vertices differ from the independent cuboid/callback oracle")
        x, y, z = position
        source_z = z + (1 if part == "cover" else 0)
        u, v = (source_z, 1-y) if face_index < 2 else (x, source_z) if face_index < 4 else (x, 1-y)
        if face_index in (1, 4):  # MAX_X and MIN_Z: U runs as the game's default face UVs do, left to right from outside
            u = 1 - u
        expected_uv = [sprite["minU"] + (sprite["maxU"] - sprite["minU"]) * u,
                       sprite["minV"] + (sprite["maxV"] - sprite["minV"]) * v]
        _require(all(abs(dispatch._float_word(word) - expected) <= 2e-6 for word, expected in zip(words[offset+4:offset+6], expected_uv)),
                 "native stage UV differs from the registered borrowed sprite interpolation")
        color = words[offset + 3] & 0xffffffff
        rgba = tuple(color >> shift & 255 for shift in (0,8,16,24))
        _require(dispatch._matches(rgba, dispatch._RGB[material_route, part]), "native stage color differs from its independently supplied material")
        face_colors.append(rgba)
        if corner == 3:
            _require(len(set(face_colors)) == 1, "flat native face has inconsistent supplied material color")
            face_colors.clear()
        dispatch._light(words[offset + 6], "native stage BLOCK light")


def _borrowed(row, words, failure, identity):
    for key in ("borrowedIdentity", "singletonIdentity"):
        _integer(row[key], key, 1)
    _integer(row["borrowedIdentity"], "same dispatcher-private batch", identity, identity)
    _require(len({row["borrowedIdentity"], row["singletonIdentity"], row["ownedStagingIdentity"]}) == 3
             and row["privateNativeBatch"] is True, "owned staging or singleton buffer aliases the borrowed native batch")
    before = _integer(row["borrowedBefore"], "borrowed prefix vertices", 24 if failure else 0, 24 if failure else 4096)
    _integer(row["borrowedAfter"], "borrowed vertices after callback", before if failure else before + 48, before if failure else before + 48)
    _words(row["prefixBefore"], "borrowed raw prefix", before * 7)
    _same(row["prefixAfter"], row["prefixBefore"], "borrowed prefix preservation")
    _same(row["appendedWords"], [] if failure else words, "no partial append / exact valid append")
    _require(row["prefixPreserved"] is True and row["borrowedFormatPreserved"] is True
             and row["suffixExact"] is (not failure), "borrowed callback assertion differs from actual words")


def _recovery_callback(row, route, frame, owner, world, plans, sprite, identities, batch_identity):
    fields = _BASE_FIELDS | _EMISSION_FIELDS | _STATE_FIELDS | _CLEANUP_FIELDS \
        | (_BORROWED_FIELDS if route == "fast" else {"ownedVerticesAfterUpload"})
    _fields(row, fields, "automatic recovery callback")
    _base(row, route, frame, owner, world, False, identities)
    _plan(row, route, plans, identities)
    before = _state_pair(row)
    for key in ("projection", "modelView", "viewport"):
        _same(row[key], before[key], "native callback/state " + key)
    for key in ("bodyVertices", "coverVertices"):
        _integer(row[key], key, 24, 24)
    _geometry(row["nativeWords"], row, route, 48, sprite)
    _integer(row["stagingVerticesAfterCleanup"], "valid owned staging cleanup", 0, 0)
    _same(row["stagingWordsAfterCleanup"], [], "valid owned staging words after cleanup")
    if route == "normal":
        _integer(row["ownedVerticesAfterUpload"], "ordinary native upload consumed staging", 0, 0)
    else:
        _borrowed(row, row["nativeWords"], False, batch_identity)


def _pixels(value, case, normal, fast, images):
    _fields(value, {"name", "capture", "width", "height", "samples", "passed"}, "recovery pixel evidence")
    path = capture(case)
    _require(value["name"] == "recovery_" + case and value["capture"] == path and path in images, "recovery screenshot identity differs")
    image = images[path]
    _require((image.width, image.height) == (960,540) and type(image.rgba) is bytes and len(image.rgba) == 960*540*4, "recovery screenshot dimensions/storage differ")
    _integer(value["width"], "capture width", 960, 960)
    _integer(value["height"], "capture height", 540, 540)
    centers = []
    for sample, (route, part) in zip(_array(value["samples"], "four native patches", 4), dispatch._RGB):
        _fields(sample, {"route", "part", "local", "screen", "expectedRgb", "rgba", "matchingPixels", "passed"}, "recovery patch")
        _require((sample["route"], sample["part"]) == (route, part), "recovery patch omitted or substituted a part")
        _require(_vector(sample["local"], "interior patch point") == list(dispatch._POINT[part]), "recovery patch point differs")
        _same(sample["expectedRgb"], list(dispatch._RGB[route, part]), "independently supplied recovery color")
        x, y = dispatch._screen(normal if route == "normal" else fast, dispatch._POINT[part], image)
        _same(sample["screen"], [x,y], "independent native projection")
        actual = [list(image.rgba[((y+dy)*960+x+dx)*4:((y+dy)*960+x+dx)*4+4]) for dy in range(-2,3) for dx in range(-2,3)]
        _same(sample["rgba"], actual, "actual PNG patch samples")
        matches = sum(dispatch._matches(rgba, dispatch._RGB[route, part]) for rgba in actual)
        _require(matches >= 21 and sample["passed"] is True, "recovery lacks the registered visible material patch")
        _integer(sample["matchingPixels"], "independently counted matching pixels", matches, matches)
        centers.append((x,y))
    _require(value["passed"] is True and all(abs(a[0]-b[0])>4 or abs(a[1]-b[1])>4 for index,a in enumerate(centers) for b in centers[index+1:]),
             "recovery patches overlap or aggregate assertion differs")


def _recovery(value, case, frame, owner, world, plans, sprite, identities, batch_identity, images, warmup=False):
    fields = {"frame", "normal", "fast", "normalCallbacks", "fastCallbacks", "afterBatch"}
    _fields(value, fields if warmup else fields | {"tick", "pixels"}, "automatic world frame")
    _integer(value["frame"], "immediate automatic native frame", frame, frame)
    if not warmup:
        _integer(value["tick"], "automatic world tick", 1)
    for route in ("normal", "fast"):
        _integer(value[route + "Callbacks"], "exactly one automatic " + route + " callback", 1, 1)
        _recovery_callback(value[route], route, frame, owner, world, plans, sprite, identities, batch_identity)
    normal, fast = value["normal"], value["fast"]
    for key in ("projection", "modelView", "partialTicks", "atlasGeneration"):
        _same(normal[key], fast[key], "shared automatic world view " + key)
    _require(all(abs((fast["callback"][axis]-normal["callback"][axis])-(3 if axis==0 else 0)) <= 1e-7 for axis in range(3)),
             "automatic callbacks do not share their registered camera origin")
    batch = _fields(value["afterBatch"], {"bufferIdentity", "vertices", "drawMode", "blockFormat", "words", "privateNativeBatch", "thread", "partialTicks"}, "automatic batch consumption")
    _buffer({key: batch[key] for key in set(batch)-{"thread","partialTicks"}}, 0, batch_identity)
    _integer(batch["thread"], "automatic batch owner", owner, owner)
    _same(batch["partialTicks"], fast["partialTicks"], "automatic batch view time")
    if not warmup:
        _pixels(value["pixels"], case, normal, fast, images)


def _prefix(row, mode, frame, owner, world, plans, sprite, identities, batch_identity):
    fields = _BASE_FIELDS | {"mode", "before", "after", "stagingVerticesAfterCleanup"}
    _fields(row, fields | _EMISSION_FIELDS if mode == "seed" else fields, "registered prefix " + mode + " callback")
    _base(row, "prefix", frame, owner, world, True, identities)
    _require(row["mode"] == mode, "prefix callback mode differs")
    _buffer(row["before"], 0 if mode == "seed" else 24, batch_identity)
    _buffer(row["after"], 24, batch_identity)
    _integer(row["stagingVerticesAfterCleanup"], "prefix owned staging cleanup", 0, 0)
    if mode == "seed":
        _plan(row, "prefix", plans, identities)
        _integer(row["bodyVertices"], "prefix body native vertices", 24, 24)
        _integer(row["coverVertices"], "prefix has no cover emission", 0, 0)
        _geometry(row["nativeWords"], row, "prefix", 24, sprite)
        _same(row["nativeWords"], row["after"]["words"], "preceding native prefix contribution")
    else:
        _same(row["before"], row["after"], "verifier preserved the entire native buffer snapshot")


def _failure(value, case, owner, world, plans, sprite, identities, batch_identity):
    fields = {"id", "route", "part", "frame", "tick", "callbackOrder", "stateBefore", "extraStateBefore", "lightingStateBefore",
              "seed", "prefixBeforeFailure", "callerBeforeDispatch", "failure", "exception", "callerAfterDispatch", "prefixAfterFailure",
              "verify", "prefixAfterVerifier", "batchBeforeDraw", "batchAfterDraw", "framebuffer", "texture", "framebufferAliveAfter",
              "textureAliveAfter", "stateAfter", "extraStateAfter", "lightingStateAfter", "stateRestored", "recovery"}
    _fields(value, fields, "failure and next-frame recovery case")
    route, part = case.split("_")
    _require((value["id"], value["route"], value["part"]) == (case, route, part), "failure cases are missing, duplicated or reordered")
    frame = _integer(value["frame"], "failure native frame", 1)
    _integer(value["tick"], "failure native tick", 1)
    _same(value["callbackOrder"], ["seed", "failure", "verify"], "actual native callback order")
    _state_pair(value)
    for suffix in ("Before", "After"):
        _lighting(value["lightingState" + suffix], value["state" + suffix], "batch lighting/material " + suffix)
    _same(value["lightingStateBefore"], value["lightingStateAfter"], "native batch lighting/material restoration")
    caller = dispatch._state(value["callerBeforeDispatch"], "immediate native caller before")
    dispatch._state(value["callerAfterDispatch"], "immediate native caller after")
    _same(value["callerBeforeDispatch"], value["callerAfterDispatch"], "immediate exceptional dispatcher return state")
    framebuffer = _integer(value["framebuffer"], "owned private framebuffer", 1)
    _integer(value["texture"], "owned private framebuffer attachment", 1)
    for key in ("36006", "36010"):
        _integer(value["callerBeforeDispatch"][key], "actual private framebuffer bound at failure", framebuffer, framebuffer)
    _same(caller["viewport"], [0,0,32,32], "private failure target viewport")
    _require(value["framebufferAliveAfter"] is False and value["textureAliveAfter"] is False, "private failure target leaked native objects")
    _prefix(value["seed"], "seed", frame, owner, world, plans, sprite, identities, batch_identity)
    _prefix(value["verify"], "verify", frame, owner, world, plans, sprite, identities, batch_identity)
    prefix = value["seed"]["nativeWords"]
    for key in ("prefixBeforeFailure", "prefixAfterFailure", "prefixAfterVerifier"):
        _same(value[key], prefix, "nonempty native prefix at " + key)
    for snapshot in (value["verify"]["before"], value["verify"]["after"]):
        _same(snapshot["words"], prefix, "separately dispatched verifier raw prefix")
    _buffer(value["batchBeforeDraw"], 24, batch_identity)
    _same(value["batchBeforeDraw"]["words"], prefix, "actual native batch contribution before draw")
    _buffer(value["batchAfterDraw"], 0, batch_identity)
    failure = _fields(value["failure"], _BASE_FIELDS | _PLAN_FIELDS | _FAILURE_FIELDS | _CLEANUP_FIELDS | _STATE_FIELDS
                      | (_BORROWED_FIELDS if route == "fast" else set()), "actual failing renderer callback")
    _base(failure, route, frame, owner, world, True, identities)
    _plan(failure, route, plans, identities)
    before = _state_pair(failure)
    for key in ("projection", "modelView", "viewport"):
        _same(failure[key], before[key], "failure entry projection/state " + key)
    _same(failure["stateBefore"], value["callerBeforeDispatch"], "actual dispatcher-to-callback entry state")
    _same(failure["stateAfter"], value["callerAfterDispatch"], "actual callback-to-dispatcher exit state")
    at_failure = dispatch._state(failure["stateAtFailure"], "actual state at injection")
    dispatch._state(failure["extraStateAtFailure"], "actual client arrays at injection", True)
    if route == "normal":
        _require(failure["stateBefore"]["enabled:3042"] is True and failure["stateAtFailure"]["enabled:3042"] is False,
                 "ordinary failure did not execute its declared blend-state change")
        _same(at_failure["color"], [1.0,1.0,1.0,1.0], "ordinary failure white draw color")
        for key in ("2979", "2980"):
            expected = failure["stateBefore"][key] + 1
            _integer(failure["stateAtFailure"][key], "ordinary guard native matrix frame", expected, expected)
        depth = failure["extraStateBefore"]["integer:2993"] + 1
        _integer(failure["extraStateAtFailure"]["integer:2993"], "ordinary guard client attribute frame", depth, depth)
    else:
        _same(failure["stateAtFailure"], failure["stateBefore"], "fast CPU stage did not change native GL state")
        _same(failure["extraStateAtFailure"], failure["extraStateBefore"], "fast CPU stage did not change client arrays")
    count = 24 if part == "body" else 48
    point = "after_body_native_stage" if part == "body" else "after_cover_native_stage_before_commit"
    _require(failure["failurePoint"] == point, "exception occurred at a different native stage")
    _integer(failure["stagingVerticesAtFailure"], "actual staged vertices at failure", count, count)
    _integer(failure["stagingBodyVerticesAtFailure"], "body staged before injection", 24, 24)
    _integer(failure["stagingCoverVerticesAtFailure"], "cover staged before injection", count-24, count-24)
    _geometry(failure["stagingWordsAtFailure"], failure, route, count, sprite)
    _integer(failure["stagingVerticesAfterCleanup"], "exceptional staging cleanup", 0, 0)
    _same(failure["stagingWordsAfterCleanup"], [], "exceptional staging discarded raw data")
    if route == "fast":
        _borrowed(failure, [], True, batch_identity)
        _same(failure["prefixBefore"], prefix, "fast failure actually borrowed the seeded native contribution")
    exception = _fields(value["exception"], {"wrapper", "causes", "exactCause"}, "native dispatcher exception")
    _require(exception["wrapper"] == "net.minecraft.util.ReportedException" and exception["exactCause"] is True,
             "native dispatcher did not wrap the exact injected exception")
    causes = _array(exception["causes"], "native wrapper/injected cause chain", 2)
    for cause in causes:
        _fields(cause, {"class", "message", "injectedIdentity"}, "native exception cause")
    _require(causes[0]["class"] == exception["wrapper"] and causes[0]["injectedIdentity"] is False
             and causes[0]["message"] == "Rendering Block Entity", "native wrapper description or identity differs")
    _same(causes[1], {"class": SCENE + "$InjectedFailure", "message": "coverage-tile-failure:" + case, "injectedIdentity": True},
          "exact injected callback sentinel")


def _plans(data):
    count = _integer(data["plansCreated"], "created CPU plans", 4, 64)
    _require(count % 4 == 0, "CPU plan generation must contain four plans")
    _integer(data["plansClosed"], "all CPU plans retired", count, count)
    result, identities = {}, set()
    for index, row in enumerate(_array(data["plans"], "retired CPU plan inventory", count)):
        _fields(row, {"generation", "kind", "identity", "quadCount", "usableBeforeClose", "usableAfterClose"}, "retired CPU plan")
        generation, kind = index // 4 + 1, _KINDS[index % 4]
        _integer(row["generation"], "retired plan generation", generation, generation)
        _require(row["kind"] == kind, "CPU plan retirement order differs")
        identity = _integer(row["identity"], "CPU plan identity", 1)
        _require(identity not in identities, "CPU retirement repeats a plan identity")
        identities.add(identity); result[generation, kind] = identity
        _integer(row["quadCount"], "six-face CPU plan", 6, 6)
        _require(row["usableBeforeClose"] is True and row["usableAfterClose"] is False, "CPU plan was retired early or remains usable")
    _require(data["worldAbsentAtRetirement"] is True, "CPU plans retired before native world teardown")
    _same(data["stagingVerticesAtClose"], [0,0,0], "three owned staging buffers at world close")
    atlas = _integer(data["atlasTextureBeforeClose"], "borrowed native atlas", 1)
    _integer(data["atlasTextureAfterClose"], "borrowed atlas preserved", atlas, atlas)
    _require(data["atlasAlive"] is True, "fixture retired the host-owned atlas")
    return result


def validate(profile, scenario, artifacts, images):
    _require(type(profile) is dict and type(scenario) is dict and type(artifacts) is dict and type(images) is dict, "collector inputs must be objects")
    _same(profile.get("cases"), list(CASES), "registered complete C07 cases")
    _require(set(artifacts) == {DATA}, "complete bounded native failure artifact is required")
    data = _fields(artifacts[DATA], {"schema", "ownerThread", "worldIdentity", "normalPosition", "fastPosition", "prefixPosition",
                                   "cases", "plans", "plansCreated", "plansClosed", "worldAbsentAtRetirement", "stagingVerticesAtClose",
                                   "atlasTextureBeforeClose", "atlasTextureAfterClose", "atlasAlive", "sprite", "scope"}, "tile failure data")
    _require(data["schema"] == "orthlib.coverage.tile-failures/1" and data["scope"] == SCOPE, "C07 schema or bounded scope differs")
    owner = _integer(data["ownerThread"], "actual owner thread", 1, 2**63-1)
    world = _integer(data["worldIdentity"], "actual client world identity", 1)
    for route, position in _POSITIONS.items():
        _same(data[route + "Position"], position, "registered native " + route + " position")
    plans = _plans(data)
    sprite = _fields(data["sprite"], {"name", "minU", "maxU", "minV", "maxV"}, "borrowed sprite")
    _require(sprite["name"] == "orthlib_coverage_probe:blocks/surfaces_white", "native geometry used another sprite")
    for low, high in (("minU","maxU"),("minV","maxV")):
        _require(0 <= _number(sprite[low], "sprite lower UV") < _number(sprite[high], "sprite upper UV") <= 1, "borrowed sprite UV bounds differ")
    scenario_fields = {"caseIds", "clientThreadId", "worldIdentity", "scope", "warmup"} \
        | {prefix + case for case in CASES for prefix in ("failure_", "recovery_")}
    _fields(scenario, scenario_fields, "immediate native observations")
    _same(scenario["caseIds"], list(CASES), "observed native case order")
    _integer(scenario["clientThreadId"], "observed native owner", owner, owner)
    _integer(scenario["worldIdentity"], "observed native world", world, world)
    _require(scenario["scope"] == OBSERVED_SCOPE, "immediate native observations changed their route boundary")
    cases = _array(data["cases"], "all four failure/recovery pairs", 4)
    warmup = scenario["warmup"]
    _require(type(warmup) is dict and type(warmup.get("fast")) is dict, "automatic readiness frame is missing")
    batch_identity = _integer(warmup["fast"].get("borrowedIdentity"), "native batch identity", 1)
    warmup_frame = _integer(warmup.get("frame"), "automatic readiness frame", 1)
    identities = {}
    _recovery(warmup, None, warmup_frame, owner, world, plans, sprite, identities, batch_identity, images, True)
    previous_frame, previous_tick = warmup_frame - 1, 0
    for row, case in zip(cases, CASES):
        _failure(row, case, owner, world, plans, sprite, identities, batch_identity)
        _integer(row["frame"], "exact warmup/recovery-to-failure frame order", previous_frame + 1, previous_frame + 1)
        _integer(row["tick"], "nondecreasing native tick order", previous_tick, 2**31-1)
        _same(scenario["failure_" + case], {key:value for key,value in row.items() if key != "recovery"}, "retained immediate exceptional boundary")
        recovery = row["recovery"]
        _recovery(recovery, case, row["frame"] + 1, owner, world, plans, sprite, identities, batch_identity, images)
        _integer(recovery["tick"], "next-frame native tick order", row["tick"], 2**31-1)
        _same(scenario["recovery_" + case], recovery, "retained automatic next-frame evidence")
        previous_frame, previous_tick = recovery["frame"], recovery["tick"]
    staging = [identities[route,"ownedStagingIdentity"] for route in _POSITIONS]
    tiles = [identities[route,"tileIdentity"] for route in _POSITIONS]
    _require(len(set(staging)) == len(set(tiles)) == 3 and batch_identity not in staging, "registered native tile/staging ownership aliases")
    singleton = warmup["fast"]["singletonIdentity"]
    _require(singleton not in staging and singleton != batch_identity, "owned staging aliases the host singleton")
    for row in cases:
        _integer(row["recovery"]["fast"]["singletonIdentity"], "stable native singleton", singleton, singleton)
        if row["route"] == "fast":
            _integer(row["failure"]["singletonIdentity"], "stable failed native singleton", singleton, singleton)
    return {"cases": list(CASES), "clientThreadId": owner, "worldIdentity": world, "injectedFailures": 4,
            "ordinaryFailures": 2, "fastFailures": 2, "protectedPrefixVertices": 96, "failedStageVertices": 144,
            "automaticRecoveryFrames": 4, "recoveryVertices": 384, "projectedRecoveryPatches": 16, "recoveryPixelSamples": 400,
            "plansRetired": data["plansClosed"], "automaticFailureTraversalQualified": False, "nativeRendererTransactionsQualified": False,
            "ownerMigrationQualified": False, "libraryMatrixComplete": False, "fullPackQualified": False, "scope": SCOPE}
