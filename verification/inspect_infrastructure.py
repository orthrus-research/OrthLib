"""Inspect new artifacts and execute an exported-core consumer in two fresh JVMs."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
import zipfile

from evidence_inputs import source_inputs, source_digest
from platform_target import load_target, target_identity, verify_jdk, validate_classfile

ROOT = Path(__file__).resolve().parents[1]


def observe_test_reports(directory: Path, root: Path) -> dict:
    """Inventory existing XML without claiming which source or build produced it."""
    counts = {key: 0 for key in ("tests", "failures", "errors", "skipped")}
    reports = []
    for path in sorted(directory.glob("TEST-*.xml")):
        data = path.read_bytes()
        suite = ET.fromstring(data)
        for key in counts:
            value = int(suite.get(key, "0"))
            if value < 0:
                raise ValueError(f"Negative JUnit report count: {path} {key}")
            counts[key] += value
        reports.append({"path": str(path.relative_to(root)), "sha256": hashlib.sha256(data).hexdigest()})
    return {**counts, "reports": reports, "qualification": "unqualified",
            "scope": "Observed XML only; not bound to the current source, target, artifacts, or build invocation"}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path)
    parser.add_argument("--profile", choices=("root", "all"), default="all",
                        help="root inspects root/core/testkit only; all also requires exact MUI artifacts/tests")
    parser.add_argument("--run-id", default=datetime.now(timezone.utc).strftime("consumer-%Y%m%dT%H%M%SZ"))
    args = parser.parse_args()
    if not args.run_id or any(c not in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_" for c in args.run_id):
        parser.error("Use a simple fresh consumer run identifier")
    platform = load_target(ROOT)
    platform_identity = target_identity(ROOT, platform)
    java_home = args.java_home or Path(platform["java"]["defaultHome"])
    jdk = verify_jdk(java_home, platform)
    java_home = Path(jdk["home"])
    inputs = source_inputs(ROOT)
    # Fresh directories preserve earlier qualification, including failed attempts.
    evidence_directory = ROOT / "evidence/p0" / args.run_id
    evidence_directory.mkdir(parents=True, exist_ok=False)
    work = ROOT / "build/verification/infrastructure" / args.run_id
    work.mkdir(parents=True, exist_ok=False)
    version = next(line.split("=", 1)[1] for line in (ROOT / "gradle.properties").read_text().splitlines()
                   if line.startswith("mod_version="))
    stem = f"orthlib-{version}"
    artifacts = {
        "runtime": ROOT / f"build/libs/{stem}.jar",
        "development": ROOT / f"build/libs/{stem}-mcp.jar",
        "core": ROOT / f"core/build/libs/orthlib-core-{version}.jar",
        "sources": ROOT / f"build/libs/{stem}-sources.jar",
        "testkit": ROOT / f"testkit/build/libs/orthlib-testkit-{version}.jar",
    }
    if args.profile == "all":
        artifacts.update({
            "mui": ROOT / f"build/libs/{stem}-mui.jar",
            "mui_development": ROOT / f"build/libs/{stem}-mui-mcp.jar",
            "mui_sources": ROOT / f"build/libs/{stem}-mui-sources.jar",
        })
    report = {}
    entries = {}
    for kind, path in artifacts.items():
        data = path.read_bytes()
        with zipfile.ZipFile(path) as archive:
            inventory = archive.namelist()
            names = set(inventory)
            if len(names) != len(inventory):
                raise ValueError(f"Duplicate archive entry in {kind}")
            classes = {name: archive.read(name) for name in names if name.endswith(".class")}
            entries[kind] = classes
            versions = sorted({validate_classfile(code, platform) for code in classes.values()})
            majors = sorted({major for major, minor in versions})
            if kind not in ("sources", "mui_sources") and not classes:
                raise ValueError(f"No production classes in {kind}")
            if kind in ("runtime", "development", "mui", "mui_development"):
                manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8")
                attributes = dict(line.split(": ", 1) for line in manifest.replace("\r\n ", "").splitlines()
                                  if ": " in line and not line.startswith(" "))
                if attributes.get("OrthLib-Java-Version") != str(platform["java"]["major"]):
                    raise ValueError(f"Java target missing/different in {kind} manifest")
                if attributes.get("OrthLib-Platform") != platform["id"]:
                    raise ValueError(f"Platform target missing/different in {kind} manifest")
                if attributes.get("ModType") != "CRL" or attributes.get("Implementation-Version") != version:
                    raise ValueError(f"Mod identity missing/different in {kind} manifest")
            if kind in ("runtime", "development"):
                metadata = json.loads(archive.read("mcmod.info"))
                required = f"cleanroom@[{platform['cleanroom']['version']}]"
                if (not isinstance(metadata, list) or len(metadata) != 1 or not isinstance(metadata[0], dict)
                        or metadata[0].get("modid") != "orthlib" or metadata[0].get("version") != version
                        or metadata[0].get("mcversion") != "1.12.2"
                        or metadata[0].get("dependencies") != [required]
                        or metadata[0].get("requiredMods") != [required]):
                    raise ValueError(f"Exact loader/mod metadata differs in {kind}")
                if ("required-after:" + required).encode() not in classes.get("dev/orthlib/OrthLib.class", b""):
                    raise ValueError(f"Exact loader annotation differs in {kind}")
            if kind in ("core", "testkit"):
                forbidden = (b"net/minecraft/", b"net/minecraftforge/", b"com/cleanroommc/", b"org/lwjgl/",
                             b"gregtech/", b"com/supersymmetry/")
                if any(any(token in code for token in forbidden) for code in classes.values()):
                    raise ValueError(f"Platform linkage in {kind}")
            if kind in ("runtime", "development", "core"):
                if any(name.startswith("dev/orthlib/integration/mui/") for name in names):
                    raise ValueError(f"Optional integration leaked into {kind}")
                if any(b"com/cleanroommc/modularui/" in code for code in classes.values()):
                    raise ValueError(f"Optional MUI linkage in {kind}")
            if kind in ("mui", "mui_development"):
                if any(not name.startswith("dev/orthlib/integration/mui/") for name in classes):
                    raise ValueError(f"Unexpected embedded classes in {kind}")
            if kind not in ("testkit",):
                if any(name.startswith(("dev/orthlib/testkit/", "dev/orthlib/verification/")) for name in names):
                    raise ValueError(f"Verification code leaked into {kind}")
            report[kind] = {"path": str(path.relative_to(ROOT)), "bytes": len(data),
                            "sha256": hashlib.sha256(data).hexdigest(), "classes": len(classes),
                            "classfileMajors": majors,
                            "classfileVersions": [{"major": major, "minor": minor} for major, minor in versions]}
    for name, code in entries["core"].items():
        if entries["development"].get(name) != code:
            raise ValueError(f"Embedded core differs from standalone core: {name}")
    common = entries["runtime"]["dev/orthlib/OrthLib.class"]
    if any(token in common for token in (b"net/minecraft/client/", b"dev/orthlib/client/", b"modularui")):
        raise ValueError("Common mod entrypoint links client integration")
    tests = {}
    test_directories = {
        "core": ROOT / "core/build/test-results/test",
        "common_client": ROOT / "build/test-results/test",
        "testkit": ROOT / "testkit/build/test-results/test",
    }
    if args.profile == "all":
        test_directories["mui"] = ROOT / "build/test-results/muiTest"
    for name, directory in test_directories.items():
        tests[name] = observe_test_reports(directory, ROOT)
    suffix = ".exe" if os.name == "nt" else ""
    javac = java_home / "bin" / ("javac" + suffix)
    java = java_home / "bin" / ("java" + suffix)
    compilation = subprocess.run([str(javac), "--release", str(platform["java"]["major"]), "-classpath", str(artifacts["core"]),
                                  "-d", str(work), str(ROOT / "verification/InfrastructureConsumerProbe.java")],
                                 capture_output=True, text=True, check=True)
    probes = []
    for mode in ("initial", "resume"):
        run = subprocess.run([str(java), "--illegal-final-field-mutation=deny", "-classpath", os.pathsep.join((str(work), str(artifacts["core"]))),
                              "InfrastructureConsumerProbe", str(work / "storage"), mode],
                             capture_output=True, text=True, check=True)
        probes.append(json.loads(run.stdout))
    if probes[0]["pid"] == probes[1]["pid"] or any(probe["checks"] != 11 for probe in probes):
        raise ValueError("Fresh-process consumer check failed")
    if source_inputs(ROOT) != inputs or target_identity(ROOT, platform) != platform_identity:
        raise ValueError("Source or platform changed during artifact/consumer inspection")
    for kind, path in artifacts.items():
        if hashlib.sha256(path.read_bytes()).hexdigest() != report[kind]["sha256"]:
            raise ValueError(f"Artifact changed during consumer execution: {kind}")
    result = {"schema": 2, "capturedAtUtc": datetime.now(timezone.utc).isoformat(), "version": version,
              "profile": args.profile, "platform": platform_identity, "target": platform, "jdk": jdk,
              "artifacts": report, "tests": tests, "exportedCoreConsumer": probes,
              "consumerCompileDiagnostics": compilation.stderr,
              "source": {"files": inputs, "digest": source_digest(inputs)},
              "artifactIsolationPassed": True, "exportedCoreConsumerPassed": True, "standalonePassed": None,
              "standaloneQualification": "Not evaluated; requires a separate build receipt binding source, target, artifacts, and test reports",
              "nativeQualification": "see separate native receipts", "fullPackQualified": False,
              "strictFinalFieldMutation": "deny for the exported standalone consumer",
              "buildProvenance": "Observed artifacts and source; actual build result belongs to the separate build receipt"}
    target = evidence_directory / "infrastructure.json"
    with target.open("x", encoding="utf-8") as output:
        output.write(json.dumps(result, indent=2) + "\n")
    counts = {name: {key: result[key] for key in ("tests", "failures", "errors", "skipped")}
              for name, result in tests.items()}
    print(json.dumps({"inspectionPassed": True, "profile": args.profile, "observedTests": counts,
                      "standalonePassed": None, "standaloneQualification": result["standaloneQualification"],
                      "exportedCoreConsumerPassed": True, "exportedCoreConsumer": probes,
                      "evidence": str(target)}, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
