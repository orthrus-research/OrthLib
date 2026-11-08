"""Compile an external program consumer against one exported root JAR and run its no-context branch."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

from platform_target import load_target, target_identity, validate_classfile, verify_jdk

ROOT = Path(__file__).resolve().parents[1]


def describe(path: Path) -> dict:
    path = path.resolve(strict=True)
    return {"path": str(path), "bytes": path.stat().st_size,
            "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifact", type=Path, required=True, help="Exact exported root MCP JAR, never classes directories")
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--java-home", type=Path)
    parser.add_argument("--build-receipt", type=Path, help="Optional successful source-bound build receipt containing this development artifact")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,100}", args.run_id):
        parser.error("Use a fresh simple run identifier")
    target = load_target(ROOT)
    identity = target_identity(ROOT, target)
    jdk = verify_jdk(args.java_home or Path(target["java"]["defaultHome"]), target)
    artifact = args.artifact.resolve(strict=True)
    if not artifact.name.endswith("-mcp.jar"):
        parser.error("Select the actual exported root MCP JAR")
    with zipfile.ZipFile(artifact) as archive:
        manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
        attributes = dict(line.split(": ", 1) for line in manifest.splitlines() if ": " in line)
        if (attributes.get("OrthLib-Platform") != target["id"]
                or attributes.get("OrthLib-Java-Version") != str(target["java"]["major"])
                or attributes.get("Implementation-Title") != "OrthLib"):
            raise ValueError("Artifact does not match the selected root/platform identity")
        names = archive.namelist()
        program_classes = [name for name in names if name.startswith("dev/orthlib/client/program/") and name.endswith(".class")]
        if not program_classes or "dev/orthlib/client/program/ProgramContext.class" not in program_classes:
            raise ValueError("Exported artifact lacks the public program API")
        for name in program_classes:
            validate_classfile(archive.read(name), target)
    retained_inputs = {"artifact": describe(artifact), "consumer": describe(ROOT / "verification/ProgramConsumerProbe.java"),
                       "runner": describe(Path(__file__)), "platform": describe(ROOT / "verification/platform.json")}
    build = None
    if args.build_receipt:
        receipt = json.loads(args.build_receipt.read_text(encoding="utf-8"))
        if (receipt.get("status") != "passed" or receipt.get("platform") != identity
                or receipt.get("artifacts", {}).get("development", {}).get("sha256") != retained_inputs["artifact"]["sha256"]):
            raise ValueError("Build receipt does not qualify this exact exported artifact/platform")
        build = describe(args.build_receipt)
        retained_inputs["build"] = build
    output = ROOT / "evidence/program-consumer" / args.run_id
    output.mkdir(parents=True, exist_ok=False)
    work = ROOT / "build/verification/program-consumer" / args.run_id
    classes = work / "classes"
    empty_sources = work / "empty-sourcepath"
    classes.mkdir(parents=True, exist_ok=False)
    empty_sources.mkdir()
    java_home = Path(jdk["home"])
    executable_suffix = ".exe" if os.name == "nt" else ""
    compile_args = [str(java_home / "bin" / ("javac" + executable_suffix)), "--release", "26", "-proc:none",
                    "-classpath", str(artifact), "-sourcepath", str(empty_sources), "-d", str(classes),
                    str(ROOT / "verification/ProgramConsumerProbe.java")]
    run_args = [str(java_home / "bin" / ("java" + executable_suffix)), "--illegal-final-field-mutation=deny",
                "-Xlog:class+load=info:file=class-load.log:time,level,tags:filecount=0", "-classpath",
                os.pathsep.join((str(classes), str(artifact))), "ProgramConsumerProbe"]
    result = {"schema": 1, "kind": "program-exported-consumer", "runId": args.run_id,
              "capturedAtUtc": datetime.now(timezone.utc).isoformat(), "status": "failed",
              "platform": identity, "jdk": jdk, "inputs": retained_inputs, "buildReceipt": build,
              "compileArgv": compile_args, "runtimeArgv": run_args,
              "compileOnlyDependency": str(artifact), "productionSourceOutputDirectoriesOnClasspath": False,
              "nativeExecuted": False, "fullPackQualified": False,
              "compiledWorkflows": ["GUI source replacement, typed draw and explicit disposal",
                                    "Full-image program binding with caller-owned framebuffer and texture"],
              "executionScope": "Public immutable definitions, validation, and absent-context/thread admission only"}
    environment = os.environ.copy()
    for key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"):
        environment.pop(key, None)
    try:
        compilation = subprocess.run(compile_args, cwd=work, env=environment, capture_output=True, text=True, timeout=60)
        (output / "compile.log").write_text(compilation.stdout + compilation.stderr, encoding="utf-8")
        result["compileExitCode"] = compilation.returncode
        if compilation.returncode != 0:
            raise ValueError("Exported consumer compilation failed")
        compiled = sorted(classes.glob("*.class"))
        if not compiled:
            raise ValueError("Consumer compilation produced no classfiles")
        for path in compiled:
            validate_classfile(path.read_bytes(), target)
        result["consumerClasses"] = [describe(path) for path in compiled]
        execution = subprocess.run(run_args, cwd=output, env=environment, capture_output=True, text=True, timeout=30)
        (output / "execution.log").write_text(execution.stdout + execution.stderr, encoding="utf-8")
        result["runtimeExitCode"] = execution.returncode
        if execution.returncode != 0:
            raise ValueError("Exported consumer execution failed")
        checks = json.loads(execution.stdout)
        if checks.get("checks") != 24 or checks.get("javaRuntimeVersion") != target["java"]["runtimeVersion"] or checks.get("nativeExecuted") is not False:
            raise ValueError("Exported consumer did not report the exact expected check inventory/runtime")
        result["checks"] = checks
        class_log = output / "class-load.log"
        loaded = set(re.findall(r"\[class,load\]\s+(\S+)\s+source:", class_log.read_text(encoding="utf-8", errors="replace")))
        forbidden = sorted(name for name in loaded if name.startswith(("org.lwjgl.", "net.minecraft.", "net.minecraftforge.", "com.cleanroommc.")))
        if forbidden or "dev.orthlib.client.program.ProgramContext" not in loaded:
            raise ValueError("No-context consumer class-loading boundary differs from its claim")
        result["classLoadLog"] = describe(class_log)
        result["nativeOrLoaderClassesLoaded"] = forbidden
        for label, record in retained_inputs.items():
            if describe(Path(record["path"])) != record:
                raise ValueError("Consumer input changed during execution: " + label)
        if target_identity(ROOT, target) != identity or verify_jdk(java_home, target) != jdk:
            raise ValueError("Selected platform/JDK changed during execution")
        result["status"] = "passed"
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        result["error"] = str(error)
    result["logs"] = [describe(path) for path in sorted(output.glob("*.log"))]
    with (output / "receipt.json").open("x", encoding="utf-8") as stream:
        stream.write(json.dumps(result, indent=2) + "\n")
    print(json.dumps({"status": result["status"], "receipt": str(output / "receipt.json"), "checks": result.get("checks"), "error": result.get("error")}))
    return 0 if result["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
