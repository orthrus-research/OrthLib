"""Regression checks for target identity, source admission and framebuffer evidence."""
from __future__ import annotations

from copy import deepcopy
import hashlib
import json
import os
from pathlib import Path
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from collect import screenshot_shape
import collect as collector
from launch import INPUT_FILES, INPUT_TREES, source_inputs, describe
from inspect_infrastructure import observe_test_reports
from verification.platform_target import (
    load_target,
    target_identity,
    validate_classfile,
    validate_client_graphics,
    validate_receipt_platform,
    validate_runtime_properties,
)


def chunk(kind: bytes, payload: bytes) -> bytes:
    return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload) & 0xFFFFFFFF)


def framebuffer_png() -> bytes:
    header = struct.pack(">IIBBBBB", 1280, 720, 8, 2, 0, 0, 0)
    rows = (b"\x00" + b"\x20\x40\x60" * 1280) * 720
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


def target_fixture() -> dict:
    return {
        "schema": 1,
        "id": "orthlib-p0-java26-cleanroom-0.7.14-alpha",
        "java": {
            "major": 26,
            "classfileMajor": 70,
            "classfileMinor": 0,
            "runtimeVersion": "26.0.2.1+1",
            "vendor": "Eclipse Adoptium",
        },
        "cleanroom": {"version": "0.7.14-alpha"},
        "cleanroomGradle": {"version": "0.23.0"},
        "lwjgl": {"version": "3.4.3"},
        "preview": False,
    }


def set_fixture() -> dict:
    """The part of a set's set.json the target is read from."""
    release = "https://github.com/adoptium/temurin26-binaries/releases/download/jdk-26.0.2.1%2B1/"
    return {"schema": 1, "projects": {}, "platform": {
        "java": 26,
        "jdk": {"26": {"build": "26.0.2.1+1",
                       "linux": {"url": release + "OpenJDK26U-jdk_x64_linux_hotspot_26.0.2.1_1.tar.gz", "sha256": "0" * 64},
                       "windows": {"url": release + "OpenJDK26U-jdk_x64_windows_hotspot_26.0.2.1_1.zip", "sha256": "1" * 64}}},
        "cleanroom": {"version": "0.7.14-alpha", "lwjgl": "3.4.3"},
        "cleanroomgradle": "0.23.0",
        "gradle": {"version": "9.8.1"},
    }}


def write_set(root: Path, document: dict) -> dict:
    """A set export beside root, and the environment that names it as a job's GRADLE_OPTS does."""
    folder = root / "set-export"
    folder.mkdir(exist_ok=True)
    (folder / "set.json").write_text(json.dumps(document), encoding="utf-8")
    return {"GRADLE_OPTS": f"-Dorg.gradle.project.set.dir={folder.as_posix()}"}


def classfile_fixture(major: int = 70, minor: int = 0) -> bytes:
    # Complete minimal class C extends Object, with no fields or methods.
    pool = b"\x01\x00\x01C\x07\x00\x01\x01\x00\x10java/lang/Object\x07\x00\x03"
    return (struct.pack(">IHHH", 0xCAFEBABE, minor, major, 5) + pool
            + struct.pack(">HHHHHHH", 0x0021, 2, 4, 0, 0, 0, 0))


class PlatformTargetTest(unittest.TestCase):
    def test_target_is_the_platform_of_the_set(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            document = set_fixture()
            with patch.dict(os.environ, write_set(root, document)):
                target = load_target(root)
                identity = target_identity(root, target)
                self.assertEqual(target_fixture(), target)
                self.assertEqual(target["id"], identity["id"])
                document["platform"]["gradle"]["version"] = "9.8.2"
                write_set(root, document)
                self.assertNotEqual(identity["sha256"], target_identity(root, load_target(root))["sha256"])

    def test_the_set_is_found_by_its_mark(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            exports = root / "sets"
            (exports / "abc123").mkdir(parents=True)
            (exports / "abc123/set.json").write_text(json.dumps(set_fixture()), encoding="utf-8")
            (root / ".set").write_text(json.dumps({"set": "abc123"}), encoding="utf-8")
            checkout = root / "orthlib"
            checkout.mkdir()
            home = root / "gradle-home"
            home.mkdir()
            (home / "gradle.properties").write_text(f"set.home={exports.as_posix()}\n", encoding="utf-8")
            with patch.dict(os.environ, {"GRADLE_OPTS": "", "GRADLE_USER_HOME": str(home)}):
                self.assertEqual(target_fixture(), load_target(checkout))
            nowhere = {"GRADLE_OPTS": "", "GRADLE_USER_HOME": str(root / "none")}
            with patch.dict(os.environ, nowhere), self.assertRaises(ValueError):
                load_target(checkout)

    def test_invalid_or_legacy_platform_is_rejected(self) -> None:
        mutations = {
            "legacy_java": lambda d: d["platform"].update(java=25),
            "missing_jdk": lambda d: d["platform"]["jdk"].clear(),
            "inexact_runtime": lambda d: d["platform"]["jdk"]["26"].update(build="26"),
            "unknown_vendor": lambda d: [system.update(url="https://example.test/jdk.zip")
                                         for system in d["platform"]["jdk"]["26"].values() if isinstance(system, dict)],
            "missing_cleanroom": lambda d: d["platform"].pop("cleanroom"),
            "loose_cleanroom": lambda d: d["platform"]["cleanroom"].update(version="0.7"),
            "loose_lwjgl": lambda d: d["platform"]["cleanroom"].update(lwjgl="3"),
            "missing_cleanroomgradle": lambda d: d["platform"].pop("cleanroomgradle"),
            "no_platform": lambda d: d.pop("platform"),
        }
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for name, mutate in mutations.items():
                document = set_fixture()
                mutate(document)
                environment = write_set(root, document)
                with self.subTest(name=name), patch.dict(os.environ, environment), self.assertRaises(ValueError):
                    load_target(root)
            environment = write_set(root, set_fixture())
            (root / "set-export/set.json").write_text("{", encoding="utf-8")
            with patch.dict(os.environ, environment), self.assertRaises(ValueError):
                load_target(root)

    def test_classfile_requires_exact_major_and_nonpreview_minor(self) -> None:
        target = target_fixture()
        self.assertEqual((70, 0), validate_classfile(classfile_fixture(), target))
        for major, minor in ((69, 0), (71, 0), (70, 65535), (70, 1)):
            with self.subTest(major=major, minor=minor), self.assertRaises(ValueError):
                validate_classfile(classfile_fixture(major, minor), target)
        valid = classfile_fixture()
        for malformed in (b"", valid[:7], b"wrong!!!" + valid[8:]):
            with self.subTest(malformed=malformed[:8]), self.assertRaises(ValueError):
                validate_classfile(malformed, target)

    def test_runtime_requires_exact_vendor_major_and_patch(self) -> None:
        properties = {
            "java.version": "26.0.2.1",
            "java.runtime.version": "26.0.2.1+1",
            "java.vendor": "Eclipse Adoptium",
        }
        target = target_fixture()
        validate_runtime_properties(properties, target)
        changes = (
            {"java.version": "25.0.3"},
            {"java.runtime.version": "26.0.2.1+2"},
            {"java.runtime.version": "26.0.3+1"},
            {"java.vendor": "Oracle Corporation"},
        )
        for change in changes:
            with self.subTest(change=change), self.assertRaises(ValueError):
                validate_runtime_properties(properties | change, target)
        with self.assertRaises(ValueError):
            validate_runtime_properties({}, target)

    def test_receipt_cannot_mix_current_target_with_historical_runtime(self) -> None:
        target = target_fixture()
        receipt = {
            "java": "26.0.2.1",
            "javaRuntimeVersion": "26.0.2.1+1",
            "javaVendor": "Eclipse Adoptium",
            "cleanroom": "0.7.14-alpha",
        }
        validate_receipt_platform(receipt, target)
        changes = (
            {"java": "25.0.3", "javaRuntimeVersion": "25.0.3+9-LTS"},
            {"cleanroom": "0.7.12-alpha"},
            {"javaVendor": "another vendor"},
            {"javaRuntimeVersion": "26.0.2.1+2"},
        )
        for change in changes:
            with self.subTest(change=change), self.assertRaises(ValueError):
                validate_receipt_platform(receipt | change, target)
        incomplete = deepcopy(receipt)
        del incomplete["javaRuntimeVersion"]
        with self.assertRaises(ValueError):
            validate_receipt_platform(incomplete, target)


    def test_client_requires_matching_actual_lwjgl_and_build_string(self) -> None:
        target = target_fixture()
        receipt = {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3+5"}}
        validate_client_graphics(receipt, target)
        validate_client_graphics(receipt | {"observed": {"lwjglRuntimeVersion": "3.4.3-snapshot"}}, target)
        malformed = (
            {},
            {"lwjgl": "3.4.3"},
            {"observed": receipt["observed"]},
            {"lwjgl": "3.4.3", "observed": None},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": ""}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3+"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3+build"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3-snapshot+4"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3-beta"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3-SNAPSHOT"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.3.6-snapshot"}},
            {"lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.3.6+5"}},
            {"lwjgl": "3.3.6", "observed": {"lwjglRuntimeVersion": "3.4.3+5"}},
            {"lwjgl": "3.3.6", "observed": {"lwjglRuntimeVersion": "3.3.6+5"}},
        )
        for value in malformed:
            with self.subTest(receipt=value), self.assertRaises(ValueError):
                validate_client_graphics(value, target)


class InfrastructureObservationTest(unittest.TestCase):
    def test_existing_passed_or_failed_xml_does_not_qualify_a_build(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            report = root / "TEST-historical.xml"
            for failures in (0, 1):
                data = (f'<testsuite tests="7" failures="{failures}" errors="0" skipped="0" '
                        'timestamp="2001-01-01T00:00:00"/>').encode()
                report.write_bytes(data)
                observed = observe_test_reports(root, root)
                self.assertEqual(7, observed["tests"])
                self.assertEqual(failures, observed["failures"])
                self.assertEqual("unqualified", observed["qualification"])
                self.assertIn("not bound", observed["scope"])
                self.assertEqual(hashlib.sha256(data).hexdigest(), observed["reports"][0]["sha256"])

    def test_missing_reports_are_observed_without_a_pass_claim(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            observed = observe_test_reports(root / "missing", root)
            self.assertEqual(0, observed["tests"])
            self.assertEqual([], observed["reports"])
            self.assertEqual("unqualified", observed["qualification"])


class NativeToolsTest(unittest.TestCase):
    def test_collection_rejects_mixed_platform_mapping_and_source_generations(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for relative in INPUT_FILES:
                path = root / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("fixture", encoding="utf-8")
            for relative in INPUT_TREES:
                (root / relative).mkdir(parents=True, exist_ok=True)
            self.enterContext(patch.dict(os.environ, write_set(root, set_fixture())))
            platform = target_identity(root, load_target(root))
            run = root / "run/native/fixture"
            evidence = run / "evidence"
            (evidence / "screenshots").mkdir(parents=True)
            (evidence / "screenshots/01-base-menu.png").write_bytes(framebuffer_png())
            (evidence / "events.jsonl").write_text("{}\n", encoding="utf-8")
            artifact = evidence / "candidate.jar"
            artifact.write_bytes(b"artifact identity fixture")
            record = describe(artifact)
            inputs = source_inputs(root)
            mapping = "MCP development JARs on Cleanroom userdev"
            plan = {"schema": 2, "runId": "fixture", "scenario": "base", "state": "exited",
                    "launcherExitCode": 0, "target": target_fixture(), "platform": platform,
                    "sourceInputs": inputs, "candidateArtifacts": [record],
                    "candidateArtifactSnapshots": [record], "testedArtifactMapping": mapping,
                    "installableArtifactRuntimeQualified": False}
            prelaunch = {"schema": 2, "runId": "fixture", "scenario": "base", "platform": platform,
                         "sourceInputs": inputs, "candidateArtifacts": [record],
                         "resolvedRuntime": [record], "testedArtifactMapping": mapping}
            receipt = {"schema": 2, "runId": "fixture", "scenario": "base", "platform": platform,
                       "status": "passed", "errors": [], "java": "26.0.2.1",
                       "javaRuntimeVersion": "26.0.2.1+1", "javaVendor": "Eclipse Adoptium",
                       "cleanroom": "0.7.14-alpha", "modularuiLoaded": False,
                       "lwjgl": "3.4.3", "observed": {"lwjglRuntimeVersion": "3.4.3+5"},
                       "checks": {name: {"passed": True} for name in collector.BASE_CHECKS},
                       "screenshots": ["screenshots/01-base-menu.png"],
                       "humanVisualAcceptance": False, "physicalInput": False, "fullPackQualified": False}

            def write_documents(p: dict, before: dict, after: dict) -> None:
                for path, value in ((run / "launch.json", p), (evidence / "prelaunch.json", before),
                                    (evidence / "receipt.json", after)):
                    path.write_text(json.dumps(value), encoding="utf-8")

            write_documents(plan, prelaunch, receipt)
            with patch.object(collector, "ROOT", root):
                self.assertEqual("passed", collector.validate(run)["status"])
                write_documents(plan, prelaunch, receipt | {"observed": {"lwjglRuntimeVersion": "3.4.3-snapshot"}})
                self.assertEqual("passed", collector.validate(run)["status"])
                cases = (
                    (plan | {"runId": "another-run"}, prelaunch, receipt),
                    (plan, prelaunch | {"platform": platform | {"sha256": "0" * 64}}, receipt),
                    (plan, prelaunch | {"testedArtifactMapping": "SRG installed"}, receipt),
                    (plan, prelaunch, receipt | {"schema": 1}),
                    (plan, prelaunch, receipt | {"javaRuntimeVersion": "25.0.3+9-LTS"}),
                    (plan, prelaunch, {key: value for key, value in receipt.items() if key != "lwjgl"}),
                    (plan, prelaunch, {key: value for key, value in receipt.items() if key != "observed"}),
                    (plan, prelaunch, receipt | {"lwjgl": "3.3.6"}),
                    (plan, prelaunch, receipt | {"observed": {"lwjglRuntimeVersion": "3.3.6+5"}}),
                )
                for index, documents in enumerate(cases):
                    write_documents(*documents)
                    with self.subTest(case=index), self.assertRaises(ValueError):
                        collector.validate(run)
                write_documents(plan, prelaunch, receipt)
                (root / "build.gradle").write_text("changed after preparation", encoding="utf-8")
                with self.assertRaises(ValueError):
                    collector.validate(run)

    def test_complete_framebuffer_png_and_corruption(self) -> None:
        png = framebuffer_png()
        self.assertEqual((1280, 720), screenshot_shape(png))
        for corrupt in (png[:-1], png[:33], png + b"trailing", png[:50] + bytes([png[50] ^ 1]) + png[51:]):
            with self.subTest(length=len(corrupt)), self.assertRaises(ValueError):
                screenshot_shape(corrupt)

    def test_compressed_image_must_match_declared_rows(self) -> None:
        header = struct.pack(">IIBBBBB", 1280, 720, 8, 2, 0, 0, 0)
        png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(b"short")) + chunk(b"IEND", b"")
        with self.assertRaises(ValueError):
            screenshot_shape(png)

    def test_source_inventory_detects_additions_edits_and_ignores_python_cache(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for relative in INPUT_FILES:
                target = root / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text("fixture", encoding="utf-8")
            for relative in INPUT_TREES:
                (root / relative).mkdir(parents=True, exist_ok=True)
            baseline = source_inputs(root)
            source = root / "src/main/java/Added.java"
            source.parent.mkdir(parents=True)
            source.write_text("class Added {}", encoding="utf-8")
            added = source_inputs(root)
            self.assertNotEqual(baseline, added)
            source.write_text("class Added { int change; }", encoding="utf-8")
            edited = source_inputs(root)
            self.assertNotEqual(added, edited)
            cache = root / "verification/native/__pycache__/ignored.pyc"
            cache.parent.mkdir(parents=True)
            cache.write_bytes(b"cache")
            self.assertEqual(edited, source_inputs(root))


if __name__ == "__main__":
    unittest.main()
