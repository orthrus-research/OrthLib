"""Prepare or run OrthLib's opt-in native probe in a fresh project-owned client directory."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "verification"))
from platform_target import load_target, resolve_jdk, target_identity, verify_jdk, validate_classfile
INPUT_TREES = ("src", "core/src", "testkit/src", "verification", "gradle")
INPUT_FILES = ("build.gradle", "settings.gradle", "gradle.properties", "core/build.gradle",
               "testkit/build.gradle", "gradlew", "gradlew.bat")


def describe(path: Path) -> dict:
    path = path.resolve(strict=True)
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1 << 20), b""):
            digest.update(chunk)
    return {"path": str(path), "bytes": path.stat().st_size, "sha256": digest.hexdigest()}


def source_inputs(root: Path) -> list[dict]:
    root = root.resolve()
    paths = {root / relative for relative in INPUT_FILES}
    for relative in INPUT_TREES:
        paths.update(path for path in (root / relative).rglob("*")
                     if path.is_file() and "__pycache__" not in path.parts and path.suffix != ".pyc")
    for path in paths:
        if not path.resolve().is_relative_to(root):
            raise ValueError(f"Inventoried source escapes the project: {path}")
    return [describe(path) for path in sorted(paths)]


def candidate_artifacts(scenario: str, target: dict) -> list[dict]:
    properties = dict(line.split("=", 1) for line in (ROOT / "gradle.properties").read_text().splitlines()
                      if line and not line.startswith("#") and "=" in line)
    stem = f"orthlib-{properties['mod_version']}"
    candidates = [("main-development", f"{stem}-mcp.jar"),
                  ("main-installable", f"{stem}.jar"),
                  ("native-probe", f"{stem}-native-probe.jar")]
    if scenario == "mui":
        candidates += [("mui-development", f"{stem}-mui-mcp.jar"), ("mui-installable", f"{stem}-mui.jar")]
    results = []
    for role, name in candidates:
        path = ROOT / "build/libs" / name
        try:
            with zipfile.ZipFile(path) as archive:
                classes = [entry for entry in archive.namelist() if entry.endswith(".class")]
                if not classes:
                    raise ValueError(f"Native candidate has no classes: {name}")
                for entry in classes:
                    validate_classfile(archive.read(entry), target)
                if role != "native-probe":
                    manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
                    attributes = dict(line.split(": ", 1) for line in manifest.splitlines() if ": " in line)
                    if (attributes.get("OrthLib-Platform") != target_identity(ROOT, target)["sha256"]
                            or attributes.get("OrthLib-Java-Version") != str(target["java"]["major"])
                            or attributes.get("Implementation-Version") != properties["mod_version"]):
                        raise ValueError(f"Native candidate manifest differs from platform/build: {name}")
        except (zipfile.BadZipFile, KeyError) as error:
            raise ValueError(f"Invalid native candidate archive: {name}") from error
        results.append({"role": role, **describe(path)})
    return results


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", default=datetime.now(timezone.utc).strftime("presentation-%Y%m%dT%H%M%SZ"))
    parser.add_argument("--scenario", choices=("mui", "base"), default="mui")
    parser.add_argument("--java-home", type=Path)
    parser.add_argument("--launch", action="store_true")
    parser.add_argument("--timeout", type=int, default=600, help="Outer Gradle/client deadline in seconds, 60..1200.")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", args.run_id):
        parser.error("run-id must be a simple identifier of at most 80 characters")
    if not 60 <= args.timeout <= 1200:
        parser.error("timeout must be between 60 and 1200 seconds")
    try:
        target = load_target(ROOT)
        platform = target_identity(ROOT, target)
        jdk = resolve_jdk(target, args.java_home)
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.error(str(error))
    java_home = Path(jdk["home"])
    java = java_home / "bin" / ("java.exe" if os.name == "nt" else "java")
    if not java.is_file():
        parser.error(f"Java executable does not exist: {java}")
    run_root = (ROOT / "run/native" / args.run_id).resolve()
    if not run_root.is_relative_to(ROOT.resolve()):
        parser.error("Native run directory escapes the project")
    if run_root.exists():
        parser.error(f"Run already exists; choose a fresh identifier: {run_root}")
    try:
        artifacts = candidate_artifacts(args.scenario, target)
        inputs = source_inputs(ROOT)
    except (OSError, ValueError) as error:
        parser.error(f"Build the selected candidate, muiJar and nativeProbeJar first: {error}")
    argv = [str(java), f"-Dorg.gradle.java.home={java_home}", "-cp", str(ROOT / "gradle/wrapper/gradle-wrapper.jar"),
            "org.gradle.wrapper.GradleWrapperMain", "--no-daemon", "--console=plain", "--max-workers=3",
            "-I", str(ROOT / "verification/native/native-run.init.gradle"),
            f"-PorthlibNativeRunId={args.run_id}", f"-PorthlibNativeScenario={args.scenario}", "runClient"]
    evidence = run_root / "evidence"
    (run_root / "client").mkdir(parents=True)
    snapshots = evidence / "candidate-artifacts"
    snapshots.mkdir(parents=True)
    retained = []
    for artifact in artifacts:
        destination = snapshots / f"{artifact['role']}.jar"
        shutil.copyfile(artifact["path"], destination)
        saved = describe(destination)
        if saved["sha256"] != artifact["sha256"]:
            raise ValueError("Artifact changed while retaining launch inputs")
        retained.append({"role": artifact["role"], **saved})
    plan = {"schema": 2, "runId": args.run_id, "scenario": args.scenario, "state": "prepared",
            "createdAtUtc": datetime.now(timezone.utc).isoformat(), "project": str(ROOT),
            "workingDirectory": str(run_root / "client"), "evidenceDirectory": str(evidence),
            "java": jdk["properties"]["java.runtime.version"], "jdk": jdk,
            "platform": platform, "target": target,
            "argv": argv, "candidateArtifacts": artifacts,
            "candidateArtifactSnapshots": retained, "sourceInputs": inputs,
            "testedArtifactMapping": "MCP development JARs on Cleanroom userdev",
            "installableArtifactRuntimeQualified": False, "fullPackQualified": False}
    plan_path = run_root / "launch.json"

    def save() -> None:
        plan_path.write_text(json.dumps(plan, indent=2) + "\n", encoding="utf-8")

    save()
    if args.launch:
        env = os.environ.copy()
        env["JAVA_HOME"] = str(java_home)
        flags = subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
        with (run_root / "gradle.log").open("wb") as log:
            process = subprocess.Popen(argv, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT,
                                       stdin=subprocess.DEVNULL, creationflags=flags)
            plan.update(state="started", launcherPid=process.pid)
            save()
            print(json.dumps({"state": "started", "runRoot": str(run_root), "launcherPid": process.pid}), flush=True)
            try:
                code = process.wait(timeout=args.timeout)
            except subprocess.TimeoutExpired:
                if os.name == "nt":
                    subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], capture_output=True, check=False)
                else:
                    process.kill()
                process.wait(timeout=30)
                plan.update(state="timed_out", timeoutSeconds=args.timeout)
                save()
                print("Native launch timed out; preserved all run files", file=sys.stderr)
                return 1
        plan.update(state="exited", launcherExitCode=code)
        save()
        print(json.dumps({"state": "exited", "runRoot": str(run_root), "launcherExitCode": code}), flush=True)
        return code
    print(json.dumps({"state": "prepared", "runRoot": str(run_root)}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
