"""Adversarial X5 tooling tests. No JVM, compiler, build or game is launched."""
from __future__ import annotations

from collections import Counter
from copy import deepcopy
import importlib.util
import itertools
import json
import math
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
import warnings
import zipfile

HERE = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location("orthlib_x5_run_test_subject", HERE / "run.py")
run = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = run
SPEC.loader.exec_module(run)
PROFILE = run.read_json(HERE / "profile.json")


class SafeTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix="orthlib-x5-python-")
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        guard = mock.patch.object(subprocess, "Popen", side_effect=AssertionError("No real process in Python tests"))
        guard.start()
        self.addCleanup(guard.stop)


class BindingTests(SafeTest):
    def test_bound_file_rejects_same_size_byte_changes_even_if_timestamp_restored(self):
        path = self.root / "core.jar"
        path.write_bytes(b"abcd")
        before = path.stat()
        record = run.bound_file(path)
        run.verify_bound(record)
        path.write_bytes(b"abce")
        os.utime(path, ns=(before.st_atime_ns, before.st_mtime_ns))
        with self.assertRaises(ValueError): run.verify_bound(record)

    def test_timestamp_only_change_invalidates_cache_binding(self):
        path = self.root / "core.jar"
        path.write_bytes(b"unchanged bytes")
        record = run.bound_file(path)
        before = path.stat()
        os.utime(path, ns=(before.st_atime_ns, before.st_mtime_ns + 2_000_000_000))
        with self.assertRaises(ValueError): run.verify_bound(record)

    def test_missing_directory_and_record_substitution_reject(self):
        path = self.root / "file"
        path.write_bytes(b"payload")
        record = run.bound_file(path)
        for field, value in (("bytes", 8), ("sha256", "0" * 64), ("extra", True)):
            changed = dict(record); changed[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): run.verify_bound(changed)
        path.unlink()
        with self.assertRaises((ValueError, OSError)): run.verify_bound(record)
        with self.assertRaises(ValueError): run.bound_file(self.root)

    def test_candidate_relative_input_cannot_escape_root(self):
        candidate = self.root / "candidate"; candidate.mkdir()
        (candidate / "valid").write_bytes(b"ok")
        (self.root / "outside").write_bytes(b"no")
        self.assertEqual(candidate / "valid", run.ensure_relative(candidate, "valid"))
        with self.assertRaises(ValueError): run.ensure_relative(candidate, "../outside")

    def test_json_rejects_duplicate_keys_and_nonfinite_constants(self):
        path = self.root / "input.json"
        for raw in ('{"a":1,"a":2}', '{"a":NaN}', '{"a":Infinity}', '{"a":-Infinity}'):
            path.write_text(raw, encoding="utf-8")
            with self.subTest(raw=raw), self.assertRaises(ValueError): run.read_json(path)
        path.write_text('{"unicode":"λ","a":1}', encoding="utf-8")
        self.assertEqual({"unicode": "λ", "a": 1}, run.read_json(path))

    def test_java_and_aot_option_injection_removed_without_mutating_parent(self):
        injected = {name: "injected value" for name in run.INJECTIONS}
        with mock.patch.dict(os.environ, injected):
            environment, removed = run.clean_environment(self.root)
            for name in run.INJECTIONS:
                self.assertNotIn(name, environment)
                self.assertEqual("injected value", os.environ[name])
                self.assertIs(removed[name]["present"], True)
                self.assertEqual(run.digest(b"injected value"), removed[name]["valueSha256"])
                self.assertNotIn("injected value", json.dumps(removed[name]))
            self.assertEqual(str(self.root), environment["JAVA_HOME"])
            self.assertTrue(environment["PATH"].startswith(str(self.root / "bin") + os.pathsep))


class OutputTests(SafeTest):
    def setUp(self):
        super().setUp()
        self.core = self.root / "core with space.jar"
        self.consumer = self.root / "consumer.jar"
        self.target = {"java": {"runtimeVersion": PROFILE["runtimeVersion"]}}
        self.payloads = [
            {"checks": 8, "java": PROFILE["runtimeVersion"]},
            {"checks": PROFILE["meshChecks"][:], "javaRuntimeVersion": PROFILE["runtimeVersion"],
             "artifactCodeSource": self.core.as_uri(), "nativeExecuted": False},
            {"kind": "x5-runtime-conditions", "javaRuntimeVersion": PROFILE["runtimeVersion"],
             "collectors": ["G1 Concurrent GC", "G1 Old Generation", "G1 Young Generation"], "activeJfrRecordings": 0,
             "vmOptions": {"UseG1GC": "true", "UseCompressedOops": "true", "UseCompressedClassPointers": "true",
                           "UseCompactObjectHeaders": "false", "InitialHeapSize": "268435456",
                           "MaxHeapSize": "268435456", "ActiveProcessorCount": "2"},
             "availableProcessors": 2, "maxHeapBytes": 268435456, "nativeExecuted": False,
             "geometryCodeSource": self.core.as_uri(), "meshCodeSource": self.core.as_uri(),
             "consumerCodeSource": self.consumer.as_uri()},
        ]

    def parse(self, payloads=None):
        text = "\n".join(json.dumps(row) for row in (self.payloads if payloads is None else payloads)) + "\n"
        return run.parse_probe_output(text, self.core, self.consumer, self.target)

    def test_exact_unchanged_workload_output_and_file_uri(self):
        result = self.parse()
        self.assertEqual(8, result["geometry"]["checks"])
        self.assertEqual(36, len(result["mesh"]["checks"]))
        self.assertIs(result["conditions"]["nativeExecuted"], False)

    def test_missing_extra_and_reordered_output_records_reject(self):
        for rows in (self.payloads[:-1], self.payloads + [self.payloads[0]], list(reversed(self.payloads))):
            with self.subTest(rows=len(rows)), self.assertRaises((ValueError, TypeError, KeyError)): self.parse(rows)

    def test_duplicate_json_fields_reject_even_if_final_value_is_valid(self):
        text = "\n".join(json.dumps(row) for row in self.payloads)
        text = text.replace('"checks": 8', '"checks": 999, "checks": 8', 1)
        with self.assertRaises(ValueError): run.parse_probe_output(text, self.core, self.consumer, self.target)

    def test_missing_duplicate_or_wrong_order_mesh_assertions_reject(self):
        for changed in (PROFILE["meshChecks"][:-1], PROFILE["meshChecks"] + [PROFILE["meshChecks"][0]],
                        list(reversed(PROFILE["meshChecks"])), ["unregistered"] * 36):
            rows = deepcopy(self.payloads); rows[1]["checks"] = changed
            with self.subTest(changed=changed[:2]), self.assertRaises(ValueError): self.parse(rows)

    def test_runtime_conditions_reject_numeric_aliases_and_changed_gc_jfr_heap(self):
        for field, value in (("activeJfrRecordings", False), ("activeJfrRecordings", 1),
                             ("availableProcessors", 2.0), ("availableProcessors", 3),
                             ("maxHeapBytes", 268435456.0), ("nativeExecuted", 0),
                             ("collectors", ["ZGC"]), ("javaRuntimeVersion", "26.0.2+1")):
            rows = deepcopy(self.payloads); rows[2][field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError): self.parse(rows)
        for value in (8.0, True, 7):
            rows = deepcopy(self.payloads); rows[0]["checks"] = value
            with self.subTest(value=value), self.assertRaises(ValueError): self.parse(rows)

    def test_three_exact_pinned_g1_beans_are_required_once_each(self):
        expected = ["G1 Concurrent GC", "G1 Old Generation", "G1 Young Generation"]
        self.assertEqual(expected, PROFILE["expectedCollectors"])
        invalid = [expected[:index] + expected[index + 1:] for index in range(3)]
        invalid += [expected + [name] for name in expected]
        invalid += [["G1 Concurrent", *expected[1:]], list(reversed(expected)), ["G1"], [], None]
        for collectors in invalid:
            rows = deepcopy(self.payloads); rows[2]["collectors"] = collectors
            with self.subTest(collectors=collectors), self.assertRaises(ValueError): self.parse(rows)

    def test_every_observed_vm_option_requires_exact_named_string_value(self):
        expected = self.payloads[2]["vmOptions"]
        self.assertEqual(expected, PROFILE["expectedVmOptions"])
        for name, required in expected.items():
            alternatives = [None, 0, True, False, "wrong", "false" if required == "true" else "true"]
            if required.isdecimal(): alternatives += [int(required), float(required), str(int(required) + 1)]
            for value in alternatives:
                rows = deepcopy(self.payloads); rows[2]["vmOptions"][name] = value
                with self.subTest(name=name, value=value), self.assertRaises(ValueError): self.parse(rows)
            rows = deepcopy(self.payloads); del rows[2]["vmOptions"][name]
            with self.subTest(missing=name), self.assertRaises(ValueError): self.parse(rows)
        rows = deepcopy(self.payloads); rows[2]["vmOptions"]["UseParallelGC"] = "true"
        with self.assertRaises(ValueError): self.parse(rows)
        for value in (None, [], "UseG1GC=true", True):
            rows = deepcopy(self.payloads); rows[2]["vmOptions"] = value
            with self.subTest(value=value), self.assertRaises(ValueError): self.parse(rows)
        rows = deepcopy(self.payloads); del rows[2]["vmOptions"]
        with self.assertRaises(ValueError): self.parse(rows)

    def test_deprecated_class_pointer_flag_is_absent_but_observed_value_is_required(self):
        self.assertFalse(any("UseCompressedClassPointers" in flag for flag in PROFILE["runtimeFlags"]))
        self.assertEqual("true", self.parse()["conditions"]["vmOptions"]["UseCompressedClassPointers"])
        text = "\n".join(json.dumps(row) for row in self.payloads)
        text = text.replace('"UseCompressedClassPointers": "true"',
                            '"UseCompressedClassPointers": "false", "UseCompressedClassPointers": "true"')
        with self.assertRaises(ValueError): run.parse_probe_output(text, self.core, self.consumer, self.target)

    def test_repair_does_not_allow_jvm_warnings_in_conditioning(self):
        output = ("\n".join(json.dumps(row) for row in self.payloads) + "\n").encode()
        directory = self.root / "evidence/unit"; directory.mkdir(parents=True)
        prepared = {"status": "prepared", "java": str(self.root / "jdk/bin/java.exe"), "profile": PROFILE,
                    "target": self.target, "core": {"path": str(self.core)}, "consumer": {"path": str(self.consumer)},
                    "classpath": os.pathsep.join(map(str, (self.consumer, self.core))), "outputSha256": run.digest(output)}
        (directory / "prepare.json").write_text(json.dumps(prepared), encoding="utf-8")
        record = {"exitCode": 0, "elapsedMs": 100, "cpuMs": 50, "peakWorkingSetBytes": 100_000_000}
        with mock.patch.object(run, "HERE", self.root), mock.patch.object(run, "verify_prepared"), \
             mock.patch.object(run, "execute", return_value=(record, output, b"OpenJDK warning: unexpected option\n")) as execute, \
             self.assertRaisesRegex(ValueError, "Unexpected conditioning JVM diagnostics"):
            run.measure(mock.Mock(run="unit", quiet_window_granted=True))
        execute.assert_called_once()
        failed = run.read_json(directory / "measurement/failed-result.json")
        self.assertEqual("failed-campaign", failed["status"])
        self.assertEqual([], failed["samples"])

    def test_code_sources_reject_other_jar_queries_fragments_and_remote_authority(self):
        for value in ((self.root / "other.jar").as_uri(), self.core.as_uri() + "?cache=1",
                      self.core.as_uri() + "#source", "https://example.test/core.jar",
                      "file://example.test/core.jar", None):
            rows = deepcopy(self.payloads); rows[1]["artifactCodeSource"] = value
            with self.subTest(value=value), self.assertRaises(ValueError): self.parse(rows)
        rows = deepcopy(self.payloads); rows[2]["consumerCodeSource"] = self.core.as_uri()
        with self.assertRaises(ValueError): self.parse(rows)


class BuildAdmissionTests(SafeTest):
    def setUp(self):
        super().setUp()
        self.profile = deepcopy(PROFILE)
        self.candidate = self.root / ".worktrees" / PROFILE["allowedCandidates"][0]
        self.candidate.mkdir(parents=True)
        target = {"java": {"runtimeVersion": PROFILE["runtimeVersion"]}}
        (self.root / "verification").mkdir()
        (self.root / "verification/platform.json").write_text(json.dumps(target), encoding="utf-8")
        contents = {"verification/platform.json": json.dumps(target), "verification/GeometryConsumerProbe.java": "geometry",
                    "verification/MeshConsumerProbe.java": "mesh", "core/src/main/java/Example.java": "source"}
        for name, text in contents.items():
            path = self.candidate / name; path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
        self.names = list(contents)
        files = {name: run.bound_file(self.candidate / name)["sha256"] for name in self.names}
        source = {"files": files, "digest": run.digest(json.dumps(files, sort_keys=True, separators=(",", ":")).encode())}
        core = self.candidate / "core/build/libs/orthlib-core.jar"
        core.parent.mkdir(parents=True); core.write_bytes(b"frozen exported core")
        core_hash = run.bound_file(core)["sha256"]
        self.profile["coreSha256"] = core_hash
        self.receipt = {"schema": 1, "kind": "orthlib-build", "status": "passed", "buildExitCode": 0,
                        "sourceUnchanged": True, "testsBoundToBuild": True, "errors": [], "forcedRerun": True,
                        "buildCacheEnabled": False, "tasks": ["build"], "workingDirectory": str(self.candidate),
                        "target": target, "source": source, "sourceAfter": deepcopy(source),
                        "artifacts": {"core": {"path": "core/build/libs/orthlib-core.jar", "fresh": True,
                                                "executed": True, "sha256": core_hash, "bytes": core.stat().st_size}}}
        self.receipt_path = self.candidate / "receipt.json"

    def validate(self, receipt=None, names=None):
        self.receipt_path.write_text(json.dumps(self.receipt if receipt is None else receipt), encoding="utf-8")
        with mock.patch.object(run, "ROOT", self.root), \
             mock.patch.object(run.subprocess, "check_output", return_value="\n".join(self.names if names is None else names)):
            return run.validate_build(self.candidate, self.receipt_path, self.profile)

    def test_exact_fresh_aggregate_receipt_and_core_are_admitted(self):
        candidate, receipt, core, target, probes = self.validate()
        self.assertEqual(self.candidate, candidate)
        self.assertEqual(2, len(probes))
        self.assertEqual(self.profile["coreSha256"], run.bound_file(core)["sha256"])

    def test_new_unbound_source_and_changed_bound_source_reject(self):
        added = self.candidate / "core/src/main/java/Added.java"; added.write_text("new source", encoding="utf-8")
        with self.assertRaises(ValueError): self.validate(names=[*self.names, "core/src/main/java/Added.java"])
        (self.candidate / self.names[-1]).write_text("changed source", encoding="utf-8")
        with self.assertRaises(ValueError): self.validate()

    def test_nonaggregate_stale_failed_or_malformed_receipts_reject(self):
        for field, value in (("schema", 2), ("buildExitCode", False), ("tasks", "build"), ("tasks", ["rootBuild"]),
                             ("sourceUnchanged", False), ("testsBoundToBuild", False), ("forcedRerun", False),
                             ("buildCacheEnabled", True), ("status", "failed"), ("errors", ["failed"])):
            receipt = deepcopy(self.receipt); receipt[field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError): self.validate(receipt)
        for field in ("fresh", "executed"):
            receipt = deepcopy(self.receipt); receipt["artifacts"]["core"][field] = False
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)


class JarTests(SafeTest):
    HEADER = b"\xca\xfe\xba\xbe\x00\x00\x00\x46\x00\x01"

    def jar(self, entries):
        path = self.root / "fixture.jar"
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(path, "w") as archive:
                for name, data in entries: archive.writestr(name, data)
        return path

    def test_exported_and_consumer_inventory_stays_native_free(self):
        path = self.jar([("dev/orthlib/api/Example.class", self.HEADER)])
        self.assertEqual(["dev/orthlib/api/Example.class"], list(run.inspect_jar(path, core=True)))
        path = self.jar([("RuntimeStartupProbe.class", self.HEADER), ("MeshConsumerProbe$1.class", self.HEADER)])
        self.assertEqual(2, len(run.inspect_jar(path)))

    def test_foreign_native_preview_duplicate_and_truncated_classes_reject(self):
        cases = [
            (True, [("foreign/Example.class", self.HEADER)]),
            (True, [("dev/orthlib/X.class", self.HEADER + b"net/minecraft/client/Minecraft")]),
            (False, [("Other.class", self.HEADER)]),
            (False, [("RuntimeStartupProbe.class", self.HEADER[:4] + b"\xff\xff" + self.HEADER[6:])]),
            (False, [("RuntimeStartupProbe.class", self.HEADER[:8])]),
            (False, [("RuntimeStartupProbe.class", self.HEADER)] * 2),
        ]
        for core, entries in cases:
            with self.subTest(entries=entries), self.assertRaises(ValueError): run.inspect_jar(self.jar(entries), core)

    def test_manifest_classpath_even_folded_or_in_named_section_rejects(self):
        for manifest in ("Manifest-Version: 1.0\r\nClass-Path: hidden.jar\r\n",
                         "Manifest-Version: 1.0\r\ncLaSs-\r\n Path: hidden.jar\r\n",
                         "Manifest-Version: 1.0\r\n\r\nName: X\r\nClass-Path: hidden.jar\r\n"):
            entries = [("RuntimeStartupProbe.class", self.HEADER), ("META-INF/MANIFEST.MF", manifest)]
            with self.subTest(manifest=manifest), self.assertRaises(ValueError): run.inspect_jar(self.jar(entries))
        with self.assertRaises(ValueError): run.inspect_jar(self.root)


class ScheduleAnalysisTests(SafeTest):
    def setUp(self):
        super().setUp()
        self.profile = deepcopy(PROFILE)
        # Lower only resample count for Python algorithm tests; no measurement is performed.
        self.profile["bootstrapReplicates"] = 200

    def samples(self, times=None):
        times = times or {"baseline": 100, "mapped": 80, "streamed": 60}
        return [{"block": block, "order": order, "arm": arm, "valid": True,
                 "elapsedMs": times[arm], "cpuMs": 50, "peakWorkingSetBytes": 100_000_000}
                for block, arms in enumerate(run.make_schedule(self.profile)) for order, arm in enumerate(arms)]

    def test_schedule_is_deterministic_complete_and_position_balanced(self):
        schedule = run.make_schedule(PROFILE)
        self.assertEqual(schedule, run.make_schedule(PROFILE))
        self.assertEqual(Counter({order: 5 for order in itertools.permutations(PROFILE["arms"])}),
                         Counter(map(tuple, schedule)))
        for position in range(3): self.assertEqual(Counter({arm: 10 for arm in PROFILE["arms"]}),
                                                  Counter(row[position] for row in schedule))

    def test_failed_preparation_repair_preserves_registered_measurement_gates(self):
        expected = {"blocks": 30, "scheduleSeed": 52251626, "conditioningBlocks": 2,
                    "bootstrapReplicates": 10000, "bootstrapSeed": 51652226, "confidence": .95,
                    "maximumBaselineRelativeCiHalfWidth": .05, "maximumBaselineFirstLastThirdDrift": .10,
                    "minimumMedianImprovementFraction": .10, "minimumMedianImprovementMs": 5.0,
                    "maximumMedianPeakWorkingSetRegression": .10, "maximumMedianProcessCpuRegression": .10}
        self.assertEqual(expected, {key: PROFILE[key] for key in expected})

    def test_duplicate_unknown_arms_and_changed_schedule_dimensions_reject(self):
        for key, value in (("arms", ["baseline", "baseline", "streamed"]),
                           ("arms", ["baseline", "mapped", "unknown"]), ("blocks", 29), ("blocks", 30.0)):
            profile = deepcopy(PROFILE); profile[key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError): run.make_schedule(profile)

    def test_complete_paired_improvements_preserve_narrow_claims(self):
        result = run.analyze_samples(self.samples(), self.profile)
        self.assertIs(result["baseline"]["stable"], True)
        self.assertAlmostEqual(.2, result["comparisons"]["mappedVsBaseline"]["medianImprovementFraction"])
        self.assertEqual("local-workload-benefit", result["comparisons"]["streamedVsMapped"]["decision"])
        for key in ("nativeQualified", "jep522Attribution", "crossCollectorTested", "consumerFlagsImposed"):
            self.assertIs(result[key], False)

    def test_missing_duplicate_out_of_order_or_invalid_samples_cannot_be_dropped(self):
        original = self.samples()
        candidates = [original[:-1], original + [original[0]], [original[1], original[0], *original[2:]]]
        changed = deepcopy(original); changed[1] = deepcopy(changed[0]); candidates.append(changed)
        changed = deepcopy(original); changed[0]["valid"] = False; candidates.append(changed)
        for samples in candidates:
            with self.subTest(length=len(samples)), self.assertRaises(ValueError): run.analyze_samples(samples, self.profile)

    def test_metric_and_index_type_corruption_rejects(self):
        for key, value in (("elapsedMs", math.nan), ("elapsedMs", math.inf), ("elapsedMs", 0),
                           ("cpuMs", -1), ("peakWorkingSetBytes", True), ("block", False), ("order", 0.0)):
            samples = self.samples(); samples[0][key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError): run.analyze_samples(samples, self.profile)

    def test_fraction_and_absolute_improvement_requirements_both_apply(self):
        for times in ({"baseline": 100, "mapped": 91, "streamed": 99},
                      {"baseline": 20, "mapped": 16, "streamed": 18}):
            result = run.analyze_samples(self.samples(times), self.profile)
            self.assertEqual("registered-benefit-not-demonstrated", result["comparisons"]["mappedVsBaseline"]["decision"])

    def test_cpu_and_peak_working_set_regression_veto_elapsed_improvement(self):
        for key, value in (("cpuMs", 56), ("peakWorkingSetBytes", 111_000_000)):
            samples = self.samples()
            for row in samples:
                if row["arm"] == "mapped": row[key] = value
            result = run.analyze_samples(samples, self.profile)
            self.assertEqual("registered-benefit-not-demonstrated", result["comparisons"]["mappedVsBaseline"]["decision"])

    def test_baseline_drift_invalidates_every_comparison(self):
        samples = self.samples()
        for row in samples:
            if row["block"] >= 20 and row["arm"] == "baseline": row["elapsedMs"] = 125
        result = run.analyze_samples(samples, self.profile)
        self.assertIs(result["baseline"]["stable"], False)
        self.assertTrue(all(row["decision"] == "timing-inconclusive-baseline" for row in result["comparisons"].values()))

    def test_exact_inclusive_improvement_and_drift_thresholds(self):
        result = run.analyze_samples(self.samples({"baseline": 50, "mapped": 45, "streamed": 40}), self.profile)
        self.assertEqual("local-workload-benefit", result["comparisons"]["mappedVsBaseline"]["decision"])
        samples = self.samples()
        for row in samples:
            if row["block"] >= 20 and row["arm"] == "baseline": row["elapsedMs"] = 110
        result = run.analyze_samples(samples, self.profile)
        self.assertIs(result["baseline"]["stable"], True)

    def test_comparison_uses_paired_block_ratios_not_ratio_of_arm_medians(self):
        samples = self.samples()
        for row in samples:
            if row["arm"] == "baseline": row["elapsedMs"] = 100 if row["block"] % 2 == 0 else 200
            if row["arm"] == "mapped": row["elapsedMs"] = 90 if row["block"] % 2 == 0 else 100
        result = run.analyze_samples(samples, self.profile)
        self.assertAlmostEqual(.3, result["comparisons"]["mappedVsBaseline"]["medianImprovementFraction"])

    def test_positive_median_does_not_override_interval_crossing_zero(self):
        samples = self.samples()
        for row in samples:
            if row["arm"] == "mapped": row["elapsedMs"] = 80 if row["block"] < 16 else 120
        result = run.analyze_samples(samples, self.profile)
        comparison = result["comparisons"]["mappedVsBaseline"]
        self.assertGreater(comparison["medianImprovementFraction"], .1)
        self.assertLessEqual(comparison["pairedMedianImprovementCi95"][0], 0)
        self.assertEqual("registered-benefit-not-demonstrated", comparison["decision"])


class AdmissionTests(SafeTest):
    def text(self, arm, cache):
        lines = ["[0.010s][info][class,load] java.lang.Object source: shared objects file",
                 f"[0.011s][info][aot] Opened AOT cache {cache.resolve()}.",
                 "[0.012s][info][aot] initial full module graph: enabled",
                 "[0.013s][info][aot] Using AOT-linked classes: true (static archive: has aot-linked classes)"]
        lines += [f"[0.014s][info][class,load] {name} source: shared objects file" for name in PROFILE["cachedClassWitnesses"]]
        lines += ["[0.015s][info][aot,heap] " + ("Heap data mapped at 0x1234" if arm == "mapped" else "Max bootstrapping memory: 4096 bytes")]
        return "\n".join(lines)

    def test_exact_selected_cache_and_format_witnesses(self):
        for arm in ("mapped", "streamed"):
            cache = self.root / (arm + ".aot")
            run.validate_admission(self.text(arm, cache), arm, cache, PROFILE)

    def test_baseline_requires_exact_default_archive_and_preserves_vendor_defaults(self):
        profile = deepcopy(PROFILE)
        profile["defaultArchive"] = str((self.root / "classes.jsa").resolve()).replace("\\", "/")
        text = ("[0.010s][info][cds] Opened shared archive file " + profile["defaultArchive"] + ".\n"
                "[0.011s][info][class,load] java.lang.Object source: shared objects file")
        run.validate_admission(text, "baseline", None, profile)
        run.validate_admission(text + "\n[info][aot] Using AOT-linked classes: true (static archive: has aot-linked classes)",
                               "baseline", None, profile)
        for changed in (text.replace("classes.jsa", "classes.jsa.other"),
                        text.replace("Opened shared archive file", "Failed shared archive file")):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                run.validate_admission(changed, "baseline", None, profile)

    def test_fallback_missing_classes_or_wrong_format_reject(self):
        cache = self.root / "mapped.aot"
        original = self.text("mapped", cache)
        for text in (original.replace("Using AOT-linked classes: true", "Using AOT-linked classes: false"),
                     original.replace("initial full module graph: enabled", "initial full module graph: disabled"),
                     original.replace("Heap data mapped at 0x1234", "Max bootstrapping memory: 4096 bytes"),
                     original + "\n[aot,heap] Max bootstrapping memory: 4096 bytes",
                     original.replace("RuntimeStartupProbe source: shared objects file", "RuntimeStartupProbe source: file:/consumer.jar")):
            with self.subTest(text=text[-100:]), self.assertRaises(ValueError): run.validate_admission(text, "mapped", cache, PROFILE)

    def test_cache_path_prefix_and_classname_suffix_are_not_identity(self):
        cache = self.root / "mapped.aot"
        wrong = self.text("mapped", self.root / "mapped.aot.other")
        with self.assertRaises(ValueError): run.validate_admission(wrong, "mapped", cache, PROFILE)
        wrong = self.text("mapped", cache).replace("RuntimeStartupProbe source:", "NotRuntimeStartupProbe source:")
        with self.assertRaises(ValueError): run.validate_admission(wrong, "mapped", cache, PROFILE)

    def test_negative_admission_requires_case_specific_vm_reason(self):
        causes = {"missing": "Specified AOT cache not found (missing.aot)",
                  "corrupt": "The AOT cache has a bad magic number: corrupt.aot",
                  "changed-jar": "This file is not the one used while building the AOT cache: consumer.jar\nsize has changed"}
        for case, text in causes.items():
            run.validate_negative(text, case)
            for other, wrong in causes.items():
                if other != case:
                    with self.subTest(case=case, other=other), self.assertRaises(ValueError):
                        run.validate_negative(wrong, case)
            with self.subTest(case=case), self.assertRaises(ValueError):
                run.validate_negative("Unable to use AOT cache", case)

    def test_changed_jar_requires_identity_and_size_failure_evidence(self):
        for text in ("This file is not the one used while building the AOT cache: consumer.jar",
                     "consumer.jar size has changed", "AOT cache classpath is different"):
            with self.subTest(text=text), self.assertRaises(ValueError): run.validate_negative(text, "changed-jar")
        with self.assertRaises(ValueError): run.validate_negative("Specified AOT cache not found (x)", "unknown")

    def test_negative_cache_cannot_fall_back_and_execute_either_probe(self):
        cause = "Specified AOT cache not found (missing.aot)"
        for payload in ('{"checks":8}', '{"checks":["java26"]}', '{"kind":"x5-runtime-conditions"}'):
            with self.subTest(payload=payload), self.assertRaises(ValueError):
                run.validate_negative(cause + "\n" + payload, "missing")

    def test_runtime_commands_keep_default_cds_and_only_strict_candidate_flags(self):
        prepared = {"java": "fake-java", "profile": PROFILE, "classpath": "consumer.jar;core.jar",
                    "caches": {"mapped": {"path": "mapped.aot"}, "streamed": {"path": "streamed.aot"}}}
        baseline = run.runtime_command(prepared, "baseline")
        self.assertFalse(any("AOTMode" in argument or "AOTCache" in argument or "Xshare" in argument for argument in baseline))
        for arm in ("mapped", "streamed"):
            command = run.runtime_command(prepared, arm)
            self.assertIn("-XX:AOTMode=on", command)
            self.assertIn("-XX:AOTCache=" + arm + ".aot", command)
            self.assertNotIn(run.ADMISSION_LOGGING, command)
            self.assertFalse(any("AOTStreamableObjects" in argument for argument in command))
            diagnostic = run.runtime_command(prepared, arm, diagnostics=True)
            self.assertEqual(1, diagnostic.count(run.ADMISSION_LOGGING))
            self.assertEqual(command, [argument for argument in diagnostic if argument != run.ADMISSION_LOGGING])

    def test_training_completion_binds_exact_positive_configuration_path(self):
        record = {"path": str(self.root / "positive.aotconf"), "bytes": 17}
        text = " AOTConfiguration recorded: " + record["path"]
        run.validate_training(text, record)
        for wrong in (text + ".other", text.replace("recorded", "failed"), text + " extra"):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError): run.validate_training(wrong, record)
        for size in (0, True, 17.0):
            with self.subTest(size=size), self.assertRaises(ValueError): run.validate_training(text, {**record, "bytes": size})

    def test_assembly_completion_binds_exact_cache_path_and_actual_byte_length(self):
        record = {"path": str(self.root / "positive-mapped.aot"), "bytes": 12345}
        text = "AOTCache creation is complete: " + record["path"] + " 12345 bytes"
        run.validate_assembly(text, record)
        for wrong in (text.replace("12345", "12346"), text.replace(".aot", ".aot.other"),
                      text.replace(" is complete", " failed"), text + " ignored", text.replace(" bytes", "")):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError): run.validate_assembly(wrong, record)
        for size in (0, True, 12345.0):
            with self.subTest(size=size), self.assertRaises(ValueError): run.validate_assembly(text, {**record, "bytes": size})


class CommandEvidenceTests(SafeTest):
    def test_unexpected_exit_retains_stdout_stderr_and_command_receipt(self):
        process = mock.Mock(returncode=7)
        process.communicate.return_value = (b"partial output", b"failure diagnostics")
        with mock.patch.object(run.subprocess, "Popen", return_value=process), self.assertRaises(ValueError):
            run.execute(["fake-java"], self.root, "failed", {}, 1)
        record = run.read_json(self.root / "failed.command.json")
        self.assertEqual(7, record["exitCode"])
        self.assertEqual(b"partial output", (self.root / "failed.stdout").read_bytes())
        self.assertEqual(b"failure diagnostics", (self.root / "failed.stderr").read_bytes())

    def test_timeout_retains_output_and_kills_only_the_owned_process(self):
        process = mock.Mock(returncode=-1)
        process.communicate.side_effect = [subprocess.TimeoutExpired("fake", 1, output=b"partial"), (b"partial final", b"timeout")]
        with mock.patch.object(run.subprocess, "Popen", return_value=process), self.assertRaises(ValueError):
            run.execute(["fake-java"], self.root, "timeout", {}, 1)
        process.kill.assert_called_once_with()
        record = run.read_json(self.root / "timeout.command.json")
        self.assertIs(record["timedOut"], True)
        self.assertEqual(b"partial final", (self.root / "timeout.stdout").read_bytes())

    def test_resource_query_failure_cannot_erase_completed_child_evidence(self):
        process = mock.Mock(returncode=0)
        process.communicate.return_value = (b"completed output", b"diagnostics")
        with mock.patch.object(run.subprocess, "Popen", return_value=process), \
             mock.patch.object(run, "process_resources", side_effect=OSError("resource query failed")), \
             self.assertRaises((ValueError, OSError)):
            run.execute(["fake-java"], self.root, "metrics", {}, 1, resources=True)
        self.assertEqual(b"completed output", (self.root / "metrics.stdout").read_bytes())
        self.assertEqual(b"diagnostics", (self.root / "metrics.stderr").read_bytes())
        self.assertTrue((self.root / "metrics.command.json").is_file())


class PreparedBindingTests(SafeTest):
    def setUp(self):
        super().setUp()
        self.here = self.root / "experiment"
        build = self.here / "evidence/unit/build"; build.mkdir(parents=True)
        jdk = self.root / "jdk"
        for name in ("release", "bin/java.exe", "bin/javac.exe", "bin/server/jvm.dll", "lib/modules", "bin/server/classes.jsa"):
            path = jdk / name; path.parent.mkdir(parents=True, exist_ok=True); path.write_bytes(name.encode())
        self.target = {"java": {"runtimeVersion": PROFILE["runtimeVersion"], "defaultHome": str(jdk)}}
        (self.root / "verification").mkdir()
        (self.root / "verification/platform.json").write_text(json.dumps(self.target), encoding="utf-8")
        for name, entry in (("orthlib-core.jar", "dev/orthlib/api/Example.class"), ("x5-consumers.jar", "RuntimeStartupProbe.class")):
            with zipfile.ZipFile(build / name, "w") as archive: archive.writestr(entry, JarTests.HEADER)
        for name in ("positive.aotconf", "positive-mapped.aot", "positive-streamed.aot"):
            (build / name).write_bytes(name.encode())
        registration = build.parent / "registered-document.md"
        registration.write_text("Frozen experiment registration", encoding="utf-8")
        self.profile = deepcopy(PROFILE)
        self.profile["coreSha256"] = run.bound_file(build / "orthlib-core.jar")["sha256"]
        self.profile_path = self.here / "profile.json"
        self.profile_path.write_text(json.dumps(self.profile), encoding="utf-8")
        candidate = self.root / "candidate"; (candidate / "verification").mkdir(parents=True)
        exported = candidate / "core.jar"; exported.write_bytes((build / "orthlib-core.jar").read_bytes())
        receipt = candidate / "receipt.json"; receipt.write_text("{}", encoding="utf-8")
        (candidate / "verification/platform.json").write_text(json.dumps(self.target), encoding="utf-8")
        probes = [candidate / "verification" / name for name in ("GeometryConsumerProbe.java", "MeshConsumerProbe.java")]
        for probe in probes: probe.write_text("frozen source", encoding="utf-8")
        frozen = [run.bound_file(path) for path in (receipt, exported, candidate / "verification/platform.json", *probes)]
        self.build_result = (candidate, {}, exported, self.target, probes)
        self.prepared = {"run": "unit", "profile": self.profile, "sourceInputs": [], "target": self.target,
                         "host": {"fixture": "same-host"}, "schedule": run.make_schedule(self.profile),
                         "java": str(jdk / "bin/java.exe"), "jdkInputs": run.jdk_inventory(jdk),
                         "consumer": run.bound_file(build / "x5-consumers.jar"), "core": run.bound_file(build / "orthlib-core.jar"),
                         "classpath": os.pathsep.join(map(str, (build / "x5-consumers.jar", build / "orthlib-core.jar"))),
                         "caches": {arm: run.bound_file(build / ("positive-" + arm + ".aot")) for arm in ("mapped", "streamed")},
                         "configuration": run.bound_file(build / "positive.aotconf"), "frozenInputs": frozen,
                         "registeredDocument": run.bound_file(registration),
                         "candidate": str(candidate), "buildReceipt": run.bound_file(receipt),
                         "consumerClasses": run.inspect_jar(build / "x5-consumers.jar"),
                         "coreClasses": run.inspect_jar(build / "orthlib-core.jar", core=True)}

    def verify(self, prepared=None, full=False):
        with mock.patch.object(run, "ROOT", self.root), mock.patch.object(run, "HERE", self.here), \
             mock.patch.object(run, "PROFILE_PATH", self.profile_path), mock.patch.object(run, "source_inventory", return_value=[]), \
             mock.patch.object(run, "host_identity", return_value={"fixture": "same-host"}), \
             mock.patch.object(run, "validate_build", return_value=self.build_result):
            run.verify_prepared(self.prepared if prepared is None else prepared, full=full)

    def test_reconstructed_preparation_relationships_and_full_inventory_pass(self):
        self.verify(full=True)

    def test_executable_order_host_target_and_staged_paths_cannot_be_substituted(self):
        mutations = {
            "java": str(self.root / "other-java.exe"), "classpath": self.prepared["classpath"].replace("x5-consumers.jar", "other.jar"),
            "host": {"fixture": "other-host"}, "schedule": list(reversed(self.prepared["schedule"])), "sourceInputs": [{}],
        }
        for key, value in mutations.items():
            prepared = deepcopy(self.prepared); prepared[key] = value
            with self.subTest(key=key), self.assertRaises(ValueError): self.verify(prepared)
        for field in ("core", "consumer", "configuration"):
            prepared = deepcopy(self.prepared); prepared[field]["path"] += ".other"
            with self.subTest(field=field), self.assertRaises(ValueError): self.verify(prepared)
        prepared = deepcopy(self.prepared); prepared["target"]["java"]["runtimeVersion"] = "26.0.1+1"
        with self.assertRaises(ValueError): self.verify(prepared)

    def test_cache_and_jdk_inventories_cannot_be_removed_or_redirected(self):
        for change in ("missing_cache", "changed_cache_path", "missing_jdk", "wrong_core_hash"):
            prepared = deepcopy(self.prepared)
            if change == "missing_cache": del prepared["caches"]["streamed"]
            elif change == "changed_cache_path": prepared["caches"]["mapped"]["path"] += ".other"
            elif change == "missing_jdk": prepared["jdkInputs"].pop()
            else: prepared["core"]["sha256"] = "0" * 64
            with self.subTest(change=change), self.assertRaises(ValueError): self.verify(prepared)

    def test_full_reverification_rejects_frozen_or_class_inventory_substitution(self):
        for field in ("frozenInputs", "consumerClasses", "coreClasses"):
            prepared = deepcopy(self.prepared)
            prepared[field] = [] if field == "frozenInputs" else {}
            with self.subTest(field=field), self.assertRaises(ValueError): self.verify(prepared, full=True)


if __name__ == "__main__":
    unittest.main()
