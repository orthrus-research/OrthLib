"""Snapshot and measure the actual native mesh-plan boundary on the pinned Java target."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import re
import shutil
import signal
import subprocess
import sys
from urllib.parse import quote
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / "verification"))
from platform_target import load_target, verify_jdk, validate_classfile

BENCHMARK = "dev.orthlib.verification.meshnative.NativePlanBenchmark"
MAX_CLASSPATH_ENTRIES = 512
MAX_CLASSPATH_BYTES = 2 * 1024 * 1024 * 1024
PRODUCTION_PREFIXES = ("core/src/main/java/dev/orthlib/api/mesh/",
                       "core/src/main/java/dev/orthlib/api/geometry/",
                       "src/main/java/dev/orthlib/client/mesh/")


def read(path: Path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def write(path: Path, value):
    with path.open("x", encoding="utf-8") as output:
        output.write(json.dumps(value, indent=2, allow_nan=False) + "\n")


def digest(path: Path) -> str:
    checksum = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            checksum.update(chunk)
    return checksum.hexdigest()


def describe(path: Path) -> dict:
    before = path.stat()
    value = digest(path)
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError("Input changed while hashing: " + str(path))
    return {"path": str(path.resolve()), "bytes": after.st_size, "sha256": value}


def timestamp():
    return datetime.now(timezone.utc).isoformat()


def source_files():
    paths = [*HERE.glob("*.py"), *HERE.glob("*.json"), *HERE.glob("*.md"), *HERE.glob("inputs/*"), *HERE.glob("src/**/*.java"),
             HERE.parent / "dependencies.json", HERE.parent / "native-plan-profile.json",
             ROOT / "verification/platform.json", ROOT / "verification/platform_target.py"]
    for folder in ("core/src/main/java/dev/orthlib/api/mesh", "core/src/main/java/dev/orthlib/api/geometry",
                   "src/main/java/dev/orthlib/client/mesh"):
        paths.extend((ROOT / folder).rglob("*.java"))
    return sorted(set(path for path in paths if path.is_file()))


def source_hashes():
    return {path.relative_to(ROOT).as_posix(): digest(path) for path in source_files()}


def harness_hashes(sources):
    return {path: value for path, value in sources.items() if path.startswith("verification/")}


def source_archive(directory: Path, sources: dict):
    archive = directory / "source-snapshot.zip"
    with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_DEFLATED) as output:
        for name, expected in sources.items():
            content = (ROOT / name).read_bytes()
            if hashlib.sha256(content).hexdigest() != expected:
                raise ValueError("Source changed while preserving snapshot: " + name)
            output.writestr(name, content)
    return describe(archive)


def dependencies(cache: Path):
    records = []
    for item in read(HERE.parent / "dependencies.json")["artifacts"]:
        group, name, version = item["coordinate"].split(":")
        matches = list((cache / group / name / version).glob(f"*/{name}-{version}.jar"))
        if len(matches) != 1 or digest(matches[0]) != item["sha256"]:
            raise ValueError("Missing or changed pinned JMH dependency: " + item["coordinate"])
        records.append({**item, **describe(matches[0])})
    return records


def inspect_candidate(path: Path, target: dict):
    if not path.name.endswith("-mcp.jar"):
        raise ValueError("Select the exported MCP development artifact")
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Candidate has duplicate archive entries")
        required = {"dev/orthlib/client/mesh/MeshPlan.class", "dev/orthlib/api/mesh/MeshDefinition.class"}
        if not required.issubset(names):
            raise ValueError("Exported candidate lacks the production mesh API")
        count = 0
        for name in names:
            if name.startswith("dev/orthlib/") and name.endswith(".class"):
                validate_classfile(archive.read(name), target)
                count += 1
        manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "")
        attributes = dict(line.split(": ", 1) for line in manifest.splitlines() if ": " in line)
        if (attributes.get("OrthLib-Platform") != target["id"]
                or attributes.get("OrthLib-Java-Version") != "26"):
            raise ValueError("Candidate manifest does not match the exact platform")
    return {**describe(path), "ordinaryJava26Classes": count, "manifest": attributes}


def bind_build(receipt_path: Path, candidate: dict, target: dict, sources: dict):
    record = describe(receipt_path)
    receipt = read(receipt_path)
    if (receipt.get("schema") != 1 or receipt.get("kind") != "orthlib-build"
            or receipt.get("status") != "passed" or receipt.get("buildExitCode") != 0
            or receipt.get("sourceUnchanged") is not True or receipt.get("testsBoundToBuild") is not True
            or receipt.get("errors") != []):
        raise ValueError("A passed source-bound OrthLib build receipt is required")
    if receipt.get("target") != target:
        raise ValueError("Build receipt target differs from the exact benchmark target")
    artifact = receipt["artifacts"]["development"]
    if (artifact.get("sha256") != candidate["sha256"] or artifact.get("bytes") != candidate["bytes"]
            or artifact.get("fresh") is not True or artifact.get("executed") is not True):
        raise ValueError("Selected candidate differs from the fresh development artifact in the build receipt")
    production = {path: checksum for path, checksum in sources.items()
                  if path.startswith(PRODUCTION_PREFIXES) and path.endswith(".java")}
    built = {path: checksum for path, checksum in receipt["source"]["files"].items()
             if path.startswith(PRODUCTION_PREFIXES) and path.endswith(".java")}
    if not production or production != built:
        raise ValueError("Mesh/G1 production source differs from the candidate build receipt")
    if digest(receipt_path) != record["sha256"]:
        raise ValueError("Build receipt changed while validating provenance")
    return {"receipt": record, "runId": receipt["runId"], "development": artifact,
            "productionSource": production, "testsBoundToBuild": True,
            "testCounts": {name: {key: value[key] for key in ("tests", "failures", "errors", "skipped")}
                           for name, value in receipt["tests"].items()}}


def select_classpath(manifest: dict, candidate: Path, target: dict, root: Path = ROOT):
    values = manifest.get("testTask")
    if not isinstance(values, list) or not values or len(values) > MAX_CLASSPATH_ENTRIES:
        raise ValueError("Expected the selected testTask classpath manifest")
    declared_runtime = manifest.get("javaRuntime")
    if declared_runtime is not None and declared_runtime != target["java"]["runtimeVersion"]:
        raise ValueError("Classpath manifest names a different Java runtime")
    declared_vendor = manifest.get("javaVendor", manifest.get("vendor"))
    if declared_vendor is not None and declared_vendor != target["java"]["vendor"]:
        raise ValueError("Classpath manifest names a different Java vendor")
    selected, dispositions = [], []
    seen = set()
    for entry in values:
        expected = entry if isinstance(entry, dict) else None
        raw = expected.get("path") if expected else entry
        if not isinstance(raw, str) or not Path(raw).is_absolute():
            raise ValueError("Classpath entries must be absolute paths")
        path = Path(raw).resolve()
        if path == candidate.resolve():
            reason = "candidate admitted separately as first native input"
        elif path.is_relative_to(root.resolve()):
            reason = "repository output excluded; exported candidate embeds production core"
        elif path.is_dir():
            reason = "live directory excluded"
        elif path.suffix.lower() != ".jar":
            reason = "non-JAR input excluded"
        elif path in seen:
            reason = "duplicate path excluded"
        else:
            if not path.is_file():
                raise ValueError("External classpath JAR is missing: " + raw)
            record = describe(path)
            if expected and expected.get("sha256") and expected["sha256"] != record["sha256"]:
                raise ValueError("Declared classpath hash differs: " + raw)
            selected.append(record)
            seen.add(path)
            reason = "external JAR retained in supplied order"
        dispositions.append({"path": raw, "disposition": reason})
    if not selected:
        raise ValueError("No external runtime JARs were admitted")
    return selected, dispositions


def snapshot_classpath(directory: Path, records: list[dict]):
    if sum(record["bytes"] for record in records) > MAX_CLASSPATH_BYTES:
        raise ValueError("Classpath snapshot exceeds the registered tooling bound")
    target = directory / "classpath"
    target.mkdir()
    result = []
    for index, record in enumerate(records):
        source = Path(record["path"])
        if digest(source) != record["sha256"]:
            raise ValueError("Classpath input changed before snapshot: " + str(source))
        destination = target / f"{index:03d}-{source.name}"
        shutil.copyfile(source, destination)
        if digest(destination) != record["sha256"] or digest(source) != record["sha256"]:
            raise ValueError("Classpath input changed during snapshot: " + str(source))
        result.append({"original": record, "snapshot": describe(destination),
                       "relativePath": destination.relative_to(directory).as_posix()})
    return result


def manifest_bytes(attributes: dict[str, str]):
    lines = []
    for key, value in attributes.items():
        line = key + ": " + value
        if any(ord(character) > 127 or character in "\r\n" for character in line):
            raise ValueError("Manifest attributes must be encoded ASCII without line breaks")
        lines.append(line[:70])
        line = line[70:]
        while line:
            lines.append(" " + line[:69])
            line = line[69:]
    return ("\r\n".join(lines) + "\r\n\r\n").encode("ascii")


def classpath_bridge(directory: Path, entries):
    links = ["classes/", *(quote(record["relativePath"], safe="/") for record in entries)]
    path = directory / "runtime-classpath.jar"
    with zipfile.ZipFile(path, "x") as archive:
        archive.writestr("META-INF/MANIFEST.MF", manifest_bytes({"Manifest-Version": "1.0", "Class-Path": " ".join(links)}))
    return describe(path)


def argfile_token(value: str):
    if any(character in value for character in "\r\n\x00"):
        raise ValueError("A tool argument contains an unsupported control character")
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def terminate_process_tree(process, output):
    if process.poll() is None:
        try:
            if os.name == "nt":
                stopped = subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                                         stdout=output, stderr=subprocess.STDOUT, timeout=30, check=False,
                                         creationflags=subprocess.CREATE_NO_WINDOW)
                if stopped.returncode:
                    output.write(b"\nProcess-tree cleanup was not confirmed by taskkill.\n")
            else:
                os.killpg(process.pid, signal.SIGKILL)
        except (OSError, subprocess.SubprocessError) as failure:
            output.write(("\nProcess-tree cleanup failed: " + str(failure) + "\n").encode("utf-8"))
        finally:
            # A broken cleanup utility must not skip parent termination/reaping.
            if process.poll() is None:
                process.kill()
    process.wait(timeout=30)


def run_tool(argv, log: Path, timeout: int):
    # Argument files avoid Windows command-line limits and preserve literal classpath text.
    argument_file = log.with_suffix(log.suffix + ".args")
    with argument_file.open("x", encoding="utf-8", newline="\n") as output:
        output.write("\n".join(argfile_token(str(value)) for value in argv[1:]) + "\n")
    environment = os.environ.copy()
    for variable in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
        environment.pop(variable, None)
    with log.open("xb") as output:
        process = subprocess.Popen([str(argv[0]), "@" + str(argument_file)], cwd=ROOT, env=environment,
                                   stdout=output, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                   creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
                                   start_new_session=os.name != "nt")
        try:
            code = process.wait(timeout=timeout)
        except BaseException:
            terminate_process_tree(process, output)
            raise
    if code:
        raise RuntimeError(f"Process exited {code}: {log}")
    return {"argv": list(map(str, argv)), "argumentFile": describe(argument_file), "log": describe(log), "exitCode": code}


def compiled_inputs(directory: Path, target: dict):
    folder = directory / "classes"
    classes = sorted(folder.rglob("*.class"))
    if not classes:
        raise ValueError("No ordinary compiled benchmark classes")
    for path in classes:
        validate_classfile(path.read_bytes(), target)
    for name in ("META-INF/BenchmarkList", "META-INF/CompilerHints"):
        if not (folder / name).is_file():
            raise ValueError("Missing generated JMH runtime input: " + name)
    return {path.relative_to(directory).as_posix(): digest(path) for path in sorted(folder.rglob("*")) if path.is_file()}


def heap_agent(directory: Path):
    prefix = directory / "classes/dev/orthlib/verification/meshnative"
    classes = sorted(prefix.glob("HeapAgent*.class"))
    if not (prefix / "HeapAgent.class").is_file():
        raise ValueError("HeapAgent class was not compiled")
    path = directory / "heap-agent.jar"
    with zipfile.ZipFile(path, "x") as archive:
        archive.writestr("META-INF/MANIFEST.MF", manifest_bytes({"Manifest-Version": "1.0",
                         "Premain-Class": "dev.orthlib.verification.meshnative.HeapAgent"}))
        for item in classes:
            archive.write(item, item.relative_to(directory / "classes").as_posix())
    return describe(path)


def profile():
    value = read(HERE / "profile.json")
    if value.get("schema") != 1 or value.get("benchmarkClass") != BENCHMARK:
        raise ValueError("Unknown native benchmark profile")
    for suite_name, suite in value["suites"].items():
        if not re.fullmatch(r"[a-z][a-z0-9_-]*", suite_name):
            raise ValueError("Invalid suite name")
        cases = suite["cases"]
        if not isinstance(cases, list) or not cases or len(cases) > 256:
            raise ValueError("Empty or oversized suite")
        keys = [case_key(case) for case in cases]
        if len(set(keys)) != len(keys):
            raise ValueError("Duplicate registered case")
    return value


def case_key(case):
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*", case["benchmark"]):
        raise ValueError("Invalid benchmark method")
    if type(case["threads"]) is not int or case["threads"] not in (1, 4):
        raise ValueError("Unexpected benchmark worker count")
    if set(case["params"]) != {"quads", "materials", "strategy"} or any(not isinstance(value, str) for value in case["params"].values()):
        raise ValueError("Unexpected benchmark parameter schema")
    return (case["benchmark"], tuple(sorted(case["params"].items())), case["threads"])


def parse_oracle(path: Path):
    text = path.read_text(encoding="utf-8", errors="strict").strip()
    try:
        value = json.loads(text)
    except json.JSONDecodeError:
        value = json.loads(text.splitlines()[-1])
    if value.get("status") != "passed":
        raise ValueError("Native plan oracle did not pass")
    return value


def oracle_jvm_arguments(config: dict, agent: dict):
    # Match timing heap/GC options before adding instrumentation-only access.
    return [*config["jvmArgs"], "--enable-native-access=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED", "-javaagent:" + agent["path"]]


def prepare(args, directory: Path):
    if args.classpath_manifest is None or args.candidate is None or args.build_receipt is None:
        raise ValueError("Preparation requires --classpath-manifest, --candidate and --build-receipt")
    directory.mkdir(parents=True, exist_ok=False)
    target, registration = load_target(ROOT), profile()
    jdk = verify_jdk(Path(target["java"]["defaultHome"]), target)
    sources = source_hashes()
    candidate = inspect_candidate(args.candidate.resolve(strict=True), target)
    build = bind_build(args.build_receipt.resolve(strict=True), candidate, target, sources)
    manifest_record = describe(args.classpath_manifest.resolve(strict=True))
    manifest = read(args.classpath_manifest)
    external, dispositions = select_classpath(manifest, args.candidate, target)
    jmh = dependencies(args.cache)
    records = [candidate, *jmh, *external]
    snapshots = snapshot_classpath(directory, records)
    classes = directory / "classes"
    classes.mkdir()
    bridge = classpath_bridge(directory, snapshots)
    source_snapshot = source_archive(directory, sources)
    shutil.copyfile(args.classpath_manifest, directory / "input-classpath-manifest.json")
    if digest(directory / "input-classpath-manifest.json") != manifest_record["sha256"]:
        raise ValueError("Classpath manifest changed during preparation")
    shutil.copyfile(args.build_receipt, directory / "input-build-receipt.json")
    build["snapshot"] = describe(directory / "input-build-receipt.json")
    if build["snapshot"]["sha256"] != build["receipt"]["sha256"]:
        raise ValueError("Build receipt changed during preparation")
    java = Path(jdk["home"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    javac = java.with_name("javac.exe" if os.name == "nt" else "javac")
    cp = os.pathsep.join(str(directory / entry["relativePath"]) for entry in snapshots)
    processor_cp = os.pathsep.join(str(directory / snapshots[index]["relativePath"]) for index in range(1, 1 + len(jmh)))
    compile_command = [str(javac), "--release", "26", "-Xlint:all", "-cp", cp,
                       "-processorpath", processor_cp, "-d", str(classes), *map(str, sorted(HERE.glob("src/**/*.java")))]
    compilation = run_tool(compile_command, directory / "compile.log", 180)
    generated = compiled_inputs(directory, target)
    agent = heap_agent(directory)
    oracle_command = [str(java), *oracle_jvm_arguments(registration["jmh"], agent),
                      "-cp", bridge["path"], "dev.orthlib.verification.meshnative.NativePlanOracles"]
    oracle_execution = run_tool(oracle_command, directory / "oracles.log", 180)
    oracle = parse_oracle(directory / "oracles.log")
    write(directory / "oracles.json", oracle)
    if sources != source_hashes():
        raise ValueError("Source changed during preparation")
    receipt = {"schema": 1, "status": "prepared", "runId": args.run_id, "preparedAtUtc": timestamp(),
               "target": target, "jdk": jdk, "profile": registration, "source": sources,
               "sourceArchive": source_snapshot, "candidate": candidate, "manifest": manifest_record,
               "candidateBuild": build,
               "classpathDispositions": dispositions, "classpath": snapshots, "jmhDependencies": jmh,
               "classpathOrder": "exported MCP candidate, pinned JMH tooling, ordered external testTask JARs",
               "bridge": bridge, "heapAgent": agent, "compiledRuntimeInputs": generated,
               "compilation": compilation, "oracleExecution": oracle_execution, "oracle": oracle,
               "productionCompilationProvenance": "Exact exported development artifact and mesh/G1 source hashes match the preserved passed project build receipt",
               "performanceMeasured": False, "nativeWorldQualified": False, "fullPackQualified": False}
    write(directory / "preparation.json", receipt)
    print(json.dumps({"status": "prepared", "receipt": str(directory / "preparation.json"), "oracle": oracle}))


def verify_preparation(directory: Path, preparation: dict):
    target = load_target(ROOT)
    if target != preparation["target"]:
        raise ValueError("The current exact platform differs from the prepared target")
    jdk = verify_jdk(Path(preparation["jdk"]["home"]), target)
    if jdk != preparation["jdk"]:
        raise ValueError("The prepared JDK changed")
    if harness_hashes(source_hashes()) != harness_hashes(preparation["source"]):
        raise ValueError("Benchmark source, profile or validation tooling changed; prepare a fresh run")
    for item in [preparation["bridge"], preparation["heapAgent"], preparation["sourceArchive"], preparation["candidateBuild"]["snapshot"],
                 *(entry["snapshot"] for entry in preparation["classpath"])]:
        if digest(Path(item["path"])) != item["sha256"]:
            raise ValueError("Prepared runtime input changed: " + item["path"])
    if compiled_inputs(directory, target) != preparation["compiledRuntimeInputs"]:
        raise ValueError("Generated classes or JMH metadata changed")
    return target, jdk


def duration_seconds(value: str):
    match = re.fullmatch(r"([0-9.]+)\s*(ns|us|ms|s|m|h)", value)
    if not match:
        raise ValueError("Unrecognized JMH duration")
    return float(match[1]) * {"ns": 1e-9, "us": 1e-6, "ms": 1e-3, "s": 1, "m": 60, "h": 3600}[match[2]]


def finite(value):
    return type(value) in (int, float) and math.isfinite(value)


def validate_rows(rows, cases, config, java: Path, target):
    expected = {case_key(case) for case in cases}
    observed = set()
    for row in rows:
        prefix = BENCHMARK + "."
        if not row["benchmark"].startswith(prefix):
            raise ValueError("Unexpected benchmark class")
        key = case_key({"benchmark": row["benchmark"][len(prefix):], "params": row["params"], "threads": row["threads"]})
        if key not in expected or key in observed:
            raise ValueError("Duplicate or unregistered benchmark case")
        observed.add(key)
        if (row["jmhVersion"] != config["version"] or row["mode"] != "avgt"
                or row["forks"] != config["forks"] or row["warmupIterations"] != config["warmupIterations"]
                or row["measurementIterations"] != config["measurementIterations"]
                or Path(row["jvm"]).resolve() != java.resolve()
                or row["jdkVersion"] != target["java"]["runtimeVersion"].split("+")[0]):
            raise ValueError("JMH runtime or repetition configuration differs from registration")
        if row["jvmArgs"] != config["jvmArgs"]:
            raise ValueError("JMH fork arguments differ from registration")
        if not math.isclose(duration_seconds(row["warmupTime"]), config["warmupSeconds"]) or not math.isclose(duration_seconds(row["measurementTime"]), config["measurementSeconds"]):
            raise ValueError("JMH duration differs from registration")
        metric = row["primaryMetric"]
        raw = metric["rawData"]
        if (metric["scoreUnit"] != "ns/op" or len(raw) != config["forks"]
                or any(len(fork) != config["measurementIterations"] for fork in raw)
                or len(metric["scoreConfidence"]) != 2):
            raise ValueError("Missing complete fork samples or wrong output unit")
        numbers = [metric["score"], metric["scoreError"], *metric["scoreConfidence"], *(sample for fork in raw for sample in fork)]
        if (not all(finite(value) for value in numbers) or metric["score"] <= 0 or metric["scoreError"] < 0
                or metric["scoreConfidence"][0] > metric["scoreConfidence"][1]
                or any(sample <= 0 for fork in raw for sample in fork)):
            raise ValueError("Invalid or nonfinite timing metric")
        allocation = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        if allocation["scoreUnit"] != "B/op" or not finite(allocation["score"]) or allocation["score"] < 0:
            raise ValueError("Missing or nonfinite allocation metric")
    if observed != expected:
        raise ValueError("Incomplete registered benchmark inventory")


def max_drift(metric):
    return max(abs(sum(fork[-2:]) - sum(fork[:2])) / sum(fork[:2]) for fork in metric["rawData"])


def summarize(rows, registration):
    parameter = registration.get("comparison", {}).get("strategyParameter", "strategy")
    reference_name = registration.get("comparison", {}).get("reference", "NATIVE_BUILDER")
    gates = registration.get("gates", {})
    error_limit = gates.get("maxRelativeConfidenceError", 0.20)
    drift_limit = gates.get("maxPerForkFirstLastDrift", 0.15)
    def identity(row):
        return row["benchmark"], row["threads"], tuple(sorted((key, value) for key, value in row["params"].items() if key != parameter))
    references = {identity(row): row for row in rows if row["params"][parameter] == reference_name}
    results = []
    for row in rows:
        metric = row["primaryMetric"]
        error, drift = abs(metric["scoreError"] / metric["score"]), max_drift(metric)
        result = {"benchmark": row["benchmark"].rsplit(".", 1)[-1], "params": row["params"], "threads": row["threads"],
                  "nanosecondsPerWholeOperation": metric["score"], "confidence99_9": metric["scoreConfidence"],
                  "relativeError": error, "maxPerForkFirstLastDrift": drift,
                  "stable": error <= error_limit and drift <= drift_limit,
                  "bytesAllocatedPerOperation": row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"],
                  "effectiveMaterialDiversity": min(int(row["params"]["quads"]), int(row["params"]["materials"])),
                  "comparison": "reference" if row["params"][parameter] == reference_name else "inconclusive"}
        reference = references.get(identity(row))
        if reference is not None:
            baseline = reference["primaryMetric"]
            reference_error, reference_drift = abs(baseline["scoreError"] / baseline["score"]), max_drift(baseline)
            result.update(relativeToReference=metric["score"] / baseline["score"], referenceRelativeError=reference_error,
                          referenceMaxPerForkFirstLastDrift=reference_drift)
            if result["comparison"] != "reference" and result["stable"] and reference_error <= error_limit and reference_drift <= drift_limit:
                if metric["score"] <= baseline["score"] * (1 - gates["minimumBenefit"]) and metric["scoreConfidence"][1] < baseline["scoreConfidence"][0]:
                    result["comparison"] = "registered benefit threshold met for this stage"
                elif (metric["score"] > baseline["score"] * gates["maximumAdverseRatio"]
                      and metric["score"] - baseline["score"] > gates["minimumAdverseNs"]
                      and metric["scoreConfidence"][0] > baseline["scoreConfidence"][1]):
                    result["comparison"] = "registered adverse regression threshold exceeded"
        results.append(result)
    return results


def cpu_identity():
    result = {"platform": platform.platform(), "machine": platform.machine(), "processor": platform.processor(), "logicalCpus": os.cpu_count()}
    if os.name == "nt":
        output = subprocess.check_output(["powershell", "-NoProfile", "-Command",
                "Get-CimInstance Win32_Processor | Select-Object Name,NumberOfCores,NumberOfLogicalProcessors | ConvertTo-Json -Compress"], text=True, timeout=30)
        result["windowsCpu"] = json.loads(output)
    return result


def suite_configuration(registration, suite_name):
    return {**registration["jmh"], **{key: value for key, value in registration["suites"][suite_name].items() if key != "cases"}}


def verify_calibration(directory: Path, preparation: dict, java: Path, target: dict):
    calibration = read(directory / "calibration/receipt.json")
    registration = preparation["profile"]
    config = suite_configuration(registration, "calibration")
    cases = registration["suites"]["calibration"]["cases"]
    if (calibration.get("status") != "calibrated" or calibration.get("suite") != "calibration"
            or calibration["preparation"]["sha256"] != digest(directory / "preparation.json")
            or calibration["source"] != preparation["source"]
            or calibration["compiledRuntimeInputs"] != preparation["compiledRuntimeInputs"]
            or calibration["configuration"] != config or calibration["cases"] != cases):
        raise ValueError("This exact prepared candidate and runtime require a passing calibration")
    aggregate_path = directory / "calibration/jmh.json"
    if digest(aggregate_path) != calibration["jmh"]["sha256"]:
        raise ValueError("Raw aggregate calibration evidence changed")
    raw_records = calibration["rawResults"]
    if len(raw_records) != len(cases):
        raise ValueError("Raw calibration case inventory is incomplete")
    combined = []
    for index, (case, record) in enumerate(zip(cases, raw_records, strict=True)):
        path = directory / "calibration" / f"case-{index:03d}.json"
        if digest(path) != record["sha256"]:
            raise ValueError("Raw calibration case evidence changed")
        rows = read(path)
        validate_rows(rows, [case], config, java, target)
        combined.extend(rows)
    aggregate = read(aggregate_path)
    if aggregate != combined:
        raise ValueError("Aggregate calibration differs from its raw cases")
    validate_rows(aggregate, cases, config, java, target)
    summaries = summarize(aggregate, registration)
    if summaries != calibration["results"] or not all(item["stable"] for item in summaries):
        raise ValueError("Raw calibration evidence does not pass the registered stability gates")
    return describe(directory / "calibration/receipt.json")


def measure(args, directory: Path):
    if not args.quiet_window_confirmed:
        raise ValueError("A coordinating-agent quiet window is required; pass --quiet-window-confirmed only after it is granted")
    preparation = read(directory / "preparation.json")
    target, jdk = verify_preparation(directory, preparation)
    registration = preparation["profile"]
    if args.suite not in registration["suites"]:
        raise ValueError("Unregistered benchmark suite")
    java = Path(jdk["home"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    calibration = None
    if args.suite != "calibration":
        calibration = verify_calibration(directory, preparation, java, target)
    suite = registration["suites"][args.suite]
    config = suite_configuration(registration, args.suite)
    path = directory / args.suite
    path.mkdir(exist_ok=False)
    receipt = {"schema": 1, "status": "running", "suite": args.suite, "startedAtUtc": timestamp(),
               "preparation": describe(directory / "preparation.json"), "calibration": calibration,
               "cpu": cpu_identity(), "source": preparation["source"], "compiledRuntimeInputs": preparation["compiledRuntimeInputs"],
               "configuration": config, "cases": suite["cases"], "quietWindowDeclared": True,
               "nativeWorldQualified": False, "fullPackQualified": False}
    write(path / "start.json", receipt)
    rows, executions, results = [], [], []
    for index, case in enumerate(suite["cases"]):
        result_path = path / f"case-{index:03d}.json"
        argv = [str(java), "-cp", preparation["bridge"]["path"], "org.openjdk.jmh.Main",
                "^" + re.escape(BENCHMARK + "." + case["benchmark"]) + "$", "-jvm", str(java),
                "-jvmArgs", " ".join(config["jvmArgs"]), "-f", str(config["forks"]),
                "-wi", str(config["warmupIterations"]), "-w", f"{round(config['warmupSeconds'] * 1000)}ms",
                "-i", str(config["measurementIterations"]), "-r", f"{round(config['measurementSeconds'] * 1000)}ms",
                "-prof", "gc", "-foe", "true", "-rf", "json", "-rff", str(result_path), "-t", str(case["threads"])]
        for key, value in sorted(case["params"].items()):
            argv += ["-p", key + "=" + value]
        executions.append(run_tool(argv, path / f"case-{index:03d}.log", 900))
        current = read(result_path)
        validate_rows(current, [case], config, java, target)
        rows.extend(current)
        results.append(describe(result_path))
        print(json.dumps({"state": "case-finished", "suite": args.suite, "case": index + 1, "of": len(suite["cases"])}), flush=True)
    validate_rows(rows, suite["cases"], config, java, target)
    verify_preparation(directory, preparation)
    summaries = summarize(rows, registration)
    status = "measured"
    if args.suite == "calibration":
        status = "calibrated" if all(item["stable"] for item in summaries) else "unstable"
    write(path / "jmh.json", rows)
    receipt.update(status=status, finishedAtUtc=timestamp(), results=summaries, rawResults=results,
                   executions=executions, jmh=describe(path / "jmh.json"),
                   residentProductionSourceUnchanged=source_hashes() == preparation["source"],
                   selection="No automatic production optimization; packing-stage results require native and retained-resource gates")
    write(path / "receipt.json", receipt)
    print(json.dumps({"status": status, "suite": args.suite, "cases": len(rows), "receipt": str(path / "receipt.json")}))
    return status != "unstable"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "measure"))
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--classpath-manifest", type=Path)
    parser.add_argument("--candidate", type=Path)
    parser.add_argument("--build-receipt", type=Path)
    parser.add_argument("--suite", default="calibration")
    parser.add_argument("--quiet-window-confirmed", action="store_true")
    parser.add_argument("--cache", type=Path, default=Path.home() / ".gradle/caches/modules-2/files-2.1")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,79}", args.run_id):
        parser.error("Use a simple fresh run identifier")
    directory = ROOT / ".local/mesh-native" / args.run_id
    try:
        result = (prepare if args.action == "prepare" else measure)(args, directory)
        return 0 if result is not False else 1
    except (OSError, ValueError, RuntimeError, KeyError, TypeError, zipfile.BadZipFile, subprocess.SubprocessError) as failure:
        print(json.dumps({"status": "failed", "error": str(failure), "directory": str(directory)}))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
