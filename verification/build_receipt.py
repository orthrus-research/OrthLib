"""Run a forced pinned-JDK build and retain source-bound artifact and test evidence."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

from evidence_inputs import source_digest, source_inputs
from platform_target import load_target, resolve_jdk, target_identity, verify_jdk

ROOT = Path(__file__).resolve().parents[1]
TASKS = {"root": ["rootBuild"], "all": ["build", "reobfPlatformProbeJar", "reobfNativeProbeJar",
                                        "reobfProgramProbeJar", "reobfRenderProbeJar"],
         "world": ["rootBuild", "cubatureBuild", "reobfPlatformProbeJar", "reobfWorldProbeJar"],
         "chunk": ["build", "reobfChunkProbeJar"],
         "coverage": ["build", "reobfCoverageProbeJar"],
         "mesh": ["build", "reobfPlatformProbeJar", "reobfNativeProbeJar", "reobfProgramProbeJar",
                  "reobfRenderProbeJar", "reobfChunkProbeJar", "reobfMeshProbeJar"]}
ARTIFACT_TASKS = {
    "runtime": ":reobfJar", "development": ":jar", "sources": ":sourcesJar",
    "core": ":core:jar", "core_sources": ":core:sourcesJar",
    "testkit": ":testkit:jar", "testkit_sources": ":testkit:sourcesJar",
    "mixinkit": ":mixinkit:jar", "mixinkit_sources": ":mixinkit:sourcesJar",
    "mui": ":reobfMuiJar", "mui_development": ":muiJar", "mui_sources": ":muiSourcesJar",
    "platform_probe": ":reobfPlatformProbeJar", "platform_probe_development": ":platformProbeJar",
    "native_probe": ":nativeProbeJar",
    "native_probe_installed": ":reobfNativeProbeJar",
    "program_probe": ":reobfProgramProbeJar", "program_probe_development": ":programProbeJar",
    "render_probe": ":reobfRenderProbeJar", "render_probe_development": ":renderProbeJar",
    "cubature": ":reobfCubatureJar", "cubature_development": ":cubatureJar",
    "cubature_sources": ":cubatureSourcesJar",
    "world_probe": ":reobfWorldProbeJar", "world_probe_development": ":worldProbeJar",
    "chunk_probe": ":reobfChunkProbeJar", "chunk_probe_development": ":chunkProbeJar",
    "mesh_probe": ":reobfMeshProbeJar", "mesh_probe_development": ":meshProbeJar",
    "coverage_probe": ":reobfCoverageProbeJar", "coverage_probe_development": ":coverageProbeJar",
}


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def describe(path: Path) -> dict:
    before = path.stat()
    data = path.read_bytes()
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError(f"Evidence changed while reading: {path}")
    return {"path": path.relative_to(ROOT).as_posix(), "bytes": len(data),
            "sha256": hashlib.sha256(data).hexdigest(), "modifiedAtNs": after.st_mtime_ns}


def artifact_paths(version: str, profile: str) -> dict[str, Path]:
    stem = f"orthlib-{version}"
    paths = {
        "runtime": ROOT / f"build/libs/{stem}.jar",
        "development": ROOT / f"build/libs/{stem}-mcp.jar",
        "sources": ROOT / f"build/libs/{stem}-sources.jar",
        "core": ROOT / f"core/build/libs/orthlib-core-{version}.jar",
        "core_sources": ROOT / f"core/build/libs/orthlib-core-{version}-sources.jar",
        "testkit": ROOT / f"testkit/build/libs/orthlib-testkit-{version}.jar",
        "testkit_sources": ROOT / f"testkit/build/libs/orthlib-testkit-{version}-sources.jar",
        "mixinkit": ROOT / f"mixinkit/build/libs/orthlib-mixinkit-{version}.jar",
        "mixinkit_sources": ROOT / f"mixinkit/build/libs/orthlib-mixinkit-{version}-sources.jar",
    }
    if profile in ("all", "mesh"):
        paths.update({
            "mui": ROOT / f"build/libs/orthlib-mui-{version}.jar",
            "mui_development": ROOT / f"build/libs/orthlib-mui-{version}-mcp.jar",
            "mui_sources": ROOT / f"build/libs/orthlib-mui-{version}-sources.jar",
            "platform_probe": ROOT / f"build/libs/orthlib-platform-probe-{version}.jar",
            "platform_probe_development": ROOT / f"build/libs/orthlib-platform-probe-{version}-mcp.jar",
            "native_probe": ROOT / f"build/libs/orthlib-native-probe-{version}-mcp.jar",
            "native_probe_installed": ROOT / f"build/libs/orthlib-native-probe-{version}.jar",
            "program_probe": ROOT / f"build/libs/orthlib-program-probe-{version}.jar",
            "program_probe_development": ROOT / f"build/libs/orthlib-program-probe-{version}-mcp.jar",
            "render_probe": ROOT / f"build/libs/orthlib-render-probe-{version}.jar",
            "render_probe_development": ROOT / f"build/libs/orthlib-render-probe-{version}-mcp.jar",
        })
    if profile == "world":
        paths.update({
            "cubature": ROOT / f"build/libs/orthlib-cubature-{version}.jar",
            "cubature_development": ROOT / f"build/libs/orthlib-cubature-{version}-mcp.jar",
            "cubature_sources": ROOT / f"build/libs/orthlib-cubature-{version}-sources.jar",
            "world_probe": ROOT / f"build/libs/orthlib-world-probe-{version}.jar",
            "world_probe_development": ROOT / f"build/libs/orthlib-world-probe-{version}-mcp.jar",
            "platform_probe": ROOT / f"build/libs/orthlib-platform-probe-{version}.jar",
            "platform_probe_development": ROOT / f"build/libs/orthlib-platform-probe-{version}-mcp.jar",
        })
    if profile == "chunk":
        paths.update({
            "mui": ROOT / f"build/libs/orthlib-mui-{version}.jar",
            "mui_development": ROOT / f"build/libs/orthlib-mui-{version}-mcp.jar",
            "mui_sources": ROOT / f"build/libs/orthlib-mui-{version}-sources.jar",
            "chunk_probe": ROOT / f"build/libs/orthlib-chunk-probe-{version}.jar",
            "chunk_probe_development": ROOT / f"build/libs/orthlib-chunk-probe-{version}-mcp.jar",
        })
    if profile == "mesh":
        paths.update({
            "chunk_probe": ROOT / f"build/libs/orthlib-chunk-probe-{version}.jar",
            "chunk_probe_development": ROOT / f"build/libs/orthlib-chunk-probe-{version}-mcp.jar",
            "mesh_probe": ROOT / f"build/libs/orthlib-mesh-probe-{version}.jar",
            "mesh_probe_development": ROOT / f"build/libs/orthlib-mesh-probe-{version}-mcp.jar",
        })
    if profile == "coverage":
        paths.update({
            "mui": ROOT / f"build/libs/orthlib-mui-{version}.jar",
            "mui_development": ROOT / f"build/libs/orthlib-mui-{version}-mcp.jar",
            "mui_sources": ROOT / f"build/libs/orthlib-mui-{version}-sources.jar",
            "coverage_probe": ROOT / f"build/libs/orthlib-coverage-probe-{version}.jar",
            "coverage_probe_development": ROOT / f"build/libs/orthlib-coverage-probe-{version}-mcp.jar",
        })
    return paths


def task_executed(log: str, task: str) -> bool:
    # A plain task line excludes UP-TO-DATE, FROM-CACHE, NO-SOURCE, SKIPPED and FAILED.
    return re.search(r"^> Task " + re.escape(task) + r"[ \t]*$", log, re.MULTILINE) is not None


def test_inventory(profile: str, started_ns: int, log: str) -> tuple[dict, list[str]]:
    directories = {
        "core": (":core:test", ROOT / "core/build/test-results/test"),
        "common_client": (":test", ROOT / "build/test-results/test"),
        "testkit": (":testkit:test", ROOT / "testkit/build/test-results/test"),
        "mixinkit": (":mixinkit:test", ROOT / "mixinkit/build/test-results/test"),
    }
    if profile in ("all", "chunk", "mesh", "coverage"):
        directories["mui"] = (":muiTest", ROOT / "build/test-results/muiTest")
    if profile == "world":
        directories["cubature"] = (":cubatureTest", ROOT / "build/test-results/cubatureTest")
    results, errors = {}, []
    for name, (task, directory) in directories.items():
        executed = task_executed(log, task)
        counts = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
        reports = []
        for path in sorted(directory.glob("TEST-*.xml")):
            record = describe(path)
            record["fresh"] = record["modifiedAtNs"] >= started_ns
            reports.append(record)
            suite = ET.fromstring(path.read_bytes())
            for key in counts:
                value = int(suite.get(key, "0"))
                if value < 0:
                    raise ValueError(f"Negative JUnit count: {path} {key}")
                counts[key] += value
        results[name] = {"task": task, "executed": executed, **counts, "reports": reports}
        if not executed:
            errors.append(f"Required test task did not finish as an executed task: {task}")
        if not reports or any(not report["fresh"] for report in reports):
            errors.append(f"Missing or stale JUnit reports: {name}")
        if counts["tests"] <= 0 or any(counts[key] for key in ("failures", "errors", "skipped")):
            errors.append(f"Incomplete or failed tests: {name} {counts}")
    return results, errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--profile", choices=tuple(TASKS), default="all")
    parser.add_argument("--run-id", default=datetime.now(timezone.utc).strftime("build-%Y%m%dT%H%M%SZ"))
    parser.add_argument("--java-home", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,119}", args.run_id):
        parser.error("Use a fresh run identifier containing only letters, digits, underscores and hyphens")
    directory = ROOT / "evidence/p0" / args.run_id
    try:
        directory.mkdir(parents=True, exist_ok=False)
    except FileExistsError:
        parser.error(f"Build run already exists; choose a fresh identifier: {directory}")
    log_path = directory / "build.log"
    receipt_path = directory / "build.json"
    result = {"schema": 1, "kind": "orthlib-build", "runId": args.run_id, "profile": args.profile,
              "status": "failed", "startedAtUtc": utc_now(), "buildExitCode": None,
              "tasks": TASKS[args.profile], "forcedRerun": True, "buildCacheEnabled": False,
              "sourceUnchanged": False, "testsBoundToBuild": False, "errors": [],
              "artifacts": {}, "tests": {}, "fullPackQualified": False}
    errors = result["errors"]
    with log_path.open("xb") as log:
        try:
            target = load_target(ROOT)
            platform = target_identity(ROOT, target)
            result.update(target=target, platform=platform)
            jdk = resolve_jdk(target, args.java_home)
            result["jdk"] = jdk
            inputs = source_inputs(ROOT)
            result["source"] = {"files": inputs, "digest": source_digest(inputs)}
            properties = dict(line.split("=", 1) for line in (ROOT / "gradle.properties").read_text().splitlines()
                              if line and not line.startswith("#") and "=" in line)
            version = properties["mod_version"]
            result["version"] = version
            java_home = Path(jdk["home"])
            java = java_home / "bin" / ("java.exe" if os.name == "nt" else "java")
            argv = [str(java), f"-Dorg.gradle.java.home={java_home}", "-cp",
                    str(ROOT / "gradle/wrapper/gradle-wrapper.jar"), "org.gradle.wrapper.GradleWrapperMain",
                    "--no-daemon", "--console=plain", "--max-workers=4", "--rerun-tasks", "--no-build-cache",
                    *TASKS[args.profile]]
            result.update(argv=argv, workingDirectory=str(ROOT))
            environment = os.environ.copy()
            environment["JAVA_HOME"] = str(java_home)
            environment["PATH"] = str(java_home / "bin") + os.pathsep + environment.get("PATH", "")
            started_ns = time.time_ns()
            result["buildStartedAtUtc"] = utc_now()
            result["buildStartedAtNs"] = started_ns
            print(json.dumps({"state": "started", "profile": args.profile, "log": str(log_path)}), flush=True)
            run = subprocess.run(argv, cwd=ROOT, env=environment, stdin=subprocess.DEVNULL,
                                 stdout=log, stderr=subprocess.STDOUT, check=False,
                                 creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
            result["buildExitCode"] = run.returncode
            result["buildFinishedAtUtc"] = utc_now()
            log.flush()
            if run.returncode != 0:
                errors.append(f"Gradle exited with code {run.returncode}")
            build_log = log_path.read_text(encoding="utf-8", errors="replace")
            for name, path in artifact_paths(version, args.profile).items():
                if path.is_file():
                    record = describe(path)
                    record.update(task=ARTIFACT_TASKS[name], fresh=record["modifiedAtNs"] >= started_ns,
                                  executed=task_executed(build_log, ARTIFACT_TASKS[name]))
                    result["artifacts"][name] = record
                    if not record["fresh"] or not record["executed"]:
                        errors.append(f"Artifact was not freshly produced by its required task: {name}")
                else:
                    errors.append(f"Required artifact is missing: {path.relative_to(ROOT).as_posix()}")
            result["tests"], test_errors = test_inventory(args.profile, started_ns, build_log)
            errors.extend(test_errors)
            after = source_inputs(ROOT)
            result["sourceAfter"] = {"files": after, "digest": source_digest(after)}
            result["sourceUnchanged"] = (after == inputs and load_target(ROOT) == target
                                         and target_identity(ROOT, target) == platform)
            if not result["sourceUnchanged"]:
                errors.append("Source or platform changed during the build")
            for record in list(result["artifacts"].values()) + [record for suite in result["tests"].values() for record in suite["reports"]]:
                if describe(ROOT / record["path"])["sha256"] != record["sha256"]:
                    errors.append(f"Build output changed during collection: {record['path']}")
            if not errors:
                result.update(status="passed", testsBoundToBuild=True)
        except (OSError, ValueError, KeyError, ET.ParseError, subprocess.SubprocessError) as failure:
            errors.append(f"{type(failure).__name__}: {failure}")
        if errors:
            log.write(("\nBuild receipt rejected:\n" + "\n".join(errors) + "\n").encode("utf-8"))
    result["finishedAtUtc"] = utc_now()
    result["log"] = describe(log_path)
    with receipt_path.open("x", encoding="utf-8") as output:
        output.write(json.dumps(result, indent=2) + "\n")
    print(json.dumps({"status": result["status"], "buildExitCode": result["buildExitCode"],
                      "receipt": str(receipt_path), "errors": errors}), flush=True)
    return 0 if result["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
