"""The world-probe driver's own steps, without a game: python -m unittest discover -s verification/installed_world"""
from __future__ import annotations

import hashlib
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import json  # noqa: E402
from unittest.mock import patch  # noqa: E402

import test_installed_world  # noqa: E402
import wb_session  # noqa: E402


class DriverSteps(unittest.TestCase):
    def setUp(self):
        # Under the checkout's ignored build folder, not the system's temporary one.
        scratch = Path(__file__).resolve().parents[2] / "build/test-wb-session"
        scratch.mkdir(parents=True, exist_ok=True)
        self.folder = Path(tempfile.mkdtemp(dir=scratch))
        self.addCleanup(shutil.rmtree, self.folder, ignore_errors=True)

    def test_expand_fills_roots_and_refuses_unknown(self):
        argv = wb_session.expand(["{jdk:26}/bin/java", "@{instance}/server/args.txt"],
                                 {"jdk:26": "/j/", "instance": Path("/r")})
        self.assertEqual(argv, ["/j/bin/java", "@/r/server/args.txt"])
        with self.assertRaises(wb_session.DriverError):
            wb_session.expand(["{cache}/x"], {})

    def test_copy_server_leaves_world_and_logs(self):
        source = self.folder / "instance/server"
        for name in ("mods/a.jar", "libraries/l.jar", "config/c.cfg", "logs/latest.log", "level/region/r.bin",
                     "eula.txt"):
            (source / name).parent.mkdir(parents=True, exist_ok=True)
            (source / name).write_text(name)
        (source / "server.properties").write_text("level-name=level\n")
        target = self.folder / "run/server"
        wb_session.copy_server(source, target)
        self.assertTrue((target / "mods/a.jar").is_file())
        self.assertTrue((target / "config/c.cfg").is_file())
        self.assertFalse((target / "logs").exists())
        self.assertFalse((target / "level").exists())
        with self.assertRaises(wb_session.DriverError):
            wb_session.copy_server(source, target)

    def test_fixture_properties_select_the_probe_world(self):
        text = wb_session.fixture_properties(51234)
        self.assertIn("level-type=orthlib_world\n", text)
        self.assertIn("server-port=51234\n", text)
        self.assertIn("allow-nether=false\n", text)

    def test_owner_cubature_prefers_the_hold(self):
        line = {"projects": {"cubature": {"commit": "c1", "artifacts": {"mod": {"sha256": "a" * 64}}}}}
        self.assertEqual(wb_session.owner_cubature(line)["source"], "line cubature")
        held = line | {"holds": {"cubature:mod@orthlib": {"commit": "c0", "artifacts": {"mod": {"sha256": "b" * 64}}}}}
        self.assertEqual(wb_session.owner_cubature(held)["sha256"], "b" * 64)

    def test_placed_mods_requires_each_role_and_nothing_else(self):
        mods = self.folder / "server/mods"
        mods.mkdir(parents=True)
        members = []
        for name, artifact in wb_session.ROLES:
            path = mods / f"{name}-{artifact}.jar"
            path.write_bytes(artifact.encode())
            members.append({"member": f"{name}:{artifact}@server", "name": name, "artifact": artifact,
                            "side": "server", "file": path.name, "sha256": hashlib.sha256(artifact.encode()).hexdigest()})
        members.append({"member": "quadrature:mod@client", "name": "quadrature", "artifact": "mod", "side": "client",
                        "file": "q.jar", "sha256": "0" * 64})
        rows = wb_session.placed_mods({"members": members}, self.folder / "server")
        self.assertEqual([row["role"] for row in rows], ["orthlib", "probe", "worldProbe", "adapter", "cubature"])
        (mods / "extra.jar").write_bytes(b"x")
        with self.assertRaises(wb_session.DriverError):
            wb_session.placed_mods({"members": members}, self.folder / "server")


class FailsClosed(unittest.TestCase):
    """judge and run_session on the harness's own complete server receipts (test_installed_world's fixture): the
    complete run passes, and each broken one fails with its reason and a result file."""

    def setUp(self):
        scratch = Path(__file__).resolve().parents[2] / "build/test-wb-session"
        scratch.mkdir(parents=True, exist_ok=True)
        self.folder = Path(tempfile.mkdtemp(dir=scratch))
        self.addCleanup(shutil.rmtree, self.folder, ignore_errors=True)
        self.harness = test_installed_world.runtime
        fixtures = test_installed_world.InstalledWorldTests()
        fixtures.root, fixtures.target = self.folder, self.harness.load_target(self.harness.ROOT)
        self.target = fixtures.target
        self.plan, self.platform, self.world = fixtures.fixture("server")
        self.evidence = self.folder / "evidence"
        self.evidence.mkdir()

    def judge(self, code=0, platform=True, world=True, class_log="proven"):
        for name, value in (("receipt.json", self.platform if platform else None),
                            ("world-receipt.json", self.world if world else None)):
            if value is not None:
                (self.evidence / name).write_text(json.dumps(value), encoding="utf-8")
        if class_log == "proven":
            # The class-load log is the one input a fixture cannot make honestly; its own rules are the harness's tests'.
            with patch.object(self.harness, "inspect_class_sources", return_value={"proven": True}):
                return wb_session.judge(self.harness, self.plan, code, self.evidence, self.target)
        return wb_session.judge(self.harness, self.plan, code, self.evidence, self.target)

    def assertFailsClosed(self, verdict, reason):
        self.assertIs(verdict["passed"], False)
        self.assertIn(reason, verdict["reason"])
        self.assertIsNone(verdict["classSources"])

    def test_the_complete_run_passes(self):
        verdict = self.judge()
        self.assertEqual(verdict, {"passed": True, "reason": None, "classSources": {"proven": True}})

    def test_a_missing_receipt_fails(self):
        self.assertFailsClosed(self.judge(platform=False), "receipt.json")
        shutil.rmtree(self.evidence)
        self.evidence.mkdir()
        self.assertFailsClosed(self.judge(world=False), "world-receipt.json")

    def test_a_nonzero_exit_fails(self):
        self.assertFailsClosed(self.judge(code=1), "exited with 1")
        self.assertFailsClosed(self.judge(code=-9), "exited with -9")

    def test_empty_checks_fail(self):
        self.world["checks"] = {}
        self.assertFailsClosed(self.judge(), "assertion inventory")
        self.setUp()
        self.platform["checks"] = {}
        self.assertFailsClosed(self.judge(), "assertion inventory")

    def test_a_wrong_run_id_fails(self):
        self.world["runId"] = "w0-server-another"
        self.assertFailsClosed(self.judge(), "World receipt")
        self.setUp()
        self.platform["runId"] = "w0-server-another"
        self.assertFailsClosed(self.judge(), "runId")

    def test_a_missing_class_log_fails_with_its_reason(self):
        self.assertFailsClosed(self.judge(class_log=None), "FileNotFoundError")

    def test_a_session_that_fails_before_the_server_still_writes_its_result(self):
        session = self.folder / "session"
        session.mkdir()
        result = wb_session.run_session({"WB_INSTANCE": str(self.folder / "missing/instance.json"),
                                         "WB_SESSION": str(session)})
        self.assertIs(result["passed"], False)
        self.assertIn("FileNotFoundError", result["reason"])
        self.assertEqual(json.loads((session / "world-probe-result.json").read_text(encoding="utf-8")), result)

    def test_main_prints_fail_and_exits_1_on_a_failed_session(self):
        with patch.object(wb_session, "run_session", return_value={"passed": False, "reason": "the server exited with 1"}), \
                patch("builtins.print") as printed:
            self.assertEqual(wb_session.main(), 1)
        printed.assert_called_once_with(wb_session.RESULT + " FAIL the server exited with 1", flush=True)


if __name__ == "__main__":
    unittest.main()
