"""Run independently authored R3 fixtures against exact exported artifacts, without Gradle or a game launch."""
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
from urllib.parse import urlparse
from urllib.request import url2pathname
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "verification"))
from platform_target import load_target, verify_jdk, validate_classfile


def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8-sig"))


def sha(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def record(path):
    path = Path(path).resolve(strict=True)
    before = path.stat()
    digest = sha(path)
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError("Input changed while hashing: " + str(path))
    return {"path": str(path), "bytes": after.st_size, "sha256": digest}


def sources():
    paths = [*HERE.glob("*.py"), *HERE.glob("*.json"), *HERE.glob("src/**/*.java"),
             *HERE.glob("native/**/*.java"), ROOT / "verification/platform.json",
             ROOT / "verification/platform_target.py"]
    return {str(p.relative_to(ROOT).as_posix()): sha(p) for p in sorted(set(paths))}


def source_snapshot(directory, records):
    path = directory / "source-snapshot.zip"
    with zipfile.ZipFile(path, "x", compression=zipfile.ZIP_DEFLATED) as archive:
        for name, expected in records.items():
            data = (ROOT / name).read_bytes()
            if hashlib.sha256(data).hexdigest() != expected:
                raise ValueError("Fixture changed during snapshot: " + name)
            archive.writestr(name, data)
    return record(path)


def inspect_export(path, target, role):
    path = Path(path).resolve(strict=True)
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate archive entries")
        required = "dev/orthlib/api/mesh/MeshDefinition.class" if role == "core" else "dev/orthlib/client/mesh/MeshPlan.class"
        if required not in names:
            raise ValueError("Exported artifact lacks " + required)
        for name in names:
            if name.endswith(".class") and name.startswith("dev/orthlib/"):
                validate_classfile(archive.read(name), target)
        manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
        if re.search(r"(?im)^Class-Path:\s*\S", manifest):
            raise ValueError("Unrecorded manifest Class-Path is not admitted")
        if role == "native" and (not path.name.endswith("-mcp.jar")
                or "OrthLib-Java-Version: 26" not in manifest
                or "OrthLib-Platform: " + target["id"] not in manifest):
            raise ValueError("Select the current exported MCP root artifact")
    return record(path)


def external_classpath(path, target):
    manifest = read(path)
    if manifest.get("javaRuntime") != target["java"]["runtimeVersion"]:
        raise ValueError("Native classpath was exported on a different Java runtime")
    rows = manifest.get("testTask")
    if not isinstance(rows, list) or not 1 <= len(rows) <= 512:
        raise ValueError("Expected bounded testTask classpath manifest")
    records, excluded, seen = [], [], set()
    for raw in rows:
        entry = raw if isinstance(raw, dict) else {"path": raw}
        candidate = Path(entry["path"])
        if not candidate.is_absolute():
            raise ValueError("Native classpath entries must be absolute")
        candidate = candidate.resolve()
        if candidate.is_relative_to(ROOT) or candidate.is_dir():
            excluded.append({"path": str(candidate), "reason": "repository output or live directory"})
            continue
        if candidate.suffix.lower() != ".jar":
            excluded.append({"path": str(candidate), "reason": "non-JAR"})
            continue
        if candidate in seen:
            continue
        item = record(candidate)
        if entry.get("sha256") and entry["sha256"] != item["sha256"]:
            raise ValueError("Native classpath hash changed")
        with zipfile.ZipFile(candidate) as jar:
            if any(name.startswith("dev/orthlib/") for name in jar.namelist()):
                raise ValueError("OrthLib classes outside the selected exported artifact")
            if "META-INF/MANIFEST.MF" in jar.namelist():
                text = jar.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
                if re.search(r"(?im)^Class-Path:\s*\S", text):
                    raise ValueError("External JAR has unrecorded manifest Class-Path: " + str(candidate))
        records.append(item)
        seen.add(candidate)
    if not records or sum(item["bytes"] for item in records) > 2 * 1024**3:
        raise ValueError("Missing or excessive native classpath")
    return records, excluded


def command(executable, arguments, directory, label, environment, *, expected_success=True):
    args_path = directory / (label + ".args")
    args_path.write_text("\n".join('"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'
                                   for value in arguments) + "\n", encoding="utf-8")
    stdout = directory / (label + ".stdout")
    stderr = directory / (label + ".stderr")
    with stdout.open("x", encoding="utf-8") as out, stderr.open("x", encoding="utf-8") as err:
        result = subprocess.run([str(executable), "@" + str(args_path)], cwd=directory, env=environment,
                                stdout=out, stderr=err, stdin=subprocess.DEVNULL, timeout=120)
    item = {"executable": str(executable), "arguments": arguments, "exitCode": result.returncode,
            "stdout": record(stdout), "stderr": record(stderr), "argumentFile": record(args_path)}
    if expected_success != (result.returncode == 0):
        raise ValueError("Unexpected result for " + label + "; inspect " + str(stderr))
    return item


def result_json(command_record):
    lines = Path(command_record["stdout"]["path"]).read_text(encoding="utf-8").splitlines()
    candidates = [json.loads(line) for line in lines if line.startswith('{"result":')]
    if len(candidates) != 1:
        raise ValueError("Expected exactly one fixture result")
    return candidates[0]


def url_path(value):
    parsed = urlparse(value)
    if parsed.scheme != "file":
        raise ValueError("Expected a direct exported JAR file source")
    return Path(url2pathname(parsed.path)).resolve()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--build-receipt", type=Path, required=True)
    parser.add_argument("--native-artifact", type=Path)
    parser.add_argument("--classpath", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,79}", args.run_id):
        parser.error("Use a fresh simple run ID")
    if bool(args.native_artifact) != bool(args.classpath):
        parser.error("Native artifact and classpath must be supplied together")
    output = HERE / "evidence" / args.run_id
    output.mkdir(parents=True, exist_ok=False)
    build = HERE / "build" / args.run_id
    build.mkdir(parents=True, exist_ok=False)
    receipt = {"schema": 1, "kind": "orthlib-r3-numeric", "runId": args.run_id,
               "startedAtUtc": datetime.now(timezone.utc).isoformat(), "status": "failed",
               "commands": [], "results": {}, "errors": [], "nativePackingExecuted": False,
               "minecraftLaunched": False, "glContextCreated": False, "fullPackQualified": False}
    try:
        target = load_target(ROOT)
        receipt["platform"] = {"target": target, **record(ROOT / "verification/platform.json")}
        receipt["jdk"] = verify_jdk(Path(target["java"]["defaultHome"]), target)
        jdk = Path(receipt["jdk"]["home"])
        jdk_inputs = [jdk / "bin/java.exe", jdk / "bin/javac.exe", jdk / "release", jdk / "lib/modules", jdk / "bin/server/jvm.dll"]
        receipt["jdkFiles"] = [record(path) for path in jdk_inputs]
        before = sources()
        receipt["sourceInputs"] = before
        receipt["sourceArchive"] = source_snapshot(output, before)
        profile = read(HERE / "profile.json")
        for family in profile["families"]:
            if not (HERE / family).is_file():
                raise ValueError("Required registered family is absent: " + family)
        bound_build = read(args.build_receipt)
        receipt["buildReceipt"] = record(args.build_receipt)
        if (bound_build.get("status") != "passed" or not bound_build.get("testsBoundToBuild")
                or not bound_build.get("sourceUnchanged") or bound_build.get("target") != target):
            raise ValueError("A passing exact-target bound build is required")
        receipt["core"] = inspect_export(args.core, target, "core")
        if receipt["core"]["sha256"] != bound_build["artifacts"]["core"]["sha256"]:
            raise ValueError("Core artifact differs from the bound build")
        core = build / "exported-core.jar"
        shutil.copyfile(args.core, core)
        classes = build / "classes"
        empty = build / "empty-sourcepath"
        classes.mkdir(); empty.mkdir()
        environment = os.environ.copy()
        for key in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH"):
            environment.pop(key, None)
        environment["JAVA_HOME"] = str(jdk)
        commands = receipt["commands"]
        java_sources = sorted((HERE / "src").rglob("*.java"))
        commands.append(command(jdk / "bin/javac.exe", ["--release", "26", "-encoding", "UTF-8", "-Xlint:all",
            "-Werror", "-sourcepath", str(empty), "-cp", str(core), "-d", str(classes), *map(str, java_sources)], output,
            "compile-core", environment))
        for mode in ("mixed-1", "mixed-2", "interpreter"):
            arguments = (["-Xint"] if mode == "interpreter" else []) + ["-Xmx256m", "--illegal-final-field-mutation=deny",
                "-Xlog:class+load=info:file=" + mode + "-classes.log", "-cp", os.pathsep.join(map(str, [classes, core])),
                "dev.orthlib.verification.r3.R3NumericProbe"]
            run = command(jdk / "bin/java.exe", arguments, output, mode, environment)
            commands.append(run)
            result = result_json(run)
            if (url_path(result["coreSource"]) != core.resolve() or result["javaRuntimeVersion"] != target["java"]["runtimeVersion"]
                    or result.get("nativeExecuted") is not False or result.get("minecraftLaunched") is not False
                    or result["result"]["families"] != profile["execution"]["expectedFamilyChecks"]
                    or result["result"]["checks"] != sum(profile["execution"]["expectedFamilyChecks"].values())
                    or result["result"]["checks"] > profile["execution"]["maximumChecksPerProcess"]):
                raise ValueError("Pure fixture identity or family inventory differs")
            load_log = (output / (mode + "-classes.log")).read_text(encoding="utf-8")
            if any(name in load_log for name in ("net.minecraft.", "net.minecraftforge.", "org.lwjgl.")):
                raise ValueError("Native classes loaded in the pure fixture")
            receipt["results"][mode] = result
        streams = [item["result"] for item in receipt["results"].values()]
        if any(item != streams[0] for item in streams[1:]):
            raise ValueError("Fresh JVM/interpreter assertion streams differ")
        for negative in profile["execution"]["negativeHarnessCases"]:
            rejected = command(jdk / "bin/java.exe", ["--illegal-final-field-mutation=deny", "-cp",
                os.pathsep.join(map(str, [classes, core])), "dev.orthlib.verification.r3.R3NumericProbe", negative],
                output, "negative-" + negative, environment, expected_success=False)
            commands.append(rejected)
            expected_message = {"false-assertion": "selftest_false", "duplicate-id": "Duplicate assertion: selftest_duplicate",
                                "nonfinite-near": "selftest_nan"}[negative]
            rejection = Path(rejected["stderr"]["path"]).read_text(encoding="utf-8")
            if "java.lang.AssertionError:" not in rejection or expected_message not in rejection:
                raise ValueError("Negative harness case failed for an unrelated reason: " + negative)
        if args.native_artifact:
            receipt["nativeArtifact"] = inspect_export(args.native_artifact, target, "native")
            if receipt["nativeArtifact"]["sha256"] != bound_build["artifacts"]["development"]["sha256"]:
                raise ValueError("Native MCP artifact differs from the bound build")
            receipt["classpathManifest"] = record(args.classpath)
            records, excluded = external_classpath(args.classpath, target)
            receipt["externalClasspath"], receipt["excludedClasspath"] = records, excluded
            candidate = build / "exported-root-mcp.jar"
            shutil.copyfile(args.native_artifact, candidate)
            native_classes = build / "native-classes"
            native_classes.mkdir()
            cp = os.pathsep.join([str(candidate), *[row["path"] for row in records]])
            # Compile shared fixture helpers against the MCP JAR itself; the core JAR is absent here.
            native_sources = [HERE / "src/dev/orthlib/verification/r3/Checks.java",
                              HERE / "src/dev/orthlib/verification/r3/ColorCases.java",
                              *sorted((HERE / "native").rglob("*.java"))]
            commands.append(command(jdk / "bin/javac.exe", ["--release", "26", "-encoding", "UTF-8", "-Xlint:all",
                "-Werror", "-sourcepath", str(empty), "-cp", cp, "-d", str(native_classes), *map(str, native_sources)],
                output, "compile-native-color", environment))
            run = command(jdk / "bin/java.exe", ["-Xmx256m", "--illegal-final-field-mutation=deny",
                "--enable-native-access=ALL-UNNAMED", "-Xlog:class+load=info:file=native-color-classes.log",
                "-cp", str(native_classes) + os.pathsep + cp, "dev.orthlib.verification.r3.NativeColorProbe"],
                output, "native-color", environment)
            commands.append(run)
            result = result_json(run)
            if (url_path(result["meshSource"]) != candidate.resolve()
                    or result["javaRuntimeVersion"] != target["java"]["runtimeVersion"]
                    or result.get("minecraftLaunched") is not False or result.get("glContextCreated") is not False
                    or result.get("nativePackingExecuted") is not True
                    or result["result"]["families"] != {"nativecolor": profile["nativeColor"]["expectedChecks"]}
                    or result["result"]["checks"] != profile["nativeColor"]["expectedChecks"]):
                raise ValueError("Native packing identity/coverage differs")
            if url_path(result["nativeQuadSource"]) not in {Path(row["path"]).resolve() for row in records}:
                raise ValueError("Native quad loaded outside admitted inputs")
            receipt["results"]["native-color"] = result
            receipt["nativePackingExecuted"] = True
        inputs_to_check = [receipt["core"], receipt["buildReceipt"], *receipt["jdkFiles"],
                           *receipt.get("externalClasspath", [])]
        inputs_to_check += [receipt[key] for key in ("nativeArtifact", "classpathManifest") if key in receipt]
        for item in inputs_to_check:
            if sha(item["path"]) != item["sha256"]:
                raise ValueError("Input changed during fixture execution: " + item["path"])
        if sources() != before:
            raise ValueError("Fixture sources or profiles changed during execution")
        if sha(core) != receipt["core"]["sha256"]:
            raise ValueError("Copied core artifact changed")
        if args.native_artifact and sha(candidate) != receipt["nativeArtifact"]["sha256"]:
            raise ValueError("Copied native artifact changed")
        compiled = sorted(build.rglob("*.class"))
        for path in compiled:
            validate_classfile(path.read_bytes(), target)
        receipt["fixtureClasses"] = [record(path) for path in compiled]
        receipt.update(status="passed", sourceUnchanged=True, artifactInputsUnchanged=True)
    except (OSError, ValueError, KeyError, subprocess.SubprocessError, zipfile.BadZipFile) as failure:
        receipt["errors"].append(type(failure).__name__ + ": " + str(failure))
    receipt["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
    receipt["logs"] = [record(path) for path in sorted(output.glob("*-classes.log"))]
    result_path = output / "receipt.json"
    result_path.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"status": receipt["status"], "receipt": str(result_path), "errors": receipt["errors"]}))
    return 0 if receipt["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
