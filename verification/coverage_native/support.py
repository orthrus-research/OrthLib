"""Independent semantic oracles for the registered installed support scenes.

This module reconciles the fixture's actual outputs; it does not claim donor
effect parity, a production particle adapter or a consumer picking migration.
"""
from __future__ import annotations

import json
import hashlib
import math
import re
import struct
from collections import Counter


EFFECT_ROUNDS = (("initial", 32, 24), ("resized", 48, 32))
EFFECT_STAGES = ("blur_h", "blur_v", "bloom_threshold", "bloom_h", "bloom_v", "bloom_combine")
EFFECT_CAPTURE_STAGES = {
    "screenshots/support-blur_initial.png": ("initial", "blur_v"),
    "screenshots/support-bloom_initial.png": ("initial", "bloom_combine"),
    "screenshots/support-blur_resized.png": ("resized", "blur_v"),
    "screenshots/support-bloom_resized.png": ("resized", "bloom_combine"),
}
FACES = ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST")


def _object(value, label: str) -> dict:
    if not isinstance(value, dict):
        raise ValueError(label + " must be an object")
    return value


def _integer(value, label: str, minimum: int, maximum: int) -> int:
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(label + " is outside its integer bound")
    return value


def _finite(value, label: str) -> float:
    if type(value) not in (int, float):
        raise ValueError(label + " must be finite numeric data")
    try:
        result = float(value)
    except (OverflowError, ValueError) as failure:
        raise ValueError(label + " must be finite numeric data") from failure
    if not math.isfinite(result):
        raise ValueError(label + " must be finite numeric data")
    return result


def _require(condition: bool, label: str) -> None:
    if not condition:
        raise ValueError(label)


def _java_array_hash(values: list[int]) -> int:
    result = 1
    for value in values:
        result = (31 * result + value) & 0xffffffff
    return result if result < 0x80000000 else result - 0x100000000


def _source_image(width: int, height: int, background: bool) -> list[int]:
    result = []
    for y in range(height):
        for x in range(width):
            if background:
                result.extend((24 + x % 13, 30 + y % 11, 18 + (x + y) % 9, 255))
            else:
                result.extend((x * 255 // (width - 1), y * 255 // (height - 1),
                               224 if (x // 3 + y // 3) % 2 == 0 else 32, 255))
    return result


def _three_tap(source: list[int], width: int, height: int, horizontal: bool) -> list[int]:
    """Integer reference for nearest/clamped [1,2,1]/4 with per-stage RGBA8 rounding."""
    output = []
    for y in range(height):
        for x in range(width):
            low = (y * width + max(x - 1, 0)) if horizontal else (max(y - 1, 0) * width + x)
            high = (y * width + min(x + 1, width - 1)) if horizontal else (min(y + 1, height - 1) * width + x)
            center = y * width + x
            for channel in range(4):
                output.append((source[low * 4 + channel] + 2 * source[center * 4 + channel]
                               + source[high * 4 + channel] + 2) // 4)
    return output


def _effect_references() -> list[dict]:
    """All fourteen separately rendered outputs, ordered as the registered graph."""
    rows = []
    for round_name, width, height in EFFECT_ROUNDS:
        source = _source_image(width, height, False)
        background = _source_image(width, height, True)
        horizontal = _three_tap(source, width, height, True)
        smooth = _three_tap(horizontal, width, height, False)
        bright = [value if index % 4 == 3 else max(0, value - 128) for index, value in enumerate(source)]
        bright_h = _three_tap(bright, width, height, True)
        bright_v = _three_tap(bright_h, width, height, False)
        combined = [value if index % 4 == 3 else min(255, value + (bright_v[index] + 1) // 2)
                    for index, value in enumerate(background)]
        outputs = list(zip(EFFECT_STAGES, (horizontal, smooth, bright, bright_h, bright_v, combined)))
        if round_name == "resized":
            outputs.extend((("reload_blur_h", horizontal), ("reload_blur_v", smooth)))
        for stage, values in outputs:
            rows.append({"round": round_name, "stage": stage, "width": width, "height": height, "rgba": values})
    return rows


def _image_bottom_up(image) -> list[int]:
    stride = image.width * 4
    return [value for row in range(image.height - 1, -1, -1)
            for value in image.rgba[row * stride:(row + 1) * stride]]


def _state_snapshot(value, label: str) -> dict:
    state = _object(value, label)
    named = {"depthWrite", "clearDepth", "alphaReference", "viewport", "color", "clearColor", "colorMask",
             "projection", "modelView", "texture:33984", "texture:33985", "textureEnabled:33984",
             "textureEnabled:33985", "lightmapX", "lightmapY"}
    # Exact capabilities queried by the registered CoverageState fixture.
    scalar = {str(key) for key in (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979,
                                   32969, 32968, 32971, 32970, 2932, 2885, 3009, 2900, 3333, 3317)}
    flags = {"enabled:" + str(key) for key in (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)}
    _require(set(state) == named | scalar | flags,
             label + " does not cover the registered 42 native state observations")
    for key in scalar | {"texture:33984", "texture:33985"}:
        _integer(state[key], label + "." + key, 0, 2**31 - 1)
    for key in flags | {"depthWrite", "textureEnabled:33984", "textureEnabled:33985"}:
        _require(type(state[key]) is bool, label + "." + key + " is not boolean")
    for key in ("clearDepth", "alphaReference", "lightmapX", "lightmapY"):
        _finite(state[key], label + "." + key)
    for key, size in (("viewport", 4), ("color", 4), ("clearColor", 4), ("colorMask", 4),
                      ("projection", 16), ("modelView", 16)):
        _require(isinstance(state[key], str), label + "." + key + " must retain the native array string")
        try:
            values = json.loads(state[key])
        except (ValueError, TypeError) as failure:
            raise ValueError(label + "." + key + " is not an array") from failure
        _require(isinstance(values, list) and len(values) == size, label + "." + key + " has the wrong shape")
        for component in values:
            if key == "colorMask":
                _require(type(component) is bool, label + ".colorMask contains a nonboolean")
            else:
                _finite(component, label + "." + key)
        if key == "viewport":
            _require(all(type(component) is int for component in values) and values[2] > 0 and values[3] > 0,
                     label + ".viewport has no positive native dimensions")
    return state


def _effect_retirement(scenario: dict, lifecycle: dict) -> dict:
    """Reconcile the explicit close -> passive snapshot -> drain -> snapshot sequence."""
    fields = {"closed", "contextLost", "resources", "nativeObjects", "pendingRetirements", "activeBindings",
              "createdPrograms", "deletedPrograms", "createdShaders", "deletedShaders", "abandonedObjects",
              "deletionAttempts", "deletionFailures", "diagnostics"}
    snapshots = []
    for suffix, pending, deleted, attempts in (("BeforeDrain", 4, 0, 10), ("AfterDrain", 0, 4, 14)):
        snapshot = _object(scenario.get("effectRetirement" + suffix), "effect retirement " + suffix)
        _require(set(snapshot) == fields, "Effect retirement snapshot inventory changed")
        _require(snapshot["closed"] is True and snapshot["contextLost"] is False,
                 "Effect retirement must close its live owning context without abandoning it")
        expected = {"resources": 0, "nativeObjects": pending, "pendingRetirements": pending, "activeBindings": 0,
                    "createdPrograms": 4, "deletedPrograms": deleted, "createdShaders": 10, "deletedShaders": 10,
                    "abandonedObjects": 0, "deletionAttempts": attempts, "deletionFailures": 0}
        for key, value in expected.items():
            _integer(snapshot[key], "effect retirement " + suffix + "." + key, value, value)
        diagnostics = snapshot["diagnostics"]
        _require(isinstance(diagnostics, list) and len(diagnostics) == 1,
                 "Effect retirement must retain only the intentional invalid-fragment diagnostic")
        diagnostic = _object(diagnostics[0], "effect retirement diagnostic")
        _require(set(diagnostic) == {"operation", "message"} and diagnostic["operation"] == "replace-fragment",
                 "Effect retirement includes an unexpected native operation failure")
        message = diagnostic["message"]
        _require(isinstance(message, str) and 1 <= len(message) <= 4096
                 and message.startswith("coverage-intentional-bad-stage: ")
                 and len(message) > len("coverage-intentional-bad-stage: "),
                 "Effect retirement diagnostic lost the intentional source label or bounded native text")
        snapshots.append(snapshot)
    before, after = snapshots
    _require(before["diagnostics"] == after["diagnostics"], "Effect drain introduced or replaced a native failure diagnostic")
    drain = _object(scenario.get("effectRetirementDrain"), "effect retirement drain")
    _require(set(drain) == {"attempted", "deleted", "pending"}, "Effect retirement drain inventory changed")
    for key, value in (("attempted", 4), ("deleted", 4), ("pending", 0)):
        _integer(drain[key], "effect drain " + key, value, value)
    _require(drain["attempted"] == before["pendingRetirements"]
             == after["deletionAttempts"] - before["deletionAttempts"]
             and drain["deleted"] == after["deletedPrograms"] - before["deletedPrograms"]
             and drain["pending"] == after["pendingRetirements"],
             "Effect drain counters do not reconcile with actual before/after snapshots")
    attachments = _object(scenario.get("effectRetirementAttachments"), "effect retirement attachments")
    _require(set(attachments) == {"liveTextures", "liveFramebuffers"}, "Effect attachment retirement inventory changed")
    for key in ("liveTextures", "liveFramebuffers"):
        _integer(attachments[key], "effect attachment retirement " + key, 0, 0)
        _require(attachments[key] == lifecycle[key], "Effect attachment retirement differs from final lifecycle data")
    for observed, recorded in (("createdPrograms", "programCreated"), ("deletedPrograms", "programDeleted"),
                               ("createdShaders", "shaderCreated"), ("deletedShaders", "shaderDeleted"),
                               ("nativeObjects", "liveProgramObjects"), ("pendingRetirements", "pendingRetirements"),
                               ("activeBindings", "activeBindings")):
        _require(after[observed] == lifecycle[recorded], "Effect retirement snapshot differs from final lifecycle data: " + recorded)
    return {"pendingBeforeDrain": before["pendingRetirements"], "attempted": drain["attempted"], "deleted": drain["deleted"],
            "pendingAfterDrain": drain["pending"], "liveNativeObjects": after["nativeObjects"],
            "liveTextures": attachments["liveTextures"], "liveFramebuffers": attachments["liveFramebuffers"],
            "deletionFailures": after["deletionFailures"]}


def _effects(data: dict, scenario: dict, images: dict) -> dict:
    data = _object(data, "effect data")
    _require(set(data) == {"scope", "channelTolerance", "stages", "lifecycle"}, "Effect data fields changed")
    _require(data["scope"] == "independent separable three-tap blur and threshold-additive bloom; no donor algorithm parity",
             "Effect receipt overstates or changes its graph scope")
    _integer(data["channelTolerance"], "effect channel tolerance", 2, 2)
    expected_rows = _effect_references()
    rows = data["stages"]
    _require(isinstance(rows, list) and len(rows) == 14, "All fourteen rendered effect stages are required")
    actual_by_stage, cases, maximum_error = {}, [], 0
    fields = {"round", "stage", "width", "height", "samples", "maximumChannelError", "actualHash", "expectedHash", "actualRgba"}
    for actual, expected in zip(rows, expected_rows):
        actual = _object(actual, "effect stage")
        _require(set(actual) == fields, "Effect stage fields changed")
        identity = (expected["round"], expected["stage"])
        _require((actual["round"], actual["stage"]) == identity, "Effect stage is missing, duplicated or reordered")
        for key in ("width", "height"):
            _integer(actual[key], "effect " + key, expected[key], expected[key])
        count = expected["width"] * expected["height"] * 4
        _integer(actual["samples"], "effect sample count", count, count)
        channels = actual["actualRgba"]
        _require(isinstance(channels, list) and len(channels) == count, "Effect RGBA output is incomplete")
        for component in channels:
            _integer(component, "effect RGBA channel", 0, 255)
        error = max(abs(a - b) for a, b in zip(channels, expected["rgba"]))
        _require(error <= 2, "Independent effect pixel oracle exceeded the registered channel tolerance")
        _integer(actual["maximumChannelError"], "reported effect error", error, error)
        _integer(actual["actualHash"], "actual effect hash", _java_array_hash(channels), _java_array_hash(channels))
        expected_hash = _java_array_hash(expected["rgba"])
        _integer(actual["expectedHash"], "expected effect hash", expected_hash, expected_hash)
        maximum_error = max(maximum_error, error)
        actual_by_stage[identity] = channels
        cases.append("effects/" + "/".join(identity))
    for path, identity in EFFECT_CAPTURE_STAGES.items():
        _require(path in images, "Missing independently reconciled effect screenshot: " + path)
        image = images[path]
        expected = next(row for row in expected_rows if (row["round"], row["stage"]) == identity)
        _require((image.width, image.height) == (expected["width"], expected["height"]), "Effect screenshot dimensions changed")
        _require(_image_bottom_up(image) == actual_by_stage[identity], "Effect screenshot differs from the native stage readback")
    lifecycle = _object(data["lifecycle"], "effect lifecycle")
    fields = {"generationBeforeFailure", "generationAfterFailure", "requestedAfterFailure", "callbackProgramBefore",
              "callbackProgramAfter", "callbackActiveBindings", "generationAfterReload", "programCreated", "programDeleted",
              "shaderCreated", "shaderDeleted", "liveProgramObjects", "pendingRetirements", "activeBindings",
              "createdTextures", "createdFramebuffers", "liveTextures", "liveFramebuffers", "borrowedInputsUnchanged",
              "stateBefore", "stateAfter", "packBufferBefore", "packBufferAfter", "unpackBufferBefore", "unpackBufferAfter",
              "pixelStoreBefore", "pixelStoreAfter"}
    _require(set(lifecycle) == fields, "Effect lifecycle inventory changed")
    generation = _integer(lifecycle["generationBeforeFailure"], "effect applied generation", 1, 2**63 - 1)
    _integer(lifecycle["generationAfterFailure"], "failed stage retained generation", generation, generation)
    _integer(lifecycle["requestedAfterFailure"], "failed requested revision", 2, 2)
    _integer(lifecycle["generationAfterReload"], "effect reloaded generation", generation + 1, 2**63 - 1)
    bound = _integer(lifecycle["callbackProgramBefore"], "program before callback", 0, 2**31 - 1)
    _integer(lifecycle["callbackProgramAfter"], "program after callback", bound, bound)
    for key in ("callbackActiveBindings", "liveProgramObjects", "pendingRetirements", "activeBindings", "liveTextures", "liveFramebuffers"):
        _integer(lifecycle[key], "effect " + key, 0, 0)
    for key in ("createdTextures", "createdFramebuffers"):
        _integer(lifecycle[key], "effect " + key, 12, 12)
    for prefix, expected in (("program", 4), ("shader", 10)):
        _integer(lifecycle[prefix + "Created"], "effect " + prefix + " creates", expected, expected)
        _integer(lifecycle[prefix + "Deleted"], "effect " + prefix + " deletes", expected, expected)
    _require(lifecycle["borrowedInputsUnchanged"] is True, "Effect composition changed or retired borrowed inputs")
    _require(_state_snapshot(lifecycle["stateBefore"], "effect stateBefore")
             == _state_snapshot(lifecycle["stateAfter"], "effect stateAfter"), "Effect graph leaked native draw state")
    for prefix in ("packBuffer", "unpackBuffer"):
        previous = _integer(lifecycle[prefix + "Before"], "effect " + prefix, 0, 2**31 - 1)
        _integer(lifecycle[prefix + "After"], "restored effect " + prefix, previous, previous)
    pixel_store_fields = {"3330", "3331", "3332", "3314", "3315", "3316"}
    for key in ("pixelStoreBefore", "pixelStoreAfter"):
        state = _object(lifecycle[key], "effect " + key)
        _require(set(state) == pixel_store_fields, "Effect pixel store inventory changed")
        for value in state.values():
            _integer(value, "effect pixel store parameter", 0, 2**31 - 1)
    _require(lifecycle["pixelStoreBefore"] == lifecycle["pixelStoreAfter"], "Effect composition leaked pixel transfer parameters")
    retirement = _effect_retirement(scenario, lifecycle)
    for key, value in (("effectStages", 14), ("effectFramebufferCount", 12), ("effectMaxChannelError", maximum_error)):
        _integer(scenario.get(key), "support observation " + key, value, value)
    return {"cases": cases, "stageCount": 14, "channelSamples": 67584, "maximumChannelError": maximum_error,
            "graphs": "independent consumer blur/bloom graphs; no donor algorithm parity", "liveOwnedNativeObjects": 0,
            "retirement": retirement}


def _particle_references() -> list[dict]:
    """Exact fixture geometry, independent of native particle object observations."""
    rows = []
    for type_name, thin, maximum_age in (("full_hit", False, 12), ("thin_hit", True, 12)):
        height = 1 / 16 if thin else 1
        positions = ((0.5, -1 / 32, 0.5), (0.5, height + 1 / 32, 0.5),
                     (0.5, height / 2, -1 / 32), (0.5, height / 2, 1 + 1 / 32),
                     (-1 / 32, height / 2, 0.5), (1 + 1 / 32, height / 2, 0.5))
        for face, position in enumerate(positions):
            rows.append({"case": "particles/" + type_name + "/" + FACES[face].lower(),
                         "type": type_name, "thin": thin, "face": face, "position": position, "maxAge": maximum_age})
    centers = (1 / 8, 3 / 8, 5 / 8, 7 / 8)
    for ix, x in enumerate(centers):
        for iy, y in enumerate(centers):
            for iz, z in enumerate(centers):
                rows.append({"case": f"particles/full_destroy/{ix}_{iy}_{iz}", "type": "full_destroy", "thin": False,
                             "face": -1, "position": (x, y, z), "maxAge": 12})
    for ix, x in enumerate(centers):
        for iz, z in enumerate(centers):
            rows.append({"case": f"particles/thin_destroy/{ix}_{iz}", "type": "thin_destroy", "thin": True,
                         "face": -1, "position": (x, 1 / 32, z), "maxAge": 12})
    for face, reference in enumerate(rows[:6]):
        rows.append({"case": "particles/reload_hit/" + FACES[face].lower(), "type": "reload_hit", "thin": False,
                     "face": face, "position": reference["position"], "maxAge": 6})
    return rows


def _magenta_pixels(image) -> int:
    samples = image.rgba
    # Match the registered binary64 threshold predicate, including exact boundaries.
    return sum(1 for index in range(0, len(samples), 4)
               if samples[index] > 60 and samples[index + 2] > 40
               and samples[index] > samples[index + 1] * 1.8
               and samples[index + 2] > samples[index + 1] * 1.4)


def _particle_camera(value) -> None:
    camera = _object(value, "particle camera")
    _require(set(camera) == {"position", "motion", "yaw", "pitch", "allowFlying", "isFlying", "creativeMode"},
             "Particle camera observation inventory changed")
    _require(_vector(camera["position"], "particle camera position") == [.75, 6.5, -5.0]
             and _vector(camera["motion"], "particle camera motion") == [0.0, 0.0, 0.0]
             and _finite(camera["yaw"], "particle camera yaw") == 0
             and _finite(camera["pitch"], "particle camera pitch") == 25,
             "Particle camera left the registered stationary native pose")
    for key in ("allowFlying", "isFlying", "creativeMode"):
        _require(camera[key] is True, "Particle camera lacks the registered native creative-flight capability: " + key)


def _particle_phases(data: dict, scenario: dict, initial_generation: int, final_generation: int) -> dict:
    """Reconcile actual native admission/capture/expiry and post-reload frame timing."""
    specifications = (
        ("InitialAdmission", 0, 92, "birth", -1, initial_generation),
        ("InitialCapture", 0, 92, "capture", data["initialMagentaPixels"], initial_generation),
        ("InitialExpired", 0, 92, "expired", -1, initial_generation),
        ("ReloadAdmission", 92, 98, "birth", -1, final_generation),
        ("ReloadCapture", 92, 98, "capture", data["reloadMagentaPixels"], final_generation),
        ("FinalExpired", 0, 98, "expired", data["finalMagentaPixels"], final_generation),
    )
    observations = {}
    fields = {"tick", "frame", "admissionTick", "admissionFrame", "atlasGeneration", "magentaPixels", "camera", "particles"}
    for name, first, end, kind, pixels, generation in specifications:
        phase = _object(scenario.get("particle" + name), "particle phase " + name)
        _require(set(phase) == fields, "Particle phase observation inventory changed: " + name)
        for key in ("tick", "frame", "admissionTick", "admissionFrame"):
            _integer(phase[key], "particle phase " + key, 1, 2**31 - 1)
        _integer(phase["atlasGeneration"], "particle phase generation", generation, generation)
        _integer(phase["magentaPixels"], "particle phase visible pixels", pixels, pixels)
        _particle_camera(phase["camera"])
        _require(isinstance(phase["particles"], list) and len(phase["particles"]) == end - first,
                 "Particle phase omitted actual per-particle observations: " + name)
        for index, row in enumerate(phase["particles"], first):
            row = _object(row, "particle phase snapshot")
            born, final = data["initial"][index], data["final"][index]
            _require(set(row) == set(born) and all(type(row[key]) is type(born[key]) for key in born),
                     "Particle phase snapshot fields or types changed")
            if kind != "capture":
                _require(row == (born if kind == "birth" else final), "Particle phase birth/retirement differs from final actual data")
                continue
            for key in set(born) - {"updates", "renders", "staleRenders", "alive", "age"}:
                _require(row[key] == born[key], "Particle capture changed its admitted input: " + key)
            _require(row["alive"] is True, "Particle capture occurred after the native instance expired")
            updates = _integer(row["updates"], "particle capture native updates", 1, born["maxAge"])
            _integer(row["age"], "particle capture age", updates, updates)
            _integer(row["renders"], "particle capture native submissions", 1, final["renders"])
            _integer(row["staleRenders"], "particle capture stale submissions", 0, 0)
            _require(updates <= phase["tick"] - phase["admissionTick"], "Particle capture has more native updates than elapsed client ticks")
        observations[name] = phase
    for prefix, capture_name, expired_name, expiry_minimum in (("Initial", "InitialCapture", "InitialExpired", 18),
                                                              ("Reload", "ReloadCapture", "FinalExpired", 14)):
        admission = observations[prefix + "Admission"]
        _require(admission["tick"] == admission["admissionTick"] and admission["frame"] == admission["admissionFrame"],
                 "Particle admission is not its recorded native birth boundary")
        previous = admission
        for name, minimum in ((capture_name, 3), (expired_name, expiry_minimum)):
            phase = observations[name]
            _require(phase["admissionTick"] == admission["tick"] and phase["admissionFrame"] == admission["frame"]
                     and phase["tick"] >= admission["tick"] + minimum and phase["tick"] >= previous["tick"]
                     and phase["frame"] > previous["frame"], "Particle native phase timing/order differs: " + name)
            previous = phase
    completed = _object(scenario.get("particleReloadCompleted"), "particle completed reload")
    _require(set(completed) == {"tick", "frame", "durationNanos", "atlasGeneration", "camera"}, "Particle completed reload inventory changed")
    expired = observations["InitialExpired"]
    for key in ("tick", "frame"):
        _integer(completed[key], "completed reload " + key, expired[key], expired[key])
    _integer(completed["durationNanos"], "blocking reload duration", 1, 600_000_000_000)
    _integer(completed["atlasGeneration"], "completed reload generation", final_generation, final_generation)
    _particle_camera(completed["camera"])
    frames = scenario.get("particleReloadFrames")
    _require(isinstance(frames, list) and 2 <= len(frames) <= 64, "Post-reload native frame admission inventory is incomplete or unbounded")
    witness_keys = {key for key in scenario if key.startswith("particleReloadFrame") and key != "particleReloadFrames"}
    _require(witness_keys == {"particleReloadFrame" + str(index) for index in range(len(frames))},
             "Post-reload individual native frame witnesses are missing or surplus")
    previous_tick, previous_frame, stable = completed["tick"], completed["frame"], 0
    for index, row in enumerate(frames):
        row = _object(row, "post-reload native frame")
        _require(set(row) == {"tick", "frame", "elapsedTicks", "stableFrames"}, "Post-reload frame fields changed")
        tick = _integer(row["tick"], "post-reload native tick", previous_tick, 2**31 - 1)
        frame = _integer(row["frame"], "consecutive post-reload native frame", previous_frame + 1, previous_frame + 1)
        elapsed = _integer(row["elapsedTicks"], "actual post-reload elapsed ticks", tick - previous_tick, tick - previous_tick)
        stable = stable + 1 if elapsed <= 1 else 0
        _integer(row["stableFrames"], "post-reload stable native frames", stable, stable)
        _require(stable == 2 if index == len(frames) - 1 else stable < 2,
                 "Reload admission must occur at the first pair of normal native frame batches")
        witness = _object(scenario["particleReloadFrame" + str(index)], "individual native reload frame")
        _require(set(witness) == set(row) and all(type(value) is int for value in witness.values()) and witness == row,
                 "Individual native reload frame differs from the completed frame sequence")
        previous_tick, previous_frame = tick, frame
    admission = observations["ReloadAdmission"]
    _require((admission["tick"], admission["frame"]) == (previous_tick, previous_frame),
             "Reload particles were admitted before the native post-reload frame barrier")
    return {"phaseSnapshots": 6, "cameraSnapshots": 7, "reloadFrameWitnesses": len(frames),
            "blockingReloadNanos": completed["durationNanos"], "reloadAdmissionTick": admission["tick"],
            "reloadAdmissionFrame": admission["frame"], "stableFramesAtAdmission": stable,
            "initialCaptureTickDelta": observations["InitialCapture"]["tick"] - observations["InitialAdmission"]["tick"],
            "reloadCaptureTickDelta": observations["ReloadCapture"]["tick"] - admission["tick"]}


def _particles(data: dict, scenario: dict, images: dict) -> dict:
    data = _object(data, "particle data")
    fields = {"seed", "initialCount", "reloadCount", "missingSpriteRejected", "initialMagentaPixels",
              "reloadMagentaPixels", "initial", "final", "atlas", "scope", "expiredInitialRenderCount",
              "baselineMagentaPixels", "finalMagentaPixels"}
    _require(set(data) == fields, "Particle data inventory changed")
    _require(data["scope"] == "Native client particle manager and supplied sprites/bounds; no landing world-ray or replacement particle engine",
             "Particle evidence changes its bounded native scope")
    for key, value in (("seed", 472026), ("initialCount", 92), ("reloadCount", 6), ("missingSpriteRejected", 1)):
        _integer(data[key], "particle " + key, value, value)
    references = _particle_references()
    born, retired = data["initial"], data["final"]
    _require(isinstance(born, list) and isinstance(retired, list) and len(born) == len(retired) == 98,
             "All 98 creation and retirement observations are required")
    initial_generation = _integer(scenario.get("atlasInitialGeneration"), "initial atlas generation", 1, 1000)
    final_generation = _integer(scenario.get("atlasFinalGeneration"), "final atlas generation", initial_generation + 1, 1000)
    particle_fields = {"id", "type", "face", "thin", "x", "y", "z", "generation", "red", "green", "blue",
                       "updates", "renders", "staleRenders", "alive", "age", "maxAge"}
    total_renders = 0
    old_renders = 0
    for index, (creation, final, reference) in enumerate(zip(born, retired, references)):
        for row, label in ((creation, "birth"), (final, "retirement")):
            row = _object(row, "particle " + label)
            _require(set(row) == particle_fields, "Particle observation fields changed")
            _integer(row["id"], "particle id", index, index)
            _require(row["type"] == reference["type"] and row["thin"] is reference["thin"], "Particle type or thickness changed")
            _integer(row["face"], "particle face", reference["face"], reference["face"])
            _integer(row["maxAge"], "particle lifetime", reference["maxAge"], reference["maxAge"])
            generation = initial_generation if index < 92 else final_generation
            _integer(row["generation"], "particle atlas generation", generation, generation)
            for key, expected in zip(("x", "y", "z"), reference["position"]):
                _require(_finite(row[key], "particle " + key) == expected, "Particle position differs from its independently enumerated bounds")
            for key, expected in (("red", .92), ("green", .1), ("blue", .75)):
                _require(abs(_finite(row[key], "particle tint") - expected) <= 1e-7, "Particle tint differs from supplied material")
            _integer(row["staleRenders"], "stale particle submissions", 0, 0)
        for key in ("updates", "renders", "age"):
            _integer(creation[key], "particle initial " + key, 0, 0)
        _require(creation["alive"] is True and final["alive"] is False, "Particle creation/retirement ownership did not complete")
        # Native Particle.onUpdate advances age through the expiry tick, and the
        # manager removes the dead particle from subsequent update/render passes.
        _integer(final["updates"], "native particle updates", reference["maxAge"] + 1, reference["maxAge"] + 1)
        _integer(final["age"], "native particle age", reference["maxAge"] + 1, reference["maxAge"] + 1)
        renders = _integer(final["renders"], "native particle renders", 1, 100_000)
        total_renders += renders
        if index < 92:
            old_renders += renders
    _integer(data["expiredInitialRenderCount"], "retired initial particle render count", old_renders, old_renders)
    counts = {}
    for name, field, minimum in (("particles_baseline", "baselineMagentaPixels", 0),
                                 ("particles", "initialMagentaPixels", 20),
                                 ("particles_reloaded", "reloadMagentaPixels", 6),
                                 ("particles_retired", "finalMagentaPixels", 0)):
        path = "screenshots/support-" + name + ".png"
        _require(path in images, "Missing actual native particle screenshot: " + path)
        image = images[path]
        _require((image.width, image.height) == (960, 540), "Native particle capture dimensions changed")
        count = _magenta_pixels(image)
        _require(count >= minimum, "Native particle capture lacks the registered visible tint pixels")
        if minimum == 0:
            _require(count == 0, "Particle baseline or retired scene contains unexplained tint pixels")
        _integer(data[field], "particle screenshot count", count, count)
        counts[field] = count
    atlas = data["atlas"]
    _require(isinstance(atlas, list) and len(atlas) == 3, "All before/animated/reloaded atlas observations are required")
    atlas_fields = {"stage", "generation", "name", "width", "height", "minU", "maxU", "minV", "maxV",
                    "frames", "distinctSourceFrames", "sourceFrameHashes", "gpuHash", "gpuRgba"}
    for index, (row, label) in enumerate(zip(atlas, ("before", "animated", "reloaded"))):
        row = _object(row, "atlas observation")
        _require(set(row) == atlas_fields and row["stage"] == label, "Atlas stage is omitted, repeated or reordered")
        _require(row["name"] == "minecraft:blocks/lava_still", "Atlas evidence uses an unregistered sprite")
        generation = initial_generation if index < 2 else final_generation
        _integer(row["generation"], "atlas stage generation", generation, generation)
        width = _integer(row["width"], "animated sprite width", 1, 64)
        height = _integer(row["height"], "animated sprite height", 1, 64)
        for low, high in (("minU", "maxU"), ("minV", "maxV")):
            _require(0 <= _finite(row[low], "atlas UV") < _finite(row[high], "atlas UV") <= 1, "Atlas UV bounds are invalid")
        frames = _integer(row["frames"], "sprite source frame count", 2, 256)
        hashes = row["sourceFrameHashes"]
        _require(isinstance(hashes, list) and len(hashes) == frames, "Sprite source frame hash inventory differs")
        for value in hashes:
            _integer(value, "sprite source frame hash", -(2**31), 2**31 - 1)
        distinct = len(set(hashes))
        _require(distinct > 1, "Animated sprite has no distinct native source frames")
        _integer(row["distinctSourceFrames"], "distinct sprite source frames", distinct, distinct)
        values = row["gpuRgba"]
        _require(isinstance(values, list) and len(values) == width * height * 4, "Native sprite GPU readback is incomplete")
        for value in values:
            _integer(value, "native sprite GPU channel", 0, 255)
        hash_value = _java_array_hash(values)
        _integer(row["gpuHash"], "native sprite GPU hash", hash_value, hash_value)
        if index:
            _require((width, height, hashes) == (atlas[0]["width"], atlas[0]["height"], atlas[0]["sourceFrameHashes"]),
                     "Borrowed sprite source frames changed without a declared input change")
    _require(atlas[0]["gpuRgba"] != atlas[1]["gpuRgba"] and atlas[0]["gpuHash"] != atlas[1]["gpuHash"],
             "Native atlas animation did not change the actual GPU samples")
    observations = {"particleCount": 98, "particleNativeRenderCalls": total_renders,
                    "expiredInitialRenderCount": old_renders, "particleStaleRenderCalls": 0,
                    "particleInitialMagentaPixels": counts["initialMagentaPixels"],
                    "particleReloadMagentaPixels": counts["reloadMagentaPixels"],
                    "baselineMagentaPixels": 0, "finalMagentaPixels": 0}
    for key, value in observations.items():
        _integer(scenario.get(key), "support observation " + key, value, value)
    phases = _particle_phases(data, scenario, initial_generation, final_generation)
    return {"cases": [row["case"] for row in references] + ["sprites/" + stage for stage in ("before", "animated", "reloaded")],
            "particles": 98, "nativeRenderCalls": total_renders, "staleRenderCalls": 0,
            "expiredInitialRenderCount": old_renders, "animatedSpriteStages": 3, "magentaPixels": counts, "phaseEvidence": phases,
            "scope": "Native manager, supplied sprites and bounded shapes; no landing ray or replacement particle engine"}


PICK_ORIGINS = ((0, 0, 0), (-17, -3, 31), (29_999_999, 4096, -29_999_999))
PICK_GRID = (
    ("UP", "WEST", "UP", "NORTH", "DOWN", "SOUTH", "UP", "EAST", "UP"),
    ("DOWN", "WEST", "DOWN", "NORTH", "UP", "SOUTH", "DOWN", "EAST", "DOWN"),
    ("SOUTH", "WEST", "SOUTH", "DOWN", "NORTH", "UP", "SOUTH", "EAST", "SOUTH"),
    ("NORTH", "WEST", "NORTH", "DOWN", "SOUTH", "UP", "NORTH", "EAST", "NORTH"),
    ("EAST", "NORTH", "EAST", "DOWN", "WEST", "UP", "EAST", "SOUTH", "EAST"),
    ("WEST", "NORTH", "WEST", "DOWN", "EAST", "UP", "WEST", "SOUTH", "WEST"),
)
PICK_DIGEST_FORMAT = ("UTF-8 lines: id|group|payload|H-or-M|origin CSV|rayStart bits CSV|rayEnd bits CSV|"
                      "geometric-or--|selected-or--|shapeIndex|fraction bits-or--|localHit bits CSV-or--|"
                      "worldHit bits CSV-or--; LF terminator; double bits are 16 lowercase hexadecimal digits")


def _pick_references() -> list[dict]:
    rows = []
    for origin_index, origin in enumerate(PICK_ORIGINS):
        offset = len(rows)

        def append(group, start, end, payload, face=None, selected=None, fraction=None, position=None):
            rows.append({"id": f"{origin_index}:{len(rows) - offset}", "group": group, "origin": list(origin),
                         "rayStart": list(start), "rayEnd": list(end), "payload": payload, "hit": face is not None,
                         "geometricFace": face, "selectedFace": selected, "shapeIndex": 0 if face is not None else -1,
                         "fraction": fraction, "localHit": list(position) if position is not None else None,
                         "worldHit": [a + b for a, b in zip(origin, position)] if position is not None else None})

        for face_index, face in enumerate(FACES):
            axis = (1, 1, 2, 2, 0, 0)[face_index]
            positive = bool(face_index % 2)

            def point(a, b):
                normal = 1.0 if positive else 0.0
                return (normal, b, a) if axis == 0 else (a, normal, b) if axis == 1 else (a, b, normal)

            def approach(position):
                start, end = list(position), list(position)
                start[axis], end[axis] = (2.0 if positive else -1.0), 0.5
                return start, end

            for a_index, a in enumerate((.125, .5, .875)):
                for b_index, b in enumerate((.125, .5, .875)):
                    position = point(a, b)
                    start, end = approach(position)
                    selected = PICK_GRID[face_index][a_index * 3 + b_index]
                    for group, payload in (("primary-grid", "PRIMARY:GRID"), ("unknown-fallback", "UNKNOWN"),
                                           ("plain-fallback", "PLAIN"), ("primary-direct", "PRIMARY:DIRECT")):
                        append(group, start, end, payload, face, face if payload == "PRIMARY:DIRECT" else selected, 2 / 3, position)
            for a, b in ((.25, .5), (.75, .5), (.5, .25), (.5, .75)):
                position = point(a, b)
                start, end = approach(position)
                for payload in ("PRIMARY:GRID", "UNKNOWN", "PLAIN"):
                    append("quarter-boundary", start, end, payload, face, face, 2 / 3, position)
            center = (.5, .5, .5)
            position = point(.5, .5)
            start, end = approach(position)
            opposite = FACES[face_index ^ 1]
            pipe = FACES[(face_index + 1) % len(FACES)]
            append("cover-payload", start, end, "COVER:" + opposite, face, opposite, 2 / 3, position)
            append("pipe-payload", start, end, "PIPE:" + pipe, face, pipe, 2 / 3, position)
            append("inside-first-exit", center, start, "PRIMARY:DIRECT", face, face, 1 / 3, position)
            append("boundary-start", position, center, "PRIMARY:DIRECT", face, face, 0.0, position)
        append("contained-miss", (.25, .5, .5), (.75, .5, .5), "PLAIN")
        append("outside-miss", (-1, 2, -1), (-1, 2, 2), "PLAIN")
        for payload, selected in (("COVER:WEST", "WEST"), ("PIPE:EAST", "EAST")):
            append("ordered-tie", (.5, .5, -1), (.5, .5, .5), payload, "NORTH", selected, 2 / 3, (.5, .5, 0))
        append("corner-tie", (-1, -1, -1), (.5, .5, .5), "PRIMARY:DIRECT", "WEST", "WEST", 2 / 3, (0, 0, 0))
        append("corner-tie", (2, 2, 2), (.5, .5, .5), "PRIMARY:DIRECT", "EAST", "EAST", 2 / 3, (1, 1, 1))
        append("corner-tie", (.5, .5, .5), (2, 2, 2), "PRIMARY:DIRECT", "EAST", "EAST", 1 / 3, (1, 1, 1))
        assert len(rows) - offset == 319
    return rows


def _bits(value) -> str:
    return struct.pack("!d", float(value)).hex()


def _row_digest(rows: list[dict]) -> str:
    def vector(values):
        return "-" if values is None else ",".join(_bits(value) for value in values)
    digest = hashlib.sha256()
    for row in rows:
        line = "|".join((row["id"], row["group"], row["payload"], "H" if row["hit"] else "M",
                         ",".join(str(value) for value in row["origin"]), vector(row["rayStart"]), vector(row["rayEnd"]),
                         row["geometricFace"] or "-", row["selectedFace"] or "-", str(row["shapeIndex"]),
                         "-" if row["fraction"] is None else _bits(row["fraction"]), vector(row["localHit"]), vector(row["worldHit"])))
        digest.update((line + "\n").encode("utf-8"))
    return digest.hexdigest()


def _vector(value, label: str) -> list[float]:
    _require(isinstance(value, list) and len(value) == 3, label + " must contain three finite components")
    return [_finite(component, label) for component in value]


def _picking(data: dict, scenario: dict) -> dict:
    data = _object(data, "cover picking data")
    fields = {"cases", "clientThread", "serverThread", "worldSideParity", "clientDigest", "serverDigest", "observations"}
    _require(set(data) == fields, "Cover picking result fields changed")
    _integer(data["cases"], "picking case count", 957, 957)
    for key in ("clientThread", "serverThread", "worldSideParity"):
        _require(data[key] is True, "Picking did not execute on both actual native owners")
    _require(isinstance(data["clientDigest"], str) and re.fullmatch(r"[0-9a-f]{64}", data["clientDigest"]) is not None
             and data["clientDigest"] == data["serverDigest"], "Legacy picking digest side parity differs")
    observed = _object(data["observations"], "picking observations")
    fields = {"casesPerSide", "totalEvaluations", "caseGroups", "rowSchema", "clientRows", "serverRows",
              "clientRowsDigest", "serverRowsDigest", "rowDigestFormat", "clientThreadId", "serverThreadId",
              "clientWorldRemote", "serverWorldRemote", "originCount", "origins", "policyOwner", "geometryOwner",
              "nativeScope", "blockOrProviderReadScope", "dedicatedServerQualified", "consumerAdapterQualified"}
    _require(set(observed) == fields, "Picking observation inventory changed")
    for key, value in (("casesPerSide", 957), ("totalEvaluations", 1914), ("rowSchema", 1), ("originCount", 3)):
        _integer(observed[key], "picking " + key, value, value)
    _require(observed["origins"] == [list(origin) for origin in PICK_ORIGINS], "Picking did not cover exact negative/large origin inputs")
    for origin in observed["origins"]:
        for component in origin:
            _integer(component, "picking origin coordinate", -(2**31), 2**31 - 1)
    client = _integer(observed["clientThreadId"], "picking client owner", 1, 2**63 - 1)
    server = _integer(observed["serverThreadId"], "picking server owner", 1, 2**63 - 1)
    _require(client != server and observed["clientWorldRemote"] is True and observed["serverWorldRemote"] is False,
             "Picking native side/world ownership did not differ")
    for key, value in {
        "policyOwner": "probe-owned cover/pipe/primary/grid adapter",
        "geometryOwner": "identical explicitly supplied immutable shapes",
        "nativeScope": "actual client and integrated-server threads in one installed client process",
        "blockOrProviderReadScope": "adapter performs no block/provider query or world ray trace",
        "rowDigestFormat": PICK_DIGEST_FORMAT,
    }.items():
        _require(observed[key] == value, "Picking changed its declared boundary: " + key)
    _require(observed["dedicatedServerQualified"] is False and observed["consumerAdapterQualified"] is False,
             "Supplied picking geometry does not qualify a dedicated server or consumer adapter")
    references = _pick_references()
    groups = dict(Counter(row["group"] for row in references))
    actual_groups = _object(observed["caseGroups"], "picking case groups")
    _require(set(actual_groups) == set(groups), "Picking omitted or substituted a required policy group")
    for key, count in groups.items():
        _integer(actual_groups[key], "picking group count " + key, count, count)
    digests = []
    for side in ("client", "server"):
        rows = observed[side + "Rows"]
        _require(isinstance(rows, list) and len(rows) == 957, "Picking side omitted its full actual outcome table")
        for row, expected in zip(rows, references):
            row = _object(row, "picking case")
            _require(set(row) == set(expected), "Picking case fields changed")
            for key in ("id", "group", "payload", "geometricFace", "selectedFace"):
                _require(row[key] == expected[key], "Picking case identity/policy differs: " + key)
            _require(row["hit"] is expected["hit"], "Picking hit/miss differs from the independently specified outcome")
            _integer(row["shapeIndex"], "picking shape order", expected["shapeIndex"], expected["shapeIndex"])
            _require(row["origin"] == expected["origin"], "Picking case changed its origin")
            _require(isinstance(row["origin"], list) and all(type(value) is int for value in row["origin"]), "Picking origin types changed")
            for key in ("rayStart", "rayEnd"):
                _require(_vector(row[key], "picking " + key) == expected[key], "Picking case substituted another supplied segment")
            if not expected["hit"]:
                _require(row["fraction"] is None and row["localHit"] is None and row["worldHit"] is None,
                         "Picking miss contains a fabricated intersection")
                continue
            _require(abs(_finite(row["fraction"], "picking fraction") - expected["fraction"]) <= 1e-12,
                     "Picking intersection fraction differs")
            local, world = _vector(row["localHit"], "local picking hit"), _vector(row["worldHit"], "world picking hit")
            for axis in range(3):
                _require(abs(local[axis] - expected["localHit"][axis]) <= 1e-12, "Picking local hit differs from the geometric boundary")
                _require(world[axis] == expected["origin"][axis] + local[axis], "Picking world/local origin conversion differs")
        calculated = _row_digest(rows)
        _require(observed[side + "RowsDigest"] == calculated, "Picking canonical row hash differs from actual outcomes")
        digests.append(calculated)
    _require(digests[0] == digests[1] and observed["clientRows"] == observed["serverRows"], "Native sides produced distinct actual picking outputs")
    _integer(scenario.get("pickCasesPerSide"), "support picking case summary", 957, 957)
    return {"numericCasesPerSide": 957, "totalNumericEvaluations": 1914, "groups": groups,
            "clientThreadId": client, "serverThreadId": server, "actualRowsDigest": digests[0],
            "dedicatedServerQualified": False, "consumerAdapterQualified": False,
            "scope": "Supplied immutable geometry adapted on actual client/integrated-server owners; no world trace"}


NATIVE_CASES = tuple("effects/" + round_name + "/" + stage
                     for round_name, _, _ in EFFECT_ROUNDS
                     for stage in (EFFECT_STAGES + (("reload_blur_h", "reload_blur_v") if round_name == "resized" else ()))) \
    + tuple(row["case"] for row in _particle_references()) + ("sprites/before", "sprites/animated", "sprites/reloaded")
ARTIFACTS = ("data/support-effect_stages.json", "data/support-particles.json", "data/support-cover_picking.json")


def validate(profile: dict, scenario: dict, artifacts: dict, images: dict) -> dict:
    """Reconcile the complete registered support group, retaining its explicit scope."""
    _object(profile, "support profile")
    _object(scenario, "support scenario")
    _object(artifacts, "support artifacts")
    _object(images, "support images")
    _require(profile.get("cases") == list(NATIVE_CASES), "Support profile omits or substitutes registered native cases")
    _require(set(artifacts) == set(ARTIFACTS), "Support evidence requires all three exact data artifacts")
    effects = _effects(artifacts[ARTIFACTS[0]], scenario, images)
    particles = _particles(artifacts[ARTIFACTS[1]], scenario, images)
    picking = _picking(artifacts[ARTIFACTS[2]], scenario)
    cases = effects["cases"] + particles["cases"]
    _require(cases == list(NATIVE_CASES), "Validated support native case inventory differs from its registration")
    return {"cases": cases, "effects": effects, "particles": particles, "picking": picking,
            "clientThreadId": picking["clientThreadId"],
            "libraryMatrixComplete": False, "ownerMigrationQualified": False, "fullPackQualified": False,
            "scope": "Independently specified effects, native sprite/particle ownership and supplied-shape side parity"}
