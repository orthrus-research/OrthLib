"""Adversarial tests of native-route, raw-buffer and projected-pixel admission."""
import importlib.util
from copy import deepcopy
import json
from pathlib import Path
import struct
from types import SimpleNamespace
import unittest


SPEC = importlib.util.spec_from_file_location("orthlib_tile_dispatch_test", Path(__file__).with_name("tile_dispatch.py"))
dispatch = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(dispatch)


IDENTITY = [1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,1.]
PROJECTION = [.2,0.,0.,0.,0.,.5,0.,0.,0.,0.,.2,0.,0.,0.,0.,1.]


def signed(value):
    return value if value < 2**31 else value - 2**32


def fword(value):
    return struct.unpack("<i", struct.pack("<f", value))[0]


def state_fixture():
    row = {str(key): 0 for key in (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979,
                                  32969, 32968, 32971, 32970, 2932, 2885, 3009, 2900, 3333, 3317)}
    row.update({"enabled:" + str(key): False for key in (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)})
    row.update(depthWrite=True, clearDepth=1., alphaReference=.01, viewport="[0, 0, 960, 540]",
               color="[1.0, 1.0, 1.0, 1.0]", clearColor="[0.0, 0.0, 0.0, 0.0]",
               colorMask="[true, true, true, true]", projection=json.dumps(PROJECTION),
               modelView=json.dumps(IDENTITY), lightmapX=240., lightmapY=240.)
    for unit in (33984, 33985):
        row["texture:" + str(unit)] = 1
        row["textureEnabled:" + str(unit)] = True
    return row


def extra_fixture():
    row = {"integer:" + str(key): 0 for key in (34964, 34965, 34017, 2993)}
    row.update({"enabled:" + str(key): False for key in (32884, 32885, 32886, 32887, 32889, 32823)})
    row.update({"polygonFactor": 0., "polygonUnits": 0., "textureArray:33984": False, "textureArray:33985": False})
    return row


def callback_fixture(route, frame):
    fast = route == "fast"
    position, callback = ([11,9,-8], [1.,-.5,3.]) if fast else ([8,9,-8], [-2.,-.5,3.])
    tile_class = dispatch._SCENE + ("$FastTile" if fast else "$NormalTile")
    renderer_class = dispatch._SCENE + ("$BatchRenderer" if fast else "$NormalRenderer")
    row = {"frame": frame, "route": route, "thread": 40, "tileIdentity": 42 if fast else 41,
           "tileClass": tile_class, "rendererClass": renderer_class, "hasFastRenderer": fast, "registryMatches": True,
           "stackClasses": [dispatch._SCENE, renderer_class, "net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher",
                            "net.minecraft.client.renderer.RenderGlobal", "net.minecraft.client.renderer.EntityRenderer"],
           "worldIdentity": 43, "worldMatches": True, "position": position, "bodyLightingPosition": list(position),
           "coverLightingPosition": [position[0], position[1], position[2] - 1],
           "bodyCombinedLight": 0x00f000f0, "coverCombinedLight": 0x00f000e0,
           "destroyStage": -1, "renderPass": 0, "partialTicks": .25, "alpha": 1., "callback": callback,
           "projection": list(PROJECTION), "modelView": list(IDENTITY), "viewport": [0,0,960,540],
           "ownedStagingIdentity": 45 if fast else 44, "bodyVertices": 24, "coverVertices": 24,
           "bodyPlanIdentity": 103 if fast else 101, "coverPlanIdentity": 104 if fast else 102,
           "atlasGeneration": 1, "stateBefore": state_fixture(), "stateAfter": state_fixture(),
           "extraStateBefore": extra_fixture(), "extraStateAfter": extra_fixture(), "stateRestored": True}
    words = []
    for part in ("body", "cover"):
        red, green, blue = dispatch._RGB[route, part]
        color = signed(0xff000000 | blue << 16 | green << 8 | red)
        for face in dispatch._cuboid_vertices(part):
            for vertex in face:
                words.extend([fword(local + translation) for local, translation in zip(vertex, callback)]
                             + [color, fword(.25), fword(.75), 0x00f000f0])
    row["nativeWords"] = words
    if fast:
        prefix = [0,0,0,-1,0,0,0x00f000f0] * 4
        row.update(borrowedIdentity=46, singletonIdentity=47, privateNativeBatch=True, borrowedBefore=4, borrowedAfter=52,
                   prefixBefore=prefix, prefixAfter=list(prefix), appendedWords=list(words), prefixPreserved=True,
                   suffixExact=True, borrowedFormatPreserved=True)
    else:
        row["ownedVerticesAfterUpload"] = 0
    return row


def fixture():
    data = {"schema": "orthlib.coverage.tile-dispatch/1", "ownerThread": 40, "normalPosition": [8,9,-8], "fastPosition": [11,9,-8],
            "frames": [], "plans": [], "plansCreated": 8, "plansClosed": 8, "worldAbsentAtRetirement": True,
            "normalStagingVerticesAtClose": 0, "fastStagingVerticesAtClose": 0,
            "atlasTextureBeforeClose": 8, "atlasTextureAfterClose": 8, "atlasAlive": True, "scope": dispatch.SCOPE}
    for index in range(8):
        data["plans"].append({"generation": index // 4 + 1, "kind": dispatch._KINDS[index % 4], "identity": 101 + index,
                              "quadCount": 6, "usableBeforeClose": True, "usableAfterClose": False})
    images = {}
    for frame_number, phase in ((10, "front"), (12, "repeat")):
        callbacks = {route: callback_fixture(route, frame_number) for route in ("normal", "fast")}
        name, path = "tile_dispatch_" + phase, "screenshots/surfaces-tile_dispatch_" + phase + ".png"
        rgba = bytearray(bytes((0,0,0,255)) * (960 * 540))
        image = SimpleNamespace(width=960, height=540, rgba=b"")
        samples = []
        for route, part in dispatch._RGB:
            local = dispatch._POINT[part]
            x, y = dispatch._screen(callbacks[route], local, image)
            color = list(dispatch._RGB[route, part]) + [255]
            for dy in range(-2, 3):
                for dx in range(-2, 3):
                    offset = ((y + dy) * 960 + x + dx) * 4
                    rgba[offset:offset + 4] = bytes(color)
            samples.append({"route": route, "part": part, "local": list(local), "screen": [x,y],
                            "expectedRgb": list(dispatch._RGB[route, part]), "rgba": [list(color) for _ in range(25)],
                            "matchingPixels": 25, "passed": True})
        image.rgba = bytes(rgba)
        images[path] = image
        data["frames"].append({"frame": frame_number, **callbacks, "normalCallbacks": 1, "fastCallbacks": 1,
                               "afterBatch": {"thread": 40, "bufferIdentity": 46, "vertices": 0, "drawMode": 7, "blockFormat": True, "partialTicks": .25},
                               "pixels": {"name": name, "capture": path, "width": 960, "height": 540, "samples": samples, "passed": True}})
    return data, images


class TileDispatchTest(unittest.TestCase):
    def setUp(self):
        self.data, self.images = fixture()

    def validate(self):
        return dispatch.validate(self.data, self.images)

    def test_two_actual_frames_admit_all_eight_separate_parts(self):
        result = self.validate()
        self.assertEqual(list(dispatch.CASE_IDS), result["cases"])
        self.assertEqual(4, result["nativeCallbacks"])
        self.assertEqual(192, result["nativeVertices"])
        self.assertEqual(200, result["patchSamples"])
        self.assertEqual(40, result["clientThreadId"])
        self.assertEqual(43, result["worldIdentity"])
        self.assertEqual(1, result["capturedPlanGeneration"])
        self.assertEqual(2, result["retiredPlanGenerations"])
        self.assertFalse(result["ownerMigrationQualified"])
        self.assertFalse(result["productionStagingPerformanceQualified"])

    def test_matrix_multiplication_uses_gl_column_major_order(self):
        self.assertEqual([90,100,110,120], dispatch._multiply(list(range(1,17)), [1,2,3,4]))
        self.assertEqual((-0.01, 0.01), (dispatch._cuboid_vertices("cover")[0][0][2], dispatch._cuboid_vertices("cover")[0][1][2]))
        callback = self.data["frames"][0]["normal"]
        image = self.images[next(iter(dispatch.CAPTURES))]
        self.assertEqual((307,269), dispatch._screen(callback, (.2,.5,.1), image))
        callback["projection"] = [0.] * 16
        with self.assertRaises(ValueError): dispatch._screen(callback, (.2,.5,.1), image)

    def test_missing_duplicate_or_out_of_order_actual_frames_reject(self):
        for change in ("omit", "duplicate", "reverse", "callbacks"):
            with self.subTest(change=change):
                self.setUp()
                if change == "omit": self.data["frames"].pop()
                elif change == "duplicate": self.data["frames"][1] = deepcopy(self.data["frames"][0])
                elif change == "reverse": self.data["frames"].reverse()
                else: self.data["frames"][0]["fastCallbacks"] = 0
                with self.assertRaises(ValueError): self.validate()

    def test_enum_only_or_unregistered_native_routes_reject(self):
        for field, value in (("stackClasses", ["FAST_TESR"]), ("rendererClass", dispatch._SCENE + "$NormalRenderer"),
                             ("hasFastRenderer", False), ("registryMatches", False), ("worldMatches", False),
                             ("renderPass", 1), ("destroyStage", 0), ("thread", 41), ("alpha", .5)):
            with self.subTest(field=field):
                self.setUp(); self.data["frames"][0]["fast"][field] = value
                with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data["frames"][0]["fast"]["stackClasses"].reverse()
        with self.assertRaises(ValueError): self.validate()

    def test_borrowed_prefix_suffix_count_and_identity_are_independent(self):
        for change in ("prefix", "suffix", "count", "singleton", "staging", "format"):
            with self.subTest(change=change):
                self.setUp(); row = self.data["frames"][0]["fast"]
                if change == "prefix": row["prefixAfter"][0] ^= 1
                elif change == "suffix": row["appendedWords"][0] ^= 1
                elif change == "count": row["borrowedAfter"] += 1
                elif change == "singleton": row["borrowedIdentity"] = row["singletonIdentity"]
                elif change == "staging": row["borrowedIdentity"] = row["ownedStagingIdentity"]
                else: row["borrowedFormatPreserved"] = False
                with self.assertRaises(ValueError): self.validate()

    def test_native_batch_must_consume_same_buffer_in_same_frame(self):
        for field, value in (("vertices", 48), ("bufferIdentity", 47), ("thread", 41), ("drawMode", 4), ("partialTicks", .5), ("blockFormat", False)):
            with self.subTest(field=field):
                self.setUp(); self.data["frames"][0]["afterBatch"][field] = value
                with self.assertRaises(ValueError): self.validate()

    def test_native_geometry_material_uv_and_light_are_recomputed(self):
        for offset, value in ((0, fword(100)), (3, -1), (4, fword(3)), (6, 0), (6, 0x00ff00ff), (0, fword(float("nan")))):
            with self.subTest(offset=offset, value=value):
                self.setUp(); row = self.data["frames"][0]["fast"]
                row["nativeWords"][offset] = value; row["appendedWords"][offset] = value
                with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data["frames"][0]["normal"]["coverLightingPosition"][2] += 1
        with self.assertRaises(ValueError): self.validate()

    def test_raw_state_inventory_and_values_cannot_be_replaced_by_success_flags(self):
        for change in ("missing", "difference", "extra", "type", "projection"):
            with self.subTest(change=change):
                self.setUp(); row = self.data["frames"][0]["normal"]
                if change == "missing": row["stateBefore"] = {}
                elif change == "difference": row["stateAfter"]["36006"] = 7
                elif change == "extra": row["extraStateAfter"]["textureArray:33985"] = True
                elif change == "type": row["extraStateBefore"]["integer:34964"] = False
                else: row["projection"][0] = .25
                with self.assertRaises(ValueError): self.validate()

    def test_patch_data_and_projection_must_reconcile_actual_capture(self):
        for change in ("missing", "screen", "rgba", "count", "sample", "duplicate"):
            with self.subTest(change=change):
                self.setUp(); pixels = self.data["frames"][0]["pixels"]
                if change == "missing": self.images.pop(pixels["capture"])
                elif change == "screen": pixels["samples"][0]["screen"][0] += 1
                elif change == "rgba": pixels["samples"][0]["rgba"][0][0] ^= 1
                elif change == "count": pixels["samples"][0]["matchingPixels"] = 24
                elif change == "sample": pixels["samples"][0]["local"][0] += .1
                else: pixels["samples"][1] = deepcopy(pixels["samples"][0])
                with self.assertRaises(ValueError): self.validate()

    def test_matching_reported_patch_and_png_still_need_expected_native_hue(self):
        pixels = self.data["frames"][0]["pixels"]
        image = self.images[pixels["capture"]]
        rgba = bytearray(image.rgba)
        sample = pixels["samples"][0]
        x, y = sample["screen"]
        for dy in range(-2, 3):
            for dx in range(-2, 3):
                offset = ((y + dy) * 960 + x + dx) * 4
                rgba[offset:offset + 4] = bytes((0,0,0,255))
        image.rgba = bytes(rgba)
        sample["rgba"] = [[0,0,0,255] for _ in range(25)]
        with self.assertRaises(ValueError): self.validate()

    def test_registered_patch_threshold_requires_twenty_one_actual_pixels(self):
        for erased in (4,5):
            with self.subTest(erased=erased):
                self.setUp()
                pixels = self.data["frames"][0]["pixels"]
                sample = pixels["samples"][0]
                image = self.images[pixels["capture"]]
                rgba = bytearray(image.rgba)
                x, y = sample["screen"]
                for index in range(erased):
                    offset = ((y - 2) * 960 + x - 2 + index) * 4
                    rgba[offset:offset + 4] = bytes((0,0,0,255))
                    sample["rgba"][index] = [0,0,0,255]
                image.rgba = bytes(rgba)
                sample["matchingPixels"] = 25 - erased
                if erased == 4: self.assertEqual(8, len(self.validate()["cases"]))
                else:
                    with self.assertRaises(ValueError): self.validate()

    def test_cleanup_plan_inventory_and_borrowed_atlas_reconcile(self):
        for change in ("plans", "closed", "identity", "generation", "world", "staging", "atlas"):
            with self.subTest(change=change):
                self.setUp()
                if change == "plans": self.data["plans"].pop()
                elif change == "closed": self.data["plansClosed"] -= 1
                elif change == "identity": self.data["plans"][7]["identity"] = self.data["plans"][6]["identity"]
                elif change == "generation": self.data["frames"][0]["fast"]["atlasGeneration"] = 2
                elif change == "world": self.data["worldAbsentAtRetirement"] = False
                elif change == "staging": self.data["normalStagingVerticesAtClose"] = 48
                else: self.data["atlasTextureAfterClose"] += 1
                with self.assertRaises(ValueError): self.validate()

    def test_nonfinite_boolean_and_missing_protocol_reject_as_value_error(self):
        for change in ("bool", "inf", "huge", "missing", "position", "scope"):
            with self.subTest(change=change):
                self.setUp()
                if change == "bool": self.data["ownerThread"] = True
                elif change == "inf": self.data["frames"][0]["normal"]["callback"][0] = float("inf")
                elif change == "huge": self.data["frames"][0]["normal"]["callback"][0] = 10**1000
                elif change == "missing": self.data["frames"][0].pop("normal")
                elif change == "position":
                    for route in ("normal", "fast"):
                        self.data[route + "Position"][1] = 70
                        for frame in self.data["frames"]:
                            for field in ("position", "bodyLightingPosition", "coverLightingPosition"):
                                frame[route][field][1] = 70
                else: self.data["scope"] = "full donor parity"
                with self.assertRaises(ValueError): self.validate()
        with self.assertRaises(ValueError): dispatch.validate(None, self.images)


if __name__ == "__main__":
    unittest.main()
