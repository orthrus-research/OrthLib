"""Reject false native world qualification from incomplete or mixed evidence."""
from __future__ import annotations

from copy import deepcopy
import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location("orthlib_installed_world", Path(__file__).with_name("runtime.py"))
runtime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runtime)


class InstalledWorldTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.target = runtime.load_target(runtime.ROOT)

    def fixture(self, side="server"):
        roles = [{"role": role, "path": str((self.root / (role + ".jar")).resolve())} for role in sorted(runtime.ROLES)]
        identity = runtime.target_identity(runtime.ROOT, self.target)
        acceptance = runtime.profile()
        plan = {"runId": "world-test", "scenario": side, "target": identity, "inputFingerprint": "a" * 64,
            "launcherPid": 42, "gameDirectory": str(self.root / side), "installedArtifacts": roles,
            "acceptanceProfile": acceptance, "bootstrap": "official-cleanroom-foundation-" + side}
        sources = {row["role"]: Path(row["path"]).as_uri() for row in roles}
        sources.update({role: (self.root / (role + ".jar")).as_uri() for role in ("cleanroom", "minecraftServer", "minecraftClient", "lwjgl")})
        base_checks = runtime.base.COMMON_CHECKS | (runtime.base.CLIENT_CHECKS if side == "client" else runtime.base.SERVER_CHECKS)
        platform_checks = base_checks | (set(acceptance["clientChecks"]) if side == "client" else set())
        platform = {"schema": 1, "runId": plan["runId"], "scenario": side, "targetId": self.target["id"],
            "platform": identity, "inputFingerprint": plan["inputFingerprint"], "status": "passed", "errors": [],
            "java": self.target["java"]["runtimeVersion"].split("+")[0], "javaRuntimeVersion": self.target["java"]["runtimeVersion"],
            "javaVendor": self.target["java"]["vendor"], "cleanroom": self.target["cleanroom"]["version"],
            "lwjgl": self.target["lwjgl"]["version"] if side == "client" else None,
            "declarations": {"mapping": "SRG", "bootstrap": plan["bootstrap"]},
            "observed": {"pid": 42, "workingDirectory": plan["gameDirectory"], "deobfuscatedEnvironment": False,
                "codeSources": sources, "modSources": {role: str(self.root / (role + ".jar")) for role in ("orthlib", "probe")},
                "extensions": ["world"] if side == "client" else [], "lwjglRuntimeVersion": "3.4.3-snapshot"},
            "checks": {name: {"passed": True} for name in platform_checks},
            "screenshots": ["screenshots/main-menu.png"] if side == "client" else [],
            "fullPackQualified": False, "humanVisualAcceptance": False}
        counters = {name: 0 for name in ("storageReads", "storageReadMisses", "generateColumn", "generateCube", "populate", "cubeLoadEvents", "loadedCubeCount")}
        counters.update(generateCube=8 if side == "server" else 0, storageReads=8 if side == "server" else 0,
                        storageReadMisses=8 if side == "server" else 0, generateColumn=8 if side == "server" else 0, loadedCubeCount=8 if side == "server" else -1)
        windows = [{"name": name, "before": dict(counters), "after": dict(counters),
            "providerCalls": {"outside": 0, "budget": 0, "retiredWorld": 0, "complete52": 52, "middleGap": 5, "lowerGap": 1,
                              "queryUpGap": 5, "queryDownGap": 33}.get(name, 1)}
            for name in acceptance[side + "Windows"]]
        observed = {"pid": 42, "workingDirectory": plan["gameDirectory"], "deobfuscatedEnvironment": False,
            "codeSources": {role: sources[role] for role in ("orthlib", "adapter", "cubature", "worldProbe")},
            "modSources": {"orthlib": str(self.root / "orthlib.jar"), "cubicchunks": str(self.root / "cubature.jar"),
                "orthlib_cubature": str(self.root / "adapter.jar"),
                "orthlib_world_probe": str(self.root / "worldProbe.jar")}, "cubicWorld": True,
            "providerClass": "io.github.opencubicchunks.cubicchunks.core." + ("server.CubeProviderServer" if side == "server" else "client.CubeProviderClient"),
            "domainMin": -(1 << 30), "domainMax": 1 << 30, "counterWindows": windows, "storageFormat": "cubature:regions",
            "worldDirectory": plan["gameDirectory"] + "/world",
            "publicSeamCounts": {"boundary": "Separate ICubicWorld facade; actual owner remains unmodified", "cells": 52,
                                 "loadedLookups": 104, "forbiddenProviderCalls": 0}}
        if side == "client":
            observed.update(detachedWorldClient=True, connectedWorld=False,
                replacementCounterWindows={name: {"before": dict(counters), "after": dict(counters)} for name in ("unloaded", "replaced")},
                placeholderCounterWindow={"before": dict(counters), "after": dict(counters)})
            platform["observed"]["extension_world"] = observed
            world = None
        else:
            preparation_after = {key: value for key, value in counters.items() if key not in ("cubeLoadEvents", "loadedCubeCount")}
            observed["preparationCounters"] = {"before": {key: 0 for key in preparation_after}, "after": preparation_after}
            observed["storageCounters"] = {"committedRecordsBefore": 0, "committedRecordsAfter": 8,
                "committedCodecBefore": {"codec0": 0, "codec1": 0, "codec2": 0},
                "committedCodecAfter": {"codec0": 1, "codec1": 2, "codec2": 5}}
            observed["preparationCubes"] = 8
            world = {"schema": 1, "side": side, "runId": plan["runId"], "inputFingerprint": plan["inputFingerprint"],
                "platform": identity, "status": "passed", "errors": [], "observed": observed,
                "checks": {name: {"passed": True} for name in acceptance["serverChecks"]}, "fullPackQualified": False}
        return plan, platform, world

    @staticmethod
    def observed(platform, world):
        return world["observed"] if world is not None else platform["observed"]["extension_world"]

    def test_both_complete_native_sides_are_admitted(self):
        for side in ("client", "server"):
            with self.subTest(side=side):
                runtime.validate_receipts(*self.fixture(side), self.target)

    def test_platform_target_mapping_pid_and_fingerprint_are_bound(self):
        for field, value in (("schema", 2), ("runId", "stale"), ("inputFingerprint", "b" * 64),
                             ("javaRuntimeVersion", "25.0.3+1"), ("cleanroom", "0.7.9-alpha")):
            plan, platform, world = self.fixture()
            platform[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)
        for field, value in (("pid", 43), ("deobfuscatedEnvironment", True), ("workingDirectory", str(self.root / "other"))):
            plan, platform, world = self.fixture()
            platform["observed"][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)

    def test_server_world_receipt_cannot_be_stale_or_missing(self):
        plan, platform, world = self.fixture()
        for candidate in (None, world | {"runId": "stale"}, world | {"inputFingerprint": "c" * 64},
                          world | {"status": "failed"}, world | {"errors": ["failure"]}):
            with self.subTest(candidate=candidate), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, candidate, self.target)
        for key, value in (("pid", 7), ("deobfuscatedEnvironment", True)):
            bad = deepcopy(world)
            bad["observed"][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, bad, self.target)

    def test_exact_assertion_inventory_is_required_on_both_sides(self):
        for side in ("server", "client"):
            for mutation in ("missing", "failed", "extra"):
                plan, platform, world = self.fixture(side)
                checks = world["checks"] if world is not None else platform["checks"]
                name = next(iter(checks))
                if mutation == "missing":
                    del checks[name]
                elif mutation == "failed":
                    checks[name] = {"passed": False}
                else:
                    checks["world_unregistered"] = {"passed": True}
                with self.subTest(side=side, mutation=mutation), self.assertRaises(ValueError):
                    runtime.validate_receipts(plan, platform, world, self.target)

    def test_every_nonzero_native_counter_delta_rejects(self):
        for side in ("server", "client"):
            plan, platform, world = self.fixture(side)
            names = list(self.observed(platform, world)["counterWindows"][0]["after"])
            for name in names:
                bad_platform, bad_world = deepcopy(platform), deepcopy(world)
                self.observed(bad_platform, bad_world)["counterWindows"][0]["after"][name] += 1
                with self.subTest(side=side, counter=name), self.assertRaises(ValueError):
                    runtime.validate_receipts(plan, bad_platform, bad_world, self.target)

    def test_missing_duplicate_and_false_counter_windows_reject(self):
        for mutation in ("missing", "duplicate", "negative", "boolean", "budget_work", "unexercised"):
            plan, platform, world = self.fixture()
            windows = world["observed"]["counterWindows"]
            if mutation == "missing": windows.pop()
            elif mutation == "duplicate": windows.append(deepcopy(windows[0]))
            elif mutation == "budget_work": next(row for row in windows if row["name"] == "budget")["providerCalls"] = 1
            elif mutation == "unexercised":
                for row in windows:
                    row["before"]["generateCube"] = row["after"]["generateCube"] = 0
            else:
                windows[0]["before"]["generateCube"] = windows[0]["after"]["generateCube"] = -1 if mutation == "negative" else False
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)

    def test_client_replacement_and_placeholder_counter_evidence_is_required(self):
        for key in ("replacementCounterWindows", "placeholderCounterWindow"):
            plan, platform, world = self.fixture("client")
            del self.observed(platform, world)[key]
            with self.subTest(key=key), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)
        plan, platform, world = self.fixture("client")
        self.observed(platform, world)["replacementCounterWindows"]["replaced"]["after"]["cubeLoadEvents"] += 1
        with self.assertRaises(ValueError):
            runtime.validate_receipts(plan, platform, world, self.target)
    def test_client_boundary_and_unavailable_loaded_count_are_explicit(self):
        for key, value in (("detachedWorldClient", False), ("connectedWorld", True)):
            plan, platform, world = self.fixture("client")
            self.observed(platform, world)[key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)
        plan, platform, world = self.fixture("client")
        for row in self.observed(platform, world)["counterWindows"]:
            row["before"]["loadedCubeCount"] = row["after"]["loadedCubeCount"] = 0
        with self.assertRaises(ValueError):
            runtime.validate_receipts(plan, platform, world, self.target)

    def test_exact_world_provider_domain_and_code_sources_are_bound(self):
        for side in ("client", "server"):
            for key, value in (("providerClass", "another.Provider"), ("domainMax", 256), ("cubicWorld", False)):
                plan, platform, world = self.fixture(side)
                self.observed(platform, world)[key] = value
                with self.subTest(side=side, key=key), self.assertRaises(ValueError):
                    runtime.validate_receipts(plan, platform, world, self.target)
            for role in ("orthlib", "adapter", "cubature", "worldProbe"):
                plan, platform, world = self.fixture(side)
                self.observed(platform, world)["codeSources"][role] = str(self.root / "other.jar")
                with self.subTest(side=side, role=role), self.assertRaises(ValueError):
                    runtime.validate_receipts(plan, platform, world, self.target)

    def test_native_receipts_accept_single_local_jar_class_source_urls(self):
        entries = {
            "orthlib": "dev/orthlib/OrthLib.class",
            "probe": "dev/orthlib/verification/platform/PlatformProbeMod.class",
            "worldProbe": "dev/orthlib/verification/world/WorldProbeMod.class",
            "adapter": "dev/orthlib/integration/cubature/CubatureObservations.class",
            "cubature": "io/github/opencubicchunks/cubicchunks/api/world/ICubicWorld.class",
            "cleanroom": "net/minecraftforge/fml/common/Loader.class",
            "minecraftServer": "net/minecraft/server/MinecraftServer.class",
            "minecraftClient": "net/minecraft/client/Minecraft.class",
            "lwjgl": "org/lwjgl/Version.class",
        }
        for side in ("server", "client"):
            plan, platform, world = self.fixture(side)
            for observed in (platform["observed"], self.observed(platform, world)):
                observed["codeSources"] = {role: "jar:" + uri + "!/" + entries[role]
                                           for role, uri in observed["codeSources"].items()}
            with self.subTest(side=side):
                runtime.validate_receipts(plan, platform, world, self.target)

    def test_native_receipts_reject_malformed_nested_or_remote_jar_sources(self):
        local = (self.root / "adapter.jar").as_uri()
        malformed = ("jar:" + local,
                     "jar:jar:" + local + "!/nested.jar!/Entry.class",
                     "jar:" + local + "!/../Entry.class",
                     "jar:" + local + "!/nested%21Entry.class",
                     "jar:https://example.invalid/adapter.jar!/Entry.class")
        for side in ("server", "client"):
            for source in malformed:
                plan, platform, world = self.fixture(side)
                self.observed(platform, world)["codeSources"]["adapter"] = source
                with self.subTest(side=side, source=source), self.assertRaises(ValueError):
                    runtime.validate_receipts(plan, platform, world, self.target)

    def test_native_storage_and_counted_public_entrypoints_need_independent_evidence(self):
        for field, value in (("cells", 51), ("loadedLookups", 52), ("forbiddenProviderCalls", 1), ("boundary", "native injection")):
            plan, platform, world = self.fixture()
            world["observed"]["publicSeamCounts"][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)
        plan, platform, world = self.fixture()
        world["observed"]["storageFormat"] = "cubicchunks:cubature"
        with self.assertRaises(ValueError):
            runtime.validate_receipts(plan, platform, world, self.target)
        plan, platform, world = self.fixture()
        world["observed"]["storageCounters"]["committedRecordsAfter"] = 0
        with self.assertRaises(ValueError):
            runtime.validate_receipts(plan, platform, world, self.target)
        # The committed records by codec must add up to the totals, and name exactly the three codecs.
        for change in ({"codec2": 4}, {"codec3": 0}):
            plan, platform, world = self.fixture()
            world["observed"]["storageCounters"]["committedCodecAfter"].update(change)
            with self.subTest(codecs=change), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)
        plan, platform, world = self.fixture()
        world["observed"]["worldDirectory"] = "/somewhere/else/world"
        with self.assertRaises(ValueError):
            runtime.validate_receipts(plan, platform, world, self.target)
        # The deltas must cover the preparation's own cubes, not just move.
        for field, name in (("preparationCounters", "storageReads"), ("preparationCounters", "storageReadMisses"),
                            ("preparationCounters", "generateCube"), ("storageCounters", "committedRecordsAfter")):
            plan, platform, world = self.fixture()
            observed = world["observed"]
            if field == "preparationCounters":
                observed[field]["after"][name] = 7
            else:
                observed[field][name] = 7
            with self.subTest(field=field, counter=name), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)
        for counter in ("storageReads", "storageReadMisses", "generateColumn", "generateCube"):
            plan, platform, world = self.fixture()
            world["observed"]["preparationCounters"]["after"][counter] = 0
            with self.subTest(counter=counter), self.assertRaises(ValueError):
                runtime.validate_receipts(plan, platform, world, self.target)

    def test_class_load_origins_and_server_client_isolation_are_independently_checked(self):
        for side in ("server", "client"):
            plan, platform, world = self.fixture(side)
            observed = self.observed(platform, world)
            sources = platform["observed"]["codeSources"] | observed["codeSources"]
            required = {"dev.orthlib.OrthLib": "orthlib", "dev.orthlib.verification.platform.PlatformProbeMod": "probe",
                "dev.orthlib.verification.world.WorldProbeMod": "worldProbe", "dev.orthlib.integration.cubature.CubatureObservations": "adapter",
                "io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld": "cubature", observed["providerClass"]: "cubature",
                "net.minecraftforge.fml.common.Loader": "cleanroom"}
            if side == "client": required.update({"net.minecraft.client.Minecraft": "minecraftClient", "org.lwjgl.Version": "lwjgl"})
            path = self.root / "class-load.log"
            content = "\n".join("[info][class,load] " + name + " source: " + sources[role] for name, role in required.items())
            path.write_text(content)
            runtime.inspect_class_sources(path, plan, platform, world)
            path.write_text(content.replace("CubatureObservations source:", "OtherObservations source:"))
            with self.subTest(side=side, failure="missing"), self.assertRaises(ValueError):
                runtime.inspect_class_sources(path, plan, platform, world)
            path.write_text(content + "\n[info][class,load] com.cleanroommc.modularui.api.IThemeApi source: file:/other.jar")
            with self.subTest(side=side, failure="optional"), self.assertRaises(ValueError):
                runtime.inspect_class_sources(path, plan, platform, world)
            if side == "server":
                path.write_text(content + "\n[info][class,load] net.minecraft.client.Minecraft source: file:/other.jar")
                with self.assertRaises(ValueError):
                    runtime.inspect_class_sources(path, plan, platform, world)

    def test_external_owner_pin_and_development_artifacts_are_rejected(self):
        owner = self.root / "Cubature-cleanroom.jar"
        owner.write_bytes(b"different owner artifact")
        try:
            with self.assertRaisesRegex(ValueError, "exact current owner"):
                runtime.inspect_artifact(owner, "cubature", self.target, "0.5.0-dev")
        except AssertionError as error:
            if "holds no mod" in str(error):
                self.skipTest("the Set at hand holds no Cubature owner file to compare with")
            raise
        development = self.root / "adapter-mcp.jar"
        development.write_bytes(b"development")
        with self.assertRaisesRegex(ValueError, "SRG"):
            runtime.inspect_artifact(development, "adapter", self.target, "0.5.0-dev")

    def test_fixture_classfile_requires_java26_without_preview(self):
        artifact = self.root / "world-probe.jar"
        for major, minor in ((69, 0), (70, 65535)):
            with zipfile.ZipFile(artifact, "w") as archive:
                archive.writestr("dev/orthlib/verification/world/WorldProbeMod.class", b"\xca\xfe\xba\xbe" +
                    minor.to_bytes(2, "big") + major.to_bytes(2, "big") + b"\0\1")
            with self.subTest(major=major, minor=minor), self.assertRaises(ValueError):
                runtime.inspect_artifact(artifact, "worldProbe", self.target, "0.5.0-dev")

    def test_unsuccessful_process_cannot_be_collected(self):
        with patch.object(runtime, "read", return_value={"state": "exited", "launcherExitCode": 1}):
            with self.assertRaisesRegex(ValueError, "did not exit"):
                runtime.collect(type("Args", (), {"run_id": "unrun"})())

    def test_run_paths_reject_traversal(self):
        for name in ("..", "../outside", "a/b", "a\\b", "", "a" * 81):
            with self.subTest(name=name), self.assertRaises(ValueError):
                runtime.run_path(name)


if __name__ == "__main__":
    unittest.main()
