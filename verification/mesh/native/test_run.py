"""Adversarial evidence checks; these execute no JVM, Gradle or Minecraft process."""
from copy import deepcopy
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile

SPEC = importlib.util.spec_from_file_location("native_mesh_runner", Path(__file__).with_name("run.py"))
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)


class MeasurementAdmissionTest(unittest.TestCase):
    def setUp(self):
        self.registration = RUNNER.profile()
        self.cases = self.registration["suites"]["calibration"]["cases"]
        self.config = {**self.registration["jmh"], **{key: value for key, value in self.registration["suites"]["calibration"].items() if key != "cases"}}
        self.target = RUNNER.load_target(RUNNER.ROOT)
        self.java = Path(RUNNER.resolve_jdk(self.target)["home"]) / "bin/java.exe"
        self.rows = [self.row(case) for case in self.cases]

    def row(self, case):
        return {"benchmark": RUNNER.BENCHMARK + "." + case["benchmark"], "params": deepcopy(case["params"]),
                "jmhVersion": self.config["version"], "mode": "avgt", "threads": case["threads"],
                "forks": self.config["forks"], "warmupIterations": self.config["warmupIterations"],
                "measurementIterations": self.config["measurementIterations"], "warmupTime": "1 s", "measurementTime": "500 ms",
                "jvm": str(self.java), "jdkVersion": self.target["java"]["runtimeVersion"].split("+")[0],
                "jvmArgs": deepcopy(self.config["jvmArgs"]),
                "primaryMetric": {"score": 100.0, "scoreError": 2.0, "scoreConfidence": [98.0, 102.0],
                                  "scoreUnit": "ns/op", "rawData": [[100.0] * self.config["measurementIterations"] for _ in range(self.config["forks"])]},
                "secondaryMetrics": {"gc.alloc.rate.norm": {"score": 4.0, "scoreUnit": "B/op"}}}

    def admit(self, rows=None):
        RUNNER.validate_rows(self.rows if rows is None else rows, self.cases, self.config, self.java, self.target)

    def test_complete_registered_calibration_is_admitted(self):
        self.admit()

    def test_duplicate_cannot_replace_missing_case(self):
        self.rows[-1] = deepcopy(self.rows[0])
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            self.admit()

    def test_missing_case_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            self.admit(self.rows[:-1])

    def test_wrong_thread_count_is_not_an_equivalent_case(self):
        self.rows[0]["threads"] = 4
        with self.assertRaisesRegex(ValueError, "unregistered"):
            self.admit()

    def test_partial_forks_are_rejected(self):
        self.rows[0]["primaryMetric"]["rawData"][0].pop()
        with self.assertRaisesRegex(ValueError, "fork samples"):
            self.admit()

    def test_changed_fork_jvm_and_duration_are_rejected(self):
        for field, value in (("jvmArgs", ["--enable-preview"]), ("measurementTime", "1 s"), ("jdkVersion", "25.0.2")):
            with self.subTest(field=field):
                rows = deepcopy(self.rows)
                rows[0][field] = value
                with self.assertRaises(ValueError):
                    self.admit(rows)

    def test_nonfinite_metrics_and_wrong_allocation_unit_are_rejected(self):
        for value in (float("nan"), float("inf"), -1.0):
            rows = deepcopy(self.rows)
            rows[0]["secondaryMetrics"]["gc.alloc.rate.norm"]["score"] = value
            with self.assertRaisesRegex(ValueError, "allocation"):
                self.admit(rows)
        rows = deepcopy(self.rows)
        rows[0]["primaryMetric"]["rawData"][0][0] = float("nan")
        with self.assertRaisesRegex(ValueError, "nonfinite"):
            self.admit(rows)
        rows = deepcopy(self.rows)
        rows[0]["secondaryMetrics"]["gc.alloc.rate.norm"]["scoreUnit"] = "MB/sec"
        with self.assertRaisesRegex(ValueError, "allocation"):
            self.admit(rows)

    def test_noisy_reference_or_candidate_drift_cannot_establish_benefit(self):
        for noisy_reference in (True, False):
            baseline = deepcopy(self.rows[0])
            candidate = deepcopy(self.rows[0])
            candidate["params"]["strategy"] = "DIRECT_ITEM"
            candidate["primaryMetric"].update(score=50.0, scoreError=1.0, scoreConfidence=[49.0, 51.0], rawData=[[50.0] * 6 for _ in range(3)])
            if noisy_reference:
                baseline["primaryMetric"]["scoreError"] = 30
            else:
                candidate["primaryMetric"]["rawData"] = [[40, 40, 50, 50, 60, 60] for _ in range(3)]
            summary = RUNNER.summarize([baseline, candidate], self.registration)
            self.assertEqual("inconclusive", summary[1]["comparison"])

    def test_packing_comparison_keeps_actual_boundary_methods_separate(self):
        baseline = deepcopy(self.rows[0])
        candidate = deepcopy(baseline)
        candidate["params"]["strategy"] = "DIRECT_ITEM"
        candidate["benchmark"] = RUNNER.BENCHMARK + ".planBake"
        summary = RUNNER.summarize([baseline, candidate], self.registration)
        self.assertEqual("inconclusive", summary[1]["comparison"])
        self.assertNotIn("relativeToReference", summary[1])

    def test_material_catalog_is_not_used_diversity(self):
        summary = RUNNER.summarize(self.rows, self.registration)
        self.assertEqual(1, summary[0]["effectiveMaterialDiversity"])
        self.assertEqual(7, summary[1]["effectiveMaterialDiversity"])
        self.assertEqual(32, summary[2]["effectiveMaterialDiversity"])

    def calibration_fixture(self, directory):
        preparation = {"source": {"source.java": "s"}, "compiledRuntimeInputs": {"Test.class": "c"},
                       "candidate": {"sha256": "exact-candidate"}, "profile": self.registration}
        RUNNER.write(directory / "preparation.json", preparation)
        folder = directory / "calibration"
        folder.mkdir()
        raw = []
        for index, row in enumerate(self.rows):
            path = folder / f"case-{index:03d}.json"
            RUNNER.write(path, [row])
            raw.append(RUNNER.describe(path))
        RUNNER.write(folder / "jmh.json", self.rows)
        receipt = {"status": "calibrated", "suite": "calibration",
                   "preparation": RUNNER.describe(directory / "preparation.json"),
                   "source": preparation["source"], "compiledRuntimeInputs": preparation["compiledRuntimeInputs"],
                   "configuration": self.config, "cases": self.cases, "rawResults": raw,
                   "results": RUNNER.summarize(self.rows, self.registration), "jmh": RUNNER.describe(folder / "jmh.json")}
        RUNNER.write(folder / "receipt.json", receipt)
        return preparation, receipt

    def test_calibration_is_bound_to_candidate_even_with_identical_bytecode(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            preparation, receipt = self.calibration_fixture(directory)
            RUNNER.verify_calibration(directory, preparation, self.java, self.target)
            preparation["candidate"]["sha256"] = "other-candidate"
            (directory / "preparation.json").write_text(json.dumps(preparation))
            with self.assertRaisesRegex(ValueError, "exact prepared candidate"):
                RUNNER.verify_calibration(directory, preparation, self.java, self.target)

    def test_calibration_revalidates_raw_data_and_registered_stability(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            preparation, receipt = self.calibration_fixture(directory)
            path = directory / "calibration/case-000.json"
            changed = deepcopy(self.rows[0])
            changed["primaryMetric"]["scoreError"] = 30.0
            path.write_text(json.dumps([changed]))
            with self.assertRaisesRegex(ValueError, "case evidence changed"):
                RUNNER.verify_calibration(directory, preparation, self.java, self.target)
            receipt["rawResults"][0] = RUNNER.describe(path)
            rows = [changed, *self.rows[1:]]
            aggregate = directory / "calibration/jmh.json"
            aggregate.write_text(json.dumps(rows))
            receipt["jmh"] = RUNNER.describe(aggregate)
            receipt["results"] = RUNNER.summarize(rows, self.registration)
            (directory / "calibration/receipt.json").write_text(json.dumps(receipt))
            with self.assertRaisesRegex(ValueError, "stability gates"):
                RUNNER.verify_calibration(directory, preparation, self.java, self.target)


class SnapshotAdmissionTest(unittest.TestCase):
    def setUp(self):
        self.target = RUNNER.load_target(RUNNER.ROOT)

    def build_receipt(self, candidate, sources):
        return {"schema": 1, "kind": "orthlib-build", "status": "passed", "runId": "test-build",
                "buildExitCode": 0, "sourceUnchanged": True, "testsBoundToBuild": True,
                "errors": [], "target": self.target,
                "artifacts": {"development": {**candidate, "fresh": True, "executed": True}},
                "source": {"files": sources}, "tests": {"core": {"tests": 33, "failures": 0, "errors": 0, "skipped": 0}}}

    def test_candidate_and_production_source_must_match_passed_build(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "build.json"
            candidate = {"sha256": "c" * 64, "bytes": 100}
            sources = {"core/src/main/java/dev/orthlib/api/mesh/MeshDefinition.java": "s" * 64,
                       "verification/mesh/native/run.py": "h" * 64}
            receipt = self.build_receipt(candidate, sources)
            path.write_text(json.dumps(receipt))
            binding = RUNNER.bind_build(path, candidate, self.target, sources)
            self.assertEqual(1, len(binding["productionSource"]))
            for mutated in ({**candidate, "sha256": "d" * 64}, {**candidate, "bytes": 101}):
                with self.assertRaisesRegex(ValueError, "candidate differs"):
                    RUNNER.bind_build(path, mutated, self.target, sources)
            changed = {**sources, "core/src/main/java/dev/orthlib/api/mesh/MeshDefinition.java": "x" * 64}
            with self.assertRaisesRegex(ValueError, "production source differs"):
                RUNNER.bind_build(path, candidate, self.target, changed)
            changed = {**sources, "src/main/java/dev/orthlib/client/mesh/New.java": "n" * 64}
            with self.assertRaisesRegex(ValueError, "production source differs"):
                RUNNER.bind_build(path, candidate, self.target, changed)
            for field, value in (("status", "failed"), ("testsBoundToBuild", False), ("sourceUnchanged", False), ("errors", ["failure"])):
                with self.subTest(field=field):
                    path.write_text(json.dumps({**receipt, field: value}))
                    with self.assertRaisesRegex(ValueError, "passed source-bound"):
                        RUNNER.bind_build(path, candidate, self.target, sources)

    def test_oracle_and_timing_use_identical_heap_configuration(self):
        config = RUNNER.profile()["jmh"]
        arguments = RUNNER.oracle_jvm_arguments(config, {"path": "heap-agent.jar"})
        self.assertEqual(config["jvmArgs"], arguments[:len(config["jvmArgs"])])
        self.assertIn("-javaagent:heap-agent.jar", arguments)
        self.assertIn("--add-opens=java.base/java.util=ALL-UNNAMED", arguments)

    def test_parent_is_killed_and_reaped_if_taskkill_itself_times_out(self):
        process = Mock(pid=42)
        process.poll.return_value = None
        output = io.BytesIO()
        with patch.object(RUNNER.os, "name", "nt"), patch.object(RUNNER.subprocess, "CREATE_NO_WINDOW", 0x08000000, create=True), patch.object(RUNNER.subprocess, "run", side_effect=RUNNER.subprocess.TimeoutExpired("taskkill", 30)):
            RUNNER.terminate_process_tree(process, output)
        process.kill.assert_called_once()
        process.wait.assert_called_once_with(timeout=30)
        self.assertIn(b"Process-tree cleanup failed", output.getvalue())

    def test_live_and_stale_repository_outputs_are_excluded(self):
        with tempfile.TemporaryDirectory() as temporary:
            base = Path(temporary)
            root = base / "repo"
            root.mkdir()
            candidate = root / "orthlib-mcp.jar"
            candidate.write_bytes(b"candidate")
            stale = root / "missing/resources/test"
            external_dir = base / "external-classes"
            external_dir.mkdir()
            external_jar = base / "external.jar"
            external_jar.write_bytes(b"external")
            manifest = {"javaRuntime": self.target["java"]["runtimeVersion"], "testTask": list(map(str, [candidate, stale, external_dir, external_jar, external_jar]))}
            selected, dispositions = RUNNER.select_classpath(manifest, candidate, self.target, root)
            self.assertEqual([str(external_jar.resolve())], [item["path"] for item in selected])
            self.assertEqual(5, len(dispositions))
            self.assertIn("repository output excluded", dispositions[1]["disposition"])
            self.assertIn("live directory", dispositions[2]["disposition"])

    def test_declared_dependency_hash_and_target_are_verified(self):
        with tempfile.TemporaryDirectory() as temporary:
            base = Path(temporary)
            jar = base / "external.jar"
            jar.write_bytes(b"bytes")
            manifest = {"testTask": [{"path": str(jar), "sha256": "0" * 64}]}
            with self.assertRaisesRegex(ValueError, "hash differs"):
                RUNNER.select_classpath(manifest, base / "candidate.jar", self.target, base / "repo")
            manifest = {"javaRuntime": "25.0.1+1", "testTask": [str(jar)]}
            with self.assertRaisesRegex(ValueError, "different Java"):
                RUNNER.select_classpath(manifest, base / "candidate.jar", self.target, base / "repo")

    def test_snapshot_is_independent_of_later_original_changes(self):
        with tempfile.TemporaryDirectory() as temporary:
            base = Path(temporary)
            source = base / "source.jar"
            source.write_bytes(b"frozen")
            run = base / "run"
            run.mkdir()
            entries = RUNNER.snapshot_classpath(run, [RUNNER.describe(source)])
            source.write_bytes(b"changed")
            snapshot = entries[0]["snapshot"]
            self.assertEqual(snapshot["sha256"], RUNNER.digest(Path(snapshot["path"])))
            self.assertNotEqual(snapshot["sha256"], RUNNER.digest(source))

    def test_generated_metadata_is_in_runtime_hash_inventory(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            classes = root / "classes"
            (classes / "META-INF").mkdir(parents=True)
            (classes / "Test.class").write_bytes(bytes.fromhex("cafebabe000000460001"))
            (classes / "META-INF/BenchmarkList").write_text("first")
            (classes / "META-INF/CompilerHints").write_text("hints")
            before = RUNNER.compiled_inputs(root, self.target)
            (classes / "META-INF/BenchmarkList").write_text("changed")
            self.assertNotEqual(before, RUNNER.compiled_inputs(root, self.target))
            (classes / "META-INF/CompilerHints").unlink()
            with self.assertRaisesRegex(ValueError, "Missing generated"):
                RUNNER.compiled_inputs(root, self.target)

    def test_manifest_bridge_encodes_paths_and_preserves_order(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            entries = [{"relativePath": "classpath/000-candidate.jar"}, {"relativePath": "classpath/001-path with space.jar"}]
            bridge = RUNNER.classpath_bridge(root, entries)
            with zipfile.ZipFile(bridge["path"]) as archive:
                data = archive.read("META-INF/MANIFEST.MF").decode("ascii")
            unfolded = data.replace("\r\n ", "")
            self.assertIn("Class-Path: classes/ classpath/000-candidate.jar classpath/001-path%20with%20space.jar", unfolded)
            self.assertTrue(all(len(line) <= 70 for line in data.splitlines()))

    def test_argument_file_preserves_literal_path_and_rejects_newline(self):
        self.assertEqual('"C:\\\\folder name\\\\file.jar"', RUNNER.argfile_token("C:\\folder name\\file.jar"))  # scrub: allow (an example path)
        with self.assertRaises(ValueError):
            RUNNER.argfile_token("one\ntwo")

    def test_oracle_accepts_only_passed_final_json(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "oracle.log"
            path.write_text('native setup line\n{"status":"passed","assertions":42}\n')
            self.assertEqual(42, RUNNER.parse_oracle(path)["assertions"])
            path.write_text('{"status":"failed"}\n')
            with self.assertRaisesRegex(ValueError, "did not pass"):
                RUNNER.parse_oracle(path)


if __name__ == "__main__":
    unittest.main()
