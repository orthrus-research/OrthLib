"""Failure-boundary tests; these do not start Java, Minecraft or Gradle."""
from __future__ import annotations

import argparse
import copy
import hashlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import runtime


class InstalledQualificationTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.run = Path(self.temporary.name).resolve()
        self.target = runtime.load_target(runtime.ROOT)
        self.plan = {
            "runId": "unit-run", "scenario": "client", "inputFingerprint": "1" * 64,
            "target": runtime.target_identity(runtime.ROOT, self.target),
            "bootstrap": "official-cleanroom-foundation-client", "launcherPid": 1234,
            "gameDirectory": str(self.run / "client"),
            "installedArtifacts": [{"role": role, "path": str(self.run / (role + ".jar"))}
                                   for role in ("orthlib", "probe")],
        }
        self.receipt = {
            "schema": 1, "runId": "unit-run", "scenario": "client", "inputFingerprint": "1" * 64,
            "targetId": self.target["id"], "platform": self.plan["target"], "status": "passed", "errors": [],
            "java": self.target["java"]["runtimeVersion"].split("+")[0],
            "javaRuntimeVersion": self.target["java"]["runtimeVersion"], "javaVendor": self.target["java"]["vendor"],
            "cleanroom": self.target["cleanroom"]["version"], "lwjgl": self.target["lwjgl"]["version"],
            "declarations": {"mapping": "SRG", "bootstrap": self.plan["bootstrap"]},
            "observed": {"pid": 1234, "workingDirectory": self.plan["gameDirectory"],
                         "lwjglRuntimeVersion": self.target["lwjgl"]["version"] + "+4",
                         "deobfuscatedEnvironment": False,
                         "codeSources": {row["role"]: row["path"] for row in self.plan["installedArtifacts"]},
                         "modSources": {row["role"]: row["path"] for row in self.plan["installedArtifacts"]}},
            "checks": {key: {"passed": True} for key in runtime.COMMON_CHECKS | runtime.CLIENT_CHECKS},
            "screenshots": ["screenshots/main-menu.png"], "fullPackQualified": False, "humanVisualAcceptance": False,
        }

    def validate(self):
        runtime.validate_receipt(self.plan, self.receipt, self.target)

    def test_complete_client_receipt_admitted(self):
        self.validate()

    def test_unregistered_extension_cannot_pass_platform_profile(self):
        self.receipt["observed"]["extensions"] = ["program"]
        with self.assertRaisesRegex(ValueError, "extensions"):
            self.validate()

    def test_capability_requires_complete_checks_and_capture_inventory(self):
        profile = {"schema": 1, "name": "program", "enabled": True, "extensions": ["program"],
                   "artifactClassifier": "program-probe", "checks": ["program_ownership"],
                   "screenshots": ["screenshots/program.png", "screenshots/main-menu.png"]}
        self.plan["profile"] = "program"
        self.receipt["observed"]["extensions"] = ["program"]
        with patch.object(runtime, "read", return_value=profile):
            with self.assertRaisesRegex(ValueError, "assertion"):
                self.validate()
            self.receipt["checks"]["program_ownership"] = {"passed": True}
            with self.assertRaisesRegex(ValueError, "screenshot"):
                self.validate()
            self.receipt["screenshots"].append("screenshots/program.png")
            self.validate()
            self.receipt["screenshots"].append("screenshots/program.png")
            with self.assertRaisesRegex(ValueError, "screenshot"):
                self.validate()

    def test_disabled_or_empty_capability_profile_cannot_qualify(self):
        profile = {"schema": 1, "name": "program", "enabled": False, "extensions": ["program"],
                   "artifactClassifier": "program-probe", "checks": [], "screenshots": ["screenshots/main-menu.png"]}
        with patch.object(runtime, "read", return_value=profile):
            with self.assertRaisesRegex(ValueError, "not ready"):
                runtime.capability_profile("program")
            profile["enabled"] = True
            with self.assertRaisesRegex(ValueError, "Incomplete"):
                runtime.capability_profile("program")

    def test_complete_server_receipt_has_no_client_claim(self):
        self.plan["scenario"] = self.receipt["scenario"] = "server"
        self.receipt["lwjgl"] = None
        self.receipt["screenshots"] = []
        self.receipt["checks"] = {key: {"passed": True} for key in runtime.COMMON_CHECKS | runtime.SERVER_CHECKS}
        self.validate()
        self.receipt["lwjgl"] = self.target["lwjgl"]["version"]
        with self.assertRaises(ValueError):
            self.validate()

    def test_receipt_cannot_change_target_process_or_mapping(self):
        valid = copy.deepcopy(self.receipt)
        mutations = [
            ("platform", {"id": self.target["id"], "sha256": "0" * 64}),
            ("inputFingerprint", "2" * 64), ("javaRuntimeVersion", "26.0.1+1"),
            ("lwjgl", "3.4.2"), ("screenshots", []), ("fullPackQualified", True),
        ]
        for key, value in mutations:
            with self.subTest(key=key):
                self.receipt = {**copy.deepcopy(valid), key: value}
                with self.assertRaises(ValueError):
                    self.validate()
        for key, value in (("pid", 999), ("workingDirectory", str(self.run / "foreign")), ("deobfuscatedEnvironment", True)):
            with self.subTest(observed=key):
                self.receipt = copy.deepcopy(valid)
                self.receipt["observed"][key] = value
                with self.assertRaises(ValueError):
                    self.validate()

    def test_client_requires_actual_lwjgl_version_with_supported_build_suffix(self):
        for value in (None, self.target["lwjgl"]["version"], "3.4.2+4", "3.4.3+4-snapshot"):
            with self.subTest(raw=value):
                self.receipt["observed"]["lwjglRuntimeVersion"] = value
                with self.assertRaises(ValueError):
                    self.validate()
        self.receipt["observed"]["lwjglRuntimeVersion"] = self.target["lwjgl"]["version"] + "-snapshot"
        self.validate()

    def test_assertions_cannot_be_missing_failed_extra_or_nonobjects(self):
        valid = copy.deepcopy(self.receipt["checks"])
        for mode in ("missing", "failed", "extra", "malformed"):
            with self.subTest(mode=mode):
                self.receipt["checks"] = copy.deepcopy(valid)
                checks = self.receipt["checks"]
                if mode == "missing":
                    del checks["gl_context_current"]
                elif mode == "failed":
                    checks["gl_context_current"]["passed"] = False
                elif mode == "extra":
                    checks["unexpected"] = {"passed": True}
                else:
                    checks["gl_context_current"] = True
                with self.assertRaises(ValueError):
                    self.validate()

    def test_actual_mod_and_code_sources_must_both_match_installed_bytes(self):
        for inventory in ("codeSources", "modSources"):
            with self.subTest(inventory=inventory):
                prior = self.receipt["observed"][inventory]["orthlib"]
                self.receipt["observed"][inventory]["orthlib"] = str(self.run / "other.jar")
                with self.assertRaises(ValueError):
                    self.validate()
                self.receipt["observed"][inventory]["orthlib"] = prior

    def test_foundation_jar_code_sources_resolve_to_the_actual_local_artifact(self):
        path = self.run / "path with spaces" / "orthlib.jar"
        self.assertEqual(path, runtime.source_path("jar:" + path.as_uri() + "!/dev/orthlib/OrthLib.class"))
        self.assertEqual(path, runtime.source_path(path.as_uri()))
        self.assertEqual(path, runtime.source_path(str(path)))
        for record in self.plan["installedArtifacts"]:
            self.receipt["observed"]["codeSources"][record["role"]] = "jar:" + Path(record["path"]).as_uri() + "!/dev/orthlib/Fixture.class"
        self.validate()

    def test_archive_code_sources_reject_remote_nested_or_ambiguous_entries(self):
        archive = (self.run / "orthlib.jar").as_uri()
        for value in ("jar:https://example.invalid/a.jar!/A.class", "jar:jar:" + archive + "!/a.jar!/A.class",
                      "jar:" + archive + "!/a.jar!/A.class", "jar:" + archive + "!/", "jar:" + archive + "!/../A.class",
                      "jar:" + archive + "!/%2e%2e/A.class", "jar:" + archive + "!/a%21/A.class",
                      "https://example.invalid/A.class", archive + "?query", "file://remote/share/a.jar", "unavailable"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                runtime.source_path(value)

    def test_relative_path_and_argument_escapes_rejected(self):
        for value in ("../x", "a/../x", "/absolute", "C:/absolute", "a\\b", "a//b", "a/./b", ""):  # scrub: allow (example paths)
            with self.subTest(value=value), self.assertRaises(ValueError):
                runtime.safe_relative(value)
        for value in ("hello\n-cp", "hello\r-cp", "hello\0"):
            with self.assertRaises(ValueError):
                runtime.quote_argument(value)
        self.assertEqual(Path("screenshots/main-menu.png"), runtime.safe_relative("screenshots/main-menu.png"))

    def test_official_native_metadata_can_omit_artifact_path(self):
        metadata = {"libraries": [{"name": "org.lwjgl:lwjgl:3.4.3", "downloads": {"classifiers": {
            "natives-windows": {"sha1": "a" * 40, "size": 42}}}}], "downloads": {"client": {"sha1": "b" * 40, "size": 52}}}
        entries = runtime.official_artifacts(metadata)
        self.assertEqual("a" * 40, entries["org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3-natives-windows.jar"]["sha1"])

    def test_input_record_rejects_mutated_bytes(self):
        source = self.run / "input.jar"
        source.write_bytes(b"original")
        record = runtime.describe(source)
        source.write_bytes(b"mutated!")
        with self.assertRaises(ValueError):
            runtime.verify_record(record)

    def test_download_retries_interrupted_transfer_and_preserves_partial_bytes(self):
        class Interrupted(io.BytesIO):
            def read(self, size=-1):
                if self.tell():
                    raise ConnectionResetError("fixture reset")
                return super().read(2)
        content = b"complete"
        destination = self.run / "asset"
        with patch.object(runtime.urllib.request, "urlopen", side_effect=[Interrupted(content), io.BytesIO(content)]) as fetch, \
             patch.object(runtime.time, "sleep"):
            record = runtime.download("https://resources.download.minecraft.net/fixture", destination,
                                      hashlib.sha1(content).hexdigest(), len(content))
        self.assertEqual(2, fetch.call_count)
        self.assertEqual(hashlib.sha256(content).hexdigest(), record["sha256"])
        self.assertEqual([b"co"], [path.read_bytes() for path in self.run.glob("*.download")])

    def test_download_hash_mismatch_is_not_retried(self):
        with patch.object(runtime.urllib.request, "urlopen", return_value=io.BytesIO(b"wrong")) as fetch:
            with self.assertRaisesRegex(ValueError, "identity"):
                runtime.download("https://resources.download.minecraft.net/fixture", self.run / "asset", "a" * 40, 5)
        self.assertEqual(1, fetch.call_count)

    def test_installable_candidate_rejects_mcp_preview_and_probe_leak(self):
        path = self.run / "orthlib.jar"
        code = bytes.fromhex("cafebabe000000460001")
        for name, content in (("dev/orthlib/OrthLib.class", code[:4] + b"\xff\xff" + code[6:]),
                              ("dev/orthlib/verification/Probe.class", code)):
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("dev/orthlib/OrthLib.class", content if name.endswith("OrthLib.class") else code)
                if not name.endswith("OrthLib.class"):
                    archive.writestr(name, content)
            with self.assertRaises(ValueError):
                runtime.inspect_candidate(path, "orthlib", self.target)
        with self.assertRaises(ValueError):
            runtime.inspect_candidate(self.run / "orthlib-mcp.jar", "orthlib", self.target)

    def test_classload_log_proves_entrypoints_and_server_client_isolation(self):
        log = self.run / "classes.log"
        baseline = "".join("[time][info][class,load] " + name + " source: input.jar\n" for name in (
            "dev.orthlib.OrthLib", "dev.orthlib.verification.platform.PlatformProbeMod"))
        log.write_text(baseline, encoding="utf-8")
        self.assertTrue(runtime.inspect_class_loads(log, "server")["serverClientIsolation"])
        log.write_text(baseline + "[time][info][class,load] dev.orthlib.client.presentation.MinecraftImages source: input.jar\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            runtime.inspect_class_loads(log, "server")
        log.write_text("[time][info][class,load] java.lang.String source: shared objects file\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            runtime.inspect_class_loads(log, "client")

    def test_server_cannot_launch_without_explicit_authorization(self):
        plan = {"state": "prepared", "scenario": "server", "eulaAuthorized": False}
        with patch.object(runtime, "run_path", return_value=self.run), patch.object(runtime, "read", return_value=plan), \
             patch.object(runtime, "verify_plan"), patch.object(runtime.subprocess, "Popen") as spawn:
            with self.assertRaisesRegex(ValueError, "EULA"):
                runtime.launch(argparse.Namespace(run_id="unit-run"))
            spawn.assert_not_called()

    def test_native_log_requires_actual_matching_lwjgl_dlls(self):
        paths = [self.run / name for name in ("lwjgl.dll", "lwjgl_opengl.dll")]
        for library in paths:
            library.write_bytes(library.name.encode())
        plan = {"scenario": "client", "runtimeInputs": [runtime.describe(path) for path in paths]}
        log = self.run / "native-libraries.log"
        log.write_text("".join("[time][info][library] Loaded library " + str(path) + ", handle 0x1234\n" for path in paths), encoding="utf-8")
        result = runtime.inspect_native_loads(log, plan)
        self.assertEqual(2, result["lwjglNativeCount"])
        self.assertEqual(2, len(result["loadedLibraries"]))
        paths[1].write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "differs"):
            runtime.inspect_native_loads(log, plan)
        log.write_text("[time][info][library] Loaded library lwjgl.dll, handle 0x1234\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "identity"):
            runtime.inspect_native_loads(log, plan)

    def test_server_native_log_retains_unresolved_names_without_client_claim(self):
        log = self.run / "native-libraries.log"
        log.write_text("[time][info][library] Loaded library java.dll, handle 0x1234\n", encoding="utf-8")
        result = runtime.inspect_native_loads(log, {"scenario": "server", "runtimeInputs": []})
        self.assertEqual(["java.dll"], result["unresolvedNames"])
        self.assertEqual(0, result["lwjglNativeCount"])

    def test_collector_requires_actual_successful_process_exit(self):
        for plan in ({"state": "started"}, {"state": "timed_out"}, {"state": "exited", "launcherExitCode": 1}):
            with self.subTest(plan=plan), patch.object(runtime, "run_path", return_value=self.run), \
                 patch.object(runtime, "read", return_value=plan):
                with self.assertRaises(ValueError):
                    runtime.collect(argparse.Namespace(run_id="unit-run"))

    def test_runtime_log_rejects_unhandled_errors_even_after_passing_probe(self):
        log = self.run / "process.log"
        for marker in ("java.lang.LinkageError: loader constraint violation", "java.lang.NoSuchMethodError: missing",
                       'Exception in thread "main" java.lang.IllegalStateException: failure',
                       "[13:00:00] [Server thread/FATAL] [FML]: Failure"):
            with self.subTest(marker=marker):
                log.write_text("probe passed\n" + marker + "\n", encoding="utf-8")
                with self.assertRaises(ValueError):
                    runtime.inspect_runtime_log(log)
        log.write_text("[Server thread/INFO] Probe passed; stopped normally\n", encoding="utf-8")
        self.assertEqual(0, runtime.inspect_runtime_log(log)["fatalFailureMarkers"])


if __name__ == "__main__":
    unittest.main()
