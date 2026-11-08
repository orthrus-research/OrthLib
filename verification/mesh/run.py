"""Build and measure the private R2 comparison; production mesh acceptance is separate."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import itertools
import json
import math
import os
from pathlib import Path
import platform
import re
import signal
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "verification"))
from platform_target import load_target, verify_jdk


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path: Path, value):
    with path.open("x", encoding="utf-8") as output:
        output.write(json.dumps(value, indent=2) + "\n")


def source_hashes():
    paths = [*HERE.glob("*.py"), *HERE.glob("*.json"), *HERE.glob("src/**/*.java"),
             ROOT / "verification/platform.json", ROOT / "verification/platform_target.py"]
    return {str(path.relative_to(ROOT)).replace("\\", "/"): digest(path) for path in sorted(paths)}


def dependencies(cache: Path):
    result = []
    for item in read(HERE / "dependencies.json")["artifacts"]:
        group, name, version = item["coordinate"].split(":")
        paths = list((cache / group / name / version).glob(f"*/{name}-{version}.jar"))
        if len(paths) != 1 or digest(paths[0]) != item["sha256"]:
            raise ValueError("Missing or changed exact dependency: " + item["coordinate"])
        result.append({**item, "path": str(paths[0].resolve()), "bytes": paths[0].stat().st_size})
    return result


def run(argv, log: Path, timeout: int):
    with log.open("xb") as output:
        process = subprocess.Popen(argv, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT,
                                   stdin=subprocess.DEVNULL,
                                   creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
                                   start_new_session=os.name != "nt")
        try:
            code = process.wait(timeout=timeout)
        except BaseException:
            # A JMH launcher owns fork JVMs. Stop its whole process tree on timeout/interruption.
            if process.poll() is None:
                if os.name == "nt":
                    subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                                   stdout=output, stderr=subprocess.STDOUT, timeout=30, check=False,
                                   creationflags=subprocess.CREATE_NO_WINDOW)
                else:
                    os.killpg(process.pid, signal.SIGKILL)
            process.wait(timeout=30)
            raise
    if code:
        raise RuntimeError(f"Process exited {code}: {log}")


def timestamp():
    return datetime.now(timezone.utc).isoformat()


def compiled_inputs(directory):
    classes = sorted((directory / "classes").rglob("*.class"))
    if not classes:
        raise ValueError("No compiled classes")
    for path in classes:
        header = path.read_bytes()[:8]
        if header != bytes.fromhex("cafebabe00000046"):
            raise ValueError("Expected ordinary Java 26 classfile: " + str(path))
    # JMH discovers generated resources as well as classes. Both affect executed cases.
    files = sorted(path for path in (directory / "classes").rglob("*") if path.is_file())
    for required in ("META-INF/BenchmarkList", "META-INF/CompilerHints"):
        if not (directory / "classes" / required).is_file():
            raise ValueError("Missing generated JMH runtime input: " + required)
    return {str(path.relative_to(directory)).replace("\\", "/"): digest(path) for path in files}


def prepare(args, directory):
    directory.mkdir(parents=True, exist_ok=False)
    target = load_target(ROOT)
    jdk = verify_jdk(Path(target["java"]["defaultHome"]), target)
    deps = dependencies(args.cache)
    before = source_hashes()
    classes = directory / "classes"
    classes.mkdir()
    java = Path(jdk["home"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    javac = java.with_name("javac.exe" if os.name == "nt" else "javac")
    classpath = os.pathsep.join(item["path"] for item in deps)
    sources = sorted(HERE.glob("src/**/*.java"))
    compile_args = [str(javac), "--release", "26", "-Xlint:all", "-cp", classpath,
                    "-processorpath", classpath, "-d", str(classes), *map(str, sources)]
    run(compile_args, directory / "compile.log", 180)
    class_hashes = compiled_inputs(directory)
    oracle_args = [str(java), "--illegal-final-field-mutation=deny", "-cp", str(classes),
                   "dev.orthlib.verification.mesh.MeshOracles"]
    run(oracle_args, directory / "oracles.json", 180)
    oracle = read(directory / "oracles.json")
    if oracle.get("status") != "passed":
        raise ValueError("Oracle did not pass")
    if before != source_hashes():
        raise ValueError("Comparison source changed during preparation")
    receipt = {"schema": 1, "status": "prepared", "preparedAtUtc": timestamp(), "runId": args.run_id,
               "platform": target, "jdk": jdk, "dependencies": deps, "source": before,
               "compiledRuntimeInputs": class_hashes, "compileCommand": compile_args, "oracleCommand": oracle_args,
               "oracle": oracle, "performanceMeasured": False, "productionApiFrozen": False,
               "fullPackQualified": False}
    write(directory / "preparation.json", receipt)
    print(json.dumps({"status": "prepared", "directory": str(directory), "oracle": oracle}))


def cpu_identity():
    result = {"platform": platform.platform(), "machine": platform.machine(), "processor": platform.processor(),
              "logicalCpus": os.cpu_count()}
    if os.name == "nt":
        text = subprocess.check_output(["powershell", "-NoProfile", "-Command",
                                        "Get-CimInstance Win32_Processor | Select-Object Name,NumberOfCores,NumberOfLogicalProcessors | ConvertTo-Json -Compress"],
                                       text=True, timeout=30)
        result["windowsCpu"] = json.loads(text)
    return result


def validate_rows(rows, suite, configuration, java, target):
    names = configuration["workloads"] if suite == "primary" else (["warmEmit"] if suite == "calibration" else ["warmEmit", "oneInFourInvalidation"])
    faces = (1, 6, 64, 4096) if suite == "primary" else (1, 7, 4096) if suite == "calibration" else (6, 4096)
    materials = (1, 32) if suite == "primary" else (32,)
    strategies = ("DIRECT",) if suite == "calibration" else ("DIRECT", "INTERLEAVED", "SPLIT")
    expected = set(itertools.product(names, strategies, map(str, faces), map(str, materials)))
    observed = set()
    for row in rows:
        if not row["benchmark"].startswith("dev.orthlib.verification.mesh.MeshBenchmark."):
            raise ValueError("Unexpected benchmark namespace")
        if set(row["params"]) != {"strategy", "faces", "materials"}:
            raise ValueError("Unexpected benchmark parameter schema")
        key = (row["benchmark"].rsplit(".", 1)[-1], row["params"]["strategy"], row["params"]["faces"], row["params"]["materials"])
        if key in observed or key not in expected:
            raise ValueError("Duplicated or unexpected benchmark case: " + str(key))
        observed.add(key)
        if (row["jmhVersion"] != configuration["version"] or row["mode"] != "avgt"
                or row["threads"] != (4 if suite == "concurrent" else 1)
                or row["forks"] != configuration["forks"]
                or row["warmupIterations"] != configuration["warmupIterations"]
                or row["measurementIterations"] != configuration["measurementIterations"]
                or Path(row["jvm"]).resolve() != java.resolve()
                or row["jdkVersion"] != target["java"]["runtimeVersion"].split("+")[0]):
            raise ValueError("Benchmark runtime or repetition configuration differs from registration")
        if set(row["jvmArgs"]) != {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC", "--illegal-final-field-mutation=deny"}:
            raise ValueError("Fork JVM arguments differ from registration")
        for field, seconds in (("warmupTime", configuration["warmupSeconds"]), ("measurementTime", configuration["measurementSeconds"])):
            match = re.fullmatch(r"([0-9.]+)\s*(ns|us|ms|s|m|h)", row[field])
            factors = {"ns": 1e-9, "us": 1e-6, "ms": 1e-3, "s": 1, "m": 60, "h": 3600}
            if not match or not math.isclose(float(match[1]) * factors[match[2]], seconds):
                raise ValueError("Benchmark duration differs from registration")
        primary = row["primaryMetric"]
        raw = primary["rawData"]
        if primary["scoreUnit"] != "ns/op" or len(raw) != configuration["forks"] or any(len(fork) != configuration["measurementIterations"] for fork in raw):
            raise ValueError("Missing fork samples or unexpected output unit")
        numbers = [primary["score"], primary["scoreError"], *primary["scoreConfidence"], *(value for fork in raw for value in fork)]
        if (any(not isinstance(value, (float, int)) or not math.isfinite(value) for value in numbers)
                or primary["score"] <= 0 or primary["scoreError"] < 0
                or primary["scoreConfidence"][0] > primary["scoreConfidence"][1]
                or any(value <= 0 for fork in raw for value in fork)):
            raise ValueError("Missing or nonfinite timing metric")
        allocation = row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
        if not isinstance(allocation, (float, int)) or not math.isfinite(allocation) or allocation < 0:
            raise ValueError("Missing or nonfinite allocation metric")
    if observed != expected:
        raise ValueError("Incomplete benchmark matrix")


def max_drift(metric):
    return max(abs(sum(fork[-2:]) - sum(fork[:2])) / sum(fork[:2]) for fork in metric["rawData"])


def summarize(rows):
    references = {(row["benchmark"], row["params"]["faces"], row["params"]["materials"]): row
                  for row in rows if row["params"]["strategy"] == "DIRECT"}
    result = []
    for row in rows:
        primary = row["primaryMetric"]
        reference = references[(row["benchmark"], row["params"]["faces"], row["params"]["materials"])]["primaryMetric"]
        allocation = row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
        relative_error = abs(primary["scoreError"] / primary["score"]) if primary["score"] else 0
        reference_error = abs(reference["scoreError"] / reference["score"]) if reference["score"] else 0
        drift, reference_drift = max_drift(primary), max_drift(reference)
        intervals = primary["scoreConfidence"], reference["scoreConfidence"]
        comparison = "reference" if row["params"]["strategy"] == "DIRECT" else "inconclusive"
        if comparison != "reference" and relative_error <= 0.2 and reference_error <= 0.2 and drift <= 0.15 and reference_drift <= 0.15:
            if intervals[0][1] < intervals[1][0] and primary["score"] <= reference["score"] * 0.9:
                comparison = "registered benefit threshold met for this CPU workload"
            elif (intervals[0][0] > intervals[1][1] and primary["score"] > reference["score"] * 1.15
                  and primary["score"] - reference["score"] > 50):
                comparison = "registered adverse regression threshold exceeded"
        result.append({"benchmark": row["benchmark"].rsplit(".", 1)[-1], "params": row["params"],
                       "effectiveMaterialDiversity": min(int(row["params"]["faces"]), int(row["params"]["materials"])),
                       "nanosecondsPerWholeMeshOperation": primary["score"],
                       "confidence99_9": primary["scoreConfidence"], "relativeError": relative_error,
                       "directReferenceRelativeError": reference_error,
                       "maxPerForkFirstLastDrift": drift,
                       "directReferenceMaxPerForkFirstLastDrift": reference_drift,
                       "bytesAllocatedPerOperation": allocation, "relativeToDirect": primary["score"] / reference["score"],
                       "comparison": comparison,
                       "warmAllocationWithin16ByteFloor": allocation <= 16 if row["benchmark"].endswith("warmEmit") else None})
    return result


def measure(args, directory):
    if not args.quiet_window_confirmed:
        raise ValueError("Run only after the coordinating agent grants a quiet window; pass --quiet-window-confirmed")
    preparation = read(directory / "preparation.json")
    target = load_target(ROOT)
    verify_jdk(Path(preparation["jdk"]["home"]), target)
    if preparation["platform"] != target or preparation["source"] != source_hashes():
        raise ValueError("Source or target differs from the prepared comparison")
    if preparation["compiledRuntimeInputs"] != compiled_inputs(directory):
        raise ValueError("Compiled comparison changed")
    for dependency in preparation["dependencies"]:
        if digest(Path(dependency["path"])) != dependency["sha256"]:
            raise ValueError("Dependency changed")
    if args.suite != "calibration":
        calibration = read(directory / "calibration/receipt.json")
        if (calibration.get("status") != "calibrated" or calibration["source"] != preparation["source"]
                or calibration["compiledRuntimeInputs"] != preparation["compiledRuntimeInputs"]):
            raise ValueError("The exact prepared comparison requires a passing calibration before comparative timing")
    suite = directory / args.suite
    suite.mkdir(exist_ok=False)
    java = Path(preparation["jdk"]["home"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    cp = os.pathsep.join([str(directory / "classes"), *(item["path"] for item in preparation["dependencies"])])
    registration = read(HERE / "profile.json")
    config = dict(registration["jmh"])
    if args.suite == "calibration":
        config.update(registration["calibration"])
    pattern = ("dev.orthlib.verification.mesh.MeshBenchmark.*" if args.suite == "primary" else
               "dev.orthlib.verification.mesh.MeshBenchmark.warmEmit" if args.suite == "calibration" else
               ".*MeshBenchmark.(warmEmit|oneInFourInvalidation)")
    argv = [str(java), "-cp", cp, "org.openjdk.jmh.Main", pattern,
            "-jvm", str(java), "-jvmArgs", "-Xms512m -Xmx512m -XX:+UseG1GC --illegal-final-field-mutation=deny",
            "-f", str(config["forks"]), "-wi", str(config["warmupIterations"]),
            "-w", f"{int(config['warmupSeconds'] * 1000)}ms", "-i", str(config["measurementIterations"]),
            "-r", f"{int(config['measurementSeconds'] * 1000)}ms", "-prof", "gc", "-foe", "true",
            "-rf", "json", "-rff", str(suite / "jmh.json"), "-t", "4" if args.suite == "concurrent" else "1"]
    if args.suite != "primary":
        argv += ["-p", "faces=1,7,4096" if args.suite == "calibration" else "faces=6,4096", "-p", "materials=32"]
    if args.suite == "calibration":
        argv += ["-p", "strategy=DIRECT"]
    receipt = {"schema": 1, "status": "running", "suite": args.suite, "startedAtUtc": timestamp(),
               "cpu": cpu_identity(), "source": preparation["source"], "compiledRuntimeInputs": preparation["compiledRuntimeInputs"],
               "command": argv, "configuration": config, "quietWindowDeclared": True, "productionApiFrozen": False,
               "nativeQualification": "incomplete", "fullPackQualified": False}
    write(suite / "start.json", receipt)
    run(argv, suite / "jmh.log", 7200)
    rows = read(suite / "jmh.json")
    validate_rows(rows, args.suite, config, java, target)
    if preparation["source"] != source_hashes() or preparation["compiledRuntimeInputs"] != compiled_inputs(directory):
        raise ValueError("Comparison changed during measurement")
    for dependency in preparation["dependencies"]:
        if digest(Path(dependency["path"])) != dependency["sha256"]:
            raise ValueError("Dependency changed during measurement")
    receipt.update(status="measured", finishedAtUtc=timestamp(), cases=len(rows), results=summarize(rows),
                   jmhSha256=digest(suite / "jmh.json"), logSha256=digest(suite / "jmh.log"),
                   selection="No automatic production adoption; assess all registered costs and native gates")
    if args.suite == "calibration":
        gates = registration["calibration"]
        stable = all(row["relativeError"] <= gates["maxRelativeConfidenceError"]
                     and row["maxPerForkFirstLastDrift"] <= gates["maxPerForkFirstLastDrift"] for row in receipt["results"])
        receipt.update(status="calibrated" if stable else "unstable", comparativeTimingPermitted=stable)
    write(suite / "receipt.json", receipt)
    print(json.dumps({"status": receipt["status"], "suite": args.suite, "cases": len(rows), "receipt": str(suite / "receipt.json")}))
    return receipt["status"] != "unstable"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "measure"))
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--suite", choices=("calibration", "primary", "concurrent"), default="primary")
    parser.add_argument("--quiet-window-confirmed", action="store_true")
    parser.add_argument("--cache", type=Path, default=Path.home() / ".gradle/caches/modules-2/files-2.1")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,79}", args.run_id):
        parser.error("Use a simple fresh run identifier")
    directory = ROOT / ".local/mesh" / args.run_id
    try:
        result = (prepare if args.action == "prepare" else measure)(args, directory)
        return 0 if result is not False else 1
    except (OSError, ValueError, RuntimeError, KeyError, subprocess.SubprocessError) as failure:
        print(json.dumps({"status": "failed", "error": str(failure), "directory": str(directory)}))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
