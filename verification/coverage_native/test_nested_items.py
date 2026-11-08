"""Adversarial checks for the separate nested-item evidence collector."""
import importlib.util
from pathlib import Path
import math
import hashlib
from copy import deepcopy
import unittest


SPEC = importlib.util.spec_from_file_location("coverage_nested_items_test", Path(__file__).with_name("nested_items.py"))
nested = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(nested)
IDENTITY = [1., 0., 0., 0., 0., 1., 0., 0., 0., 0., 1., 0., 0., 0., 0., 1.]

ITEM_SPEC = importlib.util.spec_from_file_location("nested_items_test_support", Path(__file__).with_name("test_items.py"))
item_support = importlib.util.module_from_spec(ITEM_SPEC)
ITEM_SPEC.loader.exec_module(item_support)


def stack(item, selection=0, variant=0, fault=False):
    nbt = "" if item == "empty" else ("{postSelectedFailure:" + str(int(fault)) + "b,selection:" + str(selection) + "}"
        if item.endswith(":nested_shell") else "{variant:" + str(variant) + "}")
    return dict(item=item, count=0 if item == "empty" else 1, selection=selection, variant=variant,
                postSelectedFailure=fault, nbt=nbt, nbtSha256=hashlib.sha256(nbt.encode()).hexdigest())


def generation(number):
    first = number * 10
    return dict(generation=number, storedOriginalModelId=first, storedRetainedModelId=first,
        outerWrapperModelId=first + 1, selectedEntryModelId=first + 2, selectedAModelId=first + 3,
        selectedBModelId=first + 4, storedOriginalBuiltIn=False, storedRegisteredBeforeWrap=True, outerRegisteredAfterWrap=True)


def transaction(selection=1, failure="none"):
    gen = generation(1)
    model = 0 if not selection or failure == "override" else gen["selectedAModelId" if selection == 1 else "selectedBModelId"]
    native = [{"class": "net.minecraft.client.renderer.RenderItem", "method": "renderModel"},
              {"class": "fixture.Host", "method": "draw"}]
    events = []
    def event(name, identity, **extras):
        events.append(dict(event=name, sequence=len(events) + 1, modelId=identity, nativeStack=deepcopy(native), **extras))
    event("outer_enter", gen["outerWrapperModelId"])
    if selection:
        event("override_enter", gen["selectedEntryModelId"], worldNull=True, entityNull=True,
              originalModelId=gen["selectedEntryModelId"], selectedStack=stack("orthlib_coverage_probe:nested_selected", variant=selection))
        event("override_throw" if failure == "override" else "override_return", gen["selectedEntryModelId"] if failure == "override" else model)
    roles = [] if failure == "override" else ["selected"] if failure == "post_selected" else ["selected", "stored"] if selection else ["stored"]
    for role in roles:
        identity = model if role == "selected" else gen["storedOriginalModelId"]
        event(role + "_begin", identity)
        for bucket in ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST", "GENERAL"):
            event(role + "_quads", identity, bucket=bucket, quads=(2 if role == "selected" else 8) if bucket == "GENERAL" else 0,
                  nativeState=dict(lighting=False, fog=False, blend=False, program=0, srgb=False,
                                   depthFunc=515, depthWrite=True, lightmapTexture=False, defaultTexture=False))
        event(role + "_end", identity)
    if failure == "post_selected": event("post_selected_throw", model)
    event("outer_finally", gen["outerWrapperModelId"])
    outer = stack("orthlib_coverage_probe:nested_shell", selection=selection, fault=failure == "post_selected")
    selected = stack("orthlib_coverage_probe:nested_selected" if selection else "empty", variant=selection)
    return dict(transactionId=1, caseId="example", transform="GUI", threadId=3, ownerThread=True, generation=1,
        drawFrame=8, drawTick=4, outerModelId=gen["outerWrapperModelId"], storedModelId=gen["storedOriginalModelId"],
        selectedModelId=model, selection=selection, postSelectedFailure=failure == "post_selected",
        outerStackBefore=deepcopy(outer), outerStackAfter=deepcopy(outer), selectedStackBefore=deepcopy(selected), selectedStackAfter=deepcopy(selected),
        events=events, contextEmpty=True, completed=failure == "none", exceptionStage=failure, innerPerspectiveCalls=0,
        stateRestored=True, lightingRestored=True, clientArraysBefore=item_support.client_arrays(), clientArraysAfter=item_support.client_arrays(),
        components=[dict(role=role, modelView=IDENTITY.copy(), projection=IDENTITY.copy(), viewport=[0, 0, 256, 256]) for role in roles])


class NativeProtocolTest(unittest.TestCase):
    def check_transaction(self, value, selection=1, failure="none"):
        return nested._transaction(value, "example", selection, "GUI", generation(1), 8, failure, "fixture.Host")

    def test_empty_distinct_selection_and_both_failure_boundaries(self):
        for selection, failure in ((0, "none"), (1, "none"), (2, "none"), (3, "override"), (1, "post_selected")):
            with self.subTest(selection=selection, failure=failure):
                self.assertEqual(3, self.check_transaction(transaction(selection, failure), selection, failure))

    def test_reordered_callbacks_missing_native_host_or_stale_frame_reject(self):
        for change in ("order", "bucket", "model", "host", "frame", "thread", "perspective", "world", "draw-state", "arrays", "stack", "context", "component"):
            value = transaction()
            if change == "order": value["events"][2], value["events"][3] = value["events"][3], value["events"][2]
            elif change == "bucket": value["events"][4]["bucket"] = "UP"
            elif change == "model": value["events"][2]["modelId"] = generation(1)["storedOriginalModelId"]
            elif change == "host": value["events"][0]["nativeStack"].pop()
            elif change == "frame": value["drawFrame"] -= 1
            elif change == "thread": value["ownerThread"] = False
            elif change == "perspective": value["innerPerspectiveCalls"] = 1
            elif change == "world": value["events"][1]["worldNull"] = False
            elif change == "draw-state": value["events"][4]["nativeState"]["blend"] = True
            elif change == "arrays": value["clientArraysAfter"]["pointer:32910"] = 1
            elif change == "stack": value["selectedStackAfter"] = stack("orthlib_coverage_probe:nested_selected", variant=2)
            elif change == "context": value["contextEmpty"] = False
            else: value["components"].reverse()
            with self.subTest(change=change), self.assertRaises(ValueError): self.check_transaction(value)

    def test_failure_cannot_claim_complete_or_draw_retained_frame(self):
        for selection, failure in ((3, "override"), (1, "post_selected")):
            value = transaction(selection, failure)
            value["completed"] = True
            with self.assertRaises(ValueError): self.check_transaction(value, selection, failure)
            value = transaction(selection, failure)
            value["events"].insert(-1, dict(event="stored_begin", sequence=len(value["events"]),
                modelId=generation(1)["storedOriginalModelId"], nativeStack=[]))
            with self.assertRaises(ValueError): self.check_transaction(value, selection, failure)

    def test_nbt_hash_is_not_a_substitute_for_semantics(self):
        for text in ("{variant:2}", "{variant:1,variant:1}", "{variant:1b}", "{variant:1,unknown:0}"):
            value = stack("orthlib_coverage_probe:nested_selected", variant=1)
            value.update(nbt=text, nbtSha256=hashlib.sha256(text.encode()).hexdigest())
            with self.subTest(text=text), self.assertRaises(ValueError):
                nested._stack(value, "orthlib_coverage_probe:nested_selected", variant=1)

    def test_reload_requires_distinct_retained_and_selected_identities(self):
        self.assertEqual([1, 2], list(nested._generations([generation(1), generation(2)], 1, 2)))
        for change in ("alias", "retained", "wrap", "generation"):
            values = [generation(1), generation(2)]
            if change == "alias": values[1]["selectedAModelId"] = values[0]["selectedAModelId"]
            elif change == "retained": values[1]["storedRetainedModelId"] += 1
            elif change == "wrap": values[1]["storedRegisteredBeforeWrap"] = False
            else: values[1]["generation"] = 1
            with self.subTest(change=change), self.assertRaises(ValueError): nested._generations(values, 1, 2)

    def test_profile_inventory_binds_all_context_failure_and_next_draw_captures(self):
        meta = nested.metadata()
        self.assertEqual(9, len(meta["cases"]))
        self.assertEqual(20, len(meta["screenshots"]))
        self.assertEqual(20, len(set(meta["screenshots"])))
        self.assertEqual(set(meta["screenshots"]), set(meta["captureShapes"]))


class NativeToolOracleTest(unittest.TestCase):
    def test_native_default_and_inherited_ground_head_inputs(self):
        self.assertEqual(tuple(IDENTITY), nested.expected_tool_matrix("NONE", False))
        self.assertEqual(tuple(IDENTITY), nested.expected_tool_matrix("GUI", False))
        ground = nested.expected_tool_matrix("GROUND", False)
        self.assertEqual((.5, .5, .5, .125), (ground[0], ground[5], ground[10], ground[13]))
        head = nested.expected_tool_matrix("HEAD", False)
        self.assertAlmostEqual(-1., head[0], delta=1e-14)
        self.assertEqual((.8125, .4375), (head[13], head[14]))

    def test_hand_adjustment_is_full_matrix_conjugation(self):
        for transform in nested.TRANSFORMS:
            right = nested.expected_tool_matrix(transform, False)
            left = nested.expected_tool_matrix(transform, True)
            for column in range(4):
                for row in range(4):
                    expected = -right[column * 4 + row] if (column == 0) != (row == 0) else right[column * 4 + row]
                    self.assertEqual(expected, left[column * 4 + row])
        self.assertLess(nested.expected_tool_matrix("FIRST_PERSON_RIGHT_HAND", True)[12], 0)

    def test_handheld_y_then_z_rotation_has_independent_axis_expectations(self):
        matrix = nested.expected_tool_matrix("FIRST_PERSON_RIGHT_HAND", False)
        scale = nested._f32(.68)
        expected_x = (0., math.sin(math.radians(25)) * scale, math.cos(math.radians(25)) * scale)
        expected_y = (0., math.cos(math.radians(25)) * scale, -math.sin(math.radians(25)) * scale)
        expected_z = (-scale, 0., 0.)
        for start, expected in ((0, expected_x), (4, expected_y), (8, expected_z)):
            for found, wanted in zip(matrix[start:start + 3], expected):
                self.assertAlmostEqual(wanted, found, delta=1e-14)

    def test_malformed_transform_inputs_reject(self):
        for transform, left in (("CUSTOM", False), ([], False), ("GUI", 0)):
            with self.assertRaises(ValueError):
                nested.expected_tool_matrix(transform, left)


class ProjectionOracleTest(unittest.TestCase):
    def test_top_left_projection_and_viewport_offset(self):
        self.assertEqual((48., 32.), nested.project_point([0., 0., 0.], IDENTITY, IDENTITY, [16, 8, 64, 32], 56))
        self.assertEqual((16., 16.), nested.project_point([-1., 1., 0.], IDENTITY, IDENTITY, [16, 8, 64, 32], 56))

    def test_modelview_and_projection_apply_in_native_order(self):
        modelview, projection = IDENTITY.copy(), IDENTITY.copy()
        modelview[12] = .25
        projection[0] = 2.
        self.assertEqual((75., 50.), nested.project_point([0., 0., 0.], modelview, projection, [0, 0, 100, 100], 100))

    def test_invalid_matrix_viewport_and_clipped_sample_reject(self):
        for change in ("nan", "overflow", "shape", "zero-w", "behind", "outside", "viewport-type", "viewport-height"):
            modelview, projection, point, viewport = IDENTITY.copy(), IDENTITY.copy(), [0., 0., 0.], [0, 0, 64, 64]
            if change == "nan": modelview[0] = float("nan")
            elif change == "overflow": modelview[0] = 10**1000
            elif change == "shape": modelview.pop()
            elif change == "zero-w": projection[15] = 0.
            elif change == "behind": projection[15] = -1.
            elif change == "outside": point[0] = 2.
            elif change == "viewport-type": viewport[0] = False
            else: viewport[1] = 1
            with self.subTest(change=change), self.assertRaises(ValueError):
                nested.project_point(point, modelview, projection, viewport, 64)


if __name__ == "__main__":
    unittest.main()
