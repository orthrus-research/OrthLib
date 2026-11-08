"""Run isolated X4 parity checks on the exact locked JDK; never change production flags."""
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

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / "verification"))
from platform_target import load_target, target_identity, verify_jdk

GROUPS = {"g1-coordinate", "g1-fraction", "g1-interpolation", "g1-reach", "g1-difference",
          "double-int", "bounded-count", "double-float", "finite-float", "long-int",
          "long-double", "int-float", "named-boundaries", "selector-static-type", "harness-self-check"}


def describe(path: Path) -> dict:
    data = path.read_bytes()
    return {"path": str(path.relative_to(ROOT)).replace("\\", "/"), "bytes": len(data),
            "sha256": hashlib.sha256(data).hexdigest()}


def inventory() -> dict:
    files = [*HERE.glob("*.java"), *HERE.glob("*.py"), HERE / "acceptance.json",
             ROOT / "verification/platform.json", ROOT / "verification/platform_target.py",
             ROOT / "docs/master-plan-2.md", ROOT / "docs/acceptance/g1-picking.md"]
    files += [ROOT / "core/src/main/java/dev/orthlib/api/geometry" / (name + ".java")
              for name in ("Point3", "Segment3", "ShapeHit", "BoxFace", "ShapeSet")]
    return {describe(path)["path"]: describe(path)["sha256"] for path in sorted(files)}


def command(argv: list[str], output: Path, label: str, receipt: dict, expected_success: bool = True) -> str:
    result = subprocess.run(argv, capture_output=True, text=True, timeout=60, check=False)
    stdout, stderr = output / (label + ".stdout"), output / (label + ".stderr")
    stdout.write_text(result.stdout, encoding="utf-8")
    stderr.write_text(result.stderr, encoding="utf-8")
    receipt["commands"].append({"label": label, "argv": argv, "exitCode": result.returncode,
                                "stdout": describe(stdout), "stderr": describe(stderr)})
    if (result.returncode == 0) != expected_success:
        raise ValueError(f"Unexpected exit for {label}: {result.returncode}")
    return result.stdout + result.stderr if not expected_success else result.stdout


def parse_results(text: str) -> dict:
    groups, cases, corpus = {}, {}, None
    for line in text.splitlines():
        fields = line.split("\t")
        if fields[0] == "CORPUS" and len(fields) == 6 and corpus is None:
            corpus = dict(zip(("seed", "randomSamplesPerPrimitive", "doubles", "longs", "ints"),
                              map(int, fields[1:]), strict=True))
        elif fields[0] == "GROUP" and len(fields) == 4 and fields[1] not in groups:
            if not re.fullmatch(r"[a-f0-9]{64}", fields[3]) or int(fields[2]) <= 0:
                raise ValueError("Invalid result group")
            groups[fields[1]] = {"checks": int(fields[2]), "outcomeSha256": fields[3]}
        elif fields[0] == "CASE" and len(fields) == 4 and fields[1] not in cases and fields[2] == fields[3]:
            cases[fields[1]] = fields[2]
        else:
            raise ValueError(f"Unexpected experiment output: {line}")
    if set(groups) != GROUPS or corpus is None or len(cases) != 32:
        raise ValueError("Missing experiment groups or named boundary cases")
    profile = json.loads((HERE / "acceptance.json").read_text(encoding="utf-8"))["corpus"]
    if any(corpus[key] != profile[key] for key in ("seed", "randomSamplesPerPrimitive")):
        raise ValueError("Corpus differs from registered profile")
    if any(corpus[key] < profile["randomSamplesPerPrimitive"] for key in ("doubles", "longs", "ints")):
        raise ValueError("Incomplete random corpus")
    return {"corpus": corpus, "groups": groups, "namedCases": cases,
            "totalChecks": sum(group["checks"] for group in groups.values())}


def class_inventory(directory: Path, expected_minor: int | None = None) -> list[dict]:
    result = []
    for path in sorted(directory.rglob("*.class")):
        data = path.read_bytes()
        if len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe":
            raise ValueError("Malformed compiler output")
        minor, major = int.from_bytes(data[4:6], "big"), int.from_bytes(data[6:8], "big")
        if major != 70 or minor not in (0, 65535) or (expected_minor is not None and minor != expected_minor):
            raise ValueError(f"Unexpected classfile version {major}.{minor}")
        result.append({**describe(path), "major": major, "minor": minor})
    if not result:
        raise ValueError("Compiler emitted no classes")
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--java-home", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,100}", args.run_id):
        parser.error("Use a simple fresh run identifier")
    output = HERE / "evidence" / args.run_id
    output.mkdir(parents=True, exist_ok=False)
    work = ROOT / "build/verification/experiments/x4" / args.run_id
    work.mkdir(parents=True, exist_ok=False)
    receipt = {"schema": 1, "experiment": "X4", "runId": args.run_id,
               "capturedAtUtc": datetime.now(timezone.utc).isoformat(), "status": "failed",
               "commands": [], "errors": [], "productionAdoption": False,
               "decision": "Retain ordinary G1 admission; no clarity/correctness benefit at its existing callsites",
               "evidenceLevel": "standalone exact-target experiment", "productionQualification": False,
               "performanceClaim": False, "nativeQualification": False}
    try:
        for name in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
            os.environ.pop(name, None)
        target = load_target(ROOT)
        receipt["target"] = target_identity(ROOT, target)
        receipt["jdk"] = jdk = verify_jdk(args.java_home or Path(target["java"]["defaultHome"]), target)
        before = inventory()
        receipt["source"] = {"files": before,
            "sha256": hashlib.sha256(json.dumps(before, sort_keys=True, separators=(",", ":")).encode()).hexdigest()}
        suffix = ".exe" if os.name == "nt" else ""
        javac, java = (str(Path(jdk["home"]) / "bin" / (name + suffix)) for name in ("javac", "java"))
        reference, candidate = work / "reference", work / "candidate"
        reference.mkdir()
        candidate.mkdir()
        stable_sources = [ROOT / "core/src/main/java/dev/orthlib/api/geometry" / (name + ".java")
                          for name in ("Point3", "Segment3", "ShapeHit", "BoxFace")]
        stable_sources += [HERE / "G1Reference.java", HERE / "OrdinaryAdmissions.java"]
        command([javac, "--release", "26", "-Xlint:all", "-Werror", "-d", str(reference),
                 *map(str, stable_sources)], output, "compile-reference", receipt)
        preview_sources = [HERE / "PatternAdmissions.java", HERE / "X4Experiment.java"]
        rejected = command([javac, "--release", "26", "-cp", str(reference), "-d", str(work / "no-preview"),
                            *map(str, preview_sources)], output, "compile-without-preview", receipt, False)
        if "preview" not in rejected.lower():
            raise ValueError("Negative compilation did not identify a preview requirement")
        command([javac, "--release", "26", "--enable-preview", "-Xlint:all,-preview", "-Werror",
                 "-cp", str(reference), "-d", str(candidate), *map(str, preview_sources)], output, "compile-preview", receipt)
        receipt["referenceClasses"] = class_inventory(reference, 0)
        receipt["candidateClasses"] = class_inventory(candidate)
        if not any(item["path"].endswith("/PatternAdmissions.class") and item["minor"] == 65535
                   for item in receipt["candidateClasses"]):
            raise ValueError("Pattern candidate was not marked Java 26 preview")
        base = [java, "-Xmx256m", "--illegal-final-field-mutation=deny"]
        main = ["-cp", os.pathsep.join((str(reference), str(candidate))), "dev.orthlib.experiments.x4.X4Experiment"]
        rejected = command([*base, *main], output, "run-without-preview", receipt, False)
        if "UnsupportedClassVersionError" not in rejected or "preview" not in rejected.lower():
            raise ValueError("Negative launch did not reject preview bytecode")
        mixed = command([*base, "--enable-preview", *main], output, "run-mixed", receipt)
        interpreted = command([*base, "--enable-preview", "-Xint", *main], output, "run-interpreted", receipt)
        if mixed != interpreted:
            raise ValueError("Mixed and interpreter outcomes differ")
        result = parse_results(mixed)
        (output / "results.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        receipt["results"] = describe(output / "results.json")
        receipt["checksPerMode"] = result["totalChecks"]
        receipt["modes"] = ["default mixed", "-Xint"]
        receipt["sourceUnchanged"] = inventory() == before and target_identity(ROOT, target) == receipt["target"]
        if not receipt["sourceUnchanged"]:
            raise ValueError("Experiment inputs changed during execution")
        receipt["status"] = "passed"
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as failure:
        receipt["errors"].append(f"{type(failure).__name__}: {failure}")
    with (output / "receipt.json").open("x", encoding="utf-8") as stream:
        stream.write(json.dumps(receipt, indent=2) + "\n")
    print(json.dumps({"status": receipt["status"], "receipt": str(output / "receipt.json"), "errors": receipt["errors"]}))
    return 0 if receipt["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
