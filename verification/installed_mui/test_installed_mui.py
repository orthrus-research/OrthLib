"""Failure-boundary tests for A1's installed adapter evidence."""
from __future__ import annotations

from copy import deepcopy
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location("orthlib_installed_mui", Path(__file__).with_name("runtime.py"))
runtime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runtime)


class InstalledMuiTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.target = runtime.load_target(runtime.ROOT)

    def fixture(self, scenario="mui"):
        roles = ["orthlib", "probe"] + (["adapter", "modularui"] if scenario == "mui" else [])
        installed = [{"role": role, "path": str((self.root / (role + ".jar")).resolve())} for role in roles]
        platform = {"id": self.target["id"], "sha256": "a" * 64}
        plan = {"runId": "a1-example", "scenario": scenario, "platform": platform, "inputFingerprint": "b" * 64,
                "launcherPid": 42, "gameDirectory": str(self.root / "client"), "installedArtifacts": installed}
        code = {row["role"]: Path(row["path"]).as_uri() for row in installed}
        code.update({key: (self.root / (key + ".jar")).as_uri() for key in ("minecraftClient", "cleanroom", "lwjgl")})
        mods = {"orthlib": str(self.root / "orthlib.jar"), "orthlib_native_probe": str(self.root / "probe.jar")}
        if scenario == "mui":
            mods["modularui"] = str(self.root / "modularui.jar")
        checks = runtime.MUI_CHECKS if scenario == "mui" else runtime.BASE_CHECKS
        shots = runtime.MUI_SHOTS if scenario == "mui" else {"01-base-menu.png"}
        receipt = {"schema": 2, "runId": plan["runId"], "scenario": scenario, "platform": platform,
                   "inputFingerprint": plan["inputFingerprint"], "status": "passed", "errors": [],
                   "java": self.target["java"]["runtimeVersion"].split("+")[0],
                   "javaRuntimeVersion": self.target["java"]["runtimeVersion"], "javaVendor": self.target["java"]["vendor"],
                   "cleanroom": self.target["cleanroom"]["version"], "lwjgl": "3.4.3", "modularuiLoaded": scenario == "mui",
                   "observed": {"pid": 42, "workingDirectory": plan["gameDirectory"], "deobfuscatedEnvironment": False,
                                "codeSources": code, "modSources": mods, "lwjglRuntimeVersion": "3.4.3-snapshot"},
                   "checks": {name: {"passed": True} for name in checks},
                   "screenshots": ["screenshots/" + name for name in sorted(shots)],
                   "physicalInput": False, "humanVisualAcceptance": False, "fullPackQualified": False}
        return plan, receipt

    def test_both_complete_scenarios_are_admitted(self):
        for scenario in ("mui", "base"):
            with self.subTest(scenario=scenario):
                plan, receipt = self.fixture(scenario)
                runtime.validate_receipt(plan, receipt, self.target)

    def test_target_process_mapping_and_fingerprint_are_bound(self):
        plan, receipt = self.fixture()
        changes = [("schema", 1), ("runId", "another"), ("scenario", "base"), ("inputFingerprint", "c" * 64),
                   ("platform", {"id": "older", "sha256": "a" * 64}), ("status", "failed"), ("errors", ["failure"])]
        for key, value in changes:
            with self.subTest(key=key), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, receipt | {key: value}, self.target)
        for key, value in [("pid", 43), ("workingDirectory", str(self.root / "other")), ("deobfuscatedEnvironment", True)]:
            bad = deepcopy(receipt)
            bad["observed"][key] = value
            with self.subTest(observed=key), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, bad, self.target)

    def test_actual_class_sources_must_match_each_installed_artifact(self):
        plan, receipt = self.fixture()
        for role in ("orthlib", "probe", "adapter", "modularui"):
            bad = deepcopy(receipt)
            bad["observed"]["codeSources"][role] = (self.root / "other.jar").as_uri()
            with self.subTest(role=role), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, bad, self.target)

    def test_mod_container_sources_are_separate_from_adapter_code_source(self):
        plan, receipt = self.fixture()
        for modid in ("orthlib", "orthlib_native_probe", "modularui"):
            bad = deepcopy(receipt)
            bad["observed"]["modSources"].pop(modid)
            with self.subTest(modid=modid), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, bad, self.target)

    def test_mui_absence_is_not_inferred_from_an_absence_check_label(self):
        plan, receipt = self.fixture("base")
        for change in ("loaded", "source"):
            bad = deepcopy(receipt)
            if change == "loaded":
                bad["modularuiLoaded"] = True
            else:
                bad["observed"]["codeSources"]["adapter"] = (self.root / "adapter.jar").as_uri()
            with self.subTest(change=change), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, bad, self.target)

    def test_incomplete_failed_and_extra_assertions_are_rejected(self):
        plan, receipt = self.fixture()
        key = next(iter(receipt["checks"]))
        changes = [{}, receipt["checks"] | {"unexpected": {"passed": True}},
                   receipt["checks"] | {key: {"passed": False}}, receipt["checks"] | {key: True}]
        for checks in changes:
            with self.subTest(checks=checks), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, receipt | {"checks": checks}, self.target)

    def test_required_capture_inventory_is_exact(self):
        plan, receipt = self.fixture()
        changes = [[], receipt["screenshots"][:-1], receipt["screenshots"] + [receipt["screenshots"][0]],
                   receipt["screenshots"] + ["screenshots/unknown.png"]]
        for shots in changes:
            with self.subTest(shots=shots), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, receipt | {"screenshots": shots}, self.target)

    def test_runtime_versions_and_claim_boundaries_are_checked(self):
        plan, receipt = self.fixture()
        for key, value in [("java", "25.0.3"), ("javaVendor", "another"), ("cleanroom", "0.7.12-alpha"),
                           ("lwjgl", "3.4.2"), ("fullPackQualified", True), ("humanVisualAcceptance", True), ("physicalInput", True)]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, receipt | {key: value}, self.target)
        for raw in (None, "3.4.3", "3.4.2+4", "3.4.3-beta"):
            bad = deepcopy(receipt)
            bad["observed"]["lwjglRuntimeVersion"] = raw
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                runtime.validate_receipt(plan, bad, self.target)

    def class_log(self, plan, receipt):
        pairs = {"dev.orthlib.OrthLib": "orthlib", "dev.orthlib.verification.NativeProbeMod": "probe",
                 "net.minecraft.client.Minecraft": "minecraftClient", "net.minecraftforge.fml.common.Loader": "cleanroom",
                 "org.lwjgl.Version": "lwjgl"}
        if plan["scenario"] == "mui":
            pairs.update({"dev.orthlib.integration.mui.MuiPresentation": "adapter", "com.cleanroommc.modularui.api.IThemeApi": "modularui"})
        for key, uri in receipt["observed"]["codeSources"].items():
            runtime.source_path(uri).write_bytes(key.encode())
        plan["classpath"] = [{"path": str(self.root / (key + ".jar"))} for key in ("minecraftClient", "cleanroom", "lwjgl")]
        path = self.root / "class-load.log"
        lines = [f"[time][info][class,load] {name} source: jar:{receipt['observed']['codeSources'][key]}!/{name.replace('.', '/')}.class"
                 for name, key in pairs.items()]
        path.write_text("\n".join(lines) + "\n")
        return path

    def test_class_log_matches_all_actual_sources_and_absence(self):
        for scenario in ("base", "mui"):
            plan, receipt = self.fixture(scenario)
            path = self.class_log(plan, receipt)
            result = runtime.inspect_class_sources(path, plan, receipt)
            self.assertEqual(result["optionalClassesAbsent"], scenario == "base")

    def test_class_log_rejects_optional_class_in_base_and_foreign_sources(self):
        plan, receipt = self.fixture("base")
        path = self.class_log(plan, receipt)
        good = path.read_text()
        for name in ("com.cleanroommc.modularui.api.IThemeApi", "dev.orthlib.integration.mui.MuiPresentation", "dev.orthlib.verification.MuiClientProbe"):
            path.write_text(good + f"[info][class,load] {name} source: file:/other.jar\n")
            with self.subTest(name=name), self.assertRaises(ValueError):
                runtime.inspect_class_sources(path, plan, receipt)
        path.write_text(good.replace("dev.orthlib.OrthLib source: jar:", "dev.orthlib.Other source: jar:"))
        with self.assertRaises(ValueError):
            runtime.inspect_class_sources(path, plan, receipt)

    def test_candidate_admission_rejects_wrong_fork_and_mcp_probe(self):
        fake = self.root / "modularui-3.1.6.jar"
        fake.write_bytes(b"same name, wrong fork")
        with self.assertRaisesRegex(ValueError, "exact official"):
            runtime.inspect_artifact(fake, "modularui", self.target, "0.5.0-dev")
        mcp = self.root / "orthlib-native-probe-mcp.jar"
        mcp.write_bytes(b"not an archive")
        with self.assertRaisesRegex(ValueError, "SRG"):
            runtime.inspect_artifact(mcp, "probe", self.target, "0.5.0-dev")

    def test_probe_requires_nonpreview_java26_and_separate_remapped_bytes(self):
        path = self.root / "orthlib-0.5.0-dev-native-probe-srg.jar"
        for major, minor in ((69, 0), (70, 65535)):
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("dev/orthlib/verification/NativeProbeMod.class", b"\xca\xfe\xba\xbe" + minor.to_bytes(2, "big") + major.to_bytes(2, "big") + b"\0\1")
            with self.subTest(major=major, minor=minor), self.assertRaises(ValueError):
                runtime.inspect_artifact(path, "probe", self.target, "0.5.0-dev")
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("dev/orthlib/verification/NativeProbeMod.class", b"\xca\xfe\xba\xbe\0\0\0F\0\1")
        counterpart = path.with_name(path.stem.removesuffix("-srg") + ".jar")
        counterpart.write_bytes(path.read_bytes())
        with self.assertRaisesRegex(ValueError, "identical"):
            runtime.inspect_artifact(path, "probe", self.target, "0.5.0-dev")

    def test_source_drift_rejects_before_launching(self):
        target = self.target
        plan = {"schema": 1, "profile": "A1-installed", "runId": "test", "scenario": "base", "mapping": "SRG",
                "userdev": False, "bootstrap": runtime.BOOTSTRAP, "target": target,
                "platform": runtime.target_identity(runtime.ROOT, target), "sourceInputs": {"old.java": "a"}}
        with patch.object(runtime, "source_inputs", return_value={"new.java": "b"}), self.assertRaisesRegex(ValueError, "Source changed"):
            runtime.verify_plan(self.root / "test", plan, before_launch=True)

    def test_process_success_is_required_before_collection(self):
        with patch.object(runtime, "read", return_value={"state": "exited", "launcherExitCode": 1}), self.assertRaisesRegex(ValueError, "did not exit"):
            runtime.collect(type("Args", (), {"run_id": "not-launched"})())


if __name__ == "__main__":
    unittest.main()
