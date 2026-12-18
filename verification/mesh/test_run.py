"""Adversarial checks for evidence admission, independent of any performance result."""
from copy import deepcopy
import importlib.util
from pathlib import Path
import tempfile
import unittest

SPEC = importlib.util.spec_from_file_location("mesh_runner", Path(__file__).with_name("run.py"))
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)


class MeasurementAdmissionTest(unittest.TestCase):
    def setUp(self):
        registration = RUNNER.read(RUNNER.HERE / "profile.json")
        self.config = {**registration["jmh"], **registration["calibration"]}
        self.target = RUNNER.load_target(RUNNER.ROOT)
        self.java = Path(RUNNER.resolve_jdk(self.target)["home"]) / "bin/java.exe"
        self.rows = [self.row(faces) for faces in ("1", "7", "4096")]

    def row(self, faces):
        return {"benchmark": "dev.orthlib.verification.mesh.MeshBenchmark.warmEmit",
                "params": {"strategy": "DIRECT", "faces": faces, "materials": "32"},
                "jmhVersion": "1.37", "mode": "avgt", "threads": 1, "forks": 3,
                "warmupIterations": 5, "measurementIterations": 6,
                "warmupTime": "1 s", "measurementTime": "500 ms",
                "jvm": str(self.java), "jdkVersion": self.target["java"]["runtimeVersion"].split("+")[0],
                "jvmArgs": ["-Xms512m", "-Xmx512m", "-XX:+UseG1GC", "--illegal-final-field-mutation=deny"],
                "primaryMetric": {"score": 100.0, "scoreError": 2.0, "scoreConfidence": [98.0, 102.0],
                                  "scoreUnit": "ns/op", "rawData": [[100.0] * 6 for _ in range(3)]},
                "secondaryMetrics": {"gc.alloc.rate.norm": {"score": 0.0}}}

    def admit(self, rows=None):
        RUNNER.validate_rows(rows or self.rows, "calibration", self.config, self.java, self.target)

    def test_registered_calibration_is_admitted(self):
        self.admit()

    def test_duplicate_case_cannot_replace_missing_case(self):
        with self.assertRaisesRegex(ValueError, "Duplicated"):
            self.admit([self.rows[0], deepcopy(self.rows[0])])

    def test_missing_case_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            self.admit(self.rows[:1])

    def test_missing_fork_samples_are_rejected(self):
        self.rows[0]["primaryMetric"]["rawData"].pop()
        with self.assertRaisesRegex(ValueError, "fork samples"):
            self.admit()

    def test_changed_fork_flags_are_rejected(self):
        self.rows[0]["jvmArgs"].append("--enable-preview")
        with self.assertRaisesRegex(ValueError, "JVM arguments"):
            self.admit()

    def test_changed_measurement_duration_is_rejected(self):
        self.rows[0]["measurementTime"] = "300 ms"
        with self.assertRaisesRegex(ValueError, "duration"):
            self.admit()

    def test_nonfinite_timing_or_allocation_is_rejected(self):
        for location, key in (("primaryMetric", "score"), ("allocation", "score")):
            with self.subTest(location=location):
                rows = deepcopy(self.rows)
                metric = rows[0][location] if location == "primaryMetric" else rows[0]["secondaryMetrics"]["gc.alloc.rate.norm"]
                metric[key] = float("nan")
                with self.assertRaisesRegex(ValueError, "nonfinite"):
                    self.admit(rows)

    def test_noisy_reference_cannot_establish_benefit(self):
        direct = deepcopy(self.rows[0])
        direct["primaryMetric"]["scoreError"] = 30
        candidate = deepcopy(self.rows[0])
        candidate["params"]["strategy"] = "SPLIT"
        candidate["primaryMetric"].update(score=50, scoreError=1, scoreConfidence=[49, 51], rawData=[[50.0] * 6 for _ in range(3)])
        result = RUNNER.summarize([direct, candidate])
        self.assertEqual("inconclusive", result[1]["comparison"])

    def test_per_fork_drift_blocks_benefit_even_with_narrow_interval(self):
        direct = deepcopy(self.rows[0])
        candidate = deepcopy(self.rows[0])
        candidate["params"]["strategy"] = "INTERLEAVED"
        candidate["primaryMetric"].update(score=50, scoreError=1, scoreConfidence=[49, 51], rawData=[[40.0, 40, 50, 50, 60, 60] for _ in range(3)])
        result = RUNNER.summarize([direct, candidate])
        self.assertEqual("inconclusive", result[1]["comparison"])
        self.assertEqual(0.5, result[1]["maxPerForkFirstLastDrift"])

    def test_material_catalog_is_not_used_diversity(self):
        result = RUNNER.summarize(self.rows)
        self.assertEqual(1, result[0]["effectiveMaterialDiversity"])
        self.assertEqual(7, result[1]["effectiveMaterialDiversity"])
        self.assertEqual(32, result[2]["effectiveMaterialDiversity"])

    def test_generated_resources_are_bound(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            classes = directory / "classes"
            (classes / "META-INF").mkdir(parents=True)
            (classes / "Test.class").write_bytes(bytes.fromhex("cafebabe00000046"))
            (classes / "META-INF/BenchmarkList").write_text("first")
            (classes / "META-INF/CompilerHints").write_text("hints")
            before = RUNNER.compiled_inputs(directory)
            (classes / "META-INF/BenchmarkList").write_text("changed")
            self.assertNotEqual(before, RUNNER.compiled_inputs(directory))
            (classes / "META-INF/CompilerHints").unlink()
            with self.assertRaisesRegex(ValueError, "Missing generated"):
                RUNNER.compiled_inputs(directory)


if __name__ == "__main__":
    unittest.main()
