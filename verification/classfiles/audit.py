"""Run a pinned Java 26 symbolic artifact audit and retain a fresh immutable receipt."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "verification"))
from evidence_inputs import source_inputs, source_digest
from platform_target import load_target, resolve_jdk, target_identity, verify_jdk

POLICIES = {"core", "testkit", "root", "adapter", "inspect"}


def describe(path: Path) -> dict:
    path = path.resolve(strict=True)
    before = path.stat()
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1 << 20), b""):
            digest.update(block)
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError(f"Input changed while hashing: {path}")
    return {"path": str(path), "bytes": after.st_size, "sha256": digest.hexdigest()}


def artifact_argument(value: str) -> tuple[str, Path]:
    policy, separator, path = value.partition("=")
    if not separator or policy not in POLICIES or not path:
        raise argparse.ArgumentTypeError("Use <core|testkit|root|adapter|inspect>=<jar path>")
    return policy, Path(path).resolve()


def default_artifacts(profile: str) -> list[tuple[str, Path]]:
    version = next(line.split("=", 1)[1] for line in (ROOT / "gradle.properties").read_text().splitlines()
                   if line.startswith("mod_version="))
    result = [("core", ROOT / f"core/build/libs/orthlib-core-{version}.jar"),
              ("testkit", ROOT / f"testkit/build/libs/orthlib-testkit-{version}.jar"),
              ("testkit", ROOT / f"mixinkit/build/libs/orthlib-mixinkit-{version}.jar"),
              ("root", ROOT / f"build/libs/orthlib-{version}.jar")]
    if profile == "all":
        result.append(("adapter", ROOT / f"build/libs/orthlib-{version}-mui.jar"))
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--profile", choices=("root", "all"), default="all")
    parser.add_argument("--artifact", type=artifact_argument, action="append",
                        help="Override the default artifact list; repeat for each policy=jar")
    parser.add_argument("--java-home", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,100}", args.run_id):
        parser.error("Use a simple fresh run identifier")
    output = ROOT / "evidence/classfiles" / args.run_id
    output.mkdir(parents=True, exist_ok=False)
    work = ROOT / "build/verification/classfiles" / args.run_id
    work.mkdir(parents=True, exist_ok=False)
    receipt = {"schema": 1, "kind": "classfile-audit", "runId": args.run_id, "status": "failed",
               "capturedAtUtc": datetime.now(timezone.utc).isoformat(), "errors": [],
               "jvmVerification": False, "scannedClassesLoaded": False,
               "runtimeAbsenceProven": False, "buildQualification": False}
    try:
        # Prevent ambient options from adding agents or changing this isolated tool's launch.
        for name in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
            os.environ.pop(name, None)
        target = load_target(ROOT)
        receipt["target"] = target_identity(ROOT, target)
        jdk = resolve_jdk(target, args.java_home)
        receipt["jdk"] = jdk
        before = source_inputs(ROOT)
        receipt["source"] = {"files": before, "digest": source_digest(before)}
        artifacts = args.artifact or default_artifacts(args.profile)
        if not 1 <= len(artifacts) <= 16 or len({str(path) for _, path in artifacts}) != len(artifacts):
            raise ValueError("Select 1..16 distinct artifacts")
        receipt["inputs"] = [{"policy": policy, **describe(path)} for policy, path in artifacts]
        java_home = Path(jdk["home"])
        suffix = ".exe" if os.name == "nt" else ""
        source = ROOT / "verification/classfiles/ClassFileAudit.java"
        compiler = [str(java_home / "bin" / ("javac" + suffix)), "--release", "26", "-Xlint:all",
                    "-d", str(work), str(source)]
        compiled = subprocess.run(compiler, capture_output=True, text=True, check=False, timeout=60)
        (output / "compile.log").write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
        receipt["compile"] = {"argv": compiler, "exitCode": compiled.returncode, "log": describe(output / "compile.log")}
        if compiled.returncode:
            raise ValueError("Classfile scanner compilation failed")
        argv = [str(java_home / "bin" / ("java" + suffix)), "--illegal-final-field-mutation=deny",
                "-cp", str(work), "ClassFileAudit", "70", "0"]
        for policy, path in artifacts:
            argv.extend((policy, str(path)))
        # Scanned JARs are deliberately NOT on the scanner's runtime classpath.
        scanned = subprocess.run(argv, capture_output=True, text=True, check=False, timeout=120)
        (output / "scanner.json").write_text(scanned.stdout, encoding="utf-8")
        (output / "scanner.log").write_text(scanned.stderr, encoding="utf-8")
        receipt["execution"] = {"argv": argv, "exitCode": scanned.returncode,
                                "result": describe(output / "scanner.json"), "log": describe(output / "scanner.log")}
        result = json.loads(scanned.stdout)
        if scanned.returncode or result.get("passed") is not True:
            raise ValueError("Artifact classfile audit rejected the candidate; see scanner.json")
        if len(result["artifacts"]) != len(artifacts):
            raise ValueError("Scanner returned an incomplete artifact inventory")
        for expected, observed in zip(receipt["inputs"], result["artifacts"], strict=True):
            if any(expected[key] != observed[key] for key in ("policy", "path", "sha256")):
                raise ValueError("Scanner input identity differs from preserved candidate")
            if describe(Path(expected["path"])) != {key: expected[key] for key in ("path", "bytes", "sha256")}:
                raise ValueError("Artifact changed during audit")
        after = source_inputs(ROOT)
        receipt["sourceUnchanged"] = after == before and target_identity(ROOT, target) == receipt["target"]
        if not receipt["sourceUnchanged"]:
            raise ValueError("Source or platform changed during audit")
        receipt["classCount"] = sum(artifact["classCount"] for artifact in result["artifacts"])
        receipt["status"] = "passed"
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as failure:
        receipt["errors"].append(f"{type(failure).__name__}: {failure}")
    with (output / "receipt.json").open("x", encoding="utf-8") as stream:
        stream.write(json.dumps(receipt, indent=2) + "\n")
    print(json.dumps({"status": receipt["status"], "receipt": str(output / "receipt.json"), "errors": receipt["errors"]}))
    return 0 if receipt["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
