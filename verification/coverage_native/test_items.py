from copy import deepcopy
import importlib.util
from pathlib import Path
import struct
from types import SimpleNamespace
import unittest

SPEC = importlib.util.spec_from_file_location("coverage_items_test", Path(__file__).with_name("items.py"))
items = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(items)


def transforms():
    return [{"model": model, "transform": transform, "ordinal": ordinal, "leftHand": left,
             "actual": list(items.expected_matrix(transform, left)), "expected": list(items.expected_matrix(transform, left)), "maxError": 0.0, "returnedSameModel": True}
            for model in items.MODELS for ordinal, transform in enumerate(items.TRANSFORMS) for left in (False, True)]


def attributes():
    def word(value): return struct.unpack("!i", struct.pack("!f", value))[0]
    rows = []
    for model in items.MODELS:
        quads = []
        for face in items.FACES:
            raw = []
            normal = sum(((component * 127) & 255) << (axis * 8) for axis, component in enumerate(items.NORMALS[face]))
            for x, y, z in items._corners(model, face):
                u, v = (z, 1 - y) if face in ("WEST", "EAST") else (x, z) if face in ("DOWN", "UP") else (x, 1 - y)
                if face in ("NORTH", "EAST"): u = 1 - u
                raw.extend([word(x), word(y), word(z), -1, word(u), word(v), normal])
            quads.append({"face": face, "vertexWords": raw, "spriteBounds": [0.0, 1.0, 0.0, 1.0]})
        rows.append({"model": model, "quads": 6, "vertices": 24, "format": "ITEM", "finitePositions": True,
                     "normals": True, "spriteUvs": True, "quadHash": items._quad_hash([q["vertexWords"] for q in quads]),
                     "rawQuads": quads})
    return {"models": rows, "modelCount": 3, "wordsPerVertex": 7, "wordsPerQuad": 28}


def client_arrays():
    result = {"activeTexture": 33984, "arrayBuffer": 0, "elementBuffer": 0, "clientStackDepth": 0}
    result.update({"pointer:" + str(v): 0 for v in (32910, 32911, 32912)})
    result.update({"pointerBuffer:" + str(v): 0 for v in (34966, 34967, 34968)})
    result.update({"enabled:" + str(v): False for v in (32884, 32885, 32886)})
    result.update({"layout:" + str(v): 0 for v in (32890, 32891, 32892, 32897, 32898, 32899, 32894, 32895)})
    for unit in (33984, 33985):
        result["textureEnabled:" + str(unit)] = False
        result.update({prefix + str(unit): 0 for prefix in ("textureSize:", "textureType:", "textureStride:", "texturePointer:", "texturePointerBuffer:")})
    return result


def capture(*, empty=False, exception=False):
    background = bytes((31, 43, 59, 255))
    pixels = background * (256 * 256)
    if not empty: pixels = bytes((255, 0, 0, 255)) + pixels[4:]
    image = SimpleNamespace(width=256, height=256, rgba=pixels)
    evidence = {"width": 256, "height": 256, "foregroundPixels": 0 if empty else 1,
                "hash": items._pixel_hash(image), "hashEncoding": "SHA-256 of top-left row-major RGBA bytes",
                "backgroundArgb": 0xff1f2b3b, "completed": not exception, "exceptionObserved": exception,
                "expectedFailureCaught": exception, "exceptionType": "net.minecraft.util.ReportedException" if exception else "",
                "stateRestored": True, "clientArraysRestored": True, "lightingRestored": True,
                "zLevelBefore": 0.0, "zLevelAfterNative": 50.0 if exception else 0.0, "zLevelRestored": True,
                "atlasFiltersBefore": [9728, 9728], "atlasFiltersAfter": [9728, 9728], "atlasFiltersRestored": True,
                "framebufferDeleted": True, "textureDeleted": True, "depthBufferDeleted": True,
                "clientArrayStateBefore": client_arrays(), "clientArrayStateAfter": client_arrays()}
    return evidence, image


def complete_fixture():
    profile = {"cases": list(items.CASES), "checks": list(items.CHECKS), "captureShapes": dict(items.CAPTURE_SHAPES)}
    images = {}
    owned_names = ("next_baseline", "tint_a", "tint_b", "fbo_builtin", "fbo_fast", "fbo_invalid", "fbo_exception")
    owned = []
    for index, name in enumerate(owned_names):
        evidence, image = capture(empty=name == "fbo_invalid", exception=name == "fbo_exception")
        if name != "fbo_invalid":
            count = 128 if name.startswith("fbo_") else 1
            image.rgba = bytes((255 - index, index, 0, 255)) * count + image.rgba[count * 4:]
            evidence.update(hash=items._pixel_hash(image), foregroundPixels=count)
        path = items._capture_path(name)
        evidence["capture"] = path
        images[path] = image
        owned.append(evidence)
    baseline = images[items._capture_path("next_baseline")]
    following = []
    for case in ("tint_a", "tint_b", "builtin", "fast", "invalid", "exception", *items.CASES):
        evidence, _ = capture()
        evidence.update(hash=items._pixel_hash(baseline), caseId=case, baselineHash=items._pixel_hash(baseline),
                        equal=True, differingPixels=0, capture=items._capture_path("next_" + case))
        images[evidence["capture"]] = baseline
        following.append(evidence)
    cases = []
    entity = 100
    for index, case in enumerate(items.CASES):
        gui = case in ("gui", "gui_reload")
        model = "all" if gui else case.split("_", 1)[0]
        host = "gui" if gui else case.split("_", 1)[1]
        generation = 2 if case == "gui_reload" else 1
        expected, caller = items._expected_witnesses(model, host)
        witnesses = [{"model": kind, "transform": transform, "requiredClass": caller,
            "stack": [{"class": "dev.orthlib.verification.coverage.items.ItemsScenario", "method": "perspective"},
                      {"class": caller, "method": "func_native"}],
            "tick": index * 24 + 1, "frame": index * 72 + 1, "generation": generation, "ownerThread": True}
            for kind, transform in sorted(expected)]
        image = SimpleNamespace(width=960, height=540, rgba=bytes((1, 2, 3, 255)) * (960 * 540))
        held = "orthlib_coverage_probe:item_" + model if host in ("first_person", "third_person") else "empty"
        row = {"caseId": case, "model": model, "host": host, "cameraMode": 2 if host == "third_person" else 0,
               "worldIdentity": 123, "generation": generation, "ticksWaited": 24, "witnesses": witnesses,
               "mainHandItem": held, "offHandItem": held, "primaryHand": "RIGHT", "playerPosition": [0.5, 5, -4.5],
               "playerAngles": [0, 5 if host == "dropped" or case == "gui_reload" else 0], "entityId": -1,
               "capture": items._capture_path(case), "width": 960, "height": 540, "hash": items._pixel_hash(image),
               "pixelSamples": [{"x": x, "y": y, "argb": 0xff010203} for y in (135, 270, 405) for x in (240, 480, 720)]}
        if host == "dropped":
            entity += 1
            row.update(entityId=entity, entityClass="net.minecraft.entity.item.EntityItem",
                       entityItem="orthlib_coverage_probe:item_" + model, entityPosition=[0.5, 6.1, -1],
                       entityAge=-32768, entityNoGravity=True)
        if gui:
            row.update(nativeGuiFrames=24, guiState={"stateRestored": True, "lightingRestored": True,
                "clientArraysBefore": client_arrays(), "clientArraysAfter": client_arrays(),
                "atlasFiltersBefore": [9728, 9728], "atlasFiltersAfter": [9728, 9728],
                "zLevelBefore": 0.0, "zLevelAfter": 0.0, "clean": True})
        cases.append(row); images[row["capture"]] = image
    attrs = attributes()
    source_words = [q["vertexWords"] for q in attrs["models"][2]["rawQuads"]]
    tint_rows = []
    for argb in (0xff3791cd, 0xffd26327):
        abgr = (argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16)
        tint_rows.append({"logicalArgb": argb, "expectedAbgr": abgr, "actualColorWords": [abgr] * 24,
                          "vertices": 24, "callbacksDelta": 6, "colorsMatch": True, "quadUnchanged": True})
    builtins = []
    for policy, own in zip(("builtin", "fast", "invalid", "exception"), owned[3:], strict=True):
        row = deepcopy(own)
        row.update(policy=policy, callsDelta=1, fastDelta=int(policy == "fast"), invalidDelta=int(policy == "invalid"),
                   thrownDelta=int(policy == "exception"), activeEmpty=True)
        builtins.append(row)
    data = {"schemaVersion": 1, "scope": "bounded native item routes; no consumer migration or full-pack qualification",
        "worldIdentity": 123, "attributes": attrs, "initialGeneration": 1, "baseline": deepcopy(owned[0]),
        "transforms": {"rows": transforms(), "rowsCount": 54, "maxError": 0.0, "tolerance": 2e-6,
                       "stateRestored": True, "returnedSameModels": True},
        "tints": {"rows": tint_rows, "callbacksDelta": 12, "quadUnchanged": True, "vertexCounts": [24, 24],
                  "allColorsMatch": True, "sourceQuadCount": 6, "format": "ITEM", "byteOrder": "LITTLE_ENDIAN",
                  "sourceRawBefore": deepcopy(source_words), "sourceRawAfter": deepcopy(source_words)},
        "builtin": builtins, "cases": cases, "nextDraws": following, "ownedDraws": owned,
        "finalGeneration": 2, "guiFrames": 48, "guiStateClean": True, "postReloadAttributes": deepcopy(attrs),
        "plansCreated": 8, "plansClosed": 8, "borrowedAtlasAlive": True, "worldRetired": True,
        "activeItemContextEmpty": True, "glError": 0, "hashEncoding": "SHA-256 of top-left row-major RGBA bytes"}
    return profile, {"itemCases": 11, "itemTransformRows": 54, "itemPlansClosed": 8, "itemModelGenerations": 2}, {items.DATA_ARTIFACT: data}, images


class ItemTransformTest(unittest.TestCase):
    def test_frozen_transform_oracle_known_none_and_fixed(self):
        self.assertEqual((1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0,
                          0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0), items.expected_matrix("NONE", False))
        actual = items.expected_matrix("FIXED", True)
        self.assertAlmostEqual(0.55, actual[0], delta=2e-8)
        self.assertEqual(actual[0], actual[5])
        self.assertEqual(actual[0], actual[10])
        self.assertAlmostEqual(-0.08, actual[12], delta=2e-9)
        self.assertAlmostEqual(0.12, actual[13], delta=4e-9)
        self.assertAlmostEqual(-0.04, actual[14], delta=2e-9)
        self.assertEqual(1.0, actual[15])

    def test_complete_matrix_contains_54_distinct_native_inputs(self):
        rows = items.validate_transform_rows(transforms())
        self.assertEqual(54, len(rows))
        self.assertEqual(3, len({row["model"] for row in rows}))

    def test_gson_short_float_decimals_recover_native_float_values(self):
        rows = transforms()
        for row in rows:
            # Gson emits enough decimal digits to recover float32, not its exact double expansion.
            row["actual"] = [float(format(value, ".8g")) for value in row["actual"]]
            row["expected"] = [float(format(value, ".8g")) for value in row["expected"]]
        self.assertEqual(54, len(items.validate_transform_rows(rows)))

    def test_missing_duplicate_unknown_extra_and_wrong_mirror_cases_reject(self):
        for change in ("missing", "duplicate", "unknown", "extra", "mirror-type"):
            rows = transforms()
            if change == "missing": rows.pop()
            elif change == "duplicate": rows[-1] = deepcopy(rows[0])
            elif change == "unknown": rows[0]["model"] = "generic_cube"
            elif change == "extra": rows.append(deepcopy(rows[0]))
            else: rows[0]["leftHand"] = 0
            with self.subTest(change=change), self.assertRaises(ValueError):
                items.validate_transform_rows(rows)

    def test_matrix_error_result_identity_and_nonfinite_reject(self):
        for field, value in (("ordinal", True), ("maxError", 1.0), ("returnedSameModel", False),
                             ("actual", [1.0] * 15), ("actual", [float("nan")] * 16),
                             ("actual", [float("inf")] * 16), ("actual", [1e200] * 16)):
            rows = transforms()
            rows[0][field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                items.validate_transform_rows(rows)
        rows = transforms()
        rows[8]["actual"][12] += 0.01
        rows[8]["maxError"] = 0.0
        with self.assertRaises(ValueError): items.validate_transform_rows(rows)


class ItemAttributeTest(unittest.TestCase):
    def test_complete_raw_item_attributes_pass(self):
        result = items.validate_attributes(attributes())
        self.assertEqual(72, result["vertices"])
        # Fixed machine WEST origin and outward packed byte are independent fixture facts.
        west = attributes()["models"][0]["rawQuads"][0]["vertexWords"]
        self.assertEqual([0x3da3d70a] * 3, west[:3])
        self.assertEqual(129, west[6])

    def test_wrong_positions_normals_uv_color_hash_and_inventory_reject(self):
        for change in ("position", "normal", "uv", "color", "hash", "missing", "duplicate", "nonfinite", "sprite"):
            data = attributes()
            first = data["models"][0]
            words = first["rawQuads"][0]["vertexWords"]
            if change == "position": words[0] = 0
            elif change == "normal": words[6] = 127
            elif change == "uv": words[4] = 0
            elif change == "color": words[3] = 0
            elif change == "hash": first["quadHash"] += 1
            elif change == "missing": first["rawQuads"].pop()
            elif change == "duplicate": data["models"][2] = deepcopy(data["models"][1])
            elif change == "sprite": first["rawQuads"][0]["spriteBounds"] = [0.5, 0.25, 0, 1]
            else: words[0] = 0x7fc00000
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate_attributes(data)


class ItemCaptureTest(unittest.TestCase):
    def test_rgba_pixels_and_owned_state_reconcile(self):
        for empty, exception in ((False, False), (True, False), (False, True)):
            evidence, image = capture(empty=empty, exception=exception)
            self.assertEqual(0 if empty else 1, items.validate_capture(evidence, image, empty=empty, exception=exception)["foregroundPixels"])

    def test_pixel_hash_foreground_and_state_flags_cannot_override_raw_evidence(self):
        for change in ("hash", "foreground", "pixels", "empty-arrays", "pointer", "filter", "fbo", "z-level"):
            evidence, image = capture()
            if change == "hash": evidence["hash"] = "0" * 64
            elif change == "foreground": evidence["foregroundPixels"] = 2
            elif change == "pixels": image.rgba = bytes((0, 0, 0, 255)) + image.rgba[4:]
            elif change == "empty-arrays": evidence["clientArrayStateBefore"] = evidence["clientArrayStateAfter"] = {}
            elif change == "pointer": evidence["clientArrayStateAfter"]["pointer:32910"] = 1
            elif change == "filter": evidence["atlasFiltersAfter"] = [9729, 9729]
            elif change == "fbo": evidence["framebufferDeleted"] = False
            else: evidence["zLevelAfterNative"] = 50.0
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate_capture(evidence, image)

    def test_next_item_requires_matching_decoded_pixels_and_case(self):
        evidence, image = capture()
        evidence.update(caseId="fast", baselineHash=evidence["hash"], equal=True, differingPixels=0)
        items.validate_capture(evidence, image, next_case="fast", baseline=image)
        altered = SimpleNamespace(width=256, height=256, rgba=bytes((0, 0, 0, 255)) + image.rgba[4:])
        with self.assertRaises(ValueError): items.validate_capture(evidence, image, next_case="fast", baseline=altered)
        with self.assertRaises(ValueError): items.validate_capture(evidence, image, next_case="normal", baseline=image)


class CompleteItemGroupTest(unittest.TestCase):
    def test_complete_registered_group_reconciles_with_bounded_claims(self):
        result = items.validate(*complete_fixture())
        self.assertEqual(list(items.CASES), result["cases"])
        self.assertEqual(17, result["nextUnrelatedDraws"])
        self.assertFalse(result["fullR3MatrixQualified"])
        self.assertFalse(result["consumerMigrationQualified"])
        self.assertTrue(result["screenshotsRequireVisualReview"])
        self.assertFalse(result["arbitraryInheritedStateRestorationClaimed"])
        self.assertEqual("native fixture checks", result["stateEvidence"]["otherDeclaredGlAndLighting"])

    def test_omitted_or_representative_only_actual_hosts_reject(self):
        for change in ("missing", "representative", "duplicate", "enum-only", "one-hand", "fake-entity", "wrong-camera"):
            profile, scenario, artifacts, images = complete_fixture()
            rows = artifacts[items.DATA_ARTIFACT]["cases"]
            if change == "missing": rows.pop()
            elif change == "representative": rows[:] = [rows[0], rows[1], rows[-1]]
            elif change == "duplicate": rows[-1] = deepcopy(rows[0])
            elif change == "enum-only": rows[1]["witnesses"][0]["stack"] = [{"class": "net.minecraftforge.client.ForgeHooksClient", "method": "handleCameraTransforms"}]
            elif change == "one-hand": rows[1]["witnesses"].pop()
            elif change == "fake-entity": rows[3]["entityClass"] = "net.minecraft.entity.Entity"
            else: rows[2]["cameraMode"] = 0
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate(profile, scenario, artifacts, images)

    def test_case_capture_and_raw_gui_state_must_match(self):
        for change in ("sample", "hash", "world", "reload-generation", "gui-frames", "gui-arrays", "player-position"):
            profile, scenario, artifacts, images = complete_fixture()
            data = artifacts[items.DATA_ARTIFACT]
            if change == "sample": data["cases"][0]["pixelSamples"][0]["argb"] ^= 1
            elif change == "hash": data["cases"][1]["hash"] = "0" * 64
            elif change == "world": data["cases"][1]["worldIdentity"] += 1
            elif change == "reload-generation": data["cases"][-1]["generation"] = 1
            elif change == "gui-frames": data["cases"][0]["nativeGuiFrames"] = 23
            elif change == "gui-arrays": data["cases"][0]["guiState"]["clientArraysAfter"]["pointer:32910"] = 1
            else: data["cases"][1]["playerPosition"][0] = 12
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate(profile, scenario, artifacts, images)

    def test_tint_channels_source_immutability_and_callbacks_reconcile(self):
        for change in ("word", "source", "source-alias", "callbacks", "format", "count-type", "missing"):
            profile, scenario, artifacts, images = complete_fixture()
            tint = artifacts[items.DATA_ARTIFACT]["tints"]
            if change == "word": tint["rows"][0]["actualColorWords"][0] ^= 1
            elif change == "source": tint["sourceRawAfter"][0][0] += 1
            elif change == "source-alias": tint["sourceRawBefore"][0][0] = tint["sourceRawAfter"][0][0] = 1
            elif change == "callbacks": tint["rows"][0]["callbacksDelta"] = 5
            elif change == "format": tint["format"] = "BLOCK"
            elif change == "count-type": tint["vertexCounts"][0] = 24.0
            else: tint["rows"].pop()
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate(profile, scenario, artifacts, images)

    def test_native_case_witness_chronology_must_follow_scene_order(self):
        for coordinate in ("tick", "frame", "same-frame"):
            profile, scenario, artifacts, images = complete_fixture()
            rows = artifacts[items.DATA_ARTIFACT]["cases"]
            if coordinate == "same-frame":
                for row in rows:
                    for witness in row["witnesses"]:
                        witness["frame"] = 1
            else:
                rows[5]["witnesses"][0][coordinate] = rows[4]["witnesses"][0][coordinate] - 1
            with self.subTest(coordinate=coordinate), self.assertRaises(ValueError):
                items.validate(profile, scenario, artifacts, images)

    def test_retirement_and_summary_cannot_hide_missing_work(self):
        for change in ("plans", "world", "atlas", "context", "gl", "summary", "next", "owned", "builtin"):
            profile, scenario, artifacts, images = complete_fixture()
            data = artifacts[items.DATA_ARTIFACT]
            if change == "plans": data["plansClosed"] = 7
            elif change == "world": data["worldRetired"] = False
            elif change == "atlas": data["borrowedAtlasAlive"] = False
            elif change == "context": data["activeItemContextEmpty"] = False
            elif change == "gl": data["glError"] = 1280
            elif change == "summary": scenario["itemCases"] = 3
            elif change == "next": data["nextDraws"].pop()
            elif change == "owned": data["ownedDraws"].pop()
            else: data["builtin"][1]["fastDelta"] = 0
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate(profile, scenario, artifacts, images)

    def test_malformed_json_types_reject_as_validation_errors(self):
        for change in ("profile-list", "check-object", "shapes-list", "witness-object", "huge-number"):
            profile, scenario, artifacts, images = complete_fixture()
            if change == "profile-list": profile = []
            elif change == "check-object": profile["checks"][0] = {}
            elif change == "shapes-list": profile["captureShapes"] = []
            elif change == "witness-object": artifacts[items.DATA_ARTIFACT]["cases"][1]["witnesses"][0]["model"] = {}
            else: artifacts[items.DATA_ARTIFACT]["transforms"]["rows"][0]["actual"][0] = 10**1000
            with self.subTest(change=change), self.assertRaises(ValueError): items.validate(profile, scenario, artifacts, images)

    def test_unreported_small_matrix_error_is_not_hidden_by_tolerance(self):
        rows = transforms()
        rows[2]["actual"][12] += 1e-6
        with self.assertRaises(ValueError): items.validate_transform_rows(rows)


if __name__ == "__main__":
    unittest.main()
