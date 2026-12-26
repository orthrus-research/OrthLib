"""Tests of powerloss-sim.sh's teardown and signal handling, with no root and no devices.

`sudo` and `findmnt` are stubs first on PATH: they keep a pretend set of loop devices, dm targets and mounts in a JSON
file and never run anything. Each test checks that the stub is the `sudo` the script will find before it starts it.
"""

import json
import os
import shutil
import signal
import subprocess
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SIM = os.path.join(HERE, "powerloss-sim.sh")

# The pretend world: loops {dev: image}, dms {name: [data, log]}, mounts {folder: device}, plus flags.
SUDO = r'''#!/usr/bin/env python3
import json, os, sys
world_path = os.environ["PLSIM_FAKE"]
with open(world_path) as f:
    w = json.load(f)
with open(world_path + ".calls", "a") as f:
    f.write(" ".join(sys.argv[1:]) + "\n")
args = [a for a in sys.argv[1:] if a != "-n"]
args = [a for a in args if a != "--"]

def save():
    with open(world_path, "w") as f:
        json.dump(w, f)

def held(dev):
    return any(dev in pair for pair in w["dms"].values()) or dev in w["mounts"].values()

def busy():
    if w.get("busy"):
        return True
    pid_file = w.get("busy_pid_file")
    if pid_file and os.path.exists(pid_file):
        try:
            os.kill(int(open(pid_file).read()), 0)
            return True
        except (ProcessLookupError, ValueError):
            return False
    return False

def autoclear():
    for dev in list(w["autoclear"]):
        if not held(dev):
            w["loops"].pop(dev, None)
            w["autoclear"].remove(dev)

cmd, rest = args[0], args[1:]
if cmd == "true":
    sys.exit(0)
if cmd == "losetup":
    if rest[:2] == ["--find", "--show"]:
        dev = "/dev/loop%d" % w["next"]
        w["next"] += 1
        w["loops"][dev] = rest[2]
        save()
        print("not a device name" if w.get("garble") else dev)
        sys.exit(0)
    if rest[:2] == ["-nO", "BACK-FILE"]:
        if rest[2] not in w["loops"]:
            sys.exit(1)
        print(w["loops"][rest[2]])
        sys.exit(0)
    if rest[:3] == ["-nO", "NAME", "-j"]:
        for dev, img in w["loops"].items():
            if img == rest[3]:
                print(dev)
        sys.exit(0)
    if rest[:1] == ["-d"]:
        dev = rest[1]
        if dev not in w["loops"]:
            sys.exit(1)
        if held(dev):
            w["autoclear"].append(dev)  # as the kernel does with a busy device: detach when the last user lets go
        else:
            del w["loops"][dev]
        save()
        sys.exit(0)
    if rest == ["-a"]:
        for dev, img in w["loops"].items():
            print("%s: []: (%s)" % (dev, img))
        sys.exit(0)
    if len(rest) == 1:
        sys.exit(0 if rest[0] in w["loops"] else 1)
if cmd == "dmsetup":
    if rest[0] == "info":
        sys.exit(0 if rest[1] in w["dms"] else 1)
    if rest[0] == "create" and rest[2] == "--table":
        if rest[1] in w["dms"]:
            sys.exit(1)
        table = rest[3].split()
        w["dms"][rest[1]] = [table[3], table[4]]
        save()
        sys.exit(0)
    if rest[0] == "remove":
        if rest[1] not in w["dms"] or "/dev/mapper/" + rest[1] in w["mounts"].values():
            sys.exit(1)
        del w["dms"][rest[1]]
        autoclear()
        save()
        sys.exit(0)
    if rest == ["ls"]:
        print("\n".join("%s\t(253:9)" % n for n in w["dms"]) or "No devices found")
        sys.exit(0)
    if rest[0] == "message":
        sys.exit(0)
if cmd == "mount":
    if rest[0] == "-o":
        rest = rest[2:]
    dev, mnt = rest
    known = dev in w["loops"] or dev[len("/dev/mapper/"):] in w["dms"]
    if not known or not os.path.isdir(mnt) or mnt in w["mounts"]:
        sys.exit(32)
    w["mounts"][mnt] = dev
    save()
    sys.exit(0)
if cmd == "umount":
    mnt = rest[0]
    if mnt not in w["mounts"]:
        sys.exit(32)
    if busy():
        print("umount: %s: target is busy." % mnt, file=sys.stderr)
        sys.exit(32)
    del w["mounts"][mnt]
    autoclear()
    save()
    sys.exit(0)
print("stub sudo refuses: " + " ".join(sys.argv[1:]), file=sys.stderr)
sys.exit(99)
'''

FINDMNT = r'''#!/usr/bin/env python3
import json, os, sys
with open(os.environ["PLSIM_FAKE"]) as f:
    mounts = json.load(f)["mounts"]
args = sys.argv[1:]
if "--mountpoint" in args:
    mnt = args[args.index("--mountpoint") + 1]
    if mnt not in mounts:
        sys.exit(1)
    print("ext4 rw" if "FSTYPE,OPTIONS" in args else "%s %s" % (mnt, mounts[mnt]))
    sys.exit(0)
for mnt, dev in mounts.items():
    print(mnt if "TARGET" in args and "TARGET,SOURCE" not in args else "%s %s" % (mnt, dev))
'''

# A verifier that, like the JVM, exits 130 by itself on an interrupt, and writes its pid first.
JAVA = r'''#!/usr/bin/env bash
trap 'exit 130' INT
echo $$ > "$PLSIM_JAVA_PID"
while :; do sleep 0.1; done
'''

# Sources the script and runs one step of a run, under the run's traps.
DRIVER = r'''set -euo pipefail
source "$1"
RUN=$2
STATE=$RUN/state
: >> "$STATE"
install_traps
JAVA=$3
CP=unused
DICT_ARGS=()
SCENARIO_ARGS=()
case "$4" in
    point) check_point 7 prefix 5 - none "$RUN/cur.img" ;;
    attach) attach "$RUN/cur.img" ;;
    dm)
        a=$(attach "$RUN/cur.img")
        b=$(attach "$RUN/log.img")
        dm_create orthlib-plsim-other "$a" "$b" 100 ;;
esac
echo "step done"
'''


class Harness(unittest.TestCase):
    def setUp(self):
        self.tmp = os.path.realpath(tempfile.mkdtemp(prefix="plsim-test-"))
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.bin = os.path.join(self.tmp, "bin")
        os.mkdir(self.bin)
        for name, text in (("sudo", SUDO), ("findmnt", FINDMNT), ("java", JAVA)):
            path = os.path.join(self.bin, name)
            with open(path, "w") as f:
                f.write(text)
            os.chmod(path, 0o755)
        self.run_dir = os.path.join(self.tmp, "run")
        os.mkdir(self.run_dir)
        for d in ("mnt", "check-mnt"):
            os.mkdir(os.path.join(self.run_dir, d))
        for img in ("cur.img", "log.img", "data.img"):
            with open(os.path.join(self.run_dir, img), "wb") as f:
                f.write(b"\0" * 4096)
        self.fake = os.path.join(self.tmp, "world.json")
        self.java_pid = os.path.join(self.run_dir, "java.pid")
        self.addCleanup(self.kill_java)
        self.world = {"loops": {}, "dms": {}, "mounts": {}, "autoclear": [], "next": 40}
        self.save()
        self.env = dict(os.environ, PATH=self.bin + os.pathsep + os.environ["PATH"], PLSIM_FAKE=self.fake,
                        PLSIM_JAVA_PID=self.java_pid)
        # Never the real sudo: the stub must be the one the script finds.
        self.assertEqual(os.path.join(self.bin, "sudo"), shutil.which("sudo", path=self.env["PATH"]))
        self.assertEqual(os.path.join(self.bin, "findmnt"), shutil.which("findmnt", path=self.env["PATH"]))

    def kill_java(self):
        """A stub verifier a failing test left running (the harness should have stopped it)."""
        if os.path.exists(self.java_pid):
            with open(self.java_pid) as f:
                text = f.read().strip()
            try:
                os.kill(int(text), signal.SIGKILL)
            except (ValueError, ProcessLookupError):
                pass

    def save(self):
        with open(self.fake, "w") as f:
            json.dump(self.world, f)

    def load(self):
        with open(self.fake) as f:
            return json.load(f)

    def state(self):
        with open(os.path.join(self.run_dir, "state")) as f:
            return f.read().splitlines()

    def teardown_txt(self):
        with open(os.path.join(self.run_dir, "teardown.txt")) as f:
            return f.read()

    def calls(self):
        path = self.fake + ".calls"
        if not os.path.exists(path):
            return []
        with open(path) as f:
            return f.read().splitlines()

    def sim(self, *args):
        return subprocess.run(["bash", SIM, *args], env=self.env, capture_output=True, text=True, timeout=60)

    def start_step(self, step):
        return subprocess.Popen(["bash", "-c", DRIVER, "driver", SIM, self.run_dir, os.path.join(self.bin, "java"), step],
                                env=self.env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                start_new_session=True)

    def wait_for_java(self):
        for _ in range(200):
            if os.path.exists(self.java_pid):
                with open(self.java_pid) as f:
                    text = f.read().strip()
                if text:
                    return int(text)
            time.sleep(0.05)
        self.fail("the stub verifier did not start")

    def assert_gone(self, pid):
        try:
            os.kill(pid, 0)
        except ProcessLookupError:
            return
        self.fail(f"process {pid} still runs")

    def assert_world_empty(self):
        w = self.load()
        self.assertEqual(({}, {}, {}), (w["loops"], w["dms"], w["mounts"]), w)

    def live_run(self):
        """A run stopped while mounted: data and log loops, the dm target over them, the file system on it."""
        r = self.run_dir
        self.world["loops"] = {"/dev/loop40": r + "/data.img", "/dev/loop41": r + "/log.img"}
        self.world["dms"] = {"orthlib-plsim-abc": ["/dev/loop40", "/dev/loop41"]}
        self.world["mounts"] = {r + "/mnt": "/dev/mapper/orthlib-plsim-abc"}
        self.save()
        lines = ["loop /dev/loop40 %s/data.img" % r, "loop /dev/loop41 %s/log.img" % r, "dm orthlib-plsim-abc",
                 "mount %s/mnt" % r]
        with open(os.path.join(r, "state"), "w") as f:
            f.write("\n".join(lines) + "\n")
        with open(os.path.join(r, "dm-name"), "w") as f:
            f.write("orthlib-plsim-abc\n")
        return lines

    def test_a_failed_teardown_keeps_its_state_so_a_later_teardown_finishes(self):
        lines = self.live_run()
        self.world["busy"] = True
        self.save()
        first = self.sim("teardown", self.run_dir)
        self.assertNotEqual(0, first.returncode)
        self.assertTrue(self.teardown_txt().endswith("LEFT BEHIND\n"))
        self.assertEqual(sorted(lines), sorted(self.state()), "every object still there keeps its line")
        self.world = self.load()
        self.world["busy"] = False
        self.save()
        second = self.sim("teardown", self.run_dir)
        self.assertEqual(0, second.returncode, second.stderr)
        self.assertTrue(self.teardown_txt().endswith("CLEAN\n"))
        self.assertEqual([], self.state())
        self.assert_world_empty()

    def test_a_mount_that_is_gone_is_dropped_from_the_state(self):
        with open(os.path.join(self.run_dir, "state"), "w") as f:
            f.write("mount %s/mnt\n" % self.run_dir)
        r = self.sim("teardown", self.run_dir)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertTrue(self.teardown_txt().endswith("CLEAN\n"))

    def test_an_interrupt_during_a_verifier_stops_the_run_and_records_no_point(self):
        self.world["busy_pid_file"] = self.java_pid
        self.save()
        p = self.start_step("point")
        java = self.wait_for_java()
        os.killpg(p.pid, signal.SIGINT)  # what Ctrl-C does
        out, err = p.communicate(timeout=60)
        self.assertEqual(130, p.returncode, out + err)
        self.assertNotIn("step done", out)
        self.assertFalse(os.path.exists(os.path.join(self.run_dir, "results.tsv")), "no point result")
        self.assert_gone(java)
        self.assertTrue(self.teardown_txt().endswith("CLEAN\n"), self.teardown_txt())
        self.assert_world_empty()

    def test_a_term_stops_the_verifier_before_the_teardown(self):
        self.world["busy_pid_file"] = self.java_pid
        self.save()
        p = self.start_step("point")
        java = self.wait_for_java()
        os.kill(p.pid, signal.SIGTERM)  # to the script alone
        out, err = p.communicate(timeout=60)
        self.assertEqual(143, p.returncode, out + err)
        self.assertNotIn("step done", out)
        self.assert_gone(java)
        self.assertTrue(self.teardown_txt().endswith("CLEAN\n"), self.teardown_txt())
        self.assertEqual([], self.state())
        self.assert_world_empty()

    def test_a_verifier_stopped_by_a_signal_stops_the_run(self):
        p = self.start_step("point")
        java = self.wait_for_java()
        os.kill(java, signal.SIGKILL)
        out, err = p.communicate(timeout=60)
        self.assertEqual(1, p.returncode, out + err)
        self.assertIn("stopped with status 137", err)
        self.assertFalse(os.path.exists(os.path.join(self.run_dir, "results.tsv")))
        self.assertTrue(self.teardown_txt().endswith("CLEAN\n"), self.teardown_txt())
        self.assert_world_empty()

    def test_a_loop_device_losetup_misreports_is_still_detached(self):
        self.world["garble"] = True
        self.save()
        p = self.start_step("attach")
        out, err = p.communicate(timeout=60)
        self.assertEqual(1, p.returncode, out + err)
        self.assertIn("losetup printed", err)
        self.assertTrue(self.teardown_txt().endswith("CLEAN\n"), self.teardown_txt())
        self.assert_world_empty()

    def test_a_dm_name_in_use_is_refused_and_left_alone(self):
        self.world["dms"] = {"orthlib-plsim-other": ["/dev/loop9", "/dev/loop8"]}
        self.save()
        p = self.start_step("dm")
        out, err = p.communicate(timeout=60)
        self.assertEqual(1, p.returncode, out + err)
        self.assertIn("exists already", err)
        w = self.load()
        self.assertEqual({"orthlib-plsim-other": ["/dev/loop9", "/dev/loop8"]}, w["dms"], "another run's target")
        self.assertEqual({}, w["loops"])
        self.assertFalse(any(c.startswith("-n dmsetup remove") for c in self.calls()))

    def test_a_scratch_path_with_spaces_is_refused_before_any_root_step(self):
        odd = os.path.join(self.tmp, "my scratch")
        os.mkdir(odd)
        r = self.sim("run", "--scratch", odd, "--fs", "ext4", "--replay-log", os.path.join(self.bin, "java"))
        self.assertEqual(1, r.returncode)
        self.assertIn("refusing --scratch", r.stderr)
        self.assertEqual([], self.calls())


if __name__ == "__main__":
    unittest.main()
