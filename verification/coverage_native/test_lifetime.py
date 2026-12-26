"""Small synthetic event-ledger tests; these do not qualify native execution."""
from copy import deepcopy
import importlib.util
from pathlib import Path
from types import SimpleNamespace
import unittest


SPEC = importlib.util.spec_from_file_location("orthlib_coverage_lifetime_test", Path(__file__).with_name("lifetime.py"))
lifetime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(lifetime)


def fixture():
    profile = {"group": "lifetime", "cases": list(lifetime.CASE_IDS), "artifacts": [lifetime.DATA_PATH],
               "screenshots": list(lifetime.CAPTURES)}
    attempts = []
    for index, case in enumerate(("worker_a", "worker_b", "queued_cancel", "capture_failure"), 1):
        row = {"id": index, "case": case, "captureThread": 100, "workerThread": 0,
               "builderIdentity": 0, "bufferIdentity": 0, "planIdentity": 0, "modelCalls": 0,
               "selectedQuads": 0, "stageWordsWritten": 0, "stageReleased": True, "published": False,
               "nativeVertices": 0, "uploadedBytes": 0,
               "publicationThread": 0, "taskCancelled": True, "cancelCallbacks": 1,
               "captureFailureCaught": index == 4, "dispatch": "capture_exception" if index == 4 else "accepted",
               "capturePhase": "create_region_render_cache", "nativeCancelReturned": True,
               "compiledDummy": True, "cancelRepeatCallbacks": 0, "workerGlContextAbsent": False,
               "cancellationEvidence": "native_finish_callback" if index == 4 else "task_handle",
               "workerEnteredSeq": 0, "heldSeq": 0, "releasedSeq": 0, "returnedSeq": 0, "publicationSeq": 0,
               "cancelStartedSeq": 0, "cancelCallbackSeq": 0, "cancelSeq": 0}
        if index <= 2:
            start, end = (1, 23) if index == 1 else (5, 27)
            row.update(captureSeq=start, stageCreatedSeq=start + 1, workerEnteredSeq=start + 2,
                       heldSeq=start + 3, releasedSeq=end, stageReleasedSeq=end + 1, returnedSeq=end + 2,
                       publicationSeq=end + 3, workerThread=100 + index, builderIdentity=index, planIdentity=1,
                       bufferIdentity=index, modelCalls=1, selectedQuads=6, stageWordsWritten=168,
                       nativeVertices=24, uploadedBytes=672,
                       published=True, publicationThread=100, taskCancelled=False, cancelCallbacks=0,
                       nativeCancelReturned=False, cancellationEvidence="none", compiledDummy=False,
                       workerGlContextAbsent=True)
        else:
            start = 10 if index == 3 else 16
            row.update(captureSeq=start, stageCreatedSeq=start + 1, cancelStartedSeq=start + 2,
                       cancelCallbackSeq=start + 3, cancelSeq=start + 4, stageReleasedSeq=start + 5)
        attempts.append(row)
    data = {"schema": 1, "group": "lifetime", "ownerThread": 100, "workerThreads": [101, 102],
            "budget": {"nativeWorkers": 2, "pooledNativeBuilders": 2, "synchronousNativeBuilders": 1,
                       "totalNativeBuilders": 3, "stageWords": 168, "stageBytes": 672,
                       "maxLiveStages": 3, "maxStageBytes": 2016},
            "staging": {"created": 4, "released": 4, "live": 0, "peakLive": 3, "peakBytes": 2016},
            "plan": {"bakes": 1, "shared": True, "retired": True,
                     "packedSha256Before": "a" * 64, "packedSha256After": "a" * 64}, "attempts": attempts,
            "concurrency": {"bothHeldSeq": 9, "ownerReleaseSeq": 22, "heldRequests": [1, 2],
                            "heldWorkerThreads": [101, 102], "heldBuilderIdentities": [1, 2], "sharedPlanIdentity": 1},
            "teardown": {"workerThreadsAlive": 0, "createdVbos": 16, "deletedVbos": 16, "liveVbos": 0,
                         "borrowedAtlasAlive": True}}
    return profile, {"lifecycle": data}, {lifetime.DATA_PATH: data}


class LifetimeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # Native PNG parsing and exact capture identity are separate common gates.
        image = SimpleNamespace(width=960, height=540, rgba=bytes(960 * 540 * 4))
        cls.images = {name: image for name in lifetime.CAPTURES}

    def accepted(self, mutation=None):
        profile, scenario, artifacts = fixture()
        if mutation is not None:
            mutation(artifacts[lifetime.DATA_PATH])
        return lifetime.validate(profile, scenario, artifacts, self.images)

    def rejected(self, mutation):
        with self.assertRaises(ValueError): self.accepted(mutation)

    def test_current_cases_and_derived_ownership_totals(self):
        result = self.accepted()
        self.assertEqual(result["cases"], list(lifetime.CASE_IDS))
        self.assertEqual(result["staging"], {"created": 4, "released": 4, "live": 0,
                                             "peakLive": 3, "peakBytes": 2016})
        self.assertEqual(result["simultaneousNativeWorkers"], 2)
        self.assertEqual(result["distinctNativeBuilders"], 2)
        self.assertFalse(result["completeR3MatrixQualified"])
        self.assertFalse(result["nativeBuilderPoolReturnObserved"])
        self.assertFalse(result["admissionBeforeHostAllocationQualified"])

    def test_two_thread_ids_do_not_allow_sequential_work(self):
        self.rejected(lambda data: data["attempts"][1].update(heldSeq=24))
        self.rejected(lambda data: data["concurrency"].update(bothHeldSeq=3))
        self.rejected(lambda data: data["concurrency"].update(ownerReleaseSeq=30))

    def test_valid_cross_worker_interleaving_and_swapped_worker_assignment(self):
        def interleave(data):
            first, second = data["attempts"][:2]
            first.update(workerThread=102, workerEnteredSeq=7, heldSeq=8, releasedSeq=23,
                         stageReleasedSeq=26, returnedSeq=27, publicationSeq=30)
            second.update(workerThread=101, captureSeq=3, stageCreatedSeq=4, workerEnteredSeq=5,
                          heldSeq=6, releasedSeq=24, stageReleasedSeq=25, returnedSeq=28, publicationSeq=29)
            data["concurrency"]["heldWorkerThreads"] = [102, 101]
        self.assertEqual(self.accepted(interleave)["cases"], list(lifetime.CASE_IDS))

    def test_cross_attempt_event_duplicates_and_unobserved_gaps_reject(self):
        self.rejected(lambda data: data["attempts"][1].update(captureSeq=1))
        self.rejected(lambda data: data["attempts"][1].update(publicationSeq=31))

    def test_actual_workers_builders_buffers_and_shared_plan_are_distinct_where_required(self):
        for field, value in (("workerThread", 101), ("builderIdentity", 1), ("bufferIdentity", 1), ("planIdentity", 2)):
            with self.subTest(field=field):
                self.rejected(lambda data, field=field, value=value: data["attempts"][1].update({field: value}))
        self.rejected(lambda data: data.update(workerThreads=[101, 101]))
        self.rejected(lambda data: data.update(workerThreads=[100, 102]))
        self.rejected(lambda data: data["concurrency"].update(heldRequests=[2, 3]))
        self.rejected(lambda data: data["concurrency"].update(heldRequests=[True, 2]))
        self.rejected(lambda data: data["concurrency"].update(heldWorkerThreads=[101.0, 102]))

    def test_cancelled_requests_cannot_acquire_native_work_or_publish(self):
        for index in (2, 3):
            for field in ("workerThread", "builderIdentity", "bufferIdentity", "modelCalls", "selectedQuads",
                          "stageWordsWritten", "nativeVertices", "uploadedBytes", "publicationThread", "workerEnteredSeq", "publicationSeq"):
                with self.subTest(index=index, field=field):
                    self.rejected(lambda data, index=index, field=field: data["attempts"][index].update({field: 1}))
            self.rejected(lambda data, index=index: data["attempts"][index].update(published=True))
            self.rejected(lambda data, index=index: data["attempts"][index].update(workerGlContextAbsent=True))

    def test_queue_acceptance_and_capture_exception_are_different_outcomes(self):
        self.rejected(lambda data: data["attempts"][2].update(dispatch="capture_exception"))
        self.rejected(lambda data: data["attempts"][3].update(dispatch="rejected"))
        self.rejected(lambda data: data["attempts"][3].update(capturePhase="after_enqueue"))
        self.rejected(lambda data: data["attempts"][3].update(captureFailureCaught=False))
        self.rejected(lambda data: data["attempts"][3].update(cancellationEvidence="task_handle"))
        self.rejected(lambda data: data["attempts"][3].update(compiledDummy=False))
        self.rejected(lambda data: data["attempts"][3].update(cancelRepeatCallbacks=1))

    def test_native_callback_must_be_inside_successful_host_cleanup(self):
        for field, value in (("cancelCallbackSeq", 18), ("cancelCallbackSeq", 21), ("cancelCallbacks", 0),
                             ("cancelCallbacks", 2), ("nativeCancelReturned", False), ("cancelSeq", 24)):
            with self.subTest(field=field, value=value):
                self.rejected(lambda data, field=field, value=value: data["attempts"][3].update({field: value}))
        self.rejected(lambda data: data["attempts"][2].update(cancelSeq=24))

    def test_stage_events_determine_peak_and_release_balance(self):
        self.rejected(lambda data: data["staging"].update(peakLive=2))
        self.rejected(lambda data: data["staging"].update(peakBytes=1344))
        self.rejected(lambda data: data["staging"].update(live=1))
        self.rejected(lambda data: data["attempts"][0].update(stageReleased=False))
        self.rejected(lambda data: data["attempts"][0].update(stageReleasedSeq=2))
        self.rejected(lambda data: data["attempts"][1].update(stageCreatedSeq=1))
        self.rejected(lambda data: data["attempts"][3].update(stageCreatedSeq=14))
        self.rejected(lambda data: data["attempts"][0].update(stageWordsWritten=169))
        self.rejected(lambda data: data["budget"].update(stageBytes=671))

    def test_actual_native_vertices_and_upload_byte_size_reconcile(self):
        for vertices, uploaded in ((0, 0), (23, 644), (24, 671), (24, 673), (299596, 8388688)):
            with self.subTest(vertices=vertices, uploaded=uploaded):
                self.rejected(lambda data: data["attempts"][0].update(nativeVertices=vertices, uploadedBytes=uploaded))

    def test_successful_workers_require_ordered_owner_publication(self):
        for field, value in (("published", False), ("publicationThread", 101), ("publicationSeq", 23),
                             ("modelCalls", 0), ("selectedQuads", 5), ("taskCancelled", True), ("cancelCallbacks", 1),
                             ("cancelStartedSeq", 10), ("nativeCancelReturned", True), ("compiledDummy", True),
                             ("cancellationEvidence", "native_finish_callback"), ("capturePhase", "not_entered")):
            with self.subTest(field=field):
                self.rejected(lambda data, field=field, value=value: data["attempts"][0].update({field: value}))

    def test_teardown_and_plan_retirement_are_required(self):
        for field, value in (("workerThreadsAlive", 1), ("createdVbos", 15), ("deletedVbos", 15),
                             ("liveVbos", 1), ("borrowedAtlasAlive", False)):
            with self.subTest(field=field):
                self.rejected(lambda data, field=field, value=value: data["teardown"].update({field: value}))
        for field, value in (("retired", False), ("shared", False), ("bakes", 2)):
            self.rejected(lambda data, field=field, value=value: data["plan"].update({field: value}))
        self.rejected(lambda data: data["plan"].update(packedSha256After="b" * 64))
        self.rejected(lambda data: data["attempts"][0].update(workerGlContextAbsent=False))

    def test_invalid_types_inventory_and_claims(self):
        self.rejected(lambda data: data.update(schema=True))
        self.rejected(lambda data: data["attempts"][0].update(modelCalls=True))
        self.rejected(lambda data: data["attempts"].pop())
        self.rejected(lambda data: data["attempts"][1].update(id=1))
        self.rejected(lambda data: data["attempts"][1].update(case="worker_a"))
        self.rejected(lambda data: data.update(completeR3MatrixQualified=True))
        self.rejected(lambda data: data.update(plan=[]))
        profile, scenario, artifacts = fixture()
        scenario = deepcopy(scenario)
        scenario["lifecycle"]["ownerThread"] = 999
        with self.assertRaises(ValueError): lifetime.validate(profile, scenario, artifacts, self.images)
        scenario = deepcopy({"lifecycle": artifacts[lifetime.DATA_PATH]})
        scenario["lifecycle"]["schema"] = True
        with self.assertRaises(ValueError): lifetime.validate(profile, scenario, artifacts, self.images)
        profile["cases"] = ["concurrent_workers", "queued_cancel", "capture_failure", "reload"]
        with self.assertRaises(ValueError): lifetime.validate(profile, {"lifecycle": artifacts[lifetime.DATA_PATH]}, artifacts, self.images)


if __name__ == "__main__":
    unittest.main()
