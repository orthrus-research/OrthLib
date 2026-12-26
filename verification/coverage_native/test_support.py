import importlib.util
from copy import deepcopy
import hashlib
import json
from collections import Counter
from pathlib import Path
from types import SimpleNamespace
import unittest


SPEC = importlib.util.spec_from_file_location("orthlib_coverage_support_test", Path(__file__).with_name("support.py"))
support = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(support)


class SupportReferenceTest(unittest.TestCase):
    def test_source_inputs_keep_asymmetric_channels_and_checkerboard(self):
        source = support._source_image(32, 24, False)
        self.assertEqual([0, 0, 224, 255], source[:4])
        self.assertEqual([255, 255, 32, 255], source[-4:])
        self.assertEqual([24, 30, 18, 255], support._source_image(32, 24, True)[:4])

    def test_blur_reference_clamps_and_rounds_each_channel(self):
        source = [0, 5, 9, 255, 8, 5, 9, 255, 16, 5, 9, 255]
        self.assertEqual([2, 5, 9, 255, 8, 5, 9, 255, 14, 5, 9, 255], support._three_tap(source, 3, 1, True))
        self.assertEqual(source, support._three_tap(source, 3, 1, False))

    def test_full_effect_graph_has_all_rounds_and_reload_stages(self):
        rows = support._effect_references()
        self.assertEqual(14, len(rows))
        self.assertEqual(67584, sum(len(row["rgba"]) for row in rows))
        self.assertEqual(["initial"] * 6 + ["resized"] * 8, [row["round"] for row in rows])
        self.assertEqual(["reload_blur_h", "reload_blur_v"], [row["stage"] for row in rows[-2:]])
        self.assertEqual([2, 0, 224, 255], rows[0]["rgba"][:4])
        self.assertEqual([24, 30, 66, 255], rows[5]["rgba"][:4])
        self.assertEqual(rows[6]["rgba"], rows[-2]["rgba"])
        self.assertEqual(rows[7]["rgba"], rows[-1]["rgba"])

    def test_java_array_hash_retains_signed_overflow(self):
        self.assertEqual(1, support._java_array_hash([]))
        self.assertEqual(994, support._java_array_hash([1, 2]))
        self.assertEqual(-2147483618, support._java_array_hash([2147483647]))

    def test_bottom_up_readback_is_not_top_left_png_order(self):
        class Image:
            width, height = 1, 2
            rgba = bytes((10, 11, 12, 255, 20, 21, 22, 255))
        self.assertEqual([20, 21, 22, 255, 10, 11, 12, 255], support._image_bottom_up(Image()))

    def test_particle_reference_exhausts_hit_faces_and_destroy_lattices(self):
        rows = support._particle_references()
        self.assertEqual(98, len(rows))
        self.assertEqual(98, len({row["case"] for row in rows}))
        self.assertEqual((0.5, 1 + 1 / 32, 0.5), rows[1]["position"])
        self.assertEqual((0.5, 3 / 32, 0.5), rows[7]["position"])
        self.assertEqual((1 / 8, 1 / 8, 1 / 8), rows[12]["position"])
        self.assertEqual((7 / 8, 7 / 8, 7 / 8), rows[75]["position"])
        self.assertEqual((7 / 8, 1 / 32, 7 / 8), rows[91]["position"])
        self.assertEqual({6}, {row["maxAge"] for row in rows[92:]})

    def test_magenta_predicate_rejects_channel_boundaries(self):
        image = SimpleNamespace(rgba=bytes((90, 50, 71, 255, 91, 50, 70, 255, 91, 50, 71, 255,
                                          60, 0, 255, 255, 255, 0, 40, 255, 82, 45, 63, 255)))
        self.assertEqual(2, support._magenta_pixels(image))


def state_fixture():
    state = {str(key): 0 for key in (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979,
                                    32969, 32968, 32971, 32970, 2932, 2885, 3009, 2900, 3333, 3317)}
    state.update({"enabled:" + str(key): False for key in (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)})
    state.update(depthWrite=True, clearDepth=1.0, alphaReference=0.01, viewport="[0, 0, 960, 540]",
                 color="[1.0, 1.0, 1.0, 1.0]", clearColor="[0.0, 0.0, 0.0, 0.0]",
                 colorMask="[true, true, true, true]", projection=json.dumps([0.0] * 16),
                 modelView=json.dumps([0.0] * 16), lightmapX=0.0, lightmapY=0.0)
    for unit in (33984, 33985):
        state["texture:" + str(unit)] = 0
        state["textureEnabled:" + str(unit)] = True
    return state


def effect_fixture():
    rows = []
    for reference in support._effect_references():
        values = reference["rgba"]
        rows.append({key: reference[key] for key in ("round", "stage", "width", "height")}
                    | {"samples": len(values), "maximumChannelError": 0, "actualHash": support._java_array_hash(values),
                       "expectedHash": support._java_array_hash(values), "actualRgba": list(values)})
    lifecycle = {"generationBeforeFailure": 1, "generationAfterFailure": 1, "requestedAfterFailure": 2,
                 "generationAfterReload": 4, "callbackProgramBefore": 0, "callbackProgramAfter": 0,
                 "callbackActiveBindings": 0, "programCreated": 4, "programDeleted": 4,
                 "shaderCreated": 10, "shaderDeleted": 10, "liveProgramObjects": 0,
                 "pendingRetirements": 0, "activeBindings": 0, "createdTextures": 12, "createdFramebuffers": 12,
                 "liveTextures": 0, "liveFramebuffers": 0, "borrowedInputsUnchanged": True,
                 "stateBefore": state_fixture(), "stateAfter": state_fixture(),
                 "packBufferBefore": 0, "packBufferAfter": 0, "unpackBufferBefore": 0, "unpackBufferAfter": 0,
                 "pixelStoreBefore": {str(key): 0 for key in (3330, 3331, 3332, 3314, 3315, 3316)},
                 "pixelStoreAfter": {str(key): 0 for key in (3330, 3331, 3332, 3314, 3315, 3316)}}
    data = {"scope": "independent separable three-tap blur and threshold-additive bloom; no donor algorithm parity",
            "channelTolerance": 2, "stages": rows, "lifecycle": lifecycle}
    images = {}
    for path, identity in support.EFFECT_CAPTURE_STAGES.items():
        row = next(row for row in rows if (row["round"], row["stage"]) == identity)
        stride = row["width"] * 4
        image = bytes(value for y in range(row["height"] - 1, -1, -1)
                      for value in row["actualRgba"][y * stride:(y + 1) * stride])
        images[path] = SimpleNamespace(width=row["width"], height=row["height"], rgba=image)
    before = {"closed": True, "contextLost": False, "resources": 0, "nativeObjects": 4,
              "pendingRetirements": 4, "activeBindings": 0, "createdPrograms": 4, "deletedPrograms": 0,
              "createdShaders": 10, "deletedShaders": 10, "abandonedObjects": 0, "deletionAttempts": 10,
              "deletionFailures": 0, "diagnostics": [{"operation": "replace-fragment",
                  "message": "coverage-intentional-bad-stage: java.lang.IllegalStateException: driver compile diagnostic"}]}
    after = deepcopy(before)
    after.update(nativeObjects=0, pendingRetirements=0, deletedPrograms=4, deletionAttempts=14)
    scenario = {"effectStages": 14, "effectFramebufferCount": 12, "effectMaxChannelError": 0,
                "effectRetirementBeforeDrain": before, "effectRetirementDrain": {"attempted": 4, "deleted": 4, "pending": 0},
                "effectRetirementAfterDrain": after, "effectRetirementAttachments": {"liveTextures": 0, "liveFramebuffers": 0}}
    return data, scenario, images


class SupportEffectTest(unittest.TestCase):
    def setUp(self):
        self.data, self.scenario, self.images = effect_fixture()

    def validate(self):
        return support._effects(self.data, self.scenario, self.images)

    def test_complete_all_pixel_graph_is_admitted(self):
        result = self.validate()
        self.assertEqual(14, len(result["cases"]))
        self.assertEqual(67584, result["channelSamples"])
        self.assertEqual({"pendingBeforeDrain": 4, "attempted": 4, "deleted": 4, "pendingAfterDrain": 0,
                          "liveNativeObjects": 0, "liveTextures": 0, "liveFramebuffers": 0, "deletionFailures": 0},
                         result["retirement"])

    def test_omitted_duplicate_reordered_stage_is_rejected(self):
        for mode in ("omit", "duplicate", "reorder"):
            with self.subTest(mode=mode):
                self.setUp()
                if mode == "omit": self.data["stages"].pop()
                elif mode == "duplicate": self.data["stages"][7] = deepcopy(self.data["stages"][6])
                else: self.data["stages"][0:2] = self.data["stages"][1::-1]
                with self.assertRaises(ValueError): self.validate()


def particle_fixture():
    creation, final = [], []
    for index, reference in enumerate(support._particle_references()):
        x, y, z = reference["position"]
        row = {"id": index, "type": reference["type"], "face": reference["face"], "thin": reference["thin"],
               "x": x, "y": y, "z": z, "generation": 3 if index < 92 else 4,
               "red": .92, "green": .1, "blue": .75, "updates": 0, "renders": 0,
               "staleRenders": 0, "alive": True, "age": 0, "maxAge": reference["maxAge"]}
        creation.append(row)
        final.append(dict(row, updates=reference["maxAge"] + 1, renders=2, age=reference["maxAge"] + 1, alive=False))
    atlas = []
    for name, generation, value in (("before", 3, 10), ("animated", 3, 20), ("reloaded", 4, 10)):
        channels = [value, value + 1, value + 2, 255] * 4
        atlas.append({"stage": name, "generation": generation, "name": "minecraft:blocks/lava_still", "width": 2, "height": 2,
                      "minU": .25, "maxU": .5, "minV": .5, "maxV": .75, "frames": 2, "distinctSourceFrames": 2,
                      "sourceFrameHashes": [123, 456], "gpuHash": support._java_array_hash(channels), "gpuRgba": channels})
    data = {"seed": 472026, "initialCount": 92, "reloadCount": 6, "missingSpriteRejected": 1,
            "initialMagentaPixels": 20, "reloadMagentaPixels": 6, "baselineMagentaPixels": 0, "finalMagentaPixels": 0,
            "expiredInitialRenderCount": 184, "initial": creation, "final": final, "atlas": atlas,
            "scope": "Native client particle manager and supplied sprites/bounds; no landing world-ray or replacement particle engine"}
    scenario = {"atlasInitialGeneration": 3, "atlasFinalGeneration": 4, "particleCount": 98,
                "particleNativeRenderCalls": 196, "expiredInitialRenderCount": 184, "particleStaleRenderCalls": 0,
                "particleInitialMagentaPixels": 20, "particleReloadMagentaPixels": 6, "baselineMagentaPixels": 0, "finalMagentaPixels": 0}
    images = {}
    for name, count in (("particles_baseline", 0), ("particles", 20), ("particles_reloaded", 6), ("particles_retired", 0)):
        rgba = bytes((100, 0, 100, 255)) * count + bytes((0, 0, 0, 255)) * (960 * 540 - count)
        images["screenshots/support-" + name + ".png"] = SimpleNamespace(width=960, height=540, rgba=rgba)
    camera = {"position": [.75, 6.5, -5.0], "motion": [0.0, 0.0, 0.0], "yaw": 0.0, "pitch": 25.0,
              "allowFlying": True, "isFlying": True, "creativeMode": True}
    specifications = (("InitialAdmission", 100, 10, 100, 10, 3, -1, creation[:92]),
                      ("InitialCapture", 103, 13, 100, 10, 3, 20, [dict(row, updates=3, age=3, renders=1) for row in creation[:92]]),
                      ("InitialExpired", 118, 28, 100, 10, 3, -1, final[:92]),
                      ("ReloadAdmission", 129, 31, 129, 31, 4, -1, creation[92:]),
                      ("ReloadCapture", 132, 34, 129, 31, 4, 6, [dict(row, updates=3, age=3, renders=1) for row in creation[92:]]),
                      ("FinalExpired", 143, 45, 129, 31, 4, 0, final))
    for name, tick, frame, admission_tick, admission_frame, generation, pixels, rows in specifications:
        scenario["particle" + name] = {"tick": tick, "frame": frame, "admissionTick": admission_tick, "admissionFrame": admission_frame,
                                       "atlasGeneration": generation, "magentaPixels": pixels, "camera": deepcopy(camera), "particles": deepcopy(rows)}
    scenario["particleReloadCompleted"] = {"tick": 118, "frame": 28, "durationNanos": 400_000_000,
                                          "atlasGeneration": 4, "camera": deepcopy(camera)}
    frames = [{"tick": 128, "frame": 29, "elapsedTicks": 10, "stableFrames": 0},
              {"tick": 129, "frame": 30, "elapsedTicks": 1, "stableFrames": 1},
              {"tick": 129, "frame": 31, "elapsedTicks": 0, "stableFrames": 2}]
    scenario["particleReloadFrames"] = frames
    for index, row in enumerate(frames):
        scenario["particleReloadFrame" + str(index)] = deepcopy(row)
    return data, scenario, images


def picking_fixture():
    rows = support._pick_references()
    observations = {"casesPerSide": 957, "totalEvaluations": 1914, "rowSchema": 1,
                    "caseGroups": dict(Counter(row["group"] for row in rows)),
                    "clientRows": rows, "serverRows": deepcopy(rows), "clientRowsDigest": support._row_digest(rows),
                    "serverRowsDigest": support._row_digest(rows), "rowDigestFormat": support.PICK_DIGEST_FORMAT,
                    "clientThreadId": 40, "serverThreadId": 41, "clientWorldRemote": True, "serverWorldRemote": False,
                    "originCount": 3, "origins": [list(origin) for origin in support.PICK_ORIGINS],
                    "policyOwner": "probe-owned cover/pipe/primary/grid adapter",
                    "geometryOwner": "identical explicitly supplied immutable shapes",
                    "nativeScope": "actual client and integrated-server threads in one installed client process",
                    "blockOrProviderReadScope": "adapter performs no block/provider query or world ray trace",
                    "dedicatedServerQualified": False, "consumerAdapterQualified": False}
    return {"cases": 957, "clientThread": True, "serverThread": True, "worldSideParity": True,
            "clientDigest": "a" * 64, "serverDigest": "a" * 64, "observations": observations}


class SupportParticleTest(unittest.TestCase):
    def setUp(self):
        self.data, self.scenario, self.images = particle_fixture()

    def validate(self):
        return support._particles(self.data, self.scenario, self.images)

    def test_exact_native_manager_and_sprite_inventory_is_admitted(self):
        result = self.validate()
        self.assertEqual(101, len(result["cases"]))
        self.assertEqual(196, result["nativeRenderCalls"])

    def test_missing_duplicate_or_changed_particle_case_rejects(self):
        for change in ("omit", "duplicate", "face", "position", "thin", "tint", "generation", "lifetime"):
            with self.subTest(change=change):
                self.setUp()
                if change == "omit": self.data["final"].pop()
                elif change == "duplicate": self.data["final"][1] = self.data["final"][0]
                else:
                    field, value = {"face": ("face", 5), "position": ("y", 0), "thin": ("thin", True),
                                    "tint": ("blue", .5), "generation": ("generation", 4), "lifetime": ("maxAge", 2)}[change]
                    self.data["final"][0][field] = value
                with self.assertRaises(ValueError): self.validate()

    def test_actual_native_callbacks_retirement_and_summary_reconcile(self):
        for field, value in (("updates", 0), ("renders", 0), ("staleRenders", 1), ("alive", True), ("age", 0)):
            with self.subTest(field=field):
                self.setUp(); self.data["final"][0][field] = value
                with self.assertRaises(ValueError): self.validate()
        for field in ("particleCount", "particleNativeRenderCalls", "expiredInitialRenderCount", "particleStaleRenderCalls"):
            with self.subTest(field=field):
                self.setUp(); self.scenario[field] += 1
                with self.assertRaises(ValueError): self.validate()

    def test_native_capture_counts_and_baseline_are_reconciled(self):
        for name in ("particles_baseline", "particles", "particles_reloaded", "particles_retired"):
            with self.subTest(name=name):
                self.setUp(); image = self.images["screenshots/support-" + name + ".png"]
                image.rgba = bytes((0, 0, 0, 255)) * (960 * 540) if name in ("particles", "particles_reloaded") else bytes((100, 0, 100, 255)) + image.rgba[4:]
                with self.assertRaises(ValueError): self.validate()

    def test_atlas_animation_requires_actual_changed_samples_and_complete_sources(self):
        for change in ("missing", "same_gpu", "hash", "source_count", "generation", "uv", "dimensions"):
            with self.subTest(change=change):
                self.setUp(); atlas = self.data["atlas"]
                if change == "missing": atlas.pop()
                elif change == "same_gpu":
                    atlas[1]["gpuRgba"] = atlas[0]["gpuRgba"]
                    atlas[1]["gpuHash"] = atlas[0]["gpuHash"]
                elif change == "hash": atlas[0]["gpuHash"] += 1
                elif change == "source_count": atlas[1]["distinctSourceFrames"] = 1
                elif change == "generation": atlas[2]["generation"] = 3
                elif change == "uv": atlas[0]["maxU"] = atlas[0]["minU"]
                else: atlas[0]["width"] = 65
                with self.assertRaises(ValueError): self.validate()


class SupportParticlePhaseTest(unittest.TestCase):
    def setUp(self):
        self.data, self.scenario, self.images = particle_fixture()

    def validate(self, scenario=None):
        return support._particle_phases(self.data, self.scenario if scenario is None else scenario, 3, 4)

    def test_native_catchup_precedes_admission_without_changing_lifetime(self):
        result = self.validate()
        self.assertEqual(3, result["reloadFrameWitnesses"])
        self.assertEqual(2, result["stableFramesAtAdmission"])
        self.assertEqual(129, result["reloadAdmissionTick"])
        self.assertEqual(3, result["reloadCaptureTickDelta"])
        self.assertEqual({6}, {row["maxAge"] for row in self.data["initial"][92:]})
        self.assertEqual({7}, {row["age"] for row in self.data["final"][92:]})

    def test_all_native_phase_and_reload_observations_are_mandatory(self):
        keys = ("particleInitialAdmission", "particleInitialCapture", "particleInitialExpired", "particleReloadAdmission",
                "particleReloadCapture", "particleFinalExpired", "particleReloadCompleted", "particleReloadFrames", "particleReloadFrame0")
        for key in keys:
            with self.subTest(key=key):
                scenario = deepcopy(self.scenario); scenario.pop(key)
                with self.assertRaises(ValueError): self.validate(scenario)
        self.scenario.pop("particleReloadFrames")
        with self.assertRaises(ValueError): support._particles(self.data, self.scenario, self.images)

    def test_camera_actual_pose_flight_and_motion_are_independently_checked(self):
        for field, value in (("position", [.75,4.,-5.]), ("motion", [0.,-.08,0.]), ("yaw", 1.), ("pitch", 24.),
                             ("allowFlying", False), ("isFlying", False), ("creativeMode", False), ("yaw", float("nan"))):
            with self.subTest(field=field):
                scenario = deepcopy(self.scenario)
                scenario["particleReloadCapture"]["camera"][field] = value
                with self.assertRaises(ValueError): self.validate(scenario)
        scenario = deepcopy(self.scenario); scenario["particleReloadCompleted"]["camera"] = {}
        with self.assertRaises(ValueError): self.validate(scenario)

    def test_birth_live_capture_and_expired_snapshots_cross_bind_final_data(self):
        for phase, field, value in (("InitialAdmission", "updates", 1), ("InitialExpired", "renders", 3),
                                    ("ReloadCapture", "alive", False), ("ReloadCapture", "age", 7),
                                    ("ReloadCapture", "updates", 0), ("ReloadCapture", "renders", 0),
                                    ("ReloadCapture", "staleRenders", 1), ("ReloadCapture", "red", .1),
                                    ("FinalExpired", "alive", True), ("InitialExpired", "staleRenders", False)):
            with self.subTest(phase=phase, field=field):
                scenario = deepcopy(self.scenario)
                scenario["particle" + phase]["particles"][0][field] = value
                with self.assertRaises(ValueError): self.validate(scenario)
        scenario = deepcopy(self.scenario); scenario["particleReloadCapture"]["particles"].pop()
        with self.assertRaises(ValueError): self.validate(scenario)

    def test_phase_counts_generations_pixels_and_native_order_reject_substitution(self):
        for phase, field, value in (("InitialAdmission", "admissionTick", 99), ("InitialCapture", "tick", 102),
                                    ("InitialExpired", "tick", 117), ("InitialExpired", "frame", 13),
                                    ("ReloadAdmission", "tick", 128), ("ReloadCapture", "atlasGeneration", 3),
                                    ("ReloadCapture", "magentaPixels", 5), ("FinalExpired", "tick", 142),
                                    ("ReloadCompleted", "frame", 29), ("ReloadCompleted", "durationNanos", 0)):
            with self.subTest(phase=phase, field=field):
                scenario = deepcopy(self.scenario)
                scenario["particle" + phase][field] = value
                with self.assertRaises(ValueError): self.validate(scenario)

    def test_frame_barrier_reconciles_each_delta_stable_count_and_native_witness(self):
        for mode in ("delta", "gap", "stable", "bool", "witness", "extra", "duplicate"):
            with self.subTest(mode=mode):
                scenario = deepcopy(self.scenario)
                frames = scenario["particleReloadFrames"]
                if mode == "delta": frames[0]["elapsedTicks"] = 0
                elif mode == "gap": frames[0]["frame"] += 1
                elif mode == "stable": frames[1]["stableFrames"] = 2
                elif mode == "bool": frames[0]["stableFrames"] = False
                elif mode == "witness": scenario["particleReloadFrame1"]["tick"] += 1
                elif mode == "extra": scenario["particleReloadFrame3"] = deepcopy(frames[-1])
                else: frames[1] = deepcopy(frames[0])
                with self.assertRaises(ValueError): self.validate(scenario)


class SupportPickingTest(unittest.TestCase):
    def setUp(self):
        self.data = picking_fixture()
        self.scenario = {"pickCasesPerSide": 957}

    def validate(self):
        return support._picking(self.data, self.scenario)

    def test_complete_picking_side_rows_are_independently_validated(self):
        result = self.validate()
        self.assertEqual(957, result["numericCasesPerSide"])
        self.assertEqual(1914, result["totalNumericEvaluations"])
        self.assertFalse(result["consumerAdapterQualified"])
        self.assertEqual(216, result["groups"]["quarter-boundary"])

    def test_digest_serialization_has_fixed_double_bit_fields(self):
        row = support._pick_references()[0]
        self.assertEqual("0000000000000000", support._bits(0))
        self.assertEqual("8000000000000000", support._bits(-0.0))
        literal = ("0:0|primary-grid|PRIMARY:GRID|H|0,0,0|"
                   "3fc0000000000000,bff0000000000000,3fc0000000000000|"
                   "3fc0000000000000,3fe0000000000000,3fc0000000000000|DOWN|UP|0|"
                   "3fe5555555555555|3fc0000000000000,0000000000000000,3fc0000000000000|"
                   "3fc0000000000000,0000000000000000,3fc0000000000000\n")
        self.assertEqual(hashlib.sha256(literal.encode("utf-8")).hexdigest(), support._row_digest([row]))
        miss = support._pick_references()[312]
        literal_miss = ("0:312|contained-miss|PLAIN|M|0,0,0|"
                        "3fd0000000000000,3fe0000000000000,3fe0000000000000|"
                        "3fe8000000000000,3fe0000000000000,3fe0000000000000|-|-|-1|-|-|-\n")
        self.assertEqual(hashlib.sha256(literal_miss.encode("utf-8")).hexdigest(), support._row_digest([miss]))
        modified = dict(row, rayStart=[row["rayStart"][0], -0.0, row["rayStart"][2]])
        self.assertNotEqual(support._row_digest([row]), support._row_digest([modified]))

    def test_policy_geometry_order_and_each_side_rows_cannot_be_substituted(self):
        for key, value in (("id", "0:1"), ("payload", "PLAIN"), ("selectedFace", "DOWN"), ("geometricFace", "UP"),
                           ("fraction", .5), ("shapeIndex", 1), ("localHit", [0, 0, 0]), ("worldHit", [1, 1, 1]),
                           ("rayEnd", [.5, .5, .5]), ("hit", False)):
            with self.subTest(key=key):
                self.setUp(); self.data["observations"]["clientRows"][0][key] = value
                with self.assertRaises(ValueError): self.validate()
        for side in ("client", "server"):
            self.setUp(); self.data["observations"][side + "Rows"].pop()
            with self.subTest(side=side), self.assertRaises(ValueError): self.validate()

    def test_side_parity_hash_group_counts_and_scope_cannot_be_forged(self):
        for field, value in (("clientRowsDigest", "0" * 64), ("serverThreadId", 40), ("serverWorldRemote", True),
                             ("dedicatedServerQualified", True), ("consumerAdapterQualified", True), ("totalEvaluations", 957)):
            with self.subTest(field=field):
                self.setUp(); self.data["observations"][field] = value
                with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data["observations"]["caseGroups"]["quarter-boundary"] = 215
        with self.assertRaises(ValueError): self.validate()


class SupportIntegrationTest(unittest.TestCase):
    def setUp(self):
        effects, effect_scenario, effect_images = effect_fixture()
        particles, particle_scenario, particle_images = particle_fixture()
        self.artifacts = dict(zip(support.ARTIFACTS, (effects, particles, picking_fixture())))
        self.scenario = effect_scenario | particle_scenario | {"pickCasesPerSide": 957}
        self.images = effect_images | particle_images
        self.profile = {"cases": list(support.NATIVE_CASES)}

    def test_complete_group_separates_rendered_and_numeric_cases(self):
        result = support.validate(self.profile, self.scenario, self.artifacts, self.images)
        self.assertEqual(115, len(result["cases"]))
        self.assertEqual(40, result["clientThreadId"])
        self.assertEqual(1914, result["picking"]["totalNumericEvaluations"])
        self.assertFalse(result["libraryMatrixComplete"])
        self.assertFalse(result["ownerMigrationQualified"])

    def test_missing_native_case_profile_or_artifact_rejects(self):
        self.profile["cases"].pop()
        with self.assertRaises(ValueError): support.validate(self.profile, self.scenario, self.artifacts, self.images)
        self.setUp(); self.artifacts.pop(support.ARTIFACTS[2])
        with self.assertRaises(ValueError): support.validate(self.profile, self.scenario, self.artifacts, self.images)


    def test_malformed_root_data_rejects_as_value_error(self):
        for name in ("profile", "scenario", "artifacts", "images"):
            with self.subTest(root=name):
                self.setUp(); setattr(self, name, None)
                with self.assertRaises(ValueError):
                    support.validate(self.profile, self.scenario, self.artifacts, self.images)
        for artifact in support.ARTIFACTS:
            with self.subTest(artifact=artifact):
                self.setUp(); self.artifacts[artifact] = []
                with self.assertRaises(ValueError):
                    support.validate(self.profile, self.scenario, self.artifacts, self.images)


class SupportRetirementTest(unittest.TestCase):
    def setUp(self):
        self.data, self.scenario, self.images = effect_fixture()

    def validate(self, scenario=None, lifecycle=None):
        return support._effect_retirement(self.scenario if scenario is None else scenario,
                                          self.data["lifecycle"] if lifecycle is None else lifecycle)

    def test_every_retirement_observation_is_mandatory_for_complete_effects(self):
        for key in ("effectRetirementBeforeDrain", "effectRetirementDrain", "effectRetirementAfterDrain", "effectRetirementAttachments"):
            with self.subTest(key=key):
                scenario = deepcopy(self.scenario)
                scenario.pop(key)
                with self.assertRaises(ValueError): support._effects(self.data, scenario, self.images)

    def test_pre_and_post_snapshot_inventory_and_each_counter_are_checked(self):
        for phase in ("BeforeDrain", "AfterDrain"):
            key = "effectRetirement" + phase
            for field, value in self.scenario[key].items():
                if field == "diagnostics": continue
                with self.subTest(phase=phase, field=field):
                    scenario = deepcopy(self.scenario)
                    scenario[key][field] = not value if type(value) is bool else value + 1
                    with self.assertRaises(ValueError): self.validate(scenario)
            for mode in ("missing", "extra", "bool"):
                with self.subTest(phase=phase, mode=mode):
                    scenario = deepcopy(self.scenario)
                    if mode == "missing": scenario[key].pop("nativeObjects")
                    elif mode == "extra": scenario[key]["nativeObjectsActuallyZero"] = True
                    else: scenario[key]["nativeObjects"] = False
                    with self.assertRaises(ValueError): self.validate(scenario)

    def test_drain_requires_four_actual_successful_attempts_and_no_pending_objects(self):
        for change, value in (("attempted", 0), ("deleted", 3), ("pending", 1), ("attempted", True), ("extra", 0)):
            with self.subTest(change=change, value=value):
                scenario = deepcopy(self.scenario)
                scenario["effectRetirementDrain"][change] = value
                with self.assertRaises(ValueError): self.validate(scenario)
        scenario = deepcopy(self.scenario)
        scenario["effectRetirementDrain"] = None
        with self.assertRaises(ValueError): self.validate(scenario)

    def test_diagnostics_retain_only_unchanged_intentional_fragment_failure(self):
        for mode in ("empty", "extra", "operation", "message", "length", "changed"):
            with self.subTest(mode=mode):
                scenario = deepcopy(self.scenario)
                diagnostics = scenario["effectRetirementAfterDrain"]["diagnostics"]
                if mode == "empty": diagnostics.clear()
                elif mode == "extra": diagnostics.append(dict(diagnostics[0]))
                elif mode == "operation": diagnostics[0]["operation"] = "delete"
                elif mode == "message": diagnostics[0]["message"] = "unrelated failure"
                elif mode == "length": diagnostics[0]["message"] += "x" * 4096
                else: diagnostics[0]["message"] += " changed while draining"
                with self.assertRaises(ValueError): self.validate(scenario)

    def test_driver_diagnostic_text_is_variable_within_the_source_bound(self):
        for phase in ("BeforeDrain", "AfterDrain"):
            self.scenario["effectRetirement" + phase]["diagnostics"][0]["message"] = (
                "coverage-intentional-bad-stage: a different native driver's bounded compiler message")
        self.assertEqual(4, self.validate()["deleted"])

    def test_attachment_observations_and_final_lifecycle_must_reconcile(self):
        for field in ("liveTextures", "liveFramebuffers"):
            with self.subTest(field=field):
                scenario = deepcopy(self.scenario)
                scenario["effectRetirementAttachments"][field] = 1
                with self.assertRaises(ValueError): self.validate(scenario)
        for field in ("programCreated", "programDeleted", "shaderCreated", "shaderDeleted", "liveProgramObjects",
                      "pendingRetirements", "activeBindings", "liveTextures", "liveFramebuffers"):
            with self.subTest(lifecycle=field):
                lifecycle = deepcopy(self.data["lifecycle"])
                lifecycle[field] += 1
                with self.assertRaises(ValueError): self.validate(lifecycle=lifecycle)


class SupportEffectAdverseTest(unittest.TestCase):
    def setUp(self):
        self.data, self.scenario, self.images = effect_fixture()

    def validate(self):
        return support._effects(self.data, self.scenario, self.images)

    def test_claimed_error_cannot_hide_wrong_pixels(self):
        self.data["stages"][0]["actualRgba"][0] += 3
        with self.assertRaises(ValueError): self.validate()

    def test_registered_two_channel_tolerance_is_inclusive(self):
        row = self.data["stages"][0]
        row["actualRgba"][0] += 2
        row["maximumChannelError"] = 2
        row["actualHash"] = support._java_array_hash(row["actualRgba"])
        self.scenario["effectMaxChannelError"] = 2
        self.assertEqual(2, self.validate()["maximumChannelError"])

    def test_actual_expected_hash_and_summary_must_reconcile(self):
        for field in ("actualHash", "expectedHash", "maximumChannelError", "samples"):
            with self.subTest(field=field):
                self.setUp(); self.data["stages"][0][field] += 1
                with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.scenario["effectMaxChannelError"] = 1
        with self.assertRaises(ValueError): self.validate()

    def test_missing_capture_and_flipped_or_changed_pixels_are_rejected(self):
        name = "screenshots/support-blur_initial.png"
        for mode in ("omit", "flip", "pixel", "dimensions"):
            with self.subTest(mode=mode):
                self.setUp(); image = self.images[name]
                if mode == "omit": self.images.pop(name)
                elif mode == "flip": image.rgba = bytes(self.data["stages"][1]["actualRgba"])
                elif mode == "pixel": image.rgba = bytes((image.rgba[0] ^ 1,)) + image.rgba[1:]
                else: image.width -= 1
                with self.assertRaises(ValueError): self.validate()

    def test_cleanup_failure_or_empty_state_cannot_pass(self):
        for field, value in (("liveTextures", 1), ("programDeleted", 3), ("shaderDeleted", 9),
                             ("borrowedInputsUnchanged", False), ("generationAfterFailure", 2),
                             ("generationAfterReload", 1), ("callbackActiveBindings", 1),
                             ("callbackProgramAfter", 7), ("packBufferAfter", 1), ("stateBefore", {})):
            with self.subTest(field=field):
                self.setUp(); self.data["lifecycle"][field] = value
                with self.assertRaises(ValueError): self.validate()

    def test_bool_counts_nonfinite_state_and_forged_scope_reject(self):
        for change in ("bool", "nan", "scope", "state-capability"):
            with self.subTest(change=change):
                self.setUp()
                if change == "bool": self.data["stages"][0]["actualRgba"][0] = True
                elif change == "nan": self.data["lifecycle"]["stateBefore"]["lightmapX"] = float("nan")
                elif change == "scope": self.data["scope"] = "donor algorithm parity"
                else:
                    for field in ("stateBefore", "stateAfter"):
                        self.data["lifecycle"][field]["99999"] = self.data["lifecycle"][field].pop("36006")
                with self.assertRaises(ValueError): self.validate()

    def test_pixel_transfer_state_inventory_types_and_restoration_reconcile(self):
        for mutation in ("missing", "substitute", "negative", "bool", "changed"):
            with self.subTest(mutation=mutation):
                self.setUp()
                state = self.data["lifecycle"]["pixelStoreAfter"]
                if mutation == "missing": state.pop("3330")
                elif mutation == "substitute": state["3333"] = state.pop("3330")
                elif mutation == "negative": state["3316"] = -1
                elif mutation == "bool": state["3316"] = False
                else: state["3316"] = 1
                with self.assertRaises(ValueError): self.validate()


if __name__ == "__main__":
    unittest.main()
