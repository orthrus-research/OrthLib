"""Run the standalone exact-native probe and record evidence/world-assumption-probes.json.

The classpath is the recorded presentation-native runtime: Gradle-cached entries are found by their recorded
SHA-256 (workspace.gradle_file), OrthLib build outputs by path under this repository. No Minecraft bootstrap,
world, client, server or Cubature Mixin runs. The record holds hashes and repository-relative paths only.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from platform_target import load_target, resolve_jdk  # noqa: E402
from workspace import ROOT, gradle_file, sha256  # noqa: E402

RECEIPT = "evidence/presentation-native/presentation-base-01/prelaunch.json"
PROBE = "verification/world_candidates/NativeAssumptionProbe.java"
OUTPUT = ROOT / "evidence/world-assumption-probes.json"


def classpath(receipt: dict) -> list[Path]:
    entries = []
    for record in receipt["resolvedRuntime"]:
        head, _, rest = record["path"].replace("\\", "/").partition("/")
        if head == "<gradle-home>":
            path = gradle_file(rest, record["sha256"])
        elif head == "<root>":
            path = ROOT / rest
            if not path.is_file() or sha256(path.read_bytes()) != record["sha256"]:
                raise SystemExit(f"{rest} differs from the recorded build output; rebuild it at that revision")
        else:
            raise SystemExit(f"Unknown classpath root in {record['path']}")
        entries.append(path)
    return entries


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--java-home", type=Path, help="the platform JDK (default $ORTHLIB_JAVA_HOME, else $JAVA_HOME)")
    args = parser.parse_args()
    target = load_target(ROOT)
    jdk = resolve_jdk(target, args.java_home)
    bin_dir = Path(jdk["home"]) / "bin"
    receipt_bytes = (ROOT / RECEIPT).read_bytes()
    receipt = json.loads(receipt_bytes)
    native = next(r for r in receipt["resolvedRuntime"] if r["path"].endswith("minecraft-patched.jar"))
    path = os.pathsep.join(str(p) for p in classpath(receipt))
    source = ROOT / PROBE
    release = str(target["java"]["major"])
    with tempfile.TemporaryDirectory() as classes:
        compiled = subprocess.run([str(bin_dir / "javac"), "--release", release, "-classpath", path, "-d", classes,
                                   str(source)], capture_output=True, text=True, check=True)
        run = subprocess.run([str(bin_dir / "java"), "-classpath", classes + os.pathsep + path, "NativeAssumptionProbe"],
                             capture_output=True, text=True, check=True)
    result = json.loads(run.stdout.splitlines()[-1])
    record = {"schema": 2, "capturedAtUtc": datetime.now(timezone.utc).isoformat(),
              "kind": "exact-native standalone data-structure probe",
              "nativeArtifact": {"name": "minecraft-patched.jar", "bytes": native["bytes"], "sha256": native["sha256"]},
              "probeSource": {"path": PROBE, "sha256": sha256(source.read_bytes()), "text": source.read_text(encoding="utf-8")},
              "jdk": {"runtimeVersion": jdk["properties"]["java.runtime.version"], "vendor": jdk["properties"]["java.vendor"]},
              "compilerRelease": int(release),
              "classpathReceipt": {"path": RECEIPT, "sha256": hashlib.sha256(receipt_bytes).hexdigest(),
                                   "entries": len(receipt["resolvedRuntime"])},
              "results": result, "compilerDiagnostics": compiled.stderr, "runtimeDiagnostics": run.stderr,
              "scope": "No Minecraft bootstrap/world/client/server. No Cubature Mixins. Baseline key alias is "
                       "demonstrated; actual modded-world impact remains untested."}
    OUTPUT.write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
